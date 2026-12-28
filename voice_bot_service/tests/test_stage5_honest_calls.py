"""Stage 5 of the engagement plan: honest calls, real demos (G1, G3, G4, G5)."""
import pathlib
import time

import pytest

import app.report as rpt


class _Outcome:
    def __init__(self, transcript, dispositions=None):
        self.corr = "c"
        self.transcript = transcript
        self.crashed = False
        self.context = {"agent": {"dispositions": dispositions or []}, "instituteId": "i"}
        self.connected_at = time.time() - 10
        self.ended_at = time.time()
        self.transfer_requested = False
        self.transfer_registered = False

    def duration_seconds(self):
        return 10


def _a(text):
    return {"role": "assistant", "text": text}


def _u(text):
    return {"role": "user", "text": text}


# ── G4: strict slot acceptance ───────────────────────────────────────────────

@pytest.mark.parametrize("reply", ["ok", "hmm", "ji", "achha", "theek hai", "okay sir"])
def test_a_bare_acknowledgement_is_not_a_yes_to_a_time(reply):
    assert not rpt._caller_accepts_slot(reply)


@pytest.mark.parametrize("reply", ["hmm… busy hoon, shaam ko baat karte hain", "baad mein call karo",
                                   "haan but I'm busy now", "maybe Thursday, I'll think about it"])
def test_busy_or_later_is_never_acceptance(reply):
    assert not rpt._caller_accepts_slot(reply)


@pytest.mark.parametrize("reply", ["haan, 5 baje theek hai", "yes", "Thursday works", "haan no problem",
                                   "हाँ जी", "done"])
def test_a_clear_yes_or_a_time_is_acceptance(reply):
    assert rpt._caller_accepts_slot(reply)


def test_only_the_very_next_caller_turn_counts():
    # The caller only hummed after the slot; a "yes" two turns later answered something else.
    o = _Outcome([_a("Demo kal 5 baje rakh doon?"), _u("hmm"),
                  _a("Aur aapke yahan kitne students hain?"), _u("yes, around 200")])
    assert rpt._proposal_unanswered(o)


def test_a_read_back_needs_its_own_yes():
    o = _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("Thursday 3 baje"),
                  _a("Thursday, 3 PM, right?"), _u("haan, pakka")])
    assert not rpt._proposal_unanswered(o)
    o2 = _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("Thursday 3 baje"),
                   _a("Thursday, 3 PM, right?"), _u("hmm… busy hoon, shaam ko baat karte hain")])
    assert rpt._proposal_unanswered(o2)


# ── G5: proof of yes ─────────────────────────────────────────────────────────

def _booked_call():
    return _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("Thursday 3 baje chalega"),
                     _a("Thursday, 3 PM, right?"), _u("haan ji pakka")],
                    dispositions=["Demo_Confirmed", "Demo_Interested", "Callback", "Not_Interested"])


def test_a_quoted_yes_keeps_the_booking_and_drops_the_callback():
    a = {"disposition": "Demo_Confirmed", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T15:00:00+05:30", "callbackRequested": True,
         "meetingAgreementQuote": "Thursday 3 baje chalega"}
    rpt._require_quoted_yes(a, _booked_call(), _booked_call().context["agent"]["dispositions"])
    assert a["disposition"] == "Demo_Confirmed" and a["meetingRequested"] is True
    assert a["callbackRequested"] is False, "one call is a meeting or a call-back, never both"


def _unaccepted_call():
    # The caller only hummed at the slot; a yes later answered something else.
    return _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("hmm"),
                     _a("Aapke yahan kitne students hain?"), _u("haan ji 200 hain")],
                    dispositions=["Demo_Confirmed", "Demo_Interested", "Callback", "Not_Interested"])


@pytest.mark.parametrize("quote", [None, "", "Monday 10 baje theek hai", "hmm"])
def test_no_quote_or_a_made_up_quote_is_demo_interest(quote):
    o = _unaccepted_call()
    a = {"disposition": "Demo_Confirmed", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T15:00:00+05:30", "meetingAgreementQuote": quote}
    rpt._require_quoted_yes(a, o, o.context["agent"]["dispositions"])
    assert a["disposition"] == "Demo_Interested"
    assert a["dispositionDowngradedFrom"] == "Demo_Confirmed"
    assert a["meetingRequested"] is False and a["meetingDatetimeIso"] is None
    assert a["demoInterest"] is True


def test_a_quote_of_a_busy_turn_is_not_proof():
    o = _Outcome([_a("Demo kal 5 baje?"), _u("kal 5 baje busy hoon, baad mein dekhte hain")],
                 dispositions=["Demo_Booked", "Interested"])
    a = {"disposition": "Demo_Booked", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T17:00:00+05:30",
         "meetingAgreementQuote": "kal 5 baje busy hoon"}
    rpt._require_quoted_yes(a, o, ["Demo_Booked", "Interested"])
    assert a["disposition"] == "Interested" and a["meetingRequested"] is False


def test_without_an_interest_label_the_call_is_left_for_a_retry():
    o = _Outcome([_a("Demo kal 5 baje?"), _u("ok")], dispositions=["Demo_Booked", "Callback"])
    a = {"disposition": "Demo_Booked", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T17:00:00+05:30"}
    rpt._require_quoted_yes(a, o, ["Demo_Booked", "Callback"])
    assert a["disposition"] == rpt._INSUFFICIENT


def test_an_interest_label_is_not_a_booking_to_check():
    o = _Outcome([_a("Should someone call you with details?"), _u("haan please")])
    a = {"disposition": "Demo_Interested", "meetingRequested": False}
    rpt._require_quoted_yes(a, o, ["Demo_Interested"])
    assert a["disposition"] == "Demo_Interested" and "demoInterest" not in a


# ── G1 / G3: the prompts ─────────────────────────────────────────────────────

APP = pathlib.Path(rpt.__file__).parent


def test_the_call_rules_no_longer_push_demos_on_busy_people():
    bot = (APP / "bot.py").read_text(encoding="utf-8")
    assert "they're a reflex" not in bot
    assert "ten-minute demo at a specific time" not in bot
    assert "BUSY OR LATER IS NOT A BRUSH-OFF TO BEAT" in bot
    assert "CLOSE IN TWO STEPS" in bot
    assert "'theek hai' ALONE is" in bot
    # A plain haan is a clear yes (Kashi): it is not in the list of neutral words any more.
    assert "'haan' / 'हाँ' / 'yes' / 'ji haan' is a clear YES" in bot
    assert "'go ahead', 'haan', 'achha'" not in bot


def test_a_callback_is_never_a_meeting_in_the_analysis_prompt():
    report = (APP / "report.py").read_text(encoding="utf-8")
    assert "visit or callback at a specific day/time" not in report
    assert "A call-back is NEVER a" in report
    assert "meetingAgreementQuote" in report


# ── review follow-ups ────────────────────────────────────────────────────────

def test_the_bots_confirmation_after_a_yes_is_not_a_new_offer():
    o = _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("Thursday 3 baje"),
                  _a("Thursday, 3 PM, right?"), _u("haan pakka"),
                  _a("Done, Thursday 3 baje demo book ho gaya."), _u("ok thank you")])
    assert not rpt._proposal_unanswered(o)
    o2 = _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("Thursday 3 baje"),
                   _a("Thursday, 3 PM, right?"), _u("haan pakka"),
                   _a("Done, Thursday 3 baje demo book ho gaya. Thank you!")])
    assert not rpt._proposal_unanswered(o2)


def test_a_slot_the_caller_named_and_the_bot_confirmed_stands():
    o = _Outcome([_a("Kab baat karna theek rahega demo ke liye?"), _u("kal shaam 5 baje"),
                  _a("Theek hai, kal shaam 5 baje rakh diya."), _u("ok bye")])
    assert not rpt._proposal_unanswered(o)


def test_a_devanagari_quote_matches_a_devanagari_transcript():
    o = _Outcome([_a("गुरुवार तीन बजे ठीक रहेगा?"), _u("हाँ गुरुवार तीन बजे ठीक है")],
                 dispositions=["Demo_Confirmed", "Demo_Interested"])
    a = {"disposition": "Demo_Confirmed", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T15:00:00+05:30", "meetingAgreementQuote": "हाँ गुरुवार तीन बजे"}
    rpt._require_quoted_yes(a, o, ["Demo_Confirmed", "Demo_Interested"])
    assert a["disposition"] == "Demo_Confirmed"


def test_a_one_word_quote_is_not_proof():
    o = _Outcome([_a("Demo kal 5 baje?"), _u("hmm thank you")], dispositions=["Demo_Booked", "Interested"])
    a = {"disposition": "Demo_Booked", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T17:00:00+05:30", "meetingAgreementQuote": "ha"}
    rpt._require_quoted_yes(a, o, ["Demo_Booked", "Interested"])
    assert a["meetingRequested"] is False


@pytest.mark.parametrize("reply,ok", [("haan kal 5 baje, see you later", True), ("right", True),
                                      ("हाँ बिजी हूँ", False), ("call me later", False)])
def test_busy_words_review(reply, ok):
    assert rpt._caller_accepts_slot(reply) is ok


def test_demo_interest_is_interest_in_the_mirror():
    assert rpt._is_interest_label("Demo_Interested")
    assert not rpt._is_interest_label("Not_Interested")


# ── a plain "हाँ" is a yes (Kashi and every Hindi caller) ─────────────────────

@pytest.mark.parametrize("reply", ["हाँ", "हां", "हाँ जी", "जी हाँ", "हाँजी", "haan", "haan ji", "hanji", "yes", "हाँ।"])
def test_a_plain_haan_accepts_the_slot(reply):
    assert rpt._caller_accepts_slot(reply)


@pytest.mark.parametrize("word,reply", [("हाँ", "हाँ"), ("हाँ", "हाँ जी।"), ("haan", "Haan."), ("हां", "हां")])
def test_a_one_word_haan_to_the_offered_time_keeps_the_booking(word, reply):
    o = _Outcome([_a("कल शाम 5 बजे डेमो रख दूँ?"), _u(reply)], dispositions=["Demo_Booked", "Interested"])
    a = {"disposition": "Demo_Booked", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T17:00:00+05:30", "meetingAgreementQuote": word}
    rpt._require_quoted_yes(a, o, ["Demo_Booked", "Interested"])
    assert a["disposition"] == "Demo_Booked" and a["meetingRequested"] is True


def test_a_one_word_haan_not_after_a_time_offer_is_not_proof():
    o = _Outcome([_a("आप admission लेना चाहते हैं?"), _u("हाँ")], dispositions=["Demo_Booked", "Interested"])
    a = {"disposition": "Demo_Booked", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T17:00:00+05:30", "meetingAgreementQuote": "हाँ"}
    rpt._require_quoted_yes(a, o, ["Demo_Booked", "Interested"])
    assert a["meetingRequested"] is False, "a yes to interest is not a yes to a time nobody offered"


@pytest.mark.parametrize("reply", ["हाँ ठीक है, डेमो के बाद फीस बता दीजिए", "हाँ, उसके बाद बात करते हैं 5 बजे"])
def test_after_the_demo_is_not_later(reply):
    assert rpt._caller_accepts_slot(reply)


@pytest.mark.parametrize("reply", ["हाँ बाद में बात करते हैं", "बाद मे call करना"])
def test_baad_mein_is_still_later(reply):
    assert not rpt._caller_accepts_slot(reply)


# ── review: real yeses the first Stage 5 rules lost ──────────────────────────

def test_a_booked_call_stands_on_the_transcript_even_without_a_matching_quote():
    o = _booked_call()
    a = {"disposition": "Demo_Confirmed", "meetingRequested": True,
         "meetingDatetimeIso": "2026-12-31T15:00:00+05:30", "meetingAgreementQuote": "teen baje chalega"}
    rpt._require_quoted_yes(a, o, o.context["agent"]["dispositions"])
    assert a["disposition"] == "Demo_Confirmed" and a["meetingRequested"] is True


@pytest.mark.parametrize("reply", ["ji theek hai", "जी ठीक है", "ok", "haan ji"])
def test_ji_or_theek_hai_confirms_a_read_back(reply):
    o = _Outcome([_a("Kal 5 baje ya parson 11 baje?"), _u("kal 5 baje"),
                  _a("Kal 5 baje book kar doon?"), _u(reply)])
    assert not rpt._proposal_unanswered(o)


@pytest.mark.parametrize("reply", ["ji nahi", "नहीं", "ok baad mein dekhte hain"])
def test_no_or_later_to_a_read_back_is_not_a_yes(reply):
    o = _Outcome([_a("Kal 5 baje ya parson 11 baje?"), _u("kal 5 baje"),
                  _a("Kal 5 baje book kar doon?"), _u(reply)])
    assert rpt._proposal_unanswered(o)


def test_ji_to_a_first_offer_is_still_not_a_yes():
    o = _Outcome([_a("Kal 5 baje demo rakh doon?"), _u("ji")])
    assert rpt._proposal_unanswered(o)


def test_a_booked_confirmation_ending_on_a_question_is_not_a_new_offer():
    o = _Outcome([_a("Thursday 3 baje ya Friday 11 baje?"), _u("haan Thursday 3 baje"),
                  _a("Done, Thursday 3 baje book ho gaya. Kuch aur poochna hai?"), _u("nahi bas")])
    assert not rpt._proposal_unanswered(o)


def test_a_stray_hello_before_the_answer_is_skipped():
    o = _Outcome([_a("Kal 5 baje demo rakh doon?"), _u("hello"), _u("haan 5 baje theek hai")])
    assert not rpt._proposal_unanswered(o)


def test_after_three_is_not_later():
    assert rpt._caller_accepts_slot("हाँ तीन बजे के बाद ठीक है")
