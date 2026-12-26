"""A copy scanned last page first is read in the order it was written (page_order.py)."""
import copy

import pytest

from app.services.copy_check import answer_language, evaluation_table, page_order


def _page(n, *rows, **extra):
    return {"page_id": f"p{n}", "page_index": n - 1,
            "lines": [{"line_id": f"p{n}_r{i}", "text": t} for i, t in enumerate(rows, 1)], **extra}


def _scan(*pages):
    return {"pages": list(pages)}


# The Circles copy of 2026-12-16: PDF page 8 is the paper's first page.
REVERSED = _scan(_page(1, "for since 7m < 24m"), _page(2, "ON2 = 625 - 400"),
                 _page(3, "Q17.", "Let OM perpendicular AB"), _page(4, "Q16. a)", "Construction"),
                 _page(5, "By RHS", "Q14.", "Join BC"), _page(6, "Q12. Draw", "Q13. Let ABCD"),
                 _page(7, "Q10. Join OB", "Q11. AB = CD"), _page(8, "Q1. b) 10 cm", "Q9. Construction"))


@pytest.fixture(autouse=True)
def _on(monkeypatch):
    monkeypatch.delenv("COPY_CHECK_PAGE_ORDER", raising=False)


def test_a_reversed_scan_is_read_in_writing_order():
    lm = copy.deepcopy(REVERSED)
    assert page_order.apply(lm) is True
    assert [p["page_id"] for p in lm["pages"]] == ["p8", "p7", "p6", "p5", "p4", "p3", "p2", "p1"]
    assert lm["page_order"] == "reversed"


def test_every_page_keeps_its_place_in_the_pdf():
    lm = copy.deepcopy(REVERSED)
    page_order.apply(lm)
    assert {p["page_id"]: p["page_index"] for p in lm["pages"]} == {f"p{n}": n - 1 for n in range(1, 9)}
    assert page_order.pdf_indices(lm)["p8"] == 7


def test_a_page_without_page_index_gets_the_one_it_had():
    lm = copy.deepcopy(REVERSED)
    for p in lm["pages"]:
        del p["page_index"]
    page_order.apply(lm)
    assert [p["page_index"] for p in lm["pages"]] == [7, 6, 5, 4, 3, 2, 1, 0]


def test_a_copy_in_order_is_left_alone():
    lm = _scan(_page(1, "Q1. b"), _page(2, "Q4. x"), _page(3, "Q9. y"), _page(4, "Q12. z"))
    assert page_order.apply(lm) is False
    assert [p["page_id"] for p in lm["pages"]] == ["p1", "p2", "p3", "p4"] and "page_order" not in lm


@pytest.mark.parametrize("pages", [
    [_page(1, "12 + 3 = 15"), _page(2, "x = 4"), _page(3, "answer")],            # no question numbers
    [_page(1, "Q9. a"), _page(2, "Q4. b")],                                      # only two numbered pages
    [_page(1, "Q9. a"), _page(2, "Q2. b"), _page(3, "Q7. c"), _page(4, "Q3. d")],  # mixed order
    [_page(1, "5. 3 x 4 = 12"), _page(2, "3. 2 x 2"), _page(3, "1. 7")],         # bare numbers are not questions
])
def test_unclear_copies_are_left_alone(pages):
    lm = _scan(*pages)
    assert page_order.apply(lm) is False and lm["pages"] == pages


def test_applying_twice_does_not_flip_it_back():
    lm = copy.deepcopy(REVERSED)
    assert page_order.apply(lm) is True
    assert page_order.apply(lm) is False
    assert lm["pages"][0]["page_id"] == "p8"


def test_a_page_list_not_in_pdf_order_is_not_judged():
    lm = copy.deepcopy(REVERSED)
    lm["pages"] = list(reversed(lm["pages"]))
    assert page_order.apply(lm) is False


def test_switch_off(monkeypatch):
    monkeypatch.setenv("COPY_CHECK_PAGE_ORDER", "off")
    lm = copy.deepcopy(REVERSED)
    assert page_order.apply(lm) is False and lm["pages"][0]["page_id"] == "p1"


def test_a_bad_layout_never_raises():
    assert page_order.apply({"pages": [None, None, None]}) is False
    assert page_order.apply({}) is False


def test_pdf_index_prefers_page_index_over_list_position():
    assert page_order.pdf_index({"page_index": 6}, 0) == 6
    assert page_order.pdf_index({}, 3) == 3
    assert page_order.pdf_index({"page_index": -1}, 2) == 2


def test_the_sample_pages_are_cut_from_their_pdf_place_not_the_list_position(monkeypatch, tmp_path):
    """A reordered list must not make sample_images render the wrong sheet."""
    import asyncio
    import fitz
    from PIL import Image

    doc = fitz.open()
    for n in range(3):
        doc.new_page(width=100 + n * 50, height=100)
    path = tmp_path / "c.pdf"
    doc.save(str(path))

    async def fake_download(url, dest):
        dest.write_bytes(path.read_bytes())

    from app.services.copy_check import mathpix_fallback
    monkeypatch.setattr(mathpix_fallback, "_download", fake_download)
    monkeypatch.setattr(answer_language, "sample_pages", lambda ids: list(ids))
    out = asyncio.run(answer_language.sample_images("u", ["p3", "p2", "p1"], dpi=72,
                                                    indices={"p3": 2, "p2": 1, "p1": 0}))
    assert {pid: img.size[0] for pid, img in out.items()} == {"p3": 200, "p2": 150, "p1": 100}


def test_the_evaluation_table_fill_uses_the_pdf_place():
    lm = {"pages": [{"page_id": "p2", "page_index": 1}, {"page_id": "p1", "page_index": 0}]}
    pages = {p.get("page_id"): (page_order.pdf_index(p, i), p) for i, p in enumerate(lm["pages"])}
    assert pages["p2"][0] == 1 and pages["p1"][0] == 0
    assert evaluation_table.page_order is page_order
