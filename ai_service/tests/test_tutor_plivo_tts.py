"""Plivo (koyal-v1) as a tutor voice engine: one language per voice, so the
teacher's voice is chosen per line's language, and a failure falls back to a
female Sarvam speaker."""
import asyncio

from app.services import voice_tts
from app.services.tutor import languages as tutor_langs


def test_meera_reads_hindi_and_hands_english_to_a_female_voice():
    assert voice_tts.plivo_voice_for("meera", "hi-IN") == "meera"
    assert voice_tts.plivo_voice_for("meera", "en-IN") == "nisha"
    assert voice_tts.plivo_voice_for("", "hi-IN") == "meera"
    assert voice_tts.plivo_voice_for(None, "en-IN") == "nisha"


def test_gender_is_kept_across_languages():
    assert voice_tts.PLIVO_VOICES[voice_tts.plivo_voice_for("aman", "en-IN")][1] == "male"
    assert voice_tts.PLIVO_VOICES[voice_tts.plivo_voice_for("karan", "hi-IN")][1] == "male"


def test_every_tutor_language_has_a_female_plivo_voice():
    for lang in tutor_langs.SUPPORTED_LANGS:
        name = voice_tts.plivo_voice_for("meera", tutor_langs.locale(lang))
        vid, gender, plang = voice_tts.PLIVO_VOICES[name]
        assert gender == "female", lang
        assert voice_tts._plivo_lang_of(tutor_langs.locale(lang)) == plang, lang


def test_unknown_voice_falls_back_to_the_language_default():
    assert voice_tts.plivo_voice_for("nirupma", "hi-IN") == "meera"


def test_tutor_voice_for_routes_plivo_per_language():
    assert tutor_langs.tutor_voice_for("plivo", "meera", "hi") == "meera"
    assert tutor_langs.tutor_voice_for("plivo", "meera", "en") == "nisha"
    assert tutor_langs.tutor_voice_for("plivo", "meera", "bn") == "debasmita"


def test_batch_body_is_mp3_with_voice_language_and_clamped_pace():
    body = voice_tts.plivo_batch_body("नमस्ते", "meera", "hi-IN", 1.3)
    assert body["voice_id"] == voice_tts.PLIVO_VOICES["meera"][0]
    assert body["language"] == "hi"
    assert body["model_id"] == "koyal-v1"
    assert body["output_format"] == {"container": "mp3", "encoding": "mp3", "sample_rate": 24000, "bitrate": 48000}
    assert body["pace"] == 1.2
    # Natural pace is left out (Plivo rejects nulls; 1.0 is its default).
    assert "pace" not in voice_tts.plivo_batch_body("Hello", "meera", "en-IN", 1.0)
    assert voice_tts.plivo_batch_body("Hello", "meera", "en-IN", None)["voice_id"] == voice_tts.PLIVO_VOICES["nisha"][0]


def test_engine_for_voice_knows_plivo_names():
    assert voice_tts.engine_for_voice("meera") == "plivo"
    assert voice_tts.engine_for_voice("priya") == "sarvam"


def test_provider_listed_with_availability(monkeypatch):
    monkeypatch.delenv("PLIVO_TTS_AUTH_ID", raising=False)
    monkeypatch.delenv("PLIVO_TTS_AUTH_TOKEN", raising=False)
    row = next(p for p in voice_tts.list_tts_providers() if p["id"] == "plivo")
    assert row["available"] is False
    assert row["default_voice_example"] == "meera"
    monkeypatch.setenv("PLIVO_TTS_AUTH_ID", "MA_TEST")
    monkeypatch.setenv("PLIVO_TTS_AUTH_TOKEN", "tok")
    assert voice_tts.plivo_available()


def test_failed_plivo_line_is_spoken_by_a_female_sarvam_voice(monkeypatch):
    async def boom(*_a, **_k):
        raise RuntimeError("Plivo TTS 401")

    seen = {}

    async def fake_sarvam(text, language, voice, pace=None):
        seen["voice"] = voice
        return b"RIFF", "audio/wav"

    monkeypatch.setitem(voice_tts._ENGINES, "plivo", boom)
    monkeypatch.setattr(voice_tts, "_sarvam", fake_sarvam)
    audio, _mime, used = asyncio.run(voice_tts.synthesize_speech(
        "नमस्ते", "hi-IN", "meera", "plivo", fallback_voice=voice_tts.SARVAM_DEFAULT_FEMALE))
    assert audio == b"RIFF" and used == "sarvam"
    assert seen["voice"] == voice_tts.SARVAM_DEFAULT_FEMALE


def test_plivo_request_shape(monkeypatch):
    import httpx

    monkeypatch.setenv("PLIVO_TTS_AUTH_ID", "MA_TEST")
    monkeypatch.setenv("PLIVO_TTS_AUTH_TOKEN", "tok")
    captured = {}

    def handler(request: httpx.Request) -> httpx.Response:
        captured["url"] = str(request.url)
        captured["auth"] = request.headers["Authorization"]
        return httpx.Response(200, content=b"ID3mp3", headers={"Content-Type": "audio/mpeg"})

    real = httpx.AsyncClient
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: real(transport=httpx.MockTransport(handler), **kw))
    audio, mime = asyncio.run(voice_tts._plivo("Hello", "en-IN", "meera", 1.0))
    assert audio == b"ID3mp3" and mime == "audio/mpeg"
    assert captured["url"] == "https://api.plivo.com/v1/Account/MA_TEST/TTS/"
    assert captured["auth"].startswith("Basic ")


def test_platform_default_prefers_plivo_when_keyed(monkeypatch):
    from app.services import platform_settings_service as pss
    spec = pss.SETTING_SPECS["tutor.voice.provider"]
    monkeypatch.delenv("TUTOR_TTS_PROVIDER", raising=False)
    monkeypatch.setenv("PLIVO_TTS_AUTH_ID", "MA_TEST")
    monkeypatch.setenv("PLIVO_TTS_AUTH_TOKEN", "tok")
    assert spec.default() == "plivo"
    assert "plivo" in spec.options
