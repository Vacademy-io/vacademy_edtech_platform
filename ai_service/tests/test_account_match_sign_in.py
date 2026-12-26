"""
The account auth-service returns becomes the caller only when it is the token's own
(core/account_match.py), at every sign-in that asks auth-service who the caller is.

Tokens are really signed. auth-service's internal user route is a stand-in behind
httpx.MockTransport: like the route, it cuts `userName` at its first '@' into an institute
and a username and answers the account with that username. Where a test shows a refusal,
the same set-up with the token's own account signs in. No database, no network.
"""
import asyncio
import base64
import json
import logging
import sys
import time
from pathlib import Path
from types import SimpleNamespace
from typing import NamedTuple, Optional, Tuple

import httpx
import jwt
import pytest
from fastapi import Depends, FastAPI, HTTPException
from fastapi.testclient import TestClient
from starlette.requests import Request

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app import config, dependencies  # noqa: E402
from app.core import account_match, chat_auth, recent_keys, security  # noqa: E402
from app.mcp import principal as mcp_principal  # noqa: E402
from app.routers import engagement_plan, tutor_ws  # noqa: E402
from app.services.course_knowledge import auth as course_knowledge  # noqa: E402
from app.site_assistant import service as site_assistant  # noqa: E402

KEY = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
OTHER_KEY = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
INSTITUTE = "5d2a7f6c-1b3e-4c8a-9f10-2e6b7c8d9a01"
OTHER_INSTITUTE = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"
USER_ROUTE = "/auth-service/v1/internal/user"
PATH = "/ai-service/assistant/sessions"
MODE = account_match.MODE_ENV
FAILED = "ACCOUNT_MATCH_FAILED"
UNUSUAL = "LOOKUP_CLIENT_ID_UNUSUAL"
REJECTED = (401, "Could not validate credentials")
ABSENT = object()

SETTINGS = SimpleNamespace(
    jwt_secret_key=KEY, jwt_secret_key_previous="", jwt_secret_key_accept="", jwt_algorithm="HS256",
    client_secret="secret", client_name="ai_service", auth_service_base_url="http://auth.test",
    super_admin_user_ids="u-staff", api_base_path="/ai-service",
)
# The function the sign-in dependencies name in Depends(...).
SETTINGS_DEPENDENCY = config.get_settings


class Directory:
    """
    auth-service's internal user route, as far as these tests need it: `userName` is trimmed
    and cut at its first '@' into an institute and a username, and the answer is the account
    with that username. `answer`, when set, is given for every lookup instead, and `raw`, a
    status and the bytes of a body, before anything else.
    """

    def __init__(self):
        self.accounts = {}
        self.answer = None
        self.raw = None
        self.requests = []

    def add(self, username, user_id, authorities=("ADMIN",)):
        self.accounts[username] = {
            "username": username, "userId": user_id, "fullName": "A Person", "rootUser": True,
            "enabled": True, "authorities": list(authorities),
        }
        return self

    @property
    def lookups(self):
        return [request.url.params["userName"] for request in self.requests]

    def __call__(self, request):
        assert request.url.path == USER_ROUTE
        self.requests.append(request)
        if self.raw is not None:
            status, body = self.raw
            return httpx.Response(status, content=body)
        if self.answer is not None:
            return httpx.Response(200, json=self.answer)
        institute, at, username = request.url.params["userName"].strip().partition("@")
        if not at:
            institute, username = None, institute
        if username not in self.accounts:
            return httpx.Response(511, json={"ex": "could not found user..!!"})
        if institute is None:
            return httpx.Response(511, json={"ex": "User or Institute cannot be null"})
        return httpx.Response(200, json=self.accounts[username])


@pytest.fixture(autouse=True)
def fresh(monkeypatch):
    """The switch unset, no line written and no login on record yet, and no settings or database of the machine in use."""
    monkeypatch.delenv(MODE, raising=False)
    monkeypatch.setattr(security, "_ended_logins", recent_keys.RecentKeys(60, 100))
    monkeypatch.setattr(account_match, "_failed_line_at", {})
    monkeypatch.setattr(account_match, "_client_id_line_at", {})
    monkeypatch.setattr(security, "get_settings", lambda: SETTINGS)
    monkeypatch.setattr(security, "_is_enrolled_in", lambda user_id, institute_id: False)


@pytest.fixture
def directory(monkeypatch):
    service = Directory()
    real_client = httpx.AsyncClient

    def client(**kwargs):
        kwargs.setdefault("transport", httpx.MockTransport(service))
        return real_client(**kwargs)

    monkeypatch.setattr(httpx, "AsyncClient", client)
    return service


@pytest.fixture
def lines(caplog):
    """The lines core/account_match.py has written, by their first word."""
    caplog.set_level(logging.WARNING, logger=account_match.__name__)

    def written(word):
        return [r.getMessage() for r in caplog.records
                if r.name == account_match.__name__ and r.getMessage().startswith(word)]

    return written


@pytest.fixture
def http(directory):
    """An app with one route for each sign-in dependency of core/security.py."""
    app = FastAPI()
    app.dependency_overrides[SETTINGS_DEPENDENCY] = lambda: SETTINGS

    @app.get("/ai-service/required")
    async def required(user=Depends(security.get_current_user)):
        return {"user_id": user.user_id}

    @app.get("/ai-service/optional")
    async def optional(user=Depends(security.get_optional_user)):
        return {"user_id": user.user_id if user else None}

    @app.get("/ai-service/pinned")
    async def pinned(principal=Depends(security.get_pinned_principal)):
        return {"user_id": principal.user_id, "roles": principal.roles}

    with TestClient(app) as client:
        yield client


def token(sub, user="u-1", key=KEY, roles=("ADMIN",), **claims):
    """A signed access token of `sub`; `user` is the token's user id claim."""
    body = {"sub": sub, "exp": int(time.time()) + 600,
            "authorities": {INSTITUTE: {"roles": list(roles), "permissions": []}}}
    if user is not ABSENT:
        body["user"] = user
    body.update(claims)
    return jwt.encode(body, base64.b64decode(key), algorithm="HS256")


def bearer(access_token):
    return f"Bearer {access_token}"


def http_request(client_id=INSTITUTE, authorization=None, path=PATH):
    headers = []
    if client_id is not None:
        headers.append((b"clientid", client_id.encode()))
    if authorization is not None:
        headers.append((b"authorization", authorization.encode()))
    return Request({"type": "http", "method": "GET", "scheme": "http", "server": ("ai.test", 80), "root_path": "",
                    "path": path, "raw_path": path.encode(), "query_string": b"", "headers": headers})


def get(http, route, access_token, client_id):
    headers = {"Authorization": bearer(access_token)}
    if client_id is not None:
        headers["clientId"] = client_id
    return http.get(f"/ai-service/{route}", headers=headers)


def outcome(sign_in):
    """What a sign-in gave: its result, or the status and detail of its refusal."""
    try:
        return asyncio.run(sign_in)
    except HTTPException as refused:
        return refused.status_code, refused.detail


def verify(access_token, client_id=INSTITUTE):
    return asyncio.run(security._verify_and_fetch_user(bearer(access_token), client_id, SETTINGS))


def required(access_token, client_id=INSTITUTE):
    return outcome(security.get_current_user(http_request(client_id), authorization=bearer(access_token), settings=SETTINGS))


def optional(access_token, client_id=INSTITUTE):
    return outcome(security.get_optional_user(http_request(client_id), authorization=bearer(access_token), settings=SETTINGS))


class Lookup(NamedTuple):
    accounts: Tuple[Tuple[str, str], ...]   # (username, user id) of the accounts that exist
    sub: str                                # the token's username; its user id is always u-1
    client_id: Optional[str]                # the clientId header


def given(directory, lookup):
    directory.accounts.clear()
    for username, user_id in lookup.accounts:
        directory.add(username, user_id)
    return token(lookup.sub), lookup.client_id


def sent_for(lookup):
    return lookup.sub if lookup.client_id is None else f"{lookup.client_id}@{lookup.sub}"


# A lookup that finds another account (u-2), and next to it the same accounts and token in a
# lookup that finds the token's own (u-1).
ANOTHER_ACCOUNT = {
    "the username is held by another account": (
        Lookup((("asha", "u-2"),), "asha", INSTITUTE),
        Lookup((("asha", "u-1"),), "asha", INSTITUTE)),
    "no clientId, a username with an '@'": (
        Lookup((("asha", "u-2"), ("x@asha", "u-1")), "x@asha", None),
        Lookup((("asha", "u-2"), ("x@asha", "u-1")), "x@asha", INSTITUTE)),
    "no clientId, an e-mail address as the username": (
        Lookup((("example.com", "u-2"), ("asha@example.com", "u-1")), "asha@example.com", None),
        Lookup((("example.com", "u-2"), ("asha@example.com", "u-1")), "asha@example.com", INSTITUTE)),
    "a clientId with an '@'": (
        Lookup((("asha@example.com", "u-2"), ("example.com", "u-1")), "example.com", "x@asha"),
        Lookup((("asha@example.com", "u-2"), ("example.com", "u-1")), "example.com", INSTITUTE)),
}


# ── the three dependencies of core/security.py, over HTTP ────────────────────

@pytest.mark.parametrize("mode", [None, "enforce", "log", "off"])
@pytest.mark.parametrize("route", ["required", "optional", "pinned"])
def test_the_tokens_own_account_signs_in_in_every_mode(monkeypatch, http, directory, lines, route, mode):
    if mode is not None:
        monkeypatch.setenv(MODE, mode)
    directory.add("asha", "u-1")
    answer = get(http, route, token("asha"), INSTITUTE)
    assert answer.status_code == 200 and answer.json()["user_id"] == "u-1"
    assert directory.lookups == [f"{INSTITUTE}@asha"]
    assert lines(FAILED) == [] and lines(UNUSUAL) == []


@pytest.mark.parametrize("name", ANOTHER_ACCOUNT)
@pytest.mark.parametrize("route, no_sign_in", [
    ("required", (401, {"detail": "Could not validate credentials"})),
    ("optional", (200, {"user_id": None})),
    ("pinned", (401, {"detail": "Could not validate credentials"})),
])
def test_another_account_is_no_sign_in(http, directory, lines, route, no_sign_in, name):
    another, own = ANOTHER_ACCOUNT[name]

    access_token, client_id = given(directory, another)
    refused = get(http, route, access_token, client_id)
    assert (refused.status_code, refused.json()) == no_sign_in
    assert directory.lookups == [sent_for(another)]
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode=enforce path=/ai-service/{route} token_user=u-1 found_user=u-2"]
    # The answer is the one for a token that does not verify.
    rejected = get(http, route, token(another.sub, key=OTHER_KEY), client_id)
    assert (rejected.status_code, rejected.json()) == no_sign_in

    access_token, client_id = given(directory, own)
    accepted = get(http, route, access_token, client_id)
    assert accepted.status_code == 200 and accepted.json()["user_id"] == "u-1"
    assert len(lines(FAILED)) == 1


@pytest.mark.parametrize("name", ANOTHER_ACCOUNT)
@pytest.mark.parametrize("route", ["required", "optional"])
def test_log_mode_signs_in_as_the_account_found_and_writes_the_line(monkeypatch, http, directory, lines, route, name):
    monkeypatch.setenv(MODE, "log")
    another, _ = ANOTHER_ACCOUNT[name]
    access_token, client_id = given(directory, another)
    answer = get(http, route, access_token, client_id)
    assert answer.status_code == 200 and answer.json() == {"user_id": "u-2"}
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode=log path=/ai-service/{route} token_user=u-1 found_user=u-2"]


def test_log_mode_pins_the_account_found(monkeypatch, http, directory, lines):
    monkeypatch.setenv(MODE, "log")
    another, _ = ANOTHER_ACCOUNT["the username is held by another account"]
    access_token, client_id = given(directory, another)
    answer = get(http, "pinned", access_token, client_id)
    assert answer.status_code == 200 and answer.json() == {"user_id": "u-2", "roles": ["ADMIN"]}
    assert lines(FAILED) == ["ACCOUNT_MATCH_FAILED mode=log path=/ai-service/pinned token_user=u-1 found_user=u-2"]


@pytest.mark.parametrize("value, refuses", [
    ("", True), ("off", True), ("false", True), ("0", True), ("logs", True), ("warn", True), ("ENFORCE", True),
    ("log", False), ("LOG", False), (" Log ", False),
])
def test_only_the_value_log_turns_the_refusal_off(monkeypatch, http, directory, value, refuses):
    monkeypatch.setenv(MODE, value)
    another, own = ANOTHER_ACCOUNT["the username is held by another account"]
    access_token, client_id = given(directory, another)
    assert get(http, "required", access_token, client_id).status_code == (401 if refuses else 200)
    assert get(http, "optional", access_token, client_id).json() == {"user_id": None if refuses else "u-2"}
    access_token, client_id = given(directory, own)
    assert get(http, "required", access_token, client_id).json() == {"user_id": "u-1"}


@pytest.mark.parametrize("mode", [None, "log"])
def test_a_username_no_account_holds_is_no_sign_in_and_writes_no_line(monkeypatch, http, directory, lines, mode):
    if mode is not None:
        monkeypatch.setenv(MODE, mode)
    directory.add("asha.rao", "u-1")
    assert get(http, "required", token("asha"), INSTITUTE).status_code == 401
    assert get(http, "optional", token("asha"), INSTITUTE).json() == {"user_id": None}
    assert get(http, "required", token("asha.rao"), INSTITUTE).json() == {"user_id": "u-1"}
    assert lines(FAILED) == []


# ── every other sign-in that goes through the lookup ─────────────────────────

# name: (the sign-in for a token and a clientId, the path its line names)
REQUIRED = {
    "get_current_user": (
        lambda t, c: security.get_current_user(http_request(c), authorization=bearer(t), settings=SETTINGS), PATH),
    "get_pinned_principal": (
        lambda t, c: security.get_pinned_principal(http_request(c), authorization=bearer(t), settings=SETTINGS), PATH),
    "resolve_pinned_principal": (
        lambda t, c: security.resolve_pinned_principal(t, c, SETTINGS), "-"),
    "the MCP principal": (
        lambda t, c: mcp_principal.build_pinned_principal(t, c, SETTINGS), "-"),
    "site assistant staff": (
        lambda t, c: site_assistant.staff_from_request(http_request(c, bearer(t))), PATH),
    "course knowledge staff": (
        lambda t, c: course_knowledge.ck_staff(http_request(c, bearer(t))), PATH),
    "the tutor caller": (
        lambda t, c: tutor_ws._caller(http_request(c), bearer(t), SETTINGS), PATH),
    "institute key, internal token or user": (
        lambda t, c: dependencies.get_institute_id_or_internal_or_user(http_request(c), None, None, bearer(t), SETTINGS),
        PATH),
}
OPTIONAL = {
    "get_optional_user": (
        lambda t, c: security.get_optional_user(http_request(c), authorization=bearer(t), settings=SETTINGS), PATH),
    "site assistant staff, if any": (
        lambda t, c: site_assistant._staff_or_none(http_request(c, bearer(t))), PATH),
}


def signed_in_as(result):
    """The user id a sign-in gave. One dependency returns the institute and the kind of caller instead."""
    return getattr(result, "user_id", result)


def expected(name, user_id):
    return (INSTITUTE, "INSTITUTE") if name == "institute key, internal token or user" else user_id


@pytest.fixture
def settings_everywhere(monkeypatch):
    """The settings for the sign-ins that read them themselves."""
    monkeypatch.setattr(config, "get_settings", lambda: SETTINGS)
    monkeypatch.setattr(course_knowledge, "get_settings", lambda: SETTINGS)


@pytest.mark.parametrize("name", REQUIRED)
def test_a_required_sign_in_refuses_another_account_as_it_refuses_a_rejected_token(
        settings_everywhere, directory, lines, name):
    sign_in, path = REQUIRED[name]

    directory.add("asha", "u-2")
    assert outcome(sign_in(token("asha"), INSTITUTE)) == REJECTED
    assert outcome(sign_in(token("asha", key=OTHER_KEY), INSTITUTE)) == REJECTED
    assert directory.lookups == [f"{INSTITUTE}@asha"]
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode=enforce path={path} token_user=u-1 found_user=u-2"]

    directory.add("asha", "u-1")
    assert signed_in_as(outcome(sign_in(token("asha"), INSTITUTE))) == expected(name, "u-1")
    assert len(lines(FAILED)) == 1


@pytest.mark.parametrize("name", OPTIONAL)
def test_an_optional_sign_in_has_no_user_for_another_account(settings_everywhere, directory, lines, name):
    sign_in, path = OPTIONAL[name]

    directory.add("asha", "u-2")
    assert outcome(sign_in(token("asha"), INSTITUTE)) is None
    assert outcome(sign_in(token("asha", key=OTHER_KEY), INSTITUTE)) is None
    assert directory.lookups == [f"{INSTITUTE}@asha"]
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode=enforce path={path} token_user=u-1 found_user=u-2"]

    directory.add("asha", "u-1")
    assert outcome(sign_in(token("asha"), INSTITUTE)).user_id == "u-1"
    assert len(lines(FAILED)) == 1


@pytest.mark.parametrize("name", [*REQUIRED, *OPTIONAL])
def test_in_log_mode_every_sign_in_gives_the_account_found(monkeypatch, settings_everywhere, directory, lines, name):
    monkeypatch.setenv(MODE, "log")
    sign_in, path = {**REQUIRED, **OPTIONAL}[name]
    directory.add("asha", "u-2")
    assert signed_in_as(outcome(sign_in(token("asha"), INSTITUTE))) == expected(name, "u-2")
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode=log path={path} token_user=u-1 found_user=u-2"]


def test_platform_staff_is_read_from_the_tokens_own_account(directory):
    # SETTINGS names u-staff as platform staff.
    directory.add("dev", "u-staff").add("x@dev", "u-1")
    assert required(token("x@dev"), client_id=None) == REJECTED
    assert optional(token("x@dev"), client_id=None) is None

    own = required(token("x@dev"))
    assert own.user_id == "u-1" and security.is_platform_staff(own) is False
    staff = required(token("dev", user="u-staff"))
    assert staff.user_id == "u-staff" and security.is_platform_staff(staff) is True


def test_the_pin_reads_platform_staff_from_the_tokens_own_account(directory):
    directory.add("dev@example.com", "u-staff").add("example.com", "u-1")
    assert outcome(security.resolve_pinned_principal(token("example.com"), "x@dev", SETTINGS)) == REJECTED
    assert directory.lookups == ["x@dev@example.com"]

    # The token's own account is no member of an institute its token does not list ...
    not_a_member = outcome(security.resolve_pinned_principal(token("example.com"), OTHER_INSTITUTE, SETTINGS))
    assert not_a_member == (403, "User is not a member of the requested institute.")
    # ... and platform staff pass that pin with their own token.
    staff = outcome(security.resolve_pinned_principal(token("dev@example.com", user="u-staff"), OTHER_INSTITUTE, SETTINGS))
    assert (staff.user_id, staff.institute_id, staff.roles) == ("u-staff", OTHER_INSTITUTE, [])


def test_the_planning_role_is_read_from_the_tokens_own_account(directory):
    directory.add("asha", "u-2", authorities=["ADMIN"]).add("x@asha", "u-1", authorities=["STUDENT"])
    learner = token("x@asha", roles=("STUDENT",))
    assert required(learner, client_id=None) == REJECTED

    with pytest.raises(HTTPException) as not_staff:
        engagement_plan._actor(required(learner), None)
    assert not_staff.value.status_code == 403
    assert engagement_plan._actor(required(token("asha", user="u-2")), None) == ("u-2", INSTITUTE, "ADMIN")


def test_sign_ins_that_read_only_the_token_never_take_the_account_from_a_lookup(directory, lines):
    """Who the caller is comes from the token. auth-service is asked whether the login was ended, and nothing else."""
    directory.add("asha", "u-2")
    access_token = token("asha")
    assert security.decode_access_token(access_token)["user"] == "u-1"
    assert security.jwt_institute_roles(bearer(access_token), INSTITUTE) == {"ADMIN"}
    assert directory.requests == []

    app = FastAPI()

    @app.get("/ai-service/chat-agent/caller")
    def chat_caller(caller=Depends(chat_auth.get_chat_caller)):
        return {"user_id": caller.user_id, "institutes": sorted(caller.institute_ids)}

    own = {"user_id": "u-1", "institutes": [INSTITUTE]}
    client = TestClient(app)
    assert client.get("/ai-service/chat-agent/caller", headers={"Authorization": bearer(access_token)}).json() == own
    assert directory.lookups == ["null@asha"]
    # Nothing was refused: the check of the login says in its own line that it learned nothing.
    assert lines(FAILED) == []


def test_without_a_service_secret_nothing_is_asked(directory):
    directory.add("asha", "u-2")
    no_secret = SimpleNamespace(**{**vars(SETTINGS), "client_secret": ""})
    user = asyncio.run(security._verify_and_fetch_user(bearer(token("asha")), INSTITUTE, no_secret))
    assert user.user_id == "u-1" and user.username == "asha"
    assert directory.requests == []


# ── the claim, letter case and JSON types ────────────────────────────────────

@pytest.mark.parametrize("claim", [ABSENT, "", "   ", None, 42, ["u-1"]],
                         ids=["absent", "empty", "blank", "null", "number", "array"])
def test_a_token_without_a_user_id_is_matched_by_its_username(directory, lines, claim):
    """As JwtAuthFilter.issuedTo: the ids are compared only when the token carries one."""
    directory.add("asha", "u-9").add("x@asha", "u-8")
    by_name = verify(token("asha", user=claim))
    assert (by_name.username, by_name.user_id) == ("asha", "u-9")
    assert lines(FAILED) == []

    # Another username is not the token's, with or without an id.
    assert verify(token("x@asha", user=claim), client_id=None) is None
    assert lines(FAILED) == ["ACCOUNT_MATCH_FAILED mode=enforce path=- token_user=- found_user=u-9"]
    own = verify(token("x@asha", user=claim))
    assert (own.username, own.user_id) == ("x@asha", "u-8")


@pytest.mark.parametrize("token_user, found_user", [
    ("u-1", "U-1"), ("U-1", "u-1"), ("u-1a", "u-1A"),
    ("42", 42), ("42", 42.0), ("true", True), ("u-1", ["u-1"]), ("u-1", {"id": "u-1"}), ("u-1", ""),
], ids=["case-1", "case-2", "case-3", "number", "float", "boolean", "array", "object", "empty"])
def test_an_id_in_another_letter_case_or_json_type_is_another_account(directory, lines, token_user, found_user):
    access_token = token("asha", user=token_user)

    directory.answer = {"username": "asha", "userId": found_user}
    assert verify(access_token) is None
    assert required(access_token) == REJECTED
    assert optional(access_token) is None
    assert len(lines(FAILED)) == 1

    directory.answer = {"username": "asha", "userId": token_user}
    assert verify(access_token).user_id == token_user
    assert required(access_token).user_id == token_user
    assert optional(access_token).user_id == token_user
    assert len(lines(FAILED)) == 1


@pytest.mark.parametrize("sub, found_username", [
    ("asha", "Asha"), ("Asha", "asha"), ("asha@example.com", "Asha@Example.com"),
    ("7", 7), ("asha", ["asha"]), ("asha", None), ("asha", ABSENT),
], ids=["case-1", "case-2", "case-3", "number", "array", "null", "absent"])
def test_a_username_in_another_letter_case_or_json_type_is_another_account(directory, lines, sub, found_username):
    access_token = token(sub)

    directory.answer = {"userId": "u-1"} if found_username is ABSENT else {"username": found_username, "userId": "u-1"}
    assert verify(access_token) is None
    assert required(access_token) == REJECTED
    assert optional(access_token) is None
    assert len(lines(FAILED)) == 1

    directory.answer = {"username": sub, "userId": "u-1"}
    assert verify(access_token).username == sub
    assert required(access_token).user_id == "u-1"
    assert len(lines(FAILED)) == 1


def test_characters_the_text_sanitizer_removes_do_not_make_another_username(directory, lines):
    directory.answer = {"username": "\u200basha\u00a0", "userId": "u-1"}
    assert verify(token("asha")).user_id == "u-1"
    directory.answer = {"username": "asha", "userId": "u-1"}
    assert verify(token("asha\ufeff")).user_id == "u-1"
    assert lines(FAILED) == []
    # The id still has to be the token's.
    directory.answer = {"username": "\u200basha\u00a0", "userId": "u-2"}
    assert verify(token("asha")) is None


@pytest.fixture
def every_sign_in(settings_everywhere, http):
    """
    Sends a token through every sign-in, the three dependencies also over HTTP, and says who is
    signed in by all of them: a user id, or None when each answers it like a token that does not verify.
    """
    def who(access_token):
        found = set()
        for name, (sign_in, _) in {**REQUIRED, **OPTIONAL}.items():
            result = outcome(sign_in(access_token, INSTITUTE))
            nobody = None if name in OPTIONAL else REJECTED
            found.add(None if result == nobody else "u-1" if signed_in_as(result) == expected(name, "u-1") else result)
        for route in ("required", "pinned", "optional"):
            answer = get(http, route, access_token, INSTITUTE)
            nobody = (200, {"user_id": None}) if route == "optional" else (401, {"detail": "Could not validate credentials"})
            found.add(None if (answer.status_code, answer.json()) == nobody else answer.json().get("user_id", answer.text))
        assert len(found) == 1, found
        return found.pop()

    return who


NO_USER_ID = "Auth Service answered without a user id for user u-1"


def of_the_sign_in(caplog, text):
    """The lines of core/security.py that begin with this text."""
    return [r.getMessage() for r in caplog.records
            if r.name == security.__name__ and r.getMessage().startswith(text)]


@pytest.mark.parametrize("answer", [{"username": "asha"}, {"username": "asha", "userId": None}], ids=["absent", "null"])
@pytest.mark.parametrize("mode", [None, "log"])
def test_an_answer_without_a_user_id_signs_nobody_in(monkeypatch, every_sign_in, directory, lines, caplog, mode, answer):
    """The comparison passes on the username, as in JwtAuthFilter.issuedTo; a caller needs a user id."""
    if mode is not None:
        monkeypatch.setenv(MODE, mode)
    directory.answer = answer
    assert every_sign_in(token("asha")) is None
    assert lines(FAILED) == []
    assert set(of_the_sign_in(caplog, "Auth Service")) == {NO_USER_ID}

    caplog.clear()
    directory.answer = {"username": "asha", "userId": "u-1"}
    assert every_sign_in(token("asha")) == "u-1"
    assert of_the_sign_in(caplog, "Auth Service") == []


@pytest.mark.parametrize("answer", [
    {"username": "asha", "userId": 42}, {"username": "asha", "userId": ["u-1"]}, {"username": "asha", "userId": True},
    {}, [], ["u-1"], "asha", 7, None,
], ids=["number", "array", "boolean", "no field", "an empty array", "an array", "text", "a number", "null"])
def test_log_mode_builds_no_caller_from_an_answer_without_a_user_id_in_text(
        monkeypatch, every_sign_in, directory, lines, caplog, answer):
    monkeypatch.setenv(MODE, "log")
    directory.raw = 200, json.dumps(answer).encode()
    assert every_sign_in(token("asha")) is None
    assert len(lines(FAILED)) == 1 and lines(FAILED)[0].startswith("ACCOUNT_MATCH_FAILED mode=log ")
    assert set(of_the_sign_in(caplog, "Auth Service")) == {NO_USER_ID}


@pytest.mark.parametrize("body", [b"", b"<html></html>", b"{", b"\xff\xfe"], ids=["empty", "html", "cut off", "bytes"])
@pytest.mark.parametrize("mode", [None, "log"])
def test_an_answer_that_is_not_json_signs_nobody_in(monkeypatch, http, directory, lines, caplog, mode, body):
    if mode is not None:
        monkeypatch.setenv(MODE, mode)
    directory.raw = 200, body
    access_token = token("asha")
    assert required(access_token) == REJECTED and optional(access_token) is None
    for route in ("required", "pinned"):
        assert get(http, route, access_token, INSTITUTE).status_code == 401
    assert outcome(security.resolve_pinned_principal(access_token, INSTITUTE, SETTINGS)) == REJECTED
    assert lines(FAILED) == []
    assert set(of_the_sign_in(caplog, "Auth Service")) == {"Auth Service answered without JSON for user u-1"}
    # The MCP server is told that auth-service could not answer: it says nothing about the token it keeps.
    with pytest.raises(security.AuthServiceUnavailable):
        asyncio.run(mcp_principal.build_pinned_principal(access_token, INSTITUTE, SETTINGS))


# ── the order ────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("mode", [None, "log"])
def test_the_account_is_compared_before_its_ended_logins_are_read(monkeypatch, every_sign_in, directory, lines, caplog, mode):
    """Another account's answer that names this very login among its ended ones: it is another account."""
    if mode is not None:
        monkeypatch.setenv(MODE, mode)
    caplog.set_level(logging.INFO, logger=security.__name__)
    access_token = token("asha", iat=1_790_000_000)
    ended = {"endedLogins": [security._login_key(access_token)], "loginsValidAfter": 1_790_000_060_000}
    directory.answer = {"username": "ravi", "userId": "u-2", **ended}
    assert every_sign_in(access_token) is None
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode={mode or 'enforce'} path={PATH} token_user=u-1 found_user=u-2"]
    # In log mode the answer is used, its ended logins too; nothing is kept from it.
    assert bool(of_the_sign_in(caplog, "Login was ended")) is (mode == "log")
    assert len(security._ended_logins) == 0

    # The same ended login on the token's own account.
    caplog.clear()
    directory.answer = {"username": "asha", "userId": "u-1", **ended}
    assert every_sign_in(access_token) is None
    assert lines(FAILED) == []
    assert set(of_the_sign_in(caplog, "Login was ended")) == {"Login was ended before its token ran out (user=u-1)"}


# ── what is written about a lookup ───────────────────────────────────────────

@pytest.mark.parametrize("client_id, status", [(INSTITUTE, 511), (INSTITUTE, 403), (None, 511)])
def test_a_refused_lookup_is_written_with_the_user_id_only(directory, caplog, client_id, status):
    caplog.set_level(logging.DEBUG, logger=security.__name__)
    directory.raw = status, json.dumps({"url": f"http://auth.test{USER_ROUTE}", "ex": "a reason"}).encode()
    access_token = token("asha@example.com", username="asha@example.com", fullname="A Person")
    assert required(access_token, client_id) == REJECTED
    (written,) = of_the_sign_in(caplog, "Auth Service returned")
    assert written.startswith(f"Auth Service returned {status} for user u-1: ") and "a reason" in written
    said = "\n".join(r.getMessage() for r in caplog.records if r.name == security.__name__)
    for private in ("asha", "example.com", "Person", INSTITUTE, access_token):
        assert private not in said
    nameless = token("asha", user=ABSENT)
    assert verify(nameless, client_id) is None
    assert of_the_sign_in(caplog, "Auth Service returned")[1].startswith(f"Auth Service returned {status} for user -: ")


# ── the lines ────────────────────────────────────────────────────────────────

def test_the_lines_carry_ids_and_the_path_only(http, directory, lines):
    directory.add("asha@example.com", "u-2").add("example.com", "u-1")
    access_token = token("example.com", username="example.com", fullname="A Person")
    assert get(http, "required", access_token, "x@asha").status_code == 401
    written = lines(FAILED) + lines(UNUSUAL)
    assert written == [
        "ACCOUNT_MATCH_FAILED mode=enforce path=/ai-service/required token_user=u-1 found_user=u-2",
        "LOOKUP_CLIENT_ID_UNUSUAL kind=shape path=/ai-service/required",
    ]
    for line in written:
        for private in ("asha", "example.com", "x@", "Person", access_token, SETTINGS.client_secret):
            assert private not in line


def test_one_line_for_a_token_user_while_every_request_is_refused(http, directory, lines):
    directory.add("asha", "u-2")
    for _ in range(3):
        assert get(http, "required", token("asha"), INSTITUTE).status_code == 401
    assert get(http, "optional", token("asha"), INSTITUTE).json() == {"user_id": None}
    assert get(http, "pinned", token("asha"), INSTITUTE).status_code == 401
    assert len(directory.requests) == 5
    assert lines(FAILED) == ["ACCOUNT_MATCH_FAILED mode=enforce path=/ai-service/required token_user=u-1 found_user=u-2"]

    assert get(http, "required", token("asha", user="u-3"), INSTITUTE).status_code == 401
    assert lines(FAILED)[1:] == ["ACCOUNT_MATCH_FAILED mode=enforce path=/ai-service/required token_user=u-3 found_user=u-2"]


@pytest.mark.parametrize("client_id, kind, sent", [
    (None, "missing", "asha"), ("", "missing", "asha"),
    ("inst-1", "shape", "inst-1@asha"), (INSTITUTE.upper(), "shape", f"{INSTITUTE.upper()}@asha"),
    (f" {INSTITUTE}", "shape", f" {INSTITUTE}@asha"),
])
@pytest.mark.parametrize("mode", [None, "log"])
def test_an_unusual_client_id_is_noted_and_changes_no_answer(monkeypatch, directory, lines, mode, client_id, kind, sent):
    if mode is not None:
        monkeypatch.setenv(MODE, mode)
    directory.answer = {"username": "asha", "userId": "u-1"}
    user = verify(token("asha"), client_id)
    assert (user.user_id, user.institute_id) == ("u-1", client_id)
    assert directory.lookups == [sent]
    assert lines(UNUSUAL) == [f"LOOKUP_CLIENT_ID_UNUSUAL kind={kind} path=-"]
    assert lines(FAILED) == []


def test_a_request_without_a_client_id_is_noted_with_its_path(http, directory, lines):
    directory.add("asha", "u-1")
    assert get(http, "required", token("asha"), None).status_code == 401
    assert get(http, "optional", token("asha"), None).json() == {"user_id": None}
    assert directory.lookups == ["asha", "asha"]
    assert lines(UNUSUAL) == ["LOOKUP_CLIENT_ID_UNUSUAL kind=missing path=/ai-service/required"]
    assert lines(FAILED) == []
    assert get(http, "required", token("asha"), INSTITUTE).json() == {"user_id": "u-1"}


def test_what_the_lookup_sends(directory):
    directory.add("asha", "u-1")
    assert verify(token("asha")).user_id == "u-1"
    (sent,) = directory.requests
    assert sent.method == "GET"
    assert (sent.url.scheme, sent.url.host, sent.url.path) == ("http", "auth.test", USER_ROUTE)
    assert dict(sent.url.params) == {"userName": f"{INSTITUTE}@asha", "serviceName": "ai_service"}
    assert (sent.headers["clientName"], sent.headers["Signature"]) == ("ai_service", "secret")
