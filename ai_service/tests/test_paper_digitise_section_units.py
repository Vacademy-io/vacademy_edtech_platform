"""Paper read: "attempt any N" over a section whose questions were read as
parts counts whole questions (choice group `units`).

ICSE Chemistry model paper: Section A compulsory (Q1 15 x 1, Q2 five 5-mark
parts), Section B "attempt any FOUR" of Q3-Q8, each 10 marks in three parts.
Every part was read as its own question, so a group of the 18 parts with
attempt 4 kept the four best PARTS: the paper came out of 56, not 80.
"""
from __future__ import annotations

import copy

from app.services import paper_digitise as pd

ROMAN = ["i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii", "xiii", "xiv", "xv"]
# Section B part marks, as printed: Q3 3+3+4, Q4 3+3+4, Q5 4+3+3, Q6 3+4+3, Q7 3+3+4, Q8 3+3+4.
B_PARTS = {3: [3, 3, 4], 4: [3, 3, 4], 5: [4, 3, 3], 6: [3, 4, 3], 7: [3, 3, 4], 8: [3, 3, 4]}


def _q(number, marks, section):
    return {
        "question_number": number,
        "section": section,
        "marks": marks,
        "marks_source": "printed",
        "question": {"type": "HTML", "content": f"Question {number}?"},
        "question_type": "LONG_ANSWER",
        "marking_points": ["a point"],
        "tags": ["t"],
        "level": "medium",
    }


def _icse_round(attempt_b=4):
    qs = [_q(f"1({r})", 1, "Section A") for r in ROMAN]
    qs += [_q(f"2({r})", 5, "Section A") for r in ROMAN[:5]]
    for n, marks in B_PARTS.items():
        qs += [_q(f"{n}({r})", m, "Section B") for r, m in zip(ROMAN, marks)]
    return {"title": "ICSE Chemistry", "total_marks": 80,
            "sections": [{"name": "Section A", "instruction": "Compulsory", "attempt": None},
                         {"name": "Section B", "instruction": "Attempt any four", "attempt": attempt_b}],
            "questions": qs}


def _build(round_):
    return pd.build_paper([copy.deepcopy(round_)], pdf_url="https://x/p.pdf", file_name="p.pdf",
                          expected_total=None)


# ---------------------------------------------------------------------------
# the paper read
# ---------------------------------------------------------------------------

def test_a_section_choice_over_parts_counts_whole_questions():
    paper = _build(_icse_round())
    [group] = paper.choice_groups
    assert group["label"] == "Section B" and group["attempt"] == 4
    assert len(group["question_indexes"]) == 18
    numbers = [[paper.raw_questions[i]["question_number"] for i in unit] for unit in group["units"]]
    assert numbers == [[f"{n}({r})" for r in ROMAN[:3]] for n in B_PARTS]
    assert paper.paper_total == 80
    assert not [w for w in paper.warnings if "add up" in w]


def test_a_section_whose_questions_stand_alone_has_no_units():
    round_ = {"title": "HSC", "total_marks": 24,
              "sections": [{"name": "Section C", "instruction": "Attempt any 8", "attempt": 8}],
              "questions": [_q(str(n), 3, "Section C") for n in range(15, 27)]}
    [group] = _build(round_).choice_groups
    assert "units" not in group


def test_a_choice_among_the_parts_of_one_question_keeps_the_parts():
    # "Q5. Attempt any SIX of (a)-(h)": the parts are what the student picks from.
    round_ = {"title": "Maths", "total_marks": 12,
              "sections": [{"name": "Q5", "instruction": "Attempt any six", "attempt": 6}],
              "questions": [_q(f"5({p})", 2, "Q5") for p in "abcdefgh"]}
    paper = _build(round_)
    [group] = paper.choice_groups
    assert "units" not in group and paper.paper_total == 12


def test_parts_without_a_question_number_keep_the_old_reading():
    round_ = _icse_round()
    for q in round_["questions"]:
        if q["section"] == "Section B":
            q["question_number"] = "(" + q["question_number"].split("(")[1]
    [group] = _build(round_).choice_groups
    assert "units" not in group


def test_paper_total_counts_whole_units():
    raw = [{"marks": m} for m in (3, 3, 4, 2, 2)]
    groups = [{"question_indexes": [0, 1, 2, 3, 4], "attempt": 1, "units": [[0, 1, 2], [3, 4]]}]
    assert pd.paper_total(raw, groups) == 10


# ---------------------------------------------------------------------------
# when the parts are NOT one question
# ---------------------------------------------------------------------------

def test_a_bare_number_beside_a_lettered_one_is_two_questions():
    # Seen on a class 7 paper: "4" and "4b" are different questions (Q6 misread).
    numbers = ["1", "2", "3", "4", "4b", "5", "7", "8", "9", "10", "11", "12", "13"]
    round_ = {"title": "C7", "total_marks": 18,
              "sections": [{"name": "Section B", "instruction": "Attempt any 9", "attempt": 9}],
              "questions": [_q(n, 2, "Section B") for n in numbers]}
    paper = _build(round_)
    [group] = paper.choice_groups
    assert "units" not in group and paper.paper_total == 18


def test_parts_that_are_alternatives_keep_the_flat_choice_when_it_fits_the_paper():
    # "Attempt any TWO of Q36-Q38", each "(a) ... OR (b) ..." read as two 5-mark
    # questions: added up as units the section would be out of 20, the paper says 10.
    round_ = {"title": "Alt", "total_marks": 10,
              "sections": [{"name": "Section E", "instruction": "Attempt any two", "attempt": 2}],
              "questions": [_q(f"{n}({p})", 5, "Section E") for n in (36, 37, 38) for p in "ab"]}
    paper = _build(round_)
    [group] = paper.choice_groups
    assert "units" not in group and paper.paper_total == 10


def test_units_stay_when_neither_reading_matches_but_units_come_closer():
    # CA Tax, Division B: Q1 compulsory read inside the section, 70 printed.
    parts = {"1": [14], "2": [5, 3, 6], "3": [8, 4, 2], "4": [3, 3, 2, 6], "5": [4, 4, 4, 6], "6": [6, 4, 4]}
    qs = []
    for n, marks in parts.items():
        qs += [_q(n if len(marks) == 1 else f"{n}({chr(97 + i)})", m, "Division B") for i, m in enumerate(marks)]
    round_ = {"title": "Tax", "total_marks": 70,
              "sections": [{"name": "Division B", "instruction": "Attempt any five", "attempt": 5}],
              "questions": qs}
    paper = _build(round_)
    [group] = paper.choice_groups
    assert len(group["units"]) == 6 and paper.paper_total == 74


def test_without_a_stated_total_the_parts_alone_decide():
    round_ = _icse_round()
    round_["total_marks"] = None
    paper = _build(round_)
    assert paper.choice_groups[0].get("units") and paper.paper_total == 80
