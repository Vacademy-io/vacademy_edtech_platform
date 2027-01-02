"""A deduction comment names the step that lost marks (Circles copy, 2026-12-16: \"Proof incomplete\"
alone gave the student nothing to fix)."""
from app.services.copy_check import prompt_builder as pb


def test_a_deduction_note_must_name_the_step_not_just_give_a_verdict():
    s = pb.GRADING_SYSTEM
    assert "name the\n                specific step, point or part that cost marks" in s
    assert 'never a verdict alone ("Proof incomplete", "Wrong")' in s
    assert "name each in the one note" in s


def test_a_single_criterion_answer_has_its_lost_marks_split_by_step():
    q = {"question_id": "q1", "question_text": "Prove it", "max_marks": 3, "question_type": "LONG_ANSWER"}
    rubric = {"rubric": [{"criteria_name": "Answer", "max_marks": 3, "guidance": "x"}]}
    layout = {"pages": [{"page_id": "p1", "lines": [{"line_id": "p1_r1", "text": "ans"}]}]}
    assert "splits what was lost by step" in pb.build_grading_prompt(q, rubric, layout)
