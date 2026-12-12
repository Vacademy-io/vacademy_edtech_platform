"""
Schedule a recurring (weekly) live class, the way the two-step schedule wizard does:
  step 1  POST /admin-core-service/live-sessions/v1/create/step1   the class and its weekly schedule
  step 2  POST /admin-core-service/live-sessions/v1/create/step2   batches, access and notifications
The payloads follow the wizard's transformFormToDTOStep1 / transformFormToDTOStep2 for a new class.

Version 1 covers Vacademy Meet (bbb) and a class link of the institute's own (other). Zoom and Google
Meet need a connected account picked on the page, so the check sends the admin there.
"""
from __future__ import annotations

import re
from datetime import date, datetime, timedelta
from typing import Any, Dict, List

from sqlalchemy import text

from .catalogue import Action, CheckResult, Progress, api, api_failed, institute_setting, register

STEP1 = "/admin-core-service/live-sessions/v1/create/step1"
STEP2 = "/admin-core-service/live-sessions/v1/create/step2"
PAGE = "/study-library/live-session"
DAYS = ("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday")
PLATFORMS = {"bbb": "Vacademy Meet", "other": "a class link"}
MAX_OCCURRENCES = 400

_BATCHES_SQL = """
SELECT ps.id, COALESCE(p.package_name, '') AS course, COALESCE(l.level_name, '') AS level,
       COALESCE(s.session_name, '') AS session
FROM package_session ps
JOIN package p ON p.id = ps.package_id
LEFT JOIN level l ON l.id = ps.level_id
LEFT JOIN session s ON s.id = ps.session_id
JOIN package_institute pi ON pi.package_id = p.id
WHERE pi.institute_id = :inst AND ps.id = ANY(:ids) AND COALESCE(ps.status, 'ACTIVE') <> 'DELETED'
"""


def _batch_names(ctx: Any, ids: List[str]) -> Dict[str, str]:
    try:
        rows = ctx.db.execute(text(_BATCHES_SQL), {"inst": ctx.principal.institute_id, "ids": ids}).mappings().all()
    except Exception:  # noqa: BLE001
        ctx.db.rollback()
        return {}
    out = {}
    for r in rows:
        parts = [r["course"], r["level"] if r["level"] and r["level"].upper() != "DEFAULT" else "",
                 r["session"] if r["session"] and r["session"].upper() != "DEFAULT" else ""]
        out[r["id"]] = " · ".join(p for p in parts if p) or r["id"]
    return out


def _today_in(tz: Any) -> date:
    """Today in the class's time zone (the server runs on UTC; an evening class in India is already tomorrow)."""
    from zoneinfo import ZoneInfo

    try:
        return datetime.now(ZoneInfo(str(tz or "Asia/Kolkata"))).date()
    except Exception:
        return datetime.now(ZoneInfo("Asia/Kolkata")).date()

def _parse_date(v: Any, name: str, problems: List[str]):
    try:
        return date.fromisoformat(str(v or "").strip()[:10])
    except ValueError:
        problems.append(f"{name} must be a date like 2026-12-14.")
        return None


async def check_recurring(params: Dict[str, Any], ctx: Any) -> CheckResult:
    res = CheckResult(page=PAGE)
    p = res.problems
    settings = institute_setting(ctx, "LIVE_SESSION_SETTING") or {}
    if settings.get("recurringEnabled") is False:
        p.append("Recurring classes are switched off for this institute (Settings → Live Session → Recurring "
                 "classes, weekly schedule). An admin must switch it on first; it is not done from here.")
        return res
    title = " ".join(str(params.get("title") or "").split())[:200]
    if not title:
        p.append("Ask for the class title.")
    batch_ids = [str(b).strip() for b in (params.get("batch_ids") or []) if str(b).strip()]
    names = _batch_names(ctx, batch_ids) if batch_ids else {}
    if not batch_ids:
        p.append("Ask which batch(es) the class is for, and resolve each name with find_batch.")
    elif len(names) != len(set(batch_ids)):
        p.append("Some batch_ids are not batches of this institute. Resolve batch names with find_batch; never guess ids.")
    days = []
    for d in params.get("days") or []:
        d = str(d).strip().lower()
        full = next((x for x in DAYS if x.startswith(d[:3])), None) if len(d) >= 3 else None
        if full is None:
            p.append(f"'{d}' is not a day of the week.")
        elif full not in days:
            days.append(full)
    if not days and not any("day of the week" in x for x in p):
        p.append("Ask which days of the week the class repeats on.")
    start = str(params.get("start_time") or "").strip()
    if not re.fullmatch(r"([01]?\d|2[0-3]):[0-5]\d", start):
        p.append("Ask for the start time (24-hour HH:MM, e.g. 18:30).")
    try:
        duration = int(params.get("duration_minutes") or 0)
    except (TypeError, ValueError):
        duration = 0
    if not 5 <= duration <= 600:
        p.append("Ask how long each class is (in minutes, 5–600).")
    first = _parse_date(params.get("start_date"), "start_date", p) if params.get("start_date") else None
    last = _parse_date(params.get("end_date"), "end_date", p) if params.get("end_date") else None
    if params.get("start_date") is None:
        p.append("Ask from which date the classes start.")
    if params.get("end_date") is None:
        p.append("Ask until which date the classes repeat.")
    if first and last:
        if last < first:
            p.append("end_date is before start_date.")
        today = _today_in(params.get("timezone") or settings.get("defaultTimeZone"))
        if first < today:
            p.append(f"start_date {first.isoformat()} is in the past (today is {today.isoformat()}). If the user gave no "
                     "year, use the next such date; otherwise ask for a date from today on.")
    platform = str(params.get("platform") or settings.get("defaultPlatform") or "bbb").strip().lower()
    if platform in ("vacademy meet", "vacademy", "meet_bbb"):
        platform = "bbb"
    if platform not in PLATFORMS:
        p.append("This assistant schedules Vacademy Meet classes or classes on the institute's own link. Zoom and "
                 "Google Meet need the account picked on the page: send the admin to [Schedule a class]"
                 "(/study-library/live-session/schedule/step1).")
    allowed = settings.get("allowedPlatforms") or {}
    if platform in PLATFORMS and allowed.get(platform) is False:
        p.append(f"{PLATFORMS[platform]} is switched off for this institute's live classes.")
    link = str(params.get("link") or "").strip()
    if platform == "other" and not re.match(r"^https?://\S+$", link):
        p.append("A class on the institute's own link needs that link (https://…).")
    tz = str(params.get("timezone") or settings.get("defaultTimeZone") or "Asia/Kolkata").strip()
    notify = params.get("notify") if isinstance(params.get("notify"), dict) else {}
    channels = {k: bool(notify.get(k)) for k in ("email", "whatsapp", "push", "in_app")}
    on_create = bool(notify.get("on_create"))
    before = [int(m) for m in (notify.get("before_minutes") or []) if str(m).isdigit() and 0 < int(m) <= 1440][:3]
    if (on_create or before) and not any(channels.values()):
        p.append("Notifications need at least one channel (email, whatsapp, push or in_app).")
    if "notify" not in params:
        p.append("Ask whether learners should be notified (when the class is created and/or a reminder before each "
                 "class) and on which channels; say 'none' is fine.")

    occurrences = 0
    if first and last and days and last >= first:
        wanted = {DAYS.index(d) for d in days}
        occurrences = sum(1 for i in range((last - first).days + 1) if (first + timedelta(days=i)).weekday() in wanted)
        if occurrences == 0:
            p.append("No class falls between those dates on those days.")
        if occurrences > MAX_OCCURRENCES:
            p.append(f"That makes {occurrences} classes; at most {MAX_OCCURRENCES} per series here.")
    res.facts = {"recurring_enabled": settings.get("recurringEnabled", True), "timezone": tz,
                 "default_platform": settings.get("defaultPlatform"), "batches": names, "classes_in_series": occurrences}
    if p:
        return res

    end_t = (datetime.strptime(start, "%H:%M") + timedelta(minutes=duration)).strftime("%H:%M")
    day_list = ", ".join(d.capitalize() for d in days)
    res.summary = f"Schedule '{title}': {day_list} {start}–{end_t}, {first:%d %b} to {last:%d %b %Y} ({occurrences} classes)"
    res.details = [
        "For: " + "; ".join(names[b] for b in batch_ids),
        f"Where: {PLATFORMS[platform]}" + (f" ({link})" if platform == "other" else "")
        + (", recorded" if platform == "bbb" and params.get("record", True) else ""),
        f"Time zone: {tz}",
    ]
    if params.get("subject"):
        res.details.append(f"Subject: {str(params['subject'])[:80]}")
    if on_create or before:
        what = (["when the class is created"] if on_create else []) + [f"{m} min before each class" for m in before]
        via = ", ".join(k.replace("_", "-") for k, v in channels.items() if v)
        res.warnings.append(f"Learners of these batches will be notified {' and '.join(what)} by {via}.")
    else:
        res.details.append("Learners are not notified.")
    res.details.append("Teachers are not assigned here; add them on the class page if needed.")
    res.prepared = {
        "title": title, "subject": str(params.get("subject") or "").strip()[:120] or None,
        "description": str(params.get("description") or "").strip()[:2000] or None,
        "batch_ids": batch_ids, "days": days, "start_time": start, "duration": duration,
        "start_date": first.isoformat(), "end_date": last.isoformat(), "platform": platform, "link": link,
        "timezone": tz, "record": bool(params.get("record", True)),
        "daily_attendance": bool(settings.get("defaultDailyAttendanceCounting", False)),
        "notify": {"on_create": on_create, "before_minutes": before, "channels": channels},
        "occurrences": occurrences,
    }
    return res


def step1_body(prep: Dict[str, Any], institute_id: str) -> Dict[str, Any]:
    start = datetime.fromisoformat(f"{prep['start_date']}T{prep['start_time']}:00")
    last_entry = start + timedelta(minutes=prep["duration"])
    link = prep["link"] if prep["platform"] == "other" else ""
    bbb = prep["platform"] == "bbb"
    return {
        "session_id": None, "title": prep["title"], "subject": prep["subject"], "description_html": prep["description"],
        "default_meet_link": link,
        # The wizard sends the admin's wall-clock time with a Z suffix and the zone separately.
        "start_time": start.strftime("%Y-%m-%dT%H:%M:%S.000Z"),
        "last_entry_time": last_entry.strftime("%Y-%m-%dT%H:%M:%S.000Z"),
        "session_end_date": prep["end_date"], "recurrence_type": "weekly",
        "added_schedules": [{
            "day": d, "start_time": f"{prep['start_time']}:00", "duration": str(prep["duration"]), "link": link,
            "thumbnail_file_id": "", "daily_attendance": prep["daily_attendance"], "default_class_link": None,
            "default_class_name": None, "learner_button_config": None,
        } for d in prep["days"]],
        "updated_schedules": [], "deleted_schedule_ids": [], "institute_id": institute_id,
        "waiting_room_time": 0, "waiting_room_type": "WAITING_ROOM", "link_type": prep["platform"],
        "allow_rewind": False, "allow_play_pause": False,
        "session_streaming_service_type": "embed" if bbb else "redirect",
        "time_zone": prep["timezone"], "learner_button_config": None,
        "bbb_config": {
            "record": prep["record"], "auto_start_recording": False, "mute_on_start": True,
            "webcams_only_for_moderator": False, "guest_policy": "ALWAYS_ACCEPT", "disable_mic": False,
            "disable_cam": False, "disable_private_chat": False, "disable_public_chat": False,
            "disable_shared_notes": False, "hide_user_list": False, "end_when_no_moderator": False,
            "activeness_score": False, "hide_whiteboard_on_join": False,
        } if bbb else None,
        "feedback_config": {"enabled": False, "allow_skip": True, "questions": []},
    }


def step2_body(prep: Dict[str, Any], session_id: str) -> Dict[str, Any]:
    ch = prep["notify"]["channels"]
    notify_by = {"mail": ch["email"], "whatsapp": ch["whatsapp"], "push_notification": ch["push"],
                 "system_notification": ch["in_app"]}
    actions = []
    if prep["notify"]["on_create"]:
        actions.append({"id": None, "type": "ON_CREATE", "notify_by": notify_by, "notify": True, "time": None})
    for m in prep["notify"]["before_minutes"]:
        # Minutes before the class, as the wizard and the booking flow send it ("15").
        actions.append({"id": None, "type": "BEFORE_LIVE", "notify_by": notify_by, "notify": True, "time": str(m)})
    return {
        "session_id": session_id, "access_type": "private", "package_session_ids": prep["batch_ids"],
        "deleted_package_session_ids": [], "join_link": "", "old_meeting_date": None, "old_start_time": None,
        "added_notification_actions": actions, "updated_notification_actions": [], "deleted_notification_action_ids": [],
        "added_fields": [], "updated_fields": [], "deleted_field_ids": [], "removed_field_ids": [],
        "payment_config": {"enabled": False, "price": None, "currency": None, "vendor": None},
        "require_email_verification": False, "require_phone_verification": False, "whatsapp_otp_template_name": "",
        "audience_push_config": {"enabled": False, "audience_ids": []},
    }


async def perform_recurring(prep: Dict[str, Any], ctx: Any, progress: Progress) -> Dict[str, Any]:
    progress.update("Creating the class and its schedule")
    created = await api(ctx, "POST", STEP1, body=step1_body(prep, ctx.principal.institute_id), timeout=60.0)
    if api_failed(created):
        return {"ok": False, "message": f"The platform refused the class: {api_failed(created)}. Nothing was created."}
    session_id = created.get("id") if isinstance(created, dict) else None
    if not session_id:
        return {"ok": False, "message": "The class was sent but the platform did not return it; check "
                                        f"[Live sessions]({PAGE}) before asking again."}
    progress.update("Adding the batches and notifications")
    linked = await api(ctx, "POST", STEP2, body=step2_body(prep, session_id), timeout=60.0)
    if api_failed(linked):
        return {"ok": False, "message": (
            f"The class '{prep['title']}' was created but adding its batches failed ({api_failed(linked)}). It is a "
            f"draft without learners: open it from [Live sessions]({PAGE}) → Drafts to finish it, or delete it.")}
    return {"ok": True, "message": (
        f"Scheduled '{prep['title']}': {prep['occurrences']} classes, {', '.join(d.capitalize() for d in prep['days'])} "
        f"at {prep['start_time']} ({prep['timezone']}). See it in [Live sessions]({PAGE})."),
        "detail": {"session_id": session_id}}


register(Action(
    id="live_class.schedule_recurring",
    title="Schedule a recurring live class",
    description=("Schedules a weekly repeating live class for one or more batches on Vacademy Meet or the institute's "
                 "own link. Resolve batch names with find_batch first. Ask for anything missing: title, batch(es), "
                 "days, start time, duration, first and last date, platform (and link), and whether to notify learners "
                 "(when created / reminder before each class) and on which channels. Use the institute's time zone "
                 "unless the admin says otherwise."),
    params={"type": "object", "required": ["title", "batch_ids", "days", "start_time", "duration_minutes",
                                           "start_date", "end_date", "notify"], "properties": {
        "title": {"type": "string"}, "subject": {"type": "string"}, "description": {"type": "string"},
        "batch_ids": {"type": "array", "items": {"type": "string"}, "description": "From find_batch."},
        "days": {"type": "array", "items": {"enum": list(DAYS)}},
        "start_time": {"type": "string", "description": "24-hour HH:MM in the institute's time zone."},
        "duration_minutes": {"type": "integer"},
        "start_date": {"type": "string", "description": "YYYY-MM-DD"}, "end_date": {"type": "string"},
        "platform": {"enum": ["bbb", "other"], "description": "bbb = Vacademy Meet; other = own link."},
        "link": {"type": "string", "description": "Required for platform 'other'."},
        "record": {"type": "boolean", "description": "Vacademy Meet only; default true."},
        "timezone": {"type": "string"},
        "notify": {"type": "object", "properties": {
            "on_create": {"type": "boolean"},
            "before_minutes": {"type": "array", "items": {"type": "integer"}},
            "email": {"type": "boolean"}, "whatsapp": {"type": "boolean"}, "push": {"type": "boolean"},
            "in_app": {"type": "boolean"}}}}},
    group="live_class_edits",
    module_feature="live_classes.sessions",
    check=check_recurring,
    perform=perform_recurring,
    contacts_people=True,
))
