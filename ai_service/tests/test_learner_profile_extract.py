"""Learner-profile extraction keeps only evidence-backed, non-sensitive signals."""
from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.services.learner_profile import extract  # noqa: E402
from app.services.learner_profile.extract import Message  # noqa: E402

NEW = [
    Message(10, "user", "I'm preparing for NEET 2027. Is the derivative of x^2 equal to x?"),
    Message(11, "assistant", "Not quite: d/dx x^2 = 2x."),
    Message(12, "user", "Oh. Then for x^3 it is 3x^2"),
]


def _raw(*signals):
    return json.dumps({"signals": list(signals)})


def test_keeps_cited_signals_and_copies_the_quote_from_the_message():
    out = extract.parse_signals(_raw(
        {"kind": "misconception", "topic": "Derivatives", "detail": "Thought d/dx x^2 is x.",
         "confidence": 0.8, "message_ids": ["m10", 11], "evidence_quote": "made up"},
        {"kind": "GOAL", "topic": "NEET", "detail": "Preparing for NEET 2027.", "confidence": 0.9,
         "stated": True, "message_ids": [10]},
    ), NEW)
    assert [s.kind for s in out] == ["MISCONCEPTION", "GOAL"]
    assert out[0].message_ids == [10, 11]
    assert out[0].evidence_quote == NEW[0].content
    assert out[1].stated is True


def test_drops_uncited_low_confidence_unknown_and_sensitive_signals():
    out = extract.parse_signals(_raw(
        {"kind": "WEAKNESS", "topic": "Calculus", "detail": "Struggles with calculus.", "message_ids": [99]},
        {"kind": "STRENGTH", "topic": "Calculus", "detail": "Applies the power rule.", "confidence": 0.2,
         "message_ids": [12]},
        {"kind": "MOOD", "topic": "x", "detail": "Seems tired today.", "message_ids": [12]},
        {"kind": "WEAKNESS", "topic": "Study", "detail": "Studies poorly due to anxiety at home.",
         "confidence": 0.9, "message_ids": [12]},
        {"kind": "GOAL", "topic": "NEET", "detail": "Wants coaching, call 9876543210.", "confidence": 0.9,
         "message_ids": [10]},
    ), NEW)
    assert out == []


def test_a_strength_is_never_stated_and_the_list_is_capped():
    items = [{"kind": "STRENGTH", "topic": f"T{i}", "detail": "Applied the power rule to x^3.",
              "confidence": 0.7, "stated": True, "message_ids": [12]} for i in range(9)]
    out = extract.parse_signals(_raw(*items), NEW)
    assert len(out) == extract.MAX_SIGNALS
    assert not any(s.stated for s in out)


def test_bad_json_is_empty():
    assert extract.parse_signals("not json", NEW) == []
    assert extract.parse_signals(json.dumps({"signals": "x"}), NEW) == []


def test_prompt_lists_new_and_earlier_messages_and_known_signals():
    prompt = extract.build_prompt(NEW, [Message(5, "assistant", "Hi! What shall we study?")],
                                  [{"kind": "WEAKNESS", "topic": "Algebra", "detail": "Mixes up signs."}])
    assert "[m10] student: I'm preparing for NEET 2027." in prompt
    assert "EARLIER (context only):\n[m5] assistant: Hi!" in prompt
    assert "- WEAKNESS: Algebra — Mixes up signs." in prompt


def test_learner_chars_counts_only_learner_text():
    assert extract.learner_chars([Message(1, "assistant", "x" * 100), Message(2, "user", " hi ")]) == 2


# ── habit moments (learning habits / learning emotions) ─────────────────────────

HABIT_CHAT = [
    Message(20, "user", "Is 7 x 8 = 54?"),
    Message(21, "assistant", "Not quite. Try counting 7 eights again."),
    Message(22, "user", "Don't tell me, give me a hint only. Oh wait, it's 56! Why does 8 x 7 give the same?"),
    Message(23, "quiz_feedback", "Score 5/5"),
]


def _habits(*items, signals=()):
    return json.dumps({"signals": list(signals), "habits": list(items)})


def test_habit_moments_are_kept_with_dimension_polarity_and_the_learners_quote():
    out = extract.parse_habits(_habits(
        {"dimension": "independence", "direction": "+", "detail": "Asked for a hint instead of the answer.",
         "confidence": 0.8, "message_ids": ["m22"]},
        {"dimension": "Critical thinking", "direction": "-1", "detail": "Accepted a wrong product at first.",
         "confidence": 0.7, "message_ids": [20, 21]},
    ), HABIT_CHAT)
    assert [(h.kind, h.dimension, h.polarity) for h in out] == [
        ("DISPOSITION", "INDEPENDENCE", 1), ("DISPOSITION", "CRITICAL_THINKING", -1)]
    assert out[0].evidence_quote == HABIT_CHAT[2].content
    assert out[1].message_ids == [20]  # assistant message is not evidence for a habit
    assert not any(h.stated for h in out)


def test_habit_moments_need_a_learner_message_a_known_dimension_and_a_direction():
    out = extract.parse_habits(_habits(
        {"dimension": "PERSISTENCE", "direction": "+", "detail": "Scored full marks in the quiz.",
         "confidence": 0.9, "message_ids": [23]},           # quiz result only
        {"dimension": "LEADERSHIP", "direction": "+", "detail": "Led the conversation well.",
         "confidence": 0.9, "message_ids": [22]},           # not a dimension
        {"dimension": "CURIOSITY", "direction": "maybe", "detail": "Asked why 8 x 7 is the same.",
         "confidence": 0.9, "message_ids": [22]},           # no direction
        {"dimension": "CURIOSITY", "direction": "+", "detail": "Asked why 8 x 7 is the same.",
         "confidence": 0.3, "message_ids": [22]},           # too unsure
    ), HABIT_CHAT)
    assert out == []


def test_wellbeing_is_never_a_habit_moment_but_learning_frustration_is():
    out = extract.parse_habits(_habits(
        {"dimension": "RESILIENCE", "direction": "-", "detail": "Seemed stressed and anxious about exams.",
         "confidence": 0.9, "message_ids": [22]},
        {"dimension": "RESILIENCE", "direction": "-", "detail": "Said they were too tired and sad to study.",
         "confidence": 0.9, "message_ids": [22]},
        {"dimension": "RESILIENCE", "direction": "+", "detail": "Stayed upbeat after a wrong answer and fixed it.",
         "confidence": 0.9, "message_ids": [22]},
    ), HABIT_CHAT)
    assert [h.detail for h in out] == ["Stayed upbeat after a wrong answer and fixed it."]


def test_habits_and_signals_come_from_the_same_reply_and_are_capped():
    chat = HABIT_CHAT + [Message(30 + i, "user", f"Attempt {i}: is it {50 + i}?") for i in range(9)]
    items = [{"dimension": "CURIOSITY", "direction": "+", "detail": "Asked why 8 x 7 equals 7 x 8.",
              "confidence": 0.8, "message_ids": [30 + i]} for i in range(9)]
    raw = _habits(*items, signals=[{"kind": "STRENGTH", "topic": "Tables", "detail": "Corrected 7 x 8 to 56.",
                                     "confidence": 0.8, "message_ids": [22]}])
    assert len(extract.parse_habits(raw, chat)) == extract.MAX_HABITS
    assert [s.kind for s in extract.parse_signals(raw, HABIT_CHAT)] == ["STRENGTH"]
    assert extract.parse_habits("not json", HABIT_CHAT) == []
    assert extract.parse_habits(json.dumps({"signals": []}), HABIT_CHAT) == []


def test_prompt_asks_for_habits_only_when_switched_on():
    off = extract.build_prompt(NEW, [], [])
    on = extract.build_prompt(NEW, [], [], habits=True)
    assert '"habits"' not in off and "Return {\"signals\": [...]}." in off
    assert 'Return {"signals": [...], "habits": [...]}.' in on
    for dim in extract.DIMENSIONS:
        assert f"- {dim}:" in on
    assert "{" + "habit_block}" not in on and "{return_shape}" not in off


def test_one_learner_message_backs_one_moment_and_the_surer_reading_wins():
    out = extract.parse_habits(_habits(
        {"dimension": "RESILIENCE", "direction": "+", "detail": "Stayed calm after the wrong product.",
         "confidence": 0.7, "message_ids": [22]},
        {"dimension": "PERSISTENCE", "direction": "+", "detail": "Corrected 54 to 56 on the next try.",
         "confidence": 0.9, "message_ids": [22]},
        {"dimension": "CONFIDENCE", "direction": "+", "detail": "Unsure of 54 and it was indeed wrong.",
         "confidence": 0.6, "message_ids": [20]},   # under the bar
    ), HABIT_CHAT)
    assert [h.dimension for h in out] == ["PERSISTENCE"]
