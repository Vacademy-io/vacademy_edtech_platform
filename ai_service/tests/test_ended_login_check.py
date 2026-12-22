"""
A login that was ended (logout, password change, "log out everywhere") on the routes that
check a token themselves: the voice and tutor sockets, the learner chatbot, a user's own
keys and usage, and the site assistant.

AI_ENDED_LOGIN_CHECK_MODE=log (the default) serves the request and writes
AI_ENDED_LOGIN_TOKEN; enforce answers like a token that is not valid. A login that cannot
be checked is served. A request without a token is not looked up: the switch does not
change its answer.

auth-service is a scripted stand-in behind httpx.MockTransport; the tokens are real HS256
tokens made with the configured secret.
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
from fastapi import Depends, FastAPI, HTTPException
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from site_assistant_fakes import HOST, TAG, install  # noqa: E402
from site_assistant_fakes import INST as SITE_INST  # noqa: E402
from test_course_knowledge_voice import INST, SESSION, USER, _one_turn, socket_env  # noqa: E402,F401

from app import config  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.core import chat_auth, security  # noqa: E402
from app.db import db_dependency  # noqa: E402
from app.routers import api_keys, token_usage, tutor_ws, voice_agent  # noqa: E402
from app.services.tutor.demo import mint_guest_token  # noqa: E402
from app.site_assistant.router import router as site_assistant_router  # noqa: E402

AUTH_USER_PATH = "/auth-service/v1/internal/user"
USERNAME = "asha"
ISSUED_AT = int(time.time()) - 600
MARKER = "AI_ENDED_LOGIN_TOKEN"


def _token(user=USER, username=USERNAME, institute=INST, **extra):
    secret = get_settings().jwt_secret_key
    secret += "=" * (-len(secret) % 4)
    claims = {"sub": username, "user": user, "authorities": {institute: {"roles": ["STUDENT"], "permissions": []}},
              "iat": ISSUED_AT, "exp": ISSUED_AT + 86400, **extra}
    return jwt.encode(claims, base64.b64decode(secret), algorithm="HS256")


def _answer(**login_state):
    """auth-service's answer for the user; without login_state every login of theirs is live."""
    return httpx.Response(200, json={"username": USERNAME, "userId": USER, "roles": ["STUDENT"], **login_state})


def _logged_out(token):
    return {"endedLogins": [security._login_key(token)]}


def _older_logins_ended(token):
    """A password change or "log out everywhere" a minute after the token was made."""
    return {"loginsValidAfter": (ISSUED_AT + 60) * 1000, "keptLogin": hashlib.sha256(b"another login").hexdigest()}


ENDED = [_logged_out, _older_logins_ended]


class AuthService:
    """Scripted auth-service: every request gets `answer` (a Response, or an httpx error to raise)."""

    def __init__(self):
        self.answer = _answer()
        self.requests = []

    def __call__(self, request):
        self.requests.append(request)
        if isinstance(self.answer, Exception):
            raise self.answer
        return httpx.Response(self.answer.status_code, content=self.answer.content, headers=self.answer.headers)

    @property
    def lookups(self):
        """The userName of each user lookup; nothing else is ever asked."""
        assert all(r.url.path == AUTH_USER_PATH for r in self.requests), [str(r.url) for r in self.requests]
        return [r.url.params["userName"] for r in self.requests]

    def end(self, token, how=_logged_out, mode="log"):
        self.answer = _answer(**how(token))
        self.settings.ai_ended_login_check_mode = mode


@pytest.fixture
def auth(monkeypatch, caplog):
    service = AuthService()
    real = get_settings()
    service.settings = SimpleNamespace(
        jwt_secret_key=real.jwt_secret_key, jwt_algorithm=real.jwt_algorithm, super_admin_user_ids="",
        client_secret="service-secret", client_name="ai_service", auth_service_base_url="http://auth-service.test",
        ai_ended_login_check_mode="log")
    real_client = httpx.AsyncClient

    def client(**kwargs):
        kwargs.setdefault("transport", httpx.MockTransport(service))
        return real_client(**kwargs)

    monkeypatch.setattr(httpx, "AsyncClient", client)
    monkeypatch.setattr(security, "get_settings", lambda: service.settings)
    caplog.set_level(logging.INFO)
    return service


def _refused(token, route="token_usage"):
    return asyncio.run(security.ended_login_refused(token, security.decode_access_token(token), route))


def _marker_lines(caplog):
    return [r.getMessage() for r in caplog.records if MARKER in r.getMessage()]


def _unchecked_lines(caplog):
    return [r for r in caplog.records if "could not be checked" in r.getMessage()]


# ── the check ────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_live_login_is_served(auth, caplog, mode):
    auth.settings.ai_ended_login_check_mode = mode
    assert _refused(_token()) is False
    assert auth.lookups == [f"{INST}@{USERNAME}"]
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


def test_a_token_that_names_its_login_ends_with_that_login(auth):
    token = _token(sid="s0123456789abcde")
    auth.answer = _answer(endedLogins=["s0123456789abcde"])
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is True
    assert _refused(_token(sid="sfedcba987654321")) is False


def test_the_login_that_was_kept_is_served(auth, caplog):
    token = _token()
    auth.answer = _answer(loginsValidAfter=(ISSUED_AT + 60) * 1000,
                          keptLogin=hashlib.sha256(token.encode("utf-8")).hexdigest())
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is False
    assert not _marker_lines(caplog)


@pytest.mark.parametrize("answer", [
    httpx.ReadTimeout("timed out"),
    httpx.ConnectError("no route"),
    httpx.Response(503, text="unavailable"),
    httpx.Response(511, text="could not found user..!!"),
    httpx.Response(403, json={"ex": "access to this institute has been disabled for this user"}),
    httpx.Response(200, text="<html>not the user</html>"),
    httpx.Response(200, json=["not", "a", "user"]),
], ids=["timeout", "unreachable", "503", "unknown-user", "403", "not-json", "not-a-user"])
@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_login_that_cannot_be_checked_is_served(auth, caplog, answer, mode):
    auth.answer = answer
    auth.settings.ai_ended_login_check_mode = mode
    assert _refused(_token()) is False
    assert len(auth.lookups) == 1
    # Written once, as a warning, with the user id and the route only.
    lines = _unchecked_lines(caplog)
    assert [r.levelname for r in lines] == ["WARNING"]
    assert lines[0].getMessage().startswith(f"Login of user {USER} could not be checked on token_usage (")
    assert not _marker_lines(caplog)


def test_an_answer_about_another_account_is_not_used(auth, caplog):
    token = _token()
    auth.answer = httpx.Response(200, json={"username": USERNAME, "userId": "user-2", **_logged_out(token)})
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert _refused(token) is False
    assert len(_unchecked_lines(caplog)) == 1 and not _marker_lines(caplog)


def test_nothing_is_asked_without_a_service_secret_or_a_username(auth, caplog):
    token = _token()
    auth.end(token, mode="enforce")
    assert asyncio.run(security.ended_login_refused(token, {"user": USER, "iat": ISSUED_AT}, "token_usage")) is False
    auth.settings.client_secret = None
    assert _refused(token) is False
    assert auth.lookups == []
    assert not _unchecked_lines(caplog) and not _marker_lines(caplog)


def test_the_user_is_looked_up_under_an_institute_of_the_token():
    assert security._lookup_name({"sub": "asha@example.com", "authorities": {INST: {}, "inst-2": {}}}) == \
        f"{INST}@asha@example.com"
    assert security._lookup_name({"sub": USERNAME, "authorities": {}}) == USERNAME
    assert security._lookup_name({"sub": USERNAME}) == USERNAME
    assert security._lookup_name({"user": USER}) is None


def test_the_lookup_is_the_one_get_current_user_makes(auth):
    token = _token()
    user = asyncio.run(security._verify_and_fetch_user(f"Bearer {token}", INST, auth.settings))
    assert user is not None and user.user_id == USER
    assert _refused(token) is False
    by_chain, by_check = auth.requests
    assert str(by_check.url) == str(by_chain.url)
    assert by_check.headers["clientName"] == by_chain.headers["clientName"] == "ai_service"
    assert by_check.headers["Signature"] == by_chain.headers["Signature"] == "service-secret"
    # One rule: what ends a login for get_current_user ends it here.
    auth.end(token, mode="enforce")
    assert asyncio.run(security._verify_and_fetch_user(f"Bearer {token}", INST, auth.settings)) is None
    assert _refused(token) is True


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
    assert len(auth.lookups) == 2 and not _marker_lines(caplog)  # one per request with a valid token


def test_own_usage_serves_an_ended_login_under_log_and_writes_it(usage, auth, caplog):
    token = _token()
    auth.end(token, _older_logins_ended)
    assert usage(token).status_code == 200
    assert _marker_lines(caplog) == [f"{MARKER} route=token_usage user={USER}"]


def test_own_usage_is_served_when_the_login_cannot_be_checked(usage, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.answer = httpx.ReadTimeout("timed out")
    assert usage(_token()).status_code == 200
    assert len(_unchecked_lines(caplog)) == 1


def test_own_usage_without_a_token_is_refused_and_asks_nothing(usage, auth):
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert usage().status_code == 401
    assert usage("not-a-token").status_code == 401
    assert auth.lookups == []


def test_own_keys_follow_the_same_rule(auth, caplog):
    token = _token()
    asyncio.run(api_keys._require_self(f"Bearer {token}", USER))             # a live login
    auth.end(token)
    asyncio.run(api_keys._require_self(f"Bearer {token}", USER))             # log: served
    assert _marker_lines(caplog) == [f"{MARKER} route=user_api_keys user={USER}"]
    auth.settings.ai_ended_login_check_mode = "enforce"
    for authorization in (f"Bearer {token}", "Bearer not-a-token", None):
        with pytest.raises(HTTPException) as refused:
            asyncio.run(api_keys._require_self(authorization, USER))
        assert (refused.value.status_code, refused.value.detail) == (401, "Authentication required.")
    assert len(auth.lookups) == 3                                            # none without a valid token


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
    assert auth.lookups == [f"{INST}@{USERNAME}"] * 2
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
    auth.answer = httpx.ConnectError("no route")
    chat.require_auth = True
    assert chat.get(_token()).json() == {"user": USER, "institutes": [INST]}
    assert len(_unchecked_lines(caplog)) == 1


# ── the voice socket ─────────────────────────────────────────────────────────

@pytest.fixture
def voice(socket_env, monkeypatch, auth):  # noqa: F811
    """The voice socket of test_course_knowledge_voice, reading real tokens."""
    monkeypatch.setattr(voice_agent, "decode_access_token", security.decode_access_token)
    return socket_env


def _voice_answer_to(token):
    """What the voice socket says to this token, and the code it closes with (None while it stays open)."""
    app = FastAPI()
    app.include_router(voice_agent.router)
    with TestClient(app) as client:
        with client.websocket_connect(f"/chat-agent/session/{SESSION}/voice") as ws:
            assert ws.receive_json()["type"] == "ready"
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
    assert voice.turns == [] and len(auth.lookups) == 1


@pytest.mark.parametrize("ended", [False, True])
def test_voice_socket_serves_a_live_login_and_an_ended_one_under_log(voice, auth, caplog, ended):
    token = _token()
    if ended:
        auth.end(token)
    _one_turn(token)
    # The caller is known, and was asked about once: not again for the turn's messages.
    assert [turn["course_verified"] for turn in voice.turns] == [True]
    assert auth.lookups == [f"{INST}@{USERNAME}"]
    assert _marker_lines(caplog) == ([f"{MARKER} route=voice_socket user={USER}"] if ended else [])


def test_voice_socket_is_served_when_the_login_cannot_be_checked(voice, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.answer = httpx.ReadTimeout("timed out")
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
    assert len(auth.lookups) == 2


def test_tutor_socket_serves_an_ended_login_under_log_and_writes_it(tutor, auth, caplog):
    token = _token()
    auth.end(token, _older_logins_ended)
    assert tutor({"type": "auth", "token": token}) == SIGNED_IN
    assert _marker_lines(caplog) == [f"{MARKER} route=tutor_socket user={USER}"]


def test_tutor_socket_is_served_when_the_login_cannot_be_checked(tutor, auth, caplog):
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.answer = httpx.Response(503, text="unavailable")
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
    assert auth.lookups == [f"{SITE_INST}@{USERNAME}"] * 2 and not _marker_lines(caplog)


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
