"""WhatsApp voice calls (Meta Cloud API Calling): the media side.

Meta sends admin_core a `calls` webhook with an SDP offer. admin_core hands the
offer to us, we answer it with a WebRTC peer, and admin_core accepts the call with
Meta. The conversation itself is the same pipeline a phone call runs (bot.run_bot).

We never talk to Meta's API and never see the institute's access token: admin_core
owns accept / reject / terminate. What is different from a Plivo call:
  * no <Stream> websocket and no <Redirect>: when the bot is done, WE ask admin_core
    to hang up, and when the caller hangs up, admin_core's call row says so
    (Meta tells the webhook, not the media path), which watch_until_ended polls;
  * no transfer to a phone number: Meta's terms disallow PSTN on any leg of a
    WhatsApp call. admin_core sends no handoff numbers for these calls;
  * no carrier recording: CallRecorder below makes it.
"""
from __future__ import annotations

import asyncio
import contextlib
import io
import logging
import os
import re
from typing import Optional

from . import admin_core

logger = logging.getLogger(__name__)

# Only used to learn our own public address. Meta is ICE-lite on public addresses
# and we send the first packet, so calls work without it too; blank turns it off.
_STUN = os.environ.get("WHATSAPP_CALL_STUN", "stun:stun.l.google.com:19302")
# Media must flow within this long of answering, or the call is given up.
CONNECT_TIMEOUT_SECS = 25
POLL_SECS = 2.0
MAX_SDP_CHARS = 20_000


def filter_answer_sdp(sdp: str) -> str:
    """Meta accepts SHA-256 fingerprints only."""
    kept = [ln for ln in sdp.splitlines()
            if not ln.startswith("a=fingerprint:") or ln.startswith("a=fingerprint:sha-256")]
    return "\r\n".join(kept) + "\r\n"


def valid_offer(sdp: object) -> bool:
    return (isinstance(sdp, str) and len(sdp) <= MAX_SDP_CHARS
            and sdp.lstrip().startswith("v=0") and re.search(r"^m=audio ", sdp, re.M) is not None)


async def answer_offer(sdp: str):
    """(connection, answer_sdp) for Meta's offer. The caller owns the connection."""
    from pipecat.transports.smallwebrtc.connection import IceServer, SmallWebRTCConnection

    ice = [IceServer(urls=_STUN)] if _STUN else []
    connection = SmallWebRTCConnection(ice, connection_timeout_secs=CONNECT_TIMEOUT_SECS)
    try:
        await connection.initialize(sdp=sdp, type="offer")
        answer = connection.get_answer() or {}
        if not answer.get("sdp"):
            raise RuntimeError("no SDP answer produced")
        return connection, filter_answer_sdp(answer["sdp"])
    except BaseException:
        with contextlib.suppress(Exception):
            await connection.disconnect()
        raise


def build_transport(connection, ambience_mixer):
    from pipecat.transports.base_transport import TransportParams
    from pipecat.transports.smallwebrtc.transport import SmallWebRTCTransport

    # Sample rates come from the pipeline (8 kHz, what STT and the turn models are
    # tuned on); the transport resamples to and from Opus.
    return SmallWebRTCTransport(
        webrtc_connection=connection,
        params=TransportParams(audio_in_enabled=True, audio_out_enabled=True,
                               audio_out_mixer=ambience_mixer))


async def wait_until_accepted(corr: str, timeout_secs: float = 15.0) -> bool:
    """True once Meta has accepted our answer. The media path can be up a moment
    earlier (pre-accept), and anything said then is lost: the greeting must wait."""
    deadline = asyncio.get_running_loop().time() + timeout_secs
    while asyncio.get_running_loop().time() < deadline:
        state = await admin_core.whatsapp_call_state(corr)
        if state.get("ended"):
            return False
        if state.get("accepted"):
            return True
        await asyncio.sleep(0.2)
    return False


async def watch_until_ended(connection, corr: str, connected: asyncio.Event) -> None:
    """Close the media when Meta has told admin_core the call is over, or when no
    media ever arrived. Cancelled by the caller once the pipeline has finished."""
    started = asyncio.get_running_loop().time()
    while True:
        await asyncio.sleep(POLL_SECS)
        if (not connected.is_set()
                and asyncio.get_running_loop().time() - started > CONNECT_TIMEOUT_SECS + 5):
            logger.warning("whatsapp: no media within %ss corr=%s", CONNECT_TIMEOUT_SECS + 5, corr)
            break
        if (await admin_core.whatsapp_call_state(corr)).get("ended"):
            logger.info("whatsapp: caller hung up corr=%s", corr)
            break
    with contextlib.suppress(Exception):
        await connection.disconnect()


class CallRecorder:
    """Stereo MP3 of the call: caller left, bot right, like the carrier recordings.

    Encoded as it goes, so an hour-long call holds megabytes and not the raw audio.
    A recording problem never touches the call: every error is logged and dropped.
    """

    CHUNK_SECS = 10

    def __init__(self, sample_rate: int, corr: str):
        from pipecat.processors.audio.audio_buffer_processor import AudioBufferProcessor

        self._corr = corr
        self._rate = sample_rate
        self._lock = asyncio.Lock()
        self._buf = io.BytesIO()
        self._container = None
        self._stream = None
        self._failed = False
        self._got_audio = False
        self.processor = AudioBufferProcessor(
            sample_rate=sample_rate, num_channels=2,
            buffer_size=self.CHUNK_SECS * sample_rate * 2)

        @self.processor.event_handler("on_audio_data")
        async def _on_audio(_p, pcm: bytes, _rate: int, _channels: int):
            await self._add(pcm)

    async def start(self) -> None:
        await self.processor.start_recording()

    async def _add(self, pcm: bytes) -> None:
        if self._failed or not pcm:
            return
        async with self._lock:
            try:
                await asyncio.to_thread(self._encode, pcm)
            except Exception:
                self._failed = True
                logger.exception("whatsapp recording: encode failed corr=%s", self._corr)

    def _encode(self, pcm: bytes) -> None:
        import av
        import numpy as np

        if self._container is None:
            self._container = av.open(self._buf, mode="w", format="mp3")
            self._stream = self._container.add_stream(
                "libmp3lame", rate=self._rate, layout="stereo")
            self._stream.bit_rate = 32_000
        samples = np.frombuffer(pcm[:len(pcm) // 4 * 4], dtype=np.int16).reshape(1, -1)
        if not samples.size:
            return
        frame = av.AudioFrame.from_ndarray(samples, format="s16", layout="stereo")
        frame.sample_rate = self._rate
        self._got_audio = True
        for packet in self._stream.encode(frame):
            self._container.mux(packet)

    async def finish(self) -> Optional[bytes]:
        """The MP3, or None. Call once the pipeline has ended."""
        # The last chunk is delivered by an event task the pipeline's end started.
        await asyncio.sleep(0.5)
        async with self._lock:
            if self._container is None or not self._got_audio:
                return None
            try:
                return await asyncio.to_thread(self._close)
            except Exception:
                logger.exception("whatsapp recording: finish failed corr=%s", self._corr)
                return None

    def _close(self) -> bytes:
        for packet in self._stream.encode(None):
            self._container.mux(packet)
        self._container.close()
        return self._buf.getvalue()

