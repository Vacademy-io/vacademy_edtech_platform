"""
Every institute a request names, on the routes of the table in core/caller_rules.py: the path,
both spellings in the query, the clientId header, and the body of the course content route.

Under AI_CALLER_INSTITUTE_NAMES_MODE=enforce each of them must be one the caller is staff of,
under log (the default) the request is served and AI_CALLER_WOULD_REFUSE is written. The
fixtures of test_caller_rules_ended_login.py drive every route the table has a rule for.
"""
from __future__ import annotations

import sys
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from test_caller_rules_ended_login import (  # noqa: E402,F401
    BASE, SIGN_IN_AGAIN, USER, USERNAME, _refusals, app, ask, auth, staff_token, table_routes,
)
from test_ended_login_check import INST, _token  # noqa: E402

from app import config  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.core import caller_rules, security  # noqa: E402
from app.db import db_dependency  # noqa: E402
from app.dependencies import get_course_outline_service  # noqa: E402

SWITCH = "AI_CALLER_INSTITUTE_NAMES_MODE"
OTHER = "inst-other"
SECOND = "inst-second"
NOT_STAFF_HERE = (403, {"detail": "Only staff of this institute can do this."}, "no-store")

# (query, clientId header, further headers) of a request that names INST and OTHER.
TWO_NAMES = [
    (f"?institute_id={INST}", OTHER, []),
    (f"?instituteId={INST}", OTHER, []),
    (f"?institute_id={INST}&instituteId={OTHER}", INST, []),
    (f"?institute_id={INST}", INST, [("client_id", OTHER)]),
    ("", INST, [("client_id", OTHER)]),
]


@pytest.fixture(autouse=True)
def _switch_unset(monkeypatch):
    monkeypatch.delenv(SWITCH, raising=False)


def _line(one, word="WOULD_REFUSE", reason="institute_names_differ"):
    return f"AI_CALLER_{word} reason={reason} {one.method} {one.rule.pattern}"


def _staff_routes(table_routes):  # noqa: F811
    return [one for one in table_routes if one.rule.kind == caller_rules.STAFF]


# ── every route of the table ─────────────────────────────────────────────────

def test_every_route_refuses_a_name_of_another_institute_under_enforce(ask, table_routes, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    routes = _staff_routes(table_routes)
    assert len(routes) > 80
    for one in routes:
        for query, client_id, headers in TWO_NAMES:
            caplog.clear()
            answer, lookups = ask(one.method, one.path + query, staff_token(), client_id, headers)
            assert answer == NOT_STAFF_HERE and lookups == [], (one, query, client_id)
            assert _refusals(caplog) == [_line(one, "REFUSED")], (one, query, client_id)


def test_every_route_serves_it_under_log_and_writes_one_line(ask, table_routes, caplog, monkeypatch):  # noqa: F811
    """The answer and the lookups are those of the same request when its names are not compared."""
    requests = [(one, *names) for one in _staff_routes(table_routes) for names in TWO_NAMES]

    def answer(one, query, client_id, headers):
        return ask(one.method, one.path + query, staff_token(), client_id, headers)

    with monkeypatch.context() as without:
        without.setattr(caller_rules, "_staff_of_all", lambda *_: True)
        expected = [answer(*request) for request in requests]
    assert not _refusals(caplog)
    for request, (served, lookups) in zip(requests, expected):
        # A pinned sign-in asks for a role in the institute of the clientId header by itself.
        pinned = security.get_pinned_principal in set(caller_rules._calls(request[0].route.dependant))
        assert served[0] not in (401, 403, 503) or (pinned and request[2] == OTHER), request
        assert len(lookups) == 1, request
        caplog.clear()
        assert answer(*request) == (served, lookups), request
        assert _refusals(caplog) == [_line(request[0])], request


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_rightful_caller_is_served_in_both_modes(ask, table_routes, auth, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    two = staff_token(authorities={INST: {"roles": ["TEACHER"]}, SECOND: {"roles": ["Front Desk"]}})
    for one in _staff_routes(table_routes):
        for query, client_id in ((f"?institute_id={INST}&instituteId={INST}", INST), ("", INST), ("", None),
                                 (f"?institute_id={INST}&instituteId={INST}", None),
                                 (f"?institute_id={INST}&instituteId={SECOND}", SECOND)):
            assert ask(one.method, one.path + query, two, client_id)[0][0] not in (403, 503), (one, query)
    auth.settings.super_admin_user_ids = USER
    for one in _staff_routes(table_routes):
        for query, client_id, headers in TWO_NAMES:
            assert ask(one.method, one.path + query, _token(), client_id, headers)[0][0] not in (401, 403, 503), one
    assert not _refusals(caplog)


def test_an_institute_in_the_path_is_compared_like_the_others(ask, table_routes, auth, caplog, monkeypatch):  # noqa: F811
    routes = [one for one in table_routes if "{institute_id}" in one.route.path]
    assert len(routes) == 2
    for one in routes:
        path = one.path.replace(INST, OTHER)
        for client_id in (INST, None):
            monkeypatch.delenv(SWITCH, raising=False)
            caplog.clear()
            served, lookups = ask(one.method, path, staff_token(), client_id)
            assert served[0] == 200 and len(lookups) == 1 and _refusals(caplog) == [_line(one)], one
            monkeypatch.setenv(SWITCH, "enforce")
            caplog.clear()
            assert ask(one.method, path, staff_token(), client_id) == (NOT_STAFF_HERE, []), one
            assert _refusals(caplog) == [_line(one, "REFUSED")], one
        auth.settings.super_admin_user_ids = USER
        assert ask(one.method, path, _token(), INST)[0][0] == 200, one
        auth.settings.super_admin_user_ids = ""


# ── the switch ───────────────────────────────────────────────────────────────

PLAIN = ("GET", "/video/status/v-1", "/video/status/*")
STAGED = ("GET", "/task-status/get-all", "/task-status/**")


def _two_names(ask, method, path):  # noqa: F811
    return ask(method, f"{BASE}{path}?institute_id={INST}", staff_token(), OTHER)[0]


@pytest.mark.parametrize("value", [None, "", "log", "off", "refuse", "enforced", "log,enforce", "1"])
def test_a_value_that_is_not_enforce_serves_the_request(ask, caplog, monkeypatch, value):  # noqa: F811
    if value is not None:
        monkeypatch.setenv(SWITCH, value)
    for method, path, pattern in (PLAIN, STAGED):
        caplog.clear()
        assert _two_names(ask, method, path)[0] not in (401, 403, 503)
        assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE reason=institute_names_differ {method} {pattern}"]


def test_the_value_is_read_like_the_one_of_the_table(ask, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, " Enforce ")
    assert _two_names(ask, *PLAIN[:2]) == _two_names(ask, *STAGED[:2]) == NOT_STAFF_HERE


def test_a_staged_rule_that_only_logs_is_not_applied_to_the_names_either(ask, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "log")
    assert _two_names(ask, *STAGED[:2])[0] not in (401, 403, 503)
    assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE reason=institute_names_differ {STAGED[0]} {STAGED[2]}"]
    assert _two_names(ask, *PLAIN[:2]) == NOT_STAFF_HERE        # not staged: always applied
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "off")
    caplog.clear()
    assert _two_names(ask, *STAGED[:2])[0] not in (401, 403, 503) and not _refusals(caplog)


# ── next to the rules there already are ──────────────────────────────────────

@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_caller_the_rule_refuses_gets_that_answer_and_that_line(ask, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    method, path, pattern = PLAIN
    for query, client_id, token, expected, reason in (
            (f"?institute_id={OTHER}", INST, staff_token(), NOT_STAFF_HERE, "another_institute"),
            (f"?instituteId={OTHER}", INST, staff_token(), NOT_STAFF_HERE, "another_institute"),
            ("", OTHER, staff_token(), NOT_STAFF_HERE, "another_institute"),
            (f"?institute_id={INST}&institute_id={OTHER}", INST, staff_token(), NOT_STAFF_HERE, "another_institute"),
            (f"?institute_id={INST}", OTHER, _token(), NOT_STAFF_HERE, "not_staff"),
            (f"?institute_id={INST}", OTHER, None, SIGN_IN_AGAIN, "not_signed_in")):
        caplog.clear()
        assert ask(method, BASE + path + query, token, client_id) == (expected, [])
        assert _refusals(caplog) == [f"AI_CALLER_REFUSED reason={reason} {method} {pattern}"]


def test_every_value_of_a_parameter_that_is_sent_twice_counts(ask, caplog, monkeypatch):  # noqa: F811
    method, path, pattern = PLAIN
    for values in ((INST, OTHER), (OTHER, INST)):
        query = f"?institute_id={INST}" + "".join(f"&instituteId={value}" for value in values)
        monkeypatch.delenv(SWITCH, raising=False)
        caplog.clear()
        assert ask(method, BASE + path + query, staff_token())[0][0] == 200, values
        assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE reason=institute_names_differ {method} {pattern}"], values
        monkeypatch.setenv(SWITCH, "enforce")
        assert ask(method, BASE + path + query, staff_token())[0] == NOT_STAFF_HERE, values


def test_every_value_of_a_header_that_is_sent_twice_counts(ask, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    method, path, _ = PLAIN
    for headers in ([("clientId", INST), ("clientId", OTHER)], [("CLIENTID", INST), ("clientid", f" {OTHER} ")],
                    [("clientId", " "), ("clientId", INST), ("Client_Id", OTHER)]):
        assert ask(method, BASE + path, staff_token(), None, headers)[0] == NOT_STAFF_HERE, headers
    for headers in ([("clientId", INST), ("clientId", INST)], [("clientId", f" {INST} "), ("client_id", " ")]):
        assert ask(method, BASE + path, staff_token(), None, headers)[0][0] == 200, headers


def test_an_ended_login_is_answered_as_before_under_log(ask, auth, caplog, monkeypatch):  # noqa: F811
    token = staff_token()
    auth.end(token, mode="enforce")
    method, path, pattern = PLAIN
    answer, lookups = ask(method, f"{BASE}{path}?institute_id={INST}", token, OTHER)
    assert answer == SIGN_IN_AGAIN and len(lookups) == 1
    assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE reason=institute_names_differ {method} {pattern}",
                                 f"AI_CALLER_REFUSED reason=not_signed_in {method} {pattern}"]
    monkeypatch.setenv(SWITCH, "enforce")
    assert ask(method, f"{BASE}{path}?institute_id={INST}", token, OTHER) == (NOT_STAFF_HERE, [])


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_persons_own_learning_record_does_not_depend_on_an_institute(ask, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    path = f"{BASE}/analytics/{USER}/summary?institute_id={INST}&instituteId={OTHER}"
    assert ask("GET", path, _token(), OTHER)[0][0] not in (401, 403, 503)
    assert not _refusals(caplog)


def test_the_lines_carry_nothing_of_the_request(ask, caplog, monkeypatch):  # noqa: F811
    token = staff_token()
    for mode in ("log", "enforce"):
        monkeypatch.setenv(SWITCH, mode)
        ask(PLAIN[0], f"{BASE}{PLAIN[1]}?institute_id={INST}", token, "a name\x7f")
    assert len(_refusals(caplog)) == 2
    assert not [line for line in _refusals(caplog) if any(part in line for part in (USERNAME, token, "a name", INST))]


# ── every place a route of the table reads an institute from ─────────────────

def _parameters(dependant, kind):
    return [p.alias for p in getattr(dependant, kind)] + [
        alias for one in dependant.dependencies for alias in _parameters(one, kind)]


def test_every_institute_in_a_path_is_known_to_the_table(table_routes):  # noqa: F811
    """A route that is added with an institute in its path needs a line in INSTITUTE_IN_PATH."""
    for one in table_routes:
        segments = caller_rules._segments(one.route.path.removeprefix(BASE))
        assert [at for at, segment in enumerate(segments) if segment.startswith("{") and "inst" in segment.lower()] == [
            at for pattern, at in caller_rules.INSTITUTE_IN_PATH if caller_rules._matches(pattern, segments)], one


def test_no_route_of_the_table_reads_an_institute_under_another_name(table_routes):  # noqa: F811
    """A route that is added with a new spelling needs it in _named_institutes too."""
    query, headers = set(), set()
    for one in table_routes:
        query |= {a for a in _parameters(one.route.dependant, "query_params") if "inst" in a.lower()}
        headers |= {a.lower() for a in _parameters(one.route.dependant, "header_params")
                    if "inst" in a.lower() or "client" in a.lower()}
    assert query == {"institute_id", "instituteId"} and headers <= {"clientid", "client_id"}


def _names_an_institute(route):
    fields = [set(getattr(getattr(p, "type_", None), "model_fields", None) or {}) for p in route.dependant.body_params]
    return any(f & {"institute_id", "instituteId"} for f in fields)


def test_every_route_whose_body_names_an_institute_compares_it(table_routes):  # noqa: F811
    found = [one for one in table_routes if _names_an_institute(one.route)]
    compared_in_the_handler = [
        str(one) for one in found
        if caller_rules.staff_of_body_institute not in set(caller_rules._calls(one.route.dependant))]
    assert len(found) > 15
    assert compared_in_the_handler == [f"POST {BASE}/course/content/v1/generate"]


# ── the body of the course content route ─────────────────────────────────────

CONTENT = "/course/content/v1/generate"
CONTENT_LINE = f"reason=institute_names_differ POST {CONTENT}"


class _Generation:
    """Stands in for the generation service: remembers the institute each run was started for."""

    def __init__(self):
        self.runs = []

    async def generate_content_from_coursetree(self, **values):
        self.runs.append(values["institute_id"])
        yield "data: {}\n\n"


@pytest.fixture
def generate(app, auth, monkeypatch):  # noqa: F811
    """Sends one request to the content route of the real app: its own checks are real, the generation is a stub."""
    service = _Generation()
    monkeypatch.setattr(config, "get_settings", lambda: auth.settings)
    monkeypatch.delenv("AI_CALLER_RULES_MODE", raising=False)
    monkeypatch.setattr(app, "dependency_overrides", {
        get_settings: lambda: auth.settings, db_dependency: lambda: None, get_course_outline_service: lambda: service})
    client = TestClient(app)

    def send(body, token=None, client_id=INST, query=""):
        headers = {"Authorization": f"Bearer {token or staff_token()}"} | ({"clientId": client_id} if client_id else {})
        return client.post(BASE + CONTENT + query, json={"course_tree": {"todos": []}, **body}, headers=headers)

    send.runs = service.runs
    return send


SEVERAL = [
    {"institute_id": INST, "course_tree": {"todos": [], "courseMetadata": {"instituteId": OTHER}}},
    {"institute_id": INST, "course_tree": {"todos": [], "courseMetadata": {"institute_id": OTHER}}},
    {"course_tree": {"todos": [], "courseMetadata": {"instituteId": INST, "institute_id": OTHER}}},
    {"institute_id": INST, "instituteId": OTHER},
]


@pytest.mark.parametrize("body", SEVERAL)
def test_a_body_that_also_names_another_institute(generate, caplog, monkeypatch, body):  # noqa: F811
    assert generate(body).status_code == 200
    assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE {CONTENT_LINE}"] and len(generate.runs) == 1
    caplog.clear()
    monkeypatch.setenv(SWITCH, "enforce")
    refused = generate(body)
    assert (refused.status_code, refused.json()) == NOT_STAFF_HERE[:2]
    assert _refusals(caplog) == [f"AI_CALLER_REFUSED {CONTENT_LINE}"] and len(generate.runs) == 1


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_body_that_names_the_callers_institutes(generate, auth, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    two = staff_token(authorities={INST: {"roles": ["TEACHER"]}, SECOND: {"roles": ["ADMIN"]}})
    for body in ({"institute_id": INST}, {}, {"institute_id": None}, {"course_tree": {"courseMetadata": {"instituteId": INST}}},
                 {"institute_id": INST, "course_tree": {"courseMetadata": {"instituteId": SECOND}}}):
        assert generate(body, two).status_code == 200, body
    auth.settings.super_admin_user_ids = USER
    for body in SEVERAL:
        assert generate(body, _token()).status_code == 200, body
    assert not _refusals(caplog) and len(generate.runs) == 9


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_the_institute_that_is_charged_is_compared_as_before(generate, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    for body in ({"institute_id": OTHER}, {"institute_id": OTHER, "instituteId": INST},
                 {"course_tree": {"courseMetadata": {"instituteId": OTHER}}}):
        caplog.clear()
        assert generate(body).status_code == 403
        assert _refusals(caplog) == ["AI_CALLER_REFUSED reason=another_institute_named"]
    assert generate.runs == []


def test_one_line_for_a_request_that_names_others_in_two_places(generate, caplog):  # noqa: F811
    assert generate(SEVERAL[0], client_id=OTHER, query=f"?institute_id={INST}").status_code == 200
    assert _refusals(caplog) == [f"AI_CALLER_WOULD_REFUSE {CONTENT_LINE}"]


def test_the_body_follows_the_staged_rule_of_its_route(generate, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    for rules, lines in (("log", [f"AI_CALLER_WOULD_REFUSE {CONTENT_LINE}"]), ("off", [])):
        monkeypatch.setenv("AI_CALLER_RULES_MODE", rules)
        caplog.clear()
        assert generate(SEVERAL[0]).status_code == 200
        assert _refusals(caplog) == lines
