"""Read aloud for course content: the learner listens to a lesson, or to the
part they selected.

The institute picks the voice in Student Display Settings (`readAloud`):

  FREE     the learner's own device speaks. Nothing reaches this service.
  NATURAL  Plivo voices (Sarvam for the languages Plivo does not speak).
  PREMIUM  Sarvam voices.

The setting is read here, never taken from the request: a learner cannot pick a
dearer voice than the institute chose, or any voice when it is off.

Audio is kept in the Live Tutor's prepared-voice cache, so a lesson is
synthesised once and every later listener plays the stored file. Only newly
made audio is charged, by its length.
"""
from __future__ import annotations

import asyncio
import hashlib
import logging
import re
from typing import Any, Dict, List, NamedTuple, Optional, Tuple

from .tutor import voice_cache
from .tutor.runtime.speech import cache_key, spoken_form

logger = logging.getLogger(__name__)

SETTING_KEY = "STUDENT_DISPLAY_SETTINGS"
FREE, NATURAL, PREMIUM = "FREE", "NATURAL", "PREMIUM"
TOOL_KEYS = {NATURAL: "read_aloud_natural", PREMIUM: "read_aloud_premium"}

# One request is one batch of sentences (the app asks for the next one while
# this one plays).
MAX_SEGMENTS = 12
MAX_SEGMENT_CHARS = 400
MAX_BATCH_CHARS = 1600
# New audio one learner may cause in a day: about 25 long lessons. Audio that is
# already stored does not count.
DAILY_NEW_CHARS = 120_000
CONCURRENCY = 4
PACE = "1.0"

# Letters of each Indian script → locale. Latin text is read as Indian English.
_SCRIPTS: Tuple[Tuple[str, str], ...] = (
    (r"[ऀ-ॿ]", "hi-IN"), (r"[ঀ-৿]", "bn-IN"), (r"[਀-੿]", "pa-IN"),
    (r"[઀-૿]", "gu-IN"), (r"[଀-୿]", "od-IN"), (r"[஀-௿]", "ta-IN"),
    (r"[ఀ-౿]", "te-IN"), (r"[ಀ-೿]", "kn-IN"), (r"[ഀ-ൿ]", "ml-IN"),
)
_LATIN = re.compile(r"[A-Za-z]")
_OTHER_LETTER = re.compile(r"[^\W\d_]")


class Choice(NamedTuple):
    tier: str
    gender: str


class Clip(NamedTuple):
    url: Optional[str]
    cached: bool
    provider: str
    chars: int
    key: str


def choice_from_setting(data: Optional[Dict[str, Any]]) -> Optional[Choice]:
    """The institute's voice, or None when read aloud is off (the default)."""
    block = (data or {}).get("readAloud")
    if not isinstance(block, dict) or block.get("enabled") is not True:
        return None
    tier = str(block.get("voice") or FREE).upper()
    gender = "male" if str(block.get("gender") or "").upper() == "MALE" else "female"
    return Choice(tier if tier in TOOL_KEYS else FREE, gender)


def language_of(text: str) -> Optional[str]:
    """Locale by script; None for a script none of these voices speaks."""
    best, count = None, 0
    for pattern, locale in _SCRIPTS:
        n = len(re.findall(pattern, text))
        if n > count:
            best, count = locale, n
    latin = len(_LATIN.findall(text))
    if best and count * 2 >= latin:
        return best
    if latin == 0 and _OTHER_LETTER.search(text):
        return None
    return "en-IN"


def voice_for(choice: Choice, locale: str) -> Tuple[str, str]:
    """(provider, voice) that speaks `locale` at the institute's quality."""
    from .voice_tts import PLIVO_VOICES, SARVAM_DEFAULT_FEMALE, plivo_available, plivo_voice_for

    if choice.tier == NATURAL and plivo_available():
        voice = plivo_voice_for("aman" if choice.gender == "male" else "meera", locale)
        spoken = PLIVO_VOICES[voice][2].split("-")[0]
        if spoken == locale.split("-")[0]:
            return "plivo", voice
    return "sarvam", SARVAM_DEFAULT_FEMALE if choice.gender == "female" else "shubh"


def clean_segments(segments: List[str]) -> List[str]:
    """Same length and order as the request: a blank one stays blank (silent)."""
    out: List[str] = []
    for s in segments[:MAX_SEGMENTS]:
        t = re.sub(r"\s+", " ", re.sub(r"[\x00-\x1f​-‏﻿]", " ", s or "")).strip()
        out.append(t[:MAX_SEGMENT_CHARS])
    return out


async def speak(text: str, choice: Choice, allow_new: bool = True) -> Clip:
    """One sentence → a playable url. url is None when it cannot be spoken (the
    app then uses the device's voice for it)."""
    from .voice_tts import SARVAM_DEFAULT_FEMALE, synthesize_speech

    locale = language_of(text) if text else None
    if not locale:
        return Clip(None, False, "", 0, "")
    provider, voice = voice_for(choice, locale)
    said = spoken_form(text, locale.split("-")[0])
    key = cache_key(provider, voice, locale, PACE, said)
    row = await asyncio.to_thread(voice_cache.lookup, key)
    if row is not None and row.url:
        return Clip(row.url, True, provider, 0, key)
    if not allow_new:
        return Clip(None, False, provider, 0, key)
    cover = SARVAM_DEFAULT_FEMALE if choice.gender == "female" else "shubh"
    try:
        audio, mime, used = await synthesize_speech(said, locale, voice, provider, pace=1.0, fallback_voice=cover)
    except Exception:  # noqa: BLE001 — one sentence must not fail the lesson
        logger.warning("read aloud: synthesis failed", exc_info=True)
        return Clip(None, False, provider, 0, key)
    if not audio:
        return Clip(None, False, used, 0, key)
    if used != provider:
        # Another engine covered for it: keep that audio under its own name, so
        # the right voice is made the next time.
        voice = cover
        key = cache_key(used, voice, locale, PACE, said)
    url = await voice_cache.store(key, provider=used, voice=voice, lang=locale, pace=PACE, text_=said,
                                  audio=audio, mime=mime)
    return Clip(url, False, used, len(said) if url else 0, key)


async def speak_all(segments: List[str], choice: Choice, allow_new: bool = True) -> List[Clip]:
    sem = asyncio.Semaphore(CONCURRENCY)

    async def one(text: str) -> Clip:
        async with sem:
            return await speak(text, choice, allow_new)

    return list(await asyncio.gather(*(one(t) for t in segments)))


def batch_key(clips: List[Clip], institute_id: str) -> str:
    """Two learners opening one lesson together pay for its audio once."""
    keys = "|".join(sorted(c.key for c in clips if c.chars))
    return "read_aloud:" + hashlib.sha256(f"{institute_id}|{keys}".encode("utf-8")).hexdigest()


__all__ = ["Choice", "Clip", "DAILY_NEW_CHARS", "FREE", "MAX_BATCH_CHARS", "MAX_SEGMENTS", "MAX_SEGMENT_CHARS", "NATURAL",
           "PREMIUM", "SETTING_KEY", "TOOL_KEYS", "batch_key", "choice_from_setting", "clean_segments", "language_of",
           "speak", "speak_all", "voice_for"]
