"""
Every institute a request names, on the routes of the table in core/caller_rules.py: the path,
both spellings in the query, the clientId header and the body; and the one of a stored row.

Under AI_CALLER_INSTITUTE_NAMES_MODE=enforce each of them must be one the caller is staff of,
under log (the default) the request is served and AI_CALLER_WOULD_REFUSE is written, once per
user, pattern and hour. A name counts as it was sent. The fixtures of
test_caller_rules_ended_login.py drive every route the table has a rule for.
"""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path
from types import SimpleNamespace
from urllib.parse import quote

import httpx
import pytest
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from test_caller_rules_ended_login import (  # noqa: E402,F401
    BASE, SIGN_IN_AGAIN, USER, USERNAME, _refusals, _uses_a_staff_check, app, ask, auth, staff_token, table_routes,
)
from test_ended_login_check import INST, _token, clock  # noqa: E402,F401

from app import config  # noqa: E402
from app.config import get_settings  # noqa: E402
from app.core import caller_rules, recent_keys, security  # noqa: E402
from app.db import db_dependency  # noqa: E402
from app.dependencies import get_course_outline_service  # noqa: E402
from app.routers import ai_task_status, chat_with_pdf, retry, video_generation  # noqa: E402

SWITCH = "AI_CALLER_INSTITUTE_NAMES_MODE"
OTHER = "inst-other"
SECOND = "inst-second"
NOT_STAFF_HERE = (403, {"detail": "Only staff of this institute can do this."}, "no-store")
LINES_IN_USE = caller_rules._names_lines        # the record the module makes; every test has its own

# The caller's institute, or no name, to a comparison that leaves out the white space around a name.
SPELLED = pytest.mark.parametrize("name", [f" {INST}", f"{INST}\u00a0", " "],
                                  ids=["a space before it", "a no-break space after it", "a space"])
# In front of the header with the token: the first Authorization header is not a sign-in.
ANOTHER_FIRST = [("Authorization", "Basic eA==")]

# (query, clientId header, further headers) of a request that names INST and OTHER.
TWO_NAMES = [
    (f"?institute_id={INST}", OTHER, []),
    (f"?instituteId={INST}", OTHER, []),
    (f"?institute_id={INST}&instituteId={OTHER}", INST, []),
    (f"?institute_id={INST}", INST, [("client_id", OTHER)]),
    ("", INST, [("client_id", OTHER)]),
]


@pytest.fixture(autouse=True)
def fresh(caplog, monkeypatch):
    """Called before a request whose lines are looked at: it is the first of its user in the hour."""
    def start():
        monkeypatch.setattr(caller_rules, "_names_lines", recent_keys.RecentKeys(LINES_IN_USE.seconds, LINES_IN_USE.limit))
        caplog.clear()

    monkeypatch.delenv(SWITCH, raising=False)
    start()
    return start


def _named(method, pattern, word="WOULD_REFUSE", user=USER):
    return f"AI_CALLER_{word} reason=institute_names_differ {method} {pattern} user={user}"


def _line(one, word="WOULD_REFUSE"):
    return _named(one.method, one.rule.pattern, word)


@pytest.fixture
def both_modes(fresh, caplog, monkeypatch):  # noqa: F811
    """
    Makes a request without the comparison this switch is about, then under log and under enforce:
    the first answer, and the other two with their lines.
    """
    def make(request):
        with monkeypatch.context() as without:
            without.setattr(caller_rules, "_names_refused", lambda *_: False)
            answers = [request()]
        for mode in (None, "enforce"):
            monkeypatch.setenv(SWITCH, mode) if mode else monkeypatch.delenv(SWITCH, raising=False)
            fresh()
            answers.append((request(), _refusals(caplog)))
        monkeypatch.delenv(SWITCH)
        return answers

    return make


def _staff_routes(table_routes):  # noqa: F811
    return [one for one in table_routes if one.rule.kind == caller_rules.STAFF]


# ── every route of the table ─────────────────────────────────────────────────

def test_every_route_refuses_a_name_of_another_institute_under_enforce(ask, table_routes, fresh, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    routes = _staff_routes(table_routes)
    assert len(routes) > 80
    for one in routes:
        for query, client_id, headers in TWO_NAMES:
            fresh()
            answer, lookups = ask(one.method, one.path + query, staff_token(), client_id, headers)
            assert answer == NOT_STAFF_HERE and lookups == [], (one, query, client_id)
            assert _refusals(caplog) == [_line(one, "REFUSED")], (one, query, client_id)


def test_every_route_serves_it_under_log_and_writes_one_line(ask, table_routes, fresh, caplog, monkeypatch):  # noqa: F811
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
        fresh()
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


def test_an_institute_in_the_path_is_compared_like_the_others(ask, table_routes, auth, fresh, caplog, monkeypatch):  # noqa: F811
    routes = [one for one in table_routes if "{institute_id}" in one.route.path]
    assert len(routes) == 2
    for one in routes:
        path = one.path.replace(INST, OTHER)
        for client_id in (INST, None):
            monkeypatch.delenv(SWITCH, raising=False)
            fresh()
            served, lookups = ask(one.method, path, staff_token(), client_id)
            assert served[0] == 200 and len(lookups) == 1 and _refusals(caplog) == [_line(one)], one
            monkeypatch.setenv(SWITCH, "enforce")
            fresh()
            assert ask(one.method, path, staff_token(), client_id) == (NOT_STAFF_HERE, []), one
            assert _refusals(caplog) == [_line(one, "REFUSED")], one
        auth.settings.super_admin_user_ids = USER
        assert ask(one.method, path, _token(), INST)[0][0] == 200, one
        auth.settings.super_admin_user_ids = ""


# ── a name counts as it was sent ─────────────────────────────────────────────

PLAIN = ("GET", "/video/status/v-1", "/video/status/*")
STAGED = ("GET", "/task-status/get-all", "/task-status/**")


@SPELLED
def test_a_name_in_the_query_with_white_space_is_another_name(both_modes, ask, table_routes, name):  # noqa: F811
    for one in _staff_routes(table_routes):
        key = "institute_id" if one.rule.staged else "instituteId"
        answer, log, enforce = both_modes(lambda: ask(one.method, f"{one.path}?{key}={quote(name)}", staff_token()))
        assert answer[0][0] not in (401, 403, 503), one
        assert log == (answer, [_line(one)]), one
        assert enforce == ((NOT_STAFF_HERE, []), [_line(one, "REFUSED")]), one


@SPELLED
def test_a_name_in_the_path_with_white_space_is_another_name(both_modes, ask, table_routes, name):  # noqa: F811
    for one in [one for one in table_routes if "{institute_id}" in one.route.path]:
        path = one.path.replace(INST, quote(name))
        for client_id in (INST, None):
            answer, log, enforce = both_modes(lambda: ask(one.method, path, staff_token(), client_id))
            assert answer[0][0] == 200 and log == (answer, [_line(one)]), one
            assert enforce == ((NOT_STAFF_HERE, []), [_line(one, "REFUSED")]), one


@pytest.mark.parametrize("header", [b"clientId", b"client_id"])
@pytest.mark.parametrize("method, path, pattern", [PLAIN, STAGED])
def test_only_spaces_and_tabs_around_a_header_value_are_left_out(both_modes, ask, app, method, path, pattern, header):  # noqa: F811
    def request(value):
        async def send():
            # The test client writes a header value as UTF-8, this one sends the bytes it is given.
            transport = httpx.ASGITransport(app=app)
            async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
                return await client.request(method, BASE + path, headers=[
                    (b"authorization", f"Bearer {staff_token()}".encode()), (header, value)])
        response = asyncio.run(send())
        return response.status_code, response.json(), response.headers.get("cache-control")

    own = INST.encode()
    for value in (own + b"\xa0", b"\xa0" + own, b"\xa0", own + b"\x0b", own + b" \xa0 "):
        answer, log, enforce = both_modes(lambda: request(value))
        assert answer[0] not in (401, 403, 503) and log == (answer, [_named(method, pattern)]), value
        assert enforce == (NOT_STAFF_HERE, [_named(method, pattern, "REFUSED")]), value
    for value in (own, b" " + own + b" ", b"\t" + own + b" \t", b"", b" ", b" \t "):
        answer, log, enforce = both_modes(lambda: request(value))
        assert answer[0] not in (401, 403, 503) and log == enforce == (answer, []), value


# ── the switch ───────────────────────────────────────────────────────────────


def _two_names(ask, method, path):  # noqa: F811
    return ask(method, f"{BASE}{path}?institute_id={INST}", staff_token(), OTHER)[0]


@pytest.mark.parametrize("value", [None, "", "log", "off", "refuse", "enforced", "log,enforce", "1"])
def test_a_value_that_is_not_enforce_serves_the_request(ask, fresh, caplog, monkeypatch, value):  # noqa: F811
    if value is not None:
        monkeypatch.setenv(SWITCH, value)
    for method, path, pattern in (PLAIN, STAGED):
        fresh()
        assert _two_names(ask, method, path)[0] not in (401, 403, 503)
        assert _refusals(caplog) == [_named(method, pattern)]


def test_the_value_is_read_like_the_one_of_the_table(ask, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, " Enforce ")
    assert _two_names(ask, *PLAIN[:2]) == _two_names(ask, *STAGED[:2]) == NOT_STAFF_HERE


def test_a_staged_rule_that_only_logs_is_not_applied_to_the_names_either(ask, fresh, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "log")
    assert _two_names(ask, *STAGED[:2])[0] not in (401, 403, 503)
    assert _refusals(caplog) == [_named(STAGED[0], STAGED[2])]
    assert _two_names(ask, *PLAIN[:2]) == NOT_STAFF_HERE        # not staged: always applied
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "off")
    fresh()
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


def test_every_value_of_a_parameter_that_is_sent_twice_counts(ask, fresh, caplog, monkeypatch):  # noqa: F811
    method, path, pattern = PLAIN
    for values in ((INST, OTHER), (OTHER, INST)):
        query = f"?institute_id={INST}" + "".join(f"&instituteId={value}" for value in values)
        monkeypatch.delenv(SWITCH, raising=False)
        fresh()
        assert ask(method, BASE + path + query, staff_token())[0][0] == 200, values
        assert _refusals(caplog) == [_named(method, pattern)], values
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


def test_an_ended_login_is_answered_by_the_table_under_log(ask, auth, caplog, monkeypatch):  # noqa: F811
    token = staff_token()
    auth.end(token, mode="enforce")
    method, path, pattern = PLAIN
    answer, lookups = ask(method, f"{BASE}{path}?institute_id={INST}", token, OTHER)
    assert answer == SIGN_IN_AGAIN and len(lookups) == 1
    assert _refusals(caplog) == [_named(method, pattern), f"AI_CALLER_REFUSED reason=not_signed_in {method} {pattern}"]
    monkeypatch.setenv(SWITCH, "enforce")
    assert ask(method, f"{BASE}{path}?institute_id={INST}", token, OTHER) == (NOT_STAFF_HERE, [])


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_a_persons_own_learning_record_does_not_depend_on_an_institute(ask, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    path = f"{BASE}/analytics/{USER}/summary?institute_id={INST}&instituteId={OTHER}"
    assert ask("GET", path, _token(), OTHER)[0][0] not in (401, 403, 503)
    assert not _refusals(caplog)


def test_the_lines_carry_nothing_of_the_request_but_the_user_id(ask, fresh, caplog, monkeypatch):  # noqa: F811
    token = staff_token()
    for mode in ("log", "enforce"):
        monkeypatch.setenv(SWITCH, mode)
        fresh()
        ask(PLAIN[0], f"{BASE}{PLAIN[1]}?institute_id={INST}", token, "a name\x7f")
        assert len(_refusals(caplog)) == 1
        assert not [line for line in _refusals(caplog) if any(part in line for part in (USERNAME, token, "a name", INST))]


@pytest.mark.parametrize("claim, written", [("a b\nc=d", "a_b_c_d"), ("u" * 500, "u" * 64), (["user-1"], "-"), (None, "-")])
def test_the_user_id_is_written_as_one_bounded_word(ask, caplog, claim, written):  # noqa: F811
    method, path, pattern = PLAIN
    ask(method, f"{BASE}{path}?institute_id={INST}", staff_token(user=claim), OTHER)
    assert _refusals(caplog) == [_named(method, pattern, user=written)]


def test_the_line_is_written_once_per_user_pattern_and_hour(ask, auth, caplog, clock):  # noqa: F811
    auth.add("ravi", "user-2")
    asha, ravi = staff_token(), staff_token(user="user-2", username="ravi")

    def each():
        """What is written when both ask twice at one pattern, each time at another address, and asha at a second one."""
        caplog.clear()
        for token in (asha, ravi, asha, ravi):
            for video in ("v-1", "v-2"):
                assert ask("GET", f"{BASE}/video/status/{video}?institute_id={INST}", token, OTHER)[0][0] == 200
        assert _two_names(ask, *STAGED[:2])[0] not in (401, 403, 503)
        return _refusals(caplog)

    lines = [_named("GET", PLAIN[2]), _named("GET", PLAIN[2], user="user-2"), _named("GET", STAGED[2])]
    assert each() == lines
    clock.value += 3599
    assert each() == []
    clock.value += 1
    assert each() == lines
    assert (LINES_IN_USE.seconds, LINES_IN_USE.limit) == (3600, 10_000)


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


# ── an institute in the body ─────────────────────────────────────────────────

NOT_STAFF_THERE = (*NOT_STAFF_HERE[:2], None)       # the same answer, of a route


@pytest.fixture
def body_routes(ask, app, table_routes):  # noqa: F811
    """The routes that compare the institutes of their body in a dependency. It is the real one here."""
    compares = caller_rules.staff_of_body_institute
    del app.dependency_overrides[compares]
    found = [one for one in table_routes if compares in set(caller_rules._calls(one.route.dependant))]
    assert len(found) >= 20
    return found


@SPELLED
def test_a_name_in_the_body_with_white_space_is_another_name(both_modes, ask, body_routes, name):  # noqa: F811
    for one in body_routes:
        for body in ({"institute_id": name}, {"institute_id": INST, "items": [{"instituteId": name}]}):
            answer, log, enforce = both_modes(lambda: ask(one.method, one.path, staff_token(), body=body))
            assert answer[0][0] not in (401, 403, 503) and log == (answer, [_line(one)]), (one, body)
            assert (enforce[0][0], enforce[1]) == (NOT_STAFF_THERE, [_line(one, "REFUSED")]), (one, body)


def test_a_body_is_compared_for_the_token_the_table_reads(both_modes, ask, body_routes, caplog):  # noqa: F811
    """The first Authorization header is another one: the token is in the second."""
    for one in body_routes:
        answer, log, enforce = both_modes(
            lambda: ask(one.method, one.path, staff_token(), headers=ANOTHER_FIRST, body={"institute_id": OTHER}))
        # A route that has to know its caller reads the first header.
        assert (answer[0][0] == 401) is (one.sign_in == "required") and answer[0][0] not in (403, 503), one
        assert log == (answer, [_line(one)]), one
        assert (enforce[0][0], enforce[1]) == (NOT_STAFF_THERE, [_line(one, "REFUSED")]), one


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_the_institutes_of_a_body_that_are_the_callers_are_served(ask, body_routes, auth, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    two = staff_token(authorities={INST: {"roles": ["TEACHER"]}, SECOND: {"roles": ["ADMIN"]}})
    several = {"institute_id": INST, "items": [{"institute_id": SECOND}, {"instituteId": INST}, {"institute_id": ""}]}
    for one in body_routes:
        for body in (several, {}, {"institute_id": None}, []):
            assert ask(one.method, one.path, two, body=body)[0][0] not in (401, 403, 503), (one, body)
    auth.settings.super_admin_user_ids = USER
    for one in body_routes:
        assert ask(one.method, one.path, _token(), body={"institute_id": OTHER})[0][0] not in (401, 403, 503), one
    assert not _refusals(caplog)


@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_another_institute_in_a_body_is_refused_whatever_the_switch_says(ask, body_routes, fresh, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    for one in body_routes:
        for body in ({"institute_id": OTHER}, {"instituteId": f" {OTHER} "}, {"items": [{"institute_id": INST}, {"institute_id": OTHER}]}):
            fresh()
            assert ask(one.method, one.path, staff_token(), body=body)[0] == NOT_STAFF_THERE, (one, body)
            assert _refusals(caplog) == ["AI_CALLER_REFUSED reason=another_institute_named"], (one, body)


@pytest.fixture
def verified(monkeypatch):
    """One entry for each time a token is verified."""
    real, times = security._decode_jwt_token, []
    monkeypatch.setattr(security, "_decode_jwt_token", lambda *args: times.append(1) or real(*args))
    return times


MANY = 20_000
# As many names, every one of them the caller's institute once the white space is left out.
SPELLED_OUT = [INST + f"{n:015b}".replace("0", " ").replace("1", "\t") for n in range(MANY)]


def test_a_body_with_many_names_verifies_the_token_once(ask, body_routes, fresh, verified, caplog):  # noqa: F811
    assert len(set(SPELLED_OUT)) == MANY
    by_sign_in = {one.sign_in: one for one in body_routes}
    assert set(by_sign_in) == {"required", "optional", "none"}
    for one in by_sign_in.values():
        def verifications(names, lines):
            fresh()
            verified.clear()
            body = {"institute_id": INST, "items": [{"institute_id": name} for name in names]}
            assert ask(one.method, one.path, staff_token(), body=body)[0][0] not in (401, 403, 503), one
            assert _refusals(caplog) == lines, one
            return len(verified)

        with_one = verifications([], [])        # what the route's own sign-in needs comes on top of the one
        assert with_one == 1 or one.sign_in != "none"
        assert verifications([INST] * MANY, []) == verifications(SPELLED_OUT, [_line(one)]) == with_one, one


# ── the body of the course content route ─────────────────────────────────────

CONTENT = "/course/content/v1/generate"


class _Generation:
    """Stands in for the generation service: remembers the institute each run was started for."""

    def __init__(self):
        self.runs = []

    async def generate_content_from_coursetree(self, **values):
        self.runs.append(values["institute_id"])
        yield "data: {}\n\n"

    @property
    def run(self):
        """The institute of the one run there was since the last look, None without one."""
        runs, self.runs[:] = list(self.runs), []
        assert len(runs) <= 1
        return runs[0] if runs else None


@pytest.fixture
def generate(app, auth, monkeypatch):  # noqa: F811
    """Sends one request to the content route of the real app: its own checks are real, the generation is a stub."""
    service = _Generation()
    monkeypatch.setattr(config, "get_settings", lambda: auth.settings)
    monkeypatch.delenv("AI_CALLER_RULES_MODE", raising=False)
    monkeypatch.setattr(app, "dependency_overrides", {
        get_settings: lambda: auth.settings, db_dependency: lambda: None, get_course_outline_service: lambda: service})
    client = TestClient(app)

    def send(body, token=None, client_id=INST, query="", headers=()):
        headers = [*headers, ("Authorization", f"Bearer {token or staff_token()}")]
        headers += [("clientId", client_id)] if client_id else []
        return client.post(BASE + CONTENT + query, json={"course_tree": {"todos": []}, **body}, headers=headers)

    send.runs, send.service = service.runs, service
    return send


SEVERAL = [
    {"institute_id": INST, "course_tree": {"todos": [], "courseMetadata": {"instituteId": OTHER}}},
    {"institute_id": INST, "course_tree": {"todos": [], "courseMetadata": {"institute_id": OTHER}}},
    {"course_tree": {"todos": [], "courseMetadata": {"instituteId": INST, "institute_id": OTHER}}},
    {"institute_id": INST, "instituteId": OTHER},
]


def _content_in_both_modes(both_modes, generate, *args, **more):
    """The request under log and under enforce: its lines, and the institute it was run for (None when it was refused)."""
    def request():
        response = generate(*args, **more)
        run = generate.service.run
        assert response.status_code == 200 or (response.status_code, response.json(), run) == (*NOT_STAFF_THERE[:2], None)
        return response.status_code, response.text, run

    answer, log, enforce = both_modes(request)
    assert answer[0] == 200 and log[0] == answer
    return (log[1], log[0][2]), (enforce[1], enforce[0][2])


CONTENT_LOGGED, CONTENT_REFUSED = [_named("POST", CONTENT)], [_named("POST", CONTENT, "REFUSED")]


@pytest.mark.parametrize("body", SEVERAL)
def test_a_body_that_also_names_another_institute(both_modes, generate, body):  # noqa: F811
    log, enforce = _content_in_both_modes(both_modes, generate, body)
    assert log == (CONTENT_LOGGED, body.get("institute_id")) and enforce == (CONTENT_REFUSED, None)


def test_a_body_that_names_an_institute_only_where_the_route_does_not_read_it(both_modes, generate):  # noqa: F811
    log, enforce = _content_in_both_modes(both_modes, generate, {"instituteId": OTHER})
    assert log == (CONTENT_LOGGED, None) and enforce == (CONTENT_REFUSED, None)


@SPELLED
def test_the_institute_that_is_charged_counts_as_it_was_sent(both_modes, generate, name):  # noqa: F811
    log, enforce = _content_in_both_modes(both_modes, generate, {"institute_id": name})
    assert log == (CONTENT_LOGGED, name) and enforce == (CONTENT_REFUSED, None)
    for key in ("instituteId", "institute_id"):
        log, enforce = _content_in_both_modes(both_modes, generate, {"course_tree": {"courseMetadata": {key: name}}})
        assert log == (CONTENT_LOGGED, None) and enforce == (CONTENT_REFUSED, None), key


def test_the_institute_that_is_charged_is_compared_for_the_token_the_table_reads(both_modes, generate):  # noqa: F811
    log, enforce = _content_in_both_modes(both_modes, generate, {"institute_id": OTHER}, headers=ANOTHER_FIRST)
    assert log == (CONTENT_LOGGED, OTHER) and enforce == (CONTENT_REFUSED, None)


def test_a_content_body_with_many_names_is_like_one_with_a_single_name(generate, fresh, verified, caplog, monkeypatch):  # noqa: F811
    def seen(names, token=None):
        """How often the token was verified, the lines of the table, and the number of lines there are in all."""
        fresh()
        verified.clear()
        assert generate({"institute_id": INST, "items": [{"institute_id": name} for name in names]}, token).status_code == 200
        return len(verified), _refusals(caplog), len(caplog.records)

    verifications, lines, all_lines = seen([])
    assert lines == [] and seen([INST] * MANY) == (verifications, [], all_lines)
    assert seen(SPELLED_OUT) == (verifications, CONTENT_LOGGED, all_lines + 1)
    # A token that is not valid, served while the staged rule of the route only logs.
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "log")
    not_valid = seen([], "not-a-token")
    assert not_valid[1] == [f"AI_CALLER_WOULD_REFUSE reason=not_signed_in POST {CONTENT}"]
    assert seen(SPELLED_OUT, "not-a-token") == not_valid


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
def test_another_institute_that_is_charged_is_refused_whatever_the_switch_says(generate, caplog, monkeypatch, mode):  # noqa: F811
    monkeypatch.setenv(SWITCH, mode)
    for body in ({"institute_id": OTHER}, {"institute_id": OTHER, "instituteId": INST},
                 {"course_tree": {"courseMetadata": {"instituteId": OTHER}}}):
        caplog.clear()
        assert generate(body).status_code == 403
        assert _refusals(caplog) == ["AI_CALLER_REFUSED reason=another_institute_named"]
    assert generate.runs == []


def test_one_line_for_a_request_that_names_others_in_two_places(generate, caplog):  # noqa: F811
    assert generate(SEVERAL[0], client_id=OTHER, query=f"?institute_id={INST}").status_code == 200
    assert _refusals(caplog) == CONTENT_LOGGED


def test_the_body_follows_the_staged_rule_of_its_route(generate, fresh, caplog, monkeypatch):  # noqa: F811
    monkeypatch.setenv(SWITCH, "enforce")
    for rules, lines in (("log", CONTENT_LOGGED), ("off", [])):
        monkeypatch.setenv("AI_CALLER_RULES_MODE", rules)
        fresh()
        assert generate(SEVERAL[0]).status_code == 200
        assert _refusals(caplog) == lines


# ── the institute of a stored row ────────────────────────────────────────────

# What a request needs besides the token to name the row, by the module that reads it.
NAMING_A_ROW = {
    ai_task_status: ("?taskId=t-1", None), retry: ("?taskId=t-1", None),
    chat_with_pdf: ("?pdfId=p-1&userPrompt=why&parentId=t-1", None), video_generation: ("", {"video_id": "v-1"}),
}


class _Stored:
    """The row that every one of these routes finds, and the requests that name it."""
    institute = INST

    def task(self, _task_id):
        return SimpleNamespace(task_type="LECTURE_PLANNER", institute_id=self.institute, result_json="", dynamic_values_map=None,
                               to_status_dict=lambda: {"status": "DONE"}, to_raw_result_dict=lambda: {"result": ""})

    def video(self, _video_id):
        return SimpleNamespace(extra_metadata={"institute_id": self.institute})


@pytest.fixture
def stored(ask, app, table_routes, monkeypatch):  # noqa: F811
    """The routes that compare the institute of a stored row, each with its own comparison."""
    row = _Stored()
    row.requests = []

    async def answer(**_values):
        return []

    for module in (ai_task_status, chat_with_pdf, retry):
        monkeypatch.setattr(module, "AiTaskRepository", lambda _db: SimpleNamespace(get=row.task))
    monkeypatch.setattr(video_generation, "AiVideoRepository", lambda session: SimpleNamespace(get_by_video_id=row.video))
    monkeypatch.setattr(chat_with_pdf, "resolve_models", lambda *_: ("a-model", []))
    monkeypatch.setattr(chat_with_pdf, "chat_with_pdf_service", SimpleNamespace(
        CHAT_USE_CASE="chat", get_thread=lambda _db, _parent: [], generate_chat_response=answer))
    del app.dependency_overrides[video_generation.own_video]
    for one in table_routes:
        endpoint = one.route.endpoint
        by_dependency = video_generation.own_video in set(caller_rules._calls(one.route.dependant))
        in_the_handler = not by_dependency and _uses_a_staff_check(endpoint, set(), {caller_rules.is_staff_of})
        if in_the_handler:
            monkeypatch.setattr(one.route.dependant, "call", endpoint)
        if by_dependency or in_the_handler:
            row.requests.append((one, *NAMING_A_ROW[sys.modules[endpoint.__module__]]))
    assert len(row.requests) == 16
    return row


def _reading(ask, one, query, body, headers=()):  # noqa: F811
    return lambda: ask(one.method, one.path + query, staff_token(), headers=headers, body=body)


def test_a_row_of_the_callers_institute_is_served_in_both_modes(both_modes, ask, auth, stored):  # noqa: F811
    for institute in (INST, None, ""):
        stored.institute = institute
        for one, *naming in stored.requests:
            answer, log, enforce = both_modes(_reading(ask, one, *naming))
            assert answer[0][0] not in (401, 403, 404, 503) and log == enforce == (answer, []), (one, institute)
    stored.institute, auth.settings.super_admin_user_ids = OTHER, USER
    for one, *naming in stored.requests:
        answer, log, enforce = both_modes(_reading(ask, one, *naming, headers=ANOTHER_FIRST))
        assert answer[0][0] not in (401, 403, 404, 503) and log == enforce == (answer, []), one


def test_a_row_is_compared_for_the_token_the_table_reads(both_modes, ask, stored):  # noqa: F811
    """In both modes the row of another institute is not found; when the first header is another one, under enforce."""
    stored.institute = OTHER
    for one, *naming in stored.requests:
        answer, log, enforce = both_modes(_reading(ask, one, *naming))
        assert answer[0][0] == 404 and log == enforce == (answer, []), one
        not_found = answer[0]
        answer, log, enforce = both_modes(_reading(ask, one, *naming, headers=ANOTHER_FIRST))
        assert answer[0][0] not in (401, 403, 404, 503) and log == (answer, [_line(one)]), one
        assert (enforce[0][0], enforce[1]) == (not_found, [_line(one, "REFUSED")]), one


@SPELLED
def test_a_row_counts_for_the_institute_it_is_stored_for(both_modes, ask, stored, name):  # noqa: F811
    stored.institute = name
    for one, *naming in stored.requests:
        answer, log, enforce = both_modes(_reading(ask, one, *naming))
        assert answer[0][0] not in (401, 403, 404, 503) and log == (answer, [_line(one)]), one
        assert enforce[0][0][0] == 404 and enforce[1] == [_line(one, "REFUSED")], one


def test_a_row_follows_the_staged_rule_of_its_route(ask, stored, fresh, caplog, monkeypatch):  # noqa: F811
    stored.institute = OTHER
    monkeypatch.setenv(SWITCH, "enforce")
    staged = [request for request in stored.requests if request[0].rule.staged]
    assert len(staged) == 8
    for one, *naming in staged:
        for rules, lines in (("log", [_line(one)]), ("off", [])):
            monkeypatch.setenv("AI_CALLER_RULES_MODE", rules)
            fresh()
            assert _reading(ask, one, *naming, headers=ANOTHER_FIRST)()[0][0] not in (401, 403, 404, 503), one
            assert _refusals(caplog) == lines, one
