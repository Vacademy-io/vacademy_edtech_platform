"""A spelling or grammar mark never lands on the maths of an answer (Circles copy, 2026-12-16:
five of twenty corrections were "623 -> 625", "In D ABC -> In triangle ABC", "MD -> MN" ...)."""
import pytest

from app.services.copy_check import language_feedback as lf


@pytest.mark.parametrize("wrong,correct", [
    ("OM² = 623 - 576", "OM² = 625 - 576"),             # a number
    ("In D ABC", "In △ABC"),                                  # a symbol for a letter
    ("MP = PN = ½ MD", "MP = PN = ½ MN"),               # a geometry label
    ("the chord ⑦ OM ⊥ AD]", "the chord, OM ⊥ AD]"),  # a circled step number
    ("x = 4 + 3", "x = 4 + 7"),
])
def test_a_correction_that_changes_the_maths_is_dropped(wrong, correct):
    assert lf.is_maths_change(wrong, correct) is True


@pytest.mark.parametrize("wrong,correct", [
    ("Substract eq② from", "Subtract eq② from"),         # the maths around it is untouched
    ("is a equilateral triangle", "is an equilateral triangle"),
    ("traperzium ABCD", "trapezium ABCD"),
    ("roadii OA", "radii OA"),
    ("Buy exterior angle", "By exterior angle"),
    ("[ she angle", "[ the angle"),
    ("walkaway", "walkway"),
])
def test_spelling_and_grammar_of_the_words_are_still_marked(wrong, correct):
    assert lf.is_maths_change(wrong, correct) is False


def test_parse_errors_drops_a_maths_change_and_keeps_a_word_fix():
    rows = {"p1_r1": {"text": "OM² = 623 - 576", "_page_id": "p1"},
            "p1_r2": {"text": "Substract the two", "_page_id": "p1"}}
    reply = ('{"errors":[{"row":"p1_r1","wrong":"623","correct":"625","kind":"grammar"},'
             '{"row":"p1_r2","wrong":"Substract","correct":"Subtract","kind":"spelling"}]}')
    got = lf.parse_errors(reply, rows)
    assert [e["row"] for e in got] == ["p1_r2"] and got[0]["correct"] == "Subtract"
