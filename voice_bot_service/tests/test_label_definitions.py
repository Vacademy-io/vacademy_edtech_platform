"""2026-12-10: two look-alike outcome labels are told apart by the agent's own definitions."""
import asyncio
from types import SimpleNamespace

import pytest

from app import report

LABELS = ["Interested_Course_Named", "Interested_No_Course", "Not_Interested", "Incomplete"]
SCRIPT = """Be warm.
OUTCOME (for the call report)
- Interested_Course_Named: named a course or a subject such as computer.
- Interested_No_Course: named nothing.
- Not_Interested: said no.
- Incomplete: never answered.
"""


def _agent(**over):
    return {**dict(name="A", systemPrompt=SCRIPT, dispositions=list(LABELS)), **over}


def test_only_fully_defined_look_alikes_form_a_group():
    assert report._look_alike_labels(_agent()) == [[
        ("Interested_Course_Named", "named a course or a subject such as computer."),
        ("Interested_No_Course", "named nothing.")]]
    for over in (dict(dispositions=["Interested", "Incomplete"]), dict(dispositions=[]),
                 dict(dispositions=LABELS + ["Interested_Later"]), dict(systemPrompt=None),
                 dict(systemPrompt="If Interested_Course_Named then stop. Interested_No_Course is a label.")):
        assert report._look_alike_labels(_agent(**over)) == [], over


def _run(monkeypatch, agent, answers):
    asked = []

    async def fake(s, base_url, api_key, model, prompt, corr):
        asked.append(prompt)
        a = answers[len(asked) - 1]
        if isinstance(a, Exception):
            raise a
        return {"disposition": a}
    monkeypatch.setattr(report, "_analysis_request", fake)
    o = SimpleNamespace(context={"agent": agent}, corr="c",
                        transcript=[{"role": "assistant", "text": "कौन सा course?"},
                                    {"role": "user", "text": "computer वाला"}])
    return asyncio.run(report._analyze(o))["disposition"], asked


def test_a_look_alike_label_is_settled_by_the_definition(monkeypatch):
    got, asked = _run(monkeypatch, _agent(), ["Interested_No_Course", "Interested_Course_Named"])
    assert got == "Interested_Course_Named" and len(asked) == 2
    assert "a subject such as computer" in asked[1] and "computer वाला" in asked[1]
    assert "easy to confuse" not in asked[0], "the main question is unchanged"


@pytest.mark.parametrize("label", ["Not_Interested", "Incomplete"])
def test_every_other_label_is_never_asked_about(monkeypatch, label):
    got, asked = _run(monkeypatch, _agent(), [label])
    assert got == label and len(asked) == 1


def test_an_agent_without_definitions_is_unchanged(monkeypatch):
    got, asked = _run(monkeypatch, _agent(systemPrompt="Be warm."), ["Interested_No_Course"])
    assert got == "Interested_No_Course" and len(asked) == 1


@pytest.mark.parametrize("second", [RuntimeError("down"), "Not_Interested", ""])
def test_a_failed_or_foreign_answer_keeps_the_first_label(monkeypatch, second):
    got, _ = _run(monkeypatch, _agent(), ["Interested_No_Course", second])
    assert got == "Interested_No_Course"
