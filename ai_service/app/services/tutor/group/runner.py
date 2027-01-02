"""Giving classes on this server: which classes it runs, and for how long.

A class is one conductor, in one process, on one server. The database says
which (`tutor_class.claimed_by`, kept fresh by a heartbeat):

  * the first person to come in makes the class; the server that answered
    them takes it and gives it (any server can let later people in: coming
    in only needs a pass to the room);
  * a server that is stopping hands its classes back, and one that died
    goes quiet; either way another server picks the class up within a few
    seconds and carries on from the last saved step;
  * a server that finds it has lost a class to another (it could not reach
    the database for a while) leaves the teacher's seat at once.

Money: the institute is charged a flat rate for each started minute the
class is being given to someone (`billing.charge_minute`). The lobby, an
empty room, a pause, and time the room was unreachable are never charged. A
minute that could not be charged stays owed: it is tried again, by this
server, by the one that carries the class on, or after the class is over.

The schedule is looked at again while a class waits and while it is given:
one that was called off ends, one that was moved rings on its new bell, and
one whose lesson was changed before it began is given the new lesson.

When a learner's message says they may be in trouble, the people who run the
class are told by the platform's own alert (`_alert_staff`), whether or not
they are in the class: that a message is there, never whose or what it says.

Nothing here runs unless the class room server and the bridge environment
are configured (`server_ready`), and an institute is listed in the platform
setting `tutor.class.institutes`.
"""
from __future__ import annotations

import asyncio
import logging
import math
import os
import random
import secrets
import socket
import time
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, List, Optional, Tuple

from sqlalchemy.orm import Session

from ....db import db_session
from ... import spatius_service, staff_notify
from ...course_knowledge.flags import ALL_INSTITUTES, parse_allowlist
from ...platform_settings_service import get_platform_setting
from .. import class_items
from .. import languages as tutor_langs
from ..runtime import session_service as svc
from ..runtime import state as sm
from ..runtime.settings import resolve_settings
from . import billing, bridge_proc, lessons, recording, room_admin, rounds, store, tokens
from .answers import MODES as ANSWER_CHOICES
from .brain import ClassBrain
from .engine import ENDED as PHASE_ENDED
from .engine import ClassConfig, ClassEngine
from .room import FaceConfig, LiveKitClassRoom, Seat
from .voice import ClassVoice

logger = logging.getLogger(__name__)

SETTING_INSTITUTES = "tutor.class.institutes"
# Which of them may also put the AI teacher into a meeting (Vacademy Meet): a switch of its own.
SETTING_MEETING_INSTITUTES = "tutor.class.meeting.institutes"
# This process, as the database knows it.
POD_ID = f"{socket.gethostname()[:60]}:{os.getpid()}:{secrets.token_hex(3)}"

HEARTBEAT_SECONDS = 12.0
STALE_SECONDS = 45                   # no heartbeat for this long: the class is free to take
# How often a server looks for a class that needs carrying on. After a planned
# handover (a deploy) the room is silent until the next look, so this is most
# of that silence: measured 18 s and 28 s in a real room at 20 s; one small
# query per look.
SWEEP_SECONDS = 6.0
BILL_TICK_SECONDS = 2.0
# A minute that could not be charged is tried again, not more often than this.
CHARGE_RETRY_SECONDS = 15.0
# Classes that ended with minutes still owed are looked for once in this many
# looks of the sweeper (every few minutes).
SETTLE_EVERY_LOOKS = 40
HANDOVER_SECONDS = 10.0              # how long a stopping server waits for its classes to step down
# A class that keeps failing here (the room cannot be reached, a fault in a
# lesson) waits longer each time, and is closed after this many tries.
MAX_FAILURES = 6
RETRY_SECONDS = (5.0, 10.0, 20.0, 40.0, 60.0, 60.0)

# The doors open this long before the bell. Until the class is made, they
# close at the session's "last entry" time (or this long after the bell when
# none is set); once a class is being given, a late learner may still come in.
OPEN_BEFORE = timedelta(minutes=10)
# A person who teaches in a meeting is there well before its bell, and may want the panel then. (Not hours before: whoever
# opens the meeting in the morning only looks at it.)
OPEN_BEFORE_LED = timedelta(minutes=60)
OPEN_AFTER_DEFAULT = timedelta(minutes=30)
# A class made after its bell still gives devices a moment to settle.
LOBBY_SECONDS = 15.0
MAX_CLASS_MINUTES = 180
QUIZ_SECONDS_RANGE = (8, 180)
# A pass to the room is good until the class must be over, and this much
# more; never for less than the shortest nor more than the longest below.
PASS_GRACE_SECONDS = 10 * 60
PASS_MIN_SECONDS = 30 * 60
PASS_MAX_SECONDS = tokens.LEARNER_TTL_SECONDS
# This long after a class is over its room is shut: whoever is still
# connected has had the goodbye and their result, and is put out.
ROOM_CLOSE_AFTER_SECONDS = 90.0
# Telling staff that a learner may need help: tried this long after one another until it goes through.
ALERT_WAIT_SECONDS = (0.0, 5.0, 30.0, 120.0)


# The clock and the wait the heartbeat and the meter run on (tests run them fast).
_clock = time.monotonic
_nap = asyncio.sleep


def max_classes() -> int:
    """How many classes one server gives at a time (each is a small process
    of its own)."""
    try:
        return max(1, int(os.environ.get("CLASSROOM_MAX_CLASSES") or 8))
    except ValueError:
        return 8


# ── is it switched on ────────────────────────────────────────────────────────

def server_ready() -> bool:
    """The room server and the bridge environment are both configured."""
    return tokens.available() and bridge_proc.available()


def _listed(db: Optional[Session], setting: str, institute_id: str) -> bool:
    try:
        allowed = parse_allowlist(get_platform_setting(setting, default="[]", db=db))
    except Exception:  # noqa: BLE001
        logger.warning("could not read %s; it stays off", setting, exc_info=True)
        return False
    return allowed == ALL_INSTITUTES or institute_id in allowed


def enabled_for(db: Optional[Session], institute_id: str) -> bool:
    if not institute_id or not server_ready():
        return False
    return _listed(db, SETTING_INSTITUTES, institute_id)


def meeting_enabled_for(db: Optional[Session], institute_id: str) -> bool:
    """May this institute put the AI teacher into its meetings?"""
    return enabled_for(db, institute_id) and _listed(db, SETTING_MEETING_INSTITUTES, institute_id)


# ── what a class is made with ────────────────────────────────────────────────

class CannotGive(Exception):
    """This class cannot be given. `reason` is one short word the screens
    turn into a sentence: no_lesson | credits | not_open | closed."""

    def __init__(self, reason: str, **details: Any) -> None:
        super().__init__(reason)
        self.reason, self.details = reason, details


def clean_quiz_seconds(raw: Any) -> Dict[str, int]:
    out: Dict[str, int] = {}
    if isinstance(raw, dict):
        for kind in (rounds.MCQ, rounds.NUMERIC, rounds.OPEN, rounds.POLL):
            v = raw.get(kind)
            if isinstance(v, (int, float)) and not isinstance(v, bool):
                out[kind] = int(min(max(v, QUIZ_SECONDS_RANGE[0]), QUIZ_SECONDS_RANGE[1]))
    return out


def package_for(db: Session, *, live_session_id: str, package_session_id: Optional[str]) -> Tuple[Optional[str], str]:
    """(batch, course) whose tutor settings a class uses: the batch the
    lessons were picked from, else the first batch the class is given to."""
    ps = package_session_id or next(iter(store.session_batches(db, live_session_id)), None)
    pkg = svc.package_of_session(db, ps) if ps else None
    return ps, (pkg[0] if pkg else "")


MAX_AGENDA = 12
MAX_ASSISTANTS = 10
# With "wait for the assistant" on, the class waits this long after its bell
# for an assistant to start it, then begins by itself: a batch is never left
# in front of a waiting screen for a whole period.
ASSISTANT_WAIT_SECONDS = 600.0
# In a meeting: somebody took the lead in a class that is the AI teacher's own, and is gone. She goes on after this long.
# (Long enough for whoever teaches there and only lost the panel: she must not speak over them.)
LEADER_GONE_IN_MEETING_SECONDS = 300.0


def agenda_of(setup: Dict[str, Any]) -> List[Dict[str, Any]]:
    """What the class does, in order, as it was saved: course lessons
    ({"kind": "lesson", "slide_id"}) and things written on the schedule
    screen ({"kind": "topic" | "quiz", "item_id"}). A class saved before
    there were such things is its lessons."""
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    saved = options.get("agenda")
    out: List[Dict[str, Any]] = []
    if isinstance(saved, list):
        for entry in saved:
            if not isinstance(entry, dict):
                continue
            if entry.get("kind") == "lesson" and isinstance(entry.get("slide_id"), str) and entry["slide_id"]:
                out.append({"kind": "lesson", "slide_id": entry["slide_id"]})
            elif entry.get("kind") in class_items.KINDS and isinstance(entry.get("item_id"), str) and entry["item_id"]:
                out.append({"kind": entry["kind"], "item_id": entry["item_id"]})
        return out[:MAX_AGENDA]
    return [{"kind": "lesson", "slide_id": s} for s in (setup.get("slide_ids") or []) if isinstance(s, str) and s]


def agenda_slide_ids(db: Session, institute_id: str, agenda: List[Dict[str, Any]]) -> List[str]:
    """The pieces the class is taught from, in order: a course lesson is one
    piece, a topic is its prepared parts. Something written on the schedule
    screen is taught whole or not at all: one that is not prepared (or was
    changed and is being prepared again) is left out."""
    items = class_items.get_many(db, [e["item_id"] for e in agenda if e["kind"] != "lesson"], institute_id)
    out: List[str] = []
    for entry in agenda:
        if entry["kind"] == "lesson":
            out.append(entry["slide_id"])
            continue
        item = items.get(entry["item_id"])
        if item is not None and class_items.is_ready(item):
            out.extend(class_items.part_slide_ids(item))
    return list(dict.fromkeys(out))[:lessons.MAX_PARTS]


def assistants_of(setup: Dict[str, Any]) -> List[str]:
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    got = options.get("assistants")
    return [u for u in got if isinstance(u, str) and u][:MAX_ASSISTANTS] if isinstance(got, list) else []


def led_by_person(setup: Dict[str, Any]) -> bool:
    """A person leads this class (there has to be one who can: in a meeting,
    whoever hosts it)."""
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    return options.get("lead") == "person" and (bool(assistants_of(setup)) or bool(host_of(setup)))


def host_of(setup: Dict[str, Any]) -> str:
    """The kind of meeting this class is given in; "" = our own class screen."""
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    return store.HOST_BBB if options.get("host") == store.HOST_BBB else ""


def records(setup: Dict[str, Any]) -> bool:
    """Classes are recorded unless staff said not to. One a person leads in a
    meeting is recorded by the meeting: here there would be none of their words."""
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    if host_of(setup) and led_by_person(setup):
        return False
    return options.get("record", True) is not False


CAMERA_CHOICES = ("off", "on", "required")


def camera_of(setup: Dict[str, Any]) -> str:
    """The learners' own cameras (see `ClassConfig.camera`). A class set up
    before there was a choice stays as it was: off. In a meeting the cameras
    are the meeting's."""
    if host_of(setup):
        return "off"
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    return options.get("camera") if options.get("camera") in CAMERA_CHOICES else "off"


def shows_names(setup: Dict[str, Any]) -> bool:
    if host_of(setup):
        return False                       # who is here is the meeting's to show
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    return options.get("show_names") is True


def answers_of(setup: Dict[str, Any]) -> str:
    """Whether the AI teacher answers learners' questions in writing (see
    `answers.py`). A class set up before there was a choice stays as it was:
    off."""
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    return options.get("answers") if options.get("answers") in ANSWER_CHOICES else "off"


def plan_class(db: Session, *, institute_id: str, live_session_id: str, setup: Dict[str, Any]) -> Dict[str, Any]:
    """Everything decided about a class before it is given: the lesson
    versions, the teacher (name, voice, face), the language and how long it
    should take. Used to show the schedule screen an estimate, and frozen
    into the class when it is made. Raises CannotGive("no_lesson")."""
    wanted_ids = agenda_slide_ids(db, institute_id, agenda_of(setup))
    plans = lessons.ready_plans(db, wanted_ids)
    # A topic is taught whole or not at all: with one of its parts gone, none of it is taught.
    have = {sid for sid, _ in plans}

    def item_of(slide_id: str) -> Optional[str]:
        got = class_items.split_slide_id(slide_id)
        return got[0] if got else None

    broken = {item_of(s) for s in wanted_ids if s not in have and item_of(s)}
    if broken:
        plans = [(sid, p) for sid, p in plans if item_of(sid) not in broken]
    # A person who teaches in a meeting may have nothing prepared: the AI teacher is there for questions and quizzes.
    opened = not plans and not wanted_ids and bool(host_of(setup)) and led_by_person(setup)
    if not plans and not opened:
        raise CannotGive("no_lesson")
    slide_ids, plan_ids = [sid for sid, _ in plans], [p.id for _, p in plans]
    lesson = lessons.open_lesson("", "en") if opened else lessons.load(db, slide_ids, plan_ids)
    if lesson is None:
        raise CannotGive("no_lesson")
    ps, package_id = package_for(db, live_session_id=live_session_id, package_session_id=setup.get("package_session_id"))
    s = resolve_settings(db, package_id=package_id, institute_id=institute_id)
    course_lang = tutor_langs.normalize(plans[0][1].language) if plans else tutor_langs.normalize(setup.get("language"))
    wanted = tutor_langs.normalize(setup.get("language"), default=course_lang)
    language = wanted if wanted in tutor_langs.pair(course_lang) else course_lang
    options = setup.get("options") if isinstance(setup.get("options"), dict) else {}
    face_possible = bool(s.avatar_provider == "spatius" and s.avatar_id and spatius_service.available())
    face = {"provider": "spatius", "avatar_id": s.avatar_id} if face_possible and options.get("face", True) is not False else None
    quiz_seconds = clean_quiz_seconds(options.get("quiz_seconds"))
    seconds = lessons.estimate_seconds(lesson, lang=language, course_lang=course_lang, quiz_seconds=quiz_seconds,
                                       pace=s.voice_pace)
    minutes = 0 if opened else lessons.minutes_of(seconds)
    config = {
        "v": 1, "slide_ids": slide_ids, "package_session_id": ps, "package_id": package_id,
        # which save of the schedule screen this was planned from: a later one is noticed
        "setup_at": setup.get("updated_at"),
        "teacher_name": s.teacher_name, "teacher_avatar_file_id": s.teacher_avatar_file_id,
        "tts_provider": s.tts_provider, "tts_voice": s.tts_voice, "voice_pace": s.voice_pace,
        "llm_model": s.llm_model, "course_language": course_lang, "language": language, "face": face,
        "quiz_seconds": quiz_seconds, "est_minutes": minutes,
        # Staff who run this class from their own login, and whether it waits for one of them to start it.
        "assistants": assistants_of(setup), "wait_for_assistant": bool(options.get("wait_for_assistant")),
        # One of them leads it, and the AI teacher only comes when called.
        "led": led_by_person(setup),
        # Given inside a meeting (""= on our own class screen), and with nothing prepared.
        "host": host_of(setup), "open": opened,
        # Kept to be watched again. Everyone who comes in is told, so it is settled with the class.
        "record": records(setup),
        "camera": camera_of(setup), "show_names": shows_names(setup), "answers": answers_of(setup),
        # A class that overruns badly (a pause nobody ended) stops by itself.
        "max_minutes": MAX_CLASS_MINUTES if led_by_person(setup) else min(MAX_CLASS_MINUTES, max(minutes * 2 + 20, 45)),
    }
    titles = lessons.slide_titles(db, slide_ids)
    return {"plan_ids": plan_ids, "config": config, "language": language, "minutes": minutes,
            "face_possible": face_possible, "languages": tutor_langs.pair(course_lang),
            "lessons": [{"slide_id": sid, "title": titles.get(sid, "")} for sid in slide_ids]}


def db_now(db: Session) -> datetime:
    from sqlalchemy import text
    return db.execute(text("SELECT (now() AT TIME ZONE 'utc')")).scalar()


def doors(facts: store.ScheduleFacts) -> Tuple[Optional[datetime], Optional[datetime]]:
    """(opens, closes) for making this class, in UTC."""
    if facts.starts_at is None:
        return None, None
    closes = facts.last_entry_at if facts.last_entry_at and facts.last_entry_at > facts.starts_at \
        else facts.starts_at + OPEN_AFTER_DEFAULT
    return facts.starts_at - (OPEN_BEFORE_LED if facts.is_hosted and facts.led else OPEN_BEFORE), closes


def lets_in(facts: store.ScheduleFacts, now: datetime) -> str:
    """open | not_open | closed: whether the class may be made now. One in a
    meeting goes by the meeting: whoever has a ticket is in it, so once its
    doors have opened it is on, however late."""
    opens, closes = doors(facts)
    if opens is None or closes is None:
        return "closed"
    if now < opens:
        return "not_open"
    return "closed" if now > closes and not facts.is_hosted else "open"


def still_to_come(facts: store.ScheduleFacts, row: Dict[str, Any]) -> bool:
    """This class in a meeting is over, and is to be given all the same: it
    was put off to a later time since; or a person teaches it, and it was only
    tried out before its bell. (One the AI teacher was to give, ended by staff
    before its bell, stays ended: they did not want her.)"""
    if not facts.is_hosted or row["status"] != store.ENDED or facts.starts_at is None or row["ended_at"] is None \
            or facts.starts_at <= row["ended_at"]:
        return False
    return facts.led or row["starts_at"] is None or facts.starts_at > row["starts_at"]


def class_for_entry(db: Session, facts: store.ScheduleFacts) -> Dict[str, Any]:
    """The class of this scheduled occurrence, made if this is the first
    person in. Raises CannotGive: not_open (with opens_at), closed,
    no_lesson, credits, ended (with the class)."""
    row = store.class_by_schedule(db, facts.schedule_id)
    if row is not None and row["status"] != store.ENDED:
        return row
    before = None
    if row is not None and not store.may_reopen(row):
        if not still_to_come(facts, row):
            raise CannotGive("ended", row=row)
        before, row = row, None
    may = lets_in(facts, db_now(db))
    if may == "not_open":
        raise CannotGive("not_open", opens_at=doors(facts)[0])
    if may == "closed":
        raise CannotGive("ended", row=row) if row is not None else CannotGive("closed")
    setup = store.get_setup(db, facts.live_session_id)
    if setup is None:
        raise CannotGive("no_lesson")
    plan = plan_class(db, institute_id=facts.institute_id, live_session_id=facts.live_session_id, setup=setup)
    credit = billing.preflight(db, facts.institute_id, max(plan["minutes"], 1))
    if not credit["ok"]:
        raise CannotGive("credits", credits=credit.get("credits"), balance=credit.get("balance"))
    if before is not None and store.set_aside(db, before["id"]):
        logger.info("class %s: its scheduled class is given afresh", before["id"])
    if row is None:
        return store.create_class(db, facts=facts, language=plan["language"], plan_ids=plan["plan_ids"],
                                  config=plan["config"], starts_at=facts.starts_at)
    store.reopen_unattended(db, row["id"], language=plan["language"], plan_ids=plan["plan_ids"], config=plan["config"],
                            starts_at=facts.starts_at)
    again = store.class_by_id(db, row["id"])
    assert again is not None
    if again["status"] == store.ENDED:
        raise CannotGive("ended", row=again)
    return again


def pass_seconds(row: Dict[str, Any], now: datetime, closes: Optional[datetime] = None) -> int:
    """How long a pass to this class's room is good for: until the class
    must be over (a class may run to its cap from when it begins, and one not
    begun yet can begin until its doors close), and a little more. After that
    a device that reconnects has to come in again, and a class that is over
    lets nobody in. `now` and `closes` (when the doors close) are UTC, as the
    class row's own times are."""
    cfg = class_config(row)
    cap, began = cfg.max_minutes * 60.0, row.get("started_at")
    if began is not None and cfg.hosted:
        began = max(began, row.get("starts_at") or began)      # it has its full length from the bell
    if began is not None:
        left = cap - (now - began).total_seconds()
    else:
        starts = row.get("starts_at") or now
        last_begin = max(closes or (starts + OPEN_AFTER_DEFAULT), starts, now)
        left = (last_begin - now).total_seconds() + cap
    return int(min(max(left + PASS_GRACE_SECONDS, PASS_MIN_SECONDS), PASS_MAX_SECONDS))


# ── one class being given ────────────────────────────────────────────────────

def ms(at: Optional[datetime]) -> Optional[int]:
    return int(at.replace(tzinfo=timezone.utc).timestamp() * 1000) if at is not None else None


def class_config(row: Dict[str, Any]) -> ClassConfig:
    """How this class is given. Until when its doors are open (a class left
    empty before then waits instead of ending) is not here: the server giving
    the class reads it off the schedule at every look, and before it begins."""
    c = row["config"]
    cap, hosted = c.get("max_minutes"), bool(c.get("host"))
    led = bool(c.get("led") and (c.get("assistants") or c.get("host")))
    from_class, from_staff = store.hides(c.get("hide"))
    return ClassConfig(
        class_id=row["id"], title=row["title"] or "", teacher_name=str(c.get("teacher_name") or "your teacher"),
        language=str(row["language"] or c.get("language") or "en"), course_language=str(c.get("course_language") or "en"),
        lobby_seconds=LOBBY_SECONDS, quiz_seconds=clean_quiz_seconds(c.get("quiz_seconds")),
        start_wait_seconds=ASSISTANT_WAIT_SECONDS
        if (c.get("wait_for_assistant") or c.get("led")) and (c.get("assistants") or c.get("host")) else 0.0,
        camera=c.get("camera") if c.get("camera") in CAMERA_CHOICES else "off", show_names=c.get("show_names") is True,
        answers=c.get("answers") if c.get("answers") in ANSWER_CHOICES else "off", recorded=recording.wanted(c),
        led=led, led_max_minutes=MAX_CLASS_MINUTES, hosted=hosted,
        # Whoever teaches in a meeting is in the meeting, whether or not their panel is: the class does not end for that.
        leader_gone_seconds=(0.0 if led else LEADER_GONE_IN_MEETING_SECONDS) if hosted else ClassConfig.leader_gone_seconds,
        leader_gone_takes_back=hosted and not led, hide_from_class=from_class, hide_from_staff=from_staff,
        max_minutes=int(cap) if isinstance(cap, (int, float)) and not isinstance(cap, bool) and cap > 0 else MAX_CLASS_MINUTES,
        starts_at_ms=ms(row["starts_at"]))


def face_config(config: Dict[str, Any]) -> Optional[FaceConfig]:
    face = config.get("face")
    if not isinstance(face, dict) or face.get("provider") != "spatius" or not face.get("avatar_id"):
        return None
    if not spatius_service.available():
        return None
    return FaceConfig(
        api_key=spatius_service._api_key(), app_id=spatius_service.app_id(), avatar_id=str(face["avatar_id"]),
        region=(os.environ.get("SPATIUS_REGION") or "auto").strip() or "auto",
        console_endpoint_url=(os.environ.get("SPATIUS_CONSOLE_ENDPOINT_URL") or "").strip(),
        ingress_endpoint_url=(os.environ.get("SPATIUS_INGRESS_ENDPOINT_URL") or "").strip())


def _load_lesson(row: Dict[str, Any]) -> Optional[sm.LessonPlan]:
    if row["config"].get("open"):
        return lessons.open_lesson(row["title"] or "", str(row["config"].get("course_language") or "en"))
    with db_session() as db:
        return lessons.load(db, list(row["config"].get("slide_ids") or []), row["plan_ids"])


def _replan(class_id: str, me: str, facts: store.ScheduleFacts) -> str:
    """The lesson of a class that has not begun was changed on the schedule
    screen: plan the class again from what is saved now. Returns done |
    no_lesson | credits | not_ours."""
    with db_session() as db:
        setup = store.get_setup(db, facts.live_session_id)
        if setup is None:
            return "no_lesson"
        try:
            plan = plan_class(db, institute_id=facts.institute_id, live_session_id=facts.live_session_id, setup=setup)
        except CannotGive:
            return "no_lesson"
        if not billing.preflight(db, facts.institute_id, max(plan["minutes"], 1))["ok"]:
            return "credits"
        done = store.replan_waiting(db, class_id, me, language=plan["language"], plan_ids=plan["plan_ids"],
                                    config=plan["config"])
        return "done" if done else "not_ours"


class ClassRun:
    """One class given by this server, from taking the teacher's seat to
    the goodbye (or to handing the class over)."""

    def __init__(self, class_id: str) -> None:
        self.class_id = class_id
        self.engine: Optional[ClassEngine] = None
        self.room: Optional[LiveKitClassRoom] = None
        self.recorder: Optional[recording.ClassRecorder] = None
        self.task: Optional["asyncio.Future"] = None
        self.lost = False                  # another server has this class now
        self.minutes = 0                   # minutes that are on the books
        self.taught = 0.0                  # seconds of teaching the meter has counted
        self._institute_id = ""
        self._room_name = ""
        self._handing_over = False
        self._charge_not_before = 0.0      # a charge failed: not tried again before this
        self._schedule_id = ""
        self._live_session_id = ""
        self._starts_at: Optional[datetime] = None
        self._setup_at: Optional[str] = None
        self._look: Optional["asyncio.Future"] = None      # the look at the schedule that is under way
        self._charging = asyncio.Lock()    # one charge at a time: a minute is never tried twice at once
        self._charge_call: Optional["asyncio.Future"] = None   # the charge that is with the database now
        self._restart = False              # planned again: start afresh from this server at once

    def start(self) -> None:
        self.task = asyncio.ensure_future(self._main())

    # what the room asks us ----------------------------------------------------

    async def _who(self, identity: str) -> Optional[Seat]:
        got = await asyncio.to_thread(store.seat_of, self.class_id, identity)
        engine = self.engine
        if got and engine is not None and engine.cfg.hosted:
            # Whose names are shown comes with the pass a person brings from the meeting: looked up before they are in.
            await engine.hide_names(*await asyncio.to_thread(store.hidden_names, self.class_id))
        return Seat(name=got[0], staff=got[1], assistant=got[2]) if got else None

    async def _room_lost(self) -> None:
        if self.engine is not None:
            await self.engine.end("room_down")

    async def _still_ours(self) -> Optional[bool]:
        """Does the database still say this class is ours? None = it could
        not be asked."""
        for wait in (0.0, 2.0, 4.0):
            if wait:
                await asyncio.sleep(wait)
            try:
                return await asyncio.to_thread(store.heartbeat, self.class_id, POD_ID)
            except Exception:  # noqa: BLE001
                logger.warning("class %s: could not check who has the class", self.class_id, exc_info=True)
        return None

    async def _keep_seat(self) -> bool:
        """The room put the teacher out of its seat: sit down again only if
        the class is still ours. A server that cannot tell stays out: it
        could not save the class anyway, and another will take it."""
        if self.lost:
            return False
        engine = self.engine
        if engine is None or engine.ended or engine.phase == PHASE_ENDED:
            return False                   # over: the seat is not needed again
        if await self._still_ours():
            return True
        await self._stand_down()
        return False

    async def _stand_down(self) -> None:
        if self.lost:
            return
        self.lost = True
        logger.warning("class %s: another server has this class; stepping down", self.class_id)
        if self.engine is not None:
            await self.engine.suspend()

    # background ---------------------------------------------------------------

    async def _heartbeat(self) -> None:
        """Say "still giving it" every few seconds, and look at the schedule
        again. Goes on while a class is ending, until its ending is stored:
        a class that every screen was told is over must not look abandoned."""
        while True:
            await _nap(HEARTBEAT_SECONDS)
            engine = self.engine
            if engine is None or engine.ended or engine.final_saved or self.lost:
                return
            try:
                ours = await asyncio.to_thread(store.heartbeat, self.class_id, POD_ID, self.taught)
            except Exception:  # noqa: BLE001
                logger.warning("class %s: heartbeat failed", self.class_id, exc_info=True)
                continue
            if not ours:
                if not engine.final_saved:
                    await self._stand_down()
                return
            await self._look_at_schedule()

    # the schedule -------------------------------------------------------------

    async def _before_teaching(self) -> None:
        """Just before the teacher's first words (the bell has rung, or a
        class is being carried on): is the class still ours, and still to be
        given as it was planned?"""
        engine = self.engine
        if engine is None:
            return
        if engine.between_servers:
            try:
                ours = await asyncio.to_thread(store.heartbeat, self.class_id, POD_ID, self.taught)
            except Exception:  # noqa: BLE001
                ours = None                # the database could not be asked: carry on, the heartbeat will tell
            if ours is False:
                await self._stand_down()
                return
        await self._look_at_schedule()

    async def _look_at_schedule(self) -> None:
        """Look at the scheduled class again and act on what has changed.
        One look at a time: whoever asks while one is under way waits for
        that one. A look is never cut short when its caller stops waiting
        (the conductor waits a few seconds only, then begins): whatever it
        finds is acted on when it is found. Never raises."""
        look = self._look
        if look is None or look.done():
            look = self._look = asyncio.ensure_future(self._look_now())
        await asyncio.shield(look)

    async def _look_now(self) -> None:
        """Called off, deleted or no longer an AI class: the class ends. Not
        begun yet and moved: the bell moves, or (moved out of its doors) the
        class closes, to be made afresh at its new time. Not begun yet and
        its lesson changed: it is planned again, and begins afresh."""
        engine = self.engine
        try:
            if engine is None or engine.ended or engine.phase == PHASE_ENDED or self.lost:
                return
            facts, setup_at, now = await asyncio.to_thread(store.watch, self._schedule_id, self._live_session_id)
            if engine.ended or engine.phase == PHASE_ENDED or self.lost:
                return
            if facts is None or facts.cancelled or not facts.is_ai_class or facts.starts_at is None:
                logger.info("class %s: its scheduled class was called off; ending", self.class_id)
                await engine.end("cancelled")
                return
            _opens, closes = doors(facts)
            if engine.started_ms is not None:
                # A class that has begun is not moved, and its lesson is not swapped.
                if not engine.cfg.hosted:
                    engine.cfg.doors_close_ms = ms(closes)
                elif facts.starts_at == self._starts_at or lets_in(facts, now) == "open":
                    engine.cfg.doors_close_ms, engine.cfg.starts_at_ms = ms(closes), ms(facts.starts_at)
                    self._starts_at = facts.starts_at
                # (Else the meeting was put off to another day: this one ends once everybody has left, and that day has its own.)
                return
            engine.cfg.doors_close_ms = ms(closes)
            if facts.starts_at != self._starts_at:
                if lets_in(facts, now) != "open":
                    logger.info("class %s: moved to %s; closing it until then", self.class_id, facts.starts_at)
                    await engine.end("rescheduled")
                    return
                if await asyncio.to_thread(store.set_starts_at, self.class_id, POD_ID, facts.starts_at):
                    logger.info("class %s: its bell moved to %s", self.class_id, facts.starts_at)
                    self._starts_at = facts.starts_at
                    engine.move_bell(ms(facts.starts_at) or 0)
            if setup_at != self._setup_at:
                # `done` only if the class had still not begun when the new plan
                # was written (the database decides): then this run stops, and
                # the class begins afresh with the new lesson, even if the bell
                # rang while we looked.
                outcome = await asyncio.to_thread(_replan, self.class_id, POD_ID, facts)
                logger.info("class %s: its lesson was changed before it began (%s)", self.class_id, outcome)
                self._setup_at = setup_at
                if engine.ended or engine.phase == PHASE_ENDED or self.lost:
                    return
                if outcome == "done":
                    self._restart = True
                    await engine.suspend()
                elif outcome in ("no_lesson", "credits") and engine.started_ms is None:
                    await engine.end(outcome)
        except Exception:  # noqa: BLE001
            logger.warning("class %s: could not look at its schedule", self.class_id, exc_info=True)

    # the meter ----------------------------------------------------------------

    def _being_taught(self) -> bool:
        engine, room = self.engine, self.room
        if engine is None or room is None or engine.ended or engine.phase == PHASE_ENDED or self.lost:
            return False
        if engine.started_ms is None or engine.audience() == 0 or room.is_down:
            return False
        # "one moment" (between two servers) or "paused" is on every screen: nobody is being taught
        return not (engine.between_servers or engine.standing_still)

    async def _charge_due(self, *, now: bool = False) -> bool:
        """Charge every minute that has begun and is not on the books. One
        that cannot be charged stays owed, and is tried again after a while
        (`now`: at once). True when nothing is owed."""
        async with self._charging:
            due = min(math.ceil(self.taught / 60.0), MAX_CLASS_MINUTES)
            while self.minutes < due:
                if not now and _clock() < self._charge_not_before:
                    return False
                minute, room = self.minutes + 1, self.room
                try:
                    # Kept where the clean-up can find it: a charge that is with
                    # the database when this run stops is waited for, so the
                    # next server never tries the same minute alongside it.
                    self._charge_call = asyncio.ensure_future(asyncio.to_thread(
                        billing.charge_minute, class_id=self.class_id, institute_id=self._institute_id,
                        minute_no=minute, face=bool(room is not None and room.face_on)))
                    ok = await asyncio.shield(self._charge_call)
                except Exception:  # noqa: BLE001
                    logger.warning("class %s: charging minute %s failed", self.class_id, minute, exc_info=True)
                    ok = False
                if not ok:
                    self._charge_not_before = _clock() + CHARGE_RETRY_SECONDS
                    return False
                self.minutes = minute
                try:
                    await asyncio.to_thread(store.set_minutes, self.class_id, minute, self.taught)
                except Exception:  # noqa: BLE001
                    logger.warning("class %s: minutes not saved", self.class_id, exc_info=True)
            return True

    async def _bill(self, charged: int, taught: float = 0.0) -> None:
        """Charge each started minute the class is being given to someone.
        A class picked up from another server carries the meter on from the
        seconds that server had counted (saved with every heartbeat, every
        minute charged, and when it stepped down): no minute is charged
        twice, and one that server still owed is charged here. The wait
        between the two servers is not teaching, and is not counted."""
        self.minutes = charged
        # Whatever was saved, the meter never starts before the last minute
        # charged began (that minute is not earned twice), nor past the
        # longest a class may run.
        self.taught = min(max(float(taught), max(charged - 1, 0) * 60.0), MAX_CLASS_MINUTES * 60.0)
        last = _clock()
        while True:
            await _nap(BILL_TICK_SECONDS)
            now = _clock()
            dt, last = min(now - last, 3 * BILL_TICK_SECONDS), now
            if self._being_taught():
                self.taught += dt
            if not self.lost:              # a class another server has now is charged by that server
                await self._charge_due()

    async def _settle(self) -> None:
        """The class is over: charge what is still owed (a few tries), and
        leave the meter's last reading with the class, so anything still owed
        after that is found and charged later."""
        for wait in (0.0, 2.0, 5.0):
            if wait:
                await _nap(wait)
            if self.lost or await self._charge_due(now=True):
                break
        else:
            logger.error("class %s: over with %s minute(s) taught and %s charged; the rest stays owed", self.class_id,
                         math.ceil(self.taught / 60.0), self.minutes)
        try:
            # Rounded up: a second that was begun counts, as it does for the meter
            # (the reading is kept in whole seconds, and nobody carries on from it).
            await asyncio.to_thread(store.set_minutes, self.class_id, self.minutes, math.ceil(self.taught))
        except Exception:  # noqa: BLE001
            logger.warning("class %s: the meter's last reading was not saved", self.class_id, exc_info=True)

    # the class ----------------------------------------------------------------

    async def _main(self) -> None:
        me, cid = POD_ID, self.class_id
        outcome = "failed"                 # failed | ended | suspended | gone
        background: List["asyncio.Future"] = []
        try:
            row = await asyncio.to_thread(store.load_class, cid)
            if row is None or row["status"] == store.ENDED:
                outcome = "gone"
                return
            self._institute_id = row["institute_id"]
            self._room_name = row["room_name"]
            self._schedule_id, self._live_session_id = row["schedule_id"], row["live_session_id"]
            self._starts_at, self._setup_at = row["starts_at"], row["config"].get("setup_at")
            lesson = await asyncio.to_thread(_load_lesson, row)
            server = tokens.room_server()
            if lesson is None or server is None:
                logger.error("class %s: %s; closing it", cid, "its lesson is gone" if lesson is None else "no room server")
                await _close(cid, "no_lesson" if lesson is None else "room_down")
                outcome = "gone"
                return
            cfg, c = class_config(row), row["config"]
            voice = ClassVoice(class_id=cid, institute_id=row["institute_id"], lang=cfg.language,
                               provider=c.get("tts_provider"), voice=c.get("tts_voice"),
                               base_pace=float(c.get("voice_pace") or 1.0))
            room = LiveKitClassRoom(class_id=cid, room_name=row["room_name"], server=server, voice=voice, who=self._who,
                                    face=face_config(c), on_room_lost=self._room_lost, keep_seat=self._keep_seat)
            brain = ClassBrain(class_id=cid, institute_id=row["institute_id"], model=c.get("llm_model"),
                               teacher_name=cfg.teacher_name)
            engine = ClassEngine(lesson, cfg, room, brain=brain, store=store.ClassStore(me), resume=row["checkpoint"])
            engine.before_teaching = self._before_teaching
            engine.on_care = lambda: _alert_staff_soon(row)
            room.attach(engine)
            self.engine, self.room = engine, room
            if recording.wanted(c):
                try:
                    self.recorder = room.recorder = recording.ClassRecorder(
                        class_id=cid, institute_id=row["institute_id"], engine=engine, room=room, voice=voice, server=server)
                except Exception:  # noqa: BLE001 - a class is given even when it cannot be recorded
                    logger.warning("class %s: it cannot be recorded", cid, exc_info=True)
            await room.open()
            logger.info("class %s: teaching from this server (%s, %s concepts%s)", cid, cfg.language,
                        lesson.total_concepts, ", carried on" if row["checkpoint"] else "")
            background = [asyncio.ensure_future(self._heartbeat()),
                          asyncio.ensure_future(self._bill(int(row["minutes_charged"] or 0),
                                                           float(row.get("taught_seconds") or 0)))]
            if self._handing_over:
                await engine.suspend()
            result = await engine.run()
            outcome = "suspended" if result.get("suspended") else "ended"
            if outcome == "ended":
                await self._settle()
                if not engine.final_saved and not self.lost:
                    logger.error("class %s: its ending could not be stored%s", cid,
                                 "; closing it without its summary" if engine.carried_ending else "")
                    if engine.carried_ending:
                        # Two servers in a row could not store it: close the class, so it is not picked up for ever.
                        await _close(cid, str(result.get("reason") or "error"))
                logger.info("class %s: over (%s, %s minute(s) charged, voice %s)", cid, result.get("reason"),
                            self.minutes, voice.stats)
        except asyncio.CancelledError:
            outcome = "suspended"
            raise
        except Exception:  # noqa: BLE001
            logger.exception("class %s: could not be given from this server", cid)
        finally:
            for t in background + ([self._look] if self._look is not None else []):
                t.cancel()
            await asyncio.shield(self._clean_up(outcome))

    async def _clean_up(self, outcome: str) -> None:
        cid = self.class_id
        try:
            if self.room is not None:
                await self.room.close()
        except Exception:  # noqa: BLE001
            logger.warning("class %s: leaving the room failed", cid, exc_info=True)
        if outcome == "ended" and not self.lost and not _stopping and self._room_name:
            _shut_room_later(cid, self._room_name)
        call = self._charge_call
        if call is not None and not call.done():
            await asyncio.wait({call}, timeout=5.0)        # a charge on its way: let it land before the class is handed on
        try:
            if outcome == "failed" and not self.lost:
                tries = _note_failure(cid)
                if tries >= MAX_FAILURES:
                    logger.error("class %s: failed %s times; closing it", cid, tries)
                    await _close(cid, "error")
                else:
                    await asyncio.to_thread(store.release, cid, POD_ID, self.taught)
            else:
                _failures.pop(cid, None)
                if outcome == "suspended" and not self.lost:
                    await asyncio.to_thread(store.release, cid, POD_ID, self.taught)
        except Exception:  # noqa: BLE001
            logger.warning("class %s: could not hand the class back", cid, exc_info=True)
        finally:
            if _runs.get(cid) is self:
                _runs.pop(cid, None)
            if self._restart and outcome == "suspended" and not self.lost and not _stopping:
                asyncio.ensure_future(ensure_running(cid))     # planned again: begin afresh, here, now
            if self.recorder is not None:                      # last: another server may have the class by now
                await self.recorder.close()

    async def hand_over(self) -> None:
        """This server is stopping: step down so another carries the class on."""
        self._handing_over = True
        if self.engine is not None:
            try:
                await self.engine.suspend()
            except Exception:  # noqa: BLE001
                logger.warning("class %s: could not step down cleanly", self.class_id, exc_info=True)
        task = self.task
        if task is None or task.done():
            return
        done, _ = await asyncio.wait({task}, timeout=HANDOVER_SECONDS)
        if not done:
            task.cancel()
            await asyncio.wait({task}, timeout=5.0)


# ── which classes this server is giving ──────────────────────────────────────

_runs: Dict[str, ClassRun] = {}
_room_shutters: set = set()                        # rooms of classes just over, waiting to be shut
_alerts: set = set()                               # staff being told that a learner may need help
_starting: set = set()
_failures: Dict[str, Tuple[int, float]] = {}       # class id -> (tries, not before)
_sweeper: Optional["asyncio.Future"] = None
_stopping = False


def _note_failure(class_id: str) -> int:
    tries = _failures.get(class_id, (0, 0.0))[0] + 1
    _failures[class_id] = (tries, time.monotonic() + RETRY_SECONDS[min(tries, len(RETRY_SECONDS)) - 1])
    return tries


def running() -> List[str]:
    return list(_runs)


async def _alert_staff(row: Dict[str, Any]) -> bool:
    """A learner's message in this class may need a person at once: tell its
    assistants and whoever set it up. Neither the learner's name nor a word
    of theirs is in it: it goes to phones and shows on locked screens.
    Returns whether they were told."""
    cid, title = row["id"], " ".join((row["title"] or "").split())[:120]
    named = f' "{title}"' if title else ""

    def people() -> List[str]:
        with db_session() as db:
            setup = store.get_setup(db, row["live_session_id"]) or {}
            # In a meeting the staff are whoever came to host it.
            here = store.staff_in(db, cid) if row["config"].get("host") else []
        return list(dict.fromkeys(u for u in [*assistants_of({"options": row["config"]}), *here, setup.get("created_by_user_id")] if u))
    for wait in ALERT_WAIT_SECONDS:
        try:
            if wait:
                await _nap(wait)
            if await staff_notify.system_alert(
                    row["institute_id"], await asyncio.to_thread(people), "A learner may need help",
                    f"A learner in the class{named} wrote something that may need a person at once. "
                    "Open the class or its report to read it. If you do not see it there, reload the page or update the app.",
                    source="LIVE_CLASS", source_id=cid, must_arrive=True,
                    data={"liveSessionId": row["live_session_id"] or "", "scheduleId": row["schedule_id"] or ""}):
                return True
        except Exception:  # noqa: BLE001
            logger.warning("class %s: telling staff that a learner may need help failed", cid, exc_info=True)
    logger.error("class %s: staff could not be told that a learner may need help", cid)
    return False


def _alert_staff_soon(row: Dict[str, Any]) -> "asyncio.Future":
    task = asyncio.ensure_future(_alert_staff(row))
    _alerts.add(task)
    task.add_done_callback(_alerts.discard)
    return task


async def _close(class_id: str, reason: str) -> None:
    """Close a class that cannot be given, or not to its end. What a learner
    in trouble wrote in it is in its report, and staff who were not told of
    it yet are told now: nobody else will do it."""
    await asyncio.to_thread(store.end_unstartable, class_id, POD_ID, reason)
    try:
        row = await asyncio.to_thread(store.load_class, class_id)
        if row is not None and row["status"] == store.ENDED and any(not d.get("alerted_ms") for d in store.private_messages(row)):
            _alert_staff_soon(row)
    except Exception:  # noqa: BLE001
        logger.warning("class %s: its private messages could not be looked at", class_id, exc_info=True)


async def _shut_room(class_id: str, room_name: str) -> None:
    """A while after a class is over, shut its room: whoever is still
    connected is put out. (A room nobody is in closes by itself; this is for
    the ones people stay in.) Not when the class was opened again meanwhile:
    then the room is in use."""
    try:
        await _nap(ROOM_CLOSE_AFTER_SECONDS)
        row = await asyncio.to_thread(store.load_class, class_id)
        server = tokens.room_server()
        if row is None or row["status"] != store.ENDED or server is None:
            return
        if await room_admin.delete_room(server, room_name):
            logger.info("class %s: its room is shut", class_id)
    except asyncio.CancelledError:
        raise
    except Exception:  # noqa: BLE001
        logger.warning("class %s: its room could not be shut", class_id, exc_info=True)


def _shut_room_later(class_id: str, room_name: str) -> None:
    task = asyncio.ensure_future(_shut_room(class_id, room_name))
    _room_shutters.add(task)
    task.add_done_callback(_room_shutters.discard)


async def ensure_running(class_id: str) -> bool:
    """Give this class from this server, unless another server has it (or
    this one is full, stopping, or was just unable to). True when it is
    being given here."""
    if class_id in _runs:
        return True
    if _stopping or class_id in _starting or not server_ready() or len(_runs) + len(_starting) >= max_classes():
        return False
    waiting = _failures.get(class_id)
    if waiting is not None and time.monotonic() < waiting[1]:
        return False
    _starting.add(class_id)
    try:
        if not await asyncio.to_thread(store.claim, class_id, POD_ID, STALE_SECONDS):
            return False
        if _stopping:
            await asyncio.to_thread(store.release, class_id, POD_ID)
            return False
        run = ClassRun(class_id)
        _runs[class_id] = run
        run.start()
        return True
    except Exception:  # noqa: BLE001
        logger.warning("class %s: could not be taken", class_id, exc_info=True)
        return False
    finally:
        _starting.discard(class_id)


def settle_owed(limit: int = 5) -> int:
    """Charge the minutes that classes which are over were taught and not
    charged for (the charge failed, and the class ended before it went
    through). Safe on every server at once: a minute is only ever charged
    once. Returns how many minutes were charged."""
    charged = 0
    for row in store.owed(limit):
        due = min(math.ceil(row["taught_seconds"] / 60.0), MAX_CLASS_MINUTES)
        for minute in range(row["minutes_charged"] + 1, due + 1):
            if not billing.charge_minute(class_id=row["id"], institute_id=row["institute_id"], minute_no=minute):
                break
            store.set_minutes(row["id"], minute, row["taught_seconds"])
            charged += 1
    return charged


async def _sweep() -> None:
    """Pick up classes left by a server that stopped or died."""
    await asyncio.sleep(random.uniform(3.0, 12.0))
    quiet, looks = 0, 0
    while not _stopping:
        try:
            if server_ready() and len(_runs) < max_classes():
                for class_id in await asyncio.to_thread(store.unowned, STALE_SECONDS, 10):
                    if class_id not in _runs:
                        await ensure_running(class_id)
            looks += 1
            if server_ready() and looks % SETTLE_EVERY_LOOKS == 0:
                n = await asyncio.to_thread(settle_owed)
                if n:
                    logger.info("group classes: charged %s minute(s) that were still owed", n)
            quiet = 0
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            quiet += 1
            if quiet in (1, 30) or quiet % 500 == 0:
                logger.warning("group classes: looking for classes to pick up failed", exc_info=True)
        await asyncio.sleep(SWEEP_SECONDS + random.uniform(0.0, 4.0))


def start() -> None:
    """Called when the service starts. Does nothing unless group classes
    are configured on this server."""
    global _sweeper, _stopping
    _stopping = False
    if not server_ready():
        return
    if _sweeper is None or _sweeper.done():
        _sweeper = asyncio.ensure_future(_sweep())
        logger.info("group classes: ready on this server (%s), up to %s at a time", POD_ID, max_classes())


async def shutdown() -> None:
    """The service is stopping: hand every class here to another server."""
    global _sweeper, _stopping
    _stopping = True
    if _sweeper is not None:
        _sweeper.cancel()
        _sweeper = None
    for task in list(_room_shutters):          # an empty room closes by itself
        task.cancel()
    runs = list(_runs.values())
    if runs:
        logger.info("group classes: handing over %s class(es)", len(runs))
        await asyncio.gather(*(r.hand_over() for r in runs), return_exceptions=True)
    if _alerts:
        await asyncio.wait(set(_alerts), timeout=5.0)


__all__ = [
    "ANSWER_CHOICES", "ASSISTANT_WAIT_SECONDS", "CannotGive", "ClassRun", "MAX_AGENDA", "MAX_ASSISTANTS", "POD_ID", "SETTING_INSTITUTES", "SETTING_MEETING_INSTITUTES",
    "agenda_of", "agenda_slide_ids", "answers_of", "assistants_of", "class_config", "class_for_entry",
    "clean_quiz_seconds", "db_now", "doors", "enabled_for", "ensure_running", "face_config", "host_of", "led_by_person", "lets_in", "meeting_enabled_for",
    "max_classes", "ms",
    "pass_seconds", "plan_class", "records", "running", "server_ready", "settle_owed", "shutdown", "start",
]
