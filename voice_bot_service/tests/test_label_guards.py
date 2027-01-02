"""2026-12-25: the review of the two label corrections, one case per confirmed finding.

A wrong Not_Interested ends all calls to a person, and no model is asked first, so the
refusal tables are mostly about when NOTHING may happen. All call text is made up."""
import asyncio
import dataclasses
import os
import subprocess
import time
import types
import unicodedata

import httpx
import pytest

from app import report
from tests.test_label_promotions import (BYE, COURSE, LABELS, OPEN, PROMISE, WANTS, _agent,
                                         _o, _promote, _refuse, _report, _settings)

ANYTHING_ELSE = "ठीक है। क्या course के बारे में कुछ और जानना है?"
WISH = "हाँ, admission लेना है"


def _refused(*turns, agent=None):
    return _refuse(_o(*turns, agent=agent))["disposition"] == "Not_Interested"


def _answer(said, asked=OPEN):
    return _refused(("a", OPEN), ("u", "हम्म"), ("a", asked), ("u", said), ("a", BYE))


def _evidence(*turns):
    return report._promotion_evidence(_o(*turns))


# ── refusal: what counts ─────────────────────────────────────────────────────

@pytest.mark.parametrize("said", [
    "नहीं", "नहीं जी", "जी नहीं", "नहीं-नहीं", "नही", "नहीँ", "nahi", "nahin", "no", "No, thank you",
    "नहीं मैडम, धन्यवाद", "nahi chahiye", "nahin lena", "nahee chahiye", "interest नहीं है",
    "interest nahi hai", "interested nahi hoon", "interested नहीं हूँ", "मुझे इंटरेस्ट नहीं है",
    "I don't want", "I don\u2019t want", "not interested", "नही लेना है", "नहीं करना है", "नहीं करवाना है",
    "रहने दीजिए", "call mat karna", "call मत करना", "ठीक है, नहीं चाहिए", "हमको admission नहीं लेना है",
    "हमें जरूरत नहीं है", "परेशान मत करिए", "नहीं चाहिए भाई",
])
def test_an_unmistakable_refusal_in_any_spelling(said):
    assert _refused(("a", OPEN), ("u", said), ("a", BYE))


@pytest.mark.parametrize("said", [
    "मुझे BCA नहीं चाहिए, BBA चाहिए", "BCA नहीं करना है, B.Tech करना है",
    "loan नहीं लेना है, admission लेना है", "hostel नहीं चाहिए, admission चाहिए",
    "मुझे नहीं लेना है, मेरे बेटे को लेना है", "जल्दी मत करिए, admission लेना है",
    "इस साल नहीं करना है, अगले साल करेंगे", "result के बाद, पहले नहीं लेना है", "अभी नहीं चाहिए",
    "आज नहीं चाहिए", "loan नहीं लेना है", "BCA नहीं करना है", "private college नहीं चाहिए",
    "मुझे नहीं लेना है मेरे बेटे को",             # the rest of the sentence was not heard
    "गलत नंबर है", "रॉन्ग नंबर", "wrong number है आपका",
    "क्या नहीं करना है?", "नहीं करना है क्या", "नहीं चाहिए?", "नहीं चाहिए, ठीक है?", "kyun nahi chahiye",
    "आप बताना नहीं चाहते क्या?", "पैसे नहीं लेंगे ना आप?",
    "call मत काटिए", "admission लेना है नहीं तो साल जाएगा", "नहीं नहीं, बताइए", "पता नहीं",
    "पहले लेना था पर अब नहीं चाहिए",
])
def test_a_negative_that_is_not_a_refusal_of_the_offer(said):
    assert not _answer(said)


@pytest.mark.parametrize("asked", [
    "क्या आप BBA course करना चाहते हैं?", "क्या course के बारे में कोई और सवाल है?",
    "क्या आपने कहीं admission ले लिया है?", "क्या आप अभी कोई पढ़ाई कर रहे हैं?",
    "क्या आपने course तय कर लिया है?", "क्या course के लिए बाद में call करूँ?", COURSE,
    "आप कौन सा course करना चाहते हैं?", ANYTHING_ELSE, "क्या admission को लेकर आपका कोई और सवाल है?",
    "क्या अभी बात कर सकते हैं?", "क्या आप BBA में admission लेना चाहते हैं?",
    "क्या आप इसी साल admission लेना चाहते हैं?", "क्या घर में कोई और admission लेना चाहता है?",
    "क्या आप loan लेकर admission लेना चाहते हैं?", "क्या आपको admission नहीं लेना है?",
    "नमस्ते, admission के बारे में call किया है। क्या मैं राहुल जी से बात कर रही हूँ?",
    "क्या आप admission लेना चाहते हैं? हेलो, क्या आप मुझे सुन पा रहे हैं?",
    "क्या आप admission लेना चाहते हैं? हेलो, मेरी आवाज़ आपको आ रही होगी।",
    "क्या आप admission लेना चाहते हैं? आप किस शहर से हैं?",
    "admission हमारे यहाँ चल रहे हैं।", "क्या आप admission में हैं?",
])
def test_a_bare_no_to_any_other_question_is_no_refusal(asked):
    assert not _answer("नहीं", asked)


@pytest.mark.parametrize("asked", [
    OPEN, "माफ़ कीजिए, क्या आप college में admission लेना चाहते हैं?", "क्या आपको admission लेना है या नहीं?",
    "तो क्या आप दाखिला लेना चाहेंगे?", "Do you want to take admission?",
])
def test_a_bare_no_to_the_offer_asked_again_is(asked):
    assert _answer("नहीं", asked)


def test_the_openings_own_question_may_name_what_a_plain_one_may_not():
    yoga = "नमस्ते! क्या आप हमारी yoga class join करना चाहते हैं?"
    assert _refused(("a", yoga), ("u", "नहीं"), ("a", BYE))
    # … but only the agent's own opening, not a first line that asks about one course
    agent = _agent(openingLine="नमस्ते, X से। || " + OPEN)
    bba = "क्या आप BBA में admission लेना चाहते हैं?"
    assert not _refused(("a", bba), ("u", "नहीं"), ("a", BYE), agent=agent)
    assert _refused(("a", OPEN), ("u", "नहीं"), ("a", BYE), agent=agent)
    # an opening that itself asks two things leaves a "no" unclear
    both = "क्या आप admission लेना चाहते हैं या कहीं admission ले लिया है?"
    assert not _refused(("a", both), ("u", "नहीं"), ("a", BYE))


@pytest.mark.parametrize("asked", [
    "क्या आपको कुछ और जानकारी चाहिए?", "क्या आपको hostel भी चाहिए?", "क्या आप BBA करना चाहते हैं?",
    "क्या मैं course की details भेज दूँ?", "क्या मैं बाद में बात करूँ?",
])
def test_a_refusal_with_no_object_refuses_what_was_asked(asked):
    assert not _answer("नहीं चाहिए", asked)
    assert _answer("admission नहीं चाहिए", asked)
    assert _answer("call मत करना", asked) is ("बाद में बात" not in asked)     # … that later call


@pytest.mark.parametrize("earlier", [
    "बाद में call करना", "कल शाम को call कीजिए", "मैं busy हूँ", "अभी नहीं", "इस साल नहीं", "अगले साल देखेंगे",
    "result के बाद", "exam के बाद", "later", "call me tomorrow", "समय नहीं है", "मुझे call कीजिएगा",
    "बेटी से पूछना पड़ेगा", "हम देख लेंगे",         # still to be decided at home
    WISH, "हाँ, admission लेना है, fees कितनी है?", "BBA",           # they voiced a wish / picked a course
    "बी टेक", "बी.सी.ए", "भाई के लिए चाहिए", "मेरी बहन लेगी", "बेटा घर पर नहीं है",   # someone else it is for
    "गलत नंबर है",
])
def test_nothing_said_earlier_in_the_call_may_speak_against_it(earlier):
    for last in ("नहीं", "नहीं चाहिए"):
        assert not _refused(("a", OPEN), ("u", earlier), ("a", OPEN), ("u", last), ("a", BYE))


@pytest.mark.parametrize("turns", [
    (("a", OPEN), ("u", "नहीं"), ("a", "माफ़ कीजिए, " + OPEN), ("u", "हाँ"), ("a", PROMISE)),
    (("a", OPEN), ("u", "नहीं"), ("a", "क्या घर में कोई और admission लेना चाहता है?"), ("u", "हाँ जी"), ("a", PROMISE)),
    (("a", OPEN), ("u", "नहीं"), ("a", COURSE), ("u", "हाँ हाँ"), ("a", PROMISE)),
    (("a", OPEN), ("u", "हाँ"), ("u", "नहीं"), ("a", BYE)),
    (("a", OPEN), ("u", "हम्म"), ("a", BYE), ("u", "नहीं चाहिए"), ("u", "हाँ")),
    (("a", "नमस्ते!"), ("u", "नहीं चाहिए"), ("a", BYE)),               # nothing was offered yet
])
def test_a_yes_that_answers_a_question_is_the_last_word(turns):
    assert not _refused(*turns)


def test_only_a_refusal_that_names_admission_or_calls_needs_no_question():
    for asked in (ANYTHING_ELSE, "क्या आप BBA करना चाहते हैं?", "हमारे counselor आपको call करेंगे।"):
        assert not _answer("interest नहीं है", asked) and not _answer("नहीं चाहिए", asked)
        assert _answer("admission में interest नहीं है", asked)
        assert _answer("दोबारा call मत करना", asked) is ("counselor" not in asked)


@pytest.mark.parametrize("extra", [
    {"_unjudged": True}, {"dispositionDowngradedFrom": "Interested_No_Course"},
    {"dispositionRawLabel": "Already_Admitted"}, {"callbackTimeText": "शाम को"}, {"followUp": "CALL_LATER"},
])
def test_the_refusal_needs_a_model_that_judged_the_call_inconclusive(extra):
    a = {"disposition": "Incomplete", **extra}
    assert _refuse(_o(("a", OPEN), ("u", "नहीं"), ("a", BYE)), dict(a)) == a


def _with_opening(how, *turns):
    o = _o(*turns)
    o.opening_cut = {"text": OPEN, "how": how, "t": 0.5, "te": 6.0}
    return o


def test_a_no_to_an_opening_heard_whole_but_not_recorded():
    for said in ("नहीं", "नहीं चाहिए"):
        turns = (("u", said), ("a", BYE))
        assert _refuse(_with_opening("said", *turns))["disposition"] == "Not_Interested"
        for how in ("cut", "hangup"):
            assert _refuse(_with_opening(how, *turns)) == {"disposition": "Incomplete"}
    # not even later in the call: which question they heard is for the model to judge
    assert _refuse(_with_opening("cut", ("u", "हम्म"), ("a", OPEN), ("u", "नहीं"))) == {"disposition": "Incomplete"}


# ── interest: the evidence ───────────────────────────────────────────────────

@pytest.mark.parametrize("said", [
    "mujhe naukri chahiye", "job chahiye", "college में job चाहिए", "fees details chahiye",
    "course की जानकारी चाहिए", "admission कब लेना है", "admission kab lena hai", "admission kya chahiye",
    "what do you want to say", "मुझे loan लेना है", "मैं college में पढ़ाना चाहता हूँ",
    "I don't want to take admission", "I dont want to take admission", "I want to know about admission",
    "हम देख लेंगे", "admission लेना है नहीं", "हमको नहीं दिलाना है", "पहले लेना था पर अब नहीं चाहिए",
    "admission when I want to", "job के लिए interested हूँ",
])
def test_these_words_are_not_a_wish_for_admission(said):
    assert _evidence(("a", OPEN), ("u", said), ("a", PROMISE)) is None


@pytest.mark.parametrize("said", [
    "mujhe admission chahiye", "haan lena hai", "I want to do BBA", "B. Tech करना है", "B-Tech चाहिए",
    "BBA, चाहिए", "loan लेकर admission लेना है", "हाँ लेना है details भेज दीजिए", "बेटे को पढ़ाना है",
    "पढ\u093cना है", "\u092a\u095dना है", "मुझे BCA नहीं चाहिए, BBA चाहिए", "हम admission लेंगे",
    "मुझे नहीं लेना है, मेरे बेटे को लेना है", "admission लेना था",
])
def test_these_words_are(said):
    want = unicodedata.normalize("NFC", said).replace("B-Tech", "B Tech")
    assert _evidence(("a", OPEN), ("u", said), ("a", PROMISE)) == want


@pytest.mark.parametrize("later", [
    "call mat karna", "admission nahi chahiye", "admission में interest नहीं है", "हमारी बेटी को नहीं पढ़ना है",
    "गलत नंबर है", "admission हो गया है", "admission ले लिया है", "दूसरे college में ले लिया है", "हो गया है",
])
def test_a_later_refusal_or_admission_taken_cancels_the_wish(later):
    assert _evidence(("a", OPEN), ("u", WISH), ("a", "आप किस शहर से हैं?"), ("u", later), ("a", PROMISE)) is None


@pytest.mark.parametrize("later", [
    "interest नहीं है", "nahi chahiye", "nahin lena", "रहने दीजिए", "I don't want", "interested nahi hoon",
    "नही लेना है", "नहीं करवाना है",
])
def test_a_refusal_with_no_object_cancels_the_wish_only_as_an_answer_to_the_offer(later):
    def left(asked):
        return _evidence(("a", OPEN), ("u", WISH), ("a", asked), ("u", later), ("a", PROMISE))
    assert left("तो " + OPEN) is None
    for side in ("क्या आपको bus चाहिए?", "क्या आपको hostel चाहिए?", "क्या आपको Student Credit Card चाहिए?", COURSE):
        assert left(side) == WISH


@pytest.mark.parametrize("later", [
    "12th कर लिया है", "inter हो गया है", "12th pass हो गया", "BA कर लिया है", "अभी नहीं लेना है, result के बाद",
    "loan नहीं लेना है, admission लेना है", "hostel नहीं चाहिए", "क्या नहीं करना है?", "मुझे BCA नहीं चाहिए",
    "दोस्त का admission हो गया है, मुझे भी लेना है",
])
def test_these_do_not_cancel_it(later):
    assert _evidence(("a", OPEN), ("u", WISH), ("a", "आप किस शहर से हैं?"), ("u", later), ("a", PROMISE))


def test_a_bare_no_cancels_a_wish_only_when_it_answers_the_offer():
    for asked in (ANYTHING_ELSE, "क्या आप BBA करना चाहते हैं?", COURSE):
        assert _evidence(("a", OPEN), ("u", WISH), ("a", PROMISE + " " + asked), ("u", "नहीं")) == WISH
    assert _evidence(("a", OPEN), ("u", WISH), ("a", PROMISE + " " + OPEN), ("u", "नहीं")) is None
    assert _evidence(("a", OPEN), ("u", WISH), ("a", PROMISE + " क्या आपको कुछ और जानकारी चाहिए?"),
                     ("u", "नहीं चाहिए")) == WISH
    assert _evidence(("a", OPEN), ("u", WISH), ("a", "12th हो गया?"), ("u", "हाँ हो गया है"), ("a", PROMISE)) == WISH


@pytest.mark.parametrize("said", [
    "नहीं चाहिए, बेटी की शादी हो गई", "हमारी बेटी को नहीं पढ़ना है", "आप पूछ रही हैं", "आप पूछिए",
    "अभी inter में पढ़ रहे हैं",
])
def test_after_a_yes_these_are_not_talk_of_deciding(said):
    assert _evidence(("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", said), ("a", PROMISE), ("u", "ठीक है")) is None


def test_the_talk_must_follow_the_yes_and_no_refusal_may_follow_it():
    ask = "बेटी से पूछना पड़ेगा"
    assert _evidence(("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", ask), ("a", PROMISE)) == ask
    assert _evidence(("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", "inter के बाद"), ("a", PROMISE)) == "inter के बाद"
    assert _evidence(("a", "नमस्ते।"), ("u", "बच्चा सो रहा है"), ("a", OPEN), ("u", "हाँ"), ("a", PROMISE)) is None
    assert _evidence(("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", ask), ("a", PROMISE),
                     ("u", "नहीं चाहिए"), ("a", BYE), ("u", "ठीक है")) is None
    # a yes to "can you talk?" is not a yes to the offer
    assert _evidence(("a", "क्या आप अभी बात कर सकते हैं?"), ("u", "हाँ"), ("a", COURSE), ("u", ask), ("a", PROMISE)) is None


def test_our_own_voice_is_long_and_a_short_echo_is_an_answer():
    said = "तो आपको college में admission लेना है BBA या BCA में"
    assert _evidence(("a", said + "?"), ("u", said), ("a", PROMISE)) is None
    assert _evidence(("a", "admission लेना है?"), ("u", "admission लेना है"), ("a", PROMISE)) == "admission लेना है"


@pytest.mark.parametrize("line, promised", [
    ("हमारे counselor का call आएगा।", True), ("counselor आपसे बात करेंगे।", True),
    ("हमारी team से call आ जाएगा।", True), ("आपको हमारे counselor call कर लेंगे।", True),
    ("counselor call कर देंगे", True), ("counselor को बता देती हूँ, वो आपको call करेंगे।", True),
    ("आप हमारे counselor को call करके पूछ सकते हैं।", False),
    ("आप counselor को call करेंगे तो वो बता देंगे।", False),
    ("हमारी team के counselor को call करके पूछ लेंगे आप।", False),
    ("counselor का number भेजती हूँ, call करके पूछ लीजिए।", False),
])
def test_who_rings_whom(line, promised):
    assert bool(_evidence(("a", OPEN), ("u", WISH), ("a", line))) is promised


# ── interest: the label question ─────────────────────────────────────────────

def test_the_label_question_offers_none_of_these(monkeypatch):
    got, asked = _promote(monkeypatch, _o(*WANTS), ["Incomplete"])
    assert got["disposition"] == "Incomplete" and got["followUp"] == "SKIP"
    assert "- Incomplete: none of the above: talk of a job, a request for information only" in asked[0]
    assert "'Not_Interested', 'Incomplete']" in asked[0]


def test_an_other_course_label_is_not_advice_to_ring(monkeypatch):
    got, _ = _promote(monkeypatch, _o(*WANTS), ["Interested_Other_Course"])
    assert got["disposition"] == "Interested_Other_Course" and got["followUp"] == "SKIP"


@pytest.mark.parametrize("extra", [{"_unjudged": True}, {"dispositionDowngradedFrom": "Interested_No_Course"}])
def test_no_question_after_a_failed_analysis_or_a_guard(monkeypatch, extra):
    a = {"disposition": "Incomplete", **extra}
    got, asked = _promote(monkeypatch, _o(*WANTS), ["Interested_No_Course"], analysis=dict(a))
    assert got == a and asked == []


def test_the_interest_guard_is_not_undone(monkeypatch):
    """The model says interested, the caller refused in words the older guard knows."""
    for no in ("interested nahi hoon", "call mat karna"):
        o = _o(("a", OPEN), ("u", "हाँ लेना है"), ("a", "BBA या BCA?"), ("u", no),
               ("a", PROMISE + " " + OPEN), ("u", "हाँ, लेना है"))
        assert report._promotion_evidence(o), "only the guard stands in the way"
        p = _report(monkeypatch, o, {"disposition": "Interested_No_Course"}, second="Interested_No_Course")
        assert (p["disposition"], p["dispositionPromotedFrom"]) == ("Incomplete", None)
        assert p["dispositionDowngradedFrom"] == "Interested_No_Course"


def _backends(monkeypatch, outcome, answer, targets=(("a", "k", "A"), ("b", "k", "B"), ("c", "k", "C")), secs=0.0):
    """The real _judge_call on made-up backends. answer(model, narrow) -> dict or raises."""
    asked, clock = [], [1000.0]

    async def fake(s, base_url, api_key, model, prompt, corr):
        narrow = "easy to confuse" in prompt
        asked.append((model, narrow))
        clock[0] += secs
        return dict(answer(model, narrow))
    on = _settings()
    monkeypatch.setattr(report, "get_settings", lambda: on)
    monkeypatch.setattr(report.time, "monotonic", lambda: clock[0])
    monkeypatch.setattr(report, "_analysis_request", fake)
    monkeypatch.setattr(report, "_analysis_targets", lambda s: list(targets))
    return asyncio.run(report._judge_call(outcome)), asked


def _down(*models, narrow_too=True):
    def answer(model, narrow):
        if model in models and (narrow_too or not narrow):
            raise httpx.ReadTimeout("slow")
        return {"disposition": "Interested_No_Course" if narrow else "Incomplete", "followUp": "SKIP"}
    return answer


def test_when_every_backend_failed_neither_correction_runs(monkeypatch):
    got, asked = _backends(monkeypatch, _o(*WANTS), _down("A", "B", "C"))
    assert not [k for k in got if k.startswith("_")]
    assert got["disposition"] == "Incomplete" and asked == [("A", False), ("B", False), ("C", False)]
    for turns in (
        (("a", OPEN), ("u", "नहीं"), ("a", BYE)),
        (("a", OPEN), ("u", "बाद में call करना"), ("a", "क्या course के बारे में अभी दो मिनट बता दूँ?"), ("u", "नहीं")),
        (("a", OPEN), ("u", "मुझे admission के लिए कल शाम को call कीजिए"),
         ("a", "ठीक है। क्या admission के बारे में अभी कुछ और जानना है?"), ("u", "नहीं")),
    ):
        got, _ = _backends(monkeypatch, _o(*turns), _down("A", "B", "C"))
        assert got["disposition"] == "Incomplete" and got["analysisError"]


def test_an_answer_without_an_outcome_is_no_judgement(monkeypatch):
    o = _o(("a", OPEN), ("u", "नहीं"), ("a", BYE))
    assert _backends(monkeypatch, o, lambda m, n: {})[0]["disposition"] == "Incomplete"
    # the fallback's answer IS one, whatever analysisError says
    got, _ = _backends(monkeypatch, o, _down("A"))
    assert got["disposition"] == "Not_Interested" and "timeout" in got["analysisError"]


def test_the_backend_that_answered_is_asked_first_then_one_other(monkeypatch):
    got, asked = _backends(monkeypatch, _o(*WANTS), _down("A"))
    assert got["disposition"] == "Interested_No_Course" and asked[2:] == [("B", True)]

    def b_breaks(model, narrow):
        if model == "A" or (model == "B" and narrow):
            raise httpx.ReadTimeout("slow")
        return _down()(model, narrow)
    got, asked = _backends(monkeypatch, _o(*WANTS), b_breaks)
    assert asked[2:] == [("B", True), ("C", True)], "A failed on this call: never asked again"

    def narrow_fails(model, narrow):
        if narrow:
            raise httpx.ReadTimeout("slow")
        return {"disposition": "Incomplete"}
    got, asked = _backends(monkeypatch, _o(*WANTS), narrow_fails)
    assert got["disposition"] == "Incomplete" and asked == [("A", False), ("A", True), ("B", True)]


def test_the_first_backend_raises_and_the_second_answers(monkeypatch):
    seen = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        seen.append(model)
        if model == "A":
            raise RuntimeError("down")
        return {"disposition": "Interested_No_Course"}
    monkeypatch.setattr(report, "_analysis_request", fake)
    monkeypatch.setattr(report, "_analysis_targets", lambda s: [("a", "k", "A"), ("b", "k", "B")])
    a, o = {"disposition": "Incomplete"}, _o(*WANTS)
    asyncio.run(report._promote_evidenced_interest(types.SimpleNamespace(), a, o, o.context["agent"]))
    assert a["disposition"] == "Interested_No_Course" and seen == ["A", "B"]


def test_the_question_shares_the_analysis_time(monkeypatch):
    # 20 s each: A times out, B answers at 40 s; nothing is left for the label question
    got, asked = _backends(monkeypatch, _o(*WANTS), _down("A"), secs=20.0)
    assert got["disposition"] == "Incomplete" and asked == [("A", False), ("B", False)]
    _, asked = _backends(monkeypatch, _o(*WANTS), _down("A"), secs=19.0)
    assert len(asked) == 2, "two seconds are not enough to ask in"
    got, asked = _backends(monkeypatch, _o(*WANTS), _down("A"), secs=10.0)
    assert got["disposition"] == "Interested_No_Course"


def test_a_hanging_label_question_is_stopped(monkeypatch):
    async def hang(*a):
        await asyncio.sleep(30)
    monkeypatch.setattr(report, "_analysis_request", hang)
    monkeypatch.setattr(report, "_analysis_targets", lambda s: [("a", "k", "A"), ("b", "k", "B")])
    monkeypatch.setattr(report, "_LABEL_BUDGET_SECS", 0.2)
    monkeypatch.setattr(report, "_LABEL_MIN_SECS", 0.05)
    a, o, t0 = {"disposition": "Incomplete"}, _o(*WANTS), time.monotonic()
    asyncio.run(report._promote_evidenced_interest(types.SimpleNamespace(), a, o, o.context["agent"]))
    assert a == {"disposition": "Incomplete"} and time.monotonic() - t0 < 3


# ── through the whole report ─────────────────────────────────────────────────

INCONCLUSIVE = {"disposition": "Incomplete", "callbackRequested": False, "followUp": "CALL",
                "followUpGist": "Worth a call."}


def test_a_wish_a_promise_and_a_no_to_anything_else_goes_to_the_counsellor(monkeypatch):
    for tail in ((), (("a", BYE),)):
        o = _o(("a", OPEN), ("u", "हाँ, बेटी के लिए admission लेना है"),
               ("a", "ठीक है। हमारे admission counselor आपको call करेंगे। क्या course के बारे में कुछ और जानना है?"),
               ("u", "नहीं"), *tail)
        assert _report(monkeypatch, o, INCONCLUSIVE, second="Interested_No_Course")["disposition"] == "Interested_No_Course"


def test_a_corrected_refusal_does_not_advise_a_call(monkeypatch):
    p = _report(monkeypatch, _o(("a", OPEN), ("u", "नहीं चाहिए"), ("a", BYE)), INCONCLUSIVE)
    assert (p["disposition"], p["followUp"]) == ("Not_Interested", "SKIP")
    assert p["followUpGist"] == "Skip — the caller refused: “नहीं चाहिए”."


def test_the_report_carries_the_cut_opening_line(monkeypatch):
    o = _with_opening("cut", ("u", "हाँ बोलिए"), ("a", COURSE), ("u", "admission लेना है"), ("a", PROMISE))
    prompts = []
    real = report._look_alike_prompt
    monkeypatch.setattr(report, "_look_alike_prompt", lambda g, t: prompts.append(t) or real(g, t))
    p = _report(monkeypatch, o, INCONCLUSIVE, second="Interested_No_Course")
    line = OPEN + " … [cut off here]"
    assert "assistant: " + line in p["transcript"]
    assert p["transcriptTurns"][0]["text"] == line and p["transcriptTurns"][0]["role"] == "assistant"
    assert len(prompts) == 1 and line in prompts[0]


@pytest.mark.parametrize("how", ["cut", "hangup"])
def test_the_note_discounts_a_yes_and_never_a_refusal(monkeypatch, how):
    prompts = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        prompts.append(prompt)
        return {"disposition": "Not_Interested"}
    monkeypatch.setattr(report, "_analysis_request", fake)
    asyncio.run(report._analyze(_with_opening(how, ("u", "नहीं चाहिए"), ("a", BYE))))
    note = next(x for x in prompts[0].splitlines() if x.startswith("NOTE on the transcript"))
    discounted, refusal = note.split("A clear refusal")
    assert "बोलिए" in discounted and "is not an answer" in discounted
    assert "नहीं" not in discounted and '"no"' not in discounted
    assert "नहीं चाहिए" in refusal and "still counts as a refusal of the call" in refusal


# ── the posted keys, and the switch ──────────────────────────────────────────

def _pristine():
    """report.py as it was before this work (HEAD), or None outside the repository."""
    here = os.path.dirname(os.path.abspath(__file__))
    for repo in (here, os.environ.get("PRISTINE_REPO", "")):
        if not repo:
            continue
        got = subprocess.run(["git", "-C", repo, "show", "0282f79569:voice_bot_service/app/report.py"],
                             capture_output=True, text=True)
        if got.returncode == 0:
            module = types.ModuleType("app.report_pristine")
            module.__package__ = "app"
            exec(compile(got.stdout, "report_pristine.py", "exec"), module.__dict__)
            return module
    return None


CALLS = [
    WANTS, (("a", OPEN), ("u", "नहीं"), ("a", BYE)), (("a", OPEN), ("u", "नहीं चाहिए"), ("a", BYE)),
    (("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", "BBA करना है"), ("a", PROMISE)),
    (("a", OPEN), ("u", "अभी नहीं, बाद में call करना"), ("a", BYE)), (("a", OPEN), ("u", "हाँ")),
]


REAL_SETTINGS = report.get_settings()


def _post(monkeypatch, module, turns, label, callback, switch, fails=False):
    """switch: both corrections on or both off."""
    posted = []
    s = dataclasses.replace(REAL_SETTINGS, report_promote_evidenced=switch, report_vertex_fallback=False,
                            report_refusal_correction="on" if switch else "off")

    async def capture(inst, tok, payload):
        posted.append(payload)
        return True

    async def ask(s_, base_url, api_key, model, prompt, corr):
        if fails:
            raise RuntimeError("down")
        return {"disposition": label, "callbackRequested": callback, "followUp": "CALL", "followUpGist": "x"}

    async def no_cache(o, d):
        return None
    monkeypatch.setattr(module.admin_core, "post_report", capture)
    monkeypatch.setattr(module, "get_settings", lambda: s)
    monkeypatch.setattr(module, "_analysis_request", ask)
    monkeypatch.setattr(module, "_ladder_tts_cache", no_cache)
    o = _o(*turns)
    o.connected_at, o.ended_at = 1000.0, 1030.0
    assert asyncio.run(module.build_and_post_report(o, "cu"))
    return posted[-1]


def test_nothing_internal_is_posted(monkeypatch):
    for fails in (False, True):
        for turns in CALLS:
            p = _post(monkeypatch, report, turns, "Incomplete", False, True, fails)
            assert not [k for k in p if k.startswith("_")]
            assert "_unjudged" not in repr(p) and "_analysisRun" not in repr(p)


NEW_KEYS = ("dispositionPromotedFrom", "dispositionWouldBe", "dispositionWouldBeWhy")


def test_with_both_switches_off_the_report_is_what_it_was(monkeypatch):
    old = _pristine()
    if old is None:
        pytest.skip("no git history here (set PRISTINE_REPO)")
    for turns in CALLS:
        for label in LABELS + ["", "Something_Else"]:
            for callback in (False, True):
                for fails in (False, True):
                    before = _post(monkeypatch, old, turns, label, callback, False, fails)
                    after = _post(monkeypatch, report, turns, label, callback, False, fails)
                    assert [after.pop(k) for k in NEW_KEYS] == [None] * 3
                    assert after == before
    # the same posted keys with the switches on
    on = _post(monkeypatch, report, CALLS[1], "Incomplete", False, True)
    assert set(on) - set(NEW_KEYS) == set(before) - {"analysisError"}
