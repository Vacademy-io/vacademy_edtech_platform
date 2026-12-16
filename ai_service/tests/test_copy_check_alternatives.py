"""A question that offers a choice (Either ... OR ...) is marked on the alternative the
student answered, out of the full marks (a Circles paper, 2026-12-16: a complete 5-mark
answer scored 3 because the rubric split the marks over BOTH alternatives)."""
from app.services import paper_digitise as pd
from app.services.copy_check import prompt_builder as pb


Q16 = ("(a) State and prove the Degree Measure Theorem. (3 Marks) (b) Using it, find the angles. (2 Marks)"
       "  OR  (a) Prove that opposite angles of a cyclic quadrilateral sum to 180. (3 Marks) "
       "(b) In cyclic quadrilateral PQRS find the angles. (2 Marks)")


def _raw(**extra):
    base = {"question_type": "LONG_ANSWER", "marks": 5, "tags": ["circles"],
            "marking_points": ["Proof of the theorem", "Value of the angles"],
            "marking_point_marks": [], "marking_alternatives": []}
    base.update(extra)
    return base


ALTS = [
    {"marking_points": ["Proof of the theorem", "Angles from the theorem"], "marking_point_marks": [3, 2]},
    {"marking_points": ["Proof for a cyclic quadrilateral", "Angles of PQRS"], "marking_point_marks": [3, 2]},
]


def test_each_alternative_can_earn_the_full_marks():
    rubric = pd.marking_rubric(_raw(marking_alternatives=ALTS))
    items = rubric["rubric"]
    assert [i["max_marks"] for i in items] == [3.0, 2.0]          # the parts, not 4 points
    assert sum(i["max_marks"] for i in items) == 5.0
    assert "Alternative 1: Proof of the theorem" in items[0]["evaluation_guidelines"]
    assert "Alternative 2: Proof for a cyclic quadrilateral" in items[0]["evaluation_guidelines"]
    assert "never a deduction" in rubric["evaluation_instructions"]


def test_without_scheme_marks_the_parts_share_the_marks_equally():
    alts = [{"marking_points": ["a1", "a2"], "marking_point_marks": []},
            {"marking_points": ["b1", "b2"], "marking_point_marks": []}]
    items = pd.marking_rubric(_raw(marks=4, marking_alternatives=alts))["rubric"]
    assert [i["max_marks"] for i in items] == [2.0, 2.0]


def test_alternatives_of_different_length_still_sum_to_the_marks():
    alts = [{"marking_points": ["a1", "a2"], "marking_point_marks": []},
            {"marking_points": ["b1", "b2", "b3"], "marking_point_marks": []}]
    items = pd.marking_rubric(_raw(marks=6, marking_alternatives=alts))["rubric"]
    assert len(items) == 3 and round(sum(i["max_marks"] for i in items), 2) == 6.0
    assert "Alternative 2: b3" in items[2]["evaluation_guidelines"]
    assert "Alternative 1" not in items[2]["evaluation_guidelines"]


def test_a_question_without_alternatives_marks_as_before():
    items = pd.marking_rubric(_raw())["rubric"]
    assert [i["max_marks"] for i in items] == [2.5, 2.5]
    assert pd.marking_rubric(_raw(marking_alternatives=[ALTS[0]]))["rubric"][0]["max_marks"] == 2.5


def test_objective_questions_never_take_the_alternative_path():
    raw = _raw(question_type="MCQS", marks=1, marking_points=[], marking_alternatives=ALTS)
    assert pd.marking_rubric(raw)["rubric"][0]["criteria_name"] == "Correct answer"


def test_a_model_reply_with_odd_shapes_is_repaired_not_dropped():
    q = pd._coerce_question({"question": "x", "marking_alternatives": [
        "junk", {"marking_points": "single"}, {"marking_points": []}, {"marking_points": ["a"], "marking_point_marks": 2}]})
    assert q["marking_alternatives"] == [
        {"marking_points": ["single"], "marking_point_marks": []},
        {"marking_points": ["a"], "marking_point_marks": [2.0]}]
    assert pd._coerce_question({"question": "x"})["marking_alternatives"] == []


def test_the_extraction_prompt_asks_for_each_alternatives_points():
    assert '"marking_alternatives"' in pd._PROMPT and "never mix the points of different alternatives" in pd._PROMPT


def _question(text, qtype="LONG_ANSWER"):
    return {"question_id": "q1", "question_text": text, "max_marks": 5, "question_type": qtype}


def test_only_a_real_choice_is_detected():
    assert pb.offers_alternatives(_question(Q16))
    assert pb.offers_alternatives(_question("Explain the water cycle.<br>OR<br>Explain the carbon cycle."))
    assert pb.offers_alternatives(_question("पहला प्रश्न। अथवा दूसरा प्रश्न।"))
    assert not pb.offers_alternatives(_question("Is the answer A or B? Explain."))
    assert not pb.offers_alternatives(_question("Which is correct, X OR Y?", qtype="MCQS"))


def test_the_grading_prompt_tells_the_grader_to_mark_the_attempted_alternative_only():
    layout = {"pages": [{"page_id": "p1", "lines": [{"line_id": "p1_r1", "text": "ans"}]}]}
    rubric = {"max_marks": 5, "rubric": [{"criteria_name": "Point 1", "max_marks": 5, "evaluation_guidelines": "x"}]}
    with_choice = pb.build_grading_prompt(_question(Q16), rubric, layout)
    assert "offers a choice (OR)" in with_choice and "never a deduction" in with_choice
    plain = pb.build_grading_prompt(_question("Explain the water cycle."), rubric, layout)
    assert "offers a choice (OR)" not in plain
