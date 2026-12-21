"""
Token verification with an optional second key (JWT_SECRET_KEY_PREVIOUS), the
same rule as common_service JwtService: the current key always verifies, the
previous key only when set, any other key never. No DB, no HTTP.
"""
import base64
import logging
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import jwt

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core import security  # noqa: E402

CURRENT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
PREVIOUS = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
OTHER = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"


def _settings(previous=""):
    return SimpleNamespace(jwt_secret_key=CURRENT, jwt_secret_key_previous=previous, jwt_algorithm="HS256")


def _token(key, user="u-1", expires_in=600):
    claims = {"sub": "someone@example.com", "user": user, "exp": int(time.time()) + expires_in}
    return jwt.encode(claims, base64.b64decode(key), algorithm="HS256")


def test_current_key_verifies():
    claims = security._decode_jwt_token(_token(CURRENT), _settings())
    assert claims["user"] == "u-1"


def test_previous_key_verifies_only_when_set(caplog):
    security._previous_key_logged_at.clear()
    token = _token(PREVIOUS, user="u-2")
    assert security._decode_jwt_token(token, _settings()) is None
    with caplog.at_level(logging.INFO, logger=security.logger.name):
        assert security._decode_jwt_token(token, _settings(PREVIOUS))["user"] == "u-2"
        assert security._decode_jwt_token(token, _settings(PREVIOUS))["user"] == "u-2"
    logged = [r for r in caplog.records if "JWT_SECRET_KEY_PREVIOUS" in r.getMessage()]
    assert len(logged) == 1  # once per user per hour
    assert "u-2" in logged[0].getMessage() and token not in logged[0].getMessage()


def test_other_key_is_rejected():
    token = _token(OTHER)
    assert security._decode_jwt_token(token, _settings()) is None
    assert security._decode_jwt_token(token, _settings(PREVIOUS)) is None


def test_expired_previous_key_token_is_rejected():
    assert security._decode_jwt_token(_token(PREVIOUS, expires_in=-60), _settings(PREVIOUS)) is None


def test_settings_without_previous_field_behave_as_before():
    legacy = SimpleNamespace(jwt_secret_key=CURRENT, jwt_algorithm="HS256")
    assert security._decode_jwt_token(_token(CURRENT), legacy)["user"] == "u-1"
    assert security._decode_jwt_token(_token(PREVIOUS), legacy) is None


def test_accept_list_verifies_only_the_listed_keys():
    def settings(accept, previous=""):
        return SimpleNamespace(
            jwt_secret_key=CURRENT, jwt_secret_key_previous=previous,
            jwt_secret_key_accept=accept, jwt_algorithm="HS256",
        )

    token = _token(OTHER, user="u-3")
    assert security._decode_jwt_token(token, settings("")) is None
    assert security._decode_jwt_token(token, settings(" , ")) is None
    assert security._decode_jwt_token(token, settings(PREVIOUS)) is None
    assert security._decode_jwt_token(token, settings(f"{PREVIOUS}, {OTHER}"))["user"] == "u-3"
    assert security._decode_jwt_token(token, settings(OTHER, previous=PREVIOUS))["user"] == "u-3"
    assert security._decode_jwt_token(token, settings(f"not-a-key,{OTHER}"))["user"] == "u-3"
    assert security._decode_jwt_token(_token(OTHER, expires_in=-60), settings(OTHER)) is None
    assert security._decode_jwt_token(_token(CURRENT), settings(OTHER))["user"] == "u-1"


def _as_legacy(monkeypatch, key):
    """The old public key is recognised by digest; make a test key stand in for it."""
    import hashlib
    from app import config
    monkeypatch.setattr(config, "LEGACY_JWT_KEY_SHA256", hashlib.sha256(key.encode()).hexdigest())


def _staged(previous="", accept="", accept_legacy=True):
    return SimpleNamespace(jwt_secret_key=CURRENT, jwt_secret_key_previous=previous,
                           jwt_secret_key_accept=accept, jwt_algorithm="HS256",
                           jwt_accept_legacy_key=accept_legacy)


def test_legacy_previous_key_is_accepted_and_logged_by_default(monkeypatch, caplog):
    _as_legacy(monkeypatch, PREVIOUS)
    security._legacy_key_logged_at.clear()
    with caplog.at_level(logging.INFO):
        assert security._decode_jwt_token(_token(PREVIOUS, user="u-l1"), _staged(PREVIOUS))["user"] == "u-l1"
    assert "JWT_LEGACY_KEY_ACCEPTED user=u-l1 service=ai_service" in caplog.text


def test_legacy_key_is_refused_when_the_setting_is_off(monkeypatch, caplog):
    _as_legacy(monkeypatch, PREVIOUS)
    with caplog.at_level(logging.INFO):
        assert security._decode_jwt_token(_token(PREVIOUS, user="u-l2"), _staged(PREVIOUS, accept_legacy=False)) is None
        assert security._decode_jwt_token(_token(PREVIOUS, user="u-l2"), _staged(accept=PREVIOUS, accept_legacy=False)) is None
    assert "JWT_LEGACY_KEY_REFUSED user=u-l2 service=ai_service" in caplog.text
    # The current key and other verification keys are unaffected.
    assert security._decode_jwt_token(_token(CURRENT), _staged(PREVIOUS, accept_legacy=False))["user"] == "u-1"
    assert security._decode_jwt_token(_token(OTHER, user="u-l3"), _staged(PREVIOUS, accept=OTHER, accept_legacy=False))["user"] == "u-l3"


def test_settings_without_the_legacy_field_accept_as_before(monkeypatch):
    _as_legacy(monkeypatch, PREVIOUS)
    assert security._decode_jwt_token(_token(PREVIOUS), _settings(PREVIOUS))["user"] == "u-1"


def _staged_mode(mode, previous=PREVIOUS):
    staged = _staged(previous)
    staged.jwt_legacy_key_mode = mode
    return staged


def test_legacy_key_mode_refuse_rejects_and_accept_stays_quiet(monkeypatch, caplog):
    _as_legacy(monkeypatch, PREVIOUS)
    security._legacy_key_logged_at.clear()
    with caplog.at_level(logging.INFO):
        assert security._decode_jwt_token(_token(PREVIOUS, user="u-m1"), _staged_mode("refuse")) is None
        assert security._decode_jwt_token(_token(PREVIOUS, user="u-m2"), _staged_mode("accept"))["user"] == "u-m2"
        assert security._decode_jwt_token(_token(PREVIOUS, user="u-m3"), _staged_mode("log"))["user"] == "u-m3"
    assert "JWT_LEGACY_KEY_REFUSED user=u-m1 service=ai_service" in caplog.text
    assert "JWT_LEGACY_KEY_ACCEPTED user=u-m2" not in caplog.text
    assert "JWT_LEGACY_KEY_ACCEPTED user=u-m3 service=ai_service kind=" in caplog.text
    # Refuse never touches the current key.
    assert security._decode_jwt_token(_token(CURRENT), _staged_mode("refuse"))["user"] == "u-1"


def test_legacy_key_mode_blank_follows_the_boolean_setting():
    from app.config import legacy_key_mode
    assert legacy_key_mode(_staged()) == "log"
    assert legacy_key_mode(_staged(accept_legacy=False)) == "refuse"
    assert legacy_key_mode(_staged_mode("ENFORCE")) == "refuse"
    assert legacy_key_mode(_staged_mode("nonsense")) == "log"


def test_iat_slightly_ahead_of_this_clock_still_verifies():
    # auth-service's clock may run a little ahead; only exp (and nbf) decide.
    claims = {"sub": "someone@example.com", "user": "u-9", "iat": int(time.time()) + 30,
              "exp": int(time.time()) + 600}
    token = jwt.encode(claims, base64.b64decode(CURRENT), algorithm="HS256")
    assert security._decode_jwt_token(token, _settings())["user"] == "u-9"


def test_expired_token_is_refused():
    assert security._decode_jwt_token(_token(CURRENT, expires_in=-60), _settings()) is None
