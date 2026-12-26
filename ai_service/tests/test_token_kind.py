"""
A person signs in with an access token: a verified token that carries the `authorities` claim
as a JSON object (security.is_access_token), an empty object included.

AI_TOKEN_KIND_MODE=log (the default) lets any other verified token sign its user in and
writes AI_TOKEN_KIND_NOT_ACCESS, at most once per user and hour. enforce answers it like a
token that is not valid, wherever a bearer signs a person in.

The tokens are signed with the configured key and carry the claims the services give them.
auth-service is the scripted stand-in of test_ended_login_check.py. No database, no network.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import httpx
import pytest
from fastapi import HTTPException

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from test_caller_rules_ended_login import app, ask, staff_token, table_routes  # noqa: E402,F401
from test_course_knowledge_voice import _one_turn, socket_env  # noqa: E402,F401
from test_ended_login_check import (  # noqa: E402,F401
    INST, NO_CLAIM, OWNER, SIGN_IN_NEEDED, SIGNED_IN, USER, USERNAME, _logged_out, _token, _voice_answer_to, auth, chat,
    clock, own_keys, site, tutor, usage, voice,
)
from test_token_text import CURRENT, OTHER, PREVIOUS, _answers, _settings  # noqa: E402
from test_token_text import _token as _token_on  # noqa: E402

from app import config  # noqa: E402
from app.config import Settings, token_kind_mode  # noqa: E402
from app.core import caller_rules, chat_auth, recent_keys, security  # noqa: E402
from app.mcp.principal import build_pinned_principal  # noqa: E402
from app.services.tutor.demo import mint_guest_token  # noqa: E402

LINE = "AI_TOKEN_KIND_NOT_ACCESS"
BASE = "/ai-service"
RECORD_IN_USE = security._kind_lines        # the one the module makes; every test has its own


@pytest.fixture(autouse=True)
def nothing_written_yet(monkeypatch):
    monkeypatch.setattr(security, "_kind_lines", recent_keys.RecentKeys(3600, 10_000))


def refresh_token(user=USER, username=USERNAME, **claims):
    """The token a sign-in renews itself with: whose it is, and nothing they may do."""
    return _token(user=user, username=username, authorities=NO_CLAIM, jti="5f1c2d3e4a5b6c7d", **claims)


def _lines(caplog):
    records = [r for r in caplog.records if LINE in r.getMessage()]
    assert all(r.levelno == logging.WARNING and r.name == security.__name__ for r in records)
    return [r.getMessage() for r in records]


def line(kind="refresh", user=USER, mode="log"):
    return f"{LINE} kind={kind} user={user} mode={mode}"


PROFILE = {"fullname": "A Person", "username": USERNAME, "email": "asha@example.com", "is_root_user": False,
           "permissions": []}
ACCESS = {
    "dashboard": {**PROFILE, "sid": "s0123456789abcde"},
    "learner portal": {**PROFILE, "portal": "learner"},
    "embedded panel": {**PROFILE, "pnl": "session-1"},
    "several institutes": {**PROFILE, "authorities": {INST: {"roles": ["ADMIN"]}, "inst-2": {"roles": []}}},
    "no institute yet": {**PROFILE, "authorities": {}},
}
# claims of the token, the kind and the user its line names
NOT_ACCESS = {
    "refresh": (dict(user=USER, authorities=NO_CLAIM, jti="5f1c2d3e4a5b6c7d"), "refresh", USER),
    "refresh of a separate login": (dict(user=USER, authorities=NO_CLAIM, jti="5f1c2d3e4a5b6c7d", own=True), "refresh", USER),
    "sign-up by e-mail": (dict(user=NO_CLAIM, username=NO_CLAIM, authorities=NO_CLAIM, purpose="self-signup",
                               email="asha@example.com", name="A Person", phone=""), "other", "-"),
    "sign-up by phone": (dict(user=NO_CLAIM, username=NO_CLAIM, authorities=NO_CLAIM, purpose="vimotion-signup",
                              email="", phone_number="910000000000"), "other", "-"),
    "authorities as a list": (dict(user=USER, authorities=[INST]), "other", USER),
    "authorities as text": (dict(user=USER, authorities="{}"), "other", USER),
    "authorities null": (dict(user=USER, authorities=None), "other", USER),
    "permissions without authorities": (dict(user=USER, authorities=NO_CLAIM, permissions=["read"]), "other", USER),
    "no user": (dict(user=NO_CLAIM, authorities=NO_CLAIM), "other", "-"),
}


# ── what is an access token ──────────────────────────────────────────────────

@pytest.mark.parametrize("claims, expected", [
    ({"authorities": {}}, True), ({"authorities": {INST: {"roles": []}}}, True), ({"authorities": {INST: None}}, True),
    ({}, False), ({"authorities": None}, False), ({"authorities": []}, False), ({"authorities": "{}"}, False),
    ({"authorities": [INST]}, False), ({"authorities": 1}, False), ({"authorities": True}, False),
    ({"Authorities": {}}, False), ({"permissions": []}, False), ({"user": USER, "jti": "1"}, False),
])
def test_an_access_token_carries_the_authorities_as_an_object(claims, expected):
    assert security.is_access_token(claims) is expected


@pytest.mark.parametrize("mode", ["log", "enforce"])
@pytest.mark.parametrize("name", ACCESS)
def test_every_token_of_a_sign_in_is_an_access_token(auth, caplog, name, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    claims = security.decode_access_token(_token(**ACCESS[name]))
    assert claims["user"] == USER and claims["sub"] == USERNAME
    assert _lines(caplog) == []


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_the_token_of_a_guest_lesson_is_an_access_token(auth, tutor, caplog, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    guest = mint_guest_token(user_id=USER, tutor_session_id="ts", institute_id=INST)
    assert tutor({"type": "auth", "token": guest}) == SIGNED_IN
    assert _lines(caplog) == []


@pytest.mark.parametrize("name", NOT_ACCESS)
def test_another_token_signs_its_user_in_under_log_and_not_under_enforce(auth, caplog, name):  # noqa: F811
    claims, kind, user = NOT_ACCESS[name]
    token = _token(**claims)
    taken = security.decode_access_token(token)
    assert taken is not None and taken.get("user") == (None if user == "-" else user)
    assert _lines(caplog) == [line(kind, user)]
    for private in (token, USERNAME, "example.com", "910000000000", "Person"):
        assert private not in _lines(caplog)[0]

    security._kind_lines = recent_keys.RecentKeys(3600, 10)
    caplog.clear()
    auth.settings.ai_token_kind_mode = "enforce"
    assert security.decode_access_token(token) is None
    assert _lines(caplog) == [line(kind, user, "enforce")]
    # One line says why; it is not also written as a token that cannot be read.
    assert [r.getMessage() for r in caplog.records if r.name == security.__name__] == _lines(caplog)


@pytest.mark.parametrize("value", ["", "off", "enforced", "access", None, 1, True, ["enforce"]])
def test_a_value_that_is_not_enforce_lets_the_token_sign_in(auth, caplog, value):  # noqa: F811
    auth.settings.ai_token_kind_mode = value
    assert security.decode_access_token(refresh_token())["user"] == USER
    assert _lines(caplog) == [line()]


# ── every place a bearer signs a person in ───────────────────────────────────

def _kind_settings(mode=None, **keys):
    settings = _settings(**keys)
    settings.super_admin_user_ids = None
    if mode is not None:
        settings.ai_token_kind_mode = mode
    return settings


def test_every_caller_answers_a_refresh_token_like_one_that_does_not_verify_under_enforce(monkeypatch, caplog):
    refresh = _token_on(authorities=None)
    as_today = _answers(refresh, _kind_settings(), monkeypatch)
    # Without the claim there are no roles to read; the person is signed in all the same.
    assert {name: as_today[name] for name in ("decode_access_token", "caller_rules", "verify_and_fetch_user",
                                              "get_current_user", "get_optional_user")} == dict.fromkeys(
        ("decode_access_token", "caller_rules", "verify_and_fetch_user", "get_current_user", "get_optional_user"), "u-1")
    assert _answers(refresh, _kind_settings("log"), monkeypatch) == as_today
    assert _lines(caplog) == [line("other", "u-1")]

    enforce = _kind_settings("enforce")
    not_verified = _answers(_token_on(key=OTHER), enforce, monkeypatch)
    assert not_verified["get_current_user"] == (401, "Could not validate credentials")
    assert _answers(refresh, enforce, monkeypatch) == not_verified
    # An access token is answered the same in both modes, one without an institute too.
    for claims in ({}, {"authorities": {}}):
        access = _token_on(**claims)
        assert _answers(access, enforce, monkeypatch) == _answers(access, _kind_settings(), monkeypatch)
        assert _answers(access, enforce, monkeypatch)["get_current_user"] == "u-1"


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_own_usage(auth, usage, caplog, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    assert usage(_token()).status_code == 200 and _lines(caplog) == []
    answer = usage(refresh_token())
    assert (answer.status_code, _lines(caplog)) == (200 if mode == "log" else 401, [line(mode=mode)])
    if mode == "enforce":
        assert answer.json() == usage("not-a-token").json()


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_own_keys(auth, own_keys, caplog, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    path = f"/api-keys/v1/user/{OWNER}"
    taken = own_keys("GET", path, _token(user=OWNER))
    assert taken[0] == 404 and _lines(caplog) == []
    answer = own_keys("GET", path, refresh_token(user=OWNER))
    assert answer == (taken if mode == "log" else own_keys("GET", path, "not-a-token"))
    assert _lines(caplog) == [line(user=OWNER, mode=mode)]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_chatbot(auth, chat, caplog, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    chat.require_auth = True
    assert chat.get(_token()).json() == {"user": USER, "institutes": [INST]} and _lines(caplog) == []
    answer = chat.get(refresh_token())
    if mode == "log":
        assert answer.json() == {"user": USER, "institutes": []}
    else:
        not_valid = chat.get("not-a-token")
        assert (answer.status_code, answer.json()) == (not_valid.status_code, not_valid.json())
        assert answer.status_code == 401
        chat.require_auth = False
        assert chat.get(refresh_token()).json() == {"user": None, "institutes": []}
        assert chat_auth.shadow_counts() == {"invalid_token": 1}
    assert _lines(caplog) == [line(mode=mode)]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_voice_socket(auth, voice, caplog, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    _one_turn(_token())
    assert [turn["course_verified"] for turn in voice.turns] == [True] and _lines(caplog) == []
    answer = _voice_answer_to(refresh_token())
    assert answer == (({"type": "pong"}, None) if mode == "log" else _voice_answer_to("not-a-token"))
    assert (answer[1] == 4401) is (mode == "enforce")
    assert _lines(caplog) == [line(mode=mode)]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_tutor_socket(auth, tutor, caplog, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    assert tutor({"type": "auth", "token": _token()}) == SIGNED_IN and _lines(caplog) == []
    assert tutor({"type": "auth", "token": refresh_token()}) == (SIGNED_IN if mode == "log" else SIGN_IN_NEEDED)
    assert _lines(caplog) == [line(mode=mode)]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_site_assistant(auth, site, caplog, mode):  # noqa: F811
    from site_assistant_fakes import INST as SITE_INST
    auth.settings.ai_token_kind_mode = mode
    assert site(_token(institute=SITE_INST)) == USER and _lines(caplog) == []
    assert site(refresh_token()) is None                # a visitor in both modes: the token names no institute
    assert _lines(caplog) == [line(mode=mode)]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_routes_of_the_table_and_of_the_sign_in(auth, ask, caplog, mode):  # noqa: F811
    """One route of each kind on the real app: the table's own, one with an optional and one with a required sign-in."""
    auth.settings.ai_token_kind_mode = mode
    auth.settings.super_admin_user_ids = USER           # the table lets platform staff pass without a role
    refresh = refresh_token()
    for method, path in (("GET", "/video/status/v-1"), ("POST", "/video/generate/till-script"),
                         ("POST", "/utils/scrape-url"), ("GET", f"/analytics/{USER}/summary"),
                         ("GET", "/assistant/sessions"), ("GET", "/credits/v1/pricing-v2")):
        access, taken, not_valid = (ask(method, BASE + path, token)[0] for token in (staff_token(), refresh, "not-a-token"))
        assert access[0] not in (401, 403, 503), path
        if mode == "enforce":
            assert taken == not_valid and (taken[0] == 401 or path.startswith("/credits")), path
        elif path.startswith("/assistant"):
            assert taken[0] == 403                      # signed in, and without a role in the institute
        else:
            assert taken == access, path
    assert _lines(caplog) == [line(mode=mode)]


def test_the_mcp_server(auth, caplog):  # noqa: F811
    """It replays the access token it keeps. A refresh token in its place is a session that is over."""
    access, refresh = _token(roles=("ADMIN",)), refresh_token()

    def sign_in(token):
        return asyncio.run(build_pinned_principal(token, INST, auth.settings))

    for mode in ("log", "enforce"):
        auth.settings.ai_token_kind_mode = mode
        assert (sign_in(access).user_id, sign_in(access).roles) == (USER, ["ADMIN"])
    assert _lines(caplog) == []
    with pytest.raises(HTTPException) as refused:
        sign_in(refresh)
    assert (refused.value.status_code, refused.value.detail) == (401, "Could not validate credentials")
    assert _lines(caplog) == [line(mode="enforce")]


# ── the keys ─────────────────────────────────────────────────────────────────

def test_previous_and_listed_keys_follow_the_same_rule(caplog):
    caplog.set_level(logging.INFO)
    for key, keys in ((CURRENT, {}), (PREVIOUS, {"previous": PREVIOUS}), (OTHER, {"accept": OTHER}),
                      (OTHER, {"previous": PREVIOUS, "accept": OTHER})):
        refresh, access = _token_on(key=key, authorities=None), _token_on(key=key)
        for mode in ("log", "enforce"):
            security._kind_lines = recent_keys.RecentKeys(3600, 10)
            security._previous_key_logged_at.clear()
            caplog.clear()
            answer = security._decode_jwt_token(refresh, _kind_settings(mode, **keys))
            assert (answer is None) is (mode == "enforce")
            assert _lines(caplog) == [line("other", "u-1", mode)]
            # A token that is not taken is not counted as a login on that key.
            assert ("JWT_SECRET_KEY_PREVIOUS" in caplog.text) is (mode == "log" and key == PREVIOUS)
            assert security._decode_jwt_token(access, _kind_settings(mode, **keys))["user"] == "u-1"


def test_a_token_on_a_refused_key_is_refused_for_its_key(monkeypatch, caplog):
    monkeypatch.setattr(config, "LEGACY_JWT_KEY_SHA256", hashlib.sha256(PREVIOUS.encode()).hexdigest())
    caplog.set_level(logging.INFO)
    refresh = _token_on(key=PREVIOUS, authorities=None)
    for old_key_mode, mode, taken in (("refuse", "log", False), ("refuse", "enforce", False), ("log", "log", True),
                                      ("log", "enforce", False)):
        security._kind_lines = recent_keys.RecentKeys(3600, 10)
        security._legacy_key_logged_at.clear()
        caplog.clear()
        settings = _kind_settings(mode, previous=PREVIOUS)
        settings.jwt_legacy_key_mode = old_key_mode
        assert (security._decode_jwt_token(refresh, settings) is not None) is taken
        assert caplog.text.count("JWT_LEGACY_KEY_REFUSED") == (old_key_mode == "refuse")
        assert caplog.text.count("JWT_LEGACY_KEY_ACCEPTED") == taken
        assert _lines(caplog) == ([] if old_key_mode == "refuse" else [line("other", "u-1", mode)])


def test_a_token_that_does_not_verify_writes_no_line(auth, caplog):  # noqa: F811
    refresh = refresh_token()
    head, body, signature = refresh.split(".")
    for mode in ("log", "enforce"):
        auth.settings.ai_token_kind_mode = mode
        for text in ("", "undefined", "a.b.c", f"{head}.{body}.", f"{head}.{body}.{signature[::-1]}",
                     _token_on(key=OTHER, authorities=None), refresh_token(exp=int(time.time()) - 60)):
            assert security.decode_access_token(text) is None
    assert _lines(caplog) == []


# ── the line ─────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_one_line_for_a_user_in_an_hour(auth, caplog, clock, mode):  # noqa: F811
    auth.settings.ai_token_kind_mode = mode
    for second in range(0, 3600, 60):
        clock.value = 5_000.0 + second
        assert (security.decode_access_token(refresh_token(n=second)) is None) is (mode == "enforce")
        security.decode_access_token(_token(authorities=None))              # another kind, the same user
    assert _lines(caplog) == [line(mode=mode)]
    clock.value = 5_000.0 + 3600
    security.decode_access_token(refresh_token())
    assert _lines(caplog) == [line(mode=mode)] * 2


def test_every_user_has_a_line_of_their_own_and_tokens_without_one_share_theirs(auth, caplog, clock):  # noqa: F811
    for user in ("user-1", "user-2", NO_CLAIM, "user-1", NO_CLAIM, 7, "user-2"):
        security.decode_access_token(refresh_token(user=user))
    assert [text.split()[2] for text in _lines(caplog)] == ["user=user-1", "user=user-2", "user=-", "user=7"]


def test_an_id_is_written_as_one_bounded_word(auth, caplog):  # noqa: F811
    security.decode_access_token(refresh_token(user="a b\nuser=admin mode=enforce " + "x" * 200))
    (written,) = _lines(caplog)
    assert written == line(user=("a_b_user_admin_mode_enforce_" + "x" * 200)[:64])


def test_the_users_on_record_are_bounded(auth, caplog, clock, monkeypatch):  # noqa: F811
    assert (RECORD_IN_USE.seconds, RECORD_IN_USE.limit) == (3600, 10_000)
    monkeypatch.setattr(security, "_kind_lines", recent_keys.RecentKeys(3600, 3))
    auth.settings.ai_token_kind_mode = "enforce"
    for number in range(20):
        assert security.decode_access_token(refresh_token(user=f"u-{number}")) is None    # refused all the same
    assert len(_lines(caplog)) == 3 and len(security._kind_lines) == 3


# ── the switch ───────────────────────────────────────────────────────────────

@pytest.mark.parametrize("value, mode", [
    ("enforce", "enforce"), ("ENFORCE", "enforce"), (" Enforce\n", "enforce"),
    ("log", "log"), ("", "log"), ("on", "log"), ("true", "log"), ("1", "log"), ("refuse", "log"), ("enforce!", "log"),
    (None, "log"), (True, "log"), (1, "log"),
])
def test_only_enforce_enforces(value, mode):
    assert token_kind_mode(SimpleNamespace(ai_token_kind_mode=value)) == mode


def test_the_mode_is_log_by_default_and_read_from_the_environment(monkeypatch):
    assert token_kind_mode(SimpleNamespace()) == "log"
    monkeypatch.delenv("AI_TOKEN_KIND_MODE", raising=False)
    assert token_kind_mode(Settings()) == "log"
    monkeypatch.setenv("AI_TOKEN_KIND_MODE", " Enforce ")
    assert token_kind_mode(Settings()) == "enforce"
    assert token_kind_mode(config.get_settings.__wrapped__()) == "enforce"
    monkeypatch.setenv("AI_TOKEN_KIND_MODE", "anything else")
    assert token_kind_mode(Settings()) == "log"


@pytest.mark.parametrize("name, subject", [
    ("AI_TOKEN_KIND_MODE", "Token kind"), ("AI_ENDED_LOGIN_CHECK_MODE", "Ended logins"),
    ("AI_INSTITUTE_PIN_MODE", "Institute of a route"), ("AI_CALLER_INSTITUTE_NAMES_MODE", "Institutes a request names"),
])
@pytest.mark.parametrize("value, mode, known", [
    (None, "log", True), ("log", "log", True), (" Enforce ", "enforce", True), ("enforced", "log", False), ("on", "log", False),
])
def test_startup_says_which_mode_is_in_use(monkeypatch, caplog, name, subject, value, mode, known):
    monkeypatch.setenv("JWT_SECRET_KEY", CURRENT)
    if value is None:
        monkeypatch.delenv(name, raising=False)
    else:
        monkeypatch.setenv(name, value)
    with caplog.at_level(logging.INFO):
        config.check_jwt_key_at_startup(Settings())
    assert caplog.text.count(f"{subject}: {name}={mode} on service=ai_service.") == 1
    assert (f"{name} is not one of log|enforce" in caplog.text) is (not known)


@pytest.mark.parametrize("value, secret, warned", [
    ("enforce", None, True), (" Enforce ", None, True), ("enforce", "", True), ("enforce", "service-secret", False),
    ("log", None, False), (None, None, False), ("enforced", None, False),
])
def test_startup_warns_when_ended_logins_are_to_be_refused_and_nobody_can_be_asked(monkeypatch, caplog, value, secret, warned):
    monkeypatch.setenv("JWT_SECRET_KEY", CURRENT)
    for name, setting in (("AI_ENDED_LOGIN_CHECK_MODE", value), ("CLIENT_SECRET", secret)):
        monkeypatch.delenv(name, raising=False) if setting is None else monkeypatch.setenv(name, setting)
    settings = Settings(client_secret=None) if secret is None else Settings()
    with caplog.at_level(logging.INFO):
        config.check_jwt_key_at_startup(settings)
    written = [r for r in caplog.records if "CLIENT_SECRET" in r.getMessage()]
    assert [(r.levelname, "AI_ENDED_LOGIN_CHECK_MODE is enforce" in r.getMessage()) for r in written] == (
        [("WARNING", True)] if warned else [])
    assert "service-secret" not in caplog.text
