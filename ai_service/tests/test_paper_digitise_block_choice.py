"""A choice printed on ONE question inside a section ("11. Answer any FIVE of the
following six") counts only the parts the student answers.

A CBSE English paper read "Q10: any TWO of three extracts" and "Q11: any FIVE of
six" only into a note: every part stayed in the total, 86 on an 80-mark paper,
and every checked copy was out of 86.
"""
from __future__ import annotations

import copy

from app.services import paper_digitise as pd
from app.services import paper_numbering


def _q(number, marks, section="Section D"):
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


def _literature_round(**extra):
    """Section D of the paper: Q10 (a)-(c) 4 marks each, any TWO; Q11 (i)-(vi) 2
    marks each, any FIVE; Q12 8 marks. 8 + 10 + 8 = 26 on a 26-mark paper."""
    qs = [_q(f"10({p})", 4) for p in "abc"]
    qs += [_q(f"11({p})", 2) for p in ("i", "ii", "iii", "iv", "v", "vi")]
    qs += [_q("12", 8)]
    return {"title": "Literature", "total_marks": 26,
            "sections": [{"name": "Section D", "instruction": "Literature", "attempt": None}],
            "questions": qs, **extra}


_HEADERS = (
    '<h2>SECTION D - LITERATURE</h2>\n'
    '<div class="question">10. Read the given extracts and answer the questions briefly for any TWO of the '
    'three extracts, (a), (b), or (c): (4+4=8 Marks)</div>\n'
    '<p>(a) The great night duly arrived ...</p>\n'
    '<h2>11. Answer any FIVE of the following six questions in 30-40 words each : (5 x 2=10 Marks)</h2>\n'
    '<p>(i) Why did the narrator ...</p>\n'
    '<div class="question">12. Answer any one of the two, (a) or (b), in about 150 words (8 Marks)</div>\n'
)


def _build(round_, declared_choices=()):
    return pd.build_paper([copy.deepcopy(round_)], pdf_url="https://x/p.pdf", file_name="p.pdf",
                          expected_total=None, declared_choices=declared_choices)


def _groups(paper):
    return [(g["label"], g["attempt"], g["question_numbers"]) for g in paper.choice_groups]


# ---------------------------------------------------------------------------
# the paper's own headers
# ---------------------------------------------------------------------------

def test_the_any_n_of_m_headers_are_read_off_the_paper():
    assert paper_numbering.declared_choices(_HEADERS) == [
        {"number": "10", "attempt": 2, "of": 3},
        {"number": "11", "attempt": 5, "of": 6},
        {"number": "12", "attempt": 1, "of": 2},
    ]


def test_a_header_without_both_counts_is_not_a_choice():
    html = ('<div class="question">4. List any two structural challenges.</div>\n'
            '<div class="question">5. Attempt any FIVE questions.</div>\n'
            '<div class="question">6. Answer any three of the following three.</div>\n'
            '<p>Explain, in any two of the three ways, ...</p>')
    assert paper_numbering.declared_choices(html) == []


def test_the_papers_header_makes_the_total_the_printed_maximum():
    paper = _build(_literature_round(), paper_numbering.declared_choices(_HEADERS))
    assert paper.marks_total == 32                    # every printed part, as before
    assert paper.paper_total == 26
    assert _groups(paper) == [
        ("Q10", 2, ["10(a)", "10(b)", "10(c)"]),
        ("Q11", 5, ["11(i)", "11(ii)", "11(iii)", "11(iv)", "11(v)", "11(vi)"]),
    ]
    # Q12 is one question holding both alternatives: no parts to choose between.
    assert not any("add up to" in w for w in paper.warnings)
    assert [paper.raw_questions[i]["question_number"] for i in paper.choice_groups[1]["question_indexes"]][0] == "11(i)"


def test_a_header_that_does_not_make_the_stated_total_changes_nothing():
    round_ = _literature_round(total_marks=30)        # 26 with the choices, 32 without: neither is 30
    paper = _build(round_, paper_numbering.declared_choices(_HEADERS))
    assert paper.choice_groups == [] and paper.paper_total == 32
    assert any("states 30 marks but the questions add up to 32" in w for w in paper.warnings)


def test_without_a_stated_total_the_header_alone_is_not_trusted():
    paper = _build(_literature_round(total_marks=None), paper_numbering.declared_choices(_HEADERS))
    assert paper.choice_groups == [] and paper.paper_total == 32


def test_a_header_whose_parts_were_not_read_as_that_many_questions_is_left_out():
    round_ = _literature_round(total_marks=22)
    round_["questions"] = [q for q in round_["questions"] if q["question_number"] != "11(vi)"]
    paper = _build(round_, paper_numbering.declared_choices(_HEADERS))
    # Q11 has 5 parts read, the header says six: it is not a choice. Q10's
    # header makes 8 + 10 + 8 = 26, not the 22 the paper states: nothing is used.
    assert paper.choice_groups == []


def test_the_headers_that_fit_are_used_together_or_not_at_all():
    round_ = _literature_round(total_marks=26)
    round_["questions"] = [q for q in round_["questions"] if q["question_number"] != "11(vi)"]
    paper = _build(round_, paper_numbering.declared_choices(_HEADERS))
    # Five parts of Q11 read (10 marks): Q10's choice alone makes the stated 26.
    assert [label for label, _a, _n in _groups(paper)] == ["Q10"] and paper.paper_total == 26


# ---------------------------------------------------------------------------
# the model's choice_groups
# ---------------------------------------------------------------------------

def test_the_models_choice_groups_become_choice_groups():
    round_ = _literature_round(choice_groups=[
        {"question_numbers": ["10(a)", "10(b)", "10(c)"], "section": "Section D", "attempt": 2},
        {"question_numbers": ["Q11 (i)", "11(ii)", "11(iii)", "11(iv)", "11(v)", "11(vi)"], "attempt": 5},
    ])
    paper = _build(round_)
    assert paper.paper_total == 26
    assert [(label, attempt) for label, attempt, _ in _groups(paper)] == [("Q10", 2), ("Q11", 5)]
    assert all(g["policy"] == "best" for g in paper.choice_groups)


def test_a_block_cut_by_a_continuation_round_is_joined():
    first = _literature_round(choice_groups=[
        {"question_numbers": ["11(i)", "11(ii)", "11(iii)"], "section": "Section D", "attempt": 5}])
    first["questions"] = first["questions"][:6]
    second = {"title": "", "sections": [], "questions": _literature_round()["questions"][6:],
              "choice_groups": [{"question_numbers": ["11(iv)", "11(v)", "11(vi)"], "section": "Section D",
                                 "attempt": 5}]}
    paper = pd.build_paper([first, second], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=None)
    assert _groups(paper) == [("Q11", 5, ["11(i)", "11(ii)", "11(iii)", "11(iv)", "11(v)", "11(vi)"])]


def test_a_block_naming_a_question_that_does_not_exist_is_dropped_whole():
    round_ = _literature_round(choice_groups=[
        {"question_numbers": ["11(i)", "11(ii)", "11(vii)"], "attempt": 2}])
    assert _build(round_).choice_groups == []


def test_a_block_asking_for_every_part_is_no_choice():
    round_ = _literature_round(choice_groups=[
        {"question_numbers": ["10(a)", "10(b)", "10(c)"], "attempt": 3}])
    assert _build(round_).choice_groups == []


def test_a_section_choice_wins_over_a_block_inside_it():
    round_ = _literature_round(choice_groups=[
        {"question_numbers": ["10(a)", "10(b)", "10(c)"], "attempt": 2}])
    round_["sections"][0]["attempt"] = 8
    paper = _build(round_)
    assert [label for label, _a, _n in _groups(paper)] == ["Section D"]


def test_a_number_printed_in_two_sections_is_told_apart_by_the_blocks_section():
    round_ = _literature_round(choice_groups=[
        {"question_numbers": ["1(i)", "1(ii)", "1(iii)"], "section": "Passage II", "attempt": 2}])
    for passage in ("Passage I", "Passage II"):
        for p in ("i", "ii", "iii"):
            q = _q(f"1({p})", 1, passage)
            q["question"]["content"] = f"{passage}: question 1({p})?"
            round_["questions"].append(q)
    round_["total_marks"] = None
    paper = _build(round_)
    (label, attempt, numbers), = _groups(paper)
    members = [paper.raw_questions[i]["section"] for i in paper.choice_groups[0]["question_indexes"]]
    assert (label, attempt, members) == ("Q1", 2, ["Passage II"] * 3)


def test_the_prompt_asks_for_choices_on_one_question():
    prompt = pd._build_prompt("<p>x</p>", [])
    assert '"choice_groups": [' in prompt and "any FIVE of the following six" in prompt
