"""Who may call the dashboard's AI tools (app/core/caller_rules.py)."""
from __future__ import annotations

import os
import sys

import pytest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

from types import SimpleNamespace  # noqa: E402

from fastapi import Depends, FastAPI, HTTPException, Request  # noqa: E402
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


def test_staged_rules_refuse_by_default_and_can_be_set_to_log(client, monkeypatch):
    path = "/task-status/get-all?instituteId=inst-1"
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "log")
    assert _status(client, "GET", path) == 200
    monkeypatch.delenv("AI_CALLER_RULES_MODE")
    assert _status(client, "GET", path) == 401
    assert _status(client, "GET", path, "teacher") == 200
    assert _status(client, "GET", "/task-status/get-result?taskId=t", "teacher", clientId="inst-2") == 403


@pytest.mark.parametrize("path", [
    "/page-builder/v1/generate", "/page-builder/v1/site", "/html-doc/v1/jobs", "/engagement/plan/draft",
    "/engagement/plan/draft/jobs", "/engagement/plan/jobs", "/engagement/plan/illustrate",
    "/coding-question/generate", "/transcript/generate-notes", "/course/assist/v1/text", "/utils/scrape-url",
    "/admin/vimotion/v1/brand-kits/scrape"])
def test_tools_that_spend_credits_are_for_staff(client, monkeypatch, path):
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "off")  # these are not staged
    assert _status(client, "POST", path) == 401
    assert _status(client, "POST", path, "learner", clientId="inst-1") == 403
    assert _status(client, "POST", path, "teacher", clientId="inst-2") == 403
    assert _status(client, "POST", path, "teacher", clientId="inst-1") == 200


def test_service_to_service_drafts_keep_their_own_check(client):
    assert _status(client, "POST", "/engagement/plan/internal/draft/jobs") == 200


def test_a_check_that_breaks_refuses(client, monkeypatch):
    def broken(*_a):
        raise RuntimeError("no claims today")

    monkeypatch.setattr(caller_rules, "_claims", broken)
    assert _status(client, "POST", UPDATE + "inst-1", "teacher") == 503
    assert _status(client, "GET", "/task-status/get-all?instituteId=inst-1", "teacher") == 503
    assert _status(client, "GET", "/health") == 200
    monkeypatch.setenv("AI_CALLER_RULES_MODE", "log")
    assert _status(client, "GET", "/task-status/get-all?instituteId=inst-1", "teacher") == 200


# ── an institute in the body, or on a stored row ─────────────────────────────

@pytest.fixture
def body_client(client):
    app = FastAPI()

    @app.post("/tool", dependencies=[Depends(caller_rules.staff_of_body_institute)])
    async def tool(request: Request):
        return await request.json()

    return TestClient(app)


def _post(client, body, who="teacher"):
    return client.post("/tool", json=body, headers={"Authorization": f"Bearer {who}"} if who else {}).status_code


def test_the_institute_in_the_body_must_be_the_callers(body_client):
    assert _post(body_client, {"institute_id": "inst-1"}) == 200
    assert _post(body_client, {"institute_id": "inst-2"}) == 403
    assert _post(body_client, {"instituteId": "inst-2"}) == 403
    assert _post(body_client, {"institute_id": "inst-1"}, "learner") == 403
    assert _post(body_client, {"items": [{"institute_id": "inst-1"}, {"institute_id": "inst-2"}]}) == 403
    assert _post(body_client, {"items": [{"institute_id": "inst-1"}]}) == 200


def test_a_body_without_an_institute_passes(body_client):
    assert _post(body_client, {"institute_id": None, "items": "x"}) == 200
    assert _post(body_client, ["a list"]) == 200


def test_stored_rows_belong_to_the_institute_that_made_them(client, monkeypatch):
    assert caller_rules.is_staff_of("Bearer teacher", "inst-1")
    assert not caller_rules.is_staff_of("Bearer teacher", "inst-2")
    assert not caller_rules.is_staff_of("Bearer learner", "inst-1")
    assert caller_rules.is_staff_of("Bearer teacher", None)
    TOKENS["root"] = {"user": "u-root", "authorities": {}}
    assert caller_rules.is_staff_of("Bearer root", "inst-2")


def test_a_task_of_another_institute_is_not_found(client):
    from app.routers import ai_task_status

    row = SimpleNamespace(task_type="LECTURE_PLANNER", institute_id="inst-2")
    db = SimpleNamespace(get=lambda _model, _id: row)
    with pytest.raises(HTTPException) as refused:
        ai_task_status._get_task_or_404(db, "t-1", "Bearer teacher")
    assert refused.value.status_code == 404
    row.institute_id = "inst-1"
    assert ai_task_status._get_task_or_404(db, "t-1", "Bearer teacher") is row


def test_a_chat_of_another_institute_is_not_found(client):
    from app.routers import chat_with_pdf

    db = SimpleNamespace(get=lambda _model, _id: SimpleNamespace(institute_id="inst-2"))
    with pytest.raises(HTTPException):
        chat_with_pdf._own_thread_or_404(db, "chat-1", "Bearer teacher")
    chat_with_pdf._own_thread_or_404(db, None, "Bearer teacher")


def test_a_video_of_another_institute_is_not_found(client, monkeypatch):
    from app.routers import video_generation as vg

    owners = {"theirs": "inst-2", "ours": "inst-1", "old": None}
    monkeypatch.setattr(vg, "AiVideoRepository", lambda session: SimpleNamespace(
        get_by_video_id=lambda v: SimpleNamespace(extra_metadata={"institute_id": owners[v]}) if v in owners else None))
    app = FastAPI()
    app.dependency_overrides[vg.db_dependency] = lambda: None

    @app.get("/status/{video_id}", dependencies=[Depends(vg.own_video)])
    def status(video_id: str):
        return {}

    @app.post("/resume", dependencies=[Depends(vg.own_video)])
    def resume(body: dict):
        return {}

    with TestClient(app) as c:
        who = {"Authorization": "Bearer teacher"}
        assert [c.get(f"/status/{v}", headers=who).status_code for v in ("theirs", "ours", "old", "new")] == [404, 200, 200, 200]
        assert [c.post("/resume", json={"video_id": v}, headers=who).status_code for v in ("theirs", "ours")] == [404, 200]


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
