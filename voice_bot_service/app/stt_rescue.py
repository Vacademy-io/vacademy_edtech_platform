"""Second-chance transcription for a caller turn the streaming STT missed.

Why (owner, 2026-12-04, Kashi Institute's own test call): "AI is not able to
understand a clear 'haan'". The caller said "हाँ" twice and the bot answered
"माफ़ कीजिए, आवाज़ कट गई" twice. The timing record shows why: Sarvam's
streaming STT returned NOTHING for the first 0.28 s "हाँ" and the second one
3.9 s late — after the orphan re-ask (3.8 s) had already fired. Short answers
are where streaming misses (12-04: 10% of sub-0.6 s utterances never got a
transcript, vs 2% of longer ones) while Sarvam's one-shot REST STT transcribed
both clips correctly in ~0.3 s.

So: the caller's audio is kept in a short ring (CallerAudioRing, right after
transport.input). When a turn has had voice but no transcript ~1 s after the
caller stopped, run_bot sends that span to the REST endpoint; words that come
back are injected as the caller's final transcript, exactly as a late streaming
final would arrive. Nothing back → the orphan re-ask runs as before.
RescueDedup (right after the STT) drops the streaming final when it arrives
late with the same words, so the model never gets the answer twice.
"""
from __future__ import annotations

import io
import re
import time
import wave
from collections import deque
from typing import Optional, Tuple

import logging

logger = logging.getLogger(__name__)

SARVAM_STT_URL = "https://api.sarvam.ai/speech-to-text"
_RING_SECS = 12.0


def make_ring(max_secs: float = _RING_SECS):
    """Pass-through FrameProcessor that keeps the last `max_secs` of caller
    audio with wall-clock stamps. Forwards every frame FIRST, so it can never
    delay the audio path; any failure turns it off for the call."""
    from pipecat.frames.frames import InputAudioRawFrame
    from pipecat.processors.frame_processor import FrameProcessor

    class CallerAudioRing(FrameProcessor):
        def __init__(self):
            super().__init__()
            self._chunks: deque = deque()     # (t_end_wall, sample_rate, pcm)
            self._failed = False

        async def process_frame(self, frame, direction):
            await super().process_frame(frame, direction)
            await self.push_frame(frame, direction)
            if self._failed or not isinstance(frame, InputAudioRawFrame):
                return
            try:
                now = time.time()
                self._chunks.append((now, int(frame.sample_rate or 8000), bytes(frame.audio)))
                while self._chunks and now - self._chunks[0][0] > max_secs:
                    self._chunks.popleft()
            except Exception:
                logger.exception("stt-rescue: ring failed — off for this call")
                self._failed = True

        def slice(self, t0: float, t1: float) -> Tuple[bytes, int]:
            """Caller PCM whose chunks END inside [t0, t1] (wall clock)."""
            sr = 8000
            out = []
            for t_end, rate, pcm in list(self._chunks):
                if t0 <= t_end <= t1:
                    out.append(pcm)
                    sr = rate
            return b"".join(out), sr

    return CallerAudioRing()


def wav_bytes(pcm: bytes, sample_rate: int) -> bytes:
    buf = io.BytesIO()
    w = wave.open(buf, "wb")
    w.setnchannels(1)
    w.setsampwidth(2)
    w.setframerate(sample_rate)
    w.writeframes(pcm)
    w.close()
    return buf.getvalue()


_PUNCT = re.compile(r"[\s।.,!?;:'\"\-—–…]+")


def same_words(a: str, b: str) -> bool:
    """Equal ignoring case, spaces and punctuation ("हाँ।" == "हाँ")."""
    na = _PUNCT.sub("", (a or "").casefold())
    nb = _PUNCT.sub("", (b or "").casefold())
    return bool(na) and na == nb


# A short sound only the second listen heard must never DECIDE anything. On
# 2,321 such sounds from 2,000 recordings (2026-12-10): line noise and breaths
# come back as "हाँ।" (18 of 20 non-speech clips), and of 123 heard as "नहीं"
# only 100 were a no — 10 were a yes. "हेलो" was right 209 times in 213. So a
# yes or a no in it means: ask again. Anything else is answered.
_DECIDES = frozenset({
    "हाँ", "हां", "हा", "हूँ", "हूं", "हं", "ह", "जी", "हम्म", "हम", "अच्छा", "ओके", "ठीक", "बिल्कुल", "सही",
    "yes", "yeah", "yep", "ok", "okay", "hmm", "mhm", "uh", "um", "ah", "ji", "haan", "han", "ha",
    "achha", "acha", "theek", "thik", "sure",
    "नहीं", "नही", "नहि", "ना", "न", "मत", "नो", "no", "not", "nahi", "nahin", "na", "nope",
    "लेना", "लेनी", "लेंगे", "करना", "करेंगे", "चाहते", "चाहती", "चाहिए",
})
_SOUNDS_ONLY = frozenset({"है", "हैं", "हो", "ए", "ओ", "आ", "तो", "hai"})


def decides_yes_or_no(text: str) -> bool:
    """Does it hold a yes or a no, or no real word at all? PURE. True = not to
    be taken as the caller's words when nothing but the second listen heard it."""
    words = [w for w in _PUNCT.split((text or "").casefold()) if w]
    return all(w in _SOUNDS_ONLY for w in words) or any(w in _DECIDES for w in words)


def rescue_language(stt_lang: Optional[str]) -> str:
    """Sarvam REST language_code for the agent's STT language ("hi-IN"…);
    "unknown" lets Sarvam detect it."""
    tag = (stt_lang or "").strip()
    return tag if re.fullmatch(r"[a-z]{2}-IN", tag) else "unknown"


async def transcribe(pcm: bytes, sample_rate: int, *, api_key: str, model: str,
                     language: str, timeout: float, session=None) -> str:
    """One-shot Sarvam STT of a short clip. "" on any failure — a rescue that
    fails must leave the call exactly as it was."""
    if not pcm or not api_key:
        return ""
    import aiohttp
    own = session is None
    sess = session or aiohttp.ClientSession()
    try:
        form = aiohttp.FormData()
        form.add_field("file", wav_bytes(pcm, sample_rate), filename="turn.wav",
                       content_type="audio/wav")
        form.add_field("model", model)
        form.add_field("language_code", language)
        async with sess.post(SARVAM_STT_URL, data=form,
                             headers={"api-subscription-key": api_key},
                             timeout=aiohttp.ClientTimeout(total=timeout)) as r:
            if r.status != 200:
                logger.warning("stt-rescue: sarvam HTTP %s %s", r.status, (await r.text())[:160])
                return ""
            data = await r.json()
            return (data.get("transcript") or "").strip() if isinstance(data, dict) else ""
    except Exception as e:
        logger.warning("stt-rescue: sarvam request failed: %s", e)
        return ""
    finally:
        if own:
            await sess.close()


def make_dedup():
    """FrameProcessor for right after the STT: drops a final transcript that
    repeats, within `window` seconds, the words a rescue already injected."""
    from pipecat.frames.frames import InterimTranscriptionFrame, TranscriptionFrame
    from pipecat.processors.frame_processor import FrameProcessor

    class RescueDedup(FrameProcessor):
        def __init__(self):
            super().__init__()
            self._rescued: Optional[str] = None
            self._until = 0.0

        def note_rescued(self, text: str, window: float = 8.0):
            self._rescued = text
            self._until = time.time() + window

        async def process_frame(self, frame, direction):
            await super().process_frame(frame, direction)
            if (self._rescued and isinstance(frame, TranscriptionFrame)
                    and not isinstance(frame, InterimTranscriptionFrame)
                    and not getattr(frame, "_vac_rescue", False)):
                if time.time() <= self._until and same_words(frame.text, self._rescued):
                    logger.info("stt-rescue: late streaming final %r matches the rescue — dropped",
                                (frame.text or "")[:40])
                    self._rescued = None
                    return
                if time.time() > self._until:
                    self._rescued = None
            await self.push_frame(frame, direction)

    return RescueDedup()


def rescue_frame(text: str, language=None):
    """The caller's rescued words as a FINAL transcript, flagged so the dedup
    lets it through."""
    from datetime import datetime, timezone
    from pipecat.frames.frames import TranscriptionFrame
    f = TranscriptionFrame(text, "", datetime.now(timezone.utc).isoformat(), language=language)
    f.finalized = True
    f._vac_rescue = True
    return f
