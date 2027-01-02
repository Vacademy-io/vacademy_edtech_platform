"""
The routes under a pattern of the caller table that belong to our own services
(caller_rules.INTERNAL_ROUTES): the internal service token opens them and nothing else does.

Every request goes through the real app: its table, its routing and the route's own check are
real, only what the handler starts is a stub.
"""
from __future__ import annotations

import sys
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi.routing import APIRoute
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app import dependencies  # noqa: E402
from app.app_factory import create_app  # noqa: E402
from app.core import caller_rules, security  # noqa: E402
from app.routers import presentation  # noqa: E402

BASE = "/ai-service"
RUN = BASE + "/ai/presentation/ppt-anim-backfill"
JOB = RUN + "/job-1"
SERVICE = {"X-Internal-Service-Token": "service-token"}
PEOPLE = {
    "teacher": {"user": "u-teacher", "authorities": {"inst-1": {"roles": ["TEACHER"]}}},
    "learner": {"user": "u-learner", "authorities": {"inst-1": {"roles": ["STUDENT"]}}},
}
MISSING = (401, {"detail": "Missing X-Internal-Service-Token header"})
WRONG = (401, {"detail": "Invalid X-Internal-Service-Token"})


@pytest.fixture(scope="module")
def app():
    return create_app()


@pytest.fixture
def planned(monkeypatch):
    """The institutes a plan was made for."""
    found = []

    def plan(institute_id):
        found.append(institute_id)
        return {"institute_id": institute_id, "matched": 0}

    monkeypatch.setattr(presentation.backfill, "build_plan", plan)
    return found


@pytest.fixture
def send(app, planned, monkeypatch):
    settings = SimpleNamespace(internal_service_token="service-token", internal_service_token_accept=None)
    monkeypatch.setattr(dependencies, "get_settings", lambda: settings)
    monkeypatch.setattr(security, "_decode_jwt_token", lambda token, _settings: PEOPLE.get(token))
    monkeypatch.setattr(presentation, "_backfill_jobs", {"job-1": {"job_id": "job-1", "status": "completed"}})
    monkeypatch.delenv("AI_CALLER_RULES_MODE", raising=False)
    client = TestClient(app, follow_redirects=False)

    def one(method, path, who=None, headers=None):
        headers = dict(headers or {})
        if who:
            headers |= {"Authorization": f"Bearer {who}", "clientId": "inst-1"}
        body = {"json": {"institute_id": "inst-9"}} if method == "POST" else {}
        response = client.request(method, path, headers=headers, **body)
        return response.status_code, response.json()

    one.settings = settings
    return one


def test_the_internal_service_token_is_all_the_two_routes_need(send, planned, monkeypatch, caplog):
    for mode in ("enforce", "log", "off"):
        monkeypatch.setenv("AI_CALLER_RULES_MODE", mode)
        assert send("POST", RUN, headers=SERVICE) == (200, {"institute_id": "inst-9", "matched": 0}), mode
        assert send("GET", JOB, headers=SERVICE) == (200, {"job_id": "job-1", "status": "completed"}), mode
        assert send("GET", RUN + "/job-2", headers=SERVICE) == (404, {"detail": "job not found"}), mode
    assert planned == ["inst-9"] * 3
    assert not [r for r in caplog.records if r.getMessage().startswith("AI_CALLER_")]


@pytest.mark.parametrize("who", [None, "not-a-token", "learner", "teacher"])
def test_nobody_else_gets_past_the_token_check(send, planned, who):
    for method, path in (("POST", RUN), ("GET", JOB)):
        assert send(method, path, who) == MISSING, path
        assert send(method, path, who, {"X-Internal-Service-Token": "another"}) == WRONG, path
    assert planned == []


def test_the_token_check_answers_before_the_body_is_validated(app, send, planned):
    """A body that the route would not take gets the same answer as one it would."""
    client = TestClient(app)
    assert client.post(RUN, json={"dry_run": "x"}).status_code == 401
    send.settings.internal_service_token = None
    assert send("POST", RUN, "teacher", SERVICE)[0] == send("GET", JOB, "teacher", SERVICE)[0] == 503
    assert planned == []


def test_the_other_presentation_routes_stay_under_the_staff_rule(send):
    others = [("POST", "/ai/presentation/generateFromData"), ("POST", "/ai/presentation/regenerateASlide"),
              ("POST", "/ai/presentation/animate-pptx"), ("GET", "/ai/presentation/animate-pptx/job-1"),
              # Next to the two routes, and with another method: nothing is served there.
              ("GET", "/ai/presentation/ppt-anim-backfill"), ("POST", "/ai/presentation/ppt-anim-backfill/job-1"),
              ("DELETE", "/ai/presentation/ppt-anim-backfill/job-1"), ("GET", "/ai/presentation/ppt-anim-backfill/a/b"),
              ("POST", "/ai/presentation/ppt-anim-backfills"), ("POST", "/ai/ppt-anim-backfill/presentation")]
    for method, path in others[:-1]:
        rule = caller_rules.rule_for(method, BASE + path, BASE)
        assert rule and rule[0].pattern == "/ai/presentation/**", path
        assert send(method, BASE + path) == (401, {"detail": "Please sign in again."}), path
        assert send(method, BASE + path, "learner")[0] == 403, path
        assert send(method, BASE + path, headers=SERVICE)[0] == 401, path
    assert caller_rules.rule_for("POST", BASE + "/ai/ppt-anim-backfill/presentation", BASE) is None    # no rule names it


def test_every_route_left_out_asks_for_the_internal_service_token(app):
    """Without INTERNAL_ROUTES the table would have a rule for exactly these routes of the app."""
    left_out = []
    for route in app.routes:
        for method in getattr(route, "methods", None) or ():
            segments = caller_rules._segments(caller_rules._relative(route.path, BASE))
            if any(method == m and caller_rules._matches(p, segments) for m, p in caller_rules.INTERNAL_ROUTES):
                left_out.append((method, route.path))
                assert isinstance(route, APIRoute)
                assert route.dependant.dependencies[0].call is dependencies.require_internal_service_token
                assert any(rule.method in ("*", method) and caller_rules._matches(rule.pattern, segments)
                           for rule in caller_rules.RULES)
                assert caller_rules.rule_for(method, route.path, BASE) is None
    assert sorted(left_out) == [("GET", RUN + "/{job_id}"), ("POST", RUN)]


def test_every_spelling_the_router_takes_for_the_two_routes_is_left_out(send):
    for path in (RUN, RUN + "%0A", BASE + "/ai/presentation/ppt%2Danim-backfill"):
        assert send("POST", path) == MISSING, path
        assert send("POST", path, headers=SERVICE)[0] == 200, path
    for path in (JOB, BASE + "/ai/presentation/ppt-anim-backfil%6C/job-1"):
        assert send("GET", path) == MISSING, path
        assert send("GET", path, headers=SERVICE)[0] == 200, path
