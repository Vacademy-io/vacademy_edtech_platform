"""
A login that was ended, on the routes of the table in core/caller_rules.py.

Under AI_ENDED_LOGIN_CHECK_MODE=enforce it counts there as "not signed in", under log (the
default) the request is served and AI_ENDED_LOGIN_TOKEN is written. auth-service is asked by
the route's own sign-in where it has one, else by the table: once per request, and once more
where an optional sign-in learned nothing about the login.

The first part drives every route of the real app that the table has a rule for: its table,
its routing and its sign-in are real, its handler and its other dependencies are stubs.
auth-service is the scripted stand-in of test_ended_login_check.py.
"""
from __future__ import annotations

import asyncio
import inspect
import re
import sys
from pathlib import Path
from types import SimpleNamespace
from typing import NamedTuple

import httpx
import pytest
from fastapi import Depends, FastAPI
from fastapi.routing import APIRoute
from fastapi.testclient import TestClient
from starlette.responses import JSONResponse
from starlette.routing import Mount, Route

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from test_course_knowledge_voice import INST, USER  # noqa: E402
from test_ended_login_check import (  # noqa: E402,F401
    ASKED_FOR, ENDED, ISSUED_AT, MARKER, NO_ACCOUNT, USERNAME, _logged_out, _marker_lines, _no_account_lines, _token,
    _unchecked_lines, auth, no_line_written_yet,
)

from app import config  # noqa: E402
from app.app_factory import create_app  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.core import caller_rules, recent_keys, security  # noqa: E402

BASE = "/ai-service"
SIGN_INS = (security.get_current_user, security.get_optional_user, security.get_pinned_principal)
SIGN_IN_AGAIN = (401, {"detail": "Please sign in again."}, "no-store")
NOT_SIGNED_IN = "reason=not_signed_in"


def staff_token(**claims):
    return _token(roles=("TEACHER",), **claims)


class TableRoute(NamedTuple):
    method: str
    path: str       # with the institute and the person of the token in place of the parameters
    rule: caller_rules.Rule
    sign_in: str    # "required", "optional" or "none": what the route's own dependencies do
    route: APIRoute

    def __str__(self):
        return f"{self.method} {self.route.path}"


def _sign_in_of(route):
    calls = set(caller_rules._calls(route.dependant))
    if calls & {security.get_current_user, security.get_pinned_principal}:
        return "required"
    return "optional" if security.get_optional_user in calls else "none"


@pytest.fixture(scope="module")
def app():
    return create_app()


@pytest.fixture(scope="module")
def table_routes(app):
    found = []
    for route in app.routes:
        for method in sorted(getattr(route, "methods", None) or ()):
            rule = caller_rules.rule_for(method, route.path, BASE)
            if rule is not None:
                path = re.sub(r"\{[^}]+\}", USER, route.path.replace("{institute_id}", INST))
                found.append(TableRoute(method, path, rule[0], _sign_in_of(route), route))
    return found


@pytest.fixture
def ask(app, table_routes, auth, monkeypatch):  # noqa: F811
    """Sends one request to the app; the answer as (status, body, cache-control), and the lookups it made."""
    monkeypatch.setattr(config, "get_settings", lambda: auth.settings)
    monkeypatch.delenv("AI_CALLER_RULES_MODE", raising=False)
    stubs = {get_settings: lambda: auth.settings}
    for one in table_routes:
        for call in caller_rules._calls(one.route.dependant):
            if call not in SIGN_INS and call is not get_settings:
                stubs[call] = lambda: None
        monkeypatch.setattr(one.route.dependant, "call", _handler_like(one.route.endpoint))
    monkeypatch.setattr(app, "dependency_overrides", stubs)
    client = TestClient(app)

    def send(method, path, token=None, client_id=INST, headers=(), body=None):
        before = len(auth.requests)
        headers = list(headers) + ([("Authorization", f"Bearer {token}")] if token else [])
        if client_id:
            headers.append(("clientId", client_id))
        response = client.request(method, path, headers=headers, json=body)
        answer = response.status_code, response.json(), response.headers.get("cache-control")
        return answer, auth.lookups[before:]

    return send


def _handler_like(endpoint):
    """A handler that answers without doing anything, of the kind (coroutine or not) FastAPI has prepared for."""
    if inspect.iscoroutinefunction(endpoint):
        async def handler(**_values):
            return JSONResponse({"served": True})
    else:
        def handler(**_values):
            return JSONResponse({"served": True})
    return handler


def _nothing_on_record(monkeypatch):
    monkeypatch.setattr(security, "_ended_logins", recent_keys.RecentKeys(60, 100))
    no_line_written_yet(monkeypatch)


def _refusals(caplog):
    return [r.getMessage() for r in caplog.records if r.getMessage().startswith(("AI_CALLER_REFUSED", "AI_CALLER_WOULD"))]


# ── every route of the table ─────────────────────────────────────────────────

def test_the_table_covers_routes_of_every_kind(table_routes):
    kinds = [one.sign_in for one in table_routes]
    assert {kind: kinds.count(kind) >= 20 for kind in ("required", "optional", "none")} == {
        "required": True, "optional": True, "none": True}


@pytest.mark.parametrize("how", ENDED)
def test_every_route_refuses_an_ended_login_under_enforce(ask, table_routes, auth, monkeypatch, how):  # noqa: F811
    token = staff_token()
    auth.end(token, how, mode="enforce")
    for one in table_routes:
        for client_id in (INST, None):
            _nothing_on_record(monkeypatch)
            answer, lookups = ask(one.method, one.path, token, client_id)
            if one.sign_in == "required":
                assert answer[0] == 401, one
            else:
                assert answer == SIGN_IN_AGAIN, one
            # Asked once: about the login itself, or by the route with the institute in the header.
            # A lookup without an institute has no answer, and an optional sign-in passes on it.
            if one.sign_in == "none":
                assert lookups == [ASKED_FOR], one
            elif client_id:
                assert lookups == [f"{INST}@{USERNAME}"], one
            else:
                assert lookups == [USERNAME] + ([ASKED_FOR] if one.sign_in == "optional" else []), one


def test_every_route_serves_an_ended_login_under_log_and_writes_it(ask, table_routes, auth, caplog, monkeypatch):  # noqa: F811
    live, ended = staff_token(sid="s0123456789abcde"), staff_token(sid="sfedcba987654321")
    auth.accounts[USERNAME]["endedLogins"] = ["sfedcba987654321"]
    for one in table_routes:
        _nothing_on_record(monkeypatch)
        served, _ = ask(one.method, one.path, live)
        assert served[0] not in (401, 403, 503), one
        caplog.clear()
        answer, lookups = ask(one.method, one.path, ended)
        assert len(lookups) == 1, one
        if one.sign_in == "required":
            # The route's own sign-in refuses it, whatever this switch says.
            assert answer[0] == 401 and not _marker_lines(caplog), one
        else:
            assert answer == served, one
            assert _marker_lines(caplog) == [f"{MARKER} route={one.rule.pattern} user={USER}"], one
        assert not _refusals(caplog), one


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_every_route_asks_once_about_a_live_login(ask, table_routes, auth, caplog, mode):  # noqa: F811
    auth.settings.ai_ended_login_check_mode = mode
    for one in table_routes:
        answer, lookups = ask(one.method, one.path, staff_token())
        assert answer[0] not in (401, 403, 503), one
        assert lookups == [ASKED_FOR if one.sign_in == "none" else f"{INST}@{USERNAME}"], one
    assert not _marker_lines(caplog) and not _refusals(caplog) and not _unchecked_lines(caplog)


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_every_route_asks_an_auth_service_that_cannot_answer_once(ask, table_routes, auth, caplog, mode):  # noqa: F811
    auth.settings.ai_ended_login_check_mode = mode
    for fault in (httpx.ReadTimeout("timed out"), httpx.ConnectError("no route"),
                  httpx.Response(503, text="unavailable"), httpx.Response(200, text="<html></html>")):
        auth.fault = fault
        for one in table_routes:
            answer, lookups = ask(one.method, one.path, staff_token())
            assert len(lookups) == 1, (one, fault)
            assert (answer[0] == 401) is (one.sign_in == "required"), one     # that sign-in needs the answer
            assert answer[0] not in (403, 503), one
    assert not _marker_lines(caplog) and not _refusals(caplog)


@pytest.mark.parametrize("fault, says_nothing", [
    (httpx.Response(503, text="unavailable"), False), (httpx.Response(200, text="<html></html>"), False),
    (httpx.Response(200, json=[]), True),
], ids=["503", "not-json", "not-a-user"])
def test_a_route_serves_a_login_that_cannot_be_checked(ask, auth, caplog, monkeypatch, fault, says_nothing):  # noqa: F811
    auth.settings.ai_ended_login_check_mode = "enforce"
    auth.fault = fault
    for (method, path, _), optional in ((STAGED, False), (STAGED_OPTIONAL, True)):
        for client_id in (INST, None):
            _nothing_on_record(monkeypatch)
            caplog.clear()
            answer, lookups = ask(method, path, staff_token(), client_id)
            assert answer[0] not in (401, 403, 503) and not _refusals(caplog)
            # An optional sign-in that could not have its answer for the institute in the header leaves it at that.
            given_up = optional and client_id and not says_nothing
            assert len(_unchecked_lines(caplog)) == (0 if given_up else 1), (path, client_id)
            assert len(lookups) == (2 if optional and not given_up else 1), (path, client_id)


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_every_route_serves_a_token_whose_username_no_account_has(ask, table_routes, auth, caplog, monkeypatch, mode):  # noqa: F811
    auth.settings.ai_ended_login_check_mode = mode
    token = staff_token(username="asha.before")
    for one in table_routes:
        _nothing_on_record(monkeypatch)
        caplog.clear()
        answer, _ = ask(one.method, one.path, token)
        # A sign-in that asks who the caller is needs the account.
        assert (answer[0] == 401) is (one.sign_in == "required") and answer[0] not in (403, 503), one
        assert _no_account_lines(caplog) == ([] if one.sign_in == "required" else [
            f"{NO_ACCOUNT} user={USER} route={one.rule.pattern} mode={mode}"]), one
        assert not _unchecked_lines(caplog) and not _marker_lines(caplog) and not _refusals(caplog), one


# ── the table's own question ─────────────────────────────────────────────────

NO_SIGN_IN = ("GET", f"{BASE}/video/status/v-1", "/video/status/*")
STAGED = ("GET", f"{BASE}/task-status/get-all", "/task-status/**")
OPTIONAL_SIGN_IN = ("POST", f"{BASE}/video/generate/till-script", "/video/generate/**")
STAGED_OPTIONAL = ("GET", f"{BASE}/ai/lecture/generate-plan", "/ai/lecture/**")


@pytest.mark.parametrize("method, path, pattern", [NO_SIGN_IN, STAGED, OPTIONAL_SIGN_IN, STAGED_OPTIONAL])
def test_a_refusal_is_written_like_the_other_refusals_of_the_table(ask, auth, caplog, method, path, pattern):  # noqa: F811
    token = staff_token()
    auth.end(token, mode="enforce")
    assert ask(method, path, token)[0] == ask(method, path, "not-a-token")[0] == SIGN_IN_AGAIN
    assert _refusals(caplog) == [f"AI_CALLER_REFUSED {NOT_SIGNED_IN} {method} {pattern}"] * 2
    assert not _marker_lines(caplog)
    for record in caplog.records:
        if record.name.startswith("app.core"):
            assert USERNAME not in record.getMessage() and token not in record.getMessage()


@pytest.mark.parametrize("method, path, pattern", [NO_SIGN_IN, STAGED, OPTIONAL_SIGN_IN, STAGED_OPTIONAL])
@pytest.mark.parametrize("value", ["", "off", None])
def test_a_value_that_is_not_enforce_serves_the_ended_login(ask, auth, caplog, method, path, pattern, value):  # noqa: F811
    token = staff_token()
    auth.end(token, mode=value)
    assert ask(method, path, token)[0][0] not in (401, 403, 503)
    assert _marker_lines(caplog) == [f"{MARKER} route={pattern} user={USER}"] and not _refusals(caplog)


@pytest.mark.parametrize("method, path, pattern", [STAGED, STAGED_OPTIONAL])
def test_a_staged_rule_that_only_logs_serves_an_ended_login(ask, auth, caplog, monkeypatch, method, path, pattern):  # noqa: F811
    token = staff_token()
    auth.end(token, mode="enforce")
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "log")
    assert ask(method, path, token)[0][0] not in (401, 403, 503)
    assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE {NOT_SIGNED_IN} {method} {pattern}"]
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "off")
    caplog.clear()
    answer, lookups = ask(method, path, token)
    assert answer[0] not in (401, 403, 503) and not _refusals(caplog)
    assert lookups == ([] if path == STAGED[1] else [f"{INST}@{USERNAME}"])     # only the route's own


def test_nothing_is_asked_about_a_caller_the_table_refuses_anyway(ask, auth):  # noqa: F811
    auth.settings.ai_ended_login_check_mode = "enforce"
    for method, path, _ in (NO_SIGN_IN, STAGED, OPTIONAL_SIGN_IN, STAGED_OPTIONAL):
        for token, client_id, status in ((None, INST, 401), ("not-a-token", INST, 401), (_token(), INST, 403),
                                         (staff_token(), "inst-2", 403)):
            assert ask(method, path, token, client_id) == (
                (SIGN_IN_AGAIN if status == 401 else
                 (403, {"detail": "Only staff of this institute can do this."}, "no-store")), [])
    # The learning record of another person.
    assert ask("GET", f"{BASE}/analytics/user-2/summary", _token())[1] == []


def test_platform_staff_need_a_login_that_has_not_been_ended(ask, auth):  # noqa: F811
    auth.settings.super_admin_user_ids = USER
    token = _token()                                    # no staff role: passes as platform staff
    method, path, _ = NO_SIGN_IN
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert ask(method, path, token)[0][0] == 200
    auth.end(token, mode="enforce")
    assert ask(method, path, token)[0] == SIGN_IN_AGAIN


# ── a route whose sign-in is optional ────────────────────────────────────────

@pytest.mark.parametrize("ended", [False, True])
def test_a_member_switched_off_in_the_institute_is_still_asked_about(ask, auth, ended):  # noqa: F811
    """The route's own lookup is refused for them (403) and says nothing about the login."""
    token = staff_token()
    auth.switched_off.add((INST, USERNAME))
    if ended:
        auth.end(token)
    auth.settings.ai_ended_login_check_mode = "enforce"
    method, path, _ = STAGED_OPTIONAL
    answer, lookups = ask(method, path, token)
    assert (answer == SIGN_IN_AGAIN) is ended and (answer[0] in (401, 403, 503)) is ended
    assert lookups == [f"{INST}@{USERNAME}", ASKED_FOR]


def test_the_token_the_table_reads_is_the_one_asked_about(ask, auth):  # noqa: F811
    """The table reads the first bearer token among all Authorization headers, the route the first header."""
    token = staff_token()
    auth.end(token, mode="enforce")
    for method, path, _ in (NO_SIGN_IN, OPTIONAL_SIGN_IN, STAGED_OPTIONAL):
        for first in ("", "Basic eA==", "Token x"):
            answer, lookups = ask(method, path, token, headers=[("Authorization", first)])
            assert answer == SIGN_IN_AGAIN and lookups in ([ASKED_FOR], [])
        for spelling in (f"bearer {token}", f"BEARER  {token} "):
            assert ask(method, path, headers=[("Authorization", spelling)])[0] == SIGN_IN_AGAIN


def _one_of_each_group(table_routes):
    """One route for each kind of sign-in, under an applied and under a staged rule."""
    groups = {(one.sign_in, one.rule.staged): one for one in table_routes}
    assert {sign_in for sign_in, _ in groups} == {"required", "optional", "none"} and len(groups) >= 5
    return groups.values()


def test_two_authorization_headers_are_judged_by_the_first_token(ask, table_routes, auth, monkeypatch):  # noqa: F811
    """The rule, the question about the login and the sign-in are about one token."""
    auth.add("ravi", "user-2")
    learner, live = _token(user="user-2", username="ravi"), staff_token(user="user-2", username="ravi")
    ended = staff_token()
    auth.end(ended, mode="enforce")
    for one in _one_of_each_group(table_routes):
        _nothing_on_record(monkeypatch)
        # A learner in front of somebody else's login: no staff member asked for this.
        answer = ask(one.method, one.path, ended, headers=[("Authorization", f"Bearer {learner}")])
        assert answer == ((403, {"detail": "Only staff of this institute can do this."}, "no-store"), []), one
        # A live login in front of an ended one is asked about and served, whatever comes after it.
        answer, lookups = ask(one.method, one.path, ended, headers=[("Authorization", f"Bearer {live}")])
        assert answer[0] not in (401, 403, 503), one
        assert lookups == ["null@ravi" if one.sign_in == "none" else f"{INST}@ravi"], one
        # A header without a bearer token is not a sign-in: the ended login behind it is the caller.
        answer, lookups = ask(one.method, one.path, ended, headers=[("Authorization", "Basic eA==")])
        assert answer[0] == 401 and lookups == ([] if one.sign_in == "required" else [ASKED_FOR]), one


def test_an_optional_sign_in_outside_the_table_is_nobody_for_an_ended_login(auth, caplog):  # noqa: F811
    app = FastAPI()
    app.dependency_overrides[get_settings] = lambda: auth.settings
    app.add_middleware(caller_rules.CallerRulesMiddleware, base_path=BASE)

    @app.get(BASE + "/models/v1/list")
    async def models(user=Depends(security.get_optional_user)):
        return {"user": user.user_id if user else None}

    token = staff_token()
    auth.end(token, mode="enforce")
    headers = {"Authorization": f"Bearer {token}", "clientId": INST}
    assert TestClient(app).get(BASE + "/models/v1/list", headers=headers).json() == {"user": None}
    assert auth.lookups == [f"{INST}@{USERNAME}"] and not _refusals(caplog)


# ── a route that is added later ──────────────────────────────────────────────

async def _reads_the_header(authorization: str = ""):
    return authorization


def _added_app(*routes, **options):
    app = FastAPI(routes=list(routes), **options)
    app.add_middleware(caller_rules.CallerRulesMiddleware, base_path=BASE)
    return app


def _plain(request):
    return JSONResponse({"served": True})


@pytest.mark.parametrize("kind", ["no dependency", "another dependency", "a plain route", "a mounted app", "no app in scope"])
def test_a_route_without_a_sign_in_of_its_own_is_asked_about(auth, kind):  # noqa: F811
    path = BASE + "/video/generate/new-step"
    if kind in ("a plain route", "no app in scope"):
        app = _added_app(Route(path, _plain))
    elif kind == "a mounted app":
        app = _added_app(Mount(BASE + "/video/generate", routes=[Route("/new-step", _plain)]))
    else:
        app = _added_app()
        needs = [Depends(_reads_the_header)] if kind == "another dependency" else []
        app.add_api_route(path, lambda: {"served": True}, methods=["GET"], dependencies=needs)
    if kind == "no app in scope":
        inner = app.router
        app = caller_rules.CallerRulesMiddleware(inner, base_path=BASE)
    token = staff_token()
    client = TestClient(app)
    headers = {"Authorization": f"Bearer {token}", "clientId": INST}
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert client.get(path, headers=headers).json() == {"served": True}
    auth.end(token, mode="enforce")
    refused = client.get(path, headers=headers)
    assert (refused.status_code, refused.json()) == SIGN_IN_AGAIN[:2]
    assert auth.lookups == [ASKED_FOR] * 2


def test_the_route_that_takes_the_request_decides_not_one_after_it(auth):  # noqa: F811
    """A route without a sign-in in front of one with a sign-in: the router takes the first."""
    app = _added_app()
    app.dependency_overrides[get_settings] = lambda: auth.settings
    app.add_api_route(BASE + "/video/generate/{step}", lambda step: {"served": "first"}, methods=["GET"])
    app.add_api_route(BASE + "/video/generate/till-script", lambda user=Depends(security.get_current_user): {"served": "second"},
                      methods=["GET"])
    token = staff_token()
    auth.end(token, mode="enforce")
    refused = TestClient(app).get(BASE + "/video/generate/till-script",
                                  headers={"Authorization": f"Bearer {token}", "clientId": INST})
    assert (refused.status_code, refused.json()) == SIGN_IN_AGAIN[:2]
    assert auth.lookups == [ASKED_FOR]


def test_the_method_decides_which_route_takes_the_request(auth):  # noqa: F811
    """At one address GET signs in and POST does not: POST is asked about."""
    app = _added_app()
    app.dependency_overrides[get_settings] = lambda: auth.settings
    path = BASE + "/video/generate/new-step"
    app.add_api_route(path, lambda user=Depends(security.get_current_user): {"served": "GET"}, methods=["GET"])
    app.add_api_route(path, lambda: {"served": "POST"}, methods=["POST"])
    client, token = TestClient(app), staff_token()
    headers = {"Authorization": f"Bearer {token}", "clientId": INST}
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert client.get(path, headers=headers).json() == {"served": "GET"}
    assert client.post(path, headers=headers).json() == {"served": "POST"}
    assert auth.lookups == [f"{INST}@{USERNAME}", ASKED_FOR]
    auth.end(token, mode="enforce")
    refused = client.post(path, headers=headers)
    assert (refused.status_code, refused.json()) == SIGN_IN_AGAIN[:2]
    assert auth.lookups[2:] == [ASKED_FOR]


@pytest.mark.parametrize("sign_in", SIGN_INS)
def test_a_sign_in_inside_another_dependency_is_found(auth, sign_in):  # noqa: F811
    """The route is asked about by that sign-in, and not by the table as well."""
    async def person(user=Depends(sign_in)):
        return user

    async def person_of_the_institute(user=Depends(person)):
        return user

    app = _added_app()
    app.dependency_overrides[get_settings] = lambda: auth.settings
    path = BASE + "/video/generate/new-step"
    app.add_api_route(path, lambda user=Depends(person_of_the_institute): {"served": user.user_id}, methods=["GET"])
    token = staff_token()
    headers = {"Authorization": f"Bearer {token}", "clientId": INST}
    auth.settings.ai_ended_login_check_mode = "enforce"
    assert TestClient(app).get(path, headers=headers).json() == {"served": USER}
    auth.end(token, mode="enforce")
    assert TestClient(app).get(path, headers=headers).status_code == 401
    assert auth.lookups == [f"{INST}@{USERNAME}"] * 2


def test_other_requests_are_served_while_auth_service_is_asked(auth, monkeypatch):  # noqa: F811
    app = _added_app(Route(BASE + "/video/status/{video_id}", _plain), Route(BASE + "/health", _plain))
    asked, answer = asyncio.Event(), asyncio.Event()
    answered = []

    async def slow(request):
        asked.set()
        await answer.wait()
        return auth(request)

    real_client = httpx.AsyncClient
    monkeypatch.setattr(httpx, "AsyncClient", lambda **kw: real_client(**{**kw, "transport": httpx.MockTransport(slow)}))

    async def scenario():
        async with real_client(transport=httpx.ASGITransport(app=app), base_url="http://ai.test") as client:
            waiting = asyncio.create_task(client.get(BASE + "/video/status/v-1",
                                                     headers={"Authorization": f"Bearer {staff_token()}"}))
            await asyncio.wait_for(asked.wait(), 5)
            answered.append((await client.get(BASE + "/health")).status_code)
            assert not waiting.done()
            answer.set()
            answered.append((await waiting).status_code)

    asyncio.run(scenario())
    assert answered == [200, 200]
    assert auth.lookups == [ASKED_FOR]
    assert auth.requests[0].extensions["timeout"] == {"connect": 5.0, "read": 5.0, "write": 5.0, "pool": 5.0}


# ── is_staff_of ──────────────────────────────────────────────────────────────

STAFF_CHECKS = {caller_rules.is_staff_of, caller_rules.require_staff_of, caller_rules.staff_of_body_institute,
                caller_rules.staff_of_every_institute}


def _uses_a_staff_check(function, seen, checks=frozenset(STAFF_CHECKS)):
    """Whether the function, or a function of a router module that it calls, names one of the checks."""
    function = inspect.unwrap(function)
    code = getattr(function, "__code__", None)
    if code is None or function in seen:
        return False
    seen.add(function)
    named = [function.__globals__.get(name) for name in code.co_names]
    return any(n in checks for n in named if inspect.isfunction(n)) or any(
        _uses_a_staff_check(n, seen, checks) for n in named
        if inspect.isfunction(n) and n.__module__.startswith("app.routers."))


def test_every_route_that_uses_a_staff_check_is_in_the_table(app):
    """The staff checks compare institutes; the sign-in, and whether its login was ended, is the table's job."""
    using = []
    for route in app.routes:
        if not isinstance(route, APIRoute):
            continue
        calls = [route.endpoint, *caller_rules._calls(route.dependant)]
        if any(call in STAFF_CHECKS or _uses_a_staff_check(call, set()) for call in calls):
            using.append(route)
    assert len(using) > 30
    outside = [f"{m} {r.path}" for r in using for m in r.methods if caller_rules.rule_for(m, r.path, BASE) is None]
    assert outside == []
