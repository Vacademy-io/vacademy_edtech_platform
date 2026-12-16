"""Who may call the dashboard's AI tools (app/core/caller_rules.py)."""
from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from fastapi import FastAPI  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402

from app.core import caller_rules, security  # noqa: E402

TOKENS = {
    "teacher": {"user": "u-teacher", "authorities": {"inst-1": {"roles": ["TEACHER"]}}},
    "learner": {"user": "u-learner", "authorities": {"inst-1": {"roles": ["STUDENT"]}}},
}


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setattr(security, "_decode_jwt_token", lambda token, _settings: TOKENS.get(token))
    monkeypatch.setattr(security, "is_platform_staff", lambda user: user["user_id"] == "u-root")
    monkeypatch.delenv("AI_CALLER_RULES_MODE", raising=False)
    app = FastAPI()
    app.add_middleware(caller_rules.CallerRulesMiddleware, base_path="/ai-service")

    @app.api_route("/{path:path}", methods=["GET", "POST"])
    def anything(path: str):
        return {"ok": True}

    return TestClient(app)


def _status(client, method, path, who=None, **headers):
    if who:
        headers["Authorization"] = f"Bearer {who}"
    return client.request(method, "/ai-service" + path, headers=headers).status_code


UPDATE = "/institute/ai-settings/v1/update?institute_id="


def test_settings_change_needs_staff_of_that_institute(client):
    assert _status(client, "POST", UPDATE + "inst-1") == 401
    assert _status(client, "POST", UPDATE + "inst-1", "expired") == 401
    assert _status(client, "POST", UPDATE + "inst-1", "learner") == 403
    assert _status(client, "POST", UPDATE + "inst-2", "teacher") == 403
    assert _status(client, "POST", UPDATE + "inst-1&institute_id=inst-2", "teacher") == 403
    assert _status(client, "POST", UPDATE + "inst-1", "teacher") == 200


def test_extra_slashes_do_not_avoid_the_rule(client):
    assert _status(client, "POST", "//institute/ai-settings/v1/update/?institute_id=inst-1") == 401


def test_learning_record_is_for_the_person(client):
    assert _status(client, "GET", "/analytics/u-learner/summary", "learner") == 200
    assert _status(client, "GET", "/analytics/u-other/summary", "learner") == 403
    assert _status(client, "GET", "/analytics/u-other/summary") == 401


def test_staged_rules_only_log_until_switched_on(client, monkeypatch):
    path = "/task-status/get-all?instituteId=inst-1"
    assert _status(client, "GET", path) == 200
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "enforce")
    assert _status(client, "GET", path) == 401
    assert _status(client, "GET", path, "teacher") == 200
    assert _status(client, "GET", "/task-status/get-result?taskId=t", "teacher", clientId="inst-2") == 403


def test_public_routes_are_untouched(client, monkeypatch):
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "enforce")
    for path in ("/video/urls/v1", "/tts/v1/speak", "/health", "/site-assistant/v1/look", "/tutor/v1/demo/topics",
                 "/models/v1/list"):
        assert _status(client, "GET", path) == 200


def test_every_rule_names_a_real_route():
    from app.app_factory import create_app
    paths = [caller_rules._segments(caller_rules._relative(r.path, "/ai-service")) for r in create_app().routes
             if hasattr(r, "path")]
    for rule in caller_rules.RULES:
        assert any(caller_rules._matches(rule.pattern, p) for p in paths), rule.pattern
