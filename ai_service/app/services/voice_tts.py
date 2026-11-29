"""
Text-to-speech engines for the learner voice call.

The call used to be hard-wired to Sarvam. The engine is now a platform setting
(`chatbot.voice.tts_provider`, set from the super-admin portal) and this module
is the one place that knows how to drive each one.

Every engine returns a complete, independently playable audio file plus its
MIME type — the browser decodes each spoken segment on its own, so WAV from
Sarvam and MP3 from Google/Edge are equally fine. A failing engine falls back to
Sarvam for that line: a misconfigured vendor must degrade to a different voice,
never to a silent call.
"""
from __future__ import annotations

import asyncio
import json
import logging
import os
import re
from typing import Any, Dict, List, Optional, Tuple

from .sarvam_service import SarvamService

logger = logging.getLogger(__name__)

# Voices proven on the AI-calling side (voice_bot_service config) plus Edge's
# published Indian-locale neural voices. Chirp3-HD voice names are shared across
# Google locales, so the same suffix works for every language we offer.
_GOOGLE_DEFAULT_SUFFIX = "Chirp3-HD-Achird"
_EDGE_DEFAULT_VOICES = {
    "en-IN": "en-IN-NeerjaNeural",
    "hi-IN": "hi-IN-SwaraNeural",
    "bn-IN": "bn-IN-TanishaaNeural",
    "ta-IN": "ta-IN-PallaviNeural",
    "te-IN": "te-IN-ShrutiNeural",
    "kn-IN": "kn-IN-SapnaNeural",
    "ml-IN": "ml-IN-SobhanaNeural",
    "mr-IN": "mr-IN-AarohiNeural",
    "gu-IN": "gu-IN-DhwaniNeural",
}

# Smallest.ai Lightning v3.1 (owner's choice for the tutor: cloning, rates).
# REST synthesis (docs.smallest.ai, model card lightning-v-3-1) and the
# instant voice-clone API (docs.smallest.ai/waves/documentation/voice-cloning).
SMALLEST_TTS_URL = "https://api.smallest.ai/waves/v1/tts"
SMALLEST_CLONE_URL = "https://api.smallest.ai/waves/v1/voice-cloning"
SMALLEST_MODEL = "lightning_v3.1"
SMALLEST_DEFAULT_VOICE = os.environ.get("SMALLEST_VOICE") or "nirupma"
SMALLEST_LANG = {"en-IN": "en", "hi-IN": "hi", "ta-IN": "ta", "te-IN": "te", "kn-IN": "kn", "ml-IN": "ml",
                 "mr-IN": "mr", "gu-IN": "gu", "bn-IN": "bn", "pa-IN": "pa"}


def smallest_available() -> bool:
    return bool(os.environ.get("SMALLEST_API_KEY"))


# Plivo TTS, model koyal-v1 (owner 2026-11-29: Meera is the tutor's default
# voice, as on AI calling). Batch REST, documented at
# plivo.com/docs/models/text-to-speech/api/batch (read 2026-11-29).
# Authenticated with the Plivo account's Auth ID / Auth Token (HTTP Basic).
PLIVO_TTS_URL = os.environ.get("PLIVO_TTS_HTTP_URL") or "https://api.plivo.com"
PLIVO_TTS_MODEL = "koyal-v1"
PLIVO_DEFAULT_VOICE = "meera"
# name → (vendor voice id, gender, language). Same table as the voice bot's
# voice_bot_service/app/plivo_tts.py (PLIVO_VOICES): keep the two in step.
# Every Plivo voice speaks ONE language (Meera: Hindi only); asking a voice
# for another language is a 400, so the tutor picks a voice per language.
PLIVO_VOICES: Dict[str, Tuple[str, str, str]] = {
    "meera": ("6uWzc4xFj31t4jNJUaED", "female", "hi"),
    "ritika": ("Hiqcy02wuf8a4sCMcdNO", "female", "hi"),
    "aman": ("OmziUEKO4d83QuGMo3bP", "male", "hi"),
    "ishaan": ("nzWUWk5ShuIYGSosxESk", "male", "hi"),
    "nisha": ("H25SvwivznBqsIx1R7hX", "female", "en-IN"),
    "prerna": ("3gVUACYdS3ibtu8qPruB", "female", "en-IN"),
    "aarav": ("vGOW5Fzss7kzS9IxCObo", "male", "en-IN"),
    "karan": ("34AUgJTl9p1TLO99Mc7E", "male", "en-IN"),
    "allison": ("GhXTeeZNT1zacg9RUbXa", "female", "en-US"),
    "hailey": ("lC7qzMoRE7SSjaNCVeff", "female", "en-US"),
    "garrett": ("P2WNP5RVUP1t6dK9PY52", "male", "en-US"),
    "terrell": ("ieA6hQ563LgXTiOgy6kz", "male", "en-US"),
    "travis": ("Ak70ycoSdDYbeq5sAXsc", "male", "en-US"),
    "eleanor": ("Ic0DJ4TLN1ELIYmzwi6H", "female", "en-GB"),
    "poppy": ("0isEP1KMeZPsGSP5qj2A", "female", "en-GB"),
    "archie": ("zYmyWxqLSdlQ0MA4AQEV", "male", "en-GB"),
    "tahlia": ("S4OkXYkfzKK9f6wzmQ0X", "female", "en-AU"),
    "debasmita": ("cZncSKHriH32h4IKwAF1", "female", "bn"),
    "ishani": ("GKrPm1RIxbJRv4yYqAxX", "female", "bn"),
    "subhankar": ("vxMrWeHTjRflUziEla6E", "male", "bn"),
    "nandhini": ("wDPugzmr5HSlFv9MaXk0", "female", "ta"),
    "kathir": ("4YwYWODqig98puWmLYRz", "male", "ta"),
    "abhiram": ("v2jq1LG20JPbAVrlTWmZ", "male", "te"),
    "pavan": ("cXEjlQTYG6DCOlWVjGe9", "male", "te"),
    "sanika": ("KCWPtNGDMOQ5bI9SiaIm", "female", "mr"),
    "shravani": ("WqKlYdzJonf6PWElzV6a", "female", "mr"),
    "akshay": ("KYAauPOeeH6Xkcy9YBA7", "male", "mr"),
    "mandar": ("nBMKcKglpeBGawQWLrOa", "male", "mr"),
    "hiren": ("xHCIssLpg7mFHuxJAl5D", "male", "gu"),
    "nirav": ("9ZCJ1Lca7nXQprCrubMG", "male", "gu"),
    "bhavana": ("iNhbJlZPe4LFctxRtJPD", "female", "kn"),
    "spoorthi": ("Ba1rbMwhlf3aXyxKB99Q", "female", "kn"),
    "pradeep": ("JlZpUKXSnAs3C1qmfJR8", "male", "kn"),
}
# The teacher's voice for a language when the picked one cannot speak it
# (female, as the tutor's teacher is by default): Meera for Hindi, Nisha for
# Indian English, and the first listed female voice elsewhere.
PLIVO_DEFAULT_BY_LANG = {"hi": "meera", "en-IN": "nisha"}
_PLIVO_LANG_NAMES = {"hi": "hindi", "en-IN": "english", "en-US": "english", "en-GB": "english", "en-AU": "english",
                     "bn": "bengali", "ta": "tamil", "te": "telugu", "mr": "marathi", "gu": "gujarati", "kn": "kannada"}
# Plivo's pace range; anything outside it is a 400.
_PLIVO_PACE = (0.7, 1.2)


def plivo_available() -> bool:
    return bool(os.environ.get("PLIVO_TTS_AUTH_ID") and os.environ.get("PLIVO_TTS_AUTH_TOKEN"))


def _plivo_lang_of(locale_: str) -> str:
    """Plivo's language code for a tutor locale ("hi-IN" → "hi", "en-IN" kept)."""
    loc = (locale_ or "en-IN").strip()
    return loc if loc.startswith("en-") else loc.split("-")[0].lower()


def plivo_voice_for(voice: Optional[str], locale_: str) -> str:
    """A Plivo voice that speaks `locale_`: the picked one when it does, else
    a voice of the same gender in that language (the teacher stays female or
    male across the lesson's two languages), else the language's default.
    English lessons with Meera picked speak English with Nisha."""
    lang = _plivo_lang_of(locale_)
    if lang.startswith("en-") and lang not in ("en-IN", "en-US", "en-GB", "en-AU"):
        lang = "en-IN"
    v = (voice or "").strip().lower()
    picked = PLIVO_VOICES.get(v)
    if picked and (picked[2] == lang or (lang.startswith("en-") and picked[2].startswith("en-"))):
        return v
    gender = picked[1] if picked else "female"
    default = PLIVO_DEFAULT_BY_LANG.get(lang)
    if default and PLIVO_VOICES[default][1] == gender:
        return default
    same = [n for n, (_id, g, l) in PLIVO_VOICES.items() if l == lang and g == gender]
    if same:
        return same[0]
    any_ = [n for n, (_id, _g, l) in PLIVO_VOICES.items() if l == lang]
    return default or (any_[0] if any_ else PLIVO_DEFAULT_VOICE)


def plivo_voice_catalogue() -> List[Dict[str, Any]]:
    return [{"id": n, "name": n.capitalize(), "gender": g, "languages": [_PLIVO_LANG_NAMES.get(l, l)], "locale": l}
            for n, (_id, g, l) in PLIVO_VOICES.items()]


# Smallest's `speed` is not the ratio it names. Measured 2026-09-04 on
# lightning_v3.1 / nirupma with a 6.9 s sentence (speed → actual duration
# ratio): 0.9 only made it 4% longer, 0.8 16%, while 1.25 made it 17% shorter.
# The pace an admin picks is the ratio they expect, so it is mapped through
# this table (piecewise-linear inverse) before it becomes the engine's speed.
_SMALLEST_SPEED_TABLE = (  # (engine speed, measured duration ratio)
    (0.5, 0.55), (0.6, 0.67), (0.7, 0.77), (0.8, 0.86), (0.9, 0.96), (1.0, 1.0),
    (1.25, 1.21), (1.5, 1.45), (1.75, 1.68), (2.0, 1.96),
)


def smallest_speed_for_ratio(ratio: float) -> float:
    """Engine `speed` that yields the wanted duration ratio (1.0 = natural)."""
    r = max(_SMALLEST_SPEED_TABLE[0][1], min(_SMALLEST_SPEED_TABLE[-1][1], float(ratio)))
    for (s0, r0), (s1, r1) in zip(_SMALLEST_SPEED_TABLE, _SMALLEST_SPEED_TABLE[1:]):
        if r0 <= r <= r1:
            if r1 == r0:
                return s0
            return round(s0 + (s1 - s0) * (r - r0) / (r1 - r0), 3)
    return 1.0


_smallest_voice_cache: Dict[str, Any] = {"at": 0.0, "voices": []}


async def list_smallest_voices() -> List[Dict[str, Any]]:
    """Smallest lightning_v3.1 voice catalogue (234 voices; cached an hour):
    [{id, name, gender, languages, age, accent}]."""
    import time as _time
    import httpx

    key = os.environ.get("SMALLEST_API_KEY", "")
    if not key:
        return []
    if _smallest_voice_cache["voices"] and _time.time() - _smallest_voice_cache["at"] < 3600:
        return list(_smallest_voice_cache["voices"])
    async with httpx.AsyncClient(timeout=30.0) as client:
        r = await client.get("https://api.smallest.ai/waves/v1/lightning-v3.1/get_voices",
                             headers={"Authorization": f"Bearer {key}"})
        if r.status_code >= 400:
            raise RuntimeError(f"Smallest voices {r.status_code}: {r.text[:200]}")
        payload = r.json()
    items = payload.get("voices") if isinstance(payload, dict) else payload
    out: List[Dict[str, Any]] = []
    for v in items or []:
        if not isinstance(v, dict) or not v.get("voiceId"):
            continue
        tags = v.get("tags") or {}
        out.append({
            "id": str(v["voiceId"]), "name": v.get("displayName") or v["voiceId"],
            "gender": (tags.get("gender") or "").lower() or None,
            "languages": [str(x).lower() for x in (tags.get("language") or [])],
            "age": tags.get("age") or None, "accent": tags.get("accent") or None,
        })
    out.sort(key=lambda x: ((x["gender"] or "z"), x["name"].lower()))
    _smallest_voice_cache.update(at=_time.time(), voices=out)
    return list(out)


SARVAM_FEMALE = {"ritu", "priya", "neha", "pooja", "simran", "kavya", "ishita", "shreya", "roopa", "tanya", "shruti",
                 "suhani", "kavitha", "rupali"}


def sarvam_voice_catalogue() -> List[Dict[str, Any]]:
    return [{"id": v, "name": v.capitalize(), "gender": "female" if v in SARVAM_FEMALE else "male",
             "languages": ["english", "hindi"]}
            for v in sorted(SARVAM_V3_SPEAKERS, key=lambda x: (x not in SARVAM_FEMALE, x))]


TTS_PROVIDERS: Dict[str, Dict[str, Any]] = {
    "plivo": {
        "label": "Plivo Koyal (Meera)",
        "note": "One language per voice: Meera reads Hindi, Nisha English (picked per line). Needs PLIVO_TTS_AUTH_ID and PLIVO_TTS_AUTH_TOKEN on ai-service.",
    },
    "smallest": {
        "label": "Smallest.ai Lightning v3.1",
        "note": "Indian-language specialist with instant voice cloning; needs SMALLEST_API_KEY on ai-service.",
    },
    "sarvam": {
        "label": "Sarvam Bulbul v3",
        "note": "Indian-language specialist; uses the institute's configured voice.",
    },
    "google": {
        "label": "Google Cloud Chirp3-HD",
        "note": "Needs GOOGLE_APPLICATION_CREDENTIALS_JSON on ai-service (same as the video pipeline).",
    },
    "edge": {
        "label": "Microsoft Edge neural (free)",
        "note": "No key and no per-character charge; quality a notch below the paid engines.",
    },
}


# Speakers Sarvam's bulbul:v3 accepts (its 400 lists them). Any other name —
# a v2 voice such as "anushka", a Smallest.ai voice typed into the admin card
# — is silently replaced, because a wrong speaker means a SILENT lesson.
SARVAM_V3_SPEAKERS = frozenset({
    "aditya", "ritu", "ashutosh", "priya", "neha", "rahul", "pooja", "rohan", "simran", "kavya", "amit", "dev",
    "ishita", "shreya", "ratan", "varun", "manan", "sumit", "roopa", "kabir", "aayan", "shubh", "advait", "anand",
    "tanya", "tarun", "sunny", "mani", "gokul", "vijay", "shruti", "suhani", "mohit", "kavitha", "rehan", "soham",
    "rupali",
})
SARVAM_DEFAULT_FEMALE = "priya"


def sarvam_speaker(voice: Optional[str], default: str = "shubh") -> str:
    v = (voice or "").strip().lower()
    return v if v in SARVAM_V3_SPEAKERS else default


_LOCALE_VOICE = re.compile(r"^[a-z]{2}-[A-Z]{2}-")


def engine_for_voice(voice: Optional[str]) -> Optional[str]:
    """The engine a voice name unmistakably belongs to, or None when it could
    be anyone's (a Smallest stock or cloned id). Used when a course saved a
    voice without saving the engine it was picked for."""
    v = (voice or "").strip()
    if not v:
        return None
    if v.endswith("Neural"):
        return "edge"
    if "Chirp3-HD" in v or _LOCALE_VOICE.match(v):
        return "google"
    if v.lower() in SARVAM_V3_SPEAKERS:
        return "sarvam"
    if v.lower() in PLIVO_VOICES:
        return "plivo"
    return None


def smallest_voice_known(voice: Optional[str]) -> bool:
    """The voice is in the Smallest catalogue fetched this hour (False when
    the catalogue has not been fetched — callers treat that as unknown)."""
    v = (voice or "").strip()
    return bool(v) and any(x.get("id") == v for x in _smallest_voice_cache.get("voices") or [])


def default_voice_for(provider: str, language: str) -> str:
    lang = (language or "en-IN").strip()
    if provider == "google":
        return f"{lang}-{_GOOGLE_DEFAULT_SUFFIX}"
    if provider == "edge":
        return _EDGE_DEFAULT_VOICES.get(lang) or _EDGE_DEFAULT_VOICES["en-IN"]
    if provider == "smallest":
        return SMALLEST_DEFAULT_VOICE
    if provider == "plivo":
        return plivo_voice_for(None, lang)
    return "shubh"


def _google_available() -> bool:
    return bool(
        os.environ.get("GOOGLE_APPLICATION_CREDENTIALS_JSON")
        or os.environ.get("GOOGLE_APPLICATION_CREDENTIALS")
    )


def list_tts_providers() -> List[Dict[str, Any]]:
    """Catalogue for the super-admin portal, with whether each engine can run here."""
    out = []
    for pid, meta in TTS_PROVIDERS.items():
        available = True
        if pid == "sarvam":
            available = bool(os.environ.get("SARVAM_API_KEY"))
        elif pid == "smallest":
            available = smallest_available()
        elif pid == "plivo":
            available = plivo_available()
        elif pid == "google":
            available = _google_available()
        out.append(
            {
                "id": pid,
                "label": meta["label"],
                "note": meta["note"],
                "available": available,
                "default_voice_example": default_voice_for(pid, "hi-IN"),
            }
        )
    return out


# --------------------------------------------------------------------------
# Engines
# --------------------------------------------------------------------------

async def _sarvam(text: str, language: str, voice: str, pace: Optional[float] = None) -> Tuple[bytes, str]:
    voice = sarvam_speaker(voice, "shubh")
    audio = await SarvamService().text_to_speech(text=text, language=language, voice=voice or "shubh", pace=pace)
    return audio, "audio/wav"


def _google_sync(text: str, language: str, voice: str) -> bytes:
    from google.cloud import texttospeech  # heavy import, only when used
    from google.oauth2 import service_account

    creds = None
    raw_json = os.environ.get("GOOGLE_APPLICATION_CREDENTIALS_JSON")
    if raw_json:
        info = json.loads(raw_json)
        pk = info.get("private_key", "")
        if "\\n" in pk and "\n" not in pk:
            info["private_key"] = pk.replace("\\n", "\n")
        creds = service_account.Credentials.from_service_account_info(info)
    # Otherwise fall through to ADC (GOOGLE_APPLICATION_CREDENTIALS file path).
    client = texttospeech.TextToSpeechClient(credentials=creds)

    voice_name = voice or default_voice_for("google", language)
    # The locale is encoded in the voice name (hi-IN-Chirp3-HD-Achird).
    parts = voice_name.split("-")
    language_code = "-".join(parts[:2]) if len(parts) >= 2 else (language or "en-IN")
    response = client.synthesize_speech(
        input=texttospeech.SynthesisInput(text=text),
        voice=texttospeech.VoiceSelectionParams(language_code=language_code, name=voice_name),
        # No speaking_rate: Chirp3-HD returns 400 if the field is present at all.
        audio_config=texttospeech.AudioConfig(audio_encoding=texttospeech.AudioEncoding.MP3),
    )
    return bytes(response.audio_content or b"")


async def _google(text: str, language: str, voice: str, pace: Optional[float] = None) -> Tuple[bytes, str]:
    audio = await asyncio.to_thread(_google_sync, text, language, voice)
    return audio, "audio/mpeg"


async def _edge(text: str, language: str, voice: str, pace: Optional[float] = None) -> Tuple[bytes, str]:
    import edge_tts  # lazy: only when the engine is selected

    kwargs = {}
    if pace and abs(pace - 1.0) >= 0.05:
        kwargs["rate"] = f"{'+' if pace > 1 else '-'}{int(round(abs(pace - 1.0) * 100))}%"
    communicate = edge_tts.Communicate(text, voice or default_voice_for("edge", language), **kwargs)
    buf = bytearray()
    async for chunk in communicate.stream():
        if chunk.get("type") == "audio" and chunk.get("data"):
            buf.extend(chunk["data"])
    return bytes(buf), "audio/mpeg"


async def _smallest(text: str, language: str, voice: str, pace: Optional[float] = None) -> Tuple[bytes, str]:
    """One REST call → mp3. A voice id that the model does not serve comes
    back as a 4xx, which the caller turns into the Sarvam fallback."""
    import httpx  # lazy: keeps this module import-light for the settings page

    key = os.environ.get("SMALLEST_API_KEY", "")
    if not key:
        raise RuntimeError("SMALLEST_API_KEY is not set")
    body: Dict[str, Any] = {
        "text": text,
        "voice_id": (voice or SMALLEST_DEFAULT_VOICE).strip(),
        "model": SMALLEST_MODEL,
        "sample_rate": 24000,
        # mp3, not wav: the same synthesis time (measured 2026-11-21: ~1.1 s
        # either way) at about a third of the bytes (87 KB vs 300 KB a line),
        # which is what a learner on mobile data waits for.
        "output_format": "mp3",
        "language": SMALLEST_LANG.get(language, "auto"),
    }
    if pace and abs(pace - 1.0) >= 0.02:
        body["speed"] = smallest_speed_for_ratio(max(0.5, min(2.0, pace)))
    async with httpx.AsyncClient(timeout=30.0) as client:
        r = await client.post(SMALLEST_TTS_URL, json=body,
                              headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"})
        if r.status_code >= 400:
            raise RuntimeError(f"Smallest TTS {r.status_code}: {r.text[:200]}")
        return r.content, "audio/mpeg"


def plivo_batch_body(text: str, voice: Optional[str], language: str, pace: Optional[float]) -> Dict[str, Any]:
    """The POST /TTS/ body: mp3 at 24 kHz (48 kbps, Plivo's only bitrate
    there) — the same size class as Smallest's mp3. PURE. Fields are left
    out rather than sent as null: Plivo answers a null with 400."""
    name = plivo_voice_for(voice, language)
    vid, _g, lang = PLIVO_VOICES[name]
    body: Dict[str, Any] = {
        "voice_id": vid,
        "text": text,
        "model_id": PLIVO_TTS_MODEL,
        "language": lang,
        "output_format": {"container": "mp3", "encoding": "mp3", "sample_rate": 24000, "bitrate": 48000},
    }
    if pace and abs(pace - 1.0) >= 0.02:
        body["pace"] = round(min(max(float(pace), _PLIVO_PACE[0]), _PLIVO_PACE[1]), 3)
    return body


async def _plivo(text: str, language: str, voice: str, pace: Optional[float] = None) -> Tuple[bytes, str]:
    """One batch call → mp3. An error raises, and the caller speaks the line
    through Sarvam instead."""
    import base64
    import httpx

    auth_id = (os.environ.get("PLIVO_TTS_AUTH_ID") or "").strip()
    token = (os.environ.get("PLIVO_TTS_AUTH_TOKEN") or "").strip()
    if not auth_id or not token:
        raise RuntimeError("PLIVO_TTS_AUTH_ID / PLIVO_TTS_AUTH_TOKEN are not set")
    basic = base64.b64encode(f"{auth_id}:{token}".encode()).decode()
    async with httpx.AsyncClient(timeout=30.0) as client:
        r = await client.post(f"{PLIVO_TTS_URL.rstrip('/')}/v1/Account/{auth_id}/TTS/",
                              json=plivo_batch_body(text, voice, language, pace),
                              headers={"Authorization": f"Basic {basic}", "Content-Type": "application/json"})
        if r.status_code >= 400:
            raise RuntimeError(f"Plivo TTS {r.status_code}: {r.text[:200]}")
        return r.content, "audio/mpeg"


async def clone_voice_smallest(*, audio: bytes, filename: str, display_name: str,
                               language: Optional[str] = None, description: Optional[str] = None) -> Dict[str, Any]:
    """Instant clone from a 5-15 s sample (< 5 MB; mp3/wav/mp4/webm).
    Returns {"voice_id", "raw"}; raises RuntimeError with the vendor's message."""
    import httpx

    key = os.environ.get("SMALLEST_API_KEY", "")
    if not key:
        raise RuntimeError("Voice cloning is not configured on this server (SMALLEST_API_KEY missing)")
    data = {"displayName": display_name[:80], "model": "lightning-v3.1"}
    if language:
        data["language"] = language
    if description:
        data["description"] = description[:300]
    async with httpx.AsyncClient(timeout=90.0) as client:
        r = await client.post(SMALLEST_CLONE_URL, data=data,
                              files={"file": (filename or "sample.wav", audio)},
                              headers={"Authorization": f"Bearer {key}"})
        if r.status_code >= 400:
            raise RuntimeError(f"Smallest clone {r.status_code}: {r.text[:300]}")
        payload = r.json() if r.content else {}
    voice_id = ((payload.get("data") or {}).get("voiceId") if isinstance(payload, dict) else None) or payload.get("voiceId")
    if not voice_id:
        raise RuntimeError(f"Smallest clone: no voiceId in response ({str(payload)[:200]})")
    return {"voice_id": str(voice_id), "raw": payload}


async def list_cloned_voices_smallest() -> List[Dict[str, Any]]:
    import httpx

    key = os.environ.get("SMALLEST_API_KEY", "")
    if not key:
        return []
    async with httpx.AsyncClient(timeout=30.0) as client:
        r = await client.get(SMALLEST_CLONE_URL, headers={"Authorization": f"Bearer {key}"})
        if r.status_code >= 400:
            raise RuntimeError(f"Smallest voices {r.status_code}: {r.text[:200]}")
        payload = r.json()
    items = payload.get("data") if isinstance(payload, dict) else payload
    return [i for i in (items or []) if isinstance(i, dict)]


_ENGINES = {"sarvam": _sarvam, "google": _google, "edge": _edge, "smallest": _smallest, "plivo": _plivo}


async def synthesize_speech(
    text: str,
    language: str,
    voice: Optional[str],
    provider: str,
    pace: Optional[float] = None,
    fallback_voice: Optional[str] = None,
) -> Tuple[bytes, str, str]:
    """
    Speak `text` with `provider`. Returns (audio_bytes, mime_type, provider_used) —
    provider_used differs from `provider` when the engine failed and Sarvam
    covered the line, so metering records what actually ran. `pace` is a
    speed multiplier (0.5–2.0; 1.0 = normal) honoured by Sarvam and Edge;
    Google Chirp3-HD rejects a rate field, so it is ignored there.
    `fallback_voice`: the Sarvam speaker for the fallback when `voice` is not
    one (the tutor's teacher is female; the default speaker is male).
    """
    provider = (provider or "sarvam").strip().lower()
    engine = _ENGINES.get(provider, _sarvam)
    if not text.strip():
        return b"", "audio/wav", provider
    if pace is not None:
        pace = max(0.5, min(2.0, float(pace)))

    try:
        audio, mime = await asyncio.wait_for(engine(text, language, voice or "", pace), timeout=30)
        if audio:
            return audio, mime, provider
        logger.warning("TTS engine %s returned no audio; falling back to Sarvam", provider)
    except Exception:
        logger.exception("TTS engine %s failed; falling back to Sarvam", provider)

    try:
        # Second try on Sarvam: a bad voice name must degrade to a different
        # voice, never to silence. A Sarvam voice name is kept (a Sarvam voice
        # saved under another engine), else the caller's fallback speaker.
        speaker = sarvam_speaker(voice, sarvam_speaker(fallback_voice, "shubh"))
        audio, mime = await _sarvam(text, language, speaker, pace)
        return audio, mime, "sarvam"
    except Exception:
        logger.exception("Sarvam fallback failed too")
        return b"", "audio/wav", "sarvam"


__all__ = ["PLIVO_DEFAULT_VOICE", "PLIVO_VOICES", "plivo_available", "plivo_batch_body", "plivo_voice_catalogue", "plivo_voice_for",
           "SARVAM_DEFAULT_FEMALE", "SARVAM_V3_SPEAKERS", "SMALLEST_DEFAULT_VOICE", "TTS_PROVIDERS", "clone_voice_smallest",
           "default_voice_for", "engine_for_voice", "list_cloned_voices_smallest", "list_smallest_voices", "list_tts_providers",
           "sarvam_speaker", "sarvam_voice_catalogue", "smallest_available", "smallest_speed_for_ratio", "smallest_voice_known", "synthesize_speech"]
