"""Read aloud: whose voice, in which language, and what is charged."""
import asyncio

import pytest

from app.services import read_aloud as ra
from app.services.tool_cost_estimator import DEFAULT_TOOL_PRICING


def _setting(**kw):
    return {"readAloud": {"enabled": True, **kw}}


def test_off_unless_switched_on():
    assert ra.choice_from_setting(None) is None
    assert ra.choice_from_setting({}) is None
    assert ra.choice_from_setting({"readAloud": {"voice": "PREMIUM"}}) is None
    assert ra.choice_from_setting({"readAloud": {"enabled": "yes"}}) is None


def test_voice_is_free_until_a_better_one_is_chosen():
    assert ra.choice_from_setting(_setting()) == ra.Choice("FREE", "female")
    assert ra.choice_from_setting(_setting(voice="nonsense")).tier == "FREE"
    assert ra.choice_from_setting(_setting(voice="NATURAL", gender="MALE")) == ra.Choice("NATURAL", "male")


@pytest.mark.parametrize("text,locale", [
    ("Nursing is an art.", "en-IN"), ("नर्सिंग एक कला है।", "hi-IN"), ("Maslow की hierarchy क्या है और क्यों ज़रूरी है", "hi-IN"),
    ("தமிழ் பாடம்", "ta-IN"), ("12.5%", "en-IN"), ("Это урок", None), ("هذا درس", None),
])
def test_language_by_script(text, locale):
    assert ra.language_of(text) == locale


def test_voice_speaks_the_language(monkeypatch):
    monkeypatch.setattr("app.services.voice_tts.plivo_available", lambda: True)
    assert ra.voice_for(ra.Choice("NATURAL", "female"), "en-IN") == ("plivo", "nisha")
    assert ra.voice_for(ra.Choice("NATURAL", "female"), "hi-IN") == ("plivo", "meera")
    assert ra.voice_for(ra.Choice("NATURAL", "male"), "hi-IN")[0] == "plivo"
    # Plivo has no Malayalam voice: Sarvam reads it.
    assert ra.voice_for(ra.Choice("NATURAL", "female"), "ml-IN") == ("sarvam", "priya")
    assert ra.voice_for(ra.Choice("PREMIUM", "male"), "en-IN") == ("sarvam", "shubh")


@pytest.fixture
def engine(monkeypatch):
    stored, made = {}, []

    class Row:
        def __init__(self, url):
            self.url = url

    async def synth(text, language, voice, provider, pace=None, fallback_voice=None):
        made.append(text)
        return b"mp3", "audio/mpeg", provider

    async def store(key, **kw):
        stored[key] = Row(f"https://x/{key[:6]}.mp3")
        return stored[key].url

    monkeypatch.setattr("app.services.voice_tts.synthesize_speech", synth)
    monkeypatch.setattr(ra.voice_cache, "lookup", lambda k: stored.get(k))
    monkeypatch.setattr(ra.voice_cache, "store", store)
    return made


def test_second_listener_costs_nothing(engine):
    choice = ra.Choice("PREMIUM", "female")
    first = asyncio.run(ra.speak_all(["One sentence.", "", "Another one."], choice))
    assert [bool(c.url) for c in first] == [True, False, True]
    assert sum(c.chars for c in first) > 0
    second = asyncio.run(ra.speak_all(["One sentence.", "Another one."], choice))
    assert [c.url for c in second] == [first[0].url, first[2].url]
    assert sum(c.chars for c in second) == 0 and len(engine) == 2


def test_no_new_audio_when_not_allowed_but_stored_audio_plays(engine):
    choice = ra.Choice("PREMIUM", "female")
    asyncio.run(ra.speak("Stored.", choice))
    clips = asyncio.run(ra.speak_all(["Stored.", "New."], choice, allow_new=False))
    assert clips[0].url and clips[1].url is None and len(engine) == 1


def test_same_batch_same_charge_key():
    a, b = ra.Clip("u", False, "plivo", 10, "k1"), ra.Clip("u", False, "plivo", 10, "k2")
    assert ra.batch_key([a, b], "i") == ra.batch_key([b, a], "i") != ra.batch_key([a, b], "j")


def test_prices_cover_the_vendor_cost_order():
    n, p = DEFAULT_TOOL_PRICING["read_aloud_natural"], DEFAULT_TOOL_PRICING["read_aloud_premium"]
    assert (n["params"]["chars_per_unit"], p["params"]["chars_per_unit"]) == ("1000", "250")
