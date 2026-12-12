"""A WhatsApp call end to end over real WebRTC: a stand-in for Meta offers, the
service answers, the real pipeline (run_bot) talks, and the call ends from either
side. Only the paid vendors and admin_core are replaced."""
import asyncio
import fractions
import io
import json
import time
from pathlib import Path

import av
import httpx
import numpy as np
import pytest
import pytest_asyncio
from aiortc import RTCPeerConnection, RTCSessionDescription
from aiortc.mediastreams import AudioStreamTrack

from pipecat.processors.frame_processor import FrameProcessor

from app import admin_core, main, whatsapp_call
from sim import timing

# Taken at import, before any test runs: test_call_behavior._no_repeat replaces this with a
# no-op for the rest of the session, and a real pipeline then plays nothing.
_REAL_PROCESS_FRAME = FrameProcessor.process_frame

SECRET = "test-secret"
CTX = Path(timing.__file__).parent / "fixtures" / "yoga_agent_context.json"


class _CallerMic(AudioStreamTrack):
    """48 kHz caller audio: silence, then 1.5 s of tone from `speak_at`."""

    def __init__(self, speak_at: float):
        super().__init__()
        self._n, self._t0, self._at = 0, None, speak_at

    async def recv(self):
        size = 960
        if self._t0 is None:
            self._t0 = time.time()
        await asyncio.sleep(max(0, self._t0 + self._n / 48000 - time.time()))
        t = (np.arange(size) + self._n) / 48000
        on = self._at <= t[0] < self._at + 1.5
        pcm = (8000 * np.sin(2 * np.pi * 300 * t) if on else np.zeros(size)).astype(np.int16)
        frame = av.AudioFrame.from_ndarray(pcm.reshape(1, -1), format="s16", layout="mono")
        frame.sample_rate, frame.pts = 48000, self._n
        frame.time_base = fractions.Fraction(1, 48000)
        self._n += size
        return frame


class _Meta:
    """Meta's side of one call, plus the admin_core state it drives."""

    def __init__(self, speak_at=4.0):
        self.pc = RTCPeerConnection()
        self.pc.addTrack(_CallerMic(speak_at))
        self.heard = []          # (seconds since accept, peak)
        self.accepted_at = None
        self.ended = False
        self.hangups, self.reports, self.recordings = [], [], []

        @self.pc.on("track")
        def _on_track(track):
            self._listen = asyncio.ensure_future(self._pull(track))

    async def _pull(self, track):
        while True:
            try:
                frame = await track.recv()
            except Exception:
                return
            peak = int(np.abs(frame.to_ndarray().astype(np.int32)).max())
            if self.accepted_at is not None:
                self.heard.append((time.time() - self.accepted_at, peak))

    async def offer(self):
        await self.pc.setLocalDescription(await self.pc.createOffer())
        return self.pc.localDescription.sdp

    async def accept(self, sdp, after=0.0):
        await self.pc.setRemoteDescription(RTCSessionDescription(sdp=sdp, type="answer"))
        await asyncio.sleep(after)
        self.accepted_at = time.time()


@pytest_asyncio.fixture
async def meta(monkeypatch):
    m = _Meta()
    ctx = json.loads(CTX.read_text())
    ctx["agent"]["speech_cache_mode"] = "OFF"

    async def context(corr, agent):
        return {**ctx, "corr": corr}

    async def state(corr):
        return {"accepted": m.accepted_at is not None, "ended": m.ended}

    async def hangup(corr, reason):
        m.hangups.append(reason)

    async def recording(corr, mp3):
        m.recordings.append(mp3)
        return True

    async def report(outcome, call_uuid):
        m.reports.append((outcome, call_uuid))
        return True

    real_run_bot = main.run_bot

    async def run_bot(*a, **k):
        scenario = timing.Scenario(key="wa", caller=[], replies=["Thanks for calling."] * 5,
                                   checks=lambda r: [])
        line = timing.Line()
        line.vendor_finals, line.stt_server = [], None
        _, providers = timing.build(scenario, line, False, False)
        return await real_run_bot(*a, **k, providers=providers)

    monkeypatch.setattr(FrameProcessor, "process_frame", _REAL_PROCESS_FRAME)
    monkeypatch.setattr(admin_core, "get_call_context", context)
    monkeypatch.setattr(admin_core, "whatsapp_call_state", state)
    monkeypatch.setattr(admin_core, "whatsapp_hangup", hangup)
    monkeypatch.setattr(admin_core, "whatsapp_recording", recording)
    monkeypatch.setattr(main, "build_and_post_report", report)
    monkeypatch.setattr(main, "run_bot", run_bot)
    monkeypatch.setattr(main, "_internal_ok",
                        lambda r: r.headers.get("x-voice-bot-token") == SECRET)
    monkeypatch.setattr(whatsapp_call, "_STUN", "")
    monkeypatch.setattr(whatsapp_call, "POLL_SECS", 0.3)
    main.app.state.http_session = None
    yield m
    # Even when a test fails midway: stop Meta's side and any call still running, or the
    # event loop never closes.
    m.ended = True
    await m.pc.close()
    running = list(main._whatsapp_tasks)
    for task in running:
        task.cancel()
    if running:
        await asyncio.wait(running, timeout=5)


async def _post(body, token=SECRET):
    async with httpx.AsyncClient(transport=httpx.ASGITransport(app=main.app),
                                 base_url="http://bot") as c:
        return await c.post("/voice-bot-service/internal/whatsapp/offer", json=body,
                            headers={"X-Voice-Bot-Token": token})


async def _until(cond, secs):
    end = time.time() + secs
    while time.time() < end:
        if cond():
            return True
        await asyncio.sleep(0.05)
    return False


async def test_the_bot_answers_greets_records_and_frees_the_line(meta):
    r = await _post({"corr": "c1", "agent": "a", "callId": "wacid.X", "record": True,
                     "sdp": await meta.offer()})
    assert r.status_code == 200, r.text
    assert "a=fingerprint:sha-256" in r.json()["sdp"]
    assert "sha-384" not in r.json()["sdp"] and "sha-512" not in r.json()["sdp"]
    assert main._active_calls == 1
    await meta.accept(r.json()["sdp"], after=1.0)

    assert await _until(lambda: any(p > 500 for _, p in meta.heard), 12), "the caller heard nothing"
    await asyncio.sleep(8)

    meta.ended = True                       # the caller hangs up; Meta tells admin_core
    assert await _until(lambda: main._active_calls == 0, 20), "the line was never freed"
    assert meta.hangups and meta.hangups[0] == "completed"
    (outcome, call_uuid), = meta.reports
    assert call_uuid is None  # WhatsApp's own id does not fit the report
    assert any(t["role"] == "assistant" for t in outcome.transcript)

    mp3, = meta.recordings
    with av.open(io.BytesIO(mp3)) as c:
        pcm = np.concatenate([f.to_ndarray() for f in c.decode(audio=0)], axis=1)
        rate = c.streams.audio[0].rate
    if pcm.shape[0] == 1:
        pcm = pcm.reshape(-1, 2).T
    pcm = np.abs(pcm.astype(np.float32)) / (1 if np.abs(pcm).max() <= 1.5 else 32768)
    assert pcm[0].max() > 0.05, "the caller is not in the left channel"
    assert pcm[1].max() > 0.02, "the bot is not in the right channel"
    call_secs = outcome.ended_at - outcome.connected_at
    assert abs(pcm.shape[1] / rate - call_secs) < 2.5, (pcm.shape[1] / rate, call_secs)
    await meta.pc.close()


async def test_a_call_meta_never_accepts_is_given_up_without_a_report(meta, monkeypatch):
    real = whatsapp_call.wait_until_accepted
    monkeypatch.setattr(whatsapp_call, "wait_until_accepted", lambda corr: real(corr, 0.5))
    r = await _post({"corr": "c2", "sdp": await meta.offer()})
    assert r.status_code == 200
    assert await _until(lambda: main._active_calls == 0, 5)
    assert meta.hangups == ["not_accepted"] and not meta.reports
    await meta.pc.close()


async def test_bad_requests_never_take_a_slot(meta, monkeypatch):
    sdp = await meta.offer()
    assert (await _post({"corr": "c", "sdp": sdp}, token="wrong")).status_code == 403
    assert (await _post({"corr": "c", "sdp": "hello"})).status_code == 400
    assert (await _post({"sdp": sdp})).status_code == 400
    monkeypatch.setattr(main, "_active_calls", main.get_settings().max_concurrent_calls)
    assert (await _post({"corr": "c", "sdp": sdp})).status_code == 503
    monkeypatch.setattr(main, "_active_calls", 0)

    async def boom(corr, agent):
        raise RuntimeError("unknown call")
    monkeypatch.setattr(admin_core, "get_call_context", boom)
    assert (await _post({"corr": "c", "sdp": sdp})).status_code == 502
    assert main._active_calls == 0
    await meta.pc.close()
