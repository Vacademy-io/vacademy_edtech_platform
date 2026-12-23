"""
A login that was ended (logout, password change, "log out everywhere") on the routes that
check a token themselves: the voice and tutor sockets, the learner chatbot, a user's own
keys and usage, and the site assistant. The routes of core/caller_rules.py are in
test_caller_rules_ended_login.py.

AI_ENDED_LOGIN_CHECK_MODE=log (the default) serves the request and writes
AI_ENDED_LOGIN_TOKEN; enforce answers like a token that is not valid. A login that cannot
be checked is served, and so is a token whose username no account has any more
(LOGIN_ACCOUNT_NOT_FOUND). A request without a token is not looked up: the switch does not
change its answer.

auth-service is a scripted stand-in behind httpx.MockTransport that answers a lookup as the
real one does; the tokens are real HS256 tokens made with the configured secret.
"""
from __future__ import annotations

import asyncio
import base64
import hashlib
import json
import logging
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import httpx
import jwt
import pytest
from fastapi import Depends, FastAPI
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from site_assistant_fakes import HOST, TAG, install  # noqa: E402
from site_assistant_fakes import INST as SITE_INST  # noqa: E402
from test_course_knowledge_voice import INST, SESSION, USER, _one_turn, socket_env  # noqa: E402,F401

from app import config  # noqa: E402
from app.app_factory import create_app  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.core import account_match, chat_auth, recent_keys, security  # noqa: E402
from app.db import db_dependency  # noqa: E402
from app.routers import api_keys, chat_agent, token_usage, tutor_ws, voice_agent  # noqa: E402
from app.services.tutor.demo import mint_guest_token  # noqa: E402
from app.site_assistant.router import router as site_assistant_router  # noqa: E402

AUTH_USER_PATH = "/auth-service/v1/internal/user"
USERNAME = "asha"
# What auth-service is asked for this username: the form that names no institute.
ASKED_FOR = f"null@{USERNAME}"
ISSUED_AT = int(time.time()) - 600
MARKER = "AI_ENDED_LOGIN_TOKEN"
NO_ACCOUNT = "LOGIN_ACCOUNT_NOT_FOUND"
NO_CLAIM = object()
ENDED_LOGINS_IN_USE = security._ended_logins        # the record the module makes; every test has its own
LINE_RECORDS = ("_ended_lines", "_no_account_lines", "_unchecked_lines")


def _token(user=USER, username=USERNAME, institute=INST, roles=("STUDENT",), **extra):
    """A token as auth-service issues it. A claim given as NO_CLAIM is left out."""
    secret = get_settings().jwt_secret_key
    secret += "=" * (-len(secret) % 4)
    claims = {"sub": username, "user": user, "authorities": {institute: {"roles": list(roles), "permissions": []}},
              "iat": ISSUED_AT, "exp": ISSUED_AT + 86400, **extra}
    return jwt.encode({name: value for name, value in claims.items() if value is not NO_CLAIM},
                      base64.b64decode(secret), algorithm="HS256")


def _logged_out(token):
    return {"endedLogins": [security._login_key(token)]}


def _older_logins_ended(token):
    """A password change or "log out everywhere" a minute after the token was made."""
    return {"loginsValidAfter": (ISSUED_AT + 60) * 1000, "keptLogin": hashlib.sha256(b"another login").hexdigest()}


ENDED = [_logged_out, _older_logins_ended]


class AuthService:
    """
    Scripted auth-service. It answers a user lookup as AuthInternalController and
    GlobalExceptionHandler do: `userName` is trimmed and cut at its first '@' into an
    institute and a username. A username nobody has, and a name without an institute part,
    is answered 511, a member who is switched off in the named institute 403. "null" is the
    name of no institute, so nobody is switched off there. `authorities` lists the names in
    `held` for the named institute, in upper case: the roles the account holds there now and
    their permissions. `fault`, when set, is what every lookup gets instead: a Response, or an
    httpx error to raise.
    """

    def __init__(self, settings):
        self.settings = settings
        self.accounts = {}
        self.add(USERNAME, USER)
        self.switched_off = set()       # (institute, username)
        self.held = {}                  # (institute, username) -> names of roles and permissions
        self.fault = None
        self.requests = []

    def add(self, username, user_id, **fields):
        self.accounts[username] = {"username": username, "userId": user_id, "roles": ["STUDENT"], **fields}

    def __call__(self, request):
        self.requests.append(request)
        if isinstance(self.fault, Exception):
            raise self.fault
        if self.fault is not None:
            return httpx.Response(self.fault.status_code, content=self.fault.content, headers=self.fault.headers)
        institute, at, username = request.url.params["userName"].strip().partition("@")
        if not at:
            institute, username = None, institute
        if username not in self.accounts:
            return self._error(511, "could not found user..!!")
        if institute is None:
            return self._error(511, "User or Institute cannot be null")
        if (institute, username) in self.switched_off:
            return self._error(403, "access to this institute has been disabled for this user")
        held = [name.upper() for name in self.held.get((institute, username), ())]
        return httpx.Response(200, json={"authorities": held, **self.accounts[username]})

    @staticmethod
    def _error(status, message):
        return httpx.Response(status, json={"url": f"http://auth-service.test{AUTH_USER_PATH}", "ex": message,
                                            "responseCode": str(status), "date": "2026-01-01T00:00:00.000+00:00"})

    @property
    def lookups(self):
        """The userName of each user lookup; nothing else is ever asked."""
        assert all(r.method == "GET" and r.url.path == AUTH_USER_PATH for r in self.requests), \
            [f"{r.method} {r.url}" for r in self.requests]
        return [r.url.params["userName"] for r in self.requests]

    def end(self, token, how=_logged_out, mode="log"):
        """The login behind the token is ended, and AI_ENDED_LOGIN_CHECK_MODE is `mode`."""
        self.accounts[USERNAME].update(how(token))
        self.settings.ai_ended_login_check_mode = mode


def no_line_written_yet(monkeypatch):
    """Every line of the login check is due, with the intervals and the limits the module gives them."""
    for name in LINE_RECORDS:
        in_use = getattr(security, name)
        monkeypatch.setattr(security, name, recent_keys.RecentKeys(in_use.seconds, in_use.limit))


@pytest.fixture
def auth(monkeypatch, caplog):
    real = get_settings()
    service = AuthService(SimpleNamespace(
        jwt_secret_key=real.jwt_secret_key, jwt_algorithm=real.jwt_algorithm, super_admin_user_ids="",
        client_secret="service-secret", client_name="ai_service", auth_service_base_url="http://auth-service.test",
        api_base_path="/ai-service", ai_ended_login_check_mode="log"))
    real_client = httpx.AsyncClient

    def client(**kwargs):
        kwargs.setdefault("transport", httpx.MockTransport(service))
        return real_client(**kwargs)

    monkeypatch.setattr(httpx, "AsyncClient", client)
    monkeypatch.setattr(security, "get_settings", lambda: service.settings)
    # Nothing is on record from another test.
    monkeypatch.setattr(security, "_ended_logins",
                        recent_keys.RecentKeys(security.ENDED_LOGIN_KEPT_S, security.ENDED_LOGINS_KEPT))
    no_line_written_yet(monkeypatch)
    monkeypatch.setattr(account_match, "_failed_line_at", {})
    monkeypatch.delenv(account_match.MODE_ENV, raising=False)
    caplog.set_level(logging.INFO)
    return service


@pytest.fixture
def clock(monkeypatch):
    """The clock of what is on record, moved by the test."""
    now = SimpleNamespace(value=5_000.0)
    monkeypatch.setattr(recent_keys, "_now", lambda: now.value)
    return now


def _refused(token, route="token_usage"):
    return asyncio.run(security.ended_login_refused(token, security.decode_access_token(token), route))


def _marker_lines(caplog):
    return [r.getMessage() for r in caplog.records if MARKER in r.getMessage()]


def _unchecked_lines(caplog):
    return [r for r in caplog.records if "could not be checked" in r.getMessage()]


def _no_account_lines(caplog):
    return [r.getMessage() for r in caplog.records if NO_ACCOUNT in r.getMessage()]


# ── the check ────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_live_login_is_served(auth, caplog, mode):
    auth.settings.ai_ended_login_check_mode = mode
    assert _refused(_token()) is False
    assert auth.lookups == [ASKED_FOR]
    assert not _marker_lines(caplog) and not _unchecked_lines(caplog)


@pytest.mark.parametrize("how", ENDED)
def test_an_ended_login_is_refused_under_enforce(auth, caplog, how):
    token = _token()
    auth.end(token, how, mode="enforce")
    assert _refused(token) is True
    assert len(auth.lookups) == 1 and not _marker_lines(caplog)


@pytest.mark.parametrize("how", ENDED)
def test_an_ended_login_is_served_and_written_once_under_log(auth, caplog, how):
    token = _token()
    auth.end(token, how)
    assert _refused(token, route="voice_socket") is False
    # The route and the user id, and nothing else about the person or the token.
    assert _marker_lines(caplog) == [f"{MARKER} route=voice_socket user={USER}"]
    assert [r.levelname for r in caplog.records if MARKER in r.getMessage()] == ["WARNING"]


@pytest.mark.parametrize("value", ["", None, "off", "refuse", "enforced", "log,enforce"])
def test_a_value_that_is_not_enforce_serves_the_ended_login(auth, caplog, value):
    token = _token()
    auth.end(token, mode=value)
    assert _refused(token) is False
    assert _marker_lines(caplog) == [f"{MARKER} route=token_usage user={USER}"]


def test_a_token_that_names_its_login_ends_with_that_login(auth):
    token = _token(sid="s0123456789abcde")
    auth.accounts[USERNAME]["endedLogins"] = ["s0123456789abcde"]
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is True
    assert _refused(_token(sid="sfedcba987654321")) is False


def test_the_login_that_was_kept_is_served(auth, caplog):
    token = _token()
    auth.accounts[USERNAME].update(loginsValidAfter=(ISSUED_AT + 60) * 1000,
                                   keptLogin=hashlib.sha256(token.encode("utf-8")).hexdigest())
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is False
    assert not _marker_lines(caplog)


# ── who auth-service is asked about ──────────────────────────────────────────

@pytest.mark.parametrize("authorities", [
    {INST: {"roles": ["STUDENT"]}}, {"inst-2": {}, INST: {}}, {}, None, [], NO_CLAIM,
], ids=["one institute", "two institutes", "empty", "null", "a list", "no claim"])
def test_the_account_is_looked_up_the_same_way_for_every_token(auth, caplog, authorities):
    token = _token(authorities=authorities)
    auth.end(token)
    assert _refused(token) is False
    assert _marker_lines(caplog) == [f"{MARKER} route=token_usage user={USER}"]
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is True
    assert auth.lookups == [ASKED_FOR]
    assert not _unchecked_lines(caplog)


def test_a_username_with_an_at_sign_is_looked_up_whole(auth):
    auth.add("asha@example.com", USER)
    auth.add("example.com", "user-2")
    token = _token(username="asha@example.com")
    auth.accounts["asha@example.com"].update(_logged_out(token))
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is True
    assert auth.lookups == ["null@asha@example.com"]


def test_the_username_is_sent_as_the_java_services_clean_it(auth):
    token = _token(username=" as\u200bha\u00a0")
    auth.end(token, mode="enforce")
    assert _refused(token) is True
    assert auth.lookups == [ASKED_FOR]


@pytest.mark.parametrize("ended", [False, True])
def test_a_member_switched_off_in_the_tokens_institute_is_looked_up_all_the_same(auth, caplog, ended):
    token = _token()
    auth.switched_off.add((INST, USERNAME))
    auth.settings.ai_ended_login_check_mode = "enforce"
    if ended:
        auth.end(token, mode="enforce")
    assert _refused(token) is ended
    assert auth.lookups == [ASKED_FOR] and not _unchecked_lines(caplog)


def test_nothing_is_asked_without_a_username_a_login_or_a_service_secret(auth, caplog):
    token = _token()
    auth.end(token, mode="enforce")

    def asked_about(claims):
        return asyncio.run(security.ended_login_refused(token, claims, "token_usage"))

    claims = security.decode_access_token(token)
    for nameless in ({**claims, "sub": None}, {**claims, "sub": ""}, {**claims, "sub": " \u200b"}, {**claims, "sub": 7},
                     {"user": USER, "iat": ISSUED_AT}):
        assert asked_about(nameless) is False
    # The token of a guest lesson: nobody signed in for it.
    assert asked_about({**claims, "demo": "ts"}) is False
    auth.settings.client_secret = None
    assert asked_about(claims) is False
    assert auth.lookups == []
    assert not _unchecked_lines(caplog) and not _marker_lines(caplog)
    auth.settings.client_secret = "service-secret"
    assert asked_about(claims) is True


def test_the_lookup_is_sent_like_the_one_of_get_current_user(auth):
    token = _token()
    user = asyncio.run(security._verify_and_fetch_user(f"Bearer {token}", INST, auth.settings))
    assert user is not None and user.user_id == USER
    assert _refused(token) is False
    by_chain, by_check = auth.requests
    assert auth.lookups == [f"{INST}@{USERNAME}", ASKED_FOR]
    assert (by_check.method, by_check.url.copy_with(query=None)) == (by_chain.method, by_chain.url.copy_with(query=None))
    assert by_check.url.params["serviceName"] == by_chain.url.params["serviceName"] == "ai_service"
    assert by_check.headers["clientName"] == by_chain.headers["clientName"] == "ai_service"
    assert by_check.headers["Signature"] == by_chain.headers["Signature"] == "service-secret"
    assert by_check.extensions["timeout"] == by_chain.extensions["timeout"] == {
        "connect": 5.0, "read": 5.0, "write": 5.0, "pool": 5.0}
    # One rule: what ends a login for get_current_user ends it here.
    auth.end(token, mode="enforce")
    assert asyncio.run(security._verify_and_fetch_user(f"Bearer {token}", INST, auth.settings)) is None
    assert _refused(token) is True


def test_the_tls_settings_of_the_lookups_are_made_once(auth, monkeypatch):
    made = []
    real = httpx.create_ssl_context
    monkeypatch.setattr(httpx, "create_ssl_context", lambda *a, **k: made.append(1) or real(*a, **k))
    security._tls_settings.cache_clear()
    for _ in range(3):
        assert _refused(_token()) is False
    assert asyncio.run(security._verify_and_fetch_user(f"Bearer {_token()}", INST, auth.settings)).user_id == USER
    assert len(auth.lookups) == 4 and made == [1]


@pytest.fixture(scope="module")
def whole_app():
    return create_app()


def test_the_username_of_a_lookup_is_in_no_line_of_any_logger(whole_app, auth, caplog, monkeypatch):
    """Requests through the real app with every line from INFO on written, those of httpx too."""
    for module in (chat_auth, chat_agent):
        monkeypatch.setattr(module, "require_auth_enabled", lambda: True)
    monkeypatch.setattr(whole_app, "dependency_overrides", {get_settings: lambda: auth.settings})
    auth.add("asha.rao@example.com", USER)
    headers = {"Authorization": f"Bearer {_token(username='asha.rao@example.com')}", "clientId": INST}
    client = TestClient(whole_app)
    caplog.clear()
    assert logging.getLogger().getEffectiveLevel() == logging.getLogger("httpx").getEffectiveLevel() == logging.INFO
    # The learner chatbot, which reads the token itself, and a route that asks who the caller is.
    assert client.get("/ai-service/chat-agent/whoami?page=2", headers=headers).json()["user_id"] == USER
    assert client.get("/ai-service/auth-test/me", headers=headers).status_code == 200
    assert auth.lookups == ["null@asha.rao@example.com", f"{INST}@asha.rao@example.com"]
    of_a_lookup = f'HTTP Request: GET http://auth-service.test{AUTH_USER_PATH} "HTTP/1.1 200 OK"'
    assert caplog.messages.count(of_a_lookup) == 2
    assert not [message for message in caplog.messages if "asha" in message or "rao" in message]
    # Every other line of httpx is written as it is: of the test's own client, and of auth-service elsewhere.
    assert 'HTTP Request: GET http://testserver/ai-service/chat-agent/whoami?page=2 "HTTP/1.1 200 OK"' in caplog.messages
    with httpx.Client(transport=httpx.MockTransport(lambda request: httpx.Response(200))) as other:
        for address in ("/auth-service/v1/internal/users?page=2", "/auth-service/v1/internal/user/roles?page=2"):
            other.get("http://auth-service.test" + address)
            assert caplog.messages[-1] == f'HTTP Request: GET http://auth-service.test{address} "HTTP/1.1 200 OK"'


# ── a login that cannot be checked ───────────────────────────────────────────

@pytest.mark.parametrize("fault", [
    httpx.ReadTimeout("timed out"),
    httpx.ConnectError("no route"),
    httpx.Response(503, text="unavailable"),
    httpx.Response(511, json={"ex": "User or Institute cannot be null"}),
    httpx.Response(403, json={"ex": "access to this institute has been disabled for this user"}),
    httpx.Response(200, text="<html>not the user</html>"),
    httpx.Response(200, json=["not", "a", "user"]),
], ids=["timeout", "unreachable", "503", "511", "403", "not-json", "not-a-user"])
@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_login_that_cannot_be_checked_is_served(auth, caplog, fault, mode):
    auth.fault = fault
    auth.settings.ai_ended_login_check_mode = mode
    assert _refused(_token()) is False
    assert len(auth.lookups) == 1
    # Written once, as a warning, with the user id and the route only.
    lines = _unchecked_lines(caplog)
    assert [r.levelname for r in lines] == ["WARNING"]
    assert lines[0].getMessage().startswith(f"Login of user {USER} could not be checked on token_usage (")
    assert USERNAME not in lines[0].getMessage()
    assert not _marker_lines(caplog) and not _no_account_lines(caplog)


def test_a_login_that_could_not_be_checked_is_written_once_per_route_and_minute(auth, caplog, clock):
    """Every request is served and asks auth-service; the line names the first user of its minute."""
    auth.fault = httpx.ConnectError("no route")
    auth.add("ravi", "user-2")
    tokens = [_token(), _token(user="user-2", username="ravi")]
    for second in (0, 30, 59):
        clock.value = 5_000.0 + second
        for route in ("token_usage", "chat_agent"):
            for token in tokens:
                assert _refused(token, route) is False
    first = [f"Login of user {USER} could not be checked on {route} (ConnectError); counted as live"
             for route in ("token_usage", "chat_agent")]
    assert [r.getMessage() for r in _unchecked_lines(caplog)] == first
    clock.value = 5_060.0
    assert _refused(tokens[1], "chat_agent") is False
    assert [r.getMessage() for r in _unchecked_lines(caplog)] == first + [
        "Login of user user-2 could not be checked on chat_agent (ConnectError); counted as live"]
    assert len(auth.lookups) == 13


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_token_whose_username_no_account_has_is_served_and_written_once_an_hour(auth, caplog, clock, mode):
    token = _token(username="asha.before")
    auth.settings.ai_ended_login_check_mode = mode
    line = f"{NO_ACCOUNT} user={USER} route=/video/status/* mode={mode}"
    for second in (0, 1, 3599):
        clock.value = 5_000.0 + second
        for route in ("/video/status/*", "token_usage"):
            assert _refused(token, route) is False
    assert _no_account_lines(caplog) == [line]
    assert [r.levelname for r in caplog.records if NO_ACCOUNT in r.getMessage()] == ["WARNING"]
    clock.value = 5_000.0 + 3600
    assert _refused(token, "/video/status/*") is False
    assert _no_account_lines(caplog) == [line] * 2
    # Another user has a line of their own.
    assert _refused(_token(user="user-2", username="ravi.before"), "chat_agent") is False
    assert _no_account_lines(caplog)[2:] == [f"{NO_ACCOUNT} user=user-2 route=chat_agent mode={mode}"]
    # It is an answer about the account: nothing is left open, and no login is known to be ended.
    assert auth.lookups == ["null@asha.before"] * 7 + ["null@ravi.before"]
    assert not _unchecked_lines(caplog) and not _marker_lines(caplog) and len(security._ended_logins) == 0


@pytest.mark.parametrize("match_mode", [None, "log"])
def test_an_answer_about_another_account_is_not_used(auth, caplog, monkeypatch, match_mode):
    """The username has passed to another account while the token is still alive."""
    if match_mode:
        monkeypatch.setenv(account_match.MODE_ENV, match_mode)
    token = _token()
    auth.add(USERNAME, "user-2", **_logged_out(token))
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is False
    assert [r.getMessage() for r in _unchecked_lines(caplog)] == [
        f"Login of user {USER} could not be checked on token_usage (auth-service answered for another account); "
        "counted as live"]
    # That line says it all: nobody was refused, so nothing says so.
    assert not [r for r in caplog.records if r.getMessage().startswith("ACCOUNT_MATCH_FAILED")]
    assert not _marker_lines(caplog)
    # The same answer for the token's own account ends the login.
    auth.add(USERNAME, USER, **_logged_out(token))
    assert _refused(token) is True


@pytest.mark.parametrize("found_id, claimed_id", [(None, USER), (None, NO_CLAIM), (42, NO_CLAIM), (["user-1"], NO_CLAIM)])
def test_an_answer_without_a_user_id_is_not_used(auth, caplog, found_id, claimed_id):
    token = _token(user=claimed_id)
    auth.add(USERNAME, found_id, **_logged_out(token))
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is False
    assert [r.getMessage() for r in _unchecked_lines(caplog)] == [
        f"Login of user {USER if claimed_id is USER else '-'} could not be checked on token_usage "
        "(auth-service answered without a user id); counted as live"]
    auth.add(USERNAME, USER, **_logged_out(token))
    assert _refused(token) is True


# ── what is remembered: an ended login, for a minute ─────────────────────────

@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_an_ended_login_is_asked_about_once_in_a_minute(auth, caplog, clock, mode):
    token = _token()
    auth.end(token, mode=mode)
    for second in range(60):
        clock.value = 5_000.0 + second
        assert _refused(token) is (mode == "enforce")
    assert auth.lookups == [ASKED_FOR]
    # In log mode it has one line, and a refusal is noted when auth-service gave it.
    assert len(_marker_lines(caplog)) == (1 if mode == "log" else 0)
    assert [r.getMessage() for r in caplog.records if r.getMessage().startswith("Login was ended")] == (
        [] if mode == "log" else [f"Login was ended before its token ran out (route=token_usage user={USER})"])
    # A minute after it was asked about, however often it came since, it is asked about again.
    clock.value = 5_060.0
    assert _refused(token) is (mode == "enforce")
    assert auth.lookups == [ASKED_FOR] * 2


def test_a_live_login_is_asked_about_every_time(auth, clock):
    token = _token()
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert [_refused(token) for _ in range(3)] == [False] * 3
    auth.end(token, mode="enforce")
    assert _refused(token) is True                       # ended a moment later: refused at once
    assert len(auth.lookups) == 4


def test_a_login_that_could_not_be_checked_is_not_remembered(auth, clock):
    token = _token()
    auth.end(token, mode="enforce")
    auth.fault = httpx.ReadTimeout("timed out")
    assert _refused(token) is False
    assert len(security._ended_logins) == 0
    auth.fault = None
    assert _refused(token) is True
    assert len(auth.lookups) == 2


def test_an_ended_login_says_nothing_about_another_login_of_the_same_person(auth, clock):
    ended, live = _token(sid="s0123456789abcde"), _token(sid="sfedcba987654321")
    auth.accounts[USERNAME]["endedLogins"] = ["s0123456789abcde"]
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert [_refused(ended), _refused(live), _refused(ended), _refused(live)] == [True, False, True, False]
    assert len(auth.lookups) == 3


def test_what_is_remembered_is_a_hash_and_is_bounded(auth, clock, monkeypatch):
    monkeypatch.setattr(security, "_ended_logins", recent_keys.RecentKeys(60, 2))
    tokens = [_token(sid=f"s00000000000000{n}") for n in range(4)]
    auth.accounts[USERNAME]["endedLogins"] = [f"s00000000000000{n}" for n in range(4)]
    auth.settings.ai_ended_login_check_mode = "enforce"
    for token in tokens * 2:
        assert _refused(token) is True                   # refused whether there was room for it or not
    # The first two are remembered; the others are asked about each time.
    assert len(auth.lookups) == 4 + 2
    assert set(security._ended_logins._since) == {hashlib.sha256(t.encode()).hexdigest() for t in tokens[:2]}


def test_no_more_than_ten_thousand_ended_logins_are_remembered(auth, clock):
    assert (ENDED_LOGINS_IN_USE.seconds, ENDED_LOGINS_IN_USE.limit) == (60.0, 10_000)
    for number in range(10_000):
        security._ended_logins.put(f"login {number}")
    token = _token()
    auth.end(token, mode="enforce")
    assert [_refused(token) for _ in range(3)] == [True] * 3        # refused, and asked about each time
    assert len(auth.lookups) == 3 and len(security._ended_logins) == 10_000
    clock.value += 60                                               # there is room again
    assert [_refused(token) for _ in range(3)] == [True] * 3
    assert len(auth.lookups) == 4 and len(security._ended_logins) == 1


def test_the_sign_in_that_asks_who_the_caller_is_remembers_an_ended_login_too(auth, clock, monkeypatch):
    token = _token()
    auth.end(token, mode="enforce")
    assert asyncio.run(security._verify_and_fetch_user(f"Bearer {token}", INST, auth.settings)) is None
    assert _refused(token) is True
    assert auth.lookups == [f"{INST}@{USERNAME}"]
    # It asks for itself all the same.
    assert asyncio.run(security._verify_and_fetch_user(f"Bearer {token}", INST, auth.settings)) is None
    assert len(auth.lookups) == 2

    # Another account's answer is no verdict, also where the sign-in itself uses it.
    monkeypatch.setenv(account_match.MODE_ENV, "log")
    other = _token(sid="s0123456789abcde")
    auth.add(USERNAME, "user-2", endedLogins=["s0123456789abcde"])
    assert asyncio.run(security._verify_and_fetch_user(f"Bearer {other}", INST, auth.settings)) is None
    assert security._fingerprint(other) not in security._ended_logins


# ── how often an ended login is written ──────────────────────────────────────

def test_an_ended_login_is_written_once_per_user_route_and_hour(auth, caplog, clock):
    auth.add("ravi", "user-2")
    tokens = [_token(), _token(user="user-2", username="ravi"), _token(sid="s0123456789abcde")]
    auth.accounts[USERNAME]["endedLogins"] = [security._login_key(tokens[0]), "s0123456789abcde"]
    auth.accounts["ravi"].update(_logged_out(tokens[1]))
    expected = [f"{MARKER} route={route} user={user}" for route in ("/video/status/*", "voice_socket")
                for user in (USER, "user-2")]
    for second in range(0, 3600, 599):
        clock.value = 5_000.0 + second
        for route in ("/video/status/*", "voice_socket"):
            for token in tokens:                                    # the last one is another login of the first user
                assert _refused(token, route) is False
    assert _marker_lines(caplog) == expected
    clock.value = 5_000.0 + 3600
    assert _refused(tokens[2], "/video/status/*") is False
    assert _marker_lines(caplog) == expected + expected[:1]


def test_what_is_kept_for_the_lines_is_bounded(auth, caplog, monkeypatch):
    assert {name: (getattr(security, name).seconds, getattr(security, name).limit) for name in LINE_RECORDS} == {
        "_ended_lines": (3600.0, 10_000), "_no_account_lines": (3600.0, 10_000), "_unchecked_lines": (60.0, 10_000)}
    for name in LINE_RECORDS:
        monkeypatch.setattr(security, name, recent_keys.RecentKeys(3600, 2))
    for number in range(4):
        auth.fault = None
        token = _token(user=f"id-{number}", username=f"user{number}")
        assert _refused(token) is False                             # no account has the name yet
        auth.add(f"user{number}", f"id-{number}", **_logged_out(token))
        assert _refused(token) is False                             # an ended login
        auth.fault = httpx.ConnectError("no route")
        assert _refused(_token(user=f"id-{number}"), route=f"route-{number}") is False
    # Everybody is served; who comes while a record is full has no line.
    assert _no_account_lines(caplog) == [f"{NO_ACCOUNT} user=id-{n} route=token_usage mode=log" for n in (0, 1)]
    assert _marker_lines(caplog) == [f"{MARKER} route=token_usage user=id-{n}" for n in (0, 1)]
    assert len(_unchecked_lines(caplog)) == 2
    assert [len(getattr(security, name)) for name in LINE_RECORDS] == [2, 2, 2]


# ── the switch ───────────────────────────────────────────────────────────────

@pytest.mark.parametrize("raw,expected", [
    ("enforce", "enforce"), (" Enforce ", "enforce"), ("ENFORCE", "enforce"),
    ("log", "log"), ("", "log"), (None, "log"), ("off", "log"), ("refuse", "log"), ("true", "log"),
])
def test_only_enforce_reads_as_enforce(raw, expected):
    assert config.ended_login_check_mode(SimpleNamespace(ai_ended_login_check_mode=raw)) == expected
    assert config.ended_login_check_mode(SimpleNamespace()) == "log"


def test_the_switch_defaults_to_log_and_follows_the_environment(monkeypatch):
    monkeypatch.delenv("AI_ENDED_LOGIN_CHECK_MODE", raising=False)
    assert config.ended_login_check_mode(config.Settings()) == "log"
    monkeypatch.setenv("AI_ENDED_LOGIN_CHECK_MODE", " Enforce ")
    assert config.ended_login_check_mode(config.Settings()) == "enforce"
    monkeypatch.setenv("AI_ENDED_LOGIN_CHECK_MODE", "something else")
    assert config.ended_login_check_mode(config.Settings()) == "log"


# ── a user's own usage and keys (HTTP routes) ────────────────────────────────

class _NoUsage:
    def __init__(self, db):
        pass

    def get_user_usage(self, *a, **k):
        return []


@pytest.fixture
def usage(monkeypatch, auth):
    monkeypatch.setattr(token_usage, "TokenUsageService", _NoUsage)
    app = FastAPI()
    app.include_router(token_usage.router)
    app.dependency_overrides[db_dependency] = lambda: None
    client = TestClient(app)
    return lambda token=None: client.get(
        f"/token-usage/v1/user/{USER}", headers={"Authorization": f"Bearer {token}"} if token else {})


def test_own_usage_answers_an_ended_login_like_a_token_that_is_not_valid(usage, auth, caplog):
    token = _token()
    assert usage(token).status_code == 200                      # a live login
    auth.end(token, mode="enforce")
    refused, not_valid = usage(token), usage("not-a-token")
    assert (refused.status_code, refused.json()) == (not_valid.status_code, not_valid.json()) == (
        401, {"detail": "Authentication required."})
    assert auth.lookups == [ASKED_FOR] * 2 and not _marker_lines(caplog)  # one per request with a valid token


def test_own_usage_serves_an_ended_login_under_log_and_writes_it(usage, auth, caplog):
    token = _token()
    auth.end(token, _older_logins_ended)
    assert usage(token).status_code == 200
    assert _marker_lines(caplog) == [f"{MARKER} route=token_usage user={USER}"]


@pytest.mark.parametrize("sid", [NO_CLAIM, "s0123456789abcde"], ids=["by its text", "by its claim"])
def test_a_logged_out_login_is_ended_in_every_spelling_of_its_token(usage, auth, caplog, monkeypatch, sid):
    """
    "=" after a token is a spelling of it that verifies (test_token_text.py). While
    AI_TOKEN_TEXT_MODE is log it is a valid token, of the same login as the text it was issued as.
    """
    token, another = _token(sid=sid), _token(iat=ISSUED_AT + 1)

    def signed_in(text):
        return asyncio.run(security._verify_and_fetch_user(f"Bearer {text}", INST, auth.settings))

    for text in (token, token + "="):
        assert usage(text).status_code == 200 and signed_in(text).user_id == USER       # a live login
    auth.end(token)
    for text in (token, token + "="):
        security._ended_logins = recent_keys.RecentKeys(60, 100)        # auth-service is asked again
        no_line_written_yet(monkeypatch)
        caplog.clear()
        assert usage(text).status_code == 200
        assert _marker_lines(caplog) == [f"{MARKER} route=token_usage user={USER}"]
        assert signed_in(text) is None
    auth.settings.ai_ended_login_check_mode = "enforce"
    for text in (token, token + "="):
        security._ended_logins = recent_keys.RecentKeys(60, 100)        # auth-service is asked again
        assert usage(text).status_code == 401 and signed_in(text) is None
    for text in (another, another + "="):
        assert usage(text).status_code == 200 and signed_in(text).user_id == USER


def test_own_usage_is_served_when_the_login_cannot_be_checked(usage, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.fault = httpx.ReadTimeout("timed out")
    assert usage(_token()).status_code == 200
    assert len(_unchecked_lines(caplog)) == 1


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_own_usage_is_served_when_no_account_has_the_username_any_more(usage, auth, caplog, mode):
    auth.settings.ai_ended_login_check_mode = mode
    assert [usage(_token(username="asha.before")).status_code for _ in range(2)] == [200, 200]
    assert _no_account_lines(caplog) == [f"{NO_ACCOUNT} user={USER} route=token_usage mode={mode}"]
    assert not _unchecked_lines(caplog) and not _marker_lines(caplog)


def test_own_usage_without_a_token_is_refused_and_asks_nothing(usage, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert usage().status_code == 401
    assert usage("not-a-token").status_code == 401
    assert auth.lookups == []


OWNER = "7d1f3a52-0c4e-4b6a-9d28-5e6f7a8b9c0d"
OWN_KEYS = [
    ("GET", f"/api-keys/v1/user/{OWNER}"), ("POST", f"/api-keys/v1/user/{OWNER}"), ("PUT", f"/api-keys/v1/user/{OWNER}"),
    ("DELETE", f"/api-keys/v1/user/{OWNER}"), ("DELETE", f"/api-keys/v1/user/{OWNER}/delete"),
]


@pytest.fixture
def own_keys(monkeypatch, auth):
    """The routes of a user's own keys, for a user who has none: a caller they take is told so (404), or saves them."""
    auth.add(USERNAME, OWNER)
    saved = SimpleNamespace(to_dict=lambda: {
        "id": "k-1", "user_id": OWNER, "has_openai_key": True, "has_gemini_key": False, "is_active": True,
        "created_at": "2026-01-01", "updated_at": "2026-01-01"})
    monkeypatch.setattr(api_keys, "AiApiKeysRepository", lambda db: SimpleNamespace(
        get_keys_for_user=lambda *a: None, create_or_update_user_keys=lambda **k: saved,
        delete_user_keys=lambda *a, **k: False))
    no_row = SimpleNamespace(filter=lambda *a: SimpleNamespace(first=lambda: None))
    app = FastAPI()
    app.include_router(api_keys.router)
    app.dependency_overrides[db_dependency] = lambda: SimpleNamespace(query=lambda *a: no_row, commit=lambda: None)
    client = TestClient(app)

    def answer(method, path, token=None):
        response = client.request(method, path, json={"openai_key": "k"} if method in ("POST", "PUT") else None,
                                  headers={"Authorization": f"Bearer {token}"} if token else {})
        return response.status_code, response.json().get("detail")

    return answer


@pytest.mark.parametrize("method, path", OWN_KEYS)
def test_own_keys_follow_the_same_rule(own_keys, auth, caplog, method, path):
    token = _token(user=OWNER)
    taken = own_keys(method, path, token)                                    # a live login
    assert taken == ((200, None) if method == "POST" else (404, "No keys found for this user"))
    auth.end(token)
    assert own_keys(method, path, token) == taken                            # log: the same answer
    assert _marker_lines(caplog) == [f"{MARKER} route=user_api_keys user={OWNER}"]
    auth.settings.ai_ended_login_check_mode = "enforce"
    for not_signed_in in (token, "not-a-token", None):
        assert own_keys(method, path, not_signed_in) == (401, "Authentication required.")
    # Another person's own keys stay theirs, and a login that cannot be checked is served.
    assert own_keys(method, path, _token(user="user-2")) == (403, "You can only manage your own API keys.")
    auth.fault = httpx.ConnectError("no route")
    assert own_keys(method, path, _token(user=OWNER, sid="sfedcba987654321")) == taken


# ── the learner chatbot (HTTP dependency) ────────────────────────────────────

@pytest.fixture
def chat(monkeypatch, auth):
    state = SimpleNamespace(require_auth=False)
    monkeypatch.setattr(chat_auth, "require_auth_enabled", lambda: state.require_auth)
    monkeypatch.setattr(chat_auth, "_counts", chat_auth.Counter())
    monkeypatch.setattr(chat_auth, "_by_route", chat_auth.Counter())
    app = FastAPI()

    @app.get("/chat-agent/session/{session_id}/stream")
    def stream(session_id: str, caller: chat_auth.ChatCaller = Depends(chat_auth.get_chat_caller)):
        return {"user": caller.user_id, "institutes": sorted(caller.institute_ids)}

    client = TestClient(app)
    state.get = lambda token=None: client.get(
        "/chat-agent/session/abc/stream", headers={"Authorization": f"Bearer {token}"} if token else {})
    return state


def test_chatbot_knows_a_live_login_and_asks_once_per_request(chat, auth):
    token = _token()
    assert chat.get(token).json() == {"user": USER, "institutes": [INST]}
    assert chat.get(token).json() == {"user": USER, "institutes": [INST]}
    assert auth.lookups == [ASKED_FOR] * 2
    assert chat_auth.shadow_counts() == {}


def test_chatbot_treats_an_ended_login_like_a_token_that_is_not_valid(chat, auth):
    token = _token()
    auth.end(token, mode="enforce")
    # While the chatbot still answers without a sign-in: served as nobody, and counted.
    assert chat.get(token).json() == chat.get("not-a-token").json() == {"user": None, "institutes": []}
    assert chat_auth.shadow_counts() == {"invalid_token": 2}
    # Once the chatbot asks for the sign-in: refused with the same answer.
    chat.require_auth = True
    refused, not_valid = chat.get(token), chat.get("not-a-token")
    assert (refused.status_code, refused.json()) == (not_valid.status_code, not_valid.json()) == (
        401, {"detail": "Session expired — please log in again"})


@pytest.mark.parametrize("require_auth", [False, True])
def test_chatbot_serves_an_ended_login_under_log_and_writes_it(chat, auth, caplog, require_auth):
    token = _token()
    auth.end(token)
    chat.require_auth = require_auth
    assert chat.get(token).json() == {"user": USER, "institutes": [INST]}
    assert _marker_lines(caplog) == [f"{MARKER} route=chat_agent user={USER}"]
    assert chat_auth.shadow_counts() == {}


def test_chatbot_without_a_token_follows_the_sign_in_setting_and_asks_nothing(chat, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert chat.get().json() == {"user": None, "institutes": []}
    assert chat_auth.shadow_counts() == {"no_token": 1}
    chat.require_auth = True
    assert (chat.get().status_code, chat.get().json()) == (401, {"detail": "Login required"})
    assert auth.lookups == []


def test_chatbot_is_served_when_the_login_cannot_be_checked(chat, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.fault = httpx.ConnectError("no route")
    chat.require_auth = True
    assert chat.get(_token()).json() == {"user": USER, "institutes": [INST]}
    assert len(_unchecked_lines(caplog)) == 1


# ── the voice socket ─────────────────────────────────────────────────────────

@pytest.fixture
def voice(socket_env, monkeypatch, auth):  # noqa: F811
    """The voice socket of test_course_knowledge_voice, reading real tokens."""
    monkeypatch.setattr(voice_agent, "decode_access_token", security.decode_access_token)
    return socket_env


def _voice_answer_to(*tokens):
    """
    What the voice socket says to these tokens, each in an auth message of its own, and the
    code it closes with (None while it stays open).
    """
    app = FastAPI()
    app.include_router(voice_agent.router)
    with TestClient(app) as client:
        with client.websocket_connect(f"/chat-agent/session/{SESSION}/voice") as ws:
            assert ws.receive_json()["type"] == "ready"
            for token in tokens:
                ws.send_text(json.dumps({"type": "auth", "token": token}))
            ws.send_text(json.dumps({"type": "ping"}))
            said = ws.receive_json()
            if said["type"] == "pong":
                return said, None
            with pytest.raises(WebSocketDisconnect) as closed:
                ws.receive_json()
            return said, closed.value.code


def test_voice_socket_closes_on_an_ended_login_like_on_a_token_that_is_not_valid(voice, auth):
    token = _token()
    auth.end(token, mode="enforce")
    assert _voice_answer_to(token) == _voice_answer_to("not-a-token") == (
        {"type": "error", "message": "Invalid credentials"}, 4401)
    assert voice.turns == [] and auth.lookups == [ASKED_FOR]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_voice_socket_asks_for_the_first_auth_message_only(voice, auth, mode):
    auth.settings.ai_ended_login_check_mode = mode
    pong = {"type": "pong"}
    assert _voice_answer_to(*[_token()] * 5) == (pong, None)
    assert auth.lookups == [ASKED_FOR]
    # A token of the same person that comes later is not asked about either.
    assert _voice_answer_to(_token(), _token(iat=ISSUED_AT + 30), _token(iat=ISSUED_AT + 60)) == (pong, None)
    assert auth.lookups == [ASKED_FOR] * 2


@pytest.mark.parametrize("mode", ["log", "enforce"])
@pytest.mark.parametrize("ended", [False, True])
def test_voice_socket_asks_nothing_about_a_caller_it_does_not_take(voice, auth, caplog, mode, ended):
    auth.add("ravi", "user-2")
    other = _token(user="user-2", username="ravi")
    if ended:
        auth.accounts["ravi"].update(_logged_out(other))
    auth.settings.ai_ended_login_check_mode = mode
    assert _voice_answer_to(other) == ({"type": "error", "message": "Session does not belong to this user"}, 4403)
    assert _voice_answer_to("not-a-token")[1] == 4401
    assert auth.lookups == [] and not _marker_lines(caplog)


@pytest.mark.parametrize("ended", [False, True])
def test_voice_socket_serves_a_live_login_and_an_ended_one_under_log(voice, auth, caplog, ended):
    token = _token()
    if ended:
        auth.end(token)
    _one_turn(token)
    # The caller is known, and was asked about once: not again for the turn's messages.
    assert [turn["course_verified"] for turn in voice.turns] == [True]
    assert auth.lookups == [ASKED_FOR]
    assert _marker_lines(caplog) == ([f"{MARKER} route=voice_socket user={USER}"] if ended else [])


def test_voice_socket_is_served_when_the_login_cannot_be_checked(voice, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.fault = httpx.ReadTimeout("timed out")
    _one_turn(_token())
    assert [turn["course_verified"] for turn in voice.turns] == [True]
    assert len(_unchecked_lines(caplog)) == 1


def test_voice_socket_without_a_sign_in_is_served_and_asks_nothing(voice, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    _one_turn(None)
    assert [turn["course_verified"] for turn in voice.turns] == [False]
    assert auth.lookups == []


# ── the tutor socket ─────────────────────────────────────────────────────────

@pytest.fixture
def tutor(monkeypatch, auth):
    """The tutor socket up to the step after its sign-in: a signed-in caller is told the
    lesson was not found (4004), anyone else that the sign-in is needed (4401)."""
    monkeypatch.setattr(tutor_ws.svc, "session_owner",
                        lambda sid: {"user_id": USER, "status": "ACTIVE", "package_session_id": "ps"})
    monkeypatch.setattr(tutor_ws.svc, "boot_context", lambda sid: None)
    monkeypatch.setattr(tutor_ws.svc, "end_session", lambda **kw: {"transitioned": False})
    app = FastAPI()
    app.include_router(tutor_ws.router)

    def answer_to(first_message):
        with TestClient(app).websocket_connect("/tutor/ws/ts") as ws:
            ws.send_text(json.dumps(first_message))
            said = ws.receive_json()
            with pytest.raises(WebSocketDisconnect) as closed:
                ws.receive_json()
            return said["message"], closed.value.code

    return answer_to


SIGNED_IN = ("Tutor session not found", 4004)
SIGN_IN_NEEDED = ("Authentication required", 4401)


def test_tutor_socket_refuses_an_ended_login_like_a_token_that_is_not_valid(tutor, auth):
    token = _token()
    assert tutor({"type": "auth", "token": token}) == SIGNED_IN            # a live login
    auth.end(token, mode="enforce")
    assert tutor({"type": "auth", "token": token}) == tutor({"type": "auth", "token": "not-a-token"}) == SIGN_IN_NEEDED
    assert auth.lookups == [ASKED_FOR] * 2


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_tutor_socket_asks_nothing_about_a_caller_whose_lesson_it_is_not(tutor, auth, caplog, mode):
    auth.add("ravi", "user-2")
    other = _token(user="user-2", username="ravi")
    auth.accounts["ravi"].update(_logged_out(other))
    auth.settings.ai_ended_login_check_mode = mode
    assert tutor({"type": "auth", "token": other}) == SIGN_IN_NEEDED
    assert auth.lookups == [] and not _marker_lines(caplog)


def test_tutor_socket_serves_an_ended_login_under_log_and_writes_it(tutor, auth, caplog):
    token = _token()
    auth.end(token, _older_logins_ended)
    assert tutor({"type": "auth", "token": token}) == SIGNED_IN
    assert _marker_lines(caplog) == [f"{MARKER} route=tutor_socket user={USER}"]


def test_tutor_socket_is_served_when_the_login_cannot_be_checked(tutor, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.fault = httpx.Response(503, text="unavailable")
    assert tutor({"type": "auth", "token": _token()}) == SIGNED_IN
    assert len(_unchecked_lines(caplog)) == 1


def test_tutor_socket_guest_lesson_has_no_login_to_ask_about(tutor, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    guest = mint_guest_token(user_id=USER, tutor_session_id="ts", institute_id=INST)
    assert tutor({"type": "auth", "token": guest}) == SIGNED_IN
    assert auth.lookups == []


def test_tutor_socket_without_a_token_is_refused_and_asks_nothing(tutor, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert tutor({"type": "auth"}) == SIGN_IN_NEEDED
    assert tutor({"type": "ping"}) == SIGN_IN_NEEDED
    assert auth.lookups == []


# ── the site assistant ───────────────────────────────────────────────────────

@pytest.fixture
def site(monkeypatch, auth):
    fakes = install(monkeypatch)
    app = FastAPI()
    app.include_router(site_assistant_router, prefix="/ai-service")
    client = TestClient(app)

    def visitor_of_a_new_session(token=None):
        """Who the site's own assistant takes the visitor for: a learner's user id, or None."""
        headers = {"Origin": f"https://{HOST}", **({"Authorization": f"Bearer {token}"} if token else {})}
        opened = client.post("/ai-service/site-assistant/v1/sessions", json={"site_tag": TAG}, headers=headers)
        assert opened.status_code == 200, opened.text
        return fakes.store.convs[opened.json()["session_id"]]["user_id"]

    return visitor_of_a_new_session


def test_site_assistant_knows_a_live_login_and_takes_an_ended_one_for_a_visitor(site, auth, caplog):
    token = _token(institute=SITE_INST)
    assert site(token) == USER
    auth.end(token, mode="enforce")
    assert site(token) is None                                  # the session still opens, without the learner
    assert site("not-a-token") is None
    assert auth.lookups == [ASKED_FOR] * 2 and not _marker_lines(caplog)


def test_site_assistant_knows_an_ended_login_under_log_and_writes_it(site, auth, caplog):
    token = _token(institute=SITE_INST)
    auth.end(token)
    assert site(token) == USER
    assert _marker_lines(caplog) == [f"{MARKER} route=site_assistant user={USER}"]


def test_site_assistant_asks_nothing_for_a_visitor_or_a_learner_of_another_institute(site, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert site() is None
    assert site(_token(institute="inst-2")) is None
    assert auth.lookups == []
