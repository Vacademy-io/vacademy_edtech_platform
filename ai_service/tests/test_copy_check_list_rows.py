"""One-mark objective answers on a list page keep the grader's correct option on
their own row and page."""
from app.services.copy_check import annotator as a


def _verdict(qid, max_marks, row):
    return {"question_id": qid, "max_marks": max_marks,
            "annotations": [{"style": "cross", "target": row}, {"style": "score", "target": row, "text": "0/1"}]}


def test_list_row_objectives_are_the_one_mark_answers_on_list_pages():
    layout = {"structure": {"pages": {"p1": "one_line_list", "p2": "written"},
                            "answers": {"q1": ["p1_r4"], "q2": ["p1_r5"], "q9": ["p2_r3"]}}}
    verdicts = [_verdict("q1", 1, "p1_r4"), _verdict("q2", 2, "p1_r5"), _verdict("q9", 1, "p2_r3"),
                _verdict("q5", 1, "p1_r9")]
    assert a._list_row_objectives(layout, verdicts) == {"q1"}
    assert a._list_row_objectives({}, verdicts) == set()
