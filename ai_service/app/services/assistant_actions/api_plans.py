"""
General platform changes: the assistant works out the API calls from the code instead of using a
hand-built job.

  plan      plan_platform_change runs a planner (an Isoquant model, like the institute agent) that
            reads the admin screen's code and the Java behind it, reads the institute's current state
            through the screens' own GET APIs, and returns a plan: the exact calls the screen would
            make, what will change in plain words, and checks to run afterwards. Nothing is changed.
  propose   propose_platform_change shows the plan on a confirmation card.
  do        Confirm runs the calls in order with the admin's own login (background job, progress on
            the card), then runs the checks and compares before/after. A plan that worked is kept as a
            recipe the planner finds next time.

What makes it safe is general, not per job:
  - only APIs the admin portal's own screens call, listed per area (AREAS); the admin's JWT, so it can
    never do more than this admin can do by hand; the institute id is always forced to theirs
  - read first: the planner must read the current state and use real ids
  - one card for every change; nothing runs before Confirm
  - after the calls, the checks read the data back; a change that did not land, or landed differently,
    is reported as failed with the before-values in hand
  - at most MAX_STEPS calls; deletes are called out on the card

Adding an area (fees, batches, ...) means adding its APIs and code folders to AREAS, not writing a job.
"""
from __future__ import annotations

import copy
import json
import logging
import re
import threading
import uuid
from dataclasses import dataclass
from typing import Any, Dict, List, Optional, Tuple

from sqlalchemy import text

logger = logging.getLogger(__name__)

MAX_STEPS = 8
#: Most records (learners, dates, ...) one call may change; bigger changes go to the Vacademy team.
MAX_RECORDS = 50
MAX_CHECKS = 6
PLAN_TTL_MINUTES = 60
ADMIN_CORE = "/admin-core-service"


@dataclass(frozen=True)
class Area:
    label: str
    reads: Tuple[str, ...]               # GET path prefixes
    writes: Tuple[Tuple[str, str], ...]  # (method, exact path)
    code: Tuple[str, ...]                # folders the planner reads first
    read_posts: Tuple[str, ...] = ()     # POST paths that only read (searches)
    brief: str = ""                      # where to start: written once per area, not per job


AREAS: Dict[str, Area] = {
    "live_classes": Area(
        label="Live classes",
        reads=(
            f"{ADMIN_CORE}/get-sessions/",
            f"{ADMIN_CORE}/live-session-report/",
            f"{ADMIN_CORE}/live-sessions/",
        ),
        writes=(
            ("POST", f"{ADMIN_CORE}/live-sessions/v1/create/step1"),
            ("POST", f"{ADMIN_CORE}/live-sessions/v1/create/step2"),
            ("POST", f"{ADMIN_CORE}/live-sessions/v1/delete"),
            ("POST", f"{ADMIN_CORE}/live-sessions/v1/create/bulk"),
        ),
        code=(
            "frontend-admin-dashboard/src/routes/study-library/live-session",
            "admin_core_service/src/main/java/vacademy/io/admin_core_service/features/live_session",
        ),
        read_posts=(f"{ADMIN_CORE}/get-sessions/search",),
        brief="""\
- One class (live session) has one join link. Learners of every batch on a class share its link; two
  batches in two classes at the same time get two links. A class repeats weekly on some weekdays; every
  date is its own schedule row with its own id.
- A batch on a class gets EVERY date of that class. Adding a batch to a class that also meets on other days
  gives that batch those days too. To share only some days (e.g. two batches meet together on Tuesday but
  apart on other days), create a class with just the shared days and both batches, and remove those days'
  dates from each batch's own class.
- Times: the screen sends start_time / last_entry_time as the class's LOCAL wall-clock time with a "Z"
  suffix (7 PM in Asia/Kolkata on 8 Dec → "2026-12-08T19:00:00.000Z"); never convert to UTC. Schedule rows
  use "HH:MM:00" and duration in minutes as a string; day names are lowercase ("tuesday").
- Find classes by title: POST /admin-core-service/get-sessions/search with body
  {"institute_id": ..., "search_query": "<words of the title>", "page": 0, "size": 20} → sessions[] (one per
  upcoming date) with session_id, title, meeting_date, start_time, package_session_details (its batches).
  Batch names: find_batch. Class titles are not batch names.
- Everything about one class: GET /admin-core-service/get-sessions/by-session-id?sessionId=<id> →
  schedule{...}: every setting, package_session_ids (its batches) and added_schedules (one row per date:
  id, day, meetingDate, startTime, duration, link).
- The edit screen: frontend-admin-dashboard/src/routes/study-library/live-session/-constants/helper.ts
  (transformFormToDTOStep1 / transformFormToDTOStep2 build the edit requests). Step 1 (create/step1 with
  session_id) carries the class's settings and its schedules: updated_schedules (rows kept, with their ids),
  added_schedules, deleted_schedule_ids. Copy every current value from by-session-id; read the Java service
  to see which fields are cleared when left out. Step 2 (create/step2) carries who it is for:
  package_session_ids and deleted_package_session_ids, access_type.
- Remove some dates of a class (e.g. its Tuesdays): POST /admin-core-service/live-sessions/v1/delete
  {"ids": [<the dates' schedule ids>], "type": "schedule", "notify_students": false}. Simplest way to
  remove days; the rest of the class is untouched. (Removing a class's last date deletes the class.)
- Delete a whole class: the same call with {"ids": [<ONE class id>], "type": "session", "notify_students":
  false}. Only the FIRST id is used, so one call per class.
- An edit through step 1 must carry ALL the class's current values (title, start_time, last_entry_time,
  session_end_date, recurrence_type, link_type, time_zone, waiting room, bbb_config, ...), copied from
  by-session-id; without start_time it fails, and it is not all-or-nothing (dates can be deleted before it
  fails).
- Step 1 answers {"id": "<class id>", ...}; a new class's id is {{step1.id}} in later steps and checks.
- Checks: one GET by-session-id per class you change or create (a new one: sessionId {{stepN.id}}), with
  expectations on schedule.added_schedules[*].day, schedule.added_schedules[*].meetingDate and
  schedule.package_session_ids. Not the search (it mixes every class's dates).""",
    ),
    "batches_enrolments": Area(
        label="Batches and enrolments",
        reads=(
            f"{ADMIN_CORE}/institute/v1/",
            f"{ADMIN_CORE}/course/v1/",
            f"{ADMIN_CORE}/batch/v1/",
            f"{ADMIN_CORE}/level/v1/get-levels",
        ),
        read_posts=(
            f"{ADMIN_CORE}/institute/institute_learner/get/v2/all",
            f"{ADMIN_CORE}/institute/institute_learner/get/v2/by-user-ids",
            f"{ADMIN_CORE}/institute/institute_learner/get/v2/all/user-ids",
        ),
        writes=(
            ("POST", f"{ADMIN_CORE}/institute/institute_learner-operation/v1/update"),
            ("POST", f"{ADMIN_CORE}/institute/institute_learner-operation/v1/add-package-sessions"),
            ("POST", f"{ADMIN_CORE}/institute/institute_learner-operation/v1/re-enroll-learner"),
            ("POST", f"{ADMIN_CORE}/institute/institute_learner/v1/learner/enroll"),
            ("POST", f"{ADMIN_CORE}/v2/admin/learner/enroll"),
            ("POST", f"{ADMIN_CORE}/level/v1/add-level"),
            ("PUT", f"{ADMIN_CORE}/level/v1/update-level/{{levelId}}"),
        ),
        code=(
            "frontend-admin-dashboard/src/routes/manage-students/students-list",
            "frontend-admin-dashboard/src/routes/manage-institute/batches",
            "frontend-admin-dashboard/src/routes/study-library/courses/course-details",
            "frontend-admin-dashboard/src/services/enrollment-actions.ts",
            "admin_core_service/src/main/java/vacademy/io/admin_core_service/features/institute_learner",
            "admin_core_service/src/main/java/vacademy/io/admin_core_service/features/learner",
            "admin_core_service/src/main/java/vacademy/io/admin_core_service/features/level",
        ),
        brief="""\
- A batch is a package_session: course (package) x level x session (year). The level is often the centre
  or branch ("Kota (Head Office)") and the SAME level is shared by many batches: renaming a level renames it
  in every course that uses it. find_batch turns a batch name into its package_session_id.
- Find learners: POST /admin-core-service/institute/institute_learner/get/v2/all?pageNo=0&pageSize=50 with
  the filter body the students list sends (students-list/-services/getStudentTable.ts and its
  StudentFilterRequest type): name, package_session_ids, statuses, institute_ids, ... → content[] with
  user_id, full_name, package_session_id, status, expiry. A learner can be in several batches (one row each).
- Change a learner's enrolment (the students list's actions, students-list/-services/useStudentOperations.ts
  and useBulkOperations.ts): POST /admin-core-service/institute/institute_learner-operation/v1/update with
  {"operation": ..., "requests": [{"user_id", "new_state", "institute_id", "current_package_session_id"}]}.
  Operations include UPDATE_BATCH (move to another batch: new_state = new package_session_id), ADD_EXPIRY,
  MAKE_INACTIVE, TERMINATE; read InstituteStudentOperationController and its service for all of them and
  what each one does to the learner's access, fees and other batches.
- Put a learner already in the institute into ANOTHER batch as well (keeping the current one):
  add-package-sessions (students-list/-services/reRegisterStudent.tsx). Re-enrol a past learner:
  re-enroll-learner. A new person: institute_learner/v1/learner/enroll (enroll-student-manually) or, with a
  paid plan, v2/admin/learner/enroll (services/enrollment-actions.ts). Moving vs adding matters: UPDATE_BATCH
  takes them OUT of the old batch.
- New batch in a course: POST /admin-core-service/level/v1/add-level?packageId&sessionId&instituteId
  (course-details/-services/add-level.ts). Rename a level: PUT /admin-core-service/level/v1/update-level/{id}.
  A course's batches: GET /admin-core-service/course/v1/{courseId}/batches.
- Deleting batches or levels is not done here (return not_possible: the team does it). At most 50 learners
  in one change.
- Checks: read the learners back with the same student-list search (POST, filtered to the batch or names).""",
    ),
}

#: Code the planner may read: the admin screens and the services behind them.
CODE_ROOTS = ("frontend-admin-dashboard/src", "admin_core_service/src")
_INSTITUTE_KEYS = {"instituteId", "institute_id"}
_AT = re.compile(r"[A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+|\[\*\]|\[\d+\])*")
_TEMPLATE = re.compile(r"\{\{\s*step(\d+)((?:\.[A-Za-z0-9_]+|\[\d+\])*)\s*\}\}")


# ── which calls are allowed ───────────────────────────────────────────────

def clean_path(path: Any) -> Optional[str]:
    """The API path without host or query, or None when it is not a plain admin-core path."""
    p = str(path or "").strip()
    p = re.sub(r"^https?://[^/]+", "", p).split("?", 1)[0].split("#", 1)[0]
    if not p.startswith("/") or ".." in p or "//" in p or not re.fullmatch(r"[A-Za-z0-9_\-/.{}]+", p):
        return None
    return p


def read_area(path: str, method: str = "GET") -> Optional[str]:
    if str(method).upper() == "POST":
        return next((k for k, a in AREAS.items() if path in a.read_posts), None)
    return next((k for k, a in AREAS.items() if any(path.startswith(r) for r in a.reads)), None)


def _path_matches(pattern: str, path: str) -> bool:
    """An allowed path; {name} in it stands for one id segment."""
    if "{" not in pattern:
        return pattern == path
    rx = "".join(re.escape(part) if not part.startswith("{") else r"[A-Za-z0-9_\-]+"
                 for part in re.split(r"(\{[^}]+\})", pattern))
    return re.fullmatch(rx, path) is not None


def write_area(method: str, path: str) -> Optional[str]:
    m = str(method or "").upper()
    return next((k for k, a in AREAS.items() if any(m == wm and _path_matches(wp, path) for wm, wp in a.writes)), None)


def force_institute(value: Any, institute_id: str) -> Any:
    """Every instituteId / institute_id in params or body set to the admin's own institute."""
    if isinstance(value, dict):
        return {k: (institute_id if k in _INSTITUTE_KEYS else force_institute(v, institute_id)) for k, v in value.items()}
    if isinstance(value, list):
        return [force_institute(v, institute_id) for v in value]
    return value


def allowed_apis_text() -> str:
    lines = []
    for key, a in AREAS.items():
        lines.append(f"{a.label} ({key}): reads GET {', '.join(p + '*' for p in a.reads)}"
                     + (f" and POST {', '.join(a.read_posts)}" if a.read_posts else "") + "; changes "
                     + ", ".join(f"{m} {p}" for m, p in a.writes))
        if a.brief:
            lines.append(f"Where to start ({a.label}):\n{a.brief}")
    return "\n".join(lines)


def _largest_list(value: Any) -> int:
    if isinstance(value, list):
        return max([len(value)] + [_largest_list(v) for v in value])
    if isinstance(value, dict):
        return max([0] + [_largest_list(v) for v in value.values()])
    return 0


def validate_plan(plan: Dict[str, Any]) -> List[str]:
    """Why a plan cannot be shown (empty when it can)."""
    problems: List[str] = []
    steps = plan.get("steps") or []
    if not isinstance(steps, list) or not steps:
        return ["The plan has no steps."]
    if len(steps) > MAX_STEPS:
        problems.append(f"The plan has {len(steps)} calls; at most {MAX_STEPS}.")
    for i, s in enumerate(steps, 1):
        if not isinstance(s, dict):
            problems.append(f"Step {i} is not an object.")
            continue
        path = clean_path(s.get("path"))
        if path is None or write_area(s.get("method"), path) is None:
            problems.append(f"Step {i}: {s.get('method')} {s.get('path')} is not an API this assistant may change.")
        big = _largest_list(s.get("body"))
        if big > MAX_RECORDS:
            problems.append(f"Step {i} changes {big} records in one go; at most {MAX_RECORDS} here. Bigger changes go to the "
                            "Vacademy team (return not_possible) or ask the admin to narrow it down.")
        undo = s.get("undo")
        if undo:
            upath = clean_path((undo or {}).get("path")) if isinstance(undo, dict) else None
            if upath is None or write_area(undo.get("method"), upath) is None:
                problems.append(f"Step {i}: its undo is not an API this assistant may call.")
        text_ = json.dumps([s.get("body"), s.get("params"), undo])
        for m in _TEMPLATE.finditer(json.dumps([s.get("body"), s.get("params")])):
            if not 1 <= int(m.group(1)) < i:
                problems.append(f"Step {i} refers to step{m.group(1)}, which does not run before it.")
        for m in _TEMPLATE.finditer(json.dumps(undo)):  # an undo runs after its own step
            if not 1 <= int(m.group(1)) <= i:
                problems.append(f"Step {i}'s undo refers to step{m.group(1)}, which has not run by then.")
        for ph in re.findall(r"\{\{[^}]*\}\}", text_):
            if not _TEMPLATE.fullmatch(ph):
                problems.append(f"Step {i} still has a placeholder {ph}; use the real value you read.")
    checks = plan.get("checks") or []
    if not isinstance(checks, list) or not checks:
        problems.append("The plan has no checks to read the result back.")
    for c in checks[:MAX_CHECKS] if isinstance(checks, list) else []:
        path = clean_path((c or {}).get("path"))
        if path is None or read_area(path, (c or {}).get("method") or "GET") is None:
            problems.append(f"Check {(c or {}).get('path')} is not an API this assistant may read.")
        for e in (c or {}).get("expect") or []:
            at = str((e or {}).get("at") or "")
            if at and (not _AT.fullmatch(at) or re.search(r"\.(length|size|count)$", at)):
                problems.append(f"Check path '{at}' is not supported: use dotted keys, [*] and [n] only "
                                "(count_equals counts the values found).")
        for m in _TEMPLATE.finditer(json.dumps(c)):
            if not 1 <= int(m.group(1)) <= len(steps):
                problems.append(f"A check refers to step{m.group(1)}, which is not in the plan.")
    return problems


def probe_checks(plan: Dict[str, Any], read: Any, institute_id: str) -> List[str]:
    """Run each check's read on the data as it is now; a path that is not in the answer is a wrong path.

    Checks on a record the plan creates ({{stepN}} in the request) are skipped; so are 'missing' checks."""
    problems: List[str] = []
    for c in (plan.get("checks") or [])[:MAX_CHECKS]:
        if _TEMPLATE.search(json.dumps([c.get("params"), c.get("body")])):
            continue
        m = str(c.get("method") or "GET").upper()
        data = read(clean_path(c.get("path")), force_institute(c.get("params") or {}, institute_id), m,
                    force_institute(c.get("body"), institute_id) if m == "POST" and c.get("body") else None)
        if isinstance(data, dict) and data.get("error"):
            problems.append(f"Check {c.get('path')} {c.get('params') or ''} could not be read now: {str(data)[:160]}")
            continue
        for e in c.get("expect") or []:
            at = str(e.get("at") or "")
            if at and e.get("op") != "missing" and _wrong_path(data, at):
                problems.append(f"Check path '{at}' is not in the answer of {c.get('path')} (look at its real shape).")
    return problems


def _wrong_path(data: Any, at: str) -> bool:
    """True when the path asks for a key the answer's objects do not have. A list that is empty now (the
    change will fill it) is not wrong."""
    cur = [data]
    for part in re.findall(r"[^.\[\]]+|\[\*\]|\[\d+\]", at):
        step: List[Any] = []
        for v in cur:
            step.extend(dig(v, part))
        if not step:
            if part.startswith("["):
                return False  # indexing an empty list: fine before the change
            dicts = [v for v in cur if isinstance(v, dict)]
            lists = [v for v in cur if isinstance(v, list)]
            if lists and not any(lists):
                return False
            return bool(dicts) or not lists
        cur = step
    return False


# ── reading values: {{step1.id}} and checks' "at" paths ────────────────────

def dig(value: Any, path: str) -> List[Any]:
    """Values at a dotted path; `[*]` and `[n]` index lists, a key on a list maps over it."""
    cur = [value]
    for part in re.findall(r"[^.\[\]]+|\[\*\]|\[\d+\]", path or ""):
        nxt: List[Any] = []
        for v in cur:
            if part == "[*]":
                nxt.extend(v if isinstance(v, list) else [])
            elif part.startswith("["):
                i = int(part[1:-1])
                if isinstance(v, list) and -len(v) <= i < len(v):
                    nxt.append(v[i])
            elif isinstance(v, dict) and part in v:
                nxt.append(v[part])
            elif isinstance(v, list):
                nxt.extend(x[part] for x in v if isinstance(x, dict) and part in x)
        cur = nxt
    return cur


def fill(value: Any, results: List[Any]) -> Any:
    """Replace {{stepN}} / {{stepN.field}} with what step N answered (a whole string keeps its type)."""
    if isinstance(value, dict):
        return {k: fill(v, results) for k, v in value.items()}
    if isinstance(value, list):
        return [fill(v, results) for v in value]
    if not isinstance(value, str) or "{{" not in value:
        return value

    def one(m: re.Match) -> Any:
        n = int(m.group(1))
        got = results[n - 1] if 0 < n <= len(results) else None
        if m.group(2):
            vals = dig(got, m.group(2).lstrip("."))
            got = vals[0] if vals else None
        if isinstance(got, str):
            got = got.strip().strip('"')
        return got

    whole = _TEMPLATE.fullmatch(value.strip())
    if whole:
        return one(whole)
    return _TEMPLATE.sub(lambda m: str(one(m)), value)


def check_expectation(data: Any, exp: Dict[str, Any]) -> Tuple[bool, str]:
    at, op, want = str(exp.get("at") or ""), str(exp.get("op") or "equals"), exp.get("value")
    vals = dig(data, at) if at else [data]
    if len(vals) == 1 and isinstance(vals[0], list):  # the path names a list: check its items
        vals = vals[0]
    norm = [str(v).lower() for v in vals]
    w = str(want).lower()
    if op == "equals" and isinstance(want, list):
        ok = sorted(norm) == sorted(str(x).lower() for x in want)
    elif op == "equals":
        ok = len(vals) >= 1 and all(n == w for n in norm)
    elif op == "contains":
        ok = any(w == n or w in n for n in norm)
    elif op == "not_contains":
        ok = not any(w == n or w in n for n in norm)
    elif op == "exists":
        ok = bool(vals)
    elif op == "missing":
        ok = not vals
    elif op == "count_equals":
        ok = len(vals) == int(want or 0)
    else:
        return False, f"unknown check '{op}'"
    shown = ", ".join(str(v) for v in vals[:6]) + (" …" if len(vals) > 6 else "")
    return ok, f"{at or 'answer'} {op} {want}: found [{shown}]"


def _empty(value: Any) -> bool:
    """No data at all: nulls, empty lists and dicts all the way down (a record that does not exist yet)."""
    if isinstance(value, dict):
        return all(_empty(v) for v in value.values())
    if isinstance(value, list):
        return all(_empty(v) for v in value)
    return value in (None, "", False)


def diff(before: Any, after: Any, path: str = "", out: Optional[List[str]] = None, limit: int = 12) -> List[str]:
    """Leaf paths whose value changed (for the outcome: what actually changed)."""
    out = [] if out is None else out
    if len(out) >= limit:
        return out
    if isinstance(before, dict) and isinstance(after, dict):
        for k in sorted(set(before) | set(after)):
            diff(before.get(k), after.get(k), f"{path}.{k}" if path else str(k), out, limit)
    elif isinstance(before, list) and isinstance(after, list) and len(before) == len(after):
        for i, (b, a) in enumerate(zip(before, after)):
            diff(b, a, f"{path}[{i}]", out, limit)
    elif before != after:
        if isinstance(before, list) and isinstance(after, list):
            out.append(f"{path}: {len(before)} → {len(after)} items")
        else:
            out.append(f"{path}: {str(before)[:60]} → {str(after)[:60]}")
    return out


# ── storage: plans between plan and propose, recipes that worked ──────────

_ready = False
_lock = threading.Lock()
_ENSURE = [
    """
    CREATE TABLE IF NOT EXISTS assistant_api_plans (
        id           VARCHAR(36) PRIMARY KEY,
        session_id   VARCHAR(255) NOT NULL,
        user_id      VARCHAR(255) NOT NULL,
        institute_id VARCHAR(255) NOT NULL,
        task         TEXT NOT NULL,
        plan         JSONB NOT NULL,
        planner      JSONB,
        created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
    )
    """,
    """
    CREATE TABLE IF NOT EXISTS assistant_api_recipes (
        id           VARCHAR(36) PRIMARY KEY,
        area         VARCHAR(64) NOT NULL,
        intent       TEXT NOT NULL,
        steps        JSONB NOT NULL,
        checks       JSONB,
        notes        JSONB,
        uses         INTEGER NOT NULL DEFAULT 1,
        institute_id VARCHAR(255),
        created_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
        last_used_at TIMESTAMPTZ NOT NULL DEFAULT now()
    )
    """,
]


def ensure_schema(db: Any) -> None:
    global _ready
    if _ready:
        return
    with _lock:
        if _ready:
            return
        for stmt in _ENSURE:
            db.execute(text(stmt))
        db.commit()
        _ready = True


def save_plan(db: Any, *, session_id: str, user_id: str, institute_id: str, task: str, plan: Dict[str, Any],
              planner: Dict[str, Any]) -> str:
    ensure_schema(db)
    pid = str(uuid.uuid4())
    db.execute(text(
        "INSERT INTO assistant_api_plans (id, session_id, user_id, institute_id, task, plan, planner) "
        "VALUES (:id, :s, :u, :i, :t, CAST(:p AS jsonb), CAST(:m AS jsonb))"),
        {"id": pid, "s": session_id, "u": user_id, "i": institute_id, "t": task[:4000],
         "p": json.dumps(plan, default=str), "m": json.dumps(planner, default=str)})
    db.commit()
    return pid


def load_plan(db: Any, plan_id: str, *, session_id: str, institute_id: str) -> Optional[Dict[str, Any]]:
    ensure_schema(db)
    row = db.execute(text(
        "SELECT task, plan FROM assistant_api_plans WHERE id = :id AND session_id = :s AND institute_id = :i "
        f"AND created_at > now() - interval '{PLAN_TTL_MINUTES} minutes'"),
        {"id": str(plan_id or ""), "s": session_id, "i": institute_id}).first()
    if row is None:
        return None
    plan = row[1] if isinstance(row[1], dict) else json.loads(row[1])
    return {"task": row[0], **plan}


def _skeleton(value: Any) -> Any:
    """A body's shape with the values replaced by their kind, for a recipe."""
    if isinstance(value, dict):
        return {k: _skeleton(v) for k, v in value.items()}
    if isinstance(value, list):
        return [_skeleton(value[0])] if value else []
    if isinstance(value, str) and _TEMPLATE.search(value):
        return value
    return type(value).__name__ if value is not None else None


def save_recipe(db: Any, plan: Dict[str, Any], institute_id: str) -> None:
    ensure_schema(db)
    steps = [{"method": s.get("method"), "path": clean_path(s.get("path")), "why": s.get("why"),
              "params": _skeleton(s.get("params")), "body": _skeleton(s.get("body"))} for s in plan.get("steps") or []]
    area = write_area(steps[0]["method"], steps[0]["path"]) if steps else None
    db.execute(text(
        "INSERT INTO assistant_api_recipes (id, area, intent, steps, checks, notes, institute_id) "
        "VALUES (:id, :a, :n, CAST(:s AS jsonb), CAST(:c AS jsonb), CAST(:t AS jsonb), :i)"),
        {"id": str(uuid.uuid4()), "a": area or "unknown", "n": str(plan.get("recipe_intent") or plan.get("summary"))[:500],
         "s": json.dumps(steps, default=str), "c": json.dumps(plan.get("checks") or [], default=str),
         "t": json.dumps(plan.get("traps_noticed") or [], default=str), "i": institute_id})
    db.commit()


def find_recipes(db: Any, query: str, limit: int = 3) -> List[Dict[str, Any]]:
    ensure_schema(db)
    words = [w for w in re.findall(r"[a-z0-9]+", str(query).lower()) if len(w) > 2][:10]
    if not words:
        return []
    where = " OR ".join(f"LOWER(intent) LIKE :w{i}" for i in range(len(words)))
    rows = db.execute(text(f"SELECT id, intent, steps, checks, notes, uses FROM assistant_api_recipes WHERE {where} "
                           "ORDER BY last_used_at DESC LIMIT 40"), {f"w{i}": f"%{w}%" for i, w in enumerate(words)}).fetchall()
    scored = sorted(rows, key=lambda r: -sum(w in str(r[1]).lower() for w in words))
    return [{"intent": r[1], "steps": r[2], "checks": r[3], "traps": r[4], "used": r[5]} for r in scored[:limit]]


# ── live progress while the planner works (shown in the chat panel) ─────────

_LIVE: Dict[str, Dict[str, Any]] = {}
_LIVE_LOCK = threading.Lock()
MAX_LIVE_STEPS = 30


def live_start(key: str) -> None:
    import time

    with _LIVE_LOCK:
        _LIVE[key] = {"started": time.time(), "steps": []}


def live_add(key: str, line: str) -> None:
    with _LIVE_LOCK:
        entry = _LIVE.get(key)
        if entry is not None and line and (not entry["steps"] or entry["steps"][-1] != line):
            entry["steps"] = (entry["steps"] + [line])[-MAX_LIVE_STEPS:]


def live_end(key: str) -> None:
    with _LIVE_LOCK:
        _LIVE.pop(key, None)


def live_view(key: str) -> Optional[Dict[str, Any]]:
    import time

    with _LIVE_LOCK:
        entry = _LIVE.get(key)
        if entry is None:
            return None
        return {"steps": list(entry["steps"]), "elapsed": int(time.time() - entry["started"])}


def describe_step(name: str, args: Dict[str, Any]) -> str:
    """One plain line for the panel: what the planner is doing right now."""
    path = str(args.get("path") or args.get("pattern") or "")
    where = "how the server handles it" if "admin_core_service" in path else "the screen's code"
    if name == "find_recipes":
        return "Looking for a change like this that worked before"
    if name == "find_batch":
        return f"Finding the batch “{str(args.get('query') or '')[:40]}”"
    if name == "api_read":
        p = str(args.get("path") or "")
        if "search" in p or "get/v2" in p:
            return "Looking up your records"
        if "by-session-id" in p:
            return "Reading the class's details"
        if "batch" in p or "course" in p or "level" in p:
            return "Reading your batches"
        return "Reading your current data"
    if name == "read":
        return f"Reading {where}"
    if name in ("grep", "list_files"):
        return f"Searching {where}"
    return "Working it out"


# ── the planner ────────────────────────────────────────────────────────────

PLAN_SCHEMA: Dict[str, Any] = {
    "type": "object",
    "required": ["status", "summary"],
    "properties": {
        "status": {"type": "string", "enum": ["ready", "needs_input", "not_possible"]},
        "summary": {"type": "string", "description": "One plain line for the card, e.g. \"Combine Tuesday 7 PM classes of Adya and Madya into one class\" (no ids)."},
        "changes": {"type": "array", "items": {"type": "string"},
                    "description": "What will change, in the admin's words, with names and dates, before → after. Also what stays as it is. Plain words only: no ids, API names, field names or formats (they stay in steps)."},
        "current_state": {"type": "array", "items": {"type": "string"}, "description": "What you read: the records as they are now (names, ids, dates)."},
        "questions": {"type": "array", "items": {"type": "string"}, "description": "For needs_input: what the admin must decide, with the choices you found."},
        "steps": {"type": "array", "description": "For ready: the calls in order, exactly as the screen sends them.", "items": {
            "type": "object", "required": ["method", "path", "why"],
            "properties": {
                "method": {"type": "string"}, "path": {"type": "string"},
                "params": {"type": "object", "description": "Query parameters."},
                "body": {"description": "The JSON body. Use {{step1}} or {{step1.field}} for what an earlier step answered (e.g. a new id)."},
                "why": {"type": "string", "description": "Plain words: what this call does."},
                "undo": {"type": "object", "description": "For a step that can be undone (e.g. creating a class): the call that undoes it, same shape (method, path, params, body); may use {{stepN.id}}. Leave out when it cannot be undone.",
                         "properties": {"method": {"type": "string"}, "path": {"type": "string"}, "params": {"type": "object"}, "body": {}}}}}},
        "checks": {"type": "array", "description": "GET calls to run before and after, with what must be true after.", "items": {
            "type": "object", "required": ["path", "expect"],
            "properties": {
                "method": {"type": "string", "enum": ["GET", "POST"], "description": "POST only for the read-only searches."},
                "path": {"type": "string"}, "params": {"type": "object"}, "body": {"type": "object"},
                "why": {"type": "string"},
                "expect": {"type": "array", "items": {"type": "object", "required": ["at", "op"], "properties": {
                    "at": {"type": "string", "description": "Dotted path in the answer, [*] for every item, e.g. schedules[*].day"},
                    "op": {"type": "string", "enum": ["equals", "contains", "not_contains", "exists", "missing", "count_equals"]},
                    "value": {}}}}}}},
        "deletes": {"type": "boolean", "description": "true when a step deletes a class, a date or a batch link."},
        "traps_noticed": {"type": "array", "items": {"type": "string"},
                          "description": "Behaviour of these APIs that is easy to get wrong (fields cleared when missing, formats)."},
        "not_possible_reason": {"type": "string", "description": "For not_possible: what is missing in the platform, for the engineers."},
        "result_page": {"type": "string", "description": "The admin portal page where the admin sees the result, e.g. /study-library/live-session (opened for them after the change runs)."},
        "recipe_intent": {"type": "string", "description": "The kind of change in general words, e.g. 'remove one weekday from a recurring class and add a batch to another'."},
    },
}


def planner_system(institute_id: str, today_line: str) -> str:
    return f"""You plan a change in the Vacademy admin portal for an admin of institute {institute_id}. You do not
make the change: you work out the exact API calls the admin portal's own screen would make, and checks that
prove it worked. A person confirms your plan; then it runs exactly as you wrote it, with the admin's login.
{today_line}

How:
1. find_recipes first: a plan that worked before for the same kind of change. Follow it if it fits, but
   still read the current state.
2. Read the screen's code to see the request it sends for this change (frontend-admin-dashboard/src,
   start in the area's folder), and the Java request DTO and service (admin_core_service/src) for what
   each field means. Find out whether fields left out are kept or cleared, and which fields are needed
   for an edit (ids of existing rows, deleted/added lists). Copy the screen's field names, case and formats.
3. Read the institute's current state with api_read (and find_batch for batch names only). Use only real
   ids you read. Never guess an id; a plan with a placeholder id cannot run.
4. If the request is unclear or has more than one sensible way, return needs_input with short questions
   (at least one) and the choices you found (e.g. which class to keep, which days to move). Do not ask what
   the request or the data already answers.
5. If no allowed API can do it, return not_possible and say what the platform is missing.
6. Before returning ready, think through what every learner and teacher will see afterwards on each day
   (who gets which class and link on which dates) and make sure only what the admin asked changes.
7. Otherwise return ready with steps (at most {MAX_STEPS}) and checks (GET calls whose answer shows the
   change; each with expectations). Prefer the smallest change. Say in `changes` what stays as it is.
   Order the steps so that anything that cannot be undone (deleting dates, a class or a batch link) runs
   LAST, and give an `undo` for every step that can be undone (a created class: delete it). If a call fails,
   the earlier steps are undone in reverse.
   Mark deletes. Never add notifications to learners unless the admin asked for them. Do not make calls
   that change nothing (re-sending a class's unchanged batches, for example).

Allowed APIs (nothing else will run):
{allowed_apis_text()}
The institute id is always forced to this admin's institute. Answers are JSON."""


def _tools(ctx: Any, http_get: Any) -> Tuple[Dict[str, Any], List[Dict[str, Any]]]:
    from ..assistant_tool_registry import _FIND_BATCH_SQL, _find_batch_by_words_sql, _find_batch_words
    from ..institute_agent import code_store, code_tools

    code = code_store.ensure_code()
    raw = code_tools.build(code, code_store.MAP_DIR)

    def inside(path: str) -> str:
        p = (path or "").strip().lstrip("./")
        if not any(p == r or p.startswith(r + "/") for r in CODE_ROOTS):
            raise ValueError(f"read only under {', '.join(CODE_ROOTS)}")
        return p

    def grep(pattern: str, path: str = CODE_ROOTS[0], glob: str = "", max_results: int = 60, ignore_case: bool = True) -> str:
        return raw["grep"](pattern, inside(path), glob, max_results, ignore_case)

    def read(path: str, offset: int = 1, limit: int = 300) -> str:
        return raw["read"](inside(path), offset, limit)

    def list_files(pattern: str, max_results: int = 150) -> str:
        if not any(c in pattern for c in "*?["):
            pattern = inside(pattern)
        out = raw["list_files"](pattern, max_results)
        return "\n".join(x for x in out.splitlines() if x.startswith(CODE_ROOTS) or x.startswith("...")) or "no files"

    def api_read(path: str, params: Optional[Dict[str, Any]] = None, method: str = "GET",
                 body: Optional[Dict[str, Any]] = None) -> str:
        p, m = clean_path(path), str(method or "GET").upper()
        if p is None or read_area(p, m) is None:
            return "not allowed: see the allowed read APIs"
        inst = ctx.principal.institute_id
        data = http_get(p, force_institute(params or {}, inst), m, force_institute(body, inst) if body else None)
        return json.dumps(data, ensure_ascii=False, default=str)[:30000]

    def find_batch(query: str) -> str:
        q = str(query or "").strip().lower()
        args = {"inst": ctx.principal.institute_id, "q": f"%{q}%"}
        rows = ctx.db.execute(text(_FIND_BATCH_SQL), args).fetchall()
        words = _find_batch_words(q)
        if not rows and len(words) > 1:
            rows = ctx.db.execute(text(_find_batch_by_words_sql(len(words))),
                                  {"inst": ctx.principal.institute_id,
                                   **{f"w{i}": f"%{w}%" for i, w in enumerate(words)}}).fetchall()
        return json.dumps([{"package_session_id": r[0], "batch_name": r[1], "status": r[2], "enrolled": int(r[3] or 0)}
                           for r in rows]) or "[]"

    def recipes(query: str) -> str:
        return json.dumps(find_recipes(ctx.db, query), default=str)[:12000] or "[]"

    tools = {"grep": grep, "read": read, "list_files": list_files, "api_read": api_read,
             "find_batch": find_batch, "find_recipes": recipes}
    defs = list(code_tools.TOOL_DEFS) + [
        {"type": "function", "function": {
            "name": "api_read", "description": "Call one of the allowed read APIs with the admin's login (GET, or POST for the listed searches); returns the JSON answer.",
            "parameters": {"type": "object", "required": ["path"], "properties": {
                "path": {"type": "string", "description": "e.g. /admin-core-service/get-sessions/by-session-id"},
                "params": {"type": "object", "description": "Query parameters."},
                "method": {"type": "string", "enum": ["GET", "POST"]},
                "body": {"type": "object", "description": "For the POST searches."}}}}},
        {"type": "function", "function": {
            "name": "find_batch", "description": "Batch name → package_session_id (the batch id) and enrolled count.",
            "parameters": {"type": "object", "required": ["query"], "properties": {"query": {"type": "string"}}}}},
        {"type": "function", "function": {
            "name": "find_recipes", "description": "Plans that worked before for a similar change.",
            "parameters": {"type": "object", "required": ["query"], "properties": {"query": {"type": "string"}}}}},
    ]
    return tools, defs


def _sync_get(ctx: Any):
    import httpx

    from ...config import get_settings
    from ..assistant_tool_registry import _jwt_headers

    base = get_settings().admin_core_service_base_url

    def get(path: str, params: Dict[str, Any], method: str = "GET", body: Any = None) -> Any:
        url = base + path[len(ADMIN_CORE):] if base.rstrip("/").endswith(ADMIN_CORE) else base + path
        try:
            r = httpx.request(method, url, params=params, json=body, headers=_jwt_headers(ctx), timeout=20.0)
        except httpx.HTTPError as e:
            return {"error": "fetch_failed", "detail": str(e)[:200]}
        if r.status_code != 200:
            return {"error": "fetch_failed", "status": r.status_code, "detail": r.text[:400]}
        try:
            return r.json()
        except ValueError:
            return r.text.strip()
    return get


def admin_core_relative(path: str) -> str:
    """The path as _admin_core_json takes it (its base URL may already end in /admin-core-service)."""
    from ...config import get_settings

    base = get_settings().admin_core_service_base_url.rstrip("/")
    return path[len(ADMIN_CORE):] if base.endswith(ADMIN_CORE) and path.startswith(ADMIN_CORE) else path


def plan(ctx: Any, task: str, answers: str = "", today_line: str = "",
         on_step: Optional[Any] = None) -> Dict[str, Any]:
    """Run the planner (blocking; the assistant runs this tool on a worker thread)."""
    from ..institute_agent import loop

    tools, defs = _tools(ctx, _sync_get(ctx))
    prompt = f"The admin asked: {task}"
    if answers:
        prompt += f"\n\nThe admin's answers to your earlier questions: {answers}"
    page = getattr(ctx, "page_route", None)
    if page:
        prompt += f"\n\nThe admin is on page {page}."
    out = loop.run(planner_system(ctx.principal.institute_id, today_line), prompt, PLAN_SCHEMA, tools, defs,
                   max_turns=40, on_step=on_step)
    return out


def _non_empty_deletes(value: Any) -> bool:
    """A 'deleted…' / 'delete…' field that actually lists something (screens send empty ones on every save)."""
    if isinstance(value, dict):
        return any((str(k).lower().startswith(("deleted", "delete")) and isinstance(v, list) and len(v) > 0)
                   or _non_empty_deletes(v) for k, v in value.items())
    if isinstance(value, list):
        return any(_non_empty_deletes(v) for v in value)
    return False


#: Learner operations that take something away from a learner.
_REMOVING_OPERATIONS = {"TERMINATE", "MAKE_INACTIVE", "DELETE"}


def removes_something(steps: List[Dict[str, Any]]) -> bool:
    """True only when a step really deletes or removes: the delete API, a non-empty deleted-list, or a removing
    learner operation. (The planner's own 'deletes' flag is not trusted on its own.)"""
    for s in steps or []:
        body = s.get("body")
        if "delete" in str(clean_path(s.get("path")) or "").lower():
            return True
        if _non_empty_deletes(body):
            return True
        if isinstance(body, dict) and str(body.get("operation") or "").upper() in _REMOVING_OPERATIONS:
            return True
    return False


def card_lines(p: Dict[str, Any]) -> Tuple[List[str], List[str]]:
    """What the admin reads on the card: the changes in plain words. The API calls stay on the plan (for staff)."""
    details = [str(x) for x in (p.get("changes") or [])][:12]
    steps = p.get("steps") or []
    details.append(f"{len(steps)} step{'s' if len(steps) != 1 else ''}, then the result is read back and checked.")
    warnings = []
    if removes_something(steps):
        warnings.append("This deletes or removes something (a class, some dates, a batch link or a learner's "
                        "access). It cannot be brought back from here.")
    return details, warnings


# ── doing it ───────────────────────────────────────────────────────────────

async def execute(p: Dict[str, Any], ctx: Any, progress: Any) -> Dict[str, Any]:
    from . import catalogue

    inst = ctx.principal.institute_id
    problems = validate_plan(p)
    if problems:
        return {"ok": False, "message": "The plan is no longer valid: " + "; ".join(problems)}
    steps, checks = p["steps"], (p.get("checks") or [])[:MAX_CHECKS]
    total = len(steps) + 2

    async def get(c: Dict[str, Any], results: List[Any]) -> Any:
        m = str(c.get("method") or "GET").upper()
        body = force_institute(fill(c.get("body"), results), inst) if m == "POST" else None
        return await catalogue.api(ctx, m, admin_core_relative(clean_path(c["path"])),
                                   params=force_institute(fill(c.get("params") or {}, results), inst), body=body)

    async def _failed(i: int, s: Dict[str, Any], err: str, results: List[Any]) -> Dict[str, Any]:
        undone, not_undone = [], []
        for j in range(len(results), 0, -1):  # undo what ran, newest first
            u = steps[j - 1].get("undo")
            if not u:
                not_undone.append(j)
                continue
            progress.update(f"Undoing call {j}", i, total)
            r = await catalogue.api(ctx, str(u["method"]).upper(), admin_core_relative(clean_path(u["path"])),
                                    params=force_institute(fill(u.get("params") or {}, results), inst) or None,
                                    body=force_institute(fill(copy.deepcopy(u.get("body")), results), inst), timeout=60.0)
            (not_undone if catalogue.api_failed(r) else undone).append(j)
        after_fail = [await get(c, results) for c in checks]
        changed = [x for b, a in zip(before, after_fail) for x in diff(b, a)]
        msg = f"Call {i} ({s.get('why')}) was refused: {err}."
        if undone:
            msg += f" Undid call(s) {', '.join(map(str, sorted(undone)))}."
        if not_undone:
            msg += f" Call(s) {', '.join(map(str, sorted(not_undone)))} could not be undone."
        msg += (" Read back, these still differ from before: " + "; ".join(changed[:6]) + "." if changed
                else " Read back: everything is as it was before.")
        return {"ok": False, "message": msg, "detail": {"before": before, "after": after_fail}}

    progress.update("Reading the current state", 0, total)
    before = [await get(c, []) for c in checks]
    results: List[Any] = []
    for i, s in enumerate(steps, 1):
        progress.update(f"Call {i} of {len(steps)}: {s.get('why') or s.get('path')}"[:120], i, total)
        body = force_institute(fill(copy.deepcopy(s.get("body")), results), inst)
        params = force_institute(fill(s.get("params") or {}, results), inst)
        got = await catalogue.api(ctx, str(s["method"]).upper(), admin_core_relative(clean_path(s["path"])),
                                  params=params or None, body=body, timeout=60.0)
        err = catalogue.api_failed(got)
        if err:
            return await _failed(i, s, err, results)
        results.append(got)
    progress.update("Reading the result back", total - 1, total)
    after = [await get(c, results) for c in checks]
    failed, changed = [], []
    for c, b, a in zip(checks, before, after):
        for e in c.get("expect") or []:
            ok, line = check_expectation(a, fill(e, results))
            if not ok:
                failed.append(line)
        if c.get("why") and _empty(b) and not _empty(a):
            changed.append(f"new: {c['why']}")  # a record the plan created: name it, not its every field
        else:
            changed += diff(b, a)
    if failed:
        return {"ok": False, "message": ("The calls ran, but the result does not match the plan: " + "; ".join(failed[:4])
                                         + ". Check the page; the values from before are kept in this card."),
                "detail": {"before": before, "after": after}}
    try:
        save_recipe(ctx.db, p, inst)
    except Exception:  # noqa: BLE001 — a recipe is a bonus, never fails the change
        logger.exception("assistant api plan: could not save the recipe")
        ctx.db.rollback()
    head = str(p.get("summary") or "Done").rstrip(". ")
    # The admin reads the plain outcome; what the read-back changed stays on the card's record for staff.
    return {"ok": True, "message": f"{head}. Checked by reading it back.",
            "detail": {"read_back": changed[:12]}}
