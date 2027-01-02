"""The fault on an answer that lost marks is underlined (Circles copy, 2026-12-16: a lost step left unmarked)."""
from app.services.copy_check import prompt_builder as pb


def test_the_fault_is_underlined_on_an_answer_that_lost_marks():
    s = pb.GRADING_SYSTEM
    assert "where the answer went wrong" in s
    assert "at most TWO per question" in s
    assert "Never on text that is right" in s
    assert "ONLY a wrong word" not in s          # the old rule that left a lost step unmarked
