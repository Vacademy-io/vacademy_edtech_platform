"""A spelling mark goes on the line of writing the word is on, not on the line beside it (Circles copy,
2026-12-16: the rule for "a" landed under "every" on the next line and "centre" was written across a
"C ->" on the line above, because the OCR row box of a tilted photo straddles two lines)."""
import fitz
import numpy as np
import pytest

from app.services.copy_check import annotator as A


def _imap(lines, height=300, width=500):
    """An ink map (1 point per pixel) with a full-width band of ink on each (top, bottom) line."""
    ink = np.zeros((height, width), dtype=bool)
    for top, bottom in lines:
        ink[top:bottom, 40:460] = True
    return {"ink": ink, "sx": 1.0, "sy": 1.0, "x0": 0}


LINES = [(100, 130), (180, 210)]               # two lines of writing, 80pt apart
TALL_ROW = fitz.Rect(40, 95, 460, 215)          # an OCR box that covers both


def test_the_line_nearest_the_rows_centre_is_found_even_when_the_box_covers_two():
    got = A._writing_line_at(_imap(LINES), fitz.Rect(40, 90, 460, 170), 100, 400, 50.0)
    assert got is not None and abs(got[0] - 100) <= 2 and abs(got[1] - 130) <= 2
    got = A._writing_line_at(_imap(LINES), fitz.Rect(40, 150, 460, 230), 100, 400, 50.0)
    assert abs(got[0] - 180) <= 2 and abs(got[1] - 210) <= 2


def test_ink_with_no_gap_between_lines_gives_no_line_to_snap_to():
    block = _imap([(60, 280)])                                          # one slab of ink, 220pt tall
    assert A._writing_line_at(block, fitz.Rect(40, 150, 460, 190), 100, 400, 50.0) is None


@pytest.mark.parametrize("imap,rect", [
    (None, TALL_ROW),
    (_imap([]), TALL_ROW),                                          # no ink at all
    (_imap([(20, 40)]), fitz.Rect(40, 150, 460, 230)),               # the only line is far from the row
])
def test_nothing_found_means_the_rows_own_box_is_used(imap, rect):
    assert A._writing_line_at(imap, rect, 100, 400, 50.0) is None


def _draw(monkeypatch, imap, rect):
    rules = []
    monkeypatch.setattr(A, "_hand_line", lambda page, p0, p1, *a, **k: rules.append((p0.x, p0.y, p1.x, p1.y)))
    monkeypatch.setattr(A, "_write_correction", lambda *a, **k: None)
    monkeypatch.setattr(A, "_INK_SPAN", [None], raising=False)
    monkeypatch.setattr(A, "_INK_MAP", [imap])
    monkeypatch.setattr(A, "_CLIP", [None])
    monkeypatch.setattr(A, "_PAPER", [None])
    doc = fitz.open()
    page = doc.new_page(width=500, height=300)
    ann = {"span": [0.45, 0.55], "words": None, "text": "an", "anchor_text": "is a equilateral"}
    A._draw_language(page, rect, ann, 50.0, [], True, [], [0])
    return rules


def test_the_rule_goes_under_the_line_of_writing_not_the_boxs_bottom_edge(monkeypatch):
    # The box's bottom edge is 215, under the SECOND line; the words are on the first (100-130).
    rules = _draw(monkeypatch, _imap(LINES), fitz.Rect(40, 90, 460, 215))
    assert rules and 125 <= rules[0][1] <= 145, rules          # just under the first line, not at 215


def test_with_no_ink_map_the_rule_is_where_it_always_was(monkeypatch):
    rules = _draw(monkeypatch, None, fitz.Rect(40, 90, 460, 215))
    assert rules and 215 <= rules[0][1] <= 220
