"""2026-12-04 "more human" pass: re-asks reworded, nudges never identical,
the room tone starting somewhere different on every call."""
from types import SimpleNamespace

from app import ambience
from app import bot as b
from app.turntake import last_question_in, presence_cue

HINDI_NUDGE = "हेलो? क्या आप मुझे सुन पा रहे हैं?"


def test_second_nudge_is_worded_differently():
    assert b.nudge_for_attempt(HINDI_NUDGE, 1) == HINDI_NUDGE
    second = b.nudge_for_attempt(HINDI_NUDGE, 2)
    assert second != HINDI_NUDGE and second.startswith("हेलो?")
    assert b.nudge_for_attempt(b.NUDGE_ENGLISH, 2) != b.NUDGE_ENGLISH
    # An unknown line (an agent's own) is left alone rather than invented.
    assert b.nudge_for_attempt("Hi?", 2) == "Hi?"


def test_the_hindi_nudge_is_never_the_question_to_reask():
    q = "आप कौन सा course करना चाहते हैं?"
    assert last_question_in(f"{q} {HINDI_NUDGE}") == q
    assert last_question_in(f"{q} {b.nudge_for_attempt(HINDI_NUDGE, 2)}") == q
    assert last_question_in(HINDI_NUDGE) == ""


def test_presence_cue_asks_for_new_words_not_the_same_words():
    cue = presence_cue("क्या आप admission लेना चाहते हैं?")
    assert "same words" not in cue
    assert "different words" in cue and "क्या आप admission लेना चाहते हैं?" in cue


def test_who_cues_ask_for_fresh_words_on_a_reask():
    for cue in (b.WHO_CUE, b.WHO_CUE_GENERAL):
        assert "never word for word" in cue


def test_room_tone_starts_at_a_random_point(monkeypatch):
    n = ambience.ambience_samples()
    assert n > 8000 * 30, "the bed should be a long recording"
    settings = SimpleNamespace(ambience_enabled=True, ambience_volume=0.15)
    starts = set()
    for _ in range(8):
        m = ambience.build_ambience_mixer(settings)
        if m is None:                 # soundfile extra absent in this env
            return
        assert 0 <= m._sound_pos < n
        starts.add(m._sound_pos)
    assert len(starts) > 1, "every call started the bed at the same point"
