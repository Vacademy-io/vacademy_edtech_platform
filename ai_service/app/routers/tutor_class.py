"""Group AI class: the web endpoints.

A group AI class is a live session scheduled like any other, whose link type
is "ai_class" (no meeting link): at its time one AI teacher gives a prepared
lesson to the whole batch.

  the schedule screen (staff)   availability, the lessons to pick from, what
                                the class teaches (setup) with what it will
                                cost, and the report afterwards
  everyone in the class         status, coming in (a pass to the room),
                                speech to text, my own result

Coming in never opens a socket here: the answer is a pass to the class room
server, where the device watches the teacher. Nobody in a class can see or
hear anyone else: a learner's pass cannot publish sound or picture, and
carries a random seat id instead of a name. The pass runs out soon after the
class must be over.

A spoken answer is turned into text here, a few at a time on each server,
and only so many for one learner in one class: past that the learner is asked
to type.

Auth: JWT + clientId (get_pinned_principal) on every route. Everything
answers "not available" until the room server is configured and the
institute is listed in the platform setting `tutor.class.institutes`.
"""
from __future__ import annotations

import asyncio
import base64
import gzip
import hashlib
import json
import logging
import time
from typing import Any, Dict, List, Optional, Tuple

from fastapi import APIRouter, Depends, File, Form, Header, HTTPException, Query, Request, Response, UploadFile, status
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from ..config import Settings, get_settings
from ..core.chat_auth import check_rate_limit
from ..core.security import get_pinned_principal
from ..core.service_token import accepted_extras
from ..db import db_dependency, db_session
from ..services import speech_to_text as stt
from ..services import spatius_service
from ..services.audio_utils import base_mime
from ..services.sarvam_service import SarvamService, SarvamSTTError
from ..services.tutor import ai_session, class_items, plan_store
from ..services.tutor import languages as tutor_langs
from ..services.tutor.group import billing, lessons, recording, relay, runner, store, tokens
from ..services.tutor.group.answers import asked_by
from ..services.tutor.group.runner import CannotGive
from ..services.tutor.roles import is_staff, normalize_roles
from ..services.tutor.runtime import session_service as svc
from ..services.tutor.runtime.settings import resolve_settings
from ..services.tutor.slide_source import package_belongs_to_institute, slide_belongs_to_institute

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/tutor-class/v1", tags=["tutor-class"])

STT_MAX_SECONDS = 30
STT_MAX_UPLOAD_BYTES = 2 * 1024 * 1024
# Reading a recording starts a decoder and a paid call. On one server: this
# many at a time (a recording waits this long for its turn, then the learner
# is asked to type), this many for one learner in one class, and this many
# for one class in a minute. The numbers count per server, so with N servers
# the last two are N times as much, still a cap.
STT_AT_ONCE = 8
STT_WAIT_SECONDS = 10.0
STT_CLIPS_PER_LEARNER = 24
STT_CLIPS_PER_CLASS_MINUTE = 240
# An assistant who wants suggestions sends a clip about every 20 seconds while they speak: enough for the
# longest class, and a little more than that in a minute.
LISTEN_CLIPS_PER_PERSON = 700
LISTEN_CLIPS_A_MINUTE = 8
_stt_busy = 0
_stt_used: Dict[Tuple[str, str], int] = {}
_stt_class: Dict[str, List[float]] = {}
_now = time.monotonic
# What a waiting screen is told about a class that has not been made yet
# (teacher, length) is worked out at most this often per class.
_PLAN_CACHE_SECONDS = 30.0
_plan_cache: Dict[str, Tuple[float, Dict[str, Any]]] = {}

_SENTENCES = {
    "off": "AI classes are not switched on for this institute.",
    "not_found": "Class not found.",
    "not_yours": "This class is not for you.",
    "cancelled": "This class was cancelled.",
    "not_open": "This class has not opened yet.",
    "closed": "This class is over.",
    "ended": "This class is over.",
    "not_over": "This class can be watched again once it is over.",
    "no_lesson": "This class has no prepared lesson yet. Please tell your teacher.",
    "credits": "This class cannot start right now. Please tell your teacher.",
    "started": "This class has already begun, so its lessons can no longer be changed.",
    "not_started": "Voice opens when the class begins.",
    "voice_limit": "You have used all your voice answers for this class. Please type instead.",
    "voice_busy": "Voice is busy right now. Please type your answer.",
    "not_assigned": "This class has its own assistants, and you are not one of them.",
    "bad_ticket": "This link to the class no longer works. Open the class again from the admin app.",
}


def _refuse(code: int, reason: str, **more: Any) -> HTTPException:
    return HTTPException(status_code=code, detail={"reason": reason, "message": _SENTENCES.get(reason, reason), **more})


class Caller:
    def __init__(self, institute_id: str, user_id: str, roles: List[str], full_name: Optional[str],
                 *, staff: Optional[bool] = None, hosted: bool = False, hide: Tuple[bool, bool] = (False, False)):
        self.institute_id, self.user_id, self.roles, self.full_name = institute_id, user_id, roles, full_name
        self._staff = staff              # known already (a ticket given to a member of staff)
        # In the meeting a class is given in: the meeting let them in, and that is what counts there.
        self.hosted = hosted
        self.hide = hide                 # the meeting keeps learners' names from (the class, the people who run it)

    @property
    def is_staff(self) -> bool:
        return is_staff(self.roles) if self._staff is None else self._staff


async def _caller(request: Request, authorization: Optional[str] = Header(default=None),
                  settings: Settings = Depends(get_settings)) -> Caller:
    if not authorization:
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED,
                            detail="Missing Authorization: Bearer <jwt> (with a clientId header)")
    p = await get_pinned_principal(request, authorization, settings)
    return Caller(p.institute_id, p.user_id, sorted(normalize_roles(p.roles)), p.full_name)


async def _staff(caller: Caller = Depends(_caller)) -> Caller:
    if not caller.is_staff:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="AI classes are set up by institute staff")
    return caller


_ms = runner.ms


def _rate(db: Session) -> float:
    return float(billing.credits_per_minute(db) or 10.0)


# ── the schedule screen ──────────────────────────────────────────────────────

@router.get("/availability", summary="Can this institute schedule and attend AI classes?")
def availability(caller: Caller = Depends(_caller), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    enabled = runner.enabled_for(db, caller.institute_id)
    out: Dict[str, Any] = {"enabled": enabled, "link_type": store.AI_CLASS_LINK_TYPE}
    if enabled and caller.is_staff:
        rate = _rate(db)
        out.update({"meeting": runner.meeting_enabled_for(db, caller.institute_id), "credits_per_minute": rate, "credits_per_hour": rate * 60, "max_lessons": lessons.MAX_LESSONS,
                    "languages": list(tutor_langs.SUPPORTED_LANGS), "max_agenda": runner.MAX_AGENDA,
                    "max_assistants": runner.MAX_ASSISTANTS,
                    # A topic written on the schedule screen: how long it may be, and what preparing it costs.
                    "topic": {"min_minutes": class_items.TOPIC_MIN_MINUTES, "max_minutes": class_items.TOPIC_MAX_MINUTES,
                              "part_minutes": class_items.PART_MINUTES, "credits_per_part": _prepare_rate(db)},
                    "quiz": {"max_questions": class_items.MAX_QUESTIONS},
                    # With no course lesson picked, the class is given by the institute's own AI teacher.
                    "teacher": _teacher_view(db, package_id="", institute_id=caller.institute_id)})
    return out


def _prepare_rate(db: Session) -> float:
    """Credits it costs to prepare one part of a topic (the price of preparing a slide in Tutor Mode)."""
    try:
        from ..services.tool_cost_estimator import ToolCostEstimator
        return float(ToolCostEstimator(db).estimate("tutor_compile_slide", {}).get("estimated_credits") or 0.0)
    except Exception:  # noqa: BLE001
        return 2.0


def _teacher_view(db: Session, *, package_id: str, institute_id: str) -> Dict[str, Any]:
    s = resolve_settings(db, package_id=package_id, institute_id=institute_id)
    return {"name": s.teacher_name, "avatar_file_id": s.teacher_avatar_file_id, "languages": s.language_pair,
            "face_available": bool(s.avatar_provider == "spatius" and s.avatar_id and spatius_service.available())}


# Document slides the AI tutor can be prepared for: written pages and PDFs. The
# other kinds (a simulation, flashcards, a poll, a one-to-one AI session) are
# activities, not something a class is taught.
_TAUGHT_DOCUMENT_TYPES = ("HTML", "DOC", "PDF")


def _preparable(db: Session, slides: List[Dict[str, Any]]) -> set:
    """The slides of a course outline that Tutor Mode can prepare a lesson for."""
    out = {s["slide_id"] for s in slides if (s.get("source_type") or "").upper() in svc.SUPPORTED}
    docs = [s["slide_id"] for s in slides if (s.get("source_type") or "").upper() == "DOCUMENT"]
    if docs:
        from sqlalchemy import text
        rows = db.execute(text("""
            SELECT sl.id, upper(coalesce(ds.type, '')) FROM slide sl LEFT JOIN document_slide ds ON ds.id = sl.source_id
            WHERE sl.id = ANY(:ids)
        """), {"ids": docs}).fetchall()
        types = {r[0]: r[1] or "" for r in rows}
        out -= {sid for sid in docs if types.get(sid, "") not in _TAUGHT_DOCUMENT_TYPES}
    return out


@router.get("/lessons", summary="The prepared lessons of a batch's course that a class can teach")
def lessons_for_batch(package_session_id: str = Query(..., min_length=1, max_length=255),
                      caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    if not runner.enabled_for(db, caller.institute_id):
        raise _refuse(404, "off")
    pkg = svc.package_of_session(db, package_session_id)
    if not pkg or not package_belongs_to_institute(db, pkg[0], caller.institute_id):
        raise HTTPException(status_code=404, detail="Batch not found in this institute")
    outline = svc.course_outline(db, package_session_id=package_session_id)
    teachable = [s["slide_id"] for ch in outline for s in ch["slides"] if s.get("teachable")]
    plans = plan_store.latest_plans_for_slides(db, teachable, ready_only=True)
    minutes = lessons.quick_minutes(db, [p.id for p in plans.values()])
    can_be_prepared = _preparable(db, [s for ch in outline for s in ch["slides"]])
    for ch in outline:
        shown = []
        for s in ch["slides"]:
            plan = plans.get(s["slide_id"]) if s.get("teachable") else None
            s["teachable"] = plan is not None
            s["minutes"] = minutes.get(plan.id) if plan is not None else None
            s["language"] = plan.language if plan is not None else None
            # What it is, for the picker: a lesson or a quiz. Anything else (an assignment, a
            # simulation, a one-to-one practice session) is not something a class is taught, and
            # is left out rather than shown as "not prepared".
            s["kind"] = "quiz" if (s.get("source_type") or "").upper() == "QUIZ" else "lesson"
            if plan is not None or s["slide_id"] in can_be_prepared:
                shown.append(s)
        ch["slides"] = shown
    outline = [ch for ch in outline if ch["slides"]]
    return {"package_session_id": package_session_id, "course_name": pkg[1], "chapters": outline,
            "teacher": _teacher_view(db, package_id=pkg[0], institute_id=caller.institute_id),
            "credits_per_minute": _rate(db), "max_lessons": lessons.MAX_LESSONS}


class AgendaEntry(BaseModel):
    kind: str = Field(..., pattern=r"^(lesson|topic|quiz)$")
    slide_id: Optional[str] = Field(default=None, max_length=255)         # a course lesson
    item_id: Optional[str] = Field(default=None, max_length=255)          # a topic or quiz written on the schedule screen


class SetupRequest(BaseModel):
    # How many is checked in the handler, so staff get a sentence and not a validation list.
    slide_ids: List[str] = Field(default_factory=list, max_length=200)
    # What the class does, in order. When given, `slide_ids` is not read.
    agenda: Optional[List[AgendaEntry]] = Field(default=None, max_length=100)
    # Staff who run this class from their own login (start, pause, speak, end), by user id.
    assistants: Optional[List[str]] = Field(default=None, max_length=50)
    # The class waits for one of them to start it (for a while), instead of beginning on the bell.
    wait_for_assistant: bool = False
    # Who leads: the AI teacher, or one of the assistants (who starts it, and calls the AI teacher when needed).
    lead: str = Field(default="ai", pattern=r"^(ai|person)$")
    # The class is given inside a meeting of this kind (Vacademy Meet); left out = on our own class screen.
    host: Optional[str] = Field(default=None, pattern=r"^bbb$")
    package_session_id: Optional[str] = Field(default=None, max_length=255)
    language: Optional[str] = Field(default=None, pattern=r"^(en|hi|bn|kn)$")
    face: bool = True
    # Keep the class to be watched again. Everyone who comes in is told.
    record: bool = True
    # The three below are left out by an admin app that does not know them (a page opened before they came, a phone
    # app not updated yet): then what was saved stays, and a class that never had a choice has none.
    # The learners' own cameras: open unless they turn it off, needed to come in, or left to them (off).
    camera: Optional[str] = Field(default=None, pattern=r"^(off|on|required)$")
    # Learners see the names of who is in the class (never a picture).
    show_names: Optional[bool] = None
    # Learners' questions answered in writing by the AI teacher: not at all, as drafts an assistant sends, or by herself.
    answers: Optional[str] = Field(default=None, pattern=r"^(off|draft|auto)$")
    # Seconds a question stays open, by kind (mcq, numeric, open, poll); missing = the usual time.
    quiz_seconds: Optional[Dict[str, int]] = None


def _agenda_view(db: Session, institute_id: str, setup: Dict[str, Any]) -> List[Dict[str, Any]]:
    """What the class does, in order, as the schedule screen shows it."""
    agenda = runner.agenda_of(setup)
    lesson_ids = [e["slide_id"] for e in agenda if e["kind"] == "lesson"]
    titles = lessons.slide_titles(db, lesson_ids)
    plans = plan_store.latest_plans_for_slides(db, lesson_ids, ready_only=True)
    for slide_id in ai_session.slide_ids(db, lesson_ids):
        plans.pop(slide_id, None)
    minutes = lessons.quick_minutes(db, [p.id for p in plans.values()])
    items = class_items.get_many(db, [e["item_id"] for e in agenda if e["kind"] != "lesson"], institute_id)
    out: List[Dict[str, Any]] = []
    for entry in agenda:
        if entry["kind"] == "lesson":
            plan = plans.get(entry["slide_id"])
            out.append({"kind": "lesson", "slide_id": entry["slide_id"], "title": titles.get(entry["slide_id"], ""),
                        "ready": plan is not None, "minutes": minutes.get(plan.id) if plan is not None else None})
        elif entry["item_id"] in items:
            out.append({"kind": entry["kind"], "item_id": entry["item_id"], "item": class_items.view(db, items[entry["item_id"]])})
    return out


def _setup_view(db: Session, institute_id: str, setup: Dict[str, Any]) -> Dict[str, Any]:
    options = setup.get("options") or {}
    out: Dict[str, Any] = {
        "live_session_id": setup["live_session_id"], "slide_ids": list(setup["slide_ids"]),
        "agenda": _agenda_view(db, institute_id, setup),
        "assistants": runner.assistants_of(setup), "wait_for_assistant": bool(options.get("wait_for_assistant")),
        "lead": "person" if runner.led_by_person(setup) else "ai", "host": runner.host_of(setup) or None,
        # As it was chosen: where a person teaches in a meeting nothing is recorded here, whatever this says.
        "record": options.get("record") is not False,
        "camera": runner.camera_of(setup), "show_names": runner.shows_names(setup), "answers": runner.answers_of(setup),
        "package_session_id": setup.get("package_session_id"), "language": setup.get("language"),
        "face": options.get("face", True) is not False, "quiz_seconds": options.get("quiz_seconds") or {},
        "ready": False, "lessons": [], "not_ready": list(setup["slide_ids"]), "estimate": None, "teacher": None,
        # True while the class is being given: what it teaches can no longer be changed.
        "locked": store.being_given(db, setup["live_session_id"]),
    }
    try:
        plan = runner.plan_class(db, institute_id=institute_id, live_session_id=setup["live_session_id"], setup=setup)
    except CannotGive:
        return out
    cfg = plan["config"]
    rate = _rate(db)
    credit = billing.preflight(db, institute_id, plan["minutes"])
    out.update({
        "ready": True, "language": plan["language"], "lessons": plan["lessons"],
        # Picked, but with no prepared lesson (edited or removed since): the class skips them.
        "not_ready": [s for s in setup["slide_ids"] if s not in cfg["slide_ids"]],
        "estimate": {"minutes": plan["minutes"], "credits": round(plan["minutes"] * rate, 2),
                     "credits_per_minute": rate, "balance": credit.get("balance"), "enough": bool(credit.get("ok"))},
        "teacher": {"name": cfg["teacher_name"], "avatar_file_id": cfg.get("teacher_avatar_file_id"),
                    "languages": plan["languages"], "face_available": plan["face_possible"],
                    "face": cfg.get("face") is not None},
    })
    return out


def _own_live_session(db: Session, caller: Caller, live_session_id: str) -> None:
    found = store.live_session_institute(db, live_session_id)
    if found is None or found[0] != caller.institute_id:
        raise HTTPException(status_code=404, detail="Live session not found in this institute")


@router.put("/setup/{live_session_id}", summary="Say what an AI class teaches (lessons, language, face)")
def save_setup(live_session_id: str, body: SetupRequest, caller: Caller = Depends(_staff),
               db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    if not (runner.meeting_enabled_for if body.host else runner.enabled_for)(db, caller.institute_id):
        raise _refuse(404, "off")
    _own_live_session(db, caller, live_session_id)
    if store.being_given(db, live_session_id):
        # Until it begins a class follows what is saved here; one that is being taught does not.
        raise _refuse(409, "started")
    if body.agenda is not None:
        asked = [{"kind": e.kind, "slide_id": (e.slide_id or "").strip(), "item_id": (e.item_id or "").strip()}
                 for e in body.agenda]
    else:
        asked = [{"kind": "lesson", "slide_id": (s or "").strip(), "item_id": ""} for s in body.slide_ids]
    agenda: List[Dict[str, Any]] = []
    seen: set = set()
    for e in asked:
        key = (e["kind"] == "lesson", e["slide_id"] if e["kind"] == "lesson" else e["item_id"])
        if not key[1] or key in seen:
            continue
        seen.add(key)
        agenda.append({"kind": "lesson", "slide_id": e["slide_id"]} if e["kind"] == "lesson"
                      else {"kind": e["kind"], "item_id": e["item_id"]})
    if not agenda and not (body.host and body.lead == "person"):
        raise HTTPException(status_code=422, detail=("Pick at least one lesson" if body.agenda is None else
                                                     "Say what the AI teacher does in this class: add at least one thing."))
    if len(agenda) > runner.MAX_AGENDA:
        raise HTTPException(status_code=422, detail=(f"An AI class can do at most {runner.MAX_AGENDA} things. "
                                                     "Remove some, or schedule another class for the rest."))
    lesson_ids = [e["slide_id"] for e in agenda if e["kind"] == "lesson"]
    if len(lesson_ids) > lessons.MAX_LESSONS:
        raise HTTPException(status_code=422, detail=(f"An AI class can teach at most {lessons.MAX_LESSONS} lessons. "
                                                     "Remove some, or schedule another class for the rest."))
    if body.package_session_id:
        pkg = svc.package_of_session(db, body.package_session_id)
        if not pkg or not package_belongs_to_institute(db, pkg[0], caller.institute_id):
            raise HTTPException(status_code=404, detail="Batch not found in this institute")
    for slide_id in lesson_ids:
        if class_items.is_item_slide(slide_id) or not slide_belongs_to_institute(db, slide_id, caller.institute_id):
            raise HTTPException(status_code=404, detail="Lesson not found in this institute")
    titles = lessons.slide_titles(db, lesson_ids)
    ready = {sid for sid, _ in lessons.ready_plans(db, lesson_ids)} - set(ai_session.slide_ids(db, lesson_ids))
    missing = [titles.get(s) or "Untitled" for s in lesson_ids if s not in ready]
    if missing:
        raise HTTPException(status_code=422, detail=("Not prepared for the AI tutor yet: " + ", ".join(missing[:5])
                                                     + ". Prepare the lesson in Tutor Mode first."))
    items = class_items.get_many(db, [e["item_id"] for e in agenda if e["kind"] != "lesson"], caller.institute_id)
    for e in agenda:
        if e["kind"] == "lesson":
            continue
        item = items.get(e["item_id"])
        if item is None or item["kind"] != e["kind"]:
            raise HTTPException(status_code=404, detail="That part of the class was not found in this institute")
        if not class_items.is_ready(item):
            what = item["title"] or ("The quiz" if item["kind"] == class_items.QUIZ else "The topic")
            state = class_items.state_of(item)[0]
            raise HTTPException(status_code=422, detail=(
                f"{what} is still being prepared. Wait for it to finish, then save." if state == class_items.PREPARING
                else f"{what} is not prepared yet. Prepare it, then save."))
        # Which preparation of it was picked: one prepared again later changes the class.
        e["rev"] = item["revision"]
    slide_ids = runner.agenda_slide_ids(db, caller.institute_id, agenda)
    if len(slide_ids) >= lessons.MAX_PARTS:
        raise HTTPException(status_code=422, detail="This class is too long for one sitting. Make a topic shorter, "
                                                    "or schedule another class for the rest.")
    assistants = [u.strip() for u in dict.fromkeys(body.assistants or []) if isinstance(u, str) and u.strip()]
    if len(assistants) > runner.MAX_ASSISTANTS:
        raise HTTPException(status_code=422, detail=f"A class can have at most {runner.MAX_ASSISTANTS} assistants.")
    options: Dict[str, Any] = {"face": bool(body.face), "agenda": agenda}
    if not body.record:
        options["record"] = False
    saved = store.get_setup(db, live_session_id) or {}
    options["camera"] = body.camera or runner.camera_of(saved)
    if runner.shows_names(saved) if body.show_names is None else body.show_names:
        options["show_names"] = True
    options["answers"] = body.answers or runner.answers_of(saved)
    if assistants:
        options["assistants"] = assistants
        if body.wait_for_assistant:
            options["wait_for_assistant"] = True
        if body.lead == "person":
            options["lead"] = "person"
    if body.host:
        # Whoever hosts the meeting runs the class: nobody has to be named for it.
        options["host"] = body.host
        if body.wait_for_assistant:
            options["wait_for_assistant"] = True
        if body.lead == "person":
            options["lead"] = "person"
    quiz_seconds = runner.clean_quiz_seconds(body.quiz_seconds)
    if quiz_seconds:
        options["quiz_seconds"] = quiz_seconds
    store.save_setup(db, live_session_id=live_session_id, institute_id=caller.institute_id, slide_ids=slide_ids,
                     package_session_id=body.package_session_id, language=body.language, options=options,
                     user_id=caller.user_id)
    db.flush()
    _plan_cache.clear()
    setup = store.get_setup(db, live_session_id)
    if setup is None or setup["institute_id"] != caller.institute_id:
        raise HTTPException(status_code=409, detail="This class could not be saved")
    return _setup_view(db, caller.institute_id, setup)


@router.get("/setup/{live_session_id}", summary="What an AI class teaches, and what it will cost")
def get_setup(live_session_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    _own_live_session(db, caller, live_session_id)
    setup = store.get_setup(db, live_session_id)
    if setup is None or setup["institute_id"] != caller.institute_id:
        raise HTTPException(status_code=404, detail="This live session has no AI class set up")
    on = runner.meeting_enabled_for if runner.host_of(setup) else runner.enabled_for
    return {**_setup_view(db, caller.institute_id, setup), "enabled": on(db, caller.institute_id)}


@router.delete("/setup/{live_session_id}", summary="Take the AI out of a class given in a meeting")
def drop_setup(live_session_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    """Only for a class inside a meeting, which goes on without it. (A class
    on our own class screen is nothing without its setup.)"""
    _own_live_session(db, caller, live_session_id)
    setup = store.get_setup(db, live_session_id)
    if setup is None or setup["institute_id"] != caller.institute_id or not runner.host_of(setup):
        return {"removed": False}
    if store.being_given(db, live_session_id):
        raise _refuse(409, "started")
    store.drop_setup(db, live_session_id, caller.institute_id)
    db.flush()
    _plan_cache.clear()
    return {"removed": True}


@router.get("/sessions/{live_session_id}/classes", summary="The dates of a live session that had their AI class, the latest first")
def held_classes(live_session_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    """A class in a meeting may repeat, and the AI may have been taken out of
    it since: this says which dates have a report all the same, and in which
    a learner wrote something private."""
    _own_live_session(db, caller, live_session_id)
    return {"classes": [{"schedule_id": c["schedule_id"], "state": c["state"], "at_ms": _ms(c["at"]), "private": c["private"]}
                        for c in store.held(db, live_session_id)]}


# ── a topic or a quiz written on the schedule screen ─────────────────────────

MATERIAL_MAX_UPLOAD_BYTES = 15 * 1024 * 1024


class ItemRequest(BaseModel):
    kind: str = Field(default="topic", pattern=r"^(topic|quiz)$")
    title: str = Field(default="", max_length=400)
    language: Optional[str] = Field(default=None, pattern=r"^(en|hi|bn|kn)$")
    # topic: {brief, minutes, audience, material}; quiz: {questions: [{stem, options, correct, answer, explanation}]}
    spec: Dict[str, Any] = Field(default_factory=dict)


class QuestionsRequest(BaseModel):
    topic: str = Field(..., min_length=1, max_length=2000)
    count: int = Field(default=5, ge=1, le=15)
    language: Optional[str] = Field(default=None, pattern=r"^(en|hi|bn|kn)$")


def _staff_on(caller: Caller, db: Session) -> None:
    if not runner.enabled_for(db, caller.institute_id):
        raise _refuse(404, "off")


def _item(db: Session, caller: Caller, item_id: str) -> Dict[str, Any]:
    item = class_items.get(db, item_id, caller.institute_id)
    if item is None:
        raise HTTPException(status_code=404, detail="Not found in this institute")
    return item


async def _prepare(caller: Caller, item_id: str, kind: str) -> None:
    """A quiz is prepared before the answer goes back (no model is asked);
    a topic takes a minute or two, in the background."""
    if kind == class_items.QUIZ:
        await class_items.prepare_quiz(item_id, caller.institute_id, caller.user_id)
    else:
        await class_items.launch(item_id, caller.institute_id, caller.user_id)


def _item_view(caller: Caller, item_id: str) -> Dict[str, Any]:
    with db_session() as db:
        return class_items.view(db, _item(db, caller, item_id))


@router.post("/items", summary="Write a topic or a quiz for an AI class, and prepare it")
async def create_item(body: ItemRequest, caller: Caller = Depends(_staff)) -> Dict[str, Any]:
    check_rate_limit(f"class-item:{caller.institute_id}:{caller.user_id}")

    def save() -> str:
        with db_session() as db:
            _staff_on(caller, db)
            try:
                item_id = class_items.create(db, institute_id=caller.institute_id, user_id=caller.user_id, kind=body.kind,
                                             title=body.title, language=body.language, spec=body.spec)
            except class_items.Refused as exc:
                raise HTTPException(status_code=422, detail=str(exc))
            db.commit()
            return item_id
    item_id = await asyncio.to_thread(save)
    await _prepare(caller, item_id, body.kind)
    return await asyncio.to_thread(_item_view, caller, item_id)


@router.get("/items/{item_id}", summary="A topic or quiz of an AI class, and how far its preparation is")
def get_item(item_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    return class_items.view(db, _item(db, caller, item_id))


@router.put("/items/{item_id}", summary="Change a topic or quiz of an AI class (it is prepared again)")
async def update_item(item_id: str, body: ItemRequest, caller: Caller = Depends(_staff)) -> Dict[str, Any]:
    check_rate_limit(f"class-item:{caller.institute_id}:{caller.user_id}")

    def save() -> Tuple[str, bool]:
        with db_session() as db:
            _staff_on(caller, db)
            item = _item(db, caller, item_id)
            try:
                changed = class_items.update(db, item, title=body.title, language=body.language or item["language"],
                                             spec=body.spec)
            except class_items.Refused as exc:
                raise HTTPException(status_code=422, detail=str(exc))
            db.commit()
            return item["kind"], changed or not class_items.is_ready(item)
    kind, again = await asyncio.to_thread(save)
    if again:
        await _prepare(caller, item_id, kind)
    return await asyncio.to_thread(_item_view, caller, item_id)


@router.post("/items/{item_id}/prepare", summary="Prepare a topic or quiz again (after it failed)")
async def prepare_item(item_id: str, caller: Caller = Depends(_staff)) -> Dict[str, Any]:
    check_rate_limit(f"class-item:{caller.institute_id}:{caller.user_id}")

    def look() -> Tuple[str, bool]:
        with db_session() as db:
            _staff_on(caller, db)
            item = _item(db, caller, item_id)
            return item["kind"], class_items.is_ready(item)
    kind, ready = await asyncio.to_thread(look)
    if not ready:
        await _prepare(caller, item_id, kind)
    return await asyncio.to_thread(_item_view, caller, item_id)


@router.post("/item-questions", summary="Draft quiz questions on a topic, for staff to look over (nothing is saved)")
async def draft_item_questions(body: QuestionsRequest, caller: Caller = Depends(_staff)) -> Dict[str, Any]:
    check_rate_limit(f"class-item-ai:{caller.institute_id}:{caller.user_id}")

    def on() -> None:
        with db_session() as db:
            _staff_on(caller, db)
    await asyncio.to_thread(on)
    try:
        questions = await class_items.draft_questions(topic=body.topic, count=body.count, language=body.language or "en",
                                                      institute_id=caller.institute_id, user_id=caller.user_id)
    except class_items.Refused as exc:
        raise HTTPException(status_code=422, detail=str(exc))
    except Exception:  # noqa: BLE001
        logger.warning("class item: questions could not be drafted", exc_info=True)
        raise HTTPException(status_code=502, detail="Questions could not be written right now. Please try again, or type them.")
    return {"questions": questions}


@router.post("/item-material", summary="Read a PDF or a YouTube video's captions into text, as notes for a topic")
async def read_item_material(file: Optional[UploadFile] = File(default=None), url: Optional[str] = Form(default=None),
                             caller: Caller = Depends(_staff)) -> Dict[str, Any]:
    """Multipart: `file` (a PDF with a text layer, up to 15 MB) or `url` (a
    YouTube link with captions). The text comes back for staff to read and
    trim; nothing is stored."""
    from ..services.tutor import studio
    check_rate_limit(f"class-item-ai:{caller.institute_id}:{caller.user_id}")

    def on() -> None:
        with db_session() as db:
            _staff_on(caller, db)
    await asyncio.to_thread(on)
    try:
        if file is not None:
            data = await file.read(MATERIAL_MAX_UPLOAD_BYTES + 1)
            if len(data) > MATERIAL_MAX_UPLOAD_BYTES:
                raise HTTPException(status_code=413, detail="That file is too big. Use a PDF under 15 MB, or paste the text.")
            if not data.startswith(b"%PDF"):
                raise HTTPException(status_code=415, detail="Only a PDF can be read here. For anything else, paste the text.")
            body = await studio.pdf_text(data)
            if len(body.strip()) < 200:
                raise HTTPException(status_code=422, detail="No text could be read from that PDF (a scan has none). Paste the text instead.")
        elif (url or "").strip():
            try:
                body = await studio.youtube_text((url or "").strip()[:500])
            except ValueError as exc:
                raise HTTPException(status_code=422, detail=str(exc)[:200] or "That link could not be read.")
            if len(body.strip()) < 200:
                raise HTTPException(status_code=422, detail="That video has no captions to read. Paste the text instead.")
        else:
            raise HTTPException(status_code=422, detail="Choose a PDF or paste a YouTube link.")
    except HTTPException:
        raise
    except Exception:  # noqa: BLE001
        logger.warning("class item: material could not be read", exc_info=True)
        raise HTTPException(status_code=502, detail="That could not be read right now. Please paste the text instead.")
    body = body.strip()
    return {"text": body[:class_items.MATERIAL_MAX_CHARS], "chars": len(body),
            "cut": len(body) > class_items.MATERIAL_MAX_CHARS}


# ── the class ────────────────────────────────────────────────────────────────

def _facts(db: Session, caller: Caller, schedule_id: str) -> store.ScheduleFacts:
    """The scheduled class, when this person may know about it."""
    facts = store.schedule_facts(db, schedule_id)
    if facts is None or facts.institute_id != caller.institute_id or not facts.is_ai_class:
        raise _refuse(404, "not_found")
    if not (runner.meeting_enabled_for if facts.is_hosted else runner.enabled_for)(db, facts.institute_id):
        raise _refuse(404, "off")
    if caller.hosted:
        if not facts.is_hosted:
            raise _refuse(404, "not_found")
        return facts
    if not caller.is_staff and not store.learner_may_attend(db, live_session_id=facts.live_session_id,
                                                           institute_id=facts.institute_id, user_id=caller.user_id):
        raise _refuse(403, "not_yours")
    return facts


def _planned(db: Session, facts: store.ScheduleFacts) -> Dict[str, Any]:
    """Teacher and length of a class not made yet, for the waiting screen."""
    hit = _plan_cache.get(facts.schedule_id)
    now = time.monotonic()
    if hit is not None and hit[0] > now:
        return hit[1]
    out: Dict[str, Any] = {"ready": False, "teacher_name": None, "teacher_avatar_file_id": None, "minutes": None,
                           "language": None}
    setup = store.get_setup(db, facts.live_session_id)
    if setup is not None:
        try:
            plan = runner.plan_class(db, institute_id=facts.institute_id, live_session_id=facts.live_session_id, setup=setup)
            cfg = plan["config"]
            out = {"ready": True, "teacher_name": cfg["teacher_name"], "minutes": plan["minutes"],
                   "teacher_avatar_file_id": cfg.get("teacher_avatar_file_id"), "language": plan["language"],
                   "recorded": bool(cfg.get("record")), "camera": cfg["camera"], "show_names": cfg["show_names"],
                   "host": cfg["host"] or None, "led": cfg["led"], "open": cfg["open"]}
        except CannotGive:
            pass
    if len(_plan_cache) > 2000:
        _plan_cache.clear()
    _plan_cache[facts.schedule_id] = (now + _PLAN_CACHE_SECONDS, out)
    return out


def _class_view(row: Dict[str, Any]) -> Dict[str, Any]:
    cfg = row["config"]
    return {"id": row["id"], "title": row["title"] or "", "teacher_name": cfg.get("teacher_name"),
            "teacher_avatar_file_id": cfg.get("teacher_avatar_file_id"), "language": row["language"],
            "starts_at_ms": _ms(row["starts_at"]), "minutes": cfg.get("est_minutes"),
            # Said at the door, and shown all through the class.
            "recorded": recording.wanted(cfg),
            # Whether their camera is asked for, and whether their name is shown to the others.
            "camera": cfg.get("camera") or "off", "show_names": bool(cfg.get("show_names")),
            # Given inside a meeting; whether a person leads it; whether nothing was prepared for it.
            "host": cfg.get("host") or None, "led": bool(cfg.get("led")), "open": bool(cfg.get("open"))}


def _status(db: Session, facts: store.ScheduleFacts) -> Dict[str, Any]:
    row = store.class_by_schedule(db, facts.schedule_id)
    if row is not None and runner.still_to_come(facts, row):
        row = None                         # it was put off: the one given then is not made yet
    opens, closes = runner.doors(facts)
    now = runner.db_now(db)
    out: Dict[str, Any] = {
        "schedule_id": facts.schedule_id, "title": facts.title, "starts_at_ms": _ms(facts.starts_at),
        "opens_at_ms": _ms(opens), "closes_at_ms": _ms(closes), "server_ms": _ms(now), "reason": None,
        # Whether any of it was taught: a class called off in the middle still has its report.
        "given": row is not None and row["started_at"] is not None,
    }
    if facts.cancelled:
        state = "cancelled"
    elif row is not None and row["status"] != store.ENDED:
        state = "live" if row["status"] == store.LIVE else "open"
    elif row is not None and not store.may_reopen(row):
        state = "ended"
    else:
        state = runner.lets_in(facts, now)
        if state == "closed":
            state = "ended" if row is not None else "missed"
    # A class called off in the middle has an ending of its own, like any class that was taught.
    if row is not None and (row["status"] != store.ENDED or state == "ended"
                            or (state == "cancelled" and row["started_at"] is not None)):
        view = _class_view(row)
        out.update({"teacher_name": view["teacher_name"], "teacher_avatar_file_id": view["teacher_avatar_file_id"],
                    "minutes": view["minutes"], "language": view["language"], "class_id": row["id"],
                    "end_reason": row["end_reason"], "recorded": view["recorded"], "camera": view["camera"], "show_names": view["show_names"],
                    "host": view["host"], "led": view["led"], "open": view["open"],
                    # It can be watched again.
                    "replay": row["status"] == store.ENDED and store.has_timeline(db, row["id"])})
    elif state in ("open", "not_open"):
        planned = _planned(db, facts)
        out.update({k: planned.get(k) for k in ("teacher_name", "teacher_avatar_file_id", "minutes", "language", "recorded", "camera", "show_names", "host", "led", "open")})
        if not planned["ready"]:
            state, out["reason"] = "unavailable", "no_lesson"
    out["state"] = state
    out["can_join"] = state in ("open", "live")
    return out


async def _relay_ready() -> None:
    """Whoever asks about a class will soon come in: the relay's credentials are fetched ahead of them."""
    relay.warm()


@router.get("/classes/{schedule_id}/status", summary="Where a scheduled AI class stands (not open, open, live, over)",
            dependencies=[Depends(_relay_ready)])
def class_status(schedule_id: str, caller: Caller = Depends(_caller), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    facts = _facts(db, caller, schedule_id)
    return {**_status(db, facts), "role": "staff" if caller.is_staff else "learner"}


def _enter(caller: Caller, schedule_id: str) -> Dict[str, Any]:
    """Everything coming in needs from the database, in one short session
    that is finished before the class is started."""
    with db_session() as db:
        facts = _facts(db, caller, schedule_id)
        if facts.cancelled:
            raise _refuse(410, "cancelled")
        try:
            row = runner.class_for_entry(db, facts)
        except CannotGive as exc:
            if exc.reason == "not_open":
                raise _refuse(409, "not_open", opens_at_ms=_ms(exc.details.get("opens_at")), server_ms=_ms(runner.db_now(db)))
            if exc.reason in ("closed", "ended"):
                raise _refuse(410, exc.reason)
            if exc.reason == "credits":
                logger.warning("AI class %s cannot start: institute %s is short of credits", schedule_id, facts.institute_id)
                if caller.is_staff:
                    raise HTTPException(status_code=402, detail={
                        "reason": "credits", "credits": exc.details.get("credits"), "balance": exc.details.get("balance"),
                        "message": "Not enough credits to give this class. Add credits and open the class again."})
                raise _refuse(409, "credits")
            raise _refuse(409, "no_lesson")
        if any(caller.hide):
            store.hide_names(db, row["id"], from_class=caller.hide[0], from_staff=caller.hide[1])
        name = "" if caller.is_staff else store.person_name(db, caller.user_id)
        name = (name or (caller.full_name or "").strip() or ("Teacher" if caller.is_staff else "Learner"))[:120]
        assistant = _runs_class(caller, row["config"])
        identity = store.seat_for(db, class_id=row["id"], user_id=caller.user_id, name=name, staff=caller.is_staff,
                                  assistant=assistant)
        now = runner.db_now(db)
        return {"row": row, "identity": identity, "name": name, "server_ms": _ms(now), "assistant": assistant,
                "pass_seconds": runner.pass_seconds(row, now, runner.doors(facts)[1])}


def _runs_class(caller: Caller, config: Dict[str, Any]) -> bool:
    """Staff who run this class with the AI teacher: the ones assigned to
    it; when nobody is, any member of staff who comes in. In a meeting it is
    whoever hosts the meeting."""
    if not caller.is_staff:
        return False
    if config.get("host"):
        return True
    assistants = config.get("assistants")
    assigned = [a for a in assistants if isinstance(a, str) and a] if isinstance(assistants, list) else []
    return not assigned or caller.user_id in assigned


def _platform_secret() -> bytes:
    secret = get_settings().jwt_secret_key
    if len(secret) % 4:
        secret += "=" * (4 - len(secret) % 4)
    return base64.b64decode(secret)


class AssistJoinRequest(BaseModel):
    ticket: str = Field(..., min_length=10, max_length=2000)
    # A name the browser made for itself (in a meeting). See `_hosted_caller`.
    device: Optional[str] = Field(default=None, max_length=80)


@router.post("/classes/{schedule_id}/assist-ticket",
             summary="A link for a member of staff to run this AI class with the AI teacher (start, pause, speak)")
def assist_ticket(schedule_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    facts = _facts(db, caller, schedule_id)
    if facts.cancelled:
        raise _refuse(410, "cancelled")
    setup = store.get_setup(db, facts.live_session_id) or {}
    if not _runs_class(caller, {"assistants": runner.assistants_of(setup), "host": runner.host_of(setup)}):
        # Once it is over there is nothing left to run: what was kept of it is for any of the staff, like its report.
        row = store.class_by_schedule(db, schedule_id)
        if row is None or row["status"] != store.ENDED or not store.has_timeline(db, row["id"]):
            raise _refuse(403, "not_assigned")
    ticket = tokens.assist_ticket(_platform_secret(), schedule_id=schedule_id, institute_id=caller.institute_id,
                                  user_id=caller.user_id, name=(caller.full_name or "").strip())
    # The ticket goes after the "#": a browser never sends that part to a server.
    return {"ticket": ticket, "expires_in": tokens.ASSIST_TICKET_TTL_SECONDS,
            "path": f"/ai-class-assist?c={schedule_id}#t={ticket}"}


def _ticket_caller(ticket: str) -> Tuple[Caller, str]:
    """A member of staff with a ticket: from the admin app, or from the meeting they host."""
    got = tokens.read_assist_ticket(_platform_secret(), ticket)
    if got is None:
        caller, schedule_id = _hosted_caller(ticket)
        if not caller.is_staff:
            raise _refuse(401, "bad_ticket")
        return caller, schedule_id
    return Caller(got["institute_id"], got["user_id"], [], got["name"] or None, staff=True), got["schedule_id"]


def _hosted_caller(ticket: str, device: Optional[str] = None) -> Tuple[Caller, str]:
    """Anyone in a meeting, with the ticket the meeting's service gave them.
    Whoever comes into an open meeting only says who they are (a classmate's
    email or phone number will do): their seat, and all that is private in
    it, goes with the browser they came with."""
    settings = get_settings()
    got = tokens.read_hosted_ticket((settings.internal_service_token, *accepted_extras(settings)), ticket)
    if got is None:
        raise _refuse(401, "bad_ticket")
    staff, user_id = got["role"] == "staff", got["user_id"]
    if got["guest"]:
        staff, user_id = False, "guest:" + hashlib.sha256(f"{user_id}|{device or ''}".encode()).hexdigest()[:40]
    return Caller(got["institute_id"], user_id, [], got["name"] or None, staff=staff, hosted=True,
                  hide=("class" in got["hide"], "staff" in got["hide"])), got["schedule_id"]


@router.post("/assist/status", summary="Where an AI class stands, asked with a ticket",
             dependencies=[Depends(_relay_ready)])
def assist_status(body: AssistJoinRequest, db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    caller, schedule_id = _ticket_caller(body.ticket)
    return {**_status(db, _facts(db, caller, schedule_id)), "role": "assistant"}


@router.post("/assist/join", summary="Come into an AI class with a ticket, to run it with the AI teacher")
async def assist_join(body: AssistJoinRequest) -> Dict[str, Any]:
    caller, schedule_id = _ticket_caller(body.ticket)
    return await join_class(schedule_id, caller)


# ── a class inside a meeting (Vacademy Meet) ─────────────────────────────────
#
# The class screen opens inside the meeting, where nobody is signed in to the learner app: everyone comes with
# the ticket the meeting gave them. Staff use the `/assist/...` calls with theirs for what only they may do.

@router.post("/hosted/status", summary="Where the AI class of a meeting stands, asked with the meeting's ticket",
             dependencies=[Depends(_relay_ready)])
def hosted_status(body: AssistJoinRequest, db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    caller, schedule_id = _hosted_caller(body.ticket, body.device)
    return {**_status(db, _facts(db, caller, schedule_id)), "role": "assistant" if caller.is_staff else "learner"}


@router.post("/hosted/join", summary="Come into the AI class of a meeting, with the meeting's ticket")
async def hosted_join(body: AssistJoinRequest) -> Dict[str, Any]:
    caller, schedule_id = _hosted_caller(body.ticket, body.device)
    return await join_class(schedule_id, caller)


@router.post("/hosted/speech-to-text", summary="Turn a learner's short recording into text, asked with the meeting's ticket")
async def hosted_speech_to_text(ticket: str = Form(..., min_length=10, max_length=2000),
                                device: Optional[str] = Form(default=None, max_length=80),
                                file: UploadFile = File(...)) -> Dict[str, Any]:
    caller, schedule_id = _hosted_caller(ticket, device)
    return await class_speech_to_text(schedule_id, file, caller)


@router.post("/hosted/my-report", summary="My own result in the AI class of a meeting")
def hosted_my_report(body: AssistJoinRequest, db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    caller, schedule_id = _hosted_caller(body.ticket, body.device)
    return my_report(schedule_id, caller, db)


@router.post("/hosted/replay", summary="The AI class of a meeting, once it is over, to be watched again")
async def hosted_replay(body: AssistJoinRequest, request: Request) -> Response:
    caller, schedule_id = _hosted_caller(body.ticket, body.device)
    return await _replay_answer(caller, schedule_id, request)


@router.post("/classes/{schedule_id}/join", summary="Come into an AI class: a pass to the class room")
async def join_class(schedule_id: str, caller: Caller = Depends(_caller)) -> Dict[str, Any]:
    server = tokens.room_server()
    if server is None:
        raise _refuse(404, "off")
    got = await asyncio.to_thread(_enter, caller, schedule_id)
    row, identity = got["row"], got["identity"]
    # Whichever server has the class gives it; if none has, this one takes it.
    _, ice = await asyncio.gather(runner.ensure_running(row["id"]), relay.ice_servers())
    face = row["config"].get("face")
    # An assistant's pass may carry a microphone and a camera; nobody else's can. In a meeting nobody's does:
    # there they speak and show themselves in the meeting.
    make_pass = tokens.assistant_token if got["assistant"] and not row["config"].get("host") else tokens.learner_token
    return {
        "state": "live" if row["status"] == store.LIVE else "open",
        "room": {"url": server.url, "token": make_pass(server, row["room_name"], identity,
                                                       ttl_seconds=got["pass_seconds"]),
                 # A way round a network that blocks live sound (a device uses it only when it must).
                 **({"ice_servers": ice} if ice else {})},
        "identity": identity, "name": got["name"],
        "role": "assistant" if got["assistant"] else ("staff" if caller.is_staff else "learner"),
        "class": _class_view(row),
        "face": ({"provider": "spatius", "app_id": spatius_service.app_id(), "avatar_id": face.get("avatar_id")}
                 if isinstance(face, dict) and face.get("avatar_id") and spatius_service.available() else None),
        # Class events come only from the teacher's seat; a device answers only to it.
        "teacher_identity": tokens.TEACHER_IDENTITY, "avatar_identity": tokens.AVATAR_IDENTITY,
        "topic": tokens.CLASS_TOPIC, "big_topic": tokens.CLASS_TOPIC + ".big",
        "server_ms": got["server_ms"],
    }


def _member_class(caller: Caller, schedule_id: str, *, open_only: bool) -> Dict[str, Any]:
    with db_session() as db:
        row = store.class_by_schedule(db, schedule_id)
        if row is None or row["institute_id"] != caller.institute_id or not store.is_member(db, row["id"], caller.user_id):
            raise _refuse(404, "not_found")
        if open_only and row["status"] == store.ENDED:
            raise _refuse(410, "ended")
        return row


def _stt_admit(class_id: str, user_id: str, *, most: Optional[int] = None, a_minute: Optional[int] = None) -> None:
    """Count this recording against the learner's allowance for the class
    and the class's for this minute. Raises 429 when either is used up.
    `most`, `a_minute`: other limits than a learner's."""
    now = _now()
    hits = [t for t in _stt_class.get(class_id, ()) if now - t < 60.0]
    if len(hits) >= (a_minute or STT_CLIPS_PER_CLASS_MINUTE):
        _stt_class[class_id] = hits
        raise _refuse(429, "voice_busy")
    used = _stt_used.get((class_id, user_id), 0)
    if used >= (most or STT_CLIPS_PER_LEARNER):
        raise _refuse(429, "voice_limit")
    if len(_stt_used) > 20000:             # classes long over
        _stt_used.clear()
    if len(_stt_class) > 2000:
        _stt_class.clear()
    _stt_used[(class_id, user_id)] = used + 1
    hits.append(now)
    _stt_class[class_id] = hits


def _stt_give_back(class_id: str, user_id: str) -> None:
    """A recording that was never read (its turn did not come) does not count."""
    used = _stt_used.get((class_id, user_id), 0)
    if used > 0:
        _stt_used[(class_id, user_id)] = used - 1


async def _stt_turn() -> bool:
    """Wait for one of the few places at the decoder. False = none came free
    in time. Whoever gets True must give the place back (`_stt_done`)."""
    global _stt_busy
    give_up = time.monotonic() + STT_WAIT_SECONDS
    while _stt_busy >= STT_AT_ONCE:
        if time.monotonic() >= give_up:
            return False
        await asyncio.sleep(0.05)
    _stt_busy += 1
    return True


def _stt_done() -> None:
    global _stt_busy
    _stt_busy = max(_stt_busy - 1, 0)


@router.post("/classes/{schedule_id}/speech-to-text", summary="Turn a learner's short recording into text (their answer or doubt)")
async def class_speech_to_text(schedule_id: str, file: UploadFile = File(...), caller: Caller = Depends(_caller)) -> Dict[str, Any]:
    """Multipart `file` (webm/opus, ogg, mp4/aac, mp3 or wav; up to 30 s).
    Only for someone with a seat in a class that is being given. The text
    comes back to the device, which sends it to the class as its answer;
    classmates never hear the recording. 429 with reason `voice_busy` or
    `voice_limit` = please type instead."""
    row = await asyncio.to_thread(_member_class, caller, schedule_id, open_only=True)
    if row["status"] != store.LIVE:
        raise _refuse(409, "not_started")              # the lobby: nothing has been asked yet
    check_rate_limit(f"class-stt:{row['id']}:{caller.user_id}")
    transcript, spoken = await _read_clip(row, caller, file, count_as=row["id"])
    if not transcript:
        raise HTTPException(status_code=422, detail="No speech was heard. Please try again.")
    return {"transcript": transcript[:1000], "language": spoken}


@router.post("/assist/listen", summary="Turn what an assistant is saying to the class into text (for suggestions while they teach)")
async def assist_listen(ticket: str = Form(..., min_length=10, max_length=2000), file: UploadFile = File(...)) -> Dict[str, Any]:
    """Multipart `ticket` and `file` (a clip of the assistant's own
    microphone, up to 30 s). Only for staff who run this class, while it is
    being given. The text goes back to their app and is not kept here.
    An empty transcript = no words in this clip."""
    caller, schedule_id = _ticket_caller(ticket)
    row = await asyncio.to_thread(_member_class, caller, schedule_id, open_only=True)
    if not _runs_class(caller, row["config"]):
        raise _refuse(403, "not_assigned")
    if row["status"] != store.LIVE:
        raise _refuse(409, "not_started")
    transcript, spoken = await _read_clip(row, caller, file, count_as=f"listen:{row['id']}",
                                                 most=LISTEN_CLIPS_PER_PERSON, a_minute=LISTEN_CLIPS_A_MINUTE)
    return {"transcript": transcript[:1000], "language": spoken}


async def _read_clip(row: Dict[str, Any], caller: Caller, file: UploadFile, *, count_as: str, most: Optional[int] = None,
                     a_minute: Optional[int] = None) -> Tuple[str, str]:
    """A recording as (its text, its language), counted against `count_as`. Everything that can go wrong comes out as an HTTP error."""
    content_type = base_mime(file.content_type)
    if not stt.is_accepted_audio_type(content_type):
        raise HTTPException(status_code=415, detail="This recording format is not supported. Please record again.")
    audio = await file.read(STT_MAX_UPLOAD_BYTES + 1)
    if not audio:
        raise HTTPException(status_code=400, detail="The recording is empty.")
    if len(audio) > STT_MAX_UPLOAD_BYTES:
        raise HTTPException(status_code=413, detail="The recording is too long. Keep it under 30 seconds.")
    language = tutor_langs.locale(row["language"])

    def _used(seconds: Optional[float], characters: int) -> None:
        billing.record_voice(kind="stt", class_id=row["id"], institute_id=row["institute_id"], language=language,
                             characters=characters, seconds=seconds, user_id=caller.user_id)
    _stt_admit(count_as, caller.user_id, most=most, a_minute=a_minute)
    if not await _stt_turn():
        _stt_give_back(count_as, caller.user_id)
        raise _refuse(429, "voice_busy")
    try:
        result = await stt.transcribe_audio(audio, content_type, language=stt.normalize_language(language),
                                            max_seconds=STT_MAX_SECONDS, min_speech_wav_bytes=stt.MIN_SPEECH_WAV_BYTES,
                                            require_decoded=True, stt=SarvamService())
    except stt.UnsupportedLanguageError:
        raise HTTPException(status_code=422, detail="Voice answers are not available in this class's language.")
    except stt.UndecodableAudioError:
        raise HTTPException(status_code=415, detail="The recording could not be read. Please record again.")
    except stt.SpeechTooLongError:
        raise HTTPException(status_code=413, detail="The recording is too long. Keep it under 30 seconds.")
    except SarvamSTTError as exc:
        logger.warning("class stt provider error: status=%s %dB %s", exc.status, len(audio), content_type)
        if exc.completed_seconds > 0:
            await asyncio.to_thread(_used, exc.completed_seconds, 0)
        raise HTTPException(status_code=502, detail="Voice is not available right now. Please type your answer.")
    except HTTPException:
        raise
    except Exception as exc:  # noqa: BLE001
        logger.error("class stt failed: %s (%dB %s)", type(exc).__name__, len(audio), content_type)
        raise HTTPException(status_code=500, detail="Could not process the recording.")
    finally:
        _stt_done()
    transcript = (result.transcript or "").strip()
    if result.provider_called:
        await asyncio.to_thread(_used, result.duration_seconds, len(transcript))
    return transcript, result.language or language


@router.get("/classes/{schedule_id}/my-report", summary="My own result in an AI class")
def my_report(schedule_id: str, caller: Caller = Depends(_caller), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    row = store.class_by_schedule(db, schedule_id)
    if row is None or row["institute_id"] != caller.institute_id:
        raise _refuse(404, "not_found")
    mine = store.my_result(db, row["id"], caller.user_id)
    if mine is None:
        raise _refuse(404, "not_found")
    summary = row["summary"] if isinstance(row["summary"], dict) else {}
    return {"state": "ended" if row["status"] == store.ENDED else "live", "class": _class_view(row),
            "ended_at_ms": _ms(row["ended_at"]), "end_reason": row["end_reason"], "name": mine["name"],
            "given": row["started_at"] is not None,
            "result": mine["result"], "podium": summary.get("podium") or [], "questions": summary.get("questions"),
            # What they asked, and what became of it.
            "asked": asked_by(store.questions(row) if row["status"] == store.ENDED else [], mine["identity"])}


@router.get("/classes/{schedule_id}/report", summary="An AI class as it went: who came, every question, the doubts (staff)")
def class_report(schedule_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    return _report(db, caller, schedule_id)


@router.post("/assist/report", summary="An AI class as it went, asked with a ticket by the staff who ran it")
def assist_report(body: AssistJoinRequest, db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    caller, schedule_id = _ticket_caller(body.ticket)
    return _report(db, caller, schedule_id)


def _replay(caller: Caller, schedule_id: str) -> Tuple[Dict[str, Any], List[Dict[str, Any]]]:
    with db_session() as db:
        facts = _facts(db, caller, schedule_id)
        row = store.class_by_schedule(db, schedule_id)
        if row is None:
            raise _refuse(404, "not_found")
        if row["status"] != store.ENDED:
            raise _refuse(409, "not_over")
        body = {**recording.playback(db, row), "class": {**_class_view(row), "title": facts.title or row["title"] or ""}}
        return body, [f for f in store.recordings(db, row["id"]) if f["status"] == "RECORDING"]


async def _replay_answer(caller: Caller, schedule_id: str, request: Request) -> Response:
    """Whoever could be in the class may watch it again, whether they were there or not."""
    body, making = await asyncio.to_thread(_replay, caller, schedule_id)
    server = tokens.room_server()
    if making and server is not None:
        await recording.settle_pictures(making, server)
        body, _ = await asyncio.to_thread(_replay, caller, schedule_id)
    # A long class is a few megabytes of text, which packs very well.
    raw = await asyncio.to_thread(lambda: json.dumps(body, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))
    headers = {"Cache-Control": "private, no-store", "Vary": "Accept-Encoding"}
    if "gzip" in (request.headers.get("accept-encoding") or ""):
        raw, headers["Content-Encoding"] = await asyncio.to_thread(gzip.compress, raw, 5), "gzip"
    return Response(content=raw, media_type="application/json", headers=headers)


@router.get("/classes/{schedule_id}/replay", summary="An AI class that is over, to be watched again")
async def class_replay(schedule_id: str, request: Request, caller: Caller = Depends(_caller)) -> Response:
    return await _replay_answer(caller, schedule_id, request)


@router.post("/assist/replay", summary="An AI class that is over, asked with a ticket by the staff who ran it")
async def assist_replay(body: AssistJoinRequest, request: Request) -> Response:
    caller, schedule_id = _ticket_caller(body.ticket)
    return await _replay_answer(caller, schedule_id, request)


def _may_read_private(db: Session, caller: Caller, row: Dict[str, Any], staff: List[Dict[str, Any]]) -> bool:
    """What a learner who may be in trouble wrote is for the people who run
    the class: its assistants, whoever set it up, and the institute's admins."""
    if normalize_roles(caller.roles) & {"ADMIN", "ADMIN_NON_ROOT", "SUPER_ADMIN"} or caller.user_id in (
            row["config"].get("assistants") or []) or any(s["assistant"] and s["user_id"] == caller.user_id for s in staff):
        return True
    return (store.get_setup(db, row["live_session_id"]) or {}).get("created_by_user_id") == caller.user_id


def _named(learners: List[Dict[str, Any]], doubts: List[Dict[str, Any]], podium: List[Dict[str, Any]], *,
           hide: bool) -> Tuple[List[Dict[str, Any]], List[Dict[str, Any]]]:
    """A class that did not show learners' names knew them as "Learner 3".
    `hide` = the reader is not to have the names either; else they are put
    back everywhere (`learners` is changed in place)."""
    names: Dict[str, str] = {}
    for learner in learners:
        label = str((learner.get("result") or {}).get("label") or "")
        if hide:
            learner["name"] = label or "Learner"
        elif label:
            names[label] = learner["name"]
    return ([{**d, "by_name": names.get(d.get("by_name") or "", d.get("by_name"))} for d in doubts],
            [{**p, "name": names.get(p.get("name") or "", p.get("name"))} for p in podium])


def _report(db: Session, caller: Caller, schedule_id: str) -> Dict[str, Any]:
    facts = store.schedule_facts(db, schedule_id)
    if facts is None or facts.institute_id != caller.institute_id:
        raise _refuse(404, "not_found")
    row = store.class_by_schedule(db, schedule_id)
    if row is None:
        return {"state": "not_given", "title": facts.title, "starts_at_ms": _ms(facts.starts_at)}
    summary = dict(row["summary"]) if isinstance(row["summary"], dict) else {}
    people = store.staff_report(db, row["id"])
    asked = store.questions(row)
    # The questions are in the report once the class is over. A private message does not wait for that: whoever
    # set the class up is told of it, and may not be among the assistants, who alone can come in and read it.
    every, private = asked if row["status"] == store.ENDED else [], [d for d in asked if d.get("care")]
    n_private = len(private)
    if private and not _may_read_private(db, caller, row, people["staff"]):
        private = []
    if row["config"].get("host"):
        # The meeting was put off after its class had begun: what a learner in trouble wrote then is still to be found,
        # also once the AI was taken out of the meeting. Each class has its own people who may read it.
        for before in store.set_aside_before(db, row["live_session_id"], schedule_id):
            told = store.private_messages(before)
            n_private += len(told)
            if told and _may_read_private(db, caller, before, store.staff_report(db, before["id"])["staff"]):
                private += told
    # Seat ids are of no use to a reader: a doubt is shown with the first name it was asked under.
    doubts = [{k: v for k, v in d.items() if k not in ("by", "same", "others")}
              for d in every if not d.get("care") and not d.get("chat")]
    podium = summary.get("podium") or []
    if any(store.hides(row["config"].get("hide"))):
        doubts, podium = _named(people["learners"], doubts, podium, hide=caller.hosted and store.hides(row["config"]["hide"])[1])
    return {
        "state": "ended" if row["status"] == store.ENDED else ("live" if row["status"] == store.LIVE else "open"),
        "class": _class_view(row), "started_at_ms": _ms(row["started_at"]), "ended_at_ms": _ms(row["ended_at"]),
        "end_reason": row["end_reason"], "minutes_charged": int(row["minutes_charged"] or 0),
        "completed": summary.get("completed"), "progress": summary.get("progress"), "questions": summary.get("questions"),
        # It can be watched again (not once the AI was taken out of the meeting).
        "recorded": facts.is_ai_class and row["status"] == store.ENDED and store.has_timeline(db, row["id"]),
        "podium": podium, "doubts": doubts,
        # From a learner who may be in trouble: everyone on the staff sees that there is one, and who may read it, reads it.
        "private": {"n": n_private, "items": [
            {"id": d.get("id"), "text": d.get("text") or "", "by_name": d.get("full_name") or d.get("by_name") or "", "answer": d.get("answer") or None,
             "answer_name": d.get("answer_name") or None, "care_by": d.get("care_by") or None} for d in private] or None},
        # Greetings, thanks and the like: only how many.
        "chat": sum(1 for d in every if d.get("chat") and not d.get("care")),
        # Not known of a class given before these were kept.
        "topics": summary.get("topics"), "live_ms": summary.get("live_ms"),
        **people,
    }


__all__ = ["router"]
