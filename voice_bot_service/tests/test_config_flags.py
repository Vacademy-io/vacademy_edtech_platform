"""2026-12-25: a misspelt or empty value for the new report settings never stops the
service, and never switches a safeguard off by accident."""
import pytest

from app.config import Settings

FLAGS = {"OPENING_QUESTION_CUE": "opening_question_cue", "REPORT_VERTEX_FALLBACK": "report_vertex_fallback",
         "REPORT_PROMOTE_EVIDENCED": "report_promote_evidenced"}


@pytest.mark.parametrize("name, field", FLAGS.items())
def test_either_spelling_works_and_empty_keeps_the_default(monkeypatch, name, field):
    monkeypatch.delenv(name, raising=False)
    assert getattr(Settings(), field) is True
    for value, want in [("1", True), ("true", True), ("Yes", True), ("ON", True), ("0", False), ("false", False),
                        ("No", False), ("OFF", False), ("", True), ("  ", True), ("maybe", True)]:
        monkeypatch.setenv(name, value)
        assert getattr(Settings(), field) is want, value


@pytest.mark.parametrize("value, want", [
    (None, "watch"), ("", "watch"), ("  ", "watch"), ("watch", "watch"), ("WATCH", "watch"), (" shadow ", "watch"),
    ("Observe", "watch"), ("on", "on"), ("1", "on"), ("true", "on"), (" YES ", "on"), ("off", "off"), ("0", "off"),
    ("False", "off"), ("no", "off"), ("garbage", "watch"), ("onn", "watch"), ("2", "watch"),
])
def test_the_refusal_correction_is_on_only_when_asked_for_in_plain_words(monkeypatch, value, want):
    if value is None:
        monkeypatch.delenv("REPORT_REFUSAL_CORRECTION", raising=False)
    else:
        monkeypatch.setenv("REPORT_REFUSAL_CORRECTION", value)
    s = Settings()
    assert s.report_refusal_correction == want and s.report_promote_evidenced is True


@pytest.mark.parametrize("value, want", [("", 0), ("off", 0), ("1e3", 0), ("0.5", 0), ("512", 512), (" 64 ", 64)])
def test_the_thinking_budget_never_stops_the_service(monkeypatch, value, want):
    monkeypatch.setenv("REPORT_VERTEX_THINKING_BUDGET", value)
    assert Settings().report_vertex_thinking_budget == want
