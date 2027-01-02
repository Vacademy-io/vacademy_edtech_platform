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


# ── every form of a path that the router takes for one route ─────────────────

@pytest.fixture
def routed(client):
    """The table in front of real routes: only a path the router takes reaches a handler."""
    app = FastAPI()
    app.add_middleware(caller_rules.CallerRulesMiddleware, base_path="/ai-service")

    @app.post("/ai-service/content/embed")
    def embed():
        return {"ran": "embed"}

    @app.post("/ai-service/video/generate")
    def generate():
        return {"ran": "generate"}

    @app.get("/ai-service/video/status/{video_id}")
    def video_status(video_id: str):
        return {"ran": "status", "video_id": video_id}

    @app.get("/ai-service/analytics/{user_id}/summary")
    def summary(user_id: str):
        return {"ran": "summary", "user_id": user_id}

    @app.get("/ai-service/models/v1/list")
    def models():
        return {"ran": "models"}

    return TestClient(app)


def _answer(client, method, path, who=None, **headers):
    if who:
        headers["Authorization"] = f"Bearer {who}"
    response = client.request(method, path, headers=headers)
    return response.status_code, (response.json().get("ran") if response.status_code == 200 else None)


def _forms(path, *escaped):
    """The plain path, the given escaped spellings of it, and each of those ending in one line feed."""
    spellings = [path, *escaped]
    return spellings + [s + "%0A" for s in spellings] + [path + "%0a"]


def test_every_form_the_router_takes_for_a_route_gets_the_same_answer(routed):
    # One character of the route, of an earlier segment and of the service prefix written as a
    # percent-escape, with lower-case and upper-case hex digits. The server unescapes the
    # path once before the table and the router read it; the router also takes a path that
    # ends in one line feed for a route that ends in fixed text.
    embed = _forms("/ai-service/content/embed", "/ai-service/content/embe%64", "/ai-service/c%6fntent/embed",
                   "/ai-service/c%6Fntent/embed", "/ai%2dservice/content/embed", "/ai%2Dservice/content/embed",
                   "/%61i-service/content/embed")
    generate = _forms("/ai-service/video/generate", "/ai-service/video/generat%65", "/%61i-service/video/generate")
    for name, forms in (("embed", embed), ("generate", generate)):
        for path in forms:
            assert _answer(routed, "POST", path) == (401, None), path
            assert _answer(routed, "POST", path, "learner", clientId="inst-1") == (403, None), path
            assert _answer(routed, "POST", path, "teacher", clientId="inst-2") == (403, None), path
            assert _answer(routed, "POST", path, "teacher", clientId="inst-1") == (200, name), path

    # One character of an id: the route and the table both see the unescaped id.
    for path in ("/ai-service/video/status/vid-m1", "/ai-service/video/status/vid-%6d1",
                 "/ai-service/video/status/vid-%6D1", "/ai-service/video/statu%73/vid-m1",
                 "/%61i-service/video/status/vid-m1", "/ai-service/video/status/vid-m1%0A"):
        assert _answer(routed, "GET", path) == (401, None), path
        assert _answer(routed, "GET", path, "learner", clientId="inst-1") == (403, None), path
        assert _answer(routed, "GET", path, "teacher", clientId="inst-1") == (200, "status"), path
    assert routed.get("/ai-service/video/status/vid-%6d1", headers={"Authorization": "Bearer teacher"}).json()[
        "video_id"] == "vid-m1"

    # The person in the path.
    for path in _forms("/ai-service/analytics/u-learner/summary", "/ai-service/analytics/u-learne%72/summary",
                       "/ai-service/analytic%73/u-learner/summary", "/ai%2Dservice/analytics/u-learner/summary"):
        assert _answer(routed, "GET", path, "learner") == (200, "summary"), path
        assert _answer(routed, "GET", path, "teacher") == (403, None), path
        assert _answer(routed, "GET", path) == (401, None), path

    # A route the table does not name is still open, in every form the router takes.
    for path in _forms("/ai-service/models/v1/list", "/ai-service/models/v1/lis%74", "/%61i-service/models/v1/list"):
        assert _answer(routed, "GET", path) == (200, "models"), path
    # What the router does not take for the route reaches no handler, with or without a sign-in.
    for path in ("/ai-service/content/embed%0A%0A", "/ai-service/content/embed%0D%0A", "/ai-service/content/embed%20",
                 "/ai-service/content%0A/embed", "/ai-service/content/Embed", "/Ai-service/content/embed"):
        assert _answer(routed, "POST", path, "teacher", clientId="inst-1")[0] == 404, path


def test_a_rule_covers_its_route_and_nothing_next_to_it():
    def rule(method, path):
        found = caller_rules.rule_for(method, path, "/ai-service")
        return found[0].pattern if found else None

    assert rule("POST", "/ai-service/content/embed") == "/content/embed"
    assert rule("POST", "/ai-service/content/embed\n") == "/content/embed"
    assert rule("POST", "/ai-service/video/generate\n") == "/video/generate/**"
    assert rule("GET", "/ai-service/video/status/vid-1\n") == "/video/status/*"
    assert rule("GET", "/ai-service/analytics/u-1/summary\n") == "/analytics/*/**"
    # Plain paths the table does not name stay outside it.
    for path in ("/ai-service/content/embedding", "/ai-service/content/embed/more", "/ai-service/content",
                 "/ai-service/models/v1/list", "/ai-service/models/v1/list\n", "/ai-service/video/urls/v1",
                 "/ai-service/video/status", "/ai-service/video/status/vid-1/frames"):
        assert rule("POST", path) is None, path
    # Only one line feed, and only at the very end, is the same route for the router.
    for path in ("/ai-service/content/embed\n\n", "/ai-service/content/embed\r\n", "/ai-service/content\n/embed",
                 "/ai-service/content/embed ", "/ai-service/content/embed%0A"):
        assert rule("POST", path) is None, path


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


def _request_of(who):
    return Request({"type": "http", "method": "GET", "path": "/", "headers": [(b"authorization", f"Bearer {who}".encode())]})


def test_stored_rows_belong_to_the_institute_that_made_them(client, monkeypatch):
    assert caller_rules.is_staff_of(_request_of("teacher"), "inst-1")
    assert not caller_rules.is_staff_of(_request_of("teacher"), "inst-2")
    assert not caller_rules.is_staff_of(_request_of("learner"), "inst-1")
    assert caller_rules.is_staff_of(_request_of("teacher"), None)
    TOKENS["root"] = {"user": "u-root", "authorities": {}}
    assert caller_rules.is_staff_of(_request_of("root"), "inst-2")


def test_a_task_of_another_institute_is_not_found(client):
    from app.routers import ai_task_status

    row = SimpleNamespace(task_type="LECTURE_PLANNER", institute_id="inst-2")
    db = SimpleNamespace(get=lambda _model, _id: row)
    with pytest.raises(HTTPException) as refused:
        ai_task_status._get_task_or_404(db, "t-1", _request_of("teacher"))
    assert refused.value.status_code == 404
    row.institute_id = "inst-1"
    assert ai_task_status._get_task_or_404(db, "t-1", _request_of("teacher")) is row


def test_a_chat_of_another_institute_is_not_found(client):
    from app.routers import chat_with_pdf

    db = SimpleNamespace(get=lambda _model, _id: SimpleNamespace(institute_id="inst-2"))
    with pytest.raises(HTTPException):
        chat_with_pdf._own_thread_or_404(db, "chat-1", _request_of("teacher"))
    chat_with_pdf._own_thread_or_404(db, None, _request_of("teacher"))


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
