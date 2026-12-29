"""Group AI class: what was taught so far (`group/taught.py`), the only thing a
written answer may rest on. Pure: no network, no model, no database."""
import json

from app.services.tutor.group import taught as taught_mod
from app.services.tutor.group.taught import Taught, board_words

BOARD = [
    {"op": "heading", "id": "h", "text": "Tetravalency", "level": 2},
    {"op": "svg", "id": "s", "svg": "<svg onload=1>", "description": "Methane: one carbon atom, four hydrogen atoms", "parts": []},
    {"op": "bullet", "id": "b", "items": ["Atomic number 6", "4 valence electrons"]},
    {"op": "formula", "id": "f", "latex": "\\ce{CH4}", "caption": "methane"},
    {"op": "table", "id": "t", "rows": [["Saturated", "Unsaturated"], ["single bonds", "double bonds"]]},
    {"op": "columns", "id": "c", "columns": [[{"op": "text", "text": "left"}], [{"op": "callout", "text": "right"}]]},
    {"op": "media_task", "id": "m", "url": "https://x/y"},
    {"op": "heading", "id": "h2", "text": "Tetravalency"},
]


def test_the_words_on_a_board_are_kept_in_order_and_nothing_else_of_it():
    words = board_words(BOARD)
    assert words == ("Tetravalency / [Picture: Methane: one carbon atom, four hydrogen atoms] / Atomic number 6 / 4 valence electrons / "
                     "\\ce{CH4} (methane) / Saturated | Unsaturated / single bonds | double bonds / left / right")
    assert "svg" not in words and "https" not in words
    assert board_words([]) == "" and board_words([None, 7, {"op": "bullet", "items": None}, {"op": "table", "rows": "x"}]) == ""
    assert len(board_words([{"op": "text", "text": "x" * 9_000}])) == taught_mod.BOARD_CHARS


LESSON = [((0, 0), "Push and pull", "A force is a push\nor a pull.", BOARD[:1]), ((0, 1), "Gravity", "Gravity pulls at 9.8.", []),
          ((1, 0), "Friction", "Friction slows things down.", [])]


def test_what_was_taught_is_listed_in_order_under_numbers_that_stay():
    t = Taught(LESSON)
    assert t.parts() == [] and t.last is None and t.moves == 0
    # The whole lesson has its numbers from the start, for a class a person leads through it.
    assert [(p["n"], p["title"]) for p in t.lesson()] == [(1, "Push and pull"), (2, "Gravity"), (3, "Friction")]
    t.step((1, 0))                                                    # not always in the lesson's order
    t.asked(prompt="What is a force?", options=["Energy", "A push or a pull"], right="A push or a pull")
    t.step((0, 0))
    t.step((1, 0))                                                    # given again: it is there already
    t.step((7, 7))                                                    # no such step
    t.asked(prompt="What is a force?", options=["Energy", "A push or a pull"], right="A push or a pull")
    t.asked(prompt="Which team wins?", options=["A", "B"], right=None)      # a poll teaches nothing
    t.said(title="Mass", said="Mass is how much stuff there is.", board=["kg"])
    t.replied(question="Is weight a force?", answer="Yes, it is the pull of the earth.")
    assert [(p["n"], p["kind"], p["title"]) for p in t.parts()] == [
        (3, "step", "Friction"), (4, "asked", ""), (1, "step", "Push and pull"), (5, "said", "Mass"), (6, "reply", "Is weight a force?")]
    assert t.parts()[2] == {"n": 1, "kind": "step", "title": "Push and pull", "said": "A force is a push or a pull.", "board": "Tetravalency"}
    assert t.parts()[1]["said"] == "What is a force? Options: Energy; A push or a pull. Right answer: A push or a pull"
    assert t.moves == 5 and t.last.kind == "reply"
    assert t.number_of((1, 0)) == 3 and t.number_of((0, 1)) is None and t.number_of((5, 5)) is None and t.number_of(None) is None
    # What a learner is told an answer is from: a part of the lesson by its name, never another learner's question.
    assert t.title_of(2) == "Gravity" and t.title_of(5) == "Mass" and t.title_of(6) == "" and t.title_of(99) == "" and t.title_of(None) == ""


def test_once_a_person_gives_her_the_rest_what_they_taught_can_still_be_asked_about():
    t = Taught(LESSON)
    assert t.lesson(whole=False) == []                                 # she teaches it all: nothing of it was a person's
    t.step((0, 1))                                                    # called for this one, while the person led
    t.led((1, 0))
    assert [p["title"] for p in t.lesson(whole=False)] == ["Push and pull"] and len(t.lesson()) == 3
    again = Taught(LESSON)
    again.restore(json.loads(json.dumps(t.dump())))
    assert again.lesson(whole=False) == t.lesson(whole=False)
    t.led((0, 0))                                                     # taken back, and given again from the start
    assert t.lesson(whole=False) == []
    for junk in ("x", [True, "1", None], 3):
        fresh = Taught(LESSON)
        fresh.restore({"n": 3, "moves": 0, "parts": [], "theirs": junk})
        assert [p["n"] for p in fresh.lesson(whole=False)] in ([], [1])      # (true counts as 1: no harm)


def test_what_a_person_says_is_joined_into_longer_parts():
    t = Taught(LESSON)
    for i in range(40):
        t.heard(f"piece {i} " + "word " * 20)
    t.heard("   ")
    parts = t.parts()
    assert all(p["kind"] == "heard" for p in parts) and 2 <= len(parts) <= 4 and t.moves == len(parts)
    assert all(len(p["said"]) <= taught_mod.HEARD_PART_CHARS + 200 for p in parts)
    assert "piece 0 " in parts[0]["said"] and "piece 39 " in parts[-1]["said"]
    t.step((0, 0))
    t.heard("and that is why it falls")
    assert [p["kind"] for p in t.parts()][-2:] == ["step", "heard"]


def test_a_very_long_class_loses_its_oldest_parts_a_good_piece_at_a_time():
    t, sizes, first = Taught([((0, i), f"Step {i}", f"{i} " + "x" * 1_400, []) for i in range(120)]), [], []
    for i in range(120):
        t.step((0, i))
        sizes.append(sum(len(p["said"]) for p in t.parts()))
        first.append(t.parts()[0]["n"])
    assert max(sizes) <= taught_mod.MAX_CHARS and t.parts()[-1]["n"] == 120
    # The beginning changes a few times in the whole class, not at every step.
    assert 2 <= len(set(first)) <= 8
    assert [p["n"] for p in t.parts()] == list(range(first[-1], 121))
    assert t.number_of((0, 0)) is None and t.title_of(1) == "Step 0"        # off the list; an answer given from it keeps its name
    assert sum(len(p["said"]) for p in t.lesson()) <= taught_mod.LESSON_CHARS and len(t.lesson()) < 120


def test_a_class_carried_on_elsewhere_knows_what_was_taught_but_not_what_a_person_said():
    t = Taught(LESSON)
    t.step((0, 0))
    t.heard("my own phone number is a secret")
    t.asked(prompt="What is g?", options=[], right="9.8")
    t.step((0, 1))
    t.said(title="Mass", said="How much stuff.", board=["kg"])
    kept = json.dumps(t.dump())
    assert "secret" not in kept and "Gravity pulls" not in kept              # a step is kept as its number
    again = Taught(LESSON)
    again.restore(json.loads(kept))
    assert again.parts() == [p for p in t.parts() if p["kind"] != "heard"]   # the same parts, under the same numbers
    assert again.moves == t.moves
    again.said(title="New", said="one more")
    assert again.parts()[-1]["n"] == t.parts()[-1]["n"] + 1
    for junk in (None, [], "x", {"parts": 3}, {"n": "x", "parts": [None, {"n": True}, {"n": 9, "k": "step"}, {"n": "2", "k": "step"},
                                                                  {"n": 4, "k": "asked"}, {"n": 5, "k": "heard", "said": "x"},
                                                                  {"n": 1, "k": "said", "said": "takes a step's number"}]}):
        fresh = Taught(LESSON)
        fresh.restore(junk)
        assert fresh.parts() == [] and [p["n"] for p in fresh.lesson()] == [1, 2, 3]
