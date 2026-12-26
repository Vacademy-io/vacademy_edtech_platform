"""2026-12-25: a "no conclusion" label is replaced when the call itself says more.

One week of one agent's calls: 1,368 ended with "our admission counsellor will call
you" and were filed Incomplete, so nobody called. Half of those callers had asked for
admission in their own words; the other half had only said "हाँ". The rules here need
BOTH the assistant's promise and the caller's plain words, and a plain final "no" to
the offer becomes the script's own refusal label.
"""
import asyncio
import dataclasses
import time
from types import SimpleNamespace
from unittest import mock

import pytest

from app import report

LABELS = ["Interested_Course_Named", "Interested_No_Course", "Interested_Other_Course",
          "Callback", "Not_Interested", "Wrong_Person", "Incomplete"]
SCRIPT = """Be warm.
OUTCOME (for the call report)
- Interested_Course_Named: chose one of the four courses.
- Interested_No_Course: wants admission, the course is still open.
- Interested_Other_Course: only wants some other course.
- Not_Interested: said no.
- Incomplete: never answered.
"""
OPEN = "नमस्ते! मैं आरुषि बोल रही हूँ। क्या आप college में admission लेना चाहते हैं?"
COURSE = "आप कौन सा course करना चाहते हैं — BBA, BCA, Polytechnic या B.Tech?"
PROMISE = ("कोई बात नहीं, course बाद में तय कर लीजिएगा। हमारे admission counselor call करके "
           "सब समझा देंगे। धन्यवाद!")
BYE = "ठीक है, आपके समय के लिए धन्यवाद। आपका दिन अच्छा रहे!"


def _agent(**over):
    return {**dict(name="A", systemPrompt=SCRIPT, dispositions=list(LABELS)), **over}


def _o(*turns, agent=None):
    """An outcome from ("a" | "u", text) pairs."""
    return SimpleNamespace(
        corr="c", context={"agent": _agent() if agent is None else agent, "instituteId": "i"},
        transcript=[{"role": "assistant" if r == "a" else "user", "text": x} for r, x in turns],
        crashed=False, connected_at=time.time() - 30, ended_at=time.time(),
        transfer_requested=False, transfer_registered=False, duration_seconds=lambda: 30)


# ── what counts as the caller asking for it ──────────────────────────────────

@pytest.mark.parametrize("said", [
    "हाँ, लेना है।",                       # the danda after the verb must not hide it
    "Admission तो लेना है।",
    "हाँ लेना चाहते हैं।",
    "बच्चे का admission कराना है",
    "हाँ, हम लेब।",
    "admission चाहिए",
    "I want to take admission",
])
def test_a_plain_wish_with_the_promise_is_evidence(said):
    assert report._promotion_evidence(_o(("a", OPEN), ("u", said), ("a", COURSE),
                                         ("u", "अभी पता नहीं"), ("a", PROMISE))) == said


@pytest.mark.parametrize("said", [
    "हाँ।",                                # a bare yes is not an enquiry
    "हाँ जी, हाँ जी।",
    "हाँ बोलिए।",
    "नहीं लेना है।",                       # negated
    "लेना नहीं है",
    "कहाँ admission लेना है?",             # a question back to us
    "कौन चीज़ का admission लेना है",
    "recharge करना है।",                   # "करना है" about something else
    "mobile का charger चाहिए।",
])
def test_these_are_not_evidence_even_with_the_promise(said):
    assert report._promotion_evidence(_o(("a", OPEN), ("u", said), ("a", COURSE),
                                         ("u", "हाँ"), ("a", PROMISE))) is None


def test_the_same_words_without_the_promise_are_not_evidence():
    """Measured: without the assistant's promise these words were right less than half the time."""
    assert report._promotion_evidence(_o(("a", OPEN), ("u", "हाँ, लेना है।"), ("a", COURSE))) is None
    told = "ये सब हमारे admission counselor आपको ठीक से बता देंगे।"    # an answer deferred, not a call
    assert report._promotion_evidence(_o(("a", OPEN), ("u", "हाँ, लेना है।"), ("a", told))) is None
    later = "कोई बात नहीं, हम बाद में call कर लेंगे। धन्यवाद!"          # a callback, not a hand-off
    assert report._promotion_evidence(_o(("a", OPEN), ("u", "हाँ, लेना है।"), ("a", later))) is None


def test_an_english_promise_counts():
    o = _o(("a", "Do you want admission?"), ("u", "yes I want to take admission"),
           ("a", "Great. Our counsellor will call you shortly."))
    assert report._promotion_evidence(o) == "yes I want to take admission"


def test_a_refusal_after_the_wish_cancels_it():
    o = _o(("a", OPEN), ("u", "हाँ लेना है"), ("a", OPEN), ("u", "नहीं चाहिए अब"), ("a", PROMISE))
    assert report._promotion_evidence(o) is None
    o = _o(("a", OPEN), ("u", "हाँ लेना है"), ("a", COURSE), ("u", "admission नहीं चाहिए अब"), ("a", PROMISE))
    assert report._promotion_evidence(o) is None
    o = _o(("a", OPEN), ("u", "हाँ लेना है"), ("a", COURSE), ("u", "हो गया है admission"), ("a", PROMISE))
    assert report._promotion_evidence(o) is None


def test_a_yes_then_talk_of_the_student_or_the_decision_is_evidence():
    for said in ("अब बेटी से पूछना पड़ेगा ना।", "अभी तो exam देने के बाद ही सोचे जाएंगे।",
                 "विद्यार्थी से बात करके बताएंगे।"):
        o = _o(("a", OPEN), ("u", "हाँ।"), ("a", COURSE), ("u", said), ("a", PROMISE))
        assert report._promotion_evidence(o) == said, said
    # the same talk with no yes to anything is a family that has not said it wants this
    o = _o(("a", OPEN), ("u", "तो पढ़ने वाला बताएगा ना।"), ("a", PROMISE))
    assert report._promotion_evidence(o) is None
    # a yes to "can you hear me?" is not a yes to the offer
    o = _o(("a", OPEN + " हेलो? क्या आप मुझे सुन पा रहे हैं?"), ("u", "हाँ।"),
           ("a", "बढ़िया।"), ("u", "बेटी से पूछेंगे।"), ("a", PROMISE))
    assert report._promotion_evidence(o) is None


def test_our_own_words_heard_on_the_callers_line_are_not_the_caller():
    echo = "बोलो क्या आप college में admission लेना चाहते हैं"
    o = _o(("a", OPEN), ("u", echo), ("a", COURSE), ("u", "हम्म"), ("a", PROMISE))
    assert report._promotion_evidence(o) is None


# ── the promotion itself ─────────────────────────────────────────────────────

def _promote(monkeypatch, outcome, answers, analysis=None, switch=True):
    asked = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        asked.append(prompt)
        a = answers[len(asked) - 1]
        if isinstance(a, Exception):
            raise a
        return {"disposition": a}
    monkeypatch.setattr(report, "_analysis_request", fake)
    monkeypatch.setattr(report, "_analysis_targets", lambda s: [("u", "k", "m")])
    analysis = {"disposition": "Incomplete", "followUp": "SKIP",
                "followUpGist": "Skip — nothing to go on."} if analysis is None else analysis
    s = SimpleNamespace(report_promote_evidenced=switch)
    asyncio.run(report._promote_evidenced_interest(s, analysis, outcome, outcome.context["agent"]))
    return analysis, asked


WANTS = (("a", OPEN), ("u", "हाँ, लेना है।"), ("a", COURSE), ("u", "अभी पता नहीं"), ("a", PROMISE))


def test_an_evidenced_enquiry_gets_the_label_the_script_defines(monkeypatch):
    got, asked = _promote(monkeypatch, _o(*WANTS), ["Interested_No_Course"])
    assert got["disposition"] == "Interested_No_Course"
    assert got["dispositionPromotedFrom"] == "Incomplete"
    assert len(asked) == 1 and "- Interested_No_Course: wants admission" in asked[0]
    assert "- Not_Interested: said no." in asked[0], "the question may still answer no"
    assert got["followUp"] == "CALL" and "हाँ, लेना है।" in got["followUpGist"]
    assert "counsellor" in got["followUpGist"]


def test_the_model_can_still_say_which_interested_label(monkeypatch):
    got, _ = _promote(monkeypatch, _o(*WANTS), ["Interested_Course_Named"])
    assert got["disposition"] == "Interested_Course_Named"


@pytest.mark.parametrize("answer", ["Not_Interested", "Incomplete", "Callback", "", RuntimeError("down")])
def test_any_other_answer_leaves_the_call_as_it_was(monkeypatch, answer):
    got, _ = _promote(monkeypatch, _o(*WANTS), [answer])
    assert got["disposition"] == "Incomplete" and "dispositionPromotedFrom" not in got
    assert got["followUp"] == "SKIP"


def test_nothing_is_asked_without_evidence_or_definitions_or_the_switch(monkeypatch):
    bare = _o(("a", OPEN), ("u", "हाँ।"), ("a", COURSE), ("u", "जी।"), ("a", PROMISE))
    assert _promote(monkeypatch, bare, ["Interested_No_Course"])[1] == []
    plain = _o(*WANTS, agent=_agent(systemPrompt="Be warm."))
    assert _promote(monkeypatch, plain, ["Interested_No_Course"])[1] == []
    one = _o(*WANTS, agent=_agent(dispositions=["Interested", "Not_Interested", "Incomplete"]))
    assert _promote(monkeypatch, one, ["Interested"])[1] == []
    assert _promote(monkeypatch, _o(*WANTS), ["Interested_No_Course"], switch=False)[1] == []
    decided = {"disposition": "Callback"}
    assert _promote(monkeypatch, _o(*WANTS), ["Interested_No_Course"], analysis=decided)[1] == []
    assert decided == {"disposition": "Callback"}


def test_a_follow_up_the_model_already_recommended_is_kept(monkeypatch):
    a = {"disposition": "Incomplete", "followUp": "CALL_LATER", "followUpGist": "Call after 6 pm."}
    got, _ = _promote(monkeypatch, _o(*WANTS), ["Interested_No_Course"], analysis=a)
    assert got["disposition"] == "Interested_No_Course"
    assert (got["followUp"], got["followUpGist"]) == ("CALL_LATER", "Call after 6 pm.")


# ── a plain final no ─────────────────────────────────────────────────────────

def _settings(**over):
    """The service's settings with the refusal correction ON, as most tests here need it."""
    return dataclasses.replace(report.get_settings(), **{"report_refusal_correction": "on", **over})


def _refuse(outcome, analysis=None, mode="on"):
    analysis = {"disposition": "Incomplete"} if analysis is None else analysis
    s = _settings(report_refusal_correction=mode)
    with mock.patch.object(report, "get_settings", lambda: s):
        report._promote_evidenced_refusal(analysis, outcome, outcome.context["agent"])
    return analysis


@pytest.mark.parametrize("turns", [
    (("a", OPEN), ("u", "नहीं।"), ("a", BYE)),
    (("a", OPEN), ("u", "नहीं नहीं sir"), ("a", BYE), ("u", "हाँ ठीक है")),     # a courtesy after our goodbye
    (("a", OPEN), ("u", "हाँ"), ("a", "माफ़ कीजिए, " + OPEN), ("u", "नहीं चाहिए"), ("a", BYE)),  # the LAST answer
    (("a", OPEN), ("u", "हमको नहीं लेना है admission"), ("a", BYE)),
])
def test_a_plain_no_to_the_offer_is_the_scripts_refusal(turns):
    got = _refuse(_o(*turns))
    assert (got["disposition"], got["dispositionPromotedFrom"]) == ("Not_Interested", "Incomplete")
    assert got["followUp"] == "SKIP" and got["followUpGist"].startswith("Skip — the caller refused: ")


@pytest.mark.parametrize("turns", [
    (("a", OPEN + " हेलो? क्या आप मुझे सुन पा रहे हैं?"), ("u", "नहीं।")),     # cannot hear us
    (("a", OPEN), ("u", "अभी नहीं।"), ("a", BYE)),                              # not now
    (("a", OPEN), ("u", "आज नहीं करेंगे"), ("a", BYE)),
    (("a", OPEN), ("u", "ना।"), ("u", "हाँ।"), ("a", BYE)),                     # no and yes in one breath
    (("a", OPEN), ("u", "ना।"), ("a", BYE)),                                    # a bare "ना" is a filler too
    (("a", "क्या मैं Asha जी से बात कर रही हूँ?"), ("u", "नहीं।"), ("a", BYE)),   # the wrong person, not a refusal
    (("a", OPEN), ("u", "नहीं समझ आया"), ("a", OPEN)),
    (("a", OPEN), ("u", "नहीं"), ("a", COURSE), ("u", "computer वाला देखना है")),  # they went on talking
    (("u", "नहीं।"),),                                                          # no question was asked
    (("a", OPEN), ("u", "हाँ"), ("a", COURSE), ("u", "नहीं चाहिए"), ("a", BYE)),  # not these four, perhaps another
])
def test_these_are_not_a_refusal_of_the_offer(turns):
    assert _refuse(_o(*turns)) == {"disposition": "Incomplete"}


def test_the_refusal_rule_only_fills_the_no_conclusion_label():
    said_no = (("a", OPEN), ("u", "नहीं।"), ("a", BYE))
    for label in ("Callback", "Interested_No_Course", "Wrong_Person", "Not_Interested"):
        assert _refuse(_o(*said_no), {"disposition": label}) == {"disposition": label}
    asked_back = {"disposition": "Incomplete", "callbackRequested": True}
    assert _refuse(_o(*said_no), dict(asked_back)) == asked_back
    undefined = _agent(systemPrompt=SCRIPT.replace("- Not_Interested: said no.\n", ""))
    assert _refuse(_o(*said_no, agent=undefined)) == {"disposition": "Incomplete"}
    assert _refuse(_o(*said_no), mode="off") == {"disposition": "Incomplete"}


# ── through the whole report, in order ───────────────────────────────────────

def _report(monkeypatch, outcome, analysed, second=None, **settings):
    posted, s = [], _settings(**settings)
    monkeypatch.setattr(report, "get_settings", lambda: s)

    async def capture(inst, tok, payload):
        posted.append(payload)
        return True

    async def analyse(o):
        return dict(analysed)

    async def ask(s, base_url, api_key, model, prompt, corr):
        return {"disposition": second}

    async def no_cache(o, d):
        return None
    monkeypatch.setattr(report.admin_core, "post_report", capture)
    monkeypatch.setattr(report, "_analyze", analyse)
    monkeypatch.setattr(report, "_analysis_request", ask)
    monkeypatch.setattr(report, "_analysis_targets", lambda s: [("u", "k", "m")])
    monkeypatch.setattr(report, "_ladder_tts_cache", no_cache)
    assert asyncio.run(report.build_and_post_report(outcome, "cu")) is True
    return posted[-1]


def test_wanting_it_and_asking_to_be_rung_later_is_an_enquiry_with_a_callback(monkeypatch):
    o = _o(("a", OPEN), ("u", "हाँ लेना है, अभी busy हूँ शाम को call कीजिए"), ("a", PROMISE))
    p = _report(monkeypatch, o, {"disposition": "Incomplete", "callbackRequested": True,
                                 "callbackTimeText": "शाम को"}, second="Interested_No_Course")
    assert p["disposition"] == "Interested_No_Course" and p["callbackRequested"] is True
    assert p["dispositionPromotedFrom"] == "Incomplete" and p["followUp"] == "CALL"


def test_not_now_stays_a_callback_and_a_plain_no_stops_the_calls(monkeypatch):
    later = _o(("a", OPEN), ("u", "अभी नहीं, बाद में call करना"), ("a", BYE))
    p = _report(monkeypatch, later, {"disposition": "Incomplete", "callbackRequested": True})
    assert p["disposition"] == "Callback"
    no = _o(("a", OPEN), ("u", "नहीं चाहिए"), ("a", BYE))
    p = _report(monkeypatch, no, {"disposition": "Incomplete", "callbackRequested": False})
    assert p["disposition"] == "Not_Interested" and p["dispositionPromotedFrom"] == "Incomplete"


def test_an_agent_without_label_definitions_is_reported_exactly_as_before(monkeypatch):
    plain = _agent(systemPrompt="Be warm.")
    o = _o(("a", OPEN), ("u", "हाँ लेना है"), ("a", PROMISE), agent=plain)
    p = _report(monkeypatch, o, {"disposition": "Incomplete", "callbackRequested": False},
                second="Interested_No_Course")
    assert p["disposition"] == "Incomplete" and p["dispositionPromotedFrom"] is None
    o = _o(("a", OPEN), ("u", "नहीं।"), ("a", BYE), agent=plain)
    p = _report(monkeypatch, o, {"disposition": "Incomplete", "callbackRequested": False})
    assert p["disposition"] == "Incomplete"
