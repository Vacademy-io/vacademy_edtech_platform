"""A question that offers a choice (Either ... OR ...) is marked on the alternative the
student answered, out of the full marks (a Circles paper, 2026-12-16: a complete 5-mark
answer scored 3 because the rubric split the marks over BOTH alternatives)."""
import pytest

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


# ---- a rubric stored before this: the points of both alternatives side by side
from app.services.copy_check import rubric as R


def _stored(*pairs):
    return {"max_marks": 5.0, "partial_marking_enabled": True, "evaluation_instructions": "",
            "rubric": [{"criteria_name": f"Point {i + 1}", "max_marks": m, "keywords": [], "evaluation_guidelines": g}
                       for i, (m, g) in enumerate(pairs)]}


STORED_SPLIT = _stored(
    (1.5, "First alternative (a): prove the theorem"), (1.5, "First alternative (b): angles from the theorem"),
    (1.5, "OR alternative (a): prove the cyclic quadrilateral result"), (0.5, "OR alternative (b): angles of PQRS"))


def test_a_stored_rubric_that_splits_the_alternatives_is_rebuilt_by_part():
    out = R.repair_alternative_split(_question(Q16), STORED_SPLIT, 5.0)
    assert [c["max_marks"] for c in out["rubric"]] == [2.5, 2.5]
    first = out["rubric"][0]["evaluation_guidelines"]
    assert "Alternative 1: prove the theorem" in first and "Alternative 2: prove the cyclic quadrilateral" in first
    assert "never a deduction" in out["evaluation_instructions"]
    assert STORED_SPLIT["rubric"][0]["max_marks"] == 1.5          # the stored rubric is not changed


def test_the_numbered_label_form_is_recognised_too():
    stored = _stored((2.5, "Alternative 1: a"), (2.5, "Alternative 2: b"))
    out = R.repair_alternative_split(_question(Q16), stored, 5.0)
    assert len(out["rubric"]) == 1 and out["rubric"][0]["max_marks"] == 5.0


@pytest.mark.parametrize("question,rubric", [
    (_question("Explain the water cycle."), STORED_SPLIT),                          # no choice offered
    (_question(Q16), _stored((2.5, "Proof of the theorem"), (2.5, "Angles found"))),   # nothing labelled
    (_question(Q16), _stored((2.5, "First alternative: a"), (2.5, "marks for working"))),  # one unlabelled
    (_question(Q16), _stored((5.0, "First alternative: a"))),                          # a single alternative
])
def test_anything_else_is_left_exactly_as_it_is(question, rubric):
    assert R.repair_alternative_split(question, rubric, 5.0) is rubric


def test_the_resolver_hands_the_grader_the_repaired_rubric():
    import asyncio

    resolver = R.RubricResolver(R.RubricSnapshot(fixed_rubric={"q1": STORED_SPLIT}), llm_call=None)
    got = asyncio.run(resolver.resolve(_question(Q16), None))
    assert [c["max_marks"] for c in got["rubric"]] == [2.5, 2.5]
