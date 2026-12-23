"""
Whose session a socket acts on.

The tutor socket: closing it ends the lesson for a caller who passed its auth step; any other
connection leaves the lesson as it is. The voice socket: the token of an auth message must name
the session's user.

The tokens are real HS256 tokens, auth-service is the scripted stand-in of
test_ended_login_check.py, and the tutor sessions are kept in a dictionary.
"""
from __future__ import annotations

import asyncio
import json
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from test_course_knowledge_voice import INST, USER, socket_env  # noqa: E402,F401
from test_ended_login_check import (  # noqa: E402,F401
    ASKED_FOR, MARKER, NO_CLAIM, _marker_lines, _token, _voice_answer_to, auth, voice,
)
from test_tutor_natural_runtime import _auth, _frames_until, _socket  # noqa: E402

from app.core import recent_keys, security  # noqa: E402
from app.routers import tutor_ws, voice_agent  # noqa: E402
from app.services.tutor.demo import mint_guest_token  # noqa: E402

LESSON = "ts-1"


class Lessons:
    """The tutor sessions, as session_service keeps them: only an ACTIVE one can be ended."""

    def __init__(self, user_id):
        self.rows = {LESSON: {"user_id": user_id, "status": "ACTIVE", "package_session_id": "ps"}}
        self.ended = []             # what each call that ended a session was made with

    @property
    def status(self):
        return self.rows[LESSON]["status"]

    def session_owner(self, tutor_session_id):
        row = self.rows.get(tutor_session_id)
        return dict(row) if row else None

    def end_session(self, **call):
        row = self.rows[call["tutor_session_id"]]
        if row["status"] != "ACTIVE":
            return {"transitioned": False}
        row["status"] = call.get("status", "ENDED")
        self.ended.append(call)
        return {"transitioned": False}


@pytest.fixture
def lessons(monkeypatch):
    kept = Lessons(USER)
    monkeypatch.setattr(tutor_ws.svc, "session_owner", kept.session_owner)
    monkeypatch.setattr(tutor_ws.svc, "end_session", kept.end_session)
    monkeypatch.setattr(tutor_ws.svc, "boot_context", lambda sid: None)
    return kept


def _tutor_answer_to(*messages):
    """What the tutor socket says to these first messages before it closes, and the code; None when it says nothing."""
    app = FastAPI()
    app.include_router(tutor_ws.router)
    with TestClient(app).websocket_connect(f"/tutor/ws/{LESSON}") as ws:
        for message in messages:
            ws.send_text(message if isinstance(message, str) else json.dumps(message))
        if not messages:
            return None
        said = ws.receive_json()
        with pytest.raises(WebSocketDisconnect) as closed:
            ws.receive_json()
        return said["message"], closed.value.code


SIGNED_IN = ("Tutor session not found", 4004)       # boot_context, the step after the sign-in
SIGN_IN_NEEDED = ("Authentication required", 4401)


def _as(token):
    return {"type": "auth", "token": token}


def test_a_caller_who_authenticated_ends_the_lesson_by_closing(lessons, auth):  # noqa: F811
    assert _tutor_answer_to(_as(_token())) == SIGNED_IN
    assert lessons.ended == [{"tutor_session_id": LESSON, "user_id": USER, "package_session_id": "ps",
                              "lesson": None, "pointer": None, "status": "ENDED"}]


def test_a_guest_ends_the_guest_lesson_by_closing(lessons, auth):  # noqa: F811
    guest = mint_guest_token(user_id=USER, tutor_session_id=LESSON, institute_id=INST)
    assert _tutor_answer_to(_as(guest)) == SIGNED_IN
    assert lessons.status == "ENDED" and len(lessons.ended) == 1


def test_a_caller_who_authenticated_ends_a_lesson_that_does_not_load(lessons, auth, monkeypatch):  # noqa: F811
    def fails(_tutor_session_id):
        raise RuntimeError("the lesson did not load")

    monkeypatch.setattr(tutor_ws.svc, "boot_context", fails)
    app = FastAPI()
    app.include_router(tutor_ws.router)
    with TestClient(app).websocket_connect(f"/tutor/ws/{LESSON}") as ws:
        ws.send_text(json.dumps(_as(_token())))
        assert ws.receive_json() == {"type": "error", "message": "the lesson did not load", "fatal": True}
    assert lessons.status == "ENDED" and len(lessons.ended) == 1


@pytest.mark.parametrize("first_message", [
    {"type": "ping"}, {"type": "auth"}, {"type": "auth", "token": ""}, {"type": "end_session"}, "not json",
    {"type": "auth", "token": "not-a-token"},
], ids=["ping", "no token", "empty token", "end_session", "not json", "not a token"])
def test_a_connection_that_does_not_sign_in_leaves_the_lesson_running(lessons, auth, first_message):  # noqa: F811
    assert _tutor_answer_to(first_message) == SIGN_IN_NEEDED
    assert lessons.status == "ACTIVE" and lessons.ended == []


@pytest.mark.parametrize("claims", [
    {"user": "user-2", "username": "ravi"}, {"user": "user-2", "username": "ravi", "roles": ("ADMIN",)},
    {"user": NO_CLAIM}, {"user": ""}, {"exp": 1_000_000_000},
], ids=["another learner", "an admin", "no user claim", "blank user claim", "expired"])
def test_the_token_of_anyone_else_leaves_the_lesson_running(lessons, auth, claims):  # noqa: F811
    assert _tutor_answer_to(_as(_token(**claims))) == SIGN_IN_NEEDED
    assert lessons.status == "ACTIVE" and lessons.ended == []


def test_a_login_that_was_ended_leaves_the_lesson_running_when_it_is_refused(lessons, auth):  # noqa: F811
    token = _token()
    auth.end(token, mode="enforce")
    assert _tutor_answer_to(_as(token)) == SIGN_IN_NEEDED
    assert lessons.status == "ACTIVE" and lessons.ended == []
    auth.settings.ai_ended_login_check_mode = "log"             # served, so the lesson is theirs to end
    assert _tutor_answer_to(_as(token)) == SIGNED_IN
    assert lessons.status == "ENDED"


def test_a_connection_that_closes_without_a_word_leaves_the_lesson_running(lessons, auth):  # noqa: F811
    assert _tutor_answer_to() is None
    assert lessons.status == "ACTIVE" and lessons.ended == []
    # The learner it belongs to takes it up and ends it.
    assert _tutor_answer_to(_as(_token())) == SIGNED_IN
    assert lessons.status == "ENDED"


def test_a_connection_that_waits_too_long_leaves_the_lesson_running(lessons, auth, monkeypatch):  # noqa: F811
    class _NoPatience:
        def __getattr__(self, name):
            return getattr(asyncio, name)

        @staticmethod
        async def wait_for(what, timeout):
            what.close()
            raise asyncio.TimeoutError

    monkeypatch.setattr(tutor_ws, "asyncio", _NoPatience())
    assert _tutor_answer_to({"type": "ping"}) == ("Authentication timed out", 4401)
    assert lessons.status == "ACTIVE" and lessons.ended == []


def test_a_lesson_that_reached_ready_is_abandoned_by_closing_and_ended_by_asking(monkeypatch):
    for ask, status in ((None, "ABANDONED"), ({"type": "end_session"}, "ENDED")):
        client, _calls = _socket(monkeypatch, natural=False)
        kept = Lessons("u")                                     # the learner of that harness
        monkeypatch.setattr(tutor_ws.svc, "session_owner", kept.session_owner)
        monkeypatch.setattr(tutor_ws.svc, "end_session", kept.end_session)
        with client.websocket_connect(f"/tutor/ws/{LESSON}") as ws:
            _auth(ws)
            _frames_until(ws, lambda m: m.get("type") == "await")
            assert kept.status == "ACTIVE"
            if ask:
                ws.send_text(json.dumps(ask))
                _frames_until(ws, lambda m: m.get("type") == "summary")
        assert kept.status == status and len(kept.ended) == 1


# ── the voice socket ─────────────────────────────────────────────────────────

NOT_THEIR_SESSION = ({"type": "error", "message": "Session does not belong to this user"}, 4403)


@pytest.mark.parametrize("claims", [
    {"user": NO_CLAIM}, {"user": None}, {"user": ""}, {"user": "user-2", "username": "ravi"},
], ids=["no user claim", "null", "blank", "another person"])
def test_a_voice_token_that_does_not_name_the_sessions_user_gets_one_answer(voice, auth, claims):  # noqa: F811
    assert _voice_answer_to(_token(**claims)) == NOT_THEIR_SESSION
    assert _voice_answer_to(_token(), _token(**claims)) == NOT_THEIR_SESSION        # also as a later message
    assert voice.turns == []
    assert len(auth.lookups) == 1                       # the login of the session's user, in the second call


def test_a_voice_token_of_the_sessions_user_is_taken_and_a_broken_one_is_not_a_sign_in(voice, auth):  # noqa: F811
    assert _voice_answer_to(_token()) == ({"type": "pong"}, None)
    for broken in ("not-a-token", _token(user=NO_CLAIM, exp=1_000_000_000)):
        assert _voice_answer_to(broken) == ({"type": "error", "message": "Invalid credentials"}, 4401)


@pytest.fixture
def nobodys(voice, monkeypatch):  # noqa: F811
    """The voice session has no stored user."""
    session = SimpleNamespace(user_id=None, institute_id=INST, session_mode="voice_doubt")
    monkeypatch.setattr(voice_agent, "ChatSessionRepository",
                        lambda db: SimpleNamespace(get_session_by_id=lambda sid: session))


def test_a_voice_session_without_a_stored_user_has_nobody_to_compare_with(nobodys, auth):  # noqa: F811
    for token in (_token(), _token(user=NO_CLAIM), _token(user="user-2", username="ravi")):
        assert _voice_answer_to(token) == ({"type": "pong"}, None)


@pytest.mark.parametrize("first", [
    {"user": "user-2", "username": "ravi"}, {"user": NO_CLAIM, "sid": "s0123456789abcde"},
    {"user": NO_CLAIM, "username": NO_CLAIM, "purpose": "self-signup"}, {"sid": "s0123456789abcde"},
], ids=["another person", "no user claim", "no account", "another login"])
def test_a_voice_login_counts_as_asked_about_for_the_sessions_user_only(nobodys, auth, caplog, first):  # noqa: F811
    """Two auth messages on a session without a stored user: each may be anybody's, so the second is asked about too."""
    auth.add("ravi", "user-2")
    ended = _token()
    auth.end(ended)
    lines = [f"{MARKER} route=voice_socket user={USER}"]
    assert _voice_answer_to(_token(**first), ended) == ({"type": "pong"}, None)
    assert auth.lookups[-1] == ASKED_FOR and _marker_lines(caplog) == lines
    auth.settings.ai_ended_login_check_mode = "enforce"
    security._ended_logins = recent_keys.RecentKeys(60, 100)        # auth-service is asked again
    assert _voice_answer_to(_token(**first), ended) == ({"type": "error", "message": "Invalid credentials"}, 4401)
    assert auth.lookups[-1] == ASKED_FOR and _marker_lines(caplog) == lines
