"""Weak and strong writers scored the same on long English answers (2026-12-19).

  * a criterion on the student's language is marked on their language;
"""
import pytest

from app.services.copy_check import prompt_builder as pb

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
])
def test_a_language_criterion_is_marked_on_the_language(criterion):
    prompt = pb.build_grading_prompt(_question(), _rubric(("Content", 3, "Points"), criterion), LAYOUT)
    assert SPELLING_FREE not in prompt
    assert "Mark THAT criterion on the language actually written" in prompt


@pytest.mark.parametrize("criterion", [
    ("Point 2", 3, "Photosynthesis needs chlorophyll"),
    ("Step 2", 3, "Simplifies the expression and gets x = 5"),
    ("Accuracy", 1, "Final value correct to two decimals"),
])
def test_other_papers_keep_the_rule_that_spelling_costs_nothing(criterion):
    prompt = pb.build_grading_prompt(_question(), _rubric(("Content", 3, "Points"), criterion), LAYOUT)
    assert SPELLING_FREE in prompt
