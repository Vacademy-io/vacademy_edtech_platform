"""Blank pages of a dashboard copy are not charged (orchestrator.charge_plan / is_blank_page)."""

from app.services.copy_check.orchestrator import blank_page_count, charge_plan, is_blank_page


def _page(rows=(), vision="", **extra):
    return {"page_id": "p1", "vision_text": vision,
            "lines": [{"line_id": f"p1_r{i}", "text": t} for i, t in enumerate(rows, 1)], **extra}


def test_a_page_with_no_writing_is_blank():
    assert is_blank_page(_page())
    assert is_blank_page(_page(vision="(blank page)"))
    # only the scanner app's line, or a page number
    assert is_blank_page(_page(["Scanned with OKEN Scanner"], "Scanned with OKEN Scanner"))
    assert is_blank_page(_page(["CamScanner"], "CamScanner"))
    assert is_blank_page(_page(["12"], "12"))


def test_a_page_with_an_answer_is_never_blank():
    assert not is_blank_page(_page(["16) b) 1:5"], "16) b) 1:5"))
    assert not is_blank_page(_page(["Ans: here", "Scanned with OKEN Scanner"], "Ans: here"))
    # writing nobody could read is still writing
    assert not is_blank_page({"lines": [{"line_id": "p1_r1", "text": "", "illegible": True}], "vision_text": ""})
    # a diagram page
    assert not is_blank_page(_page(regions=[{"region_id": "p1_g1", "type": "diagram"}]))
    # rows were dropped but the reader described real writing in its prose
    assert not is_blank_page(_page(vision="The area of the triangle is half of base times height, so 24 cm2"))
    # a page the handwriting read failed on keeps its raw OCR words
    assert not is_blank_page(_page(["yromrp", "Maccidinta!"]))
    assert not is_blank_page(None)


def test_blank_pages_are_counted_over_the_copy():
    layout = {"pages": [_page(["Q1 the answer is seven"], "Q1 the answer is seven"), _page(),
                        _page(["Scanned with OKEN Scanner"]), _page(["Q2 because of friction"])]}
    assert blank_page_count(layout) == 2
    assert blank_page_count({}) == 0 and blank_page_count(None) == 0


def test_the_dashboard_does_not_charge_blank_pages():
    plan = charge_plan({"billing_actor": None}, typed=False, layout_pages=12, blank_pages=3)
    assert plan["tool_key"] == "copy_check_evaluation" and plan["tool_params"] == {"num_pages": 9}
    # a checked copy is never free: at least one page
    assert charge_plan({"billing_actor": None}, typed=False, layout_pages=2, blank_pages=2)["tool_params"] == {"num_pages": 1}
    # nothing blank: as before
    assert charge_plan({"billing_actor": None}, typed=False, layout_pages=7)["tool_params"] == {"num_pages": 7}


def test_the_api_charges_what_it_quoted():
    billing = {"billing_actor": "apikey:k1", "page_count": 12}
    plan = charge_plan(billing, typed=False, layout_pages=12, blank_pages=3)
    assert plan["tool_key"] == "copy_check_evaluation_api" and plan["tool_params"] == {"num_pages": 12}
