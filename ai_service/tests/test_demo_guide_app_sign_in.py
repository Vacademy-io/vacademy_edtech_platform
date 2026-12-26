"""The demo user's sign-in for the framed app, with and without a second step.

The auth service is a small stand-in that keeps its rules for authenticator codes: the code of
the current 30 seconds or of the step before or after it, and each code once.
"""
from __future__ import annotations

import asyncio
import base64
import json
import logging
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.demo_guide import app_session  # noqa: E402

KEY = b"12345678901234567890"                                   # the key of RFC 6238, appendix B
KEY_TEXT = base64.b32encode(KEY).decode()
NOW = 1_111_111_109
PASSWORD = "not-a-real-password"
TOKENS = {"accessToken": "access-value", "refreshToken": "refresh-value"}


class FakeAuth:
    """login-root and sign-in-step/verify."""

    def __init__(self):
        self.asks_for_step = True
        self.methods = ["TOTP", "EMAIL", "RECOVERY"]
        self.refuse_with = None                                 # (status, code) for every verify
        self.last_step = -1
        self.calls = []

    def handle(self, request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        self.calls.append((request.url.path, request.headers.get("X-Client-Sign-In-Step"), body))
        if request.url.path == app_session.LOGIN_PATH:
            if not self.asks_for_step:
                return httpx.Response(200, json=TOKENS)
            return httpx.Response(200, json={"accessToken": None, "refreshToken": None, "second_step_required": True,
                                             "challenge": "challenge-value", "methods": self.methods})
        assert request.url.path == app_session.VERIFY_PATH and body["challenge"] == "challenge-value"
        if self.refuse_with:
            return httpx.Response(self.refuse_with[0], json={"code": self.refuse_with[1], "message": "No."})
        for step in range(NOW // 30 - 1, NOW // 30 + 2):
            if body["code"] == app_session.totp_code(KEY, step) and step > self.last_step:
                self.last_step = step
                return httpx.Response(200, json=TOKENS)
        return httpx.Response(401, json={"code": "SIGN_IN_STEP_WRONG_CODE", "message": "That code is not right."})

    @property
    def answers(self):
        return [body for path, _, body in self.calls if path == app_session.VERIFY_PATH]


@pytest.fixture
def auth(monkeypatch):
    server, real = FakeAuth(), httpx.AsyncClient
    monkeypatch.setattr(app_session.httpx, "AsyncClient",
                        lambda **kw: real(transport=httpx.MockTransport(lambda r: server.handle(r)), **kw))
    monkeypatch.setattr(app_session, "time", SimpleNamespace(time=lambda: float(NOW), monotonic=time.monotonic))
    monkeypatch.setenv("DEMO_GUIDE_APP_TOTP_SECRET", KEY_TEXT)
    app_session.reset()
    return server


def sign_in():
    return asyncio.run(app_session._sign_in("demo_guide_user", PASSWORD, "inst-demo"))


@pytest.mark.parametrize("at, code", [(59, "287082"), (1111111109, "081804"), (1111111111, "050471"),
                                      (1234567890, "005924"), (2000000000, "279037"), (20000000000, "353130")])
def test_codes_are_those_of_the_standard(at, code):
    assert app_session.totp_code(KEY, at // 30) == code


def test_a_sign_in_without_a_step_needs_no_code(auth):
    auth.asks_for_step = False
    assert sign_in() == TOKENS
    assert auth.calls == [(app_session.LOGIN_PATH, "1", {"user_name": "demo_guide_user", "password": PASSWORD,
                                                         "client_name": "ADMIN_PORTAL", "institute_id": "inst-demo"})]


def test_a_step_is_answered_with_the_authenticator(auth):
    assert sign_in() == TOKENS
    assert auth.answers == [{"challenge": "challenge-value", "method": "TOTP", "code": "081804",
                             "remember_device": False}]
    assert [header for _, header, _ in auth.calls] == ["1", "1"]


def test_a_code_another_process_has_just_used_is_followed_by_the_next_one(auth):
    assert sign_in() == TOKENS and sign_in() == TOKENS
    assert [a["code"] for a in auth.answers] == ["081804", "081804", app_session.totp_code(KEY, NOW // 30 + 1)]


def test_two_wrong_codes_end_the_try(auth, monkeypatch):
    monkeypatch.setenv("DEMO_GUIDE_APP_TOTP_SECRET", base64.b32encode(b"another key, 20 byte").decode())
    assert sign_in() is None and len(auth.answers) == 2


@pytest.mark.parametrize("refusal", [(429, "SIGN_IN_STEP_HELD"), (401, "SIGN_IN_STEP_INVALID_CHALLENGE"),
                                     (500, "ANYTHING")])
def test_any_other_refusal_is_not_tried_again(auth, refusal):
    auth.refuse_with = refusal
    assert sign_in() is None and len(auth.answers) == 1


@pytest.mark.parametrize("key", [None, "", "   ", "not base32 at all!"])
def test_without_a_usable_key_no_code_is_tried(auth, monkeypatch, key):
    monkeypatch.delenv("DEMO_GUIDE_APP_TOTP_SECRET") if key is None else monkeypatch.setenv(
        "DEMO_GUIDE_APP_TOTP_SECRET", key)
    assert sign_in() is None and auth.answers == []


def test_no_code_is_tried_when_the_account_has_no_authenticator(auth):
    auth.methods = ["EMAIL"]
    assert sign_in() is None and auth.answers == []


@pytest.mark.parametrize("text", [KEY_TEXT.lower(), " ".join(KEY_TEXT[i:i + 4] for i in range(0, len(KEY_TEXT), 4)),
                                  KEY_TEXT + "\n"])
def test_the_key_may_be_written_as_people_copy_it(auth, monkeypatch, text):
    monkeypatch.setenv("DEMO_GUIDE_APP_TOTP_SECRET", text)
    assert app_session.authenticator_key() == KEY and sign_in() == TOKENS


def test_a_lost_connection_during_the_step_is_a_failed_sign_in(auth):
    answer = auth.handle

    def lost(request):
        if request.url.path == app_session.VERIFY_PATH:
            raise httpx.ConnectError("no route", request=request)
        return answer(request)

    auth.handle = lost
    assert sign_in() is None


def test_the_log_never_holds_a_secret(auth, monkeypatch, caplog):
    caplog.set_level(logging.DEBUG, logger=app_session.logger.name)
    assert sign_in() == TOKENS
    auth.refuse_with = (429, "SIGN_IN_STEP_HELD")
    assert sign_in() is None
    monkeypatch.setenv("DEMO_GUIDE_APP_TOTP_SECRET", "not base32 at all!")
    assert sign_in() is None
    written = "\n".join(r.getMessage() for r in caplog.records if r.name == app_session.logger.name)
    assert "HTTP 429" in written and "not base32" in written and "no authenticator can answer" in written
    for secret in (PASSWORD, KEY_TEXT, "081804", "challenge-value", "access-value", "refresh-value",
                   "not base32 at all!"):
        assert secret not in written
