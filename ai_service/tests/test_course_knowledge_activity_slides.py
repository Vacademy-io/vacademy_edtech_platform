"""Flashcards / Poll / Game / Simulation slides store JSON: only lesson text is indexed."""
import json

from app.services.course_knowledge.extract import documents


def test_flashcards_index_front_and_back():
    raw = json.dumps({"schema": "flashcards/v1", "cards": [
        {"id": "a", "front": "H2O", "back": "Water"}, {"id": "b", "front": " ", "back": "skip"}]})
    seg = documents.activity_segments(raw, "FLASHCARDS")
    assert len(seg) == 1 and "H2O — Water" in seg[0].text and "skip" not in seg[0].text


def test_poll_indexes_question_and_choices_only():
    raw = json.dumps({"question": "Best time to study?", "options": [{"id": "a", "text": "Morning"}],
                      "settings": {"results": "ALWAYS"}})
    text = documents.activity_segments(raw, "POLL")[0].text
    assert "Best time to study?" in text and "- Morning" in text and "ALWAYS" not in text


def test_game_never_indexes_the_page():
    raw = json.dumps({"html": "<script>secretAnswer()</script>", "instructions": "Match the pairs", "maxScore": 10})
    seg = documents.activity_segments(raw, "GAME")
    assert seg[0].text == "Game: Match the pairs"
    assert documents.activity_segments(json.dumps({"html": "<p>x</p>"}), "GAME") == []
    assert documents.activity_segments("{bad", "POLL") == []


def test_simulation_indexes_what_a_learner_reads_before_starting():
    raw = json.dumps({
        "format": 1,
        "package": {"file_id": "0d6f2f0e-1111-2222-3333-444455556666", "file_name": "night.html", "version": "0.2.0"},
        "name": "Night at bed 4", "summary": "You are the ICU doctor on night duty.",
        "parts": [{"id": "B00", "label": "1. The handover"}, {"id": "C01", "label": "2. The pressure looks fine"}, {"id": "X"}],
        "mode": "ASSESSMENT", "max_attempts": 2,
        "review": {"name": "Dr Private", "recorded_by": "user-1", "recorded_by_name": "Staff Person"},
    })
    seg = documents.activity_segments(raw, "SIMULATION")
    assert len(seg) == 1 and seg[0].label == "Simulation"
    text = seg[0].text
    assert text.startswith("Simulation (assessment): Night at bed 4\nYou are the ICU doctor on night duty.")
    assert "- 1. The handover" in text and "- 2. The pressure looks fine" in text
    for private in ("0d6f2f0e", "night.html", "0.2.0", "Dr Private", "user-1", "Staff Person", "max_attempts", "{"):
        assert private not in text
    assert documents.activity_segments(json.dumps({"name": "Flight school"}), "SIMULATION")[0].text == "Simulation (practice): Flight school"
    assert documents.activity_segments(json.dumps({"format": 1, "package": {"file_id": "x"}}), "SIMULATION") == []
    assert documents.activity_segments("{bad", "SIMULATION") == []
