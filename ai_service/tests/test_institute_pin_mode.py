"""
The routes that act on the institute they name (core/institute_pin.py): auth-service is asked
about that institute, and a role counts there while auth-service says it is held.

AI_INSTITUTE_PIN_MODE=log (the default) serves every request as it would be without the
comparison and writes AI_INSTITUTE_HEADER_DIFFERS or AI_ROLE_NOT_LIVE; enforce applies it. Every
one of these routes is driven through the real app: its sign-in, its role check and its handler
are real, the database is one that cannot be used. So a request that got past the role check
ends in some other answer than 401 or 403. auth-service is the scripted stand-in of
test_ended_login_check.py.
"""
from __future__ import annotations

import asyncio
import inspect
import json
import re
import sys
from pathlib import Path
from types import SimpleNamespace

import httpx
import pytest
from fastapi import Depends, FastAPI, Header
from fastapi.routing import APIRoute
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from test_ended_login_check import INST, USER, USERNAME, _logged_out, _token, auth  # noqa: E402,F401

from app import config  # noqa: E402
from app.app_factory import create_app  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.core import account_match, caller_rules, institute_pin, recent_keys, security  # noqa: E402
from app.db import db_dependency  # noqa: E402
from app.dependencies import get_ai_chat_service  # noqa: E402
from app.routers import credits  # noqa: E402

BASE = "/ai-service"
OTHER = "inst-2"
HELD_HERE = f"{INST}@{USERNAME}"
NOT_A_MEMBER = (403, {"detail": "You are not a member of this institute."})
NOT_AN_ADMIN = (403, {"detail": "Only institute admins can do this."})
DIFFERS = "AI_INSTITUTE_HEADER_DIFFERS"
NOT_LIVE = "AI_ROLE_NOT_LIVE"

# What a request needs besides the institute, by method and path without the service prefix. The
# institute is INST in the path; in the query and the body it is added where a route reads it there.
IN_QUERY = {("GET", "/credits/v1/estimate"): {"request_type": "content"}, ("GET", "/credits/v2/me/usage"): {}}
IN_BODY = {
    ("POST", "/institute/api-keys/generate"): {},
    ("POST", "/credits/v1/check"): {"request_type": "content"},
    ("POST", "/credits/v1/estimate-tool"): {"tool_key": "assessment"},
    ("POST", "/chat/v1/ask"): {"prompt": "What is a prime number?"},
}
LIMITS = "/credits/v2/institutes/{institute_id}/limits"
BODIES = {
    ("PUT", LIMITS + "/policy"): {"mode": "OFF", "reason": "test"},
    ("POST", LIMITS + "/rows"): {"subject_kind": "INSTITUTE", "scope_kind": "ALL", "period": "DAY", "metric": "CREDITS",
                                 "reason": "test"},
    ("PATCH", LIMITS + "/rows/{row_id}"): {"hard_limit": 1, "reason": "test"},
    ("POST", LIMITS + "/preview"): {},
    ("POST", "/api-keys/v1/institute/{institute_id}"): {},
    ("PUT", "/api-keys/v1/institute/{institute_id}"): {},
}


def admin_token(**claims):
    return _token(**{"roles": ("ADMIN",), **claims})


def two_institutes(here=("ADMIN",), there=("ADMIN",)):
    return {INST: {"roles": list(here)}, OTHER: {"roles": list(there)}}


class _NoDatabase:
    """Whatever a handler does with it fails: the request got past the role check."""

    def __getattr__(self, name):
        raise RuntimeError(f"the database was asked for {name}")


class _Chat:
    async def generate_chat_response(self, request, db_session=None):
        return {"content": "A prime number has two divisors."}


@pytest.fixture(scope="module")
def app():
    return create_app()


def _signs_in(route):
    return {security.get_current_user, security.get_optional_user} & set(caller_rules._calls(route.dependant))


@pytest.fixture(scope="module")
def routes(app):
    """(method, path without the prefix, route) of every route that depends on acts_on_institute."""
    return sorted(((method, route.path.removeprefix(BASE), route) for route in app.routes if isinstance(route, APIRoute)
                   and institute_pin.acts_on_institute in set(caller_rules._calls(route.dependant))
                   for method in route.methods), key=lambda one: one[:2])


@pytest.fixture
def ask(app, auth, monkeypatch):  # noqa: F811
    """Sends one request to the app; the answer as (status, body), and the lookups it made."""
    auth.held = {(INST, USERNAME): ["ADMIN", "CREATE_COURSE"], (OTHER, USERNAME): ["ADMIN"]}
    auth.settings.internal_service_token = "service-token"
    auth.settings.internal_service_token_accept = None
    monkeypatch.setattr(config, "get_settings", lambda: auth.settings)
    monkeypatch.setattr(credits, "get_settings", lambda: auth.settings)
    _nothing_written_yet(monkeypatch)
    monkeypatch.setattr(app, "dependency_overrides", {
        get_settings: lambda: auth.settings, db_dependency: _NoDatabase, get_ai_chat_service: _Chat})
    client = TestClient(app, raise_server_exceptions=False)

    def send(method, path, token=None, client_id=INST, institute=INST, headers=None, query=None, body=None):
        before = len(auth.requests)
        headers = dict(headers or {})
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if client_id:
            headers["clientId"] = client_id
        named = {"institute_id": institute} if institute else {}
        if query is None:
            query = {**IN_QUERY[method, path], **named} if (method, path) in IN_QUERY else {}
        if body is None:
            body = {**IN_BODY[method, path], **named} if (method, path) in IN_BODY else BODIES.get((method, path))
        url = BASE + path.replace("{institute_id}", str(institute)).replace("{user_id}", USER)
        url = url.replace("{key_id}", "key-1").replace("{row_id}", "0b0e7c1e-0000-4000-8000-000000000001")
        if path.endswith("/rows/{row_id}") and method == "DELETE":
            query = {"reason": "test"}
        response = client.request(method, url, params=query, headers=headers, **({} if body is None else {"json": body}))
        text = re.sub(r"\(ref \w+\)", "(ref)", response.text)     # the number is new in every answer
        try:
            answer = json.loads(text)
        except ValueError:
            answer = text
        return (response.status_code, answer), auth.lookups[before:]

    return send


def _nothing_written_yet(monkeypatch):
    """An empty record for each one the module has: two lines with one record would still have one."""
    empty = {}
    for name in ("_header_lines", "_role_lines"):
        in_use = getattr(institute_pin, name)
        monkeypatch.setattr(institute_pin, name, empty.setdefault(in_use, recent_keys.RecentKeys(in_use.seconds, in_use.limit)))


def _lines(caplog):
    return [r.getMessage() for r in caplog.records if r.getMessage().startswith((DIFFERS, NOT_LIVE))]


def _line(word, path, tail=""):
    return f"{word} route={BASE}{path} user={USER}{tail}"


def _served(answer):
    return answer[0] not in (401, 403)


def _each(ask, routes, caplog, monkeypatch, token, client_id=INST):
    """Every route asked once, each as the first request of its hour: (method, path, answer, lookups, lines)."""
    for method, path, _ in routes:
        _nothing_written_yet(monkeypatch)
        caplog.clear()
        answer, lookups = ask(method, path, token, client_id)
        yield method, path, answer, lookups, _lines(caplog)


# ── which routes ─────────────────────────────────────────────────────────────

ROLE_HELPERS = {security.require_institute_member, security.jwt_institute_roles}


def _reads_a_role(function, seen):
    """Whether the function, or a function of a router module that it calls, names one of ROLE_HELPERS."""
    function = inspect.unwrap(function)
    code = getattr(function, "__code__", None)
    if code is None or function in seen:
        return False
    seen.add(function)
    named = [function.__globals__.get(name) for name in code.co_names]
    named += [getattr(module, name, None) for module in named if inspect.ismodule(module)
              and module.__name__.startswith("app.") for name in code.co_names]
    named = [n for n in named if inspect.isfunction(n)]
    return any(n in ROLE_HELPERS for n in named) or any(
        _reads_a_role(n, seen) for n in named if n.__module__.startswith("app.routers."))


def test_every_route_that_signs_in_and_reads_a_role_acts_on_its_institute(app, routes):
    """A route that is added needs the dependency when its role check is about an institute the request names."""
    reading = set()
    for route in app.routes:
        if isinstance(route, APIRoute) and _signs_in(route):
            calls = [route.endpoint, *caller_rules._calls(route.dependant)]
            if any(_reads_a_role(call, set()) for call in calls if call not in _signs_in(route)):
                reading |= {(method, route.path.removeprefix(BASE)) for method in route.methods}
    assert reading == {(method, path) for method, path, _ in routes}
    assert len(reading) == 34


def test_the_institute_is_known_before_the_sign_in(routes):
    for method, path, route in routes:
        calls = list(caller_rules._calls(route.dependant))
        assert calls.index(institute_pin.acts_on_institute) < min(calls.index(c) for c in _signs_in(route)), (method, path)


def test_the_requests_of_this_file_name_the_institute_where_the_route_reads_it(routes):
    for method, path, route in routes:
        in_path = "institute_id" in {p.name for p in route.dependant.path_params}
        in_query = "institute_id" in {p.name for p in route.dependant.query_params}
        assert [in_path, in_query, not (in_path or in_query)] == [
            "{institute_id}" in path, (method, path) in IN_QUERY, (method, path) in IN_BODY], (method, path)
        assert not in_query or method == "GET", (method, path)


# ── enforce ──────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("client_id", [INST, OTHER, "inst-made-up", None])
def test_a_role_that_is_not_held_any_more_opens_nothing_under_enforce(ask, routes, auth, caplog, monkeypatch, client_id):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held[INST, USERNAME] = []
    token = admin_token(authorities=two_institutes())
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, token, client_id):
        assert answer == NOT_A_MEMBER, (method, path)
        assert lookups == [HELD_HERE], (method, path)       # one, about the institute of the route
        differs = [] if client_id == INST else [_line(DIFFERS, path, "" if client_id else " header=missing")]
        assert lines == differs + [_line(NOT_LIVE, path)], (method, path)


@pytest.mark.parametrize("client_id", [INST, OTHER, "inst-made-up", None])
def test_a_role_that_is_held_is_served_whatever_the_header_names(ask, routes, auth, caplog, monkeypatch, client_id):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    token = admin_token(authorities=two_institutes())
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, token, client_id):
        assert _served(answer), (method, path, answer)
        assert lookups == [HELD_HERE], (method, path)
        assert lines == ([] if client_id == INST else [_line(DIFFERS, path, "" if client_id else " header=missing")])


@pytest.mark.parametrize("client_id", [OTHER, None])
def test_a_member_switched_off_there_is_not_signed_in(ask, routes, auth, caplog, monkeypatch, client_id):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.switched_off.add((INST, USERNAME))
    token = admin_token(authorities=two_institutes())
    for method, path, answer, lookups, _ in _each(ask, routes, caplog, monkeypatch, token, client_id):
        assert answer[0] == 401 and lookups == [HELD_HERE], (method, path)


def _admin_routes(ask, routes):
    """The routes a member without the ADMIN role is refused on, whatever the switch says."""
    return {(method, path) for method, path, _ in routes
            if ask(method, path, _token(roles=("TEACHER",)))[0][0] == 403}


def test_a_role_that_was_lowered_counts_as_what_it_is_now(ask, routes, auth, caplog, monkeypatch):  # noqa: F811
    """The token says ADMIN and TEACHER, the account is a TEACHER now."""
    auth.held[INST, USERNAME] = ["TEACHER"]
    for_admins = _admin_routes(ask, routes)
    assert 15 < len(for_admins) < len(routes)
    auth.settings.ai_institute_pin_mode = "enforce"
    for roles in (("ADMIN", "TEACHER"), ("ADMIN",)):
        for method, path, answer, _, lines in _each(ask, routes, caplog, monkeypatch, _token(roles=roles)):
            assert lines == [_line(NOT_LIVE, path)], (method, path)
            if (method, path) not in for_admins:
                assert _served(answer) or (roles == ("ADMIN",) and answer[0] == 403), (method, path, answer)
            elif path.endswith("/export"):
                assert answer[0] == 403, (method, path)
            else:
                assert answer == NOT_AN_ADMIN, (method, path)


def test_the_roles_of_the_answer_never_add_to_the_token(ask, routes, auth, caplog, monkeypatch):  # noqa: F811
    auth.held[INST, USERNAME] = ["TEACHER", "ADMIN"]
    expected = {}
    for mode in ("log", "enforce"):
        auth.settings.ai_institute_pin_mode = mode
        for method, path, answer, _, lines in _each(ask, routes, caplog, monkeypatch, _token(roles=("TEACHER",))):
            assert expected.setdefault((method, path), answer) == answer, (method, path)
            assert lines == [], (method, path)


# ── log ──────────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("client_id", [INST, OTHER, "inst-made-up", None])
@pytest.mark.parametrize("held", [["ADMIN"], ["TEACHER"], []])
def test_nothing_changes_under_log(ask, routes, auth, caplog, monkeypatch, client_id, held):  # noqa: F811
    """The answer and the lookup are those of the same request when no route says which institute it acts on."""
    auth.held[INST, USERNAME] = held
    token = admin_token(authorities=two_institutes())
    with monkeypatch.context() as without:
        without.setattr(institute_pin, "_ACTS_ON", "nothing is left under this key")
        without.setattr(institute_pin, "begin", lambda _request: institute_pin._acting.set(None))
        expected = {(m, p): (a, l) for m, p, a, l, lines in _each(ask, routes, caplog, without, token, client_id) if not lines}
    assert len(expected) == 34
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, token, client_id):
        assert (answer, lookups) == expected[method, path], (method, path)
        assert lookups == [f"{client_id}@{USERNAME}" if client_id else USERNAME], (method, path)
        assert _served(answer) is bool(client_id), (method, path)     # no institute in the lookup: no answer
        if client_id == INST:
            assert lines == ([] if held == ["ADMIN"] else [_line(NOT_LIVE, path)]), (method, path)
        else:
            assert lines == [_line(DIFFERS, path, "" if client_id else " header=missing")], (method, path)


@pytest.mark.parametrize("mode", ["log", "enforce"])
@pytest.mark.parametrize("blank", [{"clientId": ""}, {"client_id": ""}, {"clientId": "", "client_id": ""}], ids=str)
def test_a_client_id_header_without_a_value_counts_as_missing(ask, routes, auth, caplog, monkeypatch, blank, mode):  # noqa: F811
    """The answer, the lookup and the line of a request without the header."""
    auth.settings.ai_institute_pin_mode = mode
    token = admin_token(authorities=two_institutes())
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, token, None):
        assert lines == [_line(DIFFERS, path, " header=missing")], (method, path)
        _nothing_written_yet(monkeypatch)
        caplog.clear()
        assert ask(method, path, token, None, headers=blank) == (answer, lookups), (method, path)
        assert _lines(caplog) == lines, (method, path)


def test_a_line_about_the_header_does_not_stand_in_for_the_one_about_the_role(ask, auth, caplog):  # noqa: F811
    """One user on one route within the hour: another institute in the header, then a role that is not held."""
    path = "/credits/v1/institutes/{institute_id}/transactions"
    auth.held[INST, USERNAME] = []
    token = admin_token(authorities=two_institutes())
    for client_id in (OTHER, INST, OTHER, INST):
        ask("GET", path, token, client_id)
    assert _lines(caplog) == [_line(DIFFERS, path), _line(NOT_LIVE, path)]


@pytest.mark.parametrize("value", ["", None, "off", "enforced", "log,enforce", True, "unset"])
def test_a_value_that_is_not_enforce_reads_as_log(ask, auth, caplog, value):  # noqa: F811
    if value != "unset":
        auth.settings.ai_institute_pin_mode = value
    auth.held[INST, USERNAME] = []
    path = "/credits/v1/institutes/{institute_id}/transactions"
    answer, lookups = ask("GET", path, admin_token())
    assert _served(answer) and lookups == [HELD_HERE] and _lines(caplog) == [_line(NOT_LIVE, path)]
    auth.settings.ai_institute_pin_mode = " Enforce "
    assert ask("GET", path, admin_token())[0] == NOT_A_MEMBER


# ── who is not affected ──────────────────────────────────────────────────────

INTERNAL = {"X-Internal-Service-Token": "service-token"}


def _taking_the_service_token(routes):
    return [(method, path) for method, path, route in routes
            if security.get_optional_user in set(caller_rules._calls(route.dependant))]


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_our_own_services_are_served_first(ask, routes, auth, caplog, mode):  # noqa: F811
    auth.settings.ai_institute_pin_mode = mode
    auth.held = {}
    internal = _taking_the_service_token(routes)
    assert len(internal) == 6
    for method, path in internal:
        for token, lookups in ((None, []), (admin_token(), [HELD_HERE])):
            answer = ask(method, path, token, headers=INTERNAL)
            assert _served(answer[0]) and answer[1] == lookups, (method, path)
        assert ask(method, path, None, None)[0] == (401, {"detail": "Authentication required."}), (method, path)
        # A value that is not the service token opens nothing and takes nothing away from the check.
        refused = ask(method, path, admin_token(), headers={"X-Internal-Service-Token": "another"})[0]
        assert refused == NOT_A_MEMBER if mode == "enforce" else _served(refused), (method, path)


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_platform_staff_are_answered_the_same_in_both_modes(ask, routes, auth, caplog, monkeypatch, mode):  # noqa: F811
    auth.settings.super_admin_user_ids = f"someone-else,{USER}"
    auth.settings.ai_institute_pin_mode = mode
    auth.held = {}
    listed, unlisted = admin_token(), admin_token(authorities={})
    by_id = set()
    for client_id in (INST, OTHER, None):
        for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, listed, client_id):
            assert _served(answer) is bool(client_id) and lines == [], (method, path)
            assert lookups == [f"{client_id}@{USERNAME}" if client_id else USERNAME], (method, path)
    for method, path, answer, _, lines in _each(ask, routes, caplog, monkeypatch, unlisted):
        assert lines == [] and (_served(answer) or answer == NOT_A_MEMBER), (method, path)
        by_id |= {(method, path)} if _served(answer) else set()
    assert len(by_id) == 10     # the limits, the plan and the chat let platform staff in by their id


def test_a_token_without_a_user_claim_is_platform_staff_by_the_answer(ask, auth, caplog):  # noqa: F811
    from test_ended_login_check import NO_CLAIM
    auth.settings.super_admin_user_ids = USER
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held = {}
    assert _served(ask("GET", "/credits/v1/institutes/{institute_id}/usage", admin_token(user=NO_CLAIM))[0])
    assert _lines(caplog) == []


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_somebody_who_is_not_a_member_is_refused_by_the_token(ask, routes, auth, caplog, monkeypatch, mode):  # noqa: F811
    """auth-service is not asked about an institute the token does not list."""
    auth.settings.ai_institute_pin_mode = mode
    token = admin_token(authorities={OTHER: {"roles": ["ADMIN"]}})
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, token, OTHER):
        assert answer == NOT_A_MEMBER and lookups == [f"{OTHER}@{USERNAME}"] and lines == [], (method, path)


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_request_that_names_no_institute_is_signed_in_under_its_header(ask, routes, auth, caplog, monkeypatch, mode):  # noqa: F811
    auth.settings.ai_institute_pin_mode = mode
    auth.held = {}
    optional = [("GET", "/credits/v1/estimate"), ("POST", "/credits/v1/estimate-tool"), ("POST", "/chat/v1/ask")]
    for method, path in optional:
        for institute in (None, ""):
            answer, lookups = ask(method, path, admin_token(), OTHER, institute=institute)
            assert _served(answer) and lookups == [f"{OTHER}@{USERNAME}"], (method, path)
    assert _lines(caplog) == []


@pytest.mark.parametrize("mode", ["log", "enforce"])
@pytest.mark.parametrize("fault", [httpx.ReadTimeout("timed out"), httpx.ConnectError("no route"),
                                   httpx.Response(503, text="unavailable"), httpx.Response(200, json=[])],
                         ids=["timeout", "no-route", "503", "not-a-user"])
def test_an_auth_service_without_an_answer_gives_the_answer_it_gave(ask, routes, auth, caplog, monkeypatch, mode, fault):  # noqa: F811
    auth.settings.ai_institute_pin_mode = mode
    auth.fault = fault
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, admin_token()):
        assert answer[0] == 401 and lookups == [HELD_HERE] and lines == [], (method, path)


def test_an_ended_login_is_not_signed_in(ask, routes, auth, caplog, monkeypatch):  # noqa: F811
    token = admin_token(authorities=two_institutes())
    auth.accounts[USERNAME].update(_logged_out(token))
    for mode in ("log", "enforce"):
        auth.settings.ai_institute_pin_mode = mode
        for method, path, answer, lookups, _ in _each(ask, routes, caplog, monkeypatch, token, OTHER):
            assert answer[0] == 401 and len(lookups) == 1, (method, path)


@pytest.mark.parametrize("how", ["no-list", "another-account", "no-lookup"])
def test_the_token_decides_where_nothing_is_known(ask, routes, auth, caplog, monkeypatch, how):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    if how == "no-list":
        auth.accounts[USERNAME]["authorities"] = None
    elif how == "another-account":
        monkeypatch.setenv(account_match.MODE_ENV, "log")
        auth.accounts[USERNAME]["userId"] = "user-9"
        auth.held = {}
    else:
        auth.settings.client_secret = None
    for method, path, answer, lookups, lines in _each(ask, routes, caplog, monkeypatch, admin_token()):
        assert _served(answer) and lines == [], (method, path, answer)
        assert lookups == ([] if how == "no-lookup" else [HELD_HERE]), (method, path)


def test_other_routes_are_signed_in_under_their_header(ask, auth, caplog):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held = {}
    answer, lookups = ask("GET", "/auth-test/me", admin_token(authorities=two_institutes()), OTHER,
                          query={"institute_id": INST})
    assert answer[0] == 200 and lookups == [f"{OTHER}@{USERNAME}"] and _lines(caplog) == []


# ── how the institute is found ───────────────────────────────────────────────

def test_the_institute_is_the_one_the_handler_acts_on(ask, auth):  # noqa: F811
    """What a route does not read does not count: a query on a route with a body, the first of two values."""
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held[INST, USERNAME] = []
    token = admin_token(authorities=two_institutes())
    for method, path in IN_BODY:
        assert ask(method, path, token, OTHER, query={"institute_id": OTHER}) == (NOT_A_MEMBER, [HELD_HERE]), path
    assert ask("GET", "/credits/v1/estimate", token, OTHER, query=[
        ("request_type", "content"), ("institute_id", OTHER), ("institute_id", INST)]) == (NOT_A_MEMBER, [HELD_HERE])
    path = "/credits/v1/institutes/{institute_id}/balance"
    assert ask("GET", path, token, OTHER, query={"institute_id": OTHER}) == (NOT_A_MEMBER, [HELD_HERE])


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_body_the_route_does_not_take_is_answered_by_its_validation(ask, app, auth, mode):  # noqa: F811
    auth.settings.ai_institute_pin_mode = mode
    client = TestClient(app, raise_server_exceptions=False)
    headers = {"Authorization": f"Bearer {admin_token()}", "clientId": INST}
    for content in (b"", b"[]", b'"inst-1"', b"{", b'{"institute_id": 7}', b'{"institute_id": null}'):
        answer = client.post(f"{BASE}/institute/api-keys/generate", content=content,
                             headers={**headers, "Content-Type": "application/json"})
        assert answer.status_code == 422, content


def test_a_role_check_about_another_institute_than_the_one_asked_about(auth, caplog, monkeypatch):  # noqa: F811
    """A route that names one institute and compares another: nothing is known there, so it does not count."""
    _nothing_written_yet(monkeypatch)
    app = FastAPI()
    app.dependency_overrides[get_settings] = lambda: auth.settings

    @app.get("/keys/{institute_id}", dependencies=[Depends(institute_pin.acts_on_institute)])
    def keys(institute_id: str, _user=Depends(security.get_current_user), authorization: str = Header(None)):
        return {"roles": sorted(security.jwt_institute_roles(authorization, OTHER) or [])}

    auth.held = {(INST, USERNAME): ["ADMIN"], (OTHER, USERNAME): ["ADMIN"]}
    headers = {"Authorization": f"Bearer {admin_token(authorities=two_institutes())}", "clientId": INST}
    for mode, roles in (("log", ["ADMIN"]), ("enforce", [])):
        _nothing_written_yet(monkeypatch)
        caplog.clear()
        auth.settings.ai_institute_pin_mode = mode
        assert TestClient(app).get(f"/keys/{INST}", headers=headers).json() == {"roles": roles}
        assert _lines(caplog) == [f"{DIFFERS} route=/keys/{{institute_id}} user={USER}"]


def test_the_signed_in_user_carries_the_institute_that_was_asked_about(auth, monkeypatch):  # noqa: F811
    _nothing_written_yet(monkeypatch)
    app = FastAPI()
    app.dependency_overrides[get_settings] = lambda: auth.settings

    @app.get("/keys/{institute_id}", dependencies=[Depends(institute_pin.acts_on_institute)])
    def keys(user=Depends(security.get_current_user)):
        return {"institute": user.institute_id}

    headers = {"Authorization": f"Bearer {admin_token(authorities=two_institutes())}", "clientId": OTHER}
    for mode, institute in (("log", OTHER), ("enforce", INST)):
        auth.settings.ai_institute_pin_mode = mode
        assert TestClient(app).get(f"/keys/{INST}", headers=headers).json() == {"institute": institute}
        assert auth.lookups[-1] == f"{institute}@{USERNAME}"


def test_role_names_are_compared_in_one_form(ask, auth, caplog):  # noqa: F811
    """The token has the name as the institute wrote it, auth-service answers it in upper case."""
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held[INST, USERNAME] = ["Front Desk", "co-ordinator"]
    token = _token(roles=("Front Desk", "Co-Ordinator"))
    assert _served(ask("GET", "/credits/v1/institutes/{institute_id}/usage-by-user", token)[0])
    assert _lines(caplog) == []


def test_a_learner_keeps_their_own_usage_and_the_tutor(ask, auth, caplog):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held[INST, USERNAME] = ["STUDENT"]
    for method, path in (("GET", "/credits/v2/me/usage"), ("POST", "/chat/v1/ask")):
        assert _served(ask(method, path, _token())[0]), path
    assert ask("GET", "/institute/api-keys/{institute_id}", _token())[0] == NOT_AN_ADMIN
    assert _lines(caplog) == []


def test_two_requests_in_one_task_do_not_share_an_institute(app, ask, auth, caplog):  # noqa: F811
    auth.settings.ai_institute_pin_mode = "enforce"
    auth.held = {(OTHER, USERNAME): ["ADMIN"]}
    headers = {"Authorization": f"Bearer {admin_token(authorities=two_institutes())}", "clientId": OTHER}

    async def scenario():
        transport = httpx.ASGITransport(app=app, raise_app_exceptions=False)
        async with _client(transport=transport, base_url="http://ai.test") as client:
            answers = []
            for path in ("/auth-test/me", "/assistant/capabilities", f"/credits/v1/institutes/{OTHER}/usage"):
                answers += [(await client.get(BASE + p, headers=headers)).status_code
                            for p in (f"/credits/v1/institutes/{INST}/usage", path)]
            return answers

    assert asyncio.run(scenario()) == [403, 200, 403, 200, 403, 500]
    assert auth.lookups == [HELD_HERE, f"{OTHER}@{USERNAME}"] * 3


_client = httpx.AsyncClient


# ── the lines ────────────────────────────────────────────────────────────────

def test_each_line_is_written_once_per_user_route_and_hour(ask, auth, caplog, monkeypatch):  # noqa: F811
    now = SimpleNamespace(value=5_000.0)
    monkeypatch.setattr(recent_keys, "_now", lambda: now.value)
    auth.add("ravi", "user-2")
    auth.held = {}
    usage, forecast = (f"/credits/v1/institutes/{{institute_id}}/{name}" for name in ("usage", "forecast"))
    tokens = [admin_token(authorities=two_institutes()),
              admin_token(authorities=two_institutes(), user="user-2", username="ravi")]
    expected = [f"{word} route={BASE}{path} user={user}"
                for path in (usage, forecast) for user in (USER, "user-2") for word in (NOT_LIVE, DIFFERS)]
    for _ in range(3):
        for path in (usage, forecast):
            for token in tokens:
                for client_id in (INST, OTHER, None):
                    ask("GET", path, token, client_id)
    assert _lines(caplog) == expected
    now.value += 3599
    ask("GET", usage, tokens[0])
    assert _lines(caplog) == expected
    now.value += 1
    ask("GET", usage, tokens[0])
    assert _lines(caplog) == expected + expected[:1]


def test_what_is_kept_for_the_lines_is_bounded(ask, auth, caplog, monkeypatch):  # noqa: F811
    assert institute_pin._header_lines.limit == institute_pin._role_lines.limit == 10_000
    for name in ("_header_lines", "_role_lines"):
        monkeypatch.setattr(institute_pin, name, recent_keys.RecentKeys(3600.0, 2))
    auth.held = {}
    path = "/credits/v1/institutes/{institute_id}/usage"
    for number in range(5):
        auth.add(f"user{number}", f"id-{number}")
        for client_id in (INST, OTHER):
            assert _served(ask("GET", path, admin_token(user=f"id-{number}", username=f"user{number}",
                                                        authorities=two_institutes()), client_id)[0])
    assert len(_lines(caplog)) == 4
    assert len(institute_pin._header_lines) == len(institute_pin._role_lines) == 2


def test_the_lines_carry_the_route_and_the_user_id_only(ask, auth, caplog):  # noqa: F811
    auth.held = {}
    token = admin_token(authorities=two_institutes(), fullname="Asha Rao", email="asha@example.com")
    for client_id in (INST, "a name", None):
        ask("GET", "/credits/v1/institutes/{institute_id}/usage", token, client_id)
    lines = _lines(caplog)
    assert len(lines) == 2 and {r.levelname for r in caplog.records if r.getMessage() in lines} == {"WARNING"}
    assert not [line for line in lines if any(part in line for part in (USERNAME, "Asha", token, "a name", INST, OTHER))]
