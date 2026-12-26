"""Changing INTERNAL_SERVICE_TOKEN one service at a time must not drop calls or sessions."""
import os
from types import SimpleNamespace

import pytest

from app.config import Settings
from app.core import service_token
from app.mcp.crypto import TokenCipher, platform_cipher


def _s(main, accept=None):
    return SimpleNamespace(internal_service_token=main, internal_service_token_accept=accept)


def test_only_the_main_value_counts_without_a_list():
    assert service_token.matches("a", _s("a"))
    assert not service_token.matches("b", _s("a"))
    assert service_token.matches("a", SimpleNamespace(internal_service_token="a"))


def test_listed_values_are_accepted_too():
    assert service_token.matches("b", _s("a", " b, c "))
    assert service_token.matches("a", _s("a", "b"))
    assert not service_token.matches("d", _s("a", "b,c"))


@pytest.mark.parametrize("token,main", [(None, "a"), ("", "a"), ("b", None), ("b", "")])
def test_nothing_matches_without_both_sides(token, main):
    assert not service_token.matches(token, _s(main, "b,"))


def test_non_ascii_header_is_refused_not_an_error():
    assert not service_token.matches("é", _s("a"))


def test_stored_connector_tokens_survive_the_change():
    before = Settings(mcp_token_encryption_key=None, internal_service_token="old", jwt_secret_key="j")
    row = platform_cipher(before).encrypt("platform-jwt")

    for after in (
        Settings(mcp_token_encryption_key="own", internal_service_token="old", jwt_secret_key="j"),
        Settings(mcp_token_encryption_key="own", internal_service_token="new",
                 internal_service_token_accept="old", jwt_secret_key="j"),
        Settings(mcp_token_encryption_key=None, internal_service_token="new",
                 internal_service_token_accept="old", jwt_secret_key="j"),
    ):
        cipher = platform_cipher(after)
        assert cipher.decrypt(row) == "platform-jwt"
        # New rows use the current key alone.
        rewritten = cipher.encrypt("platform-jwt")
        assert TokenCipher(after.resolve_mcp_encryption_key()).decrypt(rewritten) == "platform-jwt"
        assert TokenCipher("old").decrypt(rewritten) is None


def test_site_assistant_session_survives_the_change(monkeypatch):
    from app.site_assistant import tokens

    monkeypatch.delenv("SITE_ASSISTANT_TOKEN_SECRET", raising=False)
    monkeypatch.setattr(tokens, "get_settings", lambda: _s("old"))
    token = tokens.mint(sid="s", iid="i", tag="t", vid="v", ch="EMBED")["token"]
    monkeypatch.setattr(tokens, "get_settings", lambda: _s("new", "old"))
    assert tokens.verify(token).sid == "s"
    monkeypatch.setattr(tokens, "get_settings", lambda: _s("new"))
    assert tokens.verify(token) is None


def test_listed_value_use_is_noted_without_the_value(caplog):
    import logging
    from app.core import service_token as st
    st._last_note.clear()
    s = SimpleNamespace(internal_service_token="main-value", internal_service_token_accept="old-value")
    with caplog.at_level(logging.WARNING, logger="app.core.service_token"):
        assert st.matches("old-value", s, where="t") is True
        assert st.matches("old-value", s, where="t") is True  # second within a minute: not repeated
        assert st.matches("main-value", s, where="t") is True
    notes = [r.getMessage() for r in caplog.records if "SERVICE_TOKEN_LISTED_VALUE_USED" in r.getMessage()]
    assert notes == ["SERVICE_TOKEN_LISTED_VALUE_USED where=t slot=1"]
    assert all("old-value" not in r.getMessage() for r in caplog.records)
