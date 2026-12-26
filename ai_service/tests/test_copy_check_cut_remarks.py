"""Why each mark was cut, beside the line it is about.

A checked copy carried ticks, one short note per question and a score: nothing
told the student where the lost marks went. Every rubric line that lost marks
now becomes a remark on its row, "Section 28 rule not stated (-1)"."""
import fitz
import pytest
import numpy as np

from app.services.copy_check import annotator as A
from app.services.copy_check import remarks as R


def _line(marks, reason, ceiling=1.0):
    return {"marks": marks, "max": ceiling, "reason": reason}


def _verdict(lines, annotations=None, **extra):
    v = {"question_number": 2, "status": "COMPLETED", "marks_awarded": 6.0, "max_marks": 10.0,
         "criteria_breakdown": lines,
         "annotations": annotations if annotations is not None else [
             {"style": "tick", "target": "p1_r3"},
             {"style": "margin_note", "target": "p1_r5", "text": "Sections not quoted"},
             {"style": "score", "target": "p1_r9", "text": "6/10"}]}
    v.update(extra)
    return v


ROWS = {f"p1_r{i}" for i in range(1, 12)}


def _remarks(v):
    return [(a["target"], a["text"]) for a in v["annotations"] if a["style"] == "deduction_reason"]


def test_a_reason_becomes_a_short_remark_on_its_own_row():
    v = _verdict([
        _line(0.0, "1 mark deducted because Section 4/6 definition of partnership not stated (p1_r7)"),
        _line(0.5, "0.5 mark deducted because the 6% rule is stated but the ₹7,200 computation "
                   "is not done (p1_r4)"),
        _line(1.0, "Full marks: correct conclusion (p1_r2)"),
        _line(0.5, "Half marks: 'period may not fixed' at p1_r6 is vague, Section 7/43 not cited"),
    ])
    assert R.add_cut_remarks(v, ROWS) == 3
    assert _remarks(v) == [
        ("p1_r7", "Section 4/6 definition of partnership not stated (-1)"),
        ("p1_r4", "₹7,200 computation is not done (-0.5)"),
        ("p1_r6", "'period may not fixed' is vague, Section 7/43 not cited (-0.5)"),
    ]


def test_a_long_reason_keeps_the_clause_that_says_what_is_wrong():
    assert R._short("0.5 mark deducted because only 'no fixed period' is stated in the answer; the "
                    "'no provision for determination' condition is missing (p3_r11-p3_r13)") == \
        "'no provision for determination' condition is missing"


def test_unwritten_parts_are_one_remark_at_the_end_of_the_answer():
    v = _verdict([
        _line(0.0, "Question 5(a)(i) not found in the copy"),
        _line(0.0, "Question 5(a)(i) variation not found in the copy"),
        _line(0.0, "Question 5(a)(ii) not found in the copy"),
        _line(0.0, "Order of application not attempted"),
        _line(0.5, "Bar on suit stated at p1_r6 but the remedy of a fresh suit is missing"),
    ])
    R.add_cut_remarks(v, ROWS)
    assert _remarks(v) == [("p1_r6", "Remedy of a fresh suit is missing (-0.5)"),
                           ("p1_r9", "5(a)(i), 5(a)(ii) not attempted (-4)")]


def test_the_summary_note_gives_way_to_the_remarks():
    v = _verdict([_line(0.0, "Section 28 rule not stated, only conclusion given (p1_r4)")])
    R.add_cut_remarks(v, ROWS)
    assert "margin_note" not in [a["style"] for a in v["annotations"]]
    # ...and stays when nothing was cut.
    full = _verdict([_line(1.0, "Full marks (p1_r4)")])
    assert R.add_cut_remarks(full, ROWS) == 0
    assert "margin_note" in [a["style"] for a in full["annotations"]]


def test_no_remark_on_a_row_the_grader_could_not_read():
    v = _verdict([_line(0.5, "Application conclusion on p1_r8 wrongly says dissolution is allowed")],
                 unclear_reads=[{"part": "5(b)(i)", "row": "p1_r8", "why": "margin word"}])
    assert R.add_cut_remarks(v, ROWS) == 0


def test_a_deduction_scheme_copy_keeps_its_own_reasons():
    v = _verdict([_line(0.0, "Section 28 rule not stated (p1_r4)")],
                 annotations=[{"style": "deduction_reason", "target": "p1_r4", "text": "-1 S.28"}])
    assert R.add_cut_remarks(v, ROWS) == 0
    assert v["annotations"] == [{"style": "deduction_reason", "target": "p1_r4", "text": "-1 S.28"}]


def test_a_row_missing_from_the_layout_falls_back_to_the_answer_end():
    v = _verdict([_line(0.0, "Section 27(a) rule not stated (p9_r1)")])
    R.add_cut_remarks(v, ROWS)
    assert _remarks(v) == [("p1_r9", "Section 27(a) rule not stated (-1)")]


def _red_box(page, clip=None):
    pix = page.get_pixmap(dpi=72, clip=clip)
    a = np.frombuffer(pix.samples, np.uint8).reshape(pix.height, pix.width, pix.n).astype(int)
    ys, xs = np.nonzero((a[:, :, 0] - a[:, :, 2] > 60) & (a[:, :, 0] > 120))
    return None if not len(xs) else (xs.min(), ys.min(), xs.max(), ys.max())


def _written_copy(width=595.0, height=842.0):
    doc = fitz.open()
    page = doc.new_page(width=width, height=height)
    for i in range(14):
        y = 80 + 50 * i
        page.draw_line(fitz.Point(30, y + 30), fitz.Point(width - 10, y + 30), color=(0.2, 0.2, 0.6), width=8)
    return doc.tobytes()


def test_a_copy_written_to_the_edge_gets_its_remarks_on_the_page(monkeypatch):
    written = []
    real = A._lay_out_blank

    def lay_out(page, items, space):
        boxes = real(page, items, space)
        written.extend(note for (_, note, _, _), box in zip(items, boxes) if box is not None)
        return boxes

    monkeypatch.setattr(A, "_lay_out_blank", lay_out)
    layout = {"pages": [{"page_id": "p1", "width": 595.0, "height": 842.0, "vision_ocr": True,
                         "lines": [{"line_id": f"p1_r{i}", "box": [30.0, 80.0 + 50 * i, 555.0, 40.0],
                                    "text": "answer words"} for i in range(14)]}]}
    verdicts = [_verdict([_line(0.0, "Section 4 definition not stated (p1_r3)"),
                          _line(0.0, "Section 6 lender rule not stated (p1_r6)")],
                         annotations=[{"style": "tick", "target": "p1_r1"},
                                      {"style": "score", "target": "p1_r9", "text": "6/10"}])]
    stored = [dict(v, annotations=list(v["annotations"])) for v in verdicts]
    out = fitz.open(stream=A._render_with_pen(_written_copy(), layout, verdicts), filetype="pdf")
    page = out[0]
    assert page.rect.width == 595.0                  # no column added beside it
    box = _red_box(page)
    assert box is not None
    # The remarks and the circled mark: red ink down a good part of the page.
    assert box[3] - box[1] > 120
    said = " ".join(written)
    assert "Section 4" in said and "Section 6" in said
    # The stored verdicts are not touched.
    assert verdicts == stored


# ---- a reason too long for the margin is never stopped mid-sentence
LONG = ("0.5 mark deducted because ∠A + ∠D = 180° justified as 'opposite angles of a cyclic "
        "quadrilateral' (p5_r4) instead of co-interior angles of AB∥DC; construction and congruence otherwise correct")


def _one_cut(note):
    anns = [{"style": "score", "target": "p5_r11", "text": "2.5/3"}]
    if note:
        anns.append({"style": "margin_note", "target": "p5_r11", "text": note})
    return {"status": "COMPLETED", "annotations": anns,
            "criteria_breakdown": [{"criteria_name": "Answer", "marks": 2.5, "max": 3.0, "reason": LONG}]}


def _remark(verdict):
    R.add_cut_remarks(verdict, {"p5_r4", "p5_r11"})
    return [a["text"] for a in verdict["annotations"] if a["style"] == "deduction_reason"]


def test_a_reason_too_long_for_the_margin_uses_the_graders_whole_note():
    got = _remark(_one_cut("Supplementary step assumes cyclic - use co-interior angles with AB ∥ DC"))
    assert got == ["Supplementary step assumes cyclic - use co-interior angles with AB ∥ DC (-0.5)"]


@pytest.mark.parametrize("note", ["Well explained, all steps shown", "Good proof overall", "", "x" * 200,
                                  "Reason not given for the last step..."])
def test_praise_nothing_or_a_long_or_trailing_note_is_not_used(note):
    got = _remark(_one_cut(note))
    assert len(got) == 1 and "Supplementary" not in got[0] and not got[0].startswith(("Well", "Good"))


def test_a_reason_that_fits_is_left_exactly_as_it_was():
    v = {"status": "COMPLETED", "annotations": [{"style": "score", "target": "p5_r11", "text": "2/3"},
                                                {"style": "margin_note", "target": "p5_r11", "text": "My own note"}],
         "criteria_breakdown": [{"criteria_name": "Answer", "marks": 2.0, "max": 3.0,
                                 "reason": "1 mark deducted because the unit is missing (p5_r11)"}]}
    assert _remark(v) == ["Unit is missing (-1)"]           # the grader's "My own note" is not used


def test_with_two_cut_lines_the_graders_note_is_not_borrowed_for_either():
    v = _one_cut("Supplementary step assumes cyclic - use co-interior angles")
    v["criteria_breakdown"].append({"criteria_name": "Figure", "marks": 0.0, "max": 1.0,
                                    "reason": "1 mark deducted because the figure is not drawn (p5_r4)"})
    assert all("Supplementary" not in t for t in _remark(v))


# A real Grade 6 maths copy: reasons that named no row all went to the answer's
# last row, piled up there and were pushed off one by one, some onto the next page.
ORDER = [("p1_r1", "22. 4932 = 9432"), ("p1_r2", "-2349  -3078  -2556"), ("p1_r3", "7083  5652  3996"),
         ("p1_r4", "1 unit = 5 books"), ("p1_r5", "= 8 steps")]
ORDER_IDS = {r for r, _t in ORDER}


def _q22(lines):
    return _verdict(lines, annotations=[{"style": "tick", "target": "p1_r1"},
                                        {"style": "score", "target": "p1_r5", "text": "1/2"}])


def test_a_reason_without_a_row_goes_on_the_line_it_quotes():
    v = _q22([_line(0.0, "0.5 mark deducted because round 2 uses 3078 instead of 0378, giving 5652 not 8352", 0.5)])
    R.add_cut_remarks(v, ORDER_IDS, ORDER)
    assert _remarks(v) == [("p1_r2", "Round 2 uses 3078 instead of 0378, giving 5652 not 8352 (-0.5)")]


def test_the_right_value_is_not_looked_for():
    # 0378 and 8352 are what it should have been: not on the copy.
    v = _q22([_line(0.0, "0.5 mark deducted because 0378 should be used, giving 8352", 0.5)])
    R.add_cut_remarks(v, ORDER_IDS, ORDER)
    assert _remarks(v)[0][0] == "p1_r5"


def test_a_lone_digit_does_not_place_a_remark():
    v = _q22([_line(0.0, "0.5 mark deducted because scale taken as 5 instead of HCF 30", 0.5)])
    R.add_cut_remarks(v, ORDER_IDS, ORDER)
    assert _remarks(v)[0][0] == "p1_r5"


def test_remarks_left_at_the_end_are_joined_while_they_fit():
    v = _q22([_line(0.0, "0.5 mark deducted because scale is not the largest", 0.5),
              _line(0.0, "1 mark deducted because heights of the bars not given"),
              _line(0.0, "1 mark deducted because " + "a very long reason that has to stay on its own " * 2)])
    R.add_cut_remarks(v, ORDER_IDS, ORDER)
    got = _remarks(v)
    assert got[0] == ("p1_r5", "Scale is not the largest (-0.5); Heights of the bars not given (-1)")
    assert len(got) == 2 and all(len(t) <= R.MAX_JOINED_CHARS for _r, t in got)


def test_no_reading_order_keeps_the_answer_end():
    v = _q22([_line(0.0, "0.5 mark deducted because round 2 uses 3078 instead of 0378", 0.5)])
    R.add_cut_remarks(v, ORDER_IDS)
    assert _remarks(v)[0][0] == "p1_r5"


def test_a_remark_about_one_line_says_so_for_the_renderer():
    v = _q22([_line(0.0, "0.5 mark deducted because round 2 uses 3078 instead of 0378", 0.5),
              _line(0.0, "0.5 mark deducted because heights of the bars not given", 0.5)])
    R.add_cut_remarks(v, ORDER_IDS, ORDER)
    flags = {a["target"]: a.get("on_line") for a in v["annotations"] if a["style"] == "deduction_reason"}
    # The quoted line is underlined if its remark is moved; the answer's end is not.
    assert flags == {"p1_r2": True, "p1_r5": None}
