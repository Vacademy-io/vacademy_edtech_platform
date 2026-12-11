"""2026-12-11: "हाँ" to the assistant's question, when the agent's own script has a label for it."""
import asyncio
from types import SimpleNamespace

import pytest

from app import report

LABELS = ["Interested_Course_Named", "Interested_No_Course", "Callback", "Not_Interested", "Incomplete"]
SCRIPT = """OUTCOME
- Interested_Course_Named: named a course.
- Interested_No_Course: wants admission but named no course.
- Callback: busy or asked to be called later.
- Not_Interested: said no.
- Incomplete: never answered.
"""
ASK = "क्या आप college में admission लेना चाहते हैं?"
COURSE = "आप कौन सा course करना चाहते हैं?"
HEAR = ASK + " हेलो? क्या आप मुझे सुन पा रहे हैं?"
LATER = "कोई बात नहीं। हम बाद में call कर लेंगे। धन्यवाद!"


def _call(*turns, **agent):
    return SimpleNamespace(
        context={"agent": {**dict(systemPrompt=SCRIPT, dispositions=list(LABELS)), **agent}}, corr="c",
        transcript=[{"role": "assistant" if i % 2 == 0 else "user", "text": t} for i, t in enumerate(turns)])


def _settle(monkeypatch, outcome, label, answer=None):
    asked = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        asked.append(prompt)
        if isinstance(answer, Exception):
            raise answer
        return {"disposition": answer}
    monkeypatch.setattr(report, "_analysis_request", fake)
    a = {"disposition": label, "summary": "s", "callbackRequested": False}
    asyncio.run(report._settle_by_script(a, outcome))
    return a, asked


@pytest.mark.parametrize("yes", ["हाँ।", "जी।", "Yes.", "हाँ जी"])
def test_a_plain_yes_to_the_question_needs_no_model(monkeypatch, yes):
    a, asked = _settle(monkeypatch, _call(ASK, yes, COURSE), "Incomplete")
    assert a["disposition"] == "Interested_No_Course" and asked == []
    assert a["followUp"] == "CALL"


@pytest.mark.parametrize("turns", [(HEAR, "हाँ।", COURSE), (ASK, "हाँ?", COURSE), (ASK, "हाँ।"), (ASK, "अच्छा।", COURSE)])
def test_a_yes_that_may_mean_something_else_is_not_settled_by_the_rule(turns):
    assert not report._only_said_yes(_call(*turns))


@pytest.mark.parametrize("turns", [(ASK, "Hello.", COURSE), (ASK, "नहीं।", COURSE), ("ठीक है।", "हाँ।", "जी।")])
def test_no_yes_to_a_question_is_left_alone(monkeypatch, turns):
    a, asked = _settle(monkeypatch, _call(*turns), "Incomplete", "Interested_No_Course")
    assert a["disposition"] == "Incomplete" and asked == []


def test_a_yes_with_more_words_is_asked_with_the_script(monkeypatch):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ लेना चाहते हैं", COURSE), "Incomplete", "Interested_No_Course")
    assert a["disposition"] == "Interested_No_Course" and len(asked) == 1
    assert "named no course" in asked[0] and "Callback" not in asked[0].split("Outcomes to choose from:")[1].split("How to judge")[0]


@pytest.mark.parametrize("answer", [RuntimeError("429"), "Not_Interested", "", "Incomplete"])
def test_a_failed_or_foreign_answer_keeps_the_label(monkeypatch, answer):
    a, _ = _settle(monkeypatch, _call(ASK, "हाँ लेना चाहते हैं", COURSE), "Incomplete", answer)
    assert a["disposition"] == "Incomplete" and a["summary"] == "s"


def test_busy_filed_as_not_interested_becomes_a_callback(monkeypatch):
    a, asked = _settle(monkeypatch, _call(ASK, "अभी काम में busy हैं", LATER), "Not_Interested", "Callback")
    assert a["disposition"] == "Callback" and a["callbackRequested"] is True and len(asked) == 1


def test_a_plain_no_is_never_reopened(monkeypatch):
    a, asked = _settle(monkeypatch, _call(ASK, "नहीं।", "ठीक है, धन्यवाद।"), "Not_Interested", "Callback")
    assert a["disposition"] == "Not_Interested" and asked == []


@pytest.mark.parametrize("agent", [
    dict(systemPrompt="Be warm."), dict(systemPrompt=None), dict(dispositions=["Interested", "Incomplete"]),
    dict(systemPrompt=SCRIPT.replace("- Incomplete: never answered.\n", "")),
    dict(dispositions=["Demo_Booked", "Demo_Declined", "Incomplete"],
         systemPrompt="- Demo_Booked: a\n- Demo_Declined: b\n- Incomplete: c")])
def test_agents_without_such_a_pair_are_unchanged(monkeypatch, agent):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE, **agent), "Incomplete", "Interested_No_Course")
    assert a["disposition"] == "Incomplete" and asked == []


@pytest.mark.parametrize("label", ["Interested_Course_Named", "Interested_No_Course", "Callback"])
def test_every_other_label_is_never_asked_about(monkeypatch, label):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE, "जी", LATER), label, "Incomplete")
    assert a["disposition"] == label and asked == []
