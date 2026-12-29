"""Copy check: an "attempt any N" group with `units` counts whole questions
whose parts were read as separate questions (all parts count, or none).

ICSE Chemistry model paper, Section B "attempt any FOUR" of Q3-Q8, each
10 marks in three parts; Section A (40) compulsory.
"""
from __future__ import annotations

from app.services.copy_check.choice_groups import counted_flags, group_units, resolve_paper_max

ROMAN = ["i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii", "xiii", "xiv", "xv"]
# Section B part marks, as printed: Q3 3+3+4, Q4 3+3+4, Q5 4+3+3, Q6 3+4+3, Q7 3+3+4, Q8 3+3+4.
B_PARTS = {3: [3, 3, 4], 4: [3, 3, 4], 5: [4, 3, 3], 6: [3, 4, 3], 7: [3, 3, 4], 8: [3, 3, 4]}


def _v(qid, marks, mx, answer="text", rows=None, status="COMPLETED"):
    return {"question_id": qid, "marks_awarded": marks, "max_marks": mx, "extracted_answer": answer,
            "answer_rows": rows, "status": status, "verdict": None}


# A copy as the AI marked it: Section B 10, 7, 9.5, 9, 8, 10.
B_MARKS = {3: [3, 3, 4], 4: [2, 2.5, 2.5], 5: [4, 3, 2.5], 6: [3, 3, 3], 7: [3, 2, 3], 8: [3, 3, 4]}


def _marked_copy():
    verdicts = [_v(f"1.{r}", 1, 1) for r in ROMAN]
    verdicts += [_v(f"2.{r}", m, 5) for r, m in zip(ROMAN, [4.5, 4, 5, 5, 5])]
    for n, marks in B_MARKS.items():
        verdicts += [_v(f"{n}.{r}", m, mx) for r, m, mx in zip(ROMAN, marks, B_PARTS[n])]
    ids = [f"{n}.{r}" for n in B_PARTS for r in ROMAN[:3]]
    units = [[f"{n}.{r}" for r in ROMAN[:3]] for n in B_PARTS]
    return verdicts, {"question_ids": ids, "attempt": 4, "policy": "best", "units": units}


def test_best_counts_the_four_best_whole_questions():
    verdicts, group = _marked_copy()
    flags = counted_flags(verdicts, [group])
    dropped = sorted(q for q, counted in flags.items() if not counted)
    assert dropped == ["4.i", "4.ii", "4.iii", "7.i", "7.ii", "7.iii"]
    counted = sum(v["marks_awarded"] for v in verdicts if flags[v["question_id"]])
    assert counted == 77.0
    assert resolve_paper_max([{"question_id": v["question_id"], "max_marks": v["max_marks"]} for v in verdicts],
                             [group]) == 80


def test_without_units_the_same_group_keeps_four_parts():
    # The four best parts: 53.5 out of 56 on an 80-mark paper.
    verdicts, group = _marked_copy()
    group = {k: v for k, v in group.items() if k != "units"}
    flags = counted_flags(verdicts, [group])
    assert sum(v["marks_awarded"] for v in verdicts if flags[v["question_id"]]) == 53.5
    assert resolve_paper_max([{"question_id": v["question_id"], "max_marks": v["max_marks"]} for v in verdicts],
                             [group]) == 56


def test_first_counts_whole_questions_in_answer_order():
    layout = {"pages": [{"page_id": "p1", "lines": [{"line_id": f"r{i}"} for i in range(6)]}]}
    # Q2 parts answered at rows 0-1, Q1 at row 2-3, Q3 at row 4.
    verdicts = [_v("1a", 1, 2, rows=["r2"]), _v("1b", 1, 2, rows=["r3"]),
                _v("2a", 1, 2, rows=["r0"]), _v("2b", 1, 2, rows=["r1"]),
                _v("3a", 2, 2, rows=["r4"]), _v("3b", 2, 2, rows=["r5"])]
    group = {"question_ids": ["1a", "1b", "2a", "2b", "3a", "3b"], "attempt": 2, "policy": "first",
             "units": [["1a", "1b"], ["2a", "2b"], ["3a", "3b"]]}
    flags = counted_flags(verdicts, [group], layout)
    assert flags == {"1a": True, "1b": True, "2a": True, "2b": True, "3a": False, "3b": False}


def test_a_unit_with_one_attempted_part_is_attempted():
    verdicts = [_v("1a", 0, 2, answer=""), _v("1b", 1, 2),
                _v("2a", 0, 2, answer=""), _v("2b", 0, 2, answer=""),
                _v("3a", 0, 2, answer=""), _v("3b", 0, 2, answer="")]
    group = {"question_ids": ["1a", "1b", "2a", "2b", "3a", "3b"], "attempt": 2, "policy": "best",
             "units": [["1a", "1b"], ["2a", "2b"], ["3a", "3b"]]}
    flags = counted_flags(verdicts, [group])
    # Q1 attempted; the second slot goes to the first unattempted question in paper order.
    assert [q for q, c in flags.items() if c] == ["1a", "1b", "2a", "2b"]


def test_group_units_keep_only_present_members_and_place_leftovers_alone():
    group = {"question_ids": ["a", "b", "c", "d"], "units": [["a", "b", "x"], ["b", "c"]]}
    assert group_units(group, ["a", "b", "c", "d"]) == [["a", "b"], ["c"], ["d"]]
    assert group_units(group, ["c", "d"]) == [["c"], ["d"]]
    assert group_units({"question_ids": ["a", "b"]}, ["a", "b"]) == [["a"], ["b"]]
