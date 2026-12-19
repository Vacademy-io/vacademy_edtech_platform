"""Objective questions marked several per call (copy_check/batch_grading.py)."""

import asyncio
import json

from app.services.copy_check import batch_grading
from app.services.copy_check.grader import CopyCheckGrader
from app.services.copy_check.prompt_builder import build_batch_grading_prompt

LAYOUT = {"pages": [
    {"page_id": "p1", "vision_text": "1) b  2) c", "lines": [
        {"line_id": "p1_r1", "text": "1) b"}, {"line_id": "p1_r2", "text": "2) c"}]},
    {"page_id": "p2", "vision_text": "3) a", "lines": [{"line_id": "p2_r1", "text": "3) a"}]},
]}


def _mcq(n, key="Option 2: B. two"):
    return {
        "question_id": f"q{n}", "question_text": f"Question {n}?", "question_type": "MCQS", "max_marks": 1.0,
        "options": [{"id": "a", "text": "A. one"}, {"id": "b", "text": "B. two"}],
        "correct_answer": key, "question_number": n, "paper_label": str(n),
    }


RUBRIC = {"max_marks": 1.0, "rubric": [{"criteria_name": "Correct answer", "max_marks": 1.0}]}


class _Resolver:
    async def resolve(self, q, model):
        return RUBRIC


class _LLM:
    def __init__(self, reply):
        self.reply = reply
        self.calls = []

    async def chat_completion(self, **kwargs):
        self.calls.append(kwargs)
        content = self.reply(kwargs) if callable(self.reply) else self.reply
        return {"content": content, "usage": {"prompt_tokens": 900, "completion_tokens": 120}}


def _verdict(n, marks=1.0, confidence=0.9):
    return {"question": f"#{n}", "marks_awarded": marks, "confidence": confidence, "extracted_answer": "b",
            "criteria_breakdown": [], "annotations": []}


def _pregrade(llm, questions, located=None, structure=None):
    g = CopyCheckGrader(llm=llm)
    out = asyncio.run(batch_grading.pregrade(
        g, questions, [str(q["paper_label"]) for q in questions], _Resolver(), LAYOUT, None,
        located or {}, [q["question_id"] for q in questions], ["p1", "p2"], structure or {}))
    return g, out


def test_only_keyed_choice_or_one_mark_questions_are_batched():
    assert batch_grading.batchable(_mcq(1))
    assert batch_grading.batchable({"question_type": "ONE_WORD", "max_marks": 1, "correct_answer": "here"})
    # No key: the grader has to judge it, on its own.
    assert not batch_grading.batchable({**_mcq(1), "correct_answer": None})
    # A keyed numerical worth more than a mark carries method marks.
    assert not batch_grading.batchable({"question_type": "NUMERIC", "max_marks": 3, "correct_answer": "748"})
    assert not batch_grading.batchable({"question_type": "LONG_ANSWER", "max_marks": 5})


def test_the_prompt_carries_every_question_once_and_the_transcript_once():
    qs = [_mcq(1), _mcq(2, "Option 1: A. one")]
    prompt = build_batch_grading_prompt(qs, {"q1": RUBRIC, "q2": RUBRIC}, LAYOUT, None, ["7", "8"])
    assert "### Question #1" in prompt and "### Question #2" in prompt
    assert prompt.count("---- Page p1 ----") == 1
    assert "**Correct answer:** Option 1: A. one" in prompt
    assert "do NOT grade these):** 7, 8" in prompt
    assert '"results"' in prompt


def test_one_call_marks_the_batch_and_is_counted_as_its_own_step():
    llm = _LLM(json.dumps({"results": [_verdict(1), _verdict(2, 0.0), _verdict(3)]}))
    g, out = _pregrade(llm, [_mcq(1), _mcq(2), _mcq(3)])
    assert len(llm.calls) == 1
    assert set(out) == {"q1", "q2", "q3"}
    assert out["q2"]["marks_awarded"] == 0.0 and "question" not in out["q2"]
    assert g.stage_ledger()["grade_batch"] == {"calls": 1, "prompt": 900, "cached": 0, "completion": 120, "reasoning": 0}


def test_a_skipped_or_unsure_question_is_left_for_its_own_call():
    # #2 is missing from the reply and #3 came back with low confidence.
    llm = _LLM(json.dumps({"results": [_verdict(1), _verdict(3, confidence=0.3)]}))
    _g, out = _pregrade(llm, [_mcq(1), _mcq(2), _mcq(3)])
    assert set(out) == {"q1"}


def test_a_failed_or_unreadable_batch_returns_nothing():
    def boom(_kwargs):
        raise RuntimeError("gateway down")

    _g, out = _pregrade(_LLM(boom), [_mcq(1), _mcq(2)])
    assert out == {}
    _g, out = _pregrade(_LLM("sorry, I cannot do that"), [_mcq(1), _mcq(2)])
    assert out == {}


def test_written_questions_and_a_lone_objective_one_are_not_sent():
    llm = _LLM(json.dumps({"results": [_verdict(1)]}))
    long_answer = {"question_id": "q9", "question_text": "Explain.", "question_type": "LONG_ANSWER",
                   "max_marks": 5.0, "paper_label": "9"}
    _g, out = _pregrade(llm, [_mcq(1), long_answer])
    assert out == {} and llm.calls == []


def test_batches_are_split_at_the_batch_size(monkeypatch):
    monkeypatch.setattr(batch_grading, "BATCH_SIZE", 2)

    def reply(kwargs):
        n = kwargs["messages"][1]["content"].count("### Question #")
        return json.dumps({"results": [_verdict(i + 1) for i in range(n)]})

    llm = _LLM(reply)
    _g, out = _pregrade(llm, [_mcq(n) for n in range(1, 6)])
    # 5 questions, 2 per call: two calls, and the fifth has no one to share with.
    assert len(llm.calls) == 2 and set(out) == {"q1", "q2", "q3", "q4"}


def test_a_batch_is_shown_the_pages_of_all_its_questions():
    llm = _LLM(json.dumps({"results": [_verdict(1), _verdict(2)]}))
    # 3 pages so one page either side of p1 is not the whole copy.
    layout = {"pages": LAYOUT["pages"] + [{"page_id": "p3", "vision_text": "x", "lines": [{"line_id": "p3_r1", "text": "x"}]},
                                          {"page_id": "p4", "vision_text": "y", "lines": [{"line_id": "p4_r1", "text": "y"}]}]}
    g = CopyCheckGrader(llm=llm)
    qs = [_mcq(1), _mcq(2)]
    asyncio.run(batch_grading.pregrade(
        g, qs, ["1", "2"], _Resolver(), layout, None,
        {"q1": ["p1"], "q2": ["p1"]}, ["q1", "q2"], ["p1", "p2", "p3", "p4"], {}))
    prompt = llm.calls[0]["messages"][1]["content"]
    assert "---- Page p1 ----" in prompt and "---- Page p2 ----" in prompt
    assert "---- Page p4 ----" not in prompt


def test_the_switch_is_off_by_default(monkeypatch):
    from app.services import platform_settings_service as pss
    monkeypatch.delenv("COPY_CHECK_BATCH_OBJECTIVE", raising=False)
    monkeypatch.setattr(pss, "_refresh_if_stale", lambda db=None: None)
    monkeypatch.setattr(pss._cache, "values", {})
    assert batch_grading.enabled() is False
    monkeypatch.setattr(pss._cache, "values", {batch_grading.SETTING_KEY: True})
    assert batch_grading.enabled() is True
