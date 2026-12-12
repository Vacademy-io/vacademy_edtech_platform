"""Remarks on a crowded copy go into the page's own blank paper.

A UPSC booklet's rows run to the right edge, so every page was widened with a
marking strip and "inside the copy" comments came out beside it, pages half
empty included. Blank paper on the page is used, never over writing or off the
sheet, and no page is ever widened."""
import fitz

from app.services.copy_check import annotator as A
from app.services.copy_check.blank_space import BlankPage

W, H = 595.0, 842.0


def _page(doc, written_to=300.0, paper=(1, 1, 1), start=150.0):
    page = doc.new_page(width=W, height=H)
    page.draw_rect(page.rect, color=None, fill=paper)
    boxes = []
    y = start  # by default a top margin, where a total goes
    while y < written_to:
        box = fitz.Rect(40, y, 570, y + 14)
        page.insert_text((40, y + 11), "the answer runs the full width of this line " * 2,
                         fontsize=11)
        boxes.append(box)
        y += 24.0
    return page, boxes


def test_a_blank_spot_covers_no_writing():
    doc = fitz.open()
    page, boxes = _page(doc)
    space = BlankPage(page, page.rect, boxes)
    spot = space.find(200, 50, 200.0, 500.0)
    assert spot is not None
    assert not any(spot.intersects(b) for b in boxes)
    space.take(spot)
    second = space.find(200, 50, 200.0, 500.0)
    assert second is not None and not second.intersects(spot)


def test_a_full_page_has_no_blank_spot_below_the_top_margin():
    doc = fitz.open()
    page, boxes = _page(doc, written_to=H - 10)
    assert BlankPage(page, page.rect, boxes).find(200, 60, 400.0, H, y_min=140.0) is None


def test_the_table_around_a_photographed_sheet_is_not_paper():
    doc = fitz.open()
    page, boxes = _page(doc)
    table = fitz.Rect(0, 520, W, H)
    page.draw_rect(table, color=None, fill=(0.66, 0.70, 0.58))
    spot = BlankPage(page, page.rect, boxes).find(200, 50, 400.0, H)
    assert spot is not None and spot.y1 <= table.y0


def test_a_shadow_on_the_sheet_is_still_paper():
    doc = fitz.open()
    page, boxes = _page(doc)
    page.draw_rect(fitz.Rect(0, 320, W, H), color=None, fill=(0.72, 0.72, 0.72))
    spot = BlankPage(page, page.rect, boxes).find(200, 50, 400.0, H)
    assert spot is not None and spot.y0 >= 320


def test_a_page_sized_diagram_box_does_not_fill_the_page():
    lpage = {"lines": [{"box": [100, 100, 800, 40]}],
             "regions": [{"box": [50, 50, 900, 1200]}, {"box": [100, 600, 300, 200]}]}
    boxes = A._written_boxes(lpage, (1000.0, 1400.0), fitz.Rect(0, 0, 500, 700))
    assert boxes == [fitz.Rect(50, 50, 450, 70), fitz.Rect(50, 300, 200, 400)]


def _copy(written_to, start=150.0):
    doc = fitz.open()
    _, boxes = _page(doc, written_to=written_to, start=start)
    pdf = doc.tobytes()
    rows = [{"line_id": f"p1_r{i}", "box": [b.x0, b.y0, b.width, b.height], "text": "answer"}
            for i, b in enumerate(boxes)]
    layout = {"pages": [{"page_id": "p1", "width": W, "height": H, "lines": rows}]}
    verdicts = [{"question_id": "q1", "question_number": 1, "marks_awarded": 4, "max_marks": 10,
                 "annotations": [{"target": rows[-1]["line_id"], "style": "deduction_reason",
                                  "text": "No case law cited for the second limb (-6)"}]}]
    return pdf, layout, verdicts


def _width(pdf_bytes):
    return fitz.open(stream=pdf_bytes, filetype="pdf")[0].rect.width


def test_a_crowded_page_with_room_is_not_widened():
    pdf, layout, verdicts = _copy(written_to=500.0)
    assert A._written_to_the_edge(layout)
    assert _width(A._render_sync(pdf, layout, verdicts)) == W


def test_a_page_with_no_room_is_still_not_widened(monkeypatch):
    totals = []
    real = A._draw_grand_total

    def draw(*args, **kwargs):
        totals.append(real(*args, **kwargs))
        return totals[-1]

    monkeypatch.setattr(A, "_draw_grand_total", draw)
    pdf, layout, verdicts = _copy(written_to=H - 10, start=8.0)
    assert _width(A._render_sync(pdf, layout, verdicts)) == W
    assert totals and totals[-1] is not None          # the total is still on the copy


def test_a_checked_copy_is_tagged_so_a_second_upload_can_be_noticed():
    pdf, layout, verdicts = _copy(written_to=500.0)
    for placement in (None, "OUTSIDE"):
        out = A._render_sync(pdf, layout, verdicts, placement)
        assert fitz.open(stream=out, filetype="pdf").metadata["keywords"] == A.CHECKED_COPY_KEYWORD


def test_marks_written_on_one_line_answers_are_not_written_over(monkeypatch):
    marked = fitz.Rect(0, 520, W, 640)

    def list_marks(doc, verdicts, layout_map, order, dims, content, paper, ink_maps,
                   paper_rows, shade, occupied, *rest):
        occupied.setdefault("p1:notes", []).append(fitz.Rect(marked))
        return set(), set(), {}

    written = []
    real = A._lay_out_blank

    def lay_out(page, items, space):
        boxes = real(page, items, space)
        written.extend(b for b in boxes if b is not None)
        return boxes

    monkeypatch.setattr(A, "_draw_list_marks", list_marks)
    monkeypatch.setattr(A, "_lay_out_blank", lay_out)
    pdf, layout, verdicts = _copy(written_to=500.0)
    assert _width(A._render_sync(pdf, layout, verdicts)) == W
    assert written and not any(b.intersects(marked) for b in written)


def test_a_rotated_page_is_turned_upright_before_it_is_written_on():
    pdf, layout, verdicts = _copy(written_to=500.0)
    doc = fitz.open(stream=pdf, filetype="pdf")
    doc[0].set_rotation(180)
    out = A._render_sync(doc.tobytes(), layout, verdicts)
    assert fitz.open(stream=out, filetype="pdf")[0].rotation == 0


def test_a_pdf_that_cannot_be_tagged_is_still_checked(monkeypatch):
    def refuse(self, metadata):
        raise RuntimeError("bad xref")

    monkeypatch.setattr(fitz.Document, "set_metadata", refuse)
    pdf, layout, verdicts = _copy(written_to=500.0)
    assert _width(A._render_sync(pdf, layout, verdicts)) == W


def test_a_teachers_words_on_a_skipped_question_stay_on_the_panel():
    from app.services.copy_check.re_render import apply_overrides

    skipped = {"question_id": "q9", "question_number": 9, "marks_awarded": 0, "max_marks": 5,
               "verdict": "unattempted", "feedback": "No answer found.", "annotations": []}
    verdicts = [dict(skipped)]
    apply_overrides(verdicts, [{"question_id": "q9", "feedback": "No answer found."}], None)
    assert A._panel_skipped(verdicts[0])
    apply_overrides(verdicts, [{"question_id": "q9", "feedback": "See me about this one."}], None)
    assert not A._panel_skipped(verdicts[0])


def test_a_dashed_ruling_is_not_writing():
    doc = fitz.open()
    page = doc.new_page(width=W, height=H)
    for y in range(60, 800, 22):
        page.draw_line(fitz.Point(20, y), fitz.Point(W - 20, y), color=(0.4, 0.4, 0.5),
                       width=0.8, dashes="[6 4] 0")
    space = BlankPage(page, page.rect, [])
    assert space.find(200.0, 80.0, 300.0, 100.0) is not None


def test_the_least_covered_box_is_where_the_least_is_written():
    doc = fitz.open()
    page = doc.new_page(width=W, height=H)
    page.draw_rect(fitz.Rect(0, 0, W, 600), color=None, fill=(1, 1, 1))
    space = BlankPage(page, page.rect, [fitz.Rect(0, 0, W, 600), fitz.Rect(0, 640, W, H)])
    box = space.least_covered(100.0, 60.0)
    # It takes in the whole 40pt gap, upper right first.
    assert box.y0 <= 602 and box.y1 >= 636 and box.x1 > W - 20


def test_a_reason_its_page_cannot_hold_goes_to_the_nearest_page_with_room():
    doc = fitz.open()
    full, _ = _page(doc, written_to=H - 10, start=8.0)
    roomy, _ = _page(doc, written_to=300.0)
    full, roomy = doc[0], doc[1]
    A._PEN[0] = A._pen_for(b"%PDF")
    A._CLIP[0] = A._PAPER[0] = A._PLACED[0] = None
    blank = {0: BlankPage(full, full.rect, [full.rect]), 1: BlankPage(roomy, roomy.rect, [])}
    page_no, box = A._lay_out_elsewhere(doc, blank, 0, "Section 4 not stated (-1)", 3)
    assert page_no == 1 and roomy.rect.contains(box)
    assert A._lay_out_elsewhere(doc, {0: blank[0]}, 0, "Section 4 not stated (-1)", 3) is None


def test_a_lone_short_flat_stroke_is_writing_not_ruling():
    # A fraction bar or a minus sign: flat, but with nothing level with it.
    doc = fitz.open()
    page = doc.new_page(width=W, height=H)
    for x, y in ((100, 200), (300, 420), (450, 640)):
        page.draw_line(fitz.Point(x, y), fitz.Point(x + 30, y), color=(0, 0, 0), width=1.0)
    space = BlankPage(page, page.rect, [])
    for x, y in ((115, 200), (315, 420), (465, 640)):
        assert space.used[int(y / space.cell), int(x / space.cell)]


def test_a_reason_a_full_page_cannot_hold_is_written_on_the_next_page(monkeypatch):
    doc = fitz.open()
    full = doc.new_page(width=W, height=H)                   # no blank paper anywhere
    for y in range(14, int(H) - 4, 12):
        full.insert_text((10, y), "the answer runs the full width of this line " * 3, fontsize=11)
    _page(doc, written_to=200.0)
    layout = {"pages": [
        {"page_id": "p1", "width": W, "height": H, "vision_ocr": True,
         "lines": [{"line_id": f"p1_r{i}", "box": [20.0, 20.0 + 60 * i, W - 40, 40.0], "text": "x"} for i in range(12)]},
        {"page_id": "p2", "width": W, "height": H, "vision_ocr": True,
         "lines": [{"line_id": "p2_r1", "box": [40.0, 90.0, 400.0, 16.0], "text": "the answer"}]}]}
    verdicts = [{"question_id": "q1", "question_number": 3, "status": "COMPLETED", "marks_awarded": 1.0, "max_marks": 2.0,
                 "criteria_breakdown": [], "annotations": [
                     {"style": "deduction_reason", "target": "p1_r4", "text": "Section 4 not stated (-1)"}]}]
    placed = []
    real = A._lay_out_elsewhere

    def spy(d, blank, from_page, note, q_no):
        got = real(d, blank, from_page, note, q_no)
        placed.append((from_page, note, got and got[0]))
        return got

    monkeypatch.setattr(A, "_lay_out_elsewhere", spy)
    out = fitz.open(stream=A.build_annotated_pdf(doc.tobytes(), layout, verdicts, margin_ratio=A._MARGIN_RATIO,
                                                 strip_pages=set()), filetype="pdf")
    assert [p.rect.width for p in out] == [W, W]             # nothing widened
    assert placed == [(0, "Section 4 not stated (-1)", 1)]   # page 1 had no room: written on page 2
