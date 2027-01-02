"""A criterion's reason that broke off and started over ("1 mark... actually 2 marks
deducted because ...") loses only the broken-off start; every other reason - two
cuts in one reason, a mark awarded and a mark cut - is left exactly as written."""
from app.services.copy_check import grader as g


def _payload(*items):
    return {"marks_awarded": 1.0, "criteria_breakdown": [dict(i) for i in items]}


def test_a_reason_that_went_back_on_its_figure_loses_the_broken_off_start():
    p = _payload({"criteria_name": "Closing stock", "marks": 0.0,
                  "reason": "1 mark... actually 2 marks deducted because LIFO closing stock is 22,350 (p6_r12)"},
                 {"criteria_name": "Ions", "marks": 0.0,
                  "reason": "1 mark... 0.5 mark deducted because cation and anion are swapped (p4_r10)"})
    g.tidy_reason_leads(p)
    assert [c["reason"] for c in p["criteria_breakdown"]] == [
        "2 marks deducted because LIFO closing stock is 22,350 (p6_r12)",
        "0.5 mark deducted because cation and anion are swapped (p4_r10)"]


def test_every_other_reason_is_left_exactly_as_written():
    items = [
        {"criteria_name": "a", "marks": 2.5, "reason": "1 mark deducted because North America (p6_r6); "
                                                       "0.5 mark deducted because 4.75 not 9.69 (p6_r11)"},
        {"criteria_name": "b", "marks": 2.0, "reason": "2 marks awarded because 1 and 2 correct; "
                                                       "3 marks deducted because 3 is wrong (p1_r11)"},
        {"criteria_name": "c", "marks": 1.0, "reason": "1 mark awarded for the formula (p1_r17); "
                                                       "7 marks deducted because (ii)-(viii) not answered"},
        {"criteria_name": "d", "marks": 1.0, "reason": "1 mark deducted because Dec 24 is wrong"},
        {"criteria_name": "e", "marks": 1.0, "reason": "Full marks - FIFO stated (p6_r13)"},
        {"criteria_name": "f", "marks": 0.5, "reason": "1 mark... the answer is blank"},
        {"criteria_name": "g", "marks": 1.0, "reason": "१ गुण कमी कारण उत्तर अपूर्ण (p2_r9)"},
    ]
    p = _payload(*items)
    g.tidy_reason_leads(p)
    assert p["criteria_breakdown"] == items


def test_nothing_breaks_on_odd_payloads():
    assert g.tidy_reason_leads(None) is None
    assert g.tidy_reason_leads({"criteria_breakdown": "x"}) == {"criteria_breakdown": "x"}
    assert g.tidy_reason_leads({"criteria_breakdown": [None, {"reason": None}]}) == {
        "criteria_breakdown": [None, {"reason": None}]}
