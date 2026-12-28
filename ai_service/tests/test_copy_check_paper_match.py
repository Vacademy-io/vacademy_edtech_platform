"""A copy written for another paper is refused, not marked 0 and billed.

A student's English Language & Literature copy was checked against a test that
held the Communicative paper: no answer found for most questions, 0/86 and
3.5/67 on the checked copies, credits charged each time. paper_match decides
when a copy answers some other paper: most of the paper's marks unanswered AND
most of the copy's writing in no answer.
"""
from __future__ import annotations

from app.services.copy_check import paper_match
from app.services.copy_check.failure import PAPER_MISMATCH, CopyCheckFailure, error_code_for


def _layout(rows: int, page: str = "p1") -> dict:
    return {"pages": [{"page_id": page, "lines": [
        {"line_id": f"{page}_r{i}", "text": f"the student wrote line {i} of an answer"} for i in range(1, rows + 1)
    ]}]}


def _answered(qid, first, last, marks=1.0, max_marks=2.0):
    return {"question_id": qid, "marks_awarded": marks, "max_marks": max_marks, "status": "COMPLETED",
            "verdict": "partial", "extracted_answer": "an answer", "answer_rows": [first, last], "annotations": []}


def _blank(qid, max_marks=2.0):
    return {"question_id": qid, "marks_awarded": 0.0, "max_marks": max_marks, "status": "COMPLETED",
            "verdict": "unattempted", "extracted_answer": "", "answer_rows": [], "annotations": []}


def _wrong_paper():
    """10 questions; the grader placed answers to 2 of them on 12 of 60 rows."""
    verdicts = [_answered("q1", "p1_r1", "p1_r6"), _answered("q2", "p1_r7", "p1_r12")]
    verdicts += [_blank(f"q{i}") for i in range(3, 11)]
    return verdicts, _layout(60)


def test_a_copy_of_another_paper_is_a_mismatch():
    verdicts, layout = _wrong_paper()
    m = paper_match.check(verdicts, layout)
    assert m is not None
    assert (m.unanswered, m.questions, m.unanswered_marks, m.paper_marks) == (8, 10, 16.0, 20.0)
    assert (m.stray_lines, m.written_lines) == (48, 60)


def test_a_student_who_answered_little_wrote_little_and_is_checked():
    # 2 of 10 answered, and those answers are nearly all the writing on the copy.
    verdicts = [_answered("q1", "p1_r1", "p1_r25"), _answered("q2", "p1_r26", "p1_r45")]
    verdicts += [_blank(f"q{i}") for i in range(3, 11)]
    assert paper_match.check(verdicts, _layout(50)) is None


def test_an_almost_blank_copy_is_checked_as_before():
    verdicts = [_blank(f"q{i}") for i in range(1, 11)]
    assert paper_match.check(verdicts, _layout(12)) is None


def test_a_copy_that_answers_most_of_the_paper_is_checked():
    verdicts = [_answered(f"q{i}", f"p1_r{i}", f"p1_r{i}") for i in range(1, 6)]
    verdicts += [_blank(f"q{i}") for i in range(6, 11)]
    # Half the marks unanswered: below the limit, however much writing is unplaced.
    assert paper_match.check(verdicts, _layout(80)) is None


def test_a_short_paper_says_too_little():
    verdicts, layout = _wrong_paper()
    assert paper_match.check(verdicts[:4], layout) is None


def test_a_question_the_grader_could_not_mark_counts_as_answered():
    verdicts, layout = _wrong_paper()
    for v in verdicts[2:7]:
        v.update(status="FAILED")
    assert paper_match.check(verdicts, layout) is None


def test_parts_a_choice_lets_the_student_skip_are_not_unanswered():
    # Answered q1..q4 on most of the copy; q5..q10 are "any 1 of 6": five skipped by design.
    verdicts = [_answered(f"q{i}", f"p1_r{10 * i - 9}", f"p1_r{10 * i}") for i in range(1, 5)]
    verdicts += [_blank(f"q{i}") for i in range(5, 11)]
    layout = _layout(60)
    group = [{"question_ids": [f"q{i}" for i in range(5, 11)], "attempt": 1, "policy": "best"}]
    assert paper_match.check(verdicts, layout, group) is None


def test_rows_the_grader_marked_and_a_duplicate_answer_count_as_answered():
    verdicts, layout = _wrong_paper()
    verdicts[0]["annotations"] = [{"style": "score", "target": "p1_r40"}]       # q1 runs r1..r40
    assert paper_match.check(verdicts, layout) is None
    verdicts, layout = _wrong_paper()
    verdicts[1]["answer_rows_duplicate"] = ["p1_r20", "p1_r55"]
    assert paper_match.check(verdicts, layout) is None


def test_a_span_too_long_to_be_one_answer_is_ignored():
    verdicts, layout = _wrong_paper()
    layout = _layout(200)
    verdicts[0]["answer_rows"] = ["p1_r1", "p1_r190"]
    assert paper_match.check(verdicts, layout) is not None


def test_printed_lines_and_scribbles_are_not_writing():
    verdicts, _ = _wrong_paper()
    layout = _layout(30)
    layout["pages"][0]["lines"] += [{"line_id": f"p1_x{i}", "text": "Q. No. Roll No. Signature", "printed": True}
                                    for i in range(40)]
    layout["pages"][0]["lines"] += [{"line_id": f"p1_y{i}", "text": "x = 5"} for i in range(40)]
    assert paper_match.check(verdicts, layout) is None        # 30 lines of writing: too few to judge


def test_the_message_says_what_was_found_and_what_to_do():
    m = paper_match.check(*_wrong_paper())
    text = paper_match.message(m)
    assert "no answer was found for 8 of 10 questions (16 of 20 marks)" in text
    assert "80% of the writing" in text
    assert "question paper the students wrote" in text and "Nothing was charged." in text


def test_the_switch_reads_the_environment(monkeypatch):
    monkeypatch.delenv("COPY_CHECK_PAPER_MATCH", raising=False)
    assert paper_match.enabled() is True
    monkeypatch.setenv("COPY_CHECK_PAPER_MATCH", "off")
    assert paper_match.enabled() is False


def test_the_failure_carries_its_own_code():
    assert error_code_for(CopyCheckFailure(PAPER_MISMATCH, "x")) == "paper_mismatch"
