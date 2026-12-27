"""The class teacher's voice: a piece of a line in, raw sound out.

The same engines, voices, speed and cache as the one-to-one tutor
(`routers/tutor_ws.py`), so a line prepared for a lesson is not paid for
again in a class. What differs is the end: a class needs raw sound (16-bit,
one channel, 24 kHz) to hand to the room, not a file for a browser.

Order for every piece: this class's own memory -> the prepared voice store
(made when the lesson was compiled, or by an earlier lesson or class) -> the
engine, live. Whatever the engine makes is added to the store.
"""
from __future__ import annotations

import asyncio
import io
import logging
import shutil
import wave
from collections import OrderedDict
from typing import Any, Awaitable, Callable, Dict, Optional, Tuple

from ...voice_tts import (
    SARVAM_DEFAULT_FEMALE, SMALLEST_DEFAULT_VOICE, plivo_available, sarvam_speaker, smallest_available,
    synthesize_speech,
)
from .. import languages as tutor_langs
from .. import voice_cache
from ..runtime.speech import cache_key, effective_pace, spoken_form
from . import billing

logger = logging.getLogger(__name__)

SAMPLE_RATE = 24000
BYTES_PER_SECOND = SAMPLE_RATE * 2
# The engines the server can speak with (the one-to-one tutor's list).
SERVER_TTS_PROVIDERS = ("plivo", "smallest", "sarvam", "google", "edge")
DECODE_TIMEOUT_SECONDS = 20
MEMORY_MAX_SECONDS = 240          # raw sound kept in memory per class, oldest dropped first

Synth = Callable[..., Awaitable[Tuple[bytes, str, str]]]


def seconds_of(pcm: bytes) -> float:
    return len(pcm) / BYTES_PER_SECOND


def _wav_fast_path(audio: bytes) -> Optional[bytes]:
    """A WAV that is already 16-bit, one channel, 24 kHz needs no converter."""
    if audio[:4] != b"RIFF" or audio[8:12] != b"WAVE":
        return None
    try:
        with wave.open(io.BytesIO(audio), "rb") as w:
            if w.getnchannels() == 1 and w.getsampwidth() == 2 and w.getframerate() == SAMPLE_RATE \
                    and w.getcomptype() == "NONE":
                return w.readframes(w.getnframes())
    except Exception:  # noqa: BLE001
        return None
    return None


async def to_pcm(audio: bytes) -> Optional[bytes]:
    """Any sound the engines or the store give us (WAV, mp3) -> raw 16-bit
    mono 24 kHz. None when it cannot be read."""
    if not audio:
        return None
    fast = _wav_fast_path(audio)
    if fast is not None:
        return fast
    ffmpeg = shutil.which("ffmpeg")
    if not ffmpeg:
        logger.warning("class voice: no ffmpeg to convert the teacher's voice")
        return None
    try:
        proc = await asyncio.create_subprocess_exec(
            ffmpeg, "-nostdin", "-loglevel", "error", "-i", "pipe:0", "-f", "s16le", "-acodec", "pcm_s16le",
            "-ac", "1", "-ar", str(SAMPLE_RATE), "pipe:1",
            stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        try:
            out, err = await asyncio.wait_for(proc.communicate(input=audio), timeout=DECODE_TIMEOUT_SECONDS)
        except asyncio.TimeoutError:
            proc.kill()
            return None
        if proc.returncode != 0 or not out:
            logger.warning("class voice: converter failed: %s", (err or b"")[:200].decode("utf-8", "replace"))
            return None
        return out[:len(out) - (len(out) % 2)]
    except Exception:  # noqa: BLE001
        logger.warning("class voice: converting the teacher's voice failed", exc_info=True)
        return None


class ClassVoice:
    """The voice of one class. `pcm(piece)` returns the sound of one piece of
    a line, or None when no engine could make it (the class then shows the
    caption and waits a reading pause)."""

    def __init__(self, *, class_id: str, institute_id: str, lang: str, provider: Optional[str],
                 voice: Optional[str], base_pace: float = 1.0, synth: Optional[Synth] = None,
                 use_store: bool = True) -> None:
        provider = (provider or "sarvam").strip().lower()
        if provider not in SERVER_TTS_PROVIDERS or (provider == "smallest" and not smallest_available()) \
                or (provider == "plivo" and not plivo_available()):
            provider = "sarvam"
        self.class_id, self.institute_id, self.lang = class_id, institute_id, lang
        self.provider, self._voice_setting = provider, voice
        self.base_pace = float(base_pace or 1.0)
        self._synth: Synth = synth or synthesize_speech
        self._use_store = use_store
        self._memory: "OrderedDict[str, bytes]" = OrderedDict()
        self._memory_bytes = 0
        self._inflight: Dict[str, "asyncio.Future"] = {}
        # Pieces another engine had to make: where their sound is kept (for the recording).
        self._stood_in: Dict[str, str] = {}
        self._background: set = set()
        self.stats = {"memory": 0, "prepared": 0, "live": 0, "failed": 0, "chars_live": 0}

    @property
    def locale(self) -> str:
        return tutor_langs.LOCALES.get(self.lang, "en-IN")

    def voice_name(self) -> str:
        # The teacher is female by default (owner decision); a name the engine
        # does not serve falls back to it. Same rule as the one-to-one tutor.
        if self.provider == "sarvam":
            return sarvam_speaker(self._voice_setting, SARVAM_DEFAULT_FEMALE)
        if self.provider == "smallest":
            return (self._voice_setting or SMALLEST_DEFAULT_VOICE).strip()
        return tutor_langs.tutor_voice_for(self.provider, self._voice_setting, self.lang)

    def _key(self, piece: str, voice: str) -> Tuple[str, str, float]:
        pace = effective_pace(self.base_pace, "normal", piece)
        spoken = spoken_form(piece, self.lang)      # what the engine hears: "9/16" as "9 by 16"
        return cache_key(self.provider, voice, self.locale, str(pace), spoken), spoken, pace

    def kept_as(self, piece: str) -> Optional[str]:
        """Where the sound of this piece is in the prepared voice store: what a
        recording of the class plays when it comes to this line."""
        piece = (piece or "").strip()
        if not piece or not self._use_store:
            return None
        key = self._key(piece, self.voice_name())[0]
        return self._stood_in.get(key, key)

    def _remember(self, key: str, pcm: bytes) -> None:
        if key in self._memory:
            self._memory.move_to_end(key)
            return
        self._memory[key] = pcm
        self._memory_bytes += len(pcm)
        while self._memory_bytes > MEMORY_MAX_SECONDS * BYTES_PER_SECOND and len(self._memory) > 1:
            _k, old = self._memory.popitem(last=False)
            self._memory_bytes -= len(old)

    def _later(self, coro: Any) -> None:
        task = asyncio.ensure_future(coro)
        self._background.add(task)
        task.add_done_callback(self._background.discard)

    async def _usage(self, **kw: Any) -> None:
        await asyncio.to_thread(billing.record_voice, kind="tts", class_id=self.class_id,
                                institute_id=self.institute_id, language=self.locale, **kw)

    async def pcm(self, piece: str) -> Optional[bytes]:
        piece = (piece or "").strip()
        if not piece:
            return None
        voice = self.voice_name()
        key, spoken, pace = self._key(piece, voice)
        got = self._memory.get(key)
        if got is not None:
            self._memory.move_to_end(key)
            self.stats["memory"] += 1
            return got
        running = self._inflight.get(key)
        if running is not None:
            try:
                return await asyncio.shield(running)
            except Exception:  # noqa: BLE001
                return None
        fut: "asyncio.Future" = asyncio.get_running_loop().create_future()
        self._inflight[key] = fut
        pcm: Optional[bytes] = None
        try:
            pcm = await self._make(key, piece, spoken, pace, voice)
            if pcm:
                self._remember(key, pcm)
            else:
                self.stats["failed"] += 1
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.warning("class %s: making the voice failed", self.class_id, exc_info=True)
            self.stats["failed"] += 1
        finally:
            self._inflight.pop(key, None)
            if not fut.done():
                fut.set_result(pcm)
        return pcm

    async def _make(self, key: str, piece: str, spoken: str, pace: float, voice: str) -> Optional[bytes]:
        if self._use_store:
            row = await asyncio.to_thread(voice_cache.lookup, key)
            prepared = await voice_cache.fetch(row.url) if row is not None else None
            if prepared:
                pcm = await to_pcm(prepared)
                if pcm:
                    self.stats["prepared"] += 1
                    self._later(self._usage(characters=len(piece), provider=self.provider, voice=voice, cached=True))
                    return pcm
        audio, mime, provider_used = await self._synth(
            text=spoken, language=self.locale, voice=voice, provider=self.provider, pace=pace,
            fallback_voice=SARVAM_DEFAULT_FEMALE)
        if not audio:
            return None
        # Only made sound costs money; a failed engine is not usage.
        self.stats["live"] += 1
        self.stats["chars_live"] += len(piece)
        self._later(self._usage(characters=len(piece), provider=provider_used, voice=voice))
        if self._use_store:
            kept = key
            if provider_used != self.provider:
                # Not the voice this line should have: kept beside it, only for this class's recording.
                kept = self._stood_in[key] = cache_key(provider_used, "stood-in", self.locale, str(pace), spoken)
            self._later(voice_cache.store(kept, provider=provider_used, voice=voice, lang=self.locale,
                                          pace=str(pace), text_=spoken, audio=audio, mime=mime))
        return await to_pcm(audio)


__all__ = ["BYTES_PER_SECOND", "ClassVoice", "SAMPLE_RATE", "seconds_of", "to_pcm"]
