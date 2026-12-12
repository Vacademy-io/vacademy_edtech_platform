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


# ── 12-08: the orphan "Tech?" (313 of 3,399 calls) ───────────────────────────
import re

import pytest

from app.sentence_split import sentence_end
from tests.test_call_behavior import _NRRec, _no_repeat, _reply

COURSE_Q = "बस course का नाम बता दीजिए — BBA, BCA, Polytechnic या B. Tech? "


def test_sentence_end_never_stops_after_an_initial():
    pat = re.compile(r"[.!?।]+[\s\"'\)\]]*")
    assert sentence_end(pat, "ठीक है। " + COURSE_Q) == len("ठीक है। ")
    assert sentence_end(pat, COURSE_Q) == len(COURSE_Q)
    assert sentence_end(pat, "BBA, BCA, Polytechnic या B. ") is None, "wait for 'Tech?'"
    # Lone initials are skipped; a real word ending in "." ("Ed.") still ends one.
    assert sentence_end(pat, "M. A. या B. Ed. course? ") == len("M. A. या B. Ed. ")


@pytest.mark.asyncio
async def test_a_repeated_course_question_leaves_no_orphan_tech():
    rec = _NRRec()
    g = _no_repeat(rec)
    await _reply(g, COURSE_Q)
    rec.text.clear()
    # Streamed in pieces, the way the LLM sends it.
    await _reply(g, "ठीक है। ", "बस course का नाम बता दीजिए — BBA, BCA, Polytechnic या B.", " Tech? ")
    said = " ".join(rec.text)
    assert not re.search(r"(^|[।?!]\s*)Tech\?", said.strip()), said
    assert "ठीक है" in said


def test_unheard_after_opening_puts_the_question_back_in_new_words():
    from app.turntake import unheard_opening_cue
    q = "क्या आप Bihar Student Credit Card Scheme से college में admission लेना चाहते हैं?"
    cue = unheard_opening_cue(q)
    assert q in cue and "different words" in cue
    assert "do NOT ask them to repeat" in cue and "do NOT mention the line" in cue.replace("Do NOT", "do NOT")


def test_orphan_reask_routes_the_opening_case_to_the_question():
    import inspect
    src = inspect.getsource(b)
    i = src.index("unheard words after the opening")
    block = src[i - 900:i + 400]
    assert "_opening_question_unanswered()" in block and "orphan_reasks_as_question" in block
    assert "unheard_opening_cue(_q)" in block and "run_llm=True" in block


# ── 12-09: one goodbye, said in a script the Hindi voice can read ────────────
@pytest.mark.parametrize("said", ["हाँ।", "हम्म।", "हाँ जी।", "अच्छा", "हाँ सर।", "अच्छा ठीक है।",
                                  "ठीक है।", "Okay."])
def test_an_acknowledgement_after_our_goodbye_is_theirs(said):
    from app.turntake import caller_says_goodbye
    assert caller_says_goodbye(said), said


@pytest.mark.parametrize("said", ["हाँ, मुझे BCA करना है।", "अच्छा fees कितनी है?", "हाँ बोलिए।",
                                  "हम्म, एक बात पूछनी थी।"])
def test_real_words_after_our_goodbye_still_reopen_the_call(said):
    from app.turntake import caller_says_goodbye
    assert not caller_says_goodbye(said), said


def test_hindi_closing_lines_are_devanagari():
    import inspect
    src = inspect.getsource(b.run_bot)
    for romanised in ("Theek hai, dhanyavaad", "Lagta hai aapki awaaz", "Mujhe ab call samaapt",
                      "Ek moment, main aapko"):
        assert romanised not in src, romanised
    assert "ठीक है, धन्यवाद। आपका दिन शुभ हो!" in src


# ── 12-10: short sounds the VAD misses are listened to again ────────────────
@pytest.mark.parametrize("heard", ["", "...", "हाँ।", "हाँ, हाँ।", "जी।", "हम्म।", "ठीक है।", "Yes.", "Hmm", "है।",
                                   "नहीं।", "जी नहीं।", "ना।", "No.", "लेना चाहते हैं।", "हाँ, BCA करना है।",
                                   "हाँ बोलिए।", "कोई भी नहीं।"])
def test_a_second_listen_never_decides_yes_or_no(heard):
    from app.stt_rescue import decides_yes_or_no
    assert decides_yes_or_no(heard), heard


@pytest.mark.parametrize("heard", ["हेलो।", "Hello.", "कौन?", "कहाँ से?", "क्या?", "कौन सा कॉल है?", "बीटेक।", "बोलिए।"])
def test_other_words_from_a_second_listen_are_answered(heard):
    from app.stt_rescue import decides_yes_or_no
    assert not decides_yes_or_no(heard), heard


def _burst_state():
    from app.callstate import CallState
    s = CallState(t=1000.0)
    s.bot_stopped_t, s.bot_asked_question = 1008.0, True
    s.burst_started_t, s.burst_stopped_t = 1010.3, 1010.5
    return s


def _burst_cfg(**over):
    from app.callstate import WatchdogConfig
    return WatchdogConfig(**{**dict(connected_at=1000.0, cap_secs=600.0, idle_timeout_secs=1e9,
                                    stall_recovery_enabled=False, graceful_stop_deadline_secs=25.0,
                                    orphan_connect_grace_secs=0.0, orphan_window_secs=(3.5, 10.0),
                                    burst_reask_enabled=True, orphan_checked_lo_secs=1.5), **over})


def test_a_checked_short_sound_is_asked_again_without_the_long_wait():
    from app.callstate import ORPHAN_ASK, watchdog_decide
    s = _burst_state()
    assert watchdog_decide(s, 1012.5, _burst_cfg()).kind != ORPHAN_ASK, "not listened to again yet"
    s.burst_checked_t = s.burst_stopped_t
    assert watchdog_decide(s, 1012.5, _burst_cfg()).kind == ORPHAN_ASK
    assert watchdog_decide(s, 1011.6, _burst_cfg()).kind != ORPHAN_ASK, "a moment to go on speaking"


def test_the_check_belongs_to_its_own_sound():
    from app.callstate import ORPHAN_ASK, watchdog_decide
    s = _burst_state()
    s.burst_checked_t = 1009.0                       # an earlier sound
    assert watchdog_decide(s, 1012.5, _burst_cfg()).kind != ORPHAN_ASK
    assert watchdog_decide(s, 1014.2, _burst_cfg()).kind == ORPHAN_ASK
