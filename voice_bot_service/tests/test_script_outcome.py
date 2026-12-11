"""2026-12-11: a yes to "do you want it?" counts, for an agent whose script has a label for it.
Every other plain yes is still Incomplete."""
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
ASK = "नमस्ते! क्या आप college में admission लेना चाहते हैं?"
COURSE = "बहुत अच्छा। आप कौन सा course करना चाहते हैं — BBA, BCA?"
HEAR = ASK + " हेलो? क्या आप मुझे सुन पा रहे हैं?"


def _call(*turns, **agent):
    return SimpleNamespace(
        context={"agent": {**dict(systemPrompt=SCRIPT, dispositions=list(LABELS)), **agent}}, corr="c",
        transcript=[{"role": "assistant" if i % 2 == 0 else "user", "text": t} for i, t in enumerate(turns)])


def _settle(monkeypatch, outcome, label="Incomplete", answer=None):
    asked = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        asked.append(prompt)
        if isinstance(answer, Exception):
            raise answer
        return {"disposition": answer}
    monkeypatch.setattr(report, "_analysis_request", fake)
    a = {"disposition": label, "summary": "s", "callbackRequested": False}
    asyncio.run(report._settle_yes_by_script(a, outcome))
    return a, asked


@pytest.mark.parametrize("ask", [
    ASK, "तो क्या आपको college में admission लेना है?", "क्या आप इसमें interested हैं?",
    "क्या आप हमारे यहाँ से higher education का कोई course करना चाहेंगे?",
    "क्या आप college में admission लेना चाहते हैं — हाँ या नहीं?"])
@pytest.mark.parametrize("yes", ["हाँ।", "जी।", "Yes."])
def test_yes_to_the_interest_question_counts_without_a_model(monkeypatch, ask, yes):
    a, asked = _settle(monkeypatch, _call(ask, yes, COURSE))
    assert a["disposition"] == "Interested_No_Course" and a["followUp"] == "CALL" and asked == []


@pytest.mark.parametrize("turns", [
    (HEAR, "हाँ।", COURSE),                      # can you hear me?
    (COURSE, "हाँ।", "course बता दीजिए।"),        # which course?
    ("मैं आरुषि बोल रही हूँ।", "हाँ।", COURSE),     # no question
    (ASK, "Hello.", COURSE, "हाँ।", "जी।"),
    (ASK, "हाँ?", COURSE), (ASK, "अच्छा।", COURSE),
    (ASK, "नहीं।", COURSE), (ASK, "जी ना।", COURSE), (ASK, "हाँ नहीं", COURSE)])
def test_every_other_yes_is_unchanged(monkeypatch, turns):
    a, asked = _settle(monkeypatch, _call(*turns), answer="Interested_No_Course")
    assert a == {"disposition": "Incomplete", "summary": "s", "callbackRequested": False} and asked == []


def test_more_words_after_the_yes_are_checked(monkeypatch):
    call = _call(ASK, "हाँ।", COURSE, "हम तो 60 साल के हैं", "धन्यवाद")
    a, asked = _settle(monkeypatch, call, answer="Incomplete")
    assert a["disposition"] == "Incomplete" and a["summary"] == "s" and len(asked) == 1
    assert _settle(monkeypatch, call, answer="Interested_No_Course")[0]["disposition"] == "Interested_No_Course"


@pytest.mark.parametrize("answer", [RuntimeError("429"), "Interested_Course_Named", "Not_Interested", ""])
def test_a_failed_or_foreign_answer_keeps_incomplete(monkeypatch, answer):
    a, _ = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE, "दुकान पर हूँ", "ठीक है"), answer=answer)
    assert a["disposition"] == "Incomplete"


@pytest.mark.parametrize("label", LABELS[:-1])
def test_only_incomplete_is_ever_touched(monkeypatch, label):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE), label, "Interested_No_Course")
    assert a == {"disposition": label, "summary": "s", "callbackRequested": False} and asked == []


@pytest.mark.parametrize("agent", [
    dict(systemPrompt="Be warm."), dict(systemPrompt=None), dict(dispositions=["Interested", "Incomplete"]),
    dict(dispositions=["Interested", "Callback", "Not_Interested", "Incomplete"],
         systemPrompt=SCRIPT + "- Interested: wants it."),
    dict(systemPrompt=SCRIPT.replace("- Incomplete: never answered.\n", ""))])
def test_other_agents_are_unchanged(monkeypatch, agent):
    a, asked = _settle(monkeypatch, _call(ASK, "हाँ।", COURSE, **agent), answer="Interested")
    assert a["disposition"] == "Incomplete" and asked == []
