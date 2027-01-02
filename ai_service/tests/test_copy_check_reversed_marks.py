"""Marks on a copy scanned last page first (Circles copy, 2026-12-16): Q13 runs from the foot
of PDF page 6 to the top of page 5, so its end is on the LOWER page number; its score was
drawn at its start, then as an unlabelled ring among the next answer."""
import types

import fitz
import pytest

from app.services.copy_check import annotator as A


def _layout(order):
    """pages listed in `order` (page ids), each with its PDF place."""
    return {"pages": [{"page_id": f"p{n}", "page_index": n - 1, "lines": []} for n in order]}


def test_a_copy_in_order_needs_no_reading_ranks():
    assert A._reading_ranks(_layout([1, 2, 3])) is None


def test_a_reversed_copy_ranks_its_pdf_pages_in_reading_order():
    assert A._reading_ranks(_layout([3, 2, 1])) == {2: 0, 1: 1, 0: 2}


@pytest.fixture(autouse=True)
def _reset():
    A._READ_RANK[0] = None
    yield
    A._READ_RANK[0] = None


def test_the_end_of_an_answer_is_the_later_page_in_reading_order():
    # Q13: starts on PDF page index 5 (p6), ends on index 4 (p5).
    assert A._ends_later(5, 100.0, 4, 900.0) is True            # unranked: higher page number wins
    A._READ_RANK[0] = {7: 0, 6: 1, 5: 2, 4: 3}                  # reversed scan: p5 is read after p6
    assert A._ends_later(4, 100.0, 5, 1900.0) is True           # p5 y=100 is after p6 y=1900
    assert A._ends_later(5, 1900.0, 4, 100.0) is False
    assert A._ends_later(4, 900.0, 4, 100.0) is True            # same page: lower on the page


class _Space:
    sheet = fitz.Rect(0, 0, 600, 800)

    def __init__(self, answers):
        self.answers, self.calls = list(answers), 0

    def find(self, width, height, y_min, reach, x_weight=0.35, below_k=None):
        if below_k is not None:       # the own-answer-first attempts: no room here, the old steps follow
            return None
        self.calls += 1
        spot = self.answers.pop(0) if self.answers else None
        return None if spot is None else fitz.Rect(spot[0], spot[1], spot[0] + width, spot[1] + height)

    def take(self, spot):
        pass


def _run(monkeypatch, answers, y):
    drawn, labels = [], []
    monkeypatch.setattr(A, "_PAPER", [None])         # no paper mask left over from another test
    monkeypatch.setattr(A, "_draw_score_badge", lambda *a, **k: drawn.append(a[1]))
    monkeypatch.setattr(A, "_pen_text", lambda page, pt, text, *a, **k: labels.append(text))
    page = types.SimpleNamespace(rect=types.SimpleNamespace(height=800.0), number=0)
    space = _Space(answers)
    got = A._score_in_blank(page, space, 13, 4, y, 2.5, 3.0, 20.0, (20.0, 20.0, 20.0, 20.0))
    return got, drawn, labels


def test_an_unlabelled_ring_far_from_its_answer_is_refused_and_a_labelled_one_is_used(monkeypatch):
    # near labelled x2: no room; near unlabelled: only a spot 400pt away; anywhere labelled: found.
    got, drawn, labels = _run(monkeypatch, [None, None, (100, 700), (100, 700), (100, 700)], y=300.0)
    assert got is not None and len(drawn) == 1
    assert labels == ["Q13"]                                  # says whose it is


def test_an_unlabelled_ring_on_the_line_its_answer_ends_on_is_accepted(monkeypatch):
    got, drawn, labels = _run(monkeypatch, [None, None, (100, 285)], y=300.0)
    assert got is not None and len(drawn) == 1 and labels == []


def test_an_unlabelled_ring_a_couple_of_lines_off_is_refused(monkeypatch):
    # 60pt under a 300pt answer end is level with the NEXT answer: it needs its "Qn".
    got, drawn, labels = _run(monkeypatch, [None, None, (100, 360), (100, 360), (100, 360)], y=300.0)
    assert got is not None and len(drawn) == 1 and labels == ["Q13"]


# ---- a skipped question is marked where its answer would have been
def _skipped(n):
    return {"question_number": n, "max_marks": 3.0, "marks_awarded": 0.0, "verdict": "unattempted",
            "status": "COMPLETED", "annotations": []}


def _answered(n):
    return {"question_number": n, "max_marks": 3.0, "marks_awarded": 3.0, "verdict": "correct",
            "status": "COMPLETED", "annotations": [{"style": "score"}]}


def test_a_skipped_question_takes_the_spot_after_the_question_before_it():
    ends = {14: (4, 700.0, 900.0), 16: (3, 300.0, 800.0)}
    out = A._with_unattempted(ends, [_answered(14), _skipped(15), _answered(16)])
    assert out[15] == (4, 700.0, 900.0) and out[14] == ends[14] and out[16] == ends[16]
    assert 15 not in ends                                           # the input is not changed


def test_a_skipped_question_with_nothing_before_it_is_left_unplaced():
    assert 1 not in A._with_unattempted({}, [_skipped(1), _answered(2)])
    assert A._with_unattempted({2: (0, 1.0, 1.0)}, [_answered(2)]) == {2: (0, 1.0, 1.0)}


def test_only_a_clean_skip_counts():
    failed = dict(_skipped(15), status="FAILED")
    assert A._with_unattempted({14: (4, 1.0, 1.0)}, [_answered(14), failed]).get(15) is None
    zero = dict(_skipped(15), verdict="incorrect")                  # answered and wrong, not skipped
    assert A._with_unattempted({14: (4, 1.0, 1.0)}, [_answered(14), zero]).get(15) is None


def test_a_skipped_question_is_one_line_that_says_which_question_and_that_it_was_skipped(monkeypatch):
    got, drawn, labels = _run_skipped(monkeypatch, [(100, 300)])
    assert got is not None and drawn == []                       # no ring: it does not fit a ruled page's gaps
    assert labels == ["Q13 not attempted - 0/3"]


def test_a_skipped_question_with_no_blank_paper_draws_nothing_rather_than_a_bare_mark(monkeypatch):
    got, drawn, labels = _run_skipped(monkeypatch, [])
    assert got is None and drawn == [] and labels == []


def test_a_skipped_line_falls_back_to_a_smaller_one_when_the_first_does_not_fit(monkeypatch):
    got, drawn, labels = _run_skipped(monkeypatch, [None, None, (100, 300)])
    assert got is not None and labels == ["Q13 not attempted - 0/3"]


def _run_skipped(monkeypatch, answers):
    drawn, labels = [], []
    monkeypatch.setattr(A, "_draw_score_badge", lambda *a, **k: drawn.append(a[1]))
    monkeypatch.setattr(A, "_pen_text", lambda page, pt, text, *a, **k: labels.append(text))
    page = types.SimpleNamespace(rect=types.SimpleNamespace(height=800.0), number=0)
    got = A._score_in_blank(page, _Space(answers), 13, 4, 300.0, 0.0, 3.0, 20.0, (20.0, 20.0, 20.0, 20.0), skipped=True)
    return got, drawn, labels


def test_a_mark_is_not_put_where_the_page_is_not_paper(monkeypatch):
    import numpy as np
    mask = np.ones((80, 60), bool)
    mask[:, 30:] = False                              # the right half is shadow / desk
    monkeypatch.setattr(A, "_PAPER", [{"rows": 80, "cols": 60, "sx": 10.0, "sy": 10.0, "mask": mask}])
    assert A._rect_on_paper(fitz.Rect(50, 100, 150, 160)) is True
    assert A._rect_on_paper(fitz.Rect(400, 100, 500, 160)) is False
    assert A._rect_on_paper(fitz.Rect(250, 100, 350, 160)) is False     # half of it off the paper
    monkeypatch.setattr(A, "_PAPER", [None])
    assert A._rect_on_paper(fitz.Rect(400, 100, 500, 160)) is True       # nothing known: as before
