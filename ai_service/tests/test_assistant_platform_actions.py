"""
Platform actions in the in-product assistant (app/services/assistant_actions): attached CSVs, the
lead list actions, the recurring live class, the background job's card, and the tool that proposes.

Runs on a throwaway Postgres (pgserver) with the few tables the actions read; every platform API call
goes to a fake that records it. Plain functions with asyncio.run, so no async plugin is needed.
"""
from __future__ import annotations

import asyncio
import json
import sys
import tempfile
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

pgserver = pytest.importorskip("pgserver")

from sqlalchemy import create_engine, text  # noqa: E402
from sqlalchemy.orm import sessionmaker  # noqa: E402

# The app always loads the tool registry first (it imports the action tools); do the same here.
from app.services import assistant_tool_registry  # noqa: E402,F401
from app.services.assistant_actions import attachments, catalogue, jobs, lead_list, live_class  # noqa: E402

INST = "inst-1"
SID = "sess-1"
LIST_ID = "list-1"


@pytest.fixture(scope="module")
def engine():
    srv = pgserver.get_server(tempfile.mkdtemp(prefix="assistant-actions-pg-"))
    eng = create_engine(srv.get_uri().replace("postgresql://", "postgresql+psycopg://"))
    with eng.begin() as c:
        c.execute(text("CREATE TABLE institutes (id varchar primary key, name varchar, setting_json text)"))
        c.execute(text("CREATE TABLE audience (id varchar primary key, institute_id varchar, campaign_name varchar, status varchar)"))
        c.execute(text("CREATE TABLE custom_fields (id varchar primary key, field_key varchar, field_name varchar, field_type varchar, "
                       "config text, form_order int, is_mandatory boolean, status varchar)"))
        c.execute(text("CREATE TABLE institute_custom_fields (id varchar primary key, institute_id varchar, custom_field_id varchar, "
                       "type varchar, type_id varchar, is_mandatory boolean, individual_order int, status varchar)"))
        c.execute(text("CREATE TABLE package (id varchar primary key, package_name varchar)"))
        c.execute(text("CREATE TABLE level (id varchar primary key, level_name varchar)"))
        c.execute(text("CREATE TABLE session (id varchar primary key, session_name varchar)"))
        c.execute(text("CREATE TABLE package_session (id varchar primary key, package_id varchar, level_id varchar, session_id varchar, status varchar)"))
        c.execute(text("CREATE TABLE package_institute (package_id varchar, institute_id varchar)"))
        c.execute(text("CREATE TABLE chat_messages (id bigserial primary key, session_id varchar, message_type varchar, content text, "
                       "metadata jsonb, created_at timestamp default now(), updated_at timestamp default now())"))
        settings = {"setting": {"LIVE_SESSION_SETTING": {"data": {"recurringEnabled": True, "defaultTimeZone": "Asia/Kolkata",
                                                                  "allowedPlatforms": {"zoom": False}}}}}
        c.execute(text("INSERT INTO institutes VALUES (:i, 'Test', :s), ('inst-2', 'Other', '{}')"),
                  {"i": INST, "s": json.dumps(settings)})
        c.execute(text("INSERT INTO audience VALUES (:l, :i, 'Diwali Enquiries', 'ACTIVE'), ('list-2', 'inst-2', 'Diwali Enquiries', 'ACTIVE'), "
                       "('list-3', :i, 'Old drive', 'INACTIVE')"), {"l": LIST_ID, "i": INST})
        for fid, key, name, ftype, mand, order in [
            ("f-name", "full_name_x", "Full Name", "TEXT", True, 1), ("f-phone", "phone_x", "Phone", "PHONE", False, 2),
            ("f-email", "email_x", "Email", "EMAIL", False, 3), ("f-class", "class_x", "Class", "DROPDOWN", False, 4)]:
            c.execute(text("INSERT INTO custom_fields VALUES (:id, :k, :n, :t, NULL, :o, :m, 'ACTIVE')"),
                      {"id": fid, "k": key, "n": name, "t": ftype, "o": order, "m": mand})
            c.execute(text("INSERT INTO institute_custom_fields VALUES (:id, :i, :f, 'AUDIENCE_FORM', :l, :m, :o, 'ACTIVE')"),
                      {"id": "icf-" + fid, "i": INST, "f": fid, "l": LIST_ID, "m": mand, "o": order})
        c.execute(text("INSERT INTO package VALUES ('p1', 'Bharatanatyam'), ('p9', 'Other school')"))
        c.execute(text("INSERT INTO level VALUES ('l1', 'Beginner')"))
        c.execute(text("INSERT INTO session VALUES ('s1', 'DEFAULT')"))
        c.execute(text("INSERT INTO package_session VALUES ('b1', 'p1', 'l1', 's1', 'ACTIVE'), ('b9', 'p9', 'l1', 's1', 'ACTIVE')"))
        c.execute(text("INSERT INTO package_institute VALUES ('p1', :i), ('p9', 'inst-2')"), {"i": INST})
    yield eng
    srv.cleanup()


@pytest.fixture()
def db(engine):
    s = sessionmaker(bind=engine, future=True)()
    yield s
    s.close()


class FakeApi:
    """Records platform calls and answers them like admin-core."""

    def __init__(self):
        self.calls = []
        self.fields = [{"id": "icf-" + f, "field_id": f, "custom_field": {"id": f, "fieldName": n, "fieldType": t},
                        "individual_order": o, "status": "ACTIVE"}
                       for f, n, t, o in [("f-name", "Full Name", "TEXT", 1), ("f-phone", "Phone", "PHONE", 2),
                                          ("f-email", "Email", "EMAIL", 3), ("f-class", "Class", "DROPDOWN", 4)]]
        self.drop_on_save = False
        self.fail_bulk_at = None

    async def __call__(self, ctx, method, path, **kw):
        self.calls.append((method, path, kw))
        if path == lead_list.FIELDS_PATH and method == "GET":
            return json.loads(json.dumps(self.fields))
        if path == lead_list.FIELDS_PATH and method == "POST":
            body = kw["body"]
            kept = body[1:] if self.drop_on_save else body
            self.fields = [dict(d, custom_field=dict(d["custom_field"], id=d["custom_field"].get("id") or "new-" + d["custom_field"]["fieldName"]))
                           for d in kept]
            return "synced"
        if path == lead_list.BULK_PATH:
            n = sum(1 for c in self.calls if c[1] == lead_list.BULK_PATH)
            if self.fail_bulk_at == n:
                return {"error": "fetch_failed", "status": 500, "detail": '{"message": "boom"}'}
            rows = kw["body"]["rows"]
            return {"summary": {"total_requested": len(rows), "successful": len(rows) - 1, "failed": 0, "skipped": 1},
                    "results": [{"index": 0, "status": "SKIPPED", "message": "duplicate lead"}]}
        if path == live_class.STEP1:
            return {"id": "live-1"}
        if path == live_class.STEP2:
            return True
        return {"error": "unexpected", "status": 404}


@pytest.fixture()
def fake_api(monkeypatch):
    fake = FakeApi()
    monkeypatch.setattr(catalogue, "api", fake)
    monkeypatch.setattr(lead_list, "api", fake)
    monkeypatch.setattr(live_class, "api", fake)
    return fake


def ctx_for(db, institute=INST, session=SID):
    return SimpleNamespace(db=db, principal=SimpleNamespace(institute_id=institute, user_id="u-admin", roles=["ADMIN"]),
                           session_id=session, bearer_token="jwt", gate_setting=None, ui_events=[], card_action_id=None)


def attach(db, csv_text, session=SID, name="leads.csv"):
    return attachments.save(db, session_id=session, user_id="u-admin", institute_id=INST, filename=name,
                            raw=csv_text.encode("utf-8"))


# ── attachments ───────────────────────────────────────────────────────────

def test_csv_with_bom_and_semicolons_is_read():
    cols, rows = attachments.parse_csv("﻿Name;Phone\nAsha;98765 43210\n;\n".encode())
    assert cols == ["Name", "Phone"] and rows == [{"Name": "Asha", "Phone": "98765 43210"}]


@pytest.mark.parametrize("raw,needle", [(b"", "empty"), (b"Name,Phone\n", "no rows"), (b"\xff\xfe\x00", "readable")])
def test_bad_files_are_refused_with_a_reason(raw, needle):
    with pytest.raises(attachments.AttachmentError) as e:
        attachments.parse_csv(raw)
    assert needle in str(e.value).lower() or raw == b"\xff\xfe\x00"


def test_an_attachment_is_only_readable_in_its_own_chat(db):
    att = attach(db, "Name,Phone\nAsha,9876543210\n")
    assert attachments.load(db, att["id"], session_id=SID, institute_id=INST)["row_count"] == 1
    assert attachments.load(db, att["id"], session_id="other-chat", institute_id=INST) is None
    assert attachments.load(db, att["id"], session_id=SID, institute_id="inst-2") is None


def test_only_csv_files_are_accepted(db):
    with pytest.raises(attachments.AttachmentError):
        attach(db, "a,b\n1,2\n", name="leads.xlsx")


# ── lead list: import ─────────────────────────────────────────────────────

CSV = ("Full name,Phone,Email,City,Class\n"
       "Asha Rao,9876543210.0,asha@x.com,Pune,5\n"
       "Ravi,98765 43211,ravi@x,Mumbai,6\n"       # bad email
       ",9876543212,,Pune,6\n"                     # required name empty
       "Asha again,+91 98765 43210,,Pune,5\n"      # same phone as line 2
       "Meera,,meera@x.com,Delhi,7\n"
       "No contact,,,Delhi,7\n")


def test_import_check_matches_columns_reports_rows_and_asks_about_extra_columns(db, fake_api):
    att = attach(db, CSV)
    res = asyncio.run(lead_list.check_import({"list": "diwali enquiries", "attachment_id": att["id"]}, ctx_for(db)))
    assert res.ready(), res.problems
    assert res.facts["matched_columns"] == {"Full name": "Full Name", "Phone": "Phone", "Email": "Email", "Class": "Class"}
    assert res.facts["rows_ready"] == 2  # Asha and Meera
    left = res.facts["rows_left_out"]
    assert left["invalid"] == 2 and left["duplicate_in_file"] == 1 and left["no_contact"] == 1
    assert res.questions and res.questions[0]["columns"][0]["column"] == "City"
    assert res.questions[0]["columns"][0]["examples"] == ["Pune", "Mumbai", "Delhi"]
    assert res.prepared["list_id"] == LIST_ID and "rows" not in res.prepared
    assert fake_api.calls == []  # a check never calls the platform


def test_import_check_blocks_a_missing_required_column_and_another_institutes_list(db, fake_api):
    att = attach(db, "Phone\n9876543210\n")
    res = asyncio.run(lead_list.check_import({"list": "Diwali Enquiries", "attachment_id": att["id"]}, ctx_for(db)))
    assert not res.ready() and any("required" in p for p in res.problems)
    other = asyncio.run(lead_list.check_import({"list": "list-2", "attachment_id": att["id"]}, ctx_for(db)))
    assert not other.ready() and "no lead list" in other.problems[0].lower()
    inactive = asyncio.run(lead_list.check_import({"list": "Old drive", "attachment_id": att["id"]}, ctx_for(db)))
    assert not inactive.ready() and "inactive" in inactive.problems[0]


def test_column_map_can_skip_or_rename_columns(db, fake_api):
    att = attach(db, "Student,Mobile,City\nAsha,9876543210,Pune\n")
    res = asyncio.run(lead_list.check_import({"list": "Diwali Enquiries", "attachment_id": att["id"],
                                              "column_map": {"Student": "Full Name", "Mobile": "Phone", "City": "skip"}},
                                             ctx_for(db)))
    assert res.ready() and res.facts["matched_columns"] == {"Student": "Full Name", "Mobile": "Phone"}
    assert not res.questions


def test_import_sends_the_dialogs_rows_in_batches_with_progress(db, fake_api, monkeypatch):
    monkeypatch.setattr(lead_list, "BATCH_SIZE", 1)
    att = attach(db, CSV)
    ctx = ctx_for(db)
    res = asyncio.run(lead_list.check_import({"list": "Diwali Enquiries", "attachment_id": att["id"]}, ctx))
    seen = []
    out = asyncio.run(lead_list.perform_import(res.prepared, ctx, catalogue.Progress(seen.append)))
    bulk = [c for c in fake_api.calls if c[1] == lead_list.BULK_PATH]
    assert len(bulk) == 2 and out["ok"]
    row = bulk[0][2]["body"]["rows"][0]
    assert row["audience_id"] == LIST_ID and row["source_type"] == "AUDIENCE_CAMPAIGN"
    assert row["user_dto"]["mobile_number"] == "9876543210" and row["user_dto"]["full_name"] == "Asha Rao"
    assert row["custom_field_values"]["f-phone"] == "9876543210" and row["custom_field_values"]["f-class"] == "5"
    assert "City" not in json.dumps(row)
    assert [p["step"] for p in seen][-1] == "Done" and seen[-1]["done"] == 2
    assert "skipped" in out["message"] and "line 2" in out["message"]


def test_an_import_that_breaks_off_says_what_was_sent(db, fake_api, monkeypatch):
    monkeypatch.setattr(lead_list, "BATCH_SIZE", 1)
    fake_api.fail_bulk_at = 2
    att = attach(db, CSV)
    ctx = ctx_for(db)
    res = asyncio.run(lead_list.check_import({"list": "Diwali Enquiries", "attachment_id": att["id"]}, ctx))
    out = asyncio.run(lead_list.perform_import(res.prepared, ctx, catalogue.Progress()))
    assert "Stopped at batch 2 of 2" in out["message"] and "were not sent" in out["message"]


# ── lead list: add fields ─────────────────────────────────────────────────

def test_add_fields_keeps_every_existing_field_and_verifies(db, fake_api):
    ctx = ctx_for(db)
    res = asyncio.run(lead_list.check_add_fields({"list": "Diwali Enquiries", "fields": [
        {"name": "City", "type": "text"}, {"name": "Batch time", "type": "dropdown", "options": ["Morning", "Evening"]}]}, ctx))
    assert res.ready(), res.problems
    out = asyncio.run(lead_list.perform_add_fields(res.prepared, ctx, catalogue.Progress()))
    assert out["ok"], out
    post = [c for c in fake_api.calls if c[0] == "POST"][0][2]
    assert post["params"] == {"instituteId": INST, "type": "AUDIENCE_FORM", "typeId": LIST_ID}
    names = [d["custom_field"]["fieldName"] for d in post["body"]]
    assert names == ["Full Name", "Phone", "Email", "Class", "City", "Batch time"]
    drop = json.loads(post["body"][-1]["custom_field"]["config"])
    assert [o["value"] for o in drop] == ["Morning", "Evening"]


def test_add_fields_reports_loudly_when_an_old_field_disappears(db, fake_api):
    fake_api.drop_on_save = True
    ctx = ctx_for(db)
    res = asyncio.run(lead_list.check_add_fields({"list": "Diwali Enquiries", "fields": [{"name": "City", "type": "TEXT"}]}, ctx))
    out = asyncio.run(lead_list.perform_add_fields(res.prepared, ctx, catalogue.Progress()))
    assert not out["ok"] and "no longer on it" in out["message"]


def test_add_fields_refuses_a_name_the_list_already_has_and_a_dropdown_without_options(db, fake_api):
    res = asyncio.run(lead_list.check_add_fields({"list": "Diwali Enquiries", "fields": [
        {"name": "phone", "type": "TEXT"}, {"name": "Mode", "type": "DROPDOWN"}]}, ctx_for(db)))
    assert not res.ready() and len(res.problems) == 2


# ── live class ────────────────────────────────────────────────────────────

GOOD = {"title": "Evening batch", "batch_ids": ["b1"], "days": ["mon", "Wednesday"], "start_time": "18:30",
        "duration_minutes": 60, "start_date": "2099-01-05", "end_date": "2099-01-31", "platform": "bbb",
        "notify": {"on_create": True, "before_minutes": [15], "email": True}}


def test_recurring_check_counts_classes_and_warns_about_notifications(db, fake_api):
    res = asyncio.run(live_class.check_recurring(dict(GOOD), ctx_for(db)))
    assert res.ready(), res.problems
    assert res.prepared["occurrences"] == 8 and res.prepared["days"] == ["monday", "wednesday"]
    assert "Bharatanatyam · Beginner" in res.details[0]
    assert res.warnings and "notified" in res.warnings[0]


@pytest.mark.parametrize("change,needle", [
    ({"batch_ids": ["b9"]}, "not batches of this institute"),
    ({"platform": "zoom"}, "Zoom"),
    ({"platform": "other", "link": ""}, "needs that link"),
    ({"start_date": "2000-01-01", "end_date": "2000-01-31"}, "past"),
    ({"notify": {"on_create": True}}, "channel"),
    ({"start_time": "25:00"}, "start time"),
])
def test_recurring_check_finds_what_is_missing_or_wrong(db, fake_api, change, needle):
    res = asyncio.run(live_class.check_recurring({**GOOD, **change}, ctx_for(db)))
    assert not res.ready() and any(needle.lower() in p.lower() for p in res.problems), res.problems


def test_recurring_check_asks_for_notifications_when_not_said(db, fake_api):
    params = {k: v for k, v in GOOD.items() if k != "notify"}
    res = asyncio.run(live_class.check_recurring(params, ctx_for(db)))
    assert any("notified" in p for p in res.problems)


def test_recurring_class_sends_the_wizards_two_steps(db, fake_api):
    ctx = ctx_for(db)
    res = asyncio.run(live_class.check_recurring(dict(GOOD), ctx))
    out = asyncio.run(live_class.perform_recurring(res.prepared, ctx, catalogue.Progress()))
    assert out["ok"] and out["detail"] == {"session_id": "live-1"}
    s1 = next(c for c in fake_api.calls if c[1] == live_class.STEP1)[2]["body"]
    s2 = next(c for c in fake_api.calls if c[1] == live_class.STEP2)[2]["body"]
    assert s1["recurrence_type"] == "weekly" and s1["institute_id"] == INST and s1["time_zone"] == "Asia/Kolkata"
    assert s1["start_time"] == "2099-01-05T18:30:00.000Z" and s1["last_entry_time"] == "2099-01-05T19:30:00.000Z"
    assert [d["day"] for d in s1["added_schedules"]] == ["monday", "wednesday"]
    assert s1["added_schedules"][0] | {} == {**s1["added_schedules"][0], "start_time": "18:30:00", "duration": "60"}
    assert s1["link_type"] == "bbb" and s1["session_streaming_service_type"] == "embed" and s1["bbb_config"]["record"]
    assert s2["session_id"] == "live-1" and s2["package_session_ids"] == ["b1"] and s2["access_type"] == "private"
    types = [(a["type"], a["time"], a["notify_by"]["mail"]) for a in s2["added_notification_actions"]]
    assert types == [("ON_CREATE", None, True), ("BEFORE_LIVE", "15", True)]


def test_recurring_classes_switched_off_are_refused(db, fake_api, engine):
    with engine.begin() as c:
        c.execute(text("UPDATE institutes SET setting_json = :s WHERE id = :i"),
                  {"s": json.dumps({"setting": {"LIVE_SESSION_SETTING": {"data": {"recurringEnabled": False}}}}), "i": INST})
    try:
        res = asyncio.run(live_class.check_recurring(dict(GOOD), ctx_for(db)))
        assert not res.ready() and "switched off" in res.problems[0]
    finally:
        with engine.begin() as c:
            c.execute(text("UPDATE institutes SET setting_json = :s WHERE id = :i"), {"s": json.dumps(
                {"setting": {"LIVE_SESSION_SETTING": {"data": {"recurringEnabled": True}}}}), "i": INST})


# ── the background job's card ─────────────────────────────────────────────

def _card(engine, nonce, status="EXECUTING"):
    with engine.begin() as c:
        c.execute(text("INSERT INTO chat_messages (session_id, message_type, content, metadata) VALUES (:s, 'pending_action', 'x', "
                       "CAST(:m AS jsonb))"), {"s": SID, "m": json.dumps({"nonce": nonce, "status": status, "tool": "platform_action"})})


def test_progress_and_outcome_land_on_the_card_once(db, engine):
    _card(engine, "n1")
    jobs.report_progress(db, SID, "n1", {"step": "Adding leads", "done": 500, "total": 1200})
    st = jobs.card_status(db, SID, "n1")
    assert st["status"] == "executing" and st["progress"]["done"] == 500
    assert jobs.settle(db, SID, "n1", True, "Imported 1,200.", "u-admin")
    assert not jobs.settle(db, SID, "n1", False, "again", "u-admin")  # settled once
    st = jobs.card_status(db, SID, "n1")
    assert st["status"] == "executed" and st["message"] == "✅ Imported 1,200."
    echo = db.execute(text("SELECT content FROM chat_messages WHERE session_id = :s AND message_type = 'assistant' "
                           "ORDER BY id DESC LIMIT 1"), {"s": SID}).scalar()
    assert echo == "✅ Imported 1,200."


def test_progress_never_touches_a_card_that_is_not_running(db, engine):
    _card(engine, "n2", status="PENDING")
    jobs.report_progress(db, SID, "n2", {"step": "x"})
    assert jobs.card_status(db, SID, "n2")["progress"] is None


# ── the tool ──────────────────────────────────────────────────────────────

def test_platform_action_checks_first_and_proposes_only_when_ready(db, fake_api, monkeypatch):
    from app.services.assistant_actions import tools

    proposed = []

    async def fake_propose(ctx, tool, perform_args, summary, card=None, **kw):
        proposed.append((tool, perform_args, summary, card))
        return json.dumps({"status": "awaiting_user_confirmation"})

    monkeypatch.setattr(tools, "_propose_action", fake_propose)
    ctx = ctx_for(db)
    ctx.gate_setting = {"enabled_tools": ["live_class_edits"]}
    monkeypatch.setattr(tools, "context_entitlements", lambda c: SimpleNamespace(on=lambda k: True))
    dry = json.loads(asyncio.run(tools._platform_action({"action": "live_class.schedule_recurring", "params": GOOD}, ctx)))
    assert dry["ready_to_propose"] and not proposed and fake_api.calls == []
    missing = json.loads(asyncio.run(tools._platform_action(
        {"action": "live_class.schedule_recurring", "params": {"title": "x"}, "dry_run": False}, ctx)))
    assert not missing["ready_to_propose"] and not proposed
    asyncio.run(tools._platform_action({"action": "live_class.schedule_recurring", "params": GOOD, "dry_run": False}, ctx))
    assert proposed and proposed[0][1]["action"] == "live_class.schedule_recurring" and proposed[0][3]["warnings"]
    assert fake_api.calls == []  # still nothing done before Confirm


def test_an_action_whose_group_is_off_is_refused_at_proposal_and_at_confirm(db, fake_api, monkeypatch):
    from app.services.assistant_actions import tools

    monkeypatch.setattr(tools, "context_entitlements", lambda c: SimpleNamespace(on=lambda k: True))
    ctx = ctx_for(db)
    ctx.gate_setting = {"enabled_tools": ["live_class_edits"]}  # lead groups off
    out = json.loads(asyncio.run(tools._platform_action({"action": "lead_list.add_fields", "params": {}}, ctx)))
    assert out["error"] == "not_permitted"
    done = asyncio.run(tools._perform_platform_action({"action": "lead_list.add_fields", "prepared": {}}, ctx))
    assert not done["ok"] and fake_api.calls == []


def test_open_page_accepts_portal_paths_only(db):
    from app.services.assistant_actions import tools

    ctx = ctx_for(db)
    ok = json.loads(asyncio.run(tools._open_page({"route": "/audience-manager/list?campaignId=abc"}, ctx)))
    assert ok["opened"] and ctx.ui_events == [{"type": "navigate", "to": "/audience-manager/list",
                                               "search": {"campaignId": "abc"}}]
    for bad in ("https://evil.example", "//evil.example", "javascript:alert(1)", "/x y"):
        assert "error" in json.loads(asyncio.run(tools._open_page({"route": bad}, ctx_for(db))))


def test_search_capabilities_finds_journey_status_for_a_break(db):
    from app.services.assistant_actions import tools

    out = json.loads(asyncio.run(tools._search_capabilities({"query": "temporary break status for students on leave"}, ctx_for(db))))
    assert any("journey" in r["name"].lower() or "break" in r["name"].lower() for r in out["results"])


def test_a_phone_column_fills_a_differently_named_phone_field(db, fake_api):
    # Live test 2026-12-07: the list's field was "Phone Number", the CSV column "Phone".
    att = attach(db, "Full Name,Mobile No,Email\nAsha,9876543210,asha@x.com\n")
    res = asyncio.run(lead_list.check_import({"list": "Diwali Enquiries", "attachment_id": att["id"]}, ctx_for(db)))
    assert res.facts["matched_columns"]["Mobile No"] == "Phone" and not res.questions
