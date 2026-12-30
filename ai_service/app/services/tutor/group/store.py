"""Group AI class: everything it keeps in the database.

Plain functions, each in its own short session (a class must never hold a
pool connection across a wait). The conductor calls them through
`ClassStore`, on a worker thread, so a slow database never stalls the room.

A class belongs to one server at a time (`claimed_by` + `heartbeat_at`): the
server that claimed it runs the conductor; if it goes quiet another server
claims the class and carries on from the last save. Every write the
conductor makes carries its claim, so a server that lost a class can no
longer change it.

Times are compared on the database's clock, never a server's.
"""
from __future__ import annotations

import asyncio
import json
import logging
import re
from dataclasses import dataclass
from datetime import date, datetime, time as dtime, timedelta, timezone
from typing import Any, Dict, List, Optional, Tuple
from uuid import uuid4
from zoneinfo import ZoneInfo

from sqlalchemy import text
from sqlalchemy.orm import Session

from ....db import db_session
from . import tokens
from .doubts import DoubtBoard

logger = logging.getLogger(__name__)

AI_CLASS_LINK_TYPE = "ai_class"
# Where a class is given when it is not on our own class screen: inside a Vacademy Meet (BigBlueButton) meeting.
# There the meeting carries the people's voices, cameras and screens, and the class screen opens inside it.
HOST_BBB = "bbb"
DEFAULT_TIMEZONE = "Asia/Kolkata"
WAITING, LIVE, ENDED = "WAITING", "LIVE", "ENDED"
_STATES = {LIVE: "live", ENDED: "ended"}
_ASIDE = "#"                               # between a schedule id and when the class it had before was over
_UTC_NOW = "(now() AT TIME ZONE 'utc')"


# What Postgres does not take in JSON: a NUL (as `json` writes it; not a backslash somebody typed before "u0000"), and
# half of an emoji. One device that sends such a sign must not stop the whole class from being saved.
_UNSTORABLE = re.compile(r"(?<!\\)((?:\\\\)*)\\u0000|[\ud800-\udfff]")


def _j(value: Any) -> str:
    return _UNSTORABLE.sub(lambda m: m.group(1) or "", json.dumps(value, ensure_ascii=False, separators=(",", ":")))


# ── the scheduled class, as the live-class tables describe it ────────────────

@dataclass
class ScheduleFacts:
    schedule_id: str
    live_session_id: str
    institute_id: str
    title: str
    timezone: str
    starts_at: Optional[datetime]          # UTC, naive
    last_entry_at: Optional[datetime]      # UTC, naive: after this nobody new comes in
    link_type: str
    session_status: str
    schedule_status: str
    # From what the schedule screen saved: where the class is given, and whether a person leads it.
    host: str = ""
    led: bool = False

    @property
    def is_hosted(self) -> bool:
        """An AI class inside a meeting."""
        return self.host == HOST_BBB and HOST_BBB in self.link_type.strip().lower()

    @property
    def is_ai_class(self) -> bool:
        return self.link_type.strip().lower() == AI_CLASS_LINK_TYPE or self.is_hosted

    @property
    def cancelled(self) -> bool:
        """Called off: the whole class, or this one occurrence of it."""
        off = ("DELETED", "CANCELLED")
        return self.schedule_status.upper() in off or self.session_status.upper() in off


def _to_utc(day: Optional[date], at: Optional[dtime], tz_name: str) -> Optional[datetime]:
    if day is None or at is None:
        return None
    try:
        tz = ZoneInfo(tz_name or DEFAULT_TIMEZONE)
    except Exception:  # noqa: BLE001
        tz = ZoneInfo(DEFAULT_TIMEZONE)
    return datetime.combine(day, at, tzinfo=tz).astimezone(timezone.utc).replace(tzinfo=None)


def _lead_in_meeting(raw: Any) -> str:
    """Who teaches, as the meeting itself was saved: person | ai; "" = it does not say. The meeting is laid out by this
    (who may speak, what is on the stage), and it is saved by another service, a moment before the class's own setup: where the
    two differ, the meeting is right."""
    try:
        said = json.loads(raw) if isinstance(raw, str) else raw
    except ValueError:
        return ""
    return {"TEACHER": "person", "AI": "ai"}.get(str(said.get("ai_class") or "").upper(), "") if isinstance(said, dict) else ""


def schedule_facts(db: Session, schedule_id: str) -> Optional[ScheduleFacts]:
    row = db.execute(text("""
        SELECT ss.id, s.id, s.institute_id, s.title, COALESCE(NULLIF(s.timezone, ''), :tz),
               ss.meeting_date, ss.start_time, ss.last_entry_time,
               COALESCE(NULLIF(NULLIF(ss.link_type, 'UNKNOWN'), ''), s.link_type, ''),
               COALESCE(s.status, ''), COALESCE(ss.status, ''),
               COALESCE(t.options_json ->> 'host', ''), COALESCE(t.options_json ->> 'lead', ''), s.bbb_config_json
        FROM session_schedules ss
        JOIN live_session s ON s.id = ss.session_id
        LEFT JOIN tutor_class_setup t ON t.live_session_id = s.id AND t.institute_id = s.institute_id
        WHERE ss.id = :id
    """), {"id": schedule_id, "tz": DEFAULT_TIMEZONE}).first()
    if row is None:
        return None
    starts = _to_utc(row[5], row[6], row[4])
    last_entry = _to_utc(row[5], row[7], row[4])
    if starts is not None and last_entry is not None and last_entry < starts:
        last_entry += timedelta(days=1)            # a class that runs past midnight
    return ScheduleFacts(schedule_id=row[0], live_session_id=row[1], institute_id=row[2] or "", title=row[3] or "",
                         timezone=row[4], starts_at=starts, last_entry_at=last_entry, link_type=row[8] or "",
                         session_status=row[9], schedule_status=row[10], host=row[11],
                         led=((_lead_in_meeting(row[13]) if row[11] == HOST_BBB else "") or row[12]) == "person")


def live_session_institute(db: Session, live_session_id: str) -> Optional[Tuple[str, str]]:
    """(institute id, link type) of a live session, or None."""
    row = db.execute(text("SELECT institute_id, COALESCE(link_type, '') FROM live_session WHERE id = :id"),
                     {"id": live_session_id}).first()
    return (row[0] or "", row[1] or "") if row else None


def session_batches(db: Session, live_session_id: str) -> List[str]:
    rows = db.execute(text("""
        SELECT source_id FROM live_session_participants WHERE session_id = :s AND source_type = 'BATCH'
    """), {"s": live_session_id}).fetchall()
    return [r[0] for r in rows if r[0]]


def learner_may_attend(db: Session, *, live_session_id: str, institute_id: str, user_id: str) -> bool:
    """A learner attends a class given to a batch they are active in, or one
    they were added to by name. Same rule the live-class list uses."""
    row = db.execute(text("""
        SELECT 1
        FROM live_session_participants lsp
        WHERE lsp.session_id = :s
          AND (
            (lsp.source_type = 'USER' AND lsp.source_id = :u)
            OR (lsp.source_type = 'BATCH' AND EXISTS (
                  SELECT 1 FROM student_session_institute_group_mapping m
                  WHERE m.user_id = :u AND m.package_session_id = lsp.source_id
                    AND m.institute_id = :i AND m.status = 'ACTIVE'))
          )
        LIMIT 1
    """), {"s": live_session_id, "u": user_id, "i": institute_id}).first()
    return row is not None


def person_name(db: Session, user_id: str) -> str:
    try:
        row = db.execute(text("SELECT full_name FROM student WHERE user_id = :u LIMIT 1"), {"u": user_id}).first()
        if row and row[0]:
            return str(row[0]).strip()[:120]
    except Exception:  # noqa: BLE001
        pass
    return ""


# ── what a class teaches (the schedule screen) ───────────────────────────────

def get_setup(db: Session, live_session_id: str) -> Optional[Dict[str, Any]]:
    row = db.execute(text("""
        SELECT t.live_session_id, t.institute_id, t.slide_ids_json, t.package_session_id, t.language, t.options_json, t.updated_at,
               t.created_by_user_id, s.bbb_config_json
        FROM tutor_class_setup t LEFT JOIN live_session s ON s.id = t.live_session_id WHERE t.live_session_id = :id
    """), {"id": live_session_id}).first()
    if row is None:
        return None
    options, saved = dict(row[5] or {}), row[6].isoformat() if row[6] is not None else None
    lead = _lead_in_meeting(row[8]) if options.get("host") == HOST_BBB else ""
    if lead:
        options.pop("lead", None)
        if lead == "person":
            options["lead"] = lead
        saved = f"{saved}|{lead}"
    return {"live_session_id": row[0], "institute_id": row[1], "slide_ids": list(row[2] or []),
            "package_session_id": row[3], "language": row[4], "options": options,
            # when it was last saved: a class made from it remembers this, to notice a later change
            "updated_at": saved,
            # who first said what the class teaches
            "created_by_user_id": row[7]}


def save_setup(db: Session, *, live_session_id: str, institute_id: str, slide_ids: List[str],
               package_session_id: Optional[str], language: Optional[str], options: Dict[str, Any],
               user_id: Optional[str]) -> None:
    db.execute(text(f"""
        INSERT INTO tutor_class_setup (live_session_id, institute_id, slide_ids_json, package_session_id, language,
                                       options_json, created_by_user_id, created_at, updated_at)
        VALUES (:id, :i, CAST(:slides AS jsonb), :ps, :lang, CAST(:opts AS jsonb), :u, {_UTC_NOW}, {_UTC_NOW})
        ON CONFLICT (live_session_id) DO UPDATE SET
            slide_ids_json = EXCLUDED.slide_ids_json, package_session_id = EXCLUDED.package_session_id,
            language = EXCLUDED.language, options_json = EXCLUDED.options_json,
            -- saved again with nothing changed is not a change: a class waiting on this lesson is left alone
            updated_at = CASE WHEN (tutor_class_setup.slide_ids_json, tutor_class_setup.package_session_id,
                                    tutor_class_setup.language, tutor_class_setup.options_json)
                                   IS DISTINCT FROM (EXCLUDED.slide_ids_json, EXCLUDED.package_session_id,
                                                     EXCLUDED.language, EXCLUDED.options_json)
                              THEN {_UTC_NOW} ELSE tutor_class_setup.updated_at END
        WHERE tutor_class_setup.institute_id = EXCLUDED.institute_id
    """), {"id": live_session_id, "i": institute_id, "slides": _j(slide_ids), "ps": package_session_id,
           "lang": language, "opts": _j(options or {}), "u": user_id})


def drop_setup(db: Session, live_session_id: str, institute_id: str) -> None:
    db.execute(text("DELETE FROM tutor_class_setup WHERE live_session_id = :id AND institute_id = :i"),
               {"id": live_session_id, "i": institute_id})


# ── a class ──────────────────────────────────────────────────────────────────

_CLASS_COLUMNS = """id, institute_id, live_session_id, schedule_id, title, language, plan_ids_json, config_json,
                    room_name, status, starts_at, claimed_by, heartbeat_at, checkpoint_json, summary_json,
                    started_at, ended_at, end_reason, minutes_charged, taught_seconds"""


def _class_row(row: Any) -> Dict[str, Any]:
    keys = ("id", "institute_id", "live_session_id", "schedule_id", "title", "language", "plan_ids", "config",
            "room_name", "status", "starts_at", "claimed_by", "heartbeat_at", "checkpoint", "summary",
            "started_at", "ended_at", "end_reason", "minutes_charged", "taught_seconds")
    out = dict(zip(keys, row))
    out["plan_ids"] = list(out["plan_ids"] or [])
    out["config"] = dict(out["config"] or {})
    return out


def class_by_schedule(db: Session, schedule_id: str) -> Optional[Dict[str, Any]]:
    row = db.execute(text(f"SELECT {_CLASS_COLUMNS} FROM tutor_class WHERE schedule_id = :s"), {"s": schedule_id}).first()
    return _class_row(row) if row else None


def class_by_id(db: Session, class_id: str) -> Optional[Dict[str, Any]]:
    row = db.execute(text(f"SELECT {_CLASS_COLUMNS} FROM tutor_class WHERE id = :c"), {"c": class_id}).first()
    return _class_row(row) if row else None


def being_given(db: Session, live_session_id: str) -> bool:
    """Is a class of this live session being taught right now (begun, not
    over)? Until it begins a class follows what the schedule screen saves;
    once it has begun, what it teaches can no longer be changed."""
    return db.execute(text(f"""SELECT 1 FROM tutor_class
                               WHERE live_session_id = :l AND status <> '{ENDED}' AND started_at IS NOT NULL
                               LIMIT 1"""), {"l": live_session_id}).first() is not None


def create_class(db: Session, *, facts: ScheduleFacts, language: str, plan_ids: List[str], config: Dict[str, Any],
                 starts_at: datetime) -> Dict[str, Any]:
    """Make the class for a scheduled occurrence, once: when two people come
    in at the same moment, both get the same class."""
    class_id = str(uuid4())
    db.execute(text(f"""
        INSERT INTO tutor_class (id, institute_id, live_session_id, schedule_id, title, language, plan_ids_json,
                                 config_json, room_name, status, starts_at, created_at, updated_at)
        VALUES (:id, :i, :ls, :s, :title, :lang, CAST(:plans AS jsonb), CAST(:cfg AS jsonb), :room, '{WAITING}',
                :starts, {_UTC_NOW}, {_UTC_NOW})
        ON CONFLICT (schedule_id) DO NOTHING
    """), {"id": class_id, "i": facts.institute_id, "ls": facts.live_session_id, "s": facts.schedule_id,
           "title": facts.title, "lang": language, "plans": _j(plan_ids), "cfg": _j(config),
           "room": tokens.room_name(class_id), "starts": starts_at})
    db.flush()
    got = class_by_schedule(db, facts.schedule_id)
    assert got is not None
    return got


# Why a class may have closed without ever beginning, and still be given if
# someone comes while its doors are open (for one that was called off or
# moved: once it is on again, at its new time). A class staff ended stays ended.
REOPENABLE = ("nobody_came", "room_down", "error", "no_lesson", "cancelled", "rescheduled", "credits")


def may_reopen(row: Dict[str, Any]) -> bool:
    return row["status"] == ENDED and row["started_at"] is None and (row["end_reason"] or "") in REOPENABLE


def set_aside(db: Session, class_id: str) -> bool:
    """A class in a meeting that is over, and is to be given at a later
    time after all: its place on the schedule is free for that one. It keeps
    everything it has, under a schedule id of its own."""
    row = db.execute(text(f"""
        UPDATE tutor_class SET schedule_id = schedule_id || :mark || CAST(EXTRACT(EPOCH FROM ended_at) AS bigint), updated_at = {_UTC_NOW}
        WHERE id = :c AND status = '{ENDED}' AND ended_at IS NOT NULL AND position(:mark IN schedule_id) = 0
        RETURNING id
    """), {"c": class_id, "mark": _ASIDE}).first()
    return row is not None


def set_aside_before(db: Session, live_session_id: str, schedule_id: str) -> List[Dict[str, Any]]:
    """The classes this occurrence had before the one it has now, the last first."""
    rows = db.execute(text(f"""SELECT {_CLASS_COLUMNS} FROM tutor_class
                               WHERE live_session_id = :l AND starts_with(schedule_id, :s) ORDER BY ended_at DESC LIMIT 5"""),
                      {"l": live_session_id, "s": schedule_id + _ASIDE}).fetchall()
    return [_class_row(r) for r in rows]


def hide_names(db: Session, class_id: str, *, from_class: bool, from_staff: bool) -> None:
    """Whoever set the meeting up keeps learners' names from the class, or
    also from the people who run it. Never taken back for a class that has
    it: two people may bring passes from before and after it was changed."""
    if not (from_class or from_staff):
        return
    db.execute(text(f"""
        UPDATE tutor_class SET config_json = jsonb_set(config_json, '{{hide}}', jsonb_build_object(
                   'class', COALESCE((config_json #>> '{{hide,class}}')::boolean, false) OR :a,
                   'staff', COALESCE((config_json #>> '{{hide,staff}}')::boolean, false) OR :b)), updated_at = {_UTC_NOW}
        WHERE id = :c AND ((:a AND (config_json #>> '{{hide,class}}') IS DISTINCT FROM 'true')
                           OR (:b AND (config_json #>> '{{hide,staff}}') IS DISTINCT FROM 'true'))
    """), {"c": class_id, "a": bool(from_class), "b": bool(from_staff)})


def hidden_names(class_id: str) -> Tuple[bool, bool]:
    """(from the class, from the people who run it)."""
    with db_session() as db:
        got = db.execute(text("SELECT config_json -> 'hide' FROM tutor_class WHERE id = :c"), {"c": class_id}).scalar()
    return hides(got)


def hides(saved: Any) -> Tuple[bool, bool]:
    return (saved.get("class") is True, saved.get("staff") is True) if isinstance(saved, dict) else (False, False)


# What a class was told by the people in its meeting stays when it is planned afresh.
_WITH_HIDE = """CAST(:cfg AS jsonb) || CASE WHEN config_json -> 'hide' IS NULL THEN '{}'::jsonb
                 ELSE jsonb_build_object('hide', config_json -> 'hide') END"""


def reopen_unattended(db: Session, class_id: str, *, language: str, plan_ids: List[str], config: Dict[str, Any],
                      starts_at: Optional[datetime] = None) -> bool:
    """A class that closed without ever beginning (nobody was there, the
    room could not be reached, it was moved), asked for again while it may be
    given: start it afresh, on the bell the schedule has now. A class that
    began is never given twice. What a learner in trouble wrote while they
    waited goes with it: whoever was told of it must still find it, and they
    can still be written to."""
    before = class_by_id(db, class_id)
    private = private_messages(before) if before is not None else []
    kept = {"v": 1, "doubts": {"items": [{**d, "checked": False} for d in private]}} if private else None
    row = db.execute(text(f"""
        UPDATE tutor_class SET status = '{WAITING}', checkpoint_json = CAST(:kept AS jsonb), summary_json = NULL, ended_at = NULL,
               end_reason = NULL, claimed_by = NULL, heartbeat_at = NULL, language = :lang,
               plan_ids_json = CAST(:plans AS jsonb), config_json = {_WITH_HIDE},
               starts_at = COALESCE(CAST(:starts AS timestamp), starts_at), updated_at = {_UTC_NOW}
        WHERE id = :c AND status = '{ENDED}' AND started_at IS NULL AND end_reason = ANY(:why)
        RETURNING id
    """), {"c": class_id, "lang": language, "plans": _j(plan_ids), "cfg": _j(config), "why": list(REOPENABLE),
           "starts": starts_at, "kept": _j(kept) if kept is not None else None}).first()
    return row is not None


def replan_waiting(db: Session, class_id: str, me: str, *, language: str, plan_ids: List[str],
                   config: Dict[str, Any]) -> bool:
    """The lesson of a class that has not begun was changed: the class is
    given the new one. Never a class that has begun."""
    row = db.execute(text(f"""
        UPDATE tutor_class SET language = :lang, plan_ids_json = CAST(:plans AS jsonb), config_json = {_WITH_HIDE},
               checkpoint_json = NULL, updated_at = {_UTC_NOW}
        WHERE id = :c AND claimed_by = :me AND status = '{WAITING}' AND started_at IS NULL
        RETURNING id
    """), {"c": class_id, "me": me, "lang": language, "plans": _j(plan_ids), "cfg": _j(config)}).first()
    return row is not None


def set_starts_at(class_id: str, me: str, starts_at: datetime) -> bool:
    """A class that has not begun was moved to another time (still inside
    its doors): its bell moves with it."""
    with db_session() as db:
        row = db.execute(text(f"""
            UPDATE tutor_class SET starts_at = :starts, updated_at = {_UTC_NOW}
            WHERE id = :c AND claimed_by = :me AND status = '{WAITING}' AND started_at IS NULL
            RETURNING id
        """), {"c": class_id, "me": me, "starts": starts_at}).first()
    return row is not None


def watch(schedule_id: str, live_session_id: str) -> Tuple[Optional[ScheduleFacts], Optional[str], datetime]:
    """The scheduled class as it stands now: (its facts, or None when the
    occurrence is gone; when its lesson was last saved; the database's time)."""
    with db_session() as db:
        facts = schedule_facts(db, schedule_id)
        setup = get_setup(db, live_session_id)
        now = db.execute(text(f"SELECT {_UTC_NOW}")).scalar()
    return facts, (setup or {}).get("updated_at"), now


# A seat's role: LEARNER, STAFF (looking in) or ASSISTANT (staff who run the class).
_STAFF_ROLES = ("STAFF", "ASSISTANT")


def seat_for(db: Session, *, class_id: str, user_id: str, name: str, staff: bool, assistant: bool = False) -> str:
    """This person's seat id in the class: the same one every time they come
    back (so their marks follow them), made the first time. `assistant` =
    staff who run this class with the AI teacher."""
    row = db.execute(text(f"""
        INSERT INTO tutor_class_member (id, class_id, user_id, identity, name, role, joined_at, last_join_at)
        VALUES (:id, :c, :u, :identity, :name, :role, {_UTC_NOW}, {_UTC_NOW})
        ON CONFLICT (class_id, user_id) DO UPDATE SET
            last_join_at = {_UTC_NOW}, name = COALESCE(NULLIF(EXCLUDED.name, ''), tutor_class_member.name),
            role = EXCLUDED.role
        RETURNING identity
    """), {"id": str(uuid4()), "c": class_id, "u": user_id, "identity": tokens.new_identity(), "name": name,
           "role": ("ASSISTANT" if assistant else "STAFF") if staff else "LEARNER"}).first()
    return row[0]


def staff_in(db: Session, class_id: str) -> List[str]:
    """The user ids of the staff who came to run this class."""
    rows = db.execute(text("SELECT user_id FROM tutor_class_member WHERE class_id = :c AND role = 'ASSISTANT' ORDER BY joined_at"),
                      {"c": class_id}).fetchall()
    return [r[0] for r in rows if r[0]]


def is_member(db: Session, class_id: str, user_id: str) -> bool:
    return db.execute(text("SELECT 1 FROM tutor_class_member WHERE class_id = :c AND user_id = :u"),
                      {"c": class_id, "u": user_id}).first() is not None


def seat_of(class_id: str, identity: str) -> Optional[Tuple[str, bool, bool]]:
    """(name, is staff, runs the class) of a seat id, or None for a seat this
    class never gave out."""
    with db_session() as db:
        row = db.execute(text("SELECT name, role FROM tutor_class_member WHERE class_id = :c AND identity = :i"),
                         {"c": class_id, "i": identity}).first()
    role = (row[1] or "") if row else ""
    return ((row[0] or ""), role in _STAFF_ROLES, role == "ASSISTANT") if row else None


# ── which server runs a class ────────────────────────────────────────────────

def claim(class_id: str, me: str, stale_seconds: int) -> bool:
    """Take the class if nobody is running it (or whoever was has gone quiet)."""
    with db_session() as db:
        row = db.execute(text(f"""
            UPDATE tutor_class SET claimed_by = :me, heartbeat_at = {_UTC_NOW}, updated_at = {_UTC_NOW}
            WHERE id = :c AND status IN ('{WAITING}', '{LIVE}')
              AND (claimed_by IS NULL OR claimed_by = :me OR heartbeat_at IS NULL
                   OR heartbeat_at < {_UTC_NOW} - make_interval(secs => :stale))
            RETURNING id
        """), {"c": class_id, "me": me, "stale": int(stale_seconds)}).first()
    return row is not None


def heartbeat(class_id: str, me: str, taught: float = 0.0) -> bool:
    """Say "still running it", and how many seconds of teaching the meter
    has counted. False when the class is no longer ours."""
    with db_session() as db:
        row = db.execute(text(f"""
            UPDATE tutor_class SET heartbeat_at = {_UTC_NOW}, taught_seconds = GREATEST(taught_seconds, :t)
            WHERE id = :c AND claimed_by = :me AND status IN ('{WAITING}', '{LIVE}')
            RETURNING id
        """), {"c": class_id, "me": me, "t": int(taught)}).first()
    return row is not None


def release(class_id: str, me: str, taught: float = 0.0) -> None:
    """Hand the class back (this server is stopping): another picks it up,
    and carries the meter on from `taught` seconds."""
    with db_session() as db:
        db.execute(text("""UPDATE tutor_class SET claimed_by = NULL, heartbeat_at = NULL,
                                  taught_seconds = GREATEST(taught_seconds, :t)
                           WHERE id = :c AND claimed_by = :me"""),
                   {"c": class_id, "me": me, "t": int(taught)})


def unowned(stale_seconds: int, limit: int = 10) -> List[str]:
    """Classes that should be running and are not: left by a server that
    stopped or died."""
    with db_session() as db:
        rows = db.execute(text(f"""
            SELECT id FROM tutor_class
            WHERE status IN ('{WAITING}', '{LIVE}')
              AND (claimed_by IS NULL OR heartbeat_at IS NULL
                   OR heartbeat_at < {_UTC_NOW} - make_interval(secs => :stale))
            ORDER BY starts_at LIMIT :n
        """), {"stale": int(stale_seconds), "n": int(limit)}).fetchall()
    return [r[0] for r in rows]


def load_class(class_id: str) -> Optional[Dict[str, Any]]:
    with db_session() as db:
        return class_by_id(db, class_id)


def end_unstartable(class_id: str, me: str, reason: str) -> None:
    """A class that cannot be given (its lesson is gone, say): close it, so
    it is not tried again and again."""
    with db_session() as db:
        db.execute(text(f"""
            UPDATE tutor_class SET status = '{ENDED}', end_reason = :r, ended_at = {_UTC_NOW}, claimed_by = NULL,
                   heartbeat_at = NULL, updated_at = {_UTC_NOW}
            WHERE id = :c AND claimed_by = :me AND status <> '{ENDED}'
        """), {"c": class_id, "me": me, "r": reason[:40]})


def owed(limit: int = 5) -> List[Dict[str, Any]]:
    """Classes that are over and were taught for more minutes than were
    charged (a charge failed and the class ended before it went through)."""
    with db_session() as db:
        rows = db.execute(text(f"""
            SELECT id, institute_id, minutes_charged, taught_seconds FROM tutor_class
            WHERE status = '{ENDED}' AND ended_at > {_UTC_NOW} - interval '3 days'
              AND taught_seconds > minutes_charged * 60
            ORDER BY ended_at LIMIT :n
        """), {"n": int(limit)}).fetchall()
    return [{"id": r[0], "institute_id": r[1] or "", "minutes_charged": int(r[2] or 0), "taught_seconds": int(r[3] or 0)}
            for r in rows]


def set_minutes(class_id: str, minutes: int, taught: float = 0.0) -> None:
    """Minutes charged so far, with the seconds of teaching behind them.
    Neither ever goes back."""
    with db_session() as db:
        db.execute(text("""UPDATE tutor_class SET minutes_charged = GREATEST(minutes_charged, :m),
                                  taught_seconds = GREATEST(taught_seconds, :t)
                           WHERE id = :c"""),
                   {"c": class_id, "m": int(minutes), "t": int(taught)})


# ── what the conductor saves ─────────────────────────────────────────────────

def save_checkpoint(class_id: str, me: str, state: Dict[str, Any]) -> None:
    started_ms = state.get("started_ms")
    started = (datetime.fromtimestamp(started_ms / 1000.0, tz=timezone.utc).replace(tzinfo=None)
               if isinstance(started_ms, int) and not isinstance(started_ms, bool) else None)
    with db_session() as db:
        # `saved_by`: whose save this is. Until another server saves over it,
        # this server may still write the class's ending (see save_final).
        db.execute(text(f"""
            UPDATE tutor_class SET checkpoint_json = CAST(:s AS jsonb), updated_at = {_UTC_NOW},
                   status = CASE WHEN CAST(:started AS timestamp) IS NOT NULL THEN '{LIVE}' ELSE status END,
                   started_at = COALESCE(started_at, CAST(:started AS timestamp))
            WHERE id = :c AND claimed_by = :me AND status <> '{ENDED}'
        """), {"c": class_id, "me": me, "s": _j({**state, "saved_by": me}), "started": started})


def save_round(class_id: str, record: Dict[str, Any]) -> None:
    with db_session() as db:
        db.execute(text(f"""
            INSERT INTO tutor_class_round (id, class_id, round_id, record_json, created_at)
            VALUES (:id, :c, :r, CAST(:rec AS jsonb), {_UTC_NOW})
            ON CONFLICT (class_id, round_id) DO UPDATE SET record_json = EXCLUDED.record_json
        """), {"id": str(uuid4()), "c": class_id, "r": str(record.get("round_id") or "")[:255], "rec": _j(record)})


def save_final(class_id: str, me: str, summary: Dict[str, Any]) -> None:
    """The class is over: its summary, and each learner's own result on
    their seat. The saved state is dropped: there is nothing to carry on.

    Written by the server that has the class; or by the one whose save is
    still the class's latest. That second case is a server that told every
    screen the class was over while the database was away: by the time it
    could write, another server may have taken the class, and until that one
    has saved anything of its own the ending is the truth and must win (it
    then finds the class over at its next look, and leaves)."""
    learners = [l for l in (summary.get("learners") or []) if isinstance(l, dict) and l.get("identity")]
    head = {k: v for k, v in summary.items() if k != "learners"}
    with db_session() as db:
        row = db.execute(text(f"""
            UPDATE tutor_class SET status = '{ENDED}', summary_json = CAST(:s AS jsonb), ended_at = {_UTC_NOW},
                   end_reason = :r, checkpoint_json = NULL, claimed_by = NULL, heartbeat_at = NULL, updated_at = {_UTC_NOW}
            WHERE id = :c AND status <> '{ENDED}'
              AND (claimed_by = :me OR COALESCE(checkpoint_json->>'saved_by', '') = :me)
            RETURNING id
        """), {"c": class_id, "me": me, "s": _j(head), "r": str(summary.get("reason") or "")[:40]}).first()
        if row is None:
            return                         # over already, or another server has carried it on: that one writes the ending
        if learners:
            db.execute(text("""
                UPDATE tutor_class_member SET result_json = CAST(:res AS jsonb) WHERE class_id = :c AND identity = :i
            """), [{"c": class_id, "i": l["identity"], "res": _j({k: v for k, v in l.items() if k not in ("identity", "name")})}
                   for l in learners])


# ── the recording (see recording.py) ─────────────────────────────────────────

def save_timeline(class_id: str, from_ms: int, to_ms: int, events_json: str) -> None:
    with db_session() as db:
        db.execute(text(f"""
            INSERT INTO tutor_class_timeline (id, class_id, from_ms, to_ms, events_json, created_at)
            VALUES (:id, :c, :a, :b, CAST(:e AS jsonb), {_UTC_NOW})
        """), {"id": str(uuid4()), "c": class_id, "a": int(from_ms), "b": int(to_ms), "e": events_json})


def timeline(db: Session, class_id: str) -> List[Dict[str, Any]]:
    """Every event of a class, in the order it was sent."""
    rows = db.execute(text("SELECT events_json FROM tutor_class_timeline WHERE class_id = :c ORDER BY from_ms, created_at"),
                      {"c": class_id}).fetchall()
    events = [e for r in rows for e in (r[0] or []) if isinstance(e, dict)]
    return sorted(events, key=lambda e: e.get("t") or 0)       # stable: events of one moment stay as they came


def save_recording(class_id: str, *, kind: str, from_ms: int, file_key: str, mime: str, status: str = "READY",
                   to_ms: Optional[int] = None, size: Optional[int] = None, source_id: Optional[str] = None) -> str:
    rid = str(uuid4())
    with db_session() as db:
        db.execute(text(f"""
            INSERT INTO tutor_class_recording (id, class_id, kind, status, from_ms, to_ms, file_key, mime, bytes, source_id,
                                               created_at)
            VALUES (:id, :c, :k, :st, :a, :b, :f, :m, :n, :src, {_UTC_NOW})
        """), {"id": rid, "c": class_id, "k": kind, "st": status, "a": int(from_ms), "b": to_ms, "f": file_key, "m": mime,
               "n": size, "src": source_id})
    return rid


def finish_recording(recording_id: str, *, status: str, from_ms: Optional[int] = None, to_ms: Optional[int] = None,
                     file_key: Optional[str] = None, mime: Optional[str] = None, size: Optional[int] = None) -> None:
    """What the recording server says of a file once it is whole."""
    with db_session() as db:
        db.execute(text("""
            UPDATE tutor_class_recording SET status = :st, from_ms = COALESCE(:a, from_ms), to_ms = COALESCE(:b, to_ms),
                   file_key = COALESCE(:f, file_key), mime = COALESCE(:m, mime), bytes = COALESCE(:n, bytes)
            WHERE id = :id AND status = 'RECORDING'
        """), {"id": recording_id, "st": status, "a": from_ms, "b": to_ms, "f": file_key, "m": mime, "n": size})


def recordings(db: Session, class_id: str) -> List[Dict[str, Any]]:
    rows = db.execute(text("""
        SELECT id, kind, status, from_ms, to_ms, file_key, mime, source_id FROM tutor_class_recording
        WHERE class_id = :c ORDER BY from_ms
    """), {"c": class_id}).fetchall()
    keys = ("id", "kind", "status", "from_ms", "to_ms", "file_key", "mime", "source_id")
    return [dict(zip(keys, r)) for r in rows]


# Somebody wrote a private message: in what a class kept, or in its last save while there is nothing else.
_HAS_PRIVATE = """(summary_json -> 'doubts' @> '[{"care": true}]'
                   OR (summary_json IS NULL AND checkpoint_json #> '{doubts,items}' @> '[{"care": true}]'))"""


def held(db: Session, live_session_id: str) -> List[Dict[str, Any]]:
    """The dates of a live session that had their class (or are having it),
    the latest first, each with how many private messages learners wrote. One
    put off to a later time counts once, as it is now; what was written before
    counts with it."""
    rows = db.execute(text("""
        SELECT schedule_id, status, COALESCE(started_at, starts_at) FROM tutor_class
        WHERE live_session_id = :l AND position(:mark IN schedule_id) = 0
        ORDER BY 3 DESC NULLS LAST, schedule_id LIMIT 200
    """), {"l": live_session_id, "mark": _ASIDE}).fetchall()
    private: Dict[str, int] = {}
    for r in db.execute(text(f"SELECT {_CLASS_COLUMNS} FROM tutor_class WHERE live_session_id = :l AND {_HAS_PRIVATE}"),
                        {"l": live_session_id}).fetchall():
        row = _class_row(r)
        date_ = row["schedule_id"].split(_ASIDE)[0]
        private[date_] = private.get(date_, 0) + len(private_messages(row))
    return [{"schedule_id": r[0], "state": _STATES.get(r[1], "open"), "at": r[2], "private": private.get(r[0], 0)} for r in rows]


_recording_tables = False


def has_timeline(db: Session, class_id: str) -> bool:
    """Asked whenever anybody looks at a class that is over. The tables come
    with admin_core's migration, which may land after this service does."""
    global _recording_tables
    if not _recording_tables:
        _recording_tables = db.execute(text("SELECT to_regclass('tutor_class_recording')")).scalar() is not None
        if not _recording_tables:
            return False
    return db.execute(text("SELECT 1 FROM tutor_class_timeline WHERE class_id = :c LIMIT 1"), {"c": class_id}).first() is not None


class ClassStore:
    """`StorePort` for one class run by this server."""

    def __init__(self, me: str) -> None:
        self.me = me

    async def save_round(self, class_id: str, record: Dict[str, Any]) -> None:
        await asyncio.to_thread(save_round, class_id, record)

    async def save_final(self, class_id: str, summary: Dict[str, Any]) -> None:
        await asyncio.to_thread(save_final, class_id, self.me, summary)

    async def save_checkpoint(self, class_id: str, state: Dict[str, Any]) -> None:
        await asyncio.to_thread(save_checkpoint, class_id, self.me, state)


# ── reports ──────────────────────────────────────────────────────────────────

def questions(row: Dict[str, Any]) -> List[Dict[str, Any]]:
    """What learners asked in a class (`DoubtBoard.kept`): out of its summary,
    or, for one that is still on or was closed without its ending, out of its
    last save."""
    if isinstance(row["summary"], dict):
        kept = row["summary"].get("doubts")
        return [d for d in kept if isinstance(d, dict)] if isinstance(kept, list) else []
    board = DoubtBoard.restore(row["checkpoint"].get("doubts") if isinstance(row["checkpoint"], dict) else None)
    if row["status"] == ENDED:
        board.close()
    return board.kept()


def private_messages(row: Dict[str, Any]) -> List[Dict[str, Any]]:
    """What learners in trouble wrote in a class."""
    return [d for d in questions(row) if d.get("care")]


def my_result(db: Session, class_id: str, user_id: str) -> Optional[Dict[str, Any]]:
    row = db.execute(text("SELECT result_json, name, identity FROM tutor_class_member WHERE class_id = :c AND user_id = :u"),
                     {"c": class_id, "u": user_id}).first()
    if row is None:
        return None
    return {"name": row[1] or "", "result": row[0], "identity": row[2]}


def staff_report(db: Session, class_id: str) -> Dict[str, Any]:
    members = db.execute(text("""
        SELECT user_id, name, role, joined_at, result_json FROM tutor_class_member WHERE class_id = :c
        ORDER BY (result_json->>'rank')::int NULLS LAST, name
    """), {"c": class_id}).fetchall()
    rounds = db.execute(text("""
        SELECT record_json FROM tutor_class_round WHERE class_id = :c ORDER BY (record_json->>'number')::int NULLS LAST, created_at
    """), {"c": class_id}).fetchall()
    return {
        "learners": [{"user_id": m[0], "name": m[1] or "", "joined_at": m[3].isoformat() + "Z" if m[3] else None,
                      "result": m[4]} for m in members if (m[2] or "") not in _STAFF_ROLES],
        "staff": [{"user_id": m[0], "name": m[1] or "", "assistant": (m[2] or "") == "ASSISTANT"}
                  for m in members if (m[2] or "") in _STAFF_ROLES],
        "rounds": [_public_round(r[0]) for r in rounds if isinstance(r[0], dict)],
    }


def _public_round(record: Dict[str, Any]) -> Dict[str, Any]:
    """A question as the staff report shows it: the tally, not seat ids."""
    return {k: record.get(k) for k in ("round_id", "number", "kind", "concept_id", "prompt", "options",
                                       "correct_index", "correct_text", "graded", "people", "answered",
                                       "correct", "counts")}


__all__ = [
    "AI_CLASS_LINK_TYPE", "ClassStore", "ENDED", "LIVE", "ScheduleFacts", "WAITING", "claim", "class_by_id",
    "class_by_schedule", "create_class", "end_unstartable", "finish_recording", "get_setup", "has_timeline", "heartbeat", "held", "hidden_names", "hide_names", "hides", "is_member",
    "learner_may_attend", "live_session_institute", "load_class", "may_reopen", "my_result", "owed", "person_name",
    "recordings", "save_recording", "save_timeline", "timeline",
    "private_messages", "questions", "release", "reopen_unattended", "replan_waiting", "save_checkpoint", "save_final", "save_round", "save_setup",
    "schedule_facts", "seat_for", "seat_of", "session_batches", "set_aside", "set_aside_before", "set_minutes", "set_starts_at", "staff_report",
    "unowned", "watch",
]
