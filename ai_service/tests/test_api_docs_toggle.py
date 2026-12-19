"""Interactive API docs are served only when ENABLE_API_DOCS is switched on."""

from app.app_factory import api_docs_enabled


def test_docs_off_by_default(monkeypatch):
    monkeypatch.delenv("ENABLE_API_DOCS", raising=False)
    assert api_docs_enabled() is False


def test_docs_off_for_other_values(monkeypatch):
    for value in ("", "false", "0", "no", "maybe"):
        monkeypatch.setenv("ENABLE_API_DOCS", value)
        assert api_docs_enabled() is False, value


def test_docs_on_when_switched_on(monkeypatch):
    for value in ("true", "TRUE", " 1 ", "yes", "on"):
        monkeypatch.setenv("ENABLE_API_DOCS", value)
        assert api_docs_enabled() is True, value
