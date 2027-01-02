"""
Setting an institute up for admissions with the assistant (pilot group ``setup_guide``).

  setup_status   what the institute has and what is missing, as a checklist in the order to work
                 through (admin-core GET /v1/setup/status; the same list for a new or an old institute)
  setup_apply    one change at a time, each shown on a confirmation card and run with the admin's JWT
                 only after Confirm: the kind of institute, the lead stages for that kind, classes or
                 courses for a session, an intake

Everything else on the checklist (admission steps from the ready-made process, WhatsApp, AI calling,
automations) is done on its own page: the checklist gives the page and the assistant opens it.

Owner's rule kept here: a session or course is never required of a lead. "Ask every lead" only asks.
"""
from __future__ import annotations

import json
import re
from datetime import date, timedelta
from typing import Any, Dict, List, Optional

from sqlalchemy import text

from ..assistant_tool_registry import (
    ASSISTANT_TOOLS,
    GROUP_LABELS,
    WRITE_PERFORMERS,
    ToolContext,
    ToolSpec,
    _effective_enabled_tools,
    _propose_action,
)
from .catalogue import CheckResult, api, api_failed, institute_setting

GROUP = "setup_guide"
GROUP_LABELS.setdefault(GROUP, "Set-up guide: checks what is set up and helps finish it (pilot)")

KINDS = ("SCHOOL", "UNIVERSITY", "COACHING")
KIND_LABEL = {"SCHOOL": "School", "UNIVERSITY": "College or university", "COACHING": "Coaching"}
STAGE_PACK = {"SCHOOL": "SCHOOL_ADMISSION", "UNIVERSITY": "UNIVERSITY_ADMISSION", "COACHING": "COACHING_ADMISSION"}
DEFAULT_GROUP = {"SCHOOL": "Section A", "UNIVERSITY": "Year 1", "COACHING": "Batch 1"}
HUB = "/audience-manager/onboarding"
SETTING_PATH = "/admin-core-service/institute/setting/v1/save-setting"
MAX_CLASSES, MAX_GROUPS = 30, 6

_BATCHES_SQL = """
SELECT ps.id AS batch_id, p.id AS course_id, p.package_name AS course, l.id AS level_id, l.level_name AS level,
       s.id AS session_id, s.session_name AS session
FROM package_session ps
JOIN package_institute pi ON pi.package_id = ps.package_id
JOIN package p ON p.id = ps.package_id
JOIN level l ON l.id = ps.level_id
JOIN session s ON s.id = ps.session_id
WHERE pi.institute_id = :inst AND ps.status = 'ACTIVE' AND COALESCE(p.status, 'ACTIVE') = 'ACTIVE'
ORDER BY p.package_name, l.level_name
"""


def _norm(s: Any) -> str:
    return re.sub(r"[^a-z0-9]+", "", str(s or "").lower())


def _clean(s: Any, limit: int = 80) -> str:
    return re.sub(r"\s+", " ", str(s or "")).strip()[:limit]


def _natural(s: Any) -> List[Any]:
    """Sort key that puts Class 6 before Class 10."""
    return [int(p) if p.isdigit() else p for p in re.split(r"(\d+)", str(s or "").lower())]


def _batches(ctx: Any) -> List[Dict[str, Any]]:
    try:
        rows = [dict(r) for r in ctx.db.execute(text(_BATCHES_SQL), {"inst": ctx.principal.institute_id}).mappings().all()]
        return sorted(rows, key=lambda b: (_natural(b.get("course")), _natural(b.get("level"))))
    except Exception:  # noqa: BLE001
        ctx.db.rollback()
        return []


def _kind(ctx: Any, given: Any = None) -> Optional[str]:
    """The kind given, else the saved one, else the guess from the type at signup."""
    k = str(given or "").strip().upper()
    if k in ("COLLEGE", "UNIVERSITY"):
        return "UNIVERSITY"
    if k in KINDS:
        return k
    saved = (institute_setting(ctx, "ADMISSION_SETUP") or {}).get("kind")
    if saved in KINDS:
        return saved
    try:
        t = str(ctx.db.execute(text("SELECT type FROM institutes WHERE id = :id"),
                               {"id": ctx.principal.institute_id}).scalar() or "").lower()
    except Exception:  # noqa: BLE001
        ctx.db.rollback()
        t = ""
    if "school" in t:
        return "SCHOOL"
    if "universit" in t or "college" in t:
        return "UNIVERSITY"
    if "coach" in t or "tuition" in t:
        return "COACHING"
    return None


def _iso(value: Any) -> Optional[str]:
    try:
        return date.fromisoformat(str(value)[:10]).isoformat()
    except ValueError:
        return None


# ── checks: resolve names, say what would happen; change nothing ──────────

async def check_set_kind(p: Dict[str, Any], ctx: Any) -> CheckResult:
    res = CheckResult(page=HUB)
    saved = institute_setting(ctx, "ADMISSION_SETUP") or {}
    kind = str(p.get("kind") or "").strip().upper()
    kind = "UNIVERSITY" if kind == "COLLEGE" else kind
    if not kind and saved.get("kind") in KINDS:
        kind = saved["kind"]
    if kind not in KINDS:
        res.problems.append("Say which kind of institute this is: SCHOOL, UNIVERSITY (college or university) or COACHING.")
        return res
    ask = bool(p["ask_every_lead"]) if isinstance(p.get("ask_every_lead"), bool) else bool(saved.get("ask_every_lead"))
    res.summary = f"Set this institute up as: {KIND_LABEL[kind]}"
    res.details = [
        f"Kind of institute: {KIND_LABEL[kind]}" + (f" (was {KIND_LABEL[saved['kind']]})" if saved.get("kind") in KINDS and saved["kind"] != kind else ""),
        "Ask every new lead which session and course they want: " + ("yes" if ask else "no"),
        "Asking is never requiring: a lead who does not know yet is kept and marked \"To ask\".",
    ]
    res.prepared = {"kind": kind, "ask_every_lead": ask, "collapsed": bool(saved.get("collapsed"))}
    return res


async def perform_set_kind(prep: Dict[str, Any], ctx: Any) -> Dict[str, Any]:
    inst = ctx.principal.institute_id
    data = {"kind": prep["kind"], "ask_every_lead": bool(prep.get("ask_every_lead")), "collapsed": bool(prep.get("collapsed"))}
    out = await api(ctx, "POST", SETTING_PATH, params={"instituteId": inst, "settingKey": "ADMISSION_SETUP"},
                    body={"setting_name": "Admission set-up", "setting_data": data})
    failed = api_failed(out)
    if failed:
        return {"ok": False, "message": f"Could not save the kind of institute ({failed})."}
    return {"ok": True, "message": (f"Saved: {KIND_LABEL[prep['kind']]}, asking every lead is "
                                    f"{'on' if data['ask_every_lead'] else 'off'}. See it on [Admissions]({HUB}).")}


async def check_add_lead_stages(p: Dict[str, Any], ctx: Any) -> CheckResult:
    res = CheckResult(page="/settings?selectedTab=leadSettings")
    kind = _kind(ctx, p.get("kind"))
    if kind is None:
        res.problems.append("The kind of institute is not known yet. Ask, then set it with set_kind first.")
        return res
    packs = await api(ctx, "GET", "/admin-core-service/v1/lead-status/starter-packs",
                      params={"instituteId": ctx.principal.institute_id})
    failed = api_failed(packs)
    if failed:
        res.problems.append(f"Could not read the ready-made stage sets ({failed}).")
        return res
    pack = next((x for x in packs or [] if isinstance(x, dict) and x.get("code") == STAGE_PACK[kind]), None)
    if pack is None:
        res.problems.append("There is no ready-made stage set for this kind of institute.")
        return res
    labels = [str(x) for x in (pack.get("labels") or []) if x][:14]
    if pack.get("missing_count") == 0:
        res.problems.append("This institute already has every stage of the ready-made set. Nothing to add; go on to the next item.")
        return res
    res.summary = f"Add the usual lead stages for a {KIND_LABEL[kind].lower()}"
    res.details = ([f"Stages: {', '.join(labels)}"] if labels else []) + [
        "They are added beside the stages you already have; nothing is removed and stages that exist are skipped."]
    res.prepared = {"code": STAGE_PACK[kind], "kind": kind}
    res.facts = {"pack": pack.get("title") or STAGE_PACK[kind], "new_stages": pack.get("missing_count")}
    return res


async def perform_add_lead_stages(prep: Dict[str, Any], ctx: Any) -> Dict[str, Any]:
    out = await api(ctx, "POST", f"/admin-core-service/v1/lead-status/starter-packs/{prep['code']}",
                    params={"instituteId": ctx.principal.institute_id})
    failed = api_failed(out)
    if failed:
        return {"ok": False, "message": f"Could not add the stages ({failed})."}
    added = out.get("created") if isinstance(out, dict) else None
    added = len(added) if isinstance(added, list) else added
    return {"ok": True, "message": ("Lead stages added" + (f" ({added} new)" if isinstance(added, int) else "")
                                    + ". See them in [Lead settings](/settings?selectedTab=leadSettings).")}


def _wanted_classes(raw: Any, default_group: str) -> List[Dict[str, Any]]:
    out, seen = [], set()
    for c in raw if isinstance(raw, list) else []:
        name = _clean(c.get("name") if isinstance(c, dict) else c)
        if not name or _norm(name) in seen:
            continue
        seen.add(_norm(name))
        groups = []
        for g in (c.get("sections") if isinstance(c, dict) and isinstance(c.get("sections"), list) else []):
            g = _clean(g, 40)
            if g and len(g) <= 2:  # "A" -> "Section A"
                g = f"Section {g.upper()}"
            if g and _norm(g) not in {_norm(x) for x in groups}:
                groups.append(g)
        out.append({"name": name, "groups": groups[:MAX_GROUPS] or [default_group]})
    return out[:MAX_CLASSES]


async def check_add_classes(p: Dict[str, Any], ctx: Any) -> CheckResult:
    res = CheckResult(page="/study-library/courses")
    kind = _kind(ctx, p.get("kind"))
    word = "classes" if kind == "SCHOOL" else "programmes" if kind == "UNIVERSITY" else "courses"
    wanted = _wanted_classes(p.get("classes"), DEFAULT_GROUP.get(kind or "", "Batch 1"))
    session = _clean(p.get("session"), 40)
    existing = _batches(ctx)
    sessions = sorted({b["session"] for b in existing if b["session"] and b["session"].upper() != "DEFAULT"})
    if not session and len(sessions) == 1:
        session = sessions[0]
    if not session:
        res.problems.append("Which academic session are these for, e.g. 2027-28?"
                            + (f" Sessions in use: {', '.join(sessions)}." if sessions else ""))
    if not wanted:
        res.problems.append(f"Which {word} should be added? Give their names.")
    have = {_norm(b["course"]) for b in existing}
    new = [c for c in wanted if _norm(c["name"]) not in have]
    skipped = [c["name"] for c in wanted if _norm(c["name"]) in have]
    if wanted and not new:
        res.problems.append(f"All of these already exist: {', '.join(skipped)}. Nothing to add.")
    if res.problems:
        res.facts = {"existing": sorted({b["course"] for b in existing})[:40], "sessions": sessions}
        return res
    known_session = next((b for b in existing if _norm(b["session"]) == _norm(session)), None)
    one = {"classes": "class", "programmes": "programme", "courses": "course"}[word]
    res.summary = f"Add {len(new)} {one if len(new) == 1 else word} for session {known_session['session'] if known_session else session}"
    res.details = [f"{c['name']}: {', '.join(c['groups'])}" for c in new]
    if not known_session:
        res.details.append(f"Session {session} is new and will be created.")
    if skipped:
        res.details.append(f"Already there, left as they are: {', '.join(skipped)}")
    res.details.append("Subjects, fees and students are not touched.")
    res.prepared = {"session": known_session["session"] if known_session else session,
                    "session_id": known_session["session_id"] if known_session else None,
                    "levels": {b["level"]: b["level_id"] for b in existing if _norm(b["session"]) == _norm(session)},
                    "classes": new, "word": word}
    return res


async def perform_add_classes(prep: Dict[str, Any], ctx: Any) -> Dict[str, Any]:
    inst = ctx.principal.institute_id
    session_id, levels = prep.get("session_id"), dict(prep.get("levels") or {})
    done: List[str] = []
    for c in prep["classes"]:
        body = {
            "id": "", "new_course": True, "force_new_course": False, "course_name": c["name"], "thumbnail_file_id": "",
            "contain_levels": True, "is_course_published_to_catalaouge": False, "course_html_description": "",
            "about_the_course_html": "", "why_learn_html": "", "who_should_learn_html": "", "tags": [],
            "course_depth": 5, "status": "ACTIVE",
            "sessions": [{"id": session_id or "", "session_name": prep["session"], "status": "ACTIVE", "start_date": None,
                          "new_session": session_id is None,
                          "levels": [{"id": levels.get(g, ""), "new_level": g not in levels, "level_name": g,
                                      "duration_in_days": 365, "thumbnail_file_id": "", "package_id": "",
                                      "add_faculty_to_course": [], "batch_name": None} for g in c["groups"]]}]}
        created = await api(ctx, "POST", f"/admin-core-service/course/v1/add-course/{inst}", body=body, timeout=60.0)
        failed = api_failed(created)
        course_id = created.strip().strip('"') if isinstance(created, str) else None
        if failed or not course_id:
            return {"ok": False, "message": (
                (f"Added {', '.join(done)}; then " if done else "") + f"'{c['name']}' could not be added"
                + (f" ({failed})." if failed else ".") + " Nothing else was changed.")}
        made = await api(ctx, "GET", f"/admin-core-service/course/v1/{course_id}/batches")
        for b in made if isinstance(made, list) else []:
            session_id = (b.get("session") or {}).get("id") or session_id
            lv = b.get("level") or {}
            if lv.get("level_name") and lv.get("id"):
                levels[lv["level_name"]] = lv["id"]
        done.append(c["name"])
    return {"ok": True, "message": f"Added for {prep['session']}: {', '.join(done)}. See them in [Courses](/study-library/courses)."}


async def check_create_intake(p: Dict[str, Any], ctx: Any) -> CheckResult:
    res = CheckResult(page=f"{HUB}?tab=intakes")
    existing = _batches(ctx)
    if not existing:
        res.problems.append("There are no classes or courses yet. Add them first (add_classes).")
        return res
    sessions = sorted({b["session"] for b in existing if b["session"] and b["session"].upper() != "DEFAULT"})
    session = _clean(p.get("session"), 40) or (sessions[-1] if sessions else "")
    rows = [b for b in existing if _norm(b["session"]) == _norm(session)]
    if not rows:
        res.problems.append(f"No classes are set up for session '{session}'. Sessions in use: {', '.join(sessions)}.")
        return res
    default_seats = p.get("seats") if isinstance(p.get("seats"), int) and 0 < p["seats"] <= 5000 else 40
    asked = p.get("courses") if isinstance(p.get("courses"), list) and p["courses"] else None
    programmes, unknown = [], []
    if asked is None:
        chosen = [(b, default_seats) for b in rows]
    else:
        chosen = []
        for c in asked:
            name = _clean(c.get("name") if isinstance(c, dict) else c)
            seats = c.get("seats") if isinstance(c, dict) and isinstance(c.get("seats"), int) and c["seats"] > 0 else default_seats
            hit = [b for b in rows if _norm(b["course"]) == _norm(name)] or \
                  [b for b in rows if _norm(name) and _norm(name) in _norm(b["course"])]
            if not hit or len({b["course_id"] for b in hit}) > 1:
                unknown.append(name)
                continue
            chosen += [(b, seats) for b in hit]
    if unknown:
        res.problems.append(f"Could not match: {', '.join(unknown)}. Available: {', '.join(sorted({b['course'] for b in rows}))}.")
        return res
    seen = set()
    for b, seats in chosen:
        if (b["course_id"], b["level_id"]) in seen:
            continue
        seen.add((b["course_id"], b["level_id"]))
        programmes.append({"package_id": b["course_id"], "level_id": b["level_id"], "seats": int(seats),
                           "label": b["course"] + (f" · {b['level']}" if sum(1 for x in rows if x["course_id"] == b["course_id"]) > 1 else "")})
    name = _clean(p.get("name")) or f"Admissions {rows[0]['session']}"
    opens = _iso(p.get("opens_on")) or date.today().isoformat()
    closes = _iso(p.get("closes_on")) or (date.fromisoformat(opens) + timedelta(days=120)).isoformat()
    if closes < opens:
        res.problems.append("The closing date is before the opening date.")
        return res
    try:
        clash = ctx.db.execute(text("SELECT 1 FROM intake WHERE institute_id = :i AND lower(name) = lower(:n) AND status <> 'ARCHIVED' LIMIT 1"),
                               {"i": ctx.principal.institute_id, "n": name}).scalar()
    except Exception:  # noqa: BLE001
        ctx.db.rollback()
        clash = None
    if clash:
        res.problems.append(f"An intake called '{name}' already exists. Use another name or open it on the Intakes tab.")
        return res
    res.summary = f"Create the intake '{name}'"
    res.details = [f"Session {rows[0]['session']}, open {opens} to {closes}",
                   "Seats: " + "; ".join(f"{x['label']} {x['seats']}" for x in programmes[:25]),
                   "Admission steps are added next, from the ready-made process on the Steps tab."]
    res.prepared = {"name": name, "session_id": rows[0]["session_id"], "opens_on": opens, "closes_on": closes,
                    "programmes": [{k: x[k] for k in ("package_id", "level_id", "seats")} for x in programmes]}
    return res


async def perform_create_intake(prep: Dict[str, Any], ctx: Any) -> Dict[str, Any]:
    body = {"name": prep["name"], "session_id": prep["session_id"], "sub_org_id": None, "opens_on": prep["opens_on"],
            "closes_on": prep["closes_on"], "status": "ACTIVE", "programmes": prep["programmes"]}
    out = await api(ctx, "POST", "/admin-core-service/v1/intakes", params={"instituteId": ctx.principal.institute_id}, body=body)
    failed = api_failed(out)
    if failed or not (isinstance(out, dict) and out.get("id")):
        return {"ok": False, "message": f"Could not create the intake ({failed or 'no id returned'})."}
    return {"ok": True, "message": f"Intake '{prep['name']}' is created and open. See it on [Intakes]({HUB}?tab=intakes).",
            "detail": {"intake_id": out["id"]}}


ACTIONS = {
    "set_kind": (check_set_kind, perform_set_kind),
    "add_lead_stages": (check_add_lead_stages, perform_add_lead_stages),
    "add_classes": (check_add_classes, perform_add_classes),
    "create_intake": (check_create_intake, perform_create_intake),
}


def _allowed(ctx: ToolContext) -> bool:
    return GROUP in _effective_enabled_tools(ctx.gate_setting, ctx.principal.roles)


# ── tools ─────────────────────────────────────────────────────────────────

async def _setup_status(args: Dict[str, Any], ctx: ToolContext) -> str:
    data = await api(ctx, "GET", "/admin-core-service/v1/setup/status", params={"instituteId": ctx.principal.institute_id})
    failed = api_failed(data)
    if failed or not isinstance(data, dict):
        return json.dumps({"error": "unavailable", "message": "The set-up check could not be read just now."})
    items = [{"key": i.get("key"), "title": i.get("title"), "state": i.get("state"), "detail": i.get("detail"),
              "why": i.get("why_it_matters"), "page": i.get("page"),
              "setup_apply_action": (str(i.get("can_do") or "").replace("setup.", "") or None)}
             for i in data.get("items") or [] if isinstance(i, dict)]
    skip = {str(k) for k in (args.get("skip") or []) if isinstance(k, str)}
    todo = [i for i in items if i["state"] in ("MISSING", "PARTIAL") and i["key"] not in skip]
    have_classes = any(i["key"] == "classes" and i["state"] == "DONE" for i in items)
    nxt = todo[0] if todo else None
    if nxt and nxt["key"] == "session" and len(todo) > 1 and todo[1]["key"] == "classes":
        nxt = todo[1]  # a session is made together with the first classes
    if nxt is None:
        do_now = "Nothing is missing. Say so in one line and offer to open any item's page."
    elif nxt["key"] == "kind":
        do_now = ("If the user said what kind of institute they run, call setup_apply set_kind NOW in this turn "
                  "(ask_every_lead true); otherwise ask which kind: school, college or university, or coaching.")
    elif nxt["key"] == "classes":
        do_now = ("Ask ONE question: which classes or courses (and sections) and which session, offering a default. "
                  "When the user answers, call setup_apply add_classes in that same turn.")
    elif nxt["key"] == "lead_stages" and nxt["setup_apply_action"]:
        do_now = ("Call setup_apply with action add_lead_stages and params {} NOW, in this turn, before you write "
                  "anything. Name only the stages the card lists.")
    elif nxt["key"] == "intake" and nxt["setup_apply_action"]:
        do_now = ("Ask ONE question: open admissions for every class of the session with 40 seats each, from today "
                  "for four months? When the user agrees or gives other numbers, call setup_apply create_intake in "
                  "that same turn.")
    elif nxt["key"] == "ask_every_lead":
        do_now = "Ask whether new leads should be asked their session and course (never required); on yes call setup_apply set_kind with ask_every_lead true in that turn."
    else:
        do_now = (f"This item is done on its page: call open_page with route '{nxt['page']}' NOW and say in one line "
                  "what to do there. Then ask whether to go on to the next item.")
    return json.dumps({
        "kind": data.get("kind"), "suggested_kind": data.get("suggested_kind"),
        "done": data.get("done"), "total": data.get("total"), "items": items,
        "skipped_by_user": sorted(skip) or None,
        "next_item": nxt["key"] if nxt else None,
        "do_now": do_now,
        "process_template_page": f"{HUB}?tab=flows&template={data.get('process_template') or 'school'}",
        "note": ("Work in this order, one item per turn. A confirmation card exists ONLY when setup_apply returned "
                 "awaiting_user_confirmation in this turn: never write that you prepared a card otherwise. Pass the "
                 "keys the user chose to leave for later in 'skip' on every later setup_status call."),
    }, ensure_ascii=False)[:9000]


async def _setup_apply(args: Dict[str, Any], ctx: ToolContext) -> str:
    name = str(args.get("action") or "")
    if name not in ACTIONS:
        return json.dumps({"error": "unknown_action", "actions": list(ACTIONS)})
    if not _allowed(ctx):
        return json.dumps({"error": "not_permitted", "message": "The set-up guide is not enabled for this user's role. Do not retry."})
    params = args.get("params") if isinstance(args.get("params"), dict) else {}
    res = await ACTIONS[name][0](params, ctx)
    if not res.ready():
        out = res.for_model()
        out["next"] = "Ask the user for what is missing in one short question, then call setup_apply again."
        return json.dumps(out, ensure_ascii=False, default=str)[:8000]
    return await _propose_action(ctx, "setup_apply", {"action": name, "prepared": res.prepared}, res.summary,
                                 card={"details": res.details, "warnings": res.warnings, "page": res.page})


async def _perform_setup_apply(args: Dict[str, Any], ctx: ToolContext) -> Dict[str, Any]:
    name = str((args or {}).get("action") or "")
    if name not in ACTIONS:
        return {"ok": False, "message": "This change is no longer available."}
    if not _allowed(ctx):
        return {"ok": False, "message": "The set-up guide is not enabled for your role."}
    result = await ACTIONS[name][1]((args or {}).get("prepared") or {}, ctx)
    return {"ok": bool(result.get("ok")), "done_message": result.get("message"), "message": result.get("message"),
            "detail": result.get("detail")}


WRITE_PERFORMERS["setup_apply"] = _perform_setup_apply


def _fn(name: str, description: str, properties: Dict[str, Any], required: List[str]) -> Dict[str, Any]:
    return {"type": "function", "function": {"name": name, "description": description, "parameters": {
        "type": "object", "properties": properties, "required": required}}}


ASSISTANT_TOOLS["setup_status"] = ToolSpec(
    name="setup_status",
    schema=_fn("setup_status",
               "What this institute has set up for admissions and what is missing, as a checklist in the order to work "
               "through: kind of institute, session, classes or courses, fee plans, counsellors, lead stages, lead "
               "lists, intake, admission steps, WhatsApp, AI calling, automations. Call it FIRST when the user wants "
               "to set up or onboard, says what kind of institute they run, or asks what they are missing; call it "
               "again after each change to see what is next; its do_now says exactly what to do in this turn.",
               {"skip": {"type": "array", "items": {"type": "string"},
                         "description": "Item keys the user chose to leave for later (e.g. fee_plans, counsellors)."}}, []),
    executor=_setup_status,
    setting_key=GROUP,
    phase=2,
    opt_in=True,
)

ASSISTANT_TOOLS["setup_apply"] = ToolSpec(
    name="setup_apply",
    schema=_fn("setup_apply",
               "Make ONE set-up change. It checks first: if something is missing it returns problems to ask the user "
               "about; otherwise it shows a confirmation card and changes nothing until the user presses Confirm. "
               "Actions and params: "
               "set_kind {kind: SCHOOL|UNIVERSITY|COACHING, ask_every_lead: boolean}; "
               "add_lead_stages {} (the usual stages for the saved kind); "
               "add_classes {session: '2027-28', classes: [{name: 'Class 6', sections: ['A','B']}]} (sections optional; "
               "for a college the classes are programmes such as 'BBA', for coaching they are courses); "
               "create_intake {name?, session?, opens_on?: 'YYYY-MM-DD', closes_on?, seats?: default seats per class, "
               "courses?: [{name, seats}]} (courses left out = every class of the session).",
               {"action": {"type": "string", "enum": list(ACTIONS)},
                "params": {"type": "object", "description": "The action's params as described."}},
               ["action", "params"]),
    executor=_setup_apply,
    setting_key=GROUP,
    phase=3,
    mode="WRITE",
    opt_in=True,
)


PROMPT = (
    "SETTING THE INSTITUTE UP (setup_status, setup_apply):\n"
    "- When the user wants to set up or onboard, says what kind of institute they run (\"I run a school\"), or asks "
    "what they are missing, call setup_status FIRST. Then say in two or three short lines what is already done and "
    "what is missing (counts from the tool), and ask ONE question about the first missing item. Never a list of "
    "questions.\n"
    "- Work in the checklist's order, one item per turn. Ask only what fits the kind: a school has classes and "
    "sections, an academic year and parents; a college has programmes, departments and often an entrance test or "
    "interview; a coaching institute has courses and batches, online or offline. Offer a sensible default in the "
    "question (for example the next academic year, or Classes 6 to 10) so the user can just say yes.\n"
    "- If the kind is not saved yet, the first step is setup_apply set_kind with what the user said (ask_every_lead "
    "true unless they object). Then lead stages (add_lead_stages), classes (add_classes), an intake "
    "(create_intake).\n"
    "- Follow the do_now line of setup_status in the SAME turn. A card exists only when setup_apply returned "
    "awaiting_user_confirmation in this turn: NEVER write that you prepared a card, or ask the user to press "
    "Confirm, unless that happened. If the user agrees to a change or says to skip ahead, call the tool first and "
    "write afterwards.\n"
    "- After a card: ONE short line saying what it will do, to press Confirm, and to say 'next' afterwards. When "
    "the user comes back, call setup_status again (with skip = the items they left for later) and go on. Never say "
    "something is done before the card reports it. Name stages, classes and seats only as the tools returned "
    "them.\n"
    "- Items with no setup_apply action (admission steps, fee plans, counsellors, WhatsApp, AI calling, "
    "automations): open the item's page with open_page and say in one line what to do there. For admission steps "
    "open process_template_page: it opens the ready-made process for this kind, where the user unticks steps they "
    "do not use and types the fees.\n"
    "- A session or course is NEVER required of a lead. 'Ask every lead' only asks; a lead who does not know yet "
    "is kept and marked \"To ask\". Never suggest making it mandatory.\n"
    "- Plain words: say class, course, session, intake, lead stage. No ids, no setting names.\n\n"
)


def prompt_for(usable_specs: List[Any]) -> str:
    return PROMPT if any(spec.name == "setup_status" for spec in usable_specs) else ""


_SETUP_WORDS = re.compile(r"\b(set ?up|setup|onboard\w*|what am i missing|i (run|have|own|manage) an? "
                          r"(school|college|university|coaching|institute|academy))\b", re.I)

NUDGE = (
    "SET-UP GUIDE TURN. You do not remember tool calls from earlier turns, only your own words. So: call "
    "setup_status FIRST in this turn (skip = the items the user left for later), then do exactly what its do_now "
    "says, calling setup_apply or open_page BEFORE you write. Writing that a card is ready, that something was "
    "added, or that a page was opened does nothing: only the tools do it. Never say done unless the conversation "
    "shows the card's own result line."
)


def nudge(latest_text: Any, earlier_tool_names: Any, usable_names: Any) -> Optional[str]:
    """The reminder added to a turn of a set-up conversation (the model sees no earlier tool calls)."""
    if "setup_status" not in set(usable_names or ()):
        return None
    earlier = set(earlier_tool_names or ())
    if earlier & {"setup_status", "setup_apply"} or _SETUP_WORDS.search(str(latest_text or "")):
        return NUDGE
    return None
