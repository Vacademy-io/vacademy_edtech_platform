"""General platform changes (assistant_actions.api_plans): allowed calls, plan checks, running a plan."""
import json
import types

import pytest

from app.services.assistant_actions import api_plans as ap
from app.services.assistant_actions import catalogue

INST = "inst-1"
STEP1 = "/admin-core-service/live-sessions/v1/create/step1"
STEP2 = "/admin-core-service/live-sessions/v1/create/step2"
DELETE = "/admin-core-service/live-sessions/v1/delete"
BY_ID = "/admin-core-service/get-sessions/by-session-id"


def _plan(**over):
    p = {
        "status": "ready", "summary": "Combine Tuesday classes",
        "steps": [
            {"method": "POST", "path": STEP1, "body": {"title": "Shared", "institute_id": "someone-else"}, "why": "create",
             "undo": {"method": "POST", "path": DELETE, "body": {"ids": ["{{step1.id}}"], "type": "session"}}},
            {"method": "POST", "path": STEP2, "body": {"session_id": "{{step1.id}}", "package_session_ids": ["b1", "b2"]},
             "why": "both batches"},
            {"method": "POST", "path": DELETE, "body": {"ids": ["s-tue"], "type": "schedule"}, "why": "remove Tuesdays"},
        ],
        "checks": [{"path": BY_ID, "params": {"sessionId": "{{step1.id}}"}, "why": "the shared class",
                    "expect": [{"at": "schedule.package_session_ids", "op": "equals", "value": ["b1", "b2"]}]}],
    }
    p.update(over)
    return p


def test_only_the_screens_apis_are_allowed():
    assert ap.write_area("POST", STEP1) == "live_classes"
    assert ap.write_area("GET", STEP1) is None
    assert ap.write_area("POST", "/admin-core-service/v1/audience/campaign") is None
    assert ap.read_area(BY_ID) == "live_classes"
    assert ap.read_area("/admin-core-service/get-sessions/search", "POST") == "live_classes"
    assert ap.read_area("/admin-core-service/live-sessions/v1/delete", "POST") is None
    assert ap.clean_path("https://evil.example/admin-core-service/get-sessions/x?a=1") == "/admin-core-service/get-sessions/x"
    assert ap.clean_path("/admin-core-service/../auth") is None


def test_the_institute_is_always_the_admins():
    out = ap.force_institute({"institute_id": "x", "a": [{"instituteId": "y"}], "b": 1}, INST)
    assert out == {"institute_id": INST, "a": [{"instituteId": INST}], "b": 1}


def test_a_good_plan_passes():
    assert ap.validate_plan(_plan()) == []


@pytest.mark.parametrize("change,needle", [
    (lambda p: p["steps"].append({"method": "POST", "path": "/admin-core-service/v1/payments/refund", "why": "x"}),
     "not an API this assistant may change"),
    (lambda p: p["steps"][1]["body"].update(session_id="{{tuesdayScheduleId}}"), "placeholder"),
    (lambda p: p["steps"][0]["body"].update(x="{{step2.id}}"), "does not run before it"),
    (lambda p: p.update(checks=[]), "no checks"),
    (lambda p: p["checks"][0]["expect"].append({"at": "schedule.added_schedules.length", "op": "count_equals", "value": 3}),
     "not supported"),
    (lambda p: p["steps"][0].update(undo={"method": "POST", "path": "/admin-core-service/v1/x"}), "undo"),
    (lambda p: p.update(steps=p["steps"] * 3), "at most"),
])
def test_unsafe_plans_are_refused(change, needle):
    p = _plan()
    change(p)
    assert any(needle in x for x in ap.validate_plan(p)), ap.validate_plan(p)


def test_step_references_and_checks():
    results = [{"id": "new-1"}, "ok"]
    assert ap.fill({"ids": ["{{step1.id}}"], "t": "class {{step1.id}}"}, results) == {"ids": ["new-1"], "t": "class new-1"}
    data = {"schedule": {"package_session_ids": ["b2", "b1"], "added_schedules": [{"day": "tuesday"}, {"day": "friday"}]}}
    assert ap.check_expectation(data, {"at": "schedule.package_session_ids", "op": "equals", "value": ["b1", "b2"]})[0]
    assert ap.check_expectation(data, {"at": "schedule.added_schedules", "op": "count_equals", "value": 2})[0]
    assert ap.check_expectation(data, {"at": "schedule.added_schedules[*].day", "op": "not_contains", "value": "monday"})[0]
    assert not ap.check_expectation(data, {"at": "schedule.added_schedules[*].day", "op": "not_contains", "value": "tuesday"})[0]


def test_probe_flags_a_check_path_that_is_not_in_the_answer():
    p = _plan(checks=[{"path": BY_ID, "params": {"sessionId": "s1"},
                       "expect": [{"at": "schedule.instructors[0].user_id", "op": "equals", "value": "u"},
                                  {"at": "schedule.package_session_ids", "op": "contains", "value": "b9"}]},
                      {"path": BY_ID, "params": {"sessionId": "{{step1.id}}"}, "expect": [{"at": "nope", "op": "exists"}]}])
    read = lambda path, params, method, body: {"schedule": {"package_session_ids": ["b1"]}, "instructors": []}  # noqa: E731
    problems = ap.probe_checks(p, read, INST)
    assert len(problems) == 1 and "schedule.instructors[0].user_id" in problems[0]


class _Api:
    """Fake admin-core: records calls, answers by path."""

    def __init__(self, fail_on=None):
        self.calls, self.fail_on, self.state = [], fail_on, {"b": ["b1"]}

    async def __call__(self, ctx, method, path, params=None, body=None, **kw):
        self.calls.append((method, path, json.loads(json.dumps(body)) if body is not None else None))
        if path == self.fail_on:
            return {"error": "fetch_failed", "status": 511, "detail": '{"ex": "start_time is null"}'}
        if path == STEP1:
            return {"id": "new-1"}
        if path == STEP2:
            self.state["b"] = body["package_session_ids"]
            return "ok"
        if path == BY_ID:
            if params.get("sessionId") == "new-1" and len(self.calls) > 1:
                return {"schedule": {"package_session_ids": self.state["b"]}}
            return {"schedule": {"package_session_ids": []}}
        return "ok"


def _ctx():
    return types.SimpleNamespace(principal=types.SimpleNamespace(institute_id=INST), db=None)


@pytest.mark.asyncio
async def test_a_plan_runs_in_order_with_the_institute_forced_and_is_read_back(monkeypatch):
    api = _Api()
    monkeypatch.setattr(catalogue, "api", api)
    monkeypatch.setattr(ap, "save_recipe", lambda *a, **k: None)
    out = await ap.execute(_plan(), _ctx(), catalogue.Progress())
    assert out["ok"], out
    writes = [c for c in api.calls if c[1] != BY_ID]
    assert [c[1] for c in writes] == [STEP1, STEP2, DELETE]
    assert writes[0][2]["institute_id"] == INST
    assert writes[1][2]["session_id"] == "new-1"
    assert "Checked by reading it back" in out["message"]


@pytest.mark.asyncio
async def test_a_refused_call_undoes_the_earlier_steps_and_reads_back(monkeypatch):
    api = _Api(fail_on=STEP2)
    monkeypatch.setattr(catalogue, "api", api)
    out = await ap.execute(_plan(), _ctx(), catalogue.Progress())
    assert not out["ok"]
    assert "Call 2" in out["message"] and "Undid call(s) 1" in out["message"]
    assert (("POST", DELETE, {"ids": ["new-1"], "type": "session"}) in api.calls)
    assert not any(c[1] == DELETE and c[2].get("type") == "schedule" for c in api.calls)  # later steps never ran


@pytest.mark.asyncio
async def test_a_result_that_does_not_match_is_reported_as_failed(monkeypatch):
    api = _Api()
    monkeypatch.setattr(catalogue, "api", api)
    p = _plan()
    p["checks"][0]["expect"] = [{"at": "schedule.package_session_ids", "op": "contains", "value": "b3"}]
    out = await ap.execute(p, _ctx(), catalogue.Progress())
    assert not out["ok"] and "does not match the plan" in out["message"]


@pytest.mark.asyncio
async def test_the_tools_are_opt_in_and_assistant_only():
    from app.services.assistant_tool_registry import ASSISTANT_TOOLS
    import app.services.assistant_actions.tools  # noqa: F401

    for name in ("plan_platform_change", "propose_platform_change"):
        spec = ASSISTANT_TOOLS[name]
        assert spec.setting_key == "platform_api" and spec.opt_in and not spec.default_enabled and not spec.default_roles
    assert ASSISTANT_TOOLS["propose_platform_change"].mode == "WRITE"


def test_batch_area_allows_the_learner_screens_apis_and_level_ids_in_paths():
    assert ap.write_area("POST", "/admin-core-service/institute/institute_learner-operation/v1/update") == "batches_enrolments"
    assert ap.write_area("PUT", "/admin-core-service/level/v1/update-level/lvl-123") == "batches_enrolments"
    assert ap.write_area("PUT", "/admin-core-service/level/v1/update-level/a/b") is None
    assert ap.write_area("DELETE", "/admin-core-service/batch/v1/delete-batches") is None  # deletes stay with the team
    assert ap.write_area("DELETE", "/admin-core-service/level/v1/delete-level") is None
    assert ap.read_area("/admin-core-service/institute/institute_learner/get/v2/all", "POST") == "batches_enrolments"


def test_more_than_fifty_records_in_one_call_is_refused():
    reqs = [{"user_id": f"u{i}", "new_state": "b2"} for i in range(51)]
    p = _plan(steps=[{"method": "POST", "path": "/admin-core-service/institute/institute_learner-operation/v1/update",
                      "body": {"operation": "UPDATE_BATCH", "requests": reqs}, "why": "move"}])
    assert any("at most 50" in x for x in ap.validate_plan(p))


def test_live_progress_lines():
    ap.live_start("s1")
    ap.live_add("s1", ap.describe_step("read", {"path": "frontend-admin-dashboard/src/routes/x/-services/useStudentOperations.ts"}))
    ap.live_add("s1", ap.describe_step("find_batch", {"query": "JEE Kota"}))
    view = ap.live_view("s1")
    assert view["steps"] == ["Reading the screen's code", "Finding the batch “JEE Kota”"]
    ap.live_end("s1")
    assert ap.live_view("s1") is None


def test_probe_allows_a_list_that_is_empty_before_the_change():
    p = _plan(checks=[{"path": "/admin-core-service/institute/institute_learner/get/v2/all", "method": "POST", "body": {"name": "K"},
                       "expect": [{"at": "content[0].package_session_id", "op": "equals", "value": "b1"},
                                  {"at": "total_elements", "op": "equals", "value": 1},
                                  {"at": "page_info.size", "op": "equals", "value": 1}]}])
    read = lambda path, params, method, body: {"content": [], "total_elements": 0}  # noqa: E731
    problems = ap.probe_checks(p, read, INST)
    assert len(problems) == 1 and "page_info.size" in problems[0]


def test_creating_a_class_is_not_called_a_delete():
    create = [{"method": "POST", "path": STEP1, "why": "create",
               "body": {"title": "A new Surprise test", "deleted_schedule_ids": [], "added_schedules": []}},
              {"method": "POST", "path": STEP2, "why": "link", "body": {"package_session_ids": ["b1"], "deleted_package_session_ids": []}}]
    assert not ap.removes_something(create)
    assert ap.card_lines({"changes": ["New class"], "steps": create, "deletes": True})[1] == []
    assert ap.removes_something([{"method": "POST", "path": STEP1, "body": {"deleted_schedule_ids": ["s1"]}}])
    assert ap.removes_something([{"method": "POST", "path": DELETE, "body": {"ids": ["x"], "type": "schedule"}}])
    assert ap.removes_something([{"method": "POST", "path": "/admin-core-service/institute/institute_learner-operation/v1/update",
                                  "body": {"operation": "TERMINATE", "requests": []}}])
    details, _ = ap.card_lines({"changes": ["New class"], "steps": create})
    assert not any("/admin-core-service" in d for d in details)
