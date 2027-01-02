"""Weak and strong writers scored the same on long English answers (2026-12-19).

  * a criterion on the student's language is marked on their language;
  * a paper's "Content - 3 | Expression - 2 | Accuracy - 1" is its criteria, not one
    more point the answer must make;
  * criteria a teacher wrote do not keep "half marks for a partially correct point";
  * a reason that states another cut than its mark is asked about once.
"""
import asyncio
import json

import pytest

from app.services import paper_digitise as pd
from app.services.copy_check import prompt_builder as pb
from app.services.copy_check.grader import CopyCheckGrader, reason_mark_conflicts
from app.services.copy_check.rubric import RubricResolver, RubricSnapshot

SPELLING_FREE = "Spelling/OCR errors do NOT reduce marks."
LAYOUT = {"pages": [{"page_id": "p1", "lines": [{"line_id": "p1_r1", "text": "he have went home", "box": [0, 0, 9, 9]}]}]}


def _rubric(*criteria, instructions=""):
    return {"max_marks": sum(c[1] for c in criteria), "evaluation_instructions": instructions,
            "rubric": [{"criteria_name": n, "max_marks": m, "evaluation_guidelines": g} for n, m, g in criteria]}


def _question(max_marks=6.0):
    return {"question_id": "q1", "question_text": "Compare the two stories.", "question_type": "LONG_ANSWER",
            "max_marks": max_marks}


# ── language criteria ───────────────────────────────────────────────────────

@pytest.mark.parametrize("criterion", [
    ("Expression", 2, ""),
    ("Grammar and spelling", 1, ""),
    ("Accuracy of content", 1, "All the sentences are formed correctly"),
    ("Accuracy", 1, "Grammar, spelling, tense and punctuation"),
    # 2026-12-24: missed, so the answer was told spelling costs nothing
    ("Accuracy of the sentences", 1, "Correct formation of sentences"),
    ("Accuracy", 1, "Correct formation of sentences"),
    ("Accuracy", 1, "Correctly formed sentences"),
    ("Accuracy", 1, "Correct construction of the sentences"),
    ("Sentence formation", 1, ""),
])
def test_a_language_criterion_is_marked_on_the_language(criterion):
    prompt = pb.build_grading_prompt(_question(), _rubric(("Content", 3, "Points"), criterion), LAYOUT)
    assert SPELLING_FREE not in prompt
    assert "Mark THAT criterion on the language actually written" in prompt
    assert "several real errors" in prompt and "cost at least half of it" in prompt


@pytest.mark.parametrize("criterion", [
    ("Point 2", 3, "Photosynthesis needs chlorophyll"),
    ("Step 2", 3, "Simplifies the expression and gets x = 5"),
    ("Accuracy", 1, "Final value correct to two decimals"),
    ("Content Quality", 1, "Efficient Organization of ideas"),
    ("above 120 words", 1, "Above 120 words with accuracy"),   # accuracy of what is not said
])
def test_other_papers_keep_the_rule_that_spelling_costs_nothing(criterion):
    prompt = pb.build_grading_prompt(_question(), _rubric(("Content", 3, "Points"), criterion), LAYOUT)
    assert SPELLING_FREE in prompt


# ── organisation criteria (2026-12-24: full marks on 16 of 17 answers) ──────

ORGANISED = "Mark it strictly: full marks only when the answer opens on the question"


@pytest.mark.parametrize("criterion", [
    ("Content Quality", 1, "Efficient Organization of ideas"),
    ("Efficiency", 2, "Organization of ideas"),
    ("Efficiency", 2, ""),
    ("Organisation", 1, ""),
    ("Presentation", 1, "Ideas well organised with a conclusion"),
    ("Expression", 2, "Coherence and flow of ideas"),
])
def test_an_organisation_criterion_is_marked_strictly(criterion):
    prompt = pb.build_grading_prompt(_question(), _rubric(("Content", 3, "Points"), criterion), LAYOUT)
    assert ORGANISED in prompt


@pytest.mark.parametrize("criterion", [
    ("Point 2", 3, "Photosynthesis needs chlorophyll"),
    ("Efficiency", 2, "Discusses the time complexity of the algorithm"),
    ("Step 1", 1, "Organises the data in a frequency table"),
    ("Content", 3, "Depth of content"),
])
def test_other_criteria_get_no_organisation_rule(criterion):
    prompt = pb.build_grading_prompt(_question(), _rubric(("Content", 3, "Points"), criterion), LAYOUT)
    assert ORGANISED not in prompt


def test_both_rules_apply_together_and_only_to_long_answers():
    rubric = _rubric(("Content", 3, "Points"), ("Efficiency", 2, "Organization of ideas"),
                     ("Accuracy", 1, "All the sentences are formed correctly"))
    prompt = pb.build_grading_prompt(_question(), rubric, LAYOUT)
    assert ORGANISED in prompt and "Mark THAT criterion on the language" in prompt
    assert SPELLING_FREE not in prompt
    short = pb.build_grading_prompt(dict(_question(), question_type="SHORT_ANSWER"), rubric, LAYOUT)
    assert ORGANISED not in short


# ── the paper's split of marks ──────────────────────────────────────────────

def _raw(points, marks=6, **over):
    return {"question_type": "LONG_ANSWER", "marks": marks, "marking_points": points, "tags": ["Bholi"], **over}


@pytest.mark.parametrize("line", [
    "Marking Rubrics: Content - 3 | Expression - 2 | Accuracy - 1",
    "Content: 3 marks, Expression: 2 marks, Accuracy: 1 mark",
    "Content (3), Expression (2) and Accuracy (1)",
])
def test_a_split_by_quality_becomes_the_criteria(line):
    rubric = pd.marking_rubric(_raw(["The teacher is patient.", "Bholi refuses Bishamber.", line]))
    assert [(c["criteria_name"], c["max_marks"]) for c in rubric["rubric"]] == [
        ("Content", 3.0), ("Expression", 2.0), ("Accuracy", 1.0)]
    content = rubric["rubric"][0]
    assert "The teacher is patient. Bholi refuses Bishamber." in content["evaluation_guidelines"]
    assert content["keywords"] == ["Bholi"]
    assert rubric["evaluation_instructions"] == pd.CRITERIA_INSTRUCTIONS
    assert pb.has_language_criterion(rubric)


@pytest.mark.parametrize("points,marks", [
    (["Definition - 1 | Formula - 2 | Answer - 1"], 4),                # steps, not qualities
    (["Content - 3 | Expression - 2 | Accuracy - 1"], 5),              # does not add up to the question
    (["Content is matched with expression in 3 ways", "Second"], 6),   # an ordinary sentence
    (["Faith: 2 incidents; content of the letter: 1 line of expression"], 3),
])
def test_anything_else_stays_a_marking_point(points, marks):
    rubric = pd.marking_rubric(_raw(points, marks=marks))
    assert [c["criteria_name"] for c in rubric["rubric"]] == [f"Point {i + 1}" for i in range(len(points))]
    assert rubric["evaluation_instructions"] == pd.POINTS_INSTRUCTIONS


def test_a_split_on_a_question_with_a_choice_serves_either_alternative():
    split = "Content - 3 | Expression - 2 | Accuracy - 1"
    rubric = pd.marking_rubric(_raw(["a1"], marking_alternatives=[
        {"marking_points": ["a1", "a2", split]}, {"marking_points": ["b1", split]}]))
    assert [c["max_marks"] for c in rubric["rubric"]] == [3.0, 2.0, 1.0]
    assert "Alternative 1: a1 a2 | Alternative 2: b1" in rubric["rubric"][0]["evaluation_guidelines"]
    assert "never a deduction" in rubric["evaluation_instructions"]


# ── instructions left over from the paper ───────────────────────────────────

def _resolved(rubric):
    async def no_llm(*_a):
        raise AssertionError("a stored rubric needs no model")
    resolver = RubricResolver(RubricSnapshot(fixed_rubric={"q1": rubric}), no_llm)
    return asyncio.run(resolver.resolve(_question()))


def test_a_teachers_criteria_lose_the_half_marks_line_when_read():
    stored = _rubric(("Content", 3, "Depth of content"), ("Efficiency", 3, "Organization of ideas"),
                     instructions=pd.POINTS_INSTRUCTIONS)
    assert _resolved(stored)["evaluation_instructions"] == pd.CRITERIA_INSTRUCTIONS
    assert stored["evaluation_instructions"] == pd.POINTS_INSTRUCTIONS   # the saved rubric is not rewritten


@pytest.mark.parametrize("names,instructions", [
    (("Point 1", "Point 2"), pd.POINTS_INSTRUCTIONS),
    (("Content", "Expression"), "Be strict on format."),
])
def test_paper_points_and_own_instructions_are_left_alone(names, instructions):
    stored = _rubric(*[(n, 3, "x") for n in names], instructions=instructions)
    assert _resolved(stored)["evaluation_instructions"] == instructions


# ── the reason and the mark ─────────────────────────────────────────────────

RUBRIC = _rubric(("Content", 3, "Points"), ("Expression", 2, ""), ("Accuracy", 1, ""))


def _verdict(content, reason, total):
    return {"marks_awarded": total, "confidence": 0.9, "annotations": [{"style": "score", "target": "p1_r1"}],
            "criteria_breakdown": [
                {"criteria_name": "Content", "marks": content, "reason": reason},
                {"criteria_name": "Expression", "marks": 1.5, "reason": "0.5 mark deducted because one long run-on"},
                {"criteria_name": "Accuracy", "marks": 1, "reason": "Full marks"}]}


WRONG = _verdict(2.5, "1 mark deducted because comparison not developed", 5)
RIGHT = _verdict(2, "1 mark deducted because comparison not developed", 4.5)


class _LLM:
    def __init__(self, *replies):
        self.replies, self.calls = list(replies), []

    async def chat_completion(self, messages, **_kw):
        self.calls.append(messages)
        reply = self.replies.pop(0)
        if isinstance(reply, Exception):
            raise reply
        return {"content": reply if isinstance(reply, str) else json.dumps(reply), "usage": {"prompt_tokens": 1}}


def _grade(*replies):
    llm = _LLM(*replies)
    out = asyncio.run(CopyCheckGrader(llm).grade_question(_question(), RUBRIC, LAYOUT, preferred_model="m"))
    return out, llm


def test_conflicts_name_the_criterion_and_both_figures():
    assert reason_mark_conflicts(RIGHT, RUBRIC) == []
    (line,) = reason_mark_conflicts(WRONG, RUBRIC)
    assert '"Content": 2.5 out of 3 is a cut of 0.5' in line and "says 1" in line


@pytest.mark.parametrize("marks,reason", [
    (2, "0.5 mark deducted because x, 0.5 mark deducted because y"),
    (1.8, "1 mark deducted because x"),                 # a 0.2 rounding
    (2, "comparison not developed"),
    (3, "Full marks"),
])
def test_agreeing_or_silent_reasons_are_not_conflicts(marks, reason):
    assert reason_mark_conflicts(_verdict(marks, reason, 4), RUBRIC) == []


def test_a_conflict_is_asked_about_once_and_the_settled_verdict_is_used():
    out, llm = _grade(WRONG, RIGHT)
    assert out["marks_awarded"] == 4.5 and len(llm.calls) == 2
    assert "2.5 out of 3" in llm.calls[1][-1]["content"]


@pytest.mark.parametrize("second", [WRONG, "not json", RuntimeError("down"), dict(RIGHT, annotations=[])])
def test_the_first_verdict_stands_when_the_reply_does_not_settle_it(second):
    out, llm = _grade(WRONG, second)
    assert out["marks_awarded"] == 5 and len(llm.calls) == 2


def test_an_agreeing_verdict_costs_one_call():
    assert len(_grade(RIGHT)[1].calls) == 1
