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
import logging
import time
from typing import Any, Dict, List, Optional, Tuple

from fastapi import APIRouter, Depends, File, Header, HTTPException, Query, Request, UploadFile, status
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from ..config import Settings, get_settings
from ..core.chat_auth import check_rate_limit
from ..core.security import get_pinned_principal
from ..db import db_dependency, db_session
from ..services import speech_to_text as stt
from ..services import spatius_service
from ..services.audio_utils import base_mime
from ..services.sarvam_service import SarvamService, SarvamSTTError
from ..services.tutor import ai_session, plan_store
from ..services.tutor import languages as tutor_langs
from ..services.tutor.group import billing, lessons, runner, store, tokens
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
    "no_lesson": "This class has no prepared lesson yet. Please tell your teacher.",
    "credits": "This class cannot start right now. Please tell your teacher.",
    "started": "This class has already begun, so its lessons can no longer be changed.",
    "not_started": "Voice opens when the class begins.",
    "voice_limit": "You have used all your voice answers for this class. Please type instead.",
    "voice_busy": "Voice is busy right now. Please type your answer.",
}


def _refuse(code: int, reason: str, **more: Any) -> HTTPException:
    return HTTPException(status_code=code, detail={"reason": reason, "message": _SENTENCES.get(reason, reason), **more})


class Caller:
    def __init__(self, institute_id: str, user_id: str, roles: List[str], full_name: Optional[str]):
        self.institute_id, self.user_id, self.roles, self.full_name = institute_id, user_id, roles, full_name

    @property
    def is_staff(self) -> bool:
        return is_staff(self.roles)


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
        out.update({"credits_per_minute": rate, "credits_per_hour": rate * 60, "max_lessons": lessons.MAX_LESSONS,
                    "languages": list(tutor_langs.SUPPORTED_LANGS)})
    return out


def _teacher_view(db: Session, *, package_id: str, institute_id: str) -> Dict[str, Any]:
    s = resolve_settings(db, package_id=package_id, institute_id=institute_id)
    return {"name": s.teacher_name, "avatar_file_id": s.teacher_avatar_file_id, "languages": s.language_pair,
            "face_available": bool(s.avatar_provider == "spatius" and s.avatar_id and spatius_service.available())}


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
    for ch in outline:
        for s in ch["slides"]:
            plan = plans.get(s["slide_id"]) if s.get("teachable") else None
            s["teachable"] = plan is not None
            s["minutes"] = minutes.get(plan.id) if plan is not None else None
            s["language"] = plan.language if plan is not None else None
    return {"package_session_id": package_session_id, "course_name": pkg[1], "chapters": outline,
            "teacher": _teacher_view(db, package_id=pkg[0], institute_id=caller.institute_id),
            "credits_per_minute": _rate(db), "max_lessons": lessons.MAX_LESSONS}


class SetupRequest(BaseModel):
    # How many is checked in the handler, so staff get a sentence and not a validation list.
    slide_ids: List[str] = Field(..., max_length=200)
    package_session_id: Optional[str] = Field(default=None, max_length=255)
    language: Optional[str] = Field(default=None, pattern=r"^(en|hi|bn|kn)$")
    face: bool = True
    # Seconds a question stays open, by kind (mcq, numeric, open, poll); missing = the usual time.
    quiz_seconds: Optional[Dict[str, int]] = None


def _setup_view(db: Session, institute_id: str, setup: Dict[str, Any]) -> Dict[str, Any]:
    options = setup.get("options") or {}
    out: Dict[str, Any] = {
        "live_session_id": setup["live_session_id"], "slide_ids": list(setup["slide_ids"]),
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
    if not runner.enabled_for(db, caller.institute_id):
        raise _refuse(404, "off")
    _own_live_session(db, caller, live_session_id)
    if store.being_given(db, live_session_id):
        # Until it begins a class follows what is saved here; one that is being taught does not.
        raise _refuse(409, "started")
    slide_ids = [s.strip() for s in dict.fromkeys(body.slide_ids) if s and s.strip()]
    if not slide_ids:
        raise HTTPException(status_code=422, detail="Pick at least one lesson")
    if len(slide_ids) > lessons.MAX_LESSONS:
        raise HTTPException(status_code=422, detail=(f"An AI class can teach at most {lessons.MAX_LESSONS} lessons. "
                                                     "Remove some, or schedule another class for the rest."))
    if body.package_session_id:
        pkg = svc.package_of_session(db, body.package_session_id)
        if not pkg or not package_belongs_to_institute(db, pkg[0], caller.institute_id):
            raise HTTPException(status_code=404, detail="Batch not found in this institute")
    for slide_id in slide_ids:
        if not slide_belongs_to_institute(db, slide_id, caller.institute_id):
            raise HTTPException(status_code=404, detail="Lesson not found in this institute")
    titles = lessons.slide_titles(db, slide_ids)
    ready = {sid for sid, _ in lessons.ready_plans(db, slide_ids)} - set(ai_session.slide_ids(db, slide_ids))
    missing = [titles.get(s) or "Untitled" for s in slide_ids if s not in ready]
    if missing:
        raise HTTPException(status_code=422, detail=("Not prepared for the AI tutor yet: " + ", ".join(missing[:5])
                                                     + ". Prepare the lesson in Tutor Mode first."))
    options: Dict[str, Any] = {"face": bool(body.face)}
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
    return {**_setup_view(db, caller.institute_id, setup), "enabled": runner.enabled_for(db, caller.institute_id)}


# ── the class ────────────────────────────────────────────────────────────────

def _facts(db: Session, caller: Caller, schedule_id: str) -> store.ScheduleFacts:
    """The scheduled class, when this person may know about it."""
    facts = store.schedule_facts(db, schedule_id)
    if facts is None or facts.institute_id != caller.institute_id or not facts.is_ai_class:
        raise _refuse(404, "not_found")
    if not runner.enabled_for(db, facts.institute_id):
        raise _refuse(404, "off")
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
                   "teacher_avatar_file_id": cfg.get("teacher_avatar_file_id"), "language": plan["language"]}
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
            "starts_at_ms": _ms(row["starts_at"]), "minutes": cfg.get("est_minutes")}


def _status(db: Session, facts: store.ScheduleFacts) -> Dict[str, Any]:
    row = store.class_by_schedule(db, facts.schedule_id)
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
    elif opens is None or closes is None or now > closes:
        state = "ended" if row is not None else "missed"
    elif now < opens:
        state = "not_open"
    else:
        state = "open"
    # A class called off in the middle has an ending of its own, like any class that was taught.
    if row is not None and (row["status"] != store.ENDED or state == "ended"
                            or (state == "cancelled" and row["started_at"] is not None)):
        view = _class_view(row)
        out.update({"teacher_name": view["teacher_name"], "teacher_avatar_file_id": view["teacher_avatar_file_id"],
                    "minutes": view["minutes"], "language": view["language"], "class_id": row["id"],
                    "end_reason": row["end_reason"]})
    elif state in ("open", "not_open"):
        planned = _planned(db, facts)
        out.update({k: planned[k] for k in ("teacher_name", "teacher_avatar_file_id", "minutes", "language")})
        if not planned["ready"]:
            state, out["reason"] = "unavailable", "no_lesson"
    out["state"] = state
    out["can_join"] = state in ("open", "live")
    return out


@router.get("/classes/{schedule_id}/status", summary="Where a scheduled AI class stands (not open, open, live, over)")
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
        name = "" if caller.is_staff else store.person_name(db, caller.user_id)
        name = (name or (caller.full_name or "").strip() or ("Teacher" if caller.is_staff else "Learner"))[:120]
        identity = store.seat_for(db, class_id=row["id"], user_id=caller.user_id, name=name, staff=caller.is_staff)
        now = runner.db_now(db)
        return {"row": row, "identity": identity, "name": name, "server_ms": _ms(now),
                "pass_seconds": runner.pass_seconds(row, now, runner.doors(facts)[1])}


@router.post("/classes/{schedule_id}/join", summary="Come into an AI class: a pass to the class room")
async def join_class(schedule_id: str, caller: Caller = Depends(_caller)) -> Dict[str, Any]:
    server = tokens.room_server()
    if server is None:
        raise _refuse(404, "off")
    got = await asyncio.to_thread(_enter, caller, schedule_id)
    row, identity = got["row"], got["identity"]
    # Whichever server has the class gives it; if none has, this one takes it.
    await runner.ensure_running(row["id"])
    face = row["config"].get("face")
    return {
        "state": "live" if row["status"] == store.LIVE else "open",
        "room": {"url": server.url, "token": tokens.learner_token(server, row["room_name"], identity,
                                                                  ttl_seconds=got["pass_seconds"])},
        "identity": identity, "name": got["name"], "role": "staff" if caller.is_staff else "learner",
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


def _stt_admit(class_id: str, user_id: str) -> None:
    """Count this recording against the learner's allowance for the class
    and the class's for this minute. Raises 429 when either is used up."""
    now = _now()
    hits = [t for t in _stt_class.get(class_id, ()) if now - t < 60.0]
    if len(hits) >= STT_CLIPS_PER_CLASS_MINUTE:
        _stt_class[class_id] = hits
        raise _refuse(429, "voice_busy")
    used = _stt_used.get((class_id, user_id), 0)
    if used >= STT_CLIPS_PER_LEARNER:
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
    _stt_admit(row["id"], caller.user_id)
    if not await _stt_turn():
        _stt_give_back(row["id"], caller.user_id)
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
    if not transcript:
        raise HTTPException(status_code=422, detail="No speech was heard. Please try again.")
    return {"transcript": transcript[:1000], "language": result.language or language}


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
            "result": mine["result"], "podium": summary.get("podium") or [], "questions": summary.get("questions")}


@router.get("/classes/{schedule_id}/report", summary="An AI class as it went: who came, every question, the doubts (staff)")
def class_report(schedule_id: str, caller: Caller = Depends(_staff), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    facts = store.schedule_facts(db, schedule_id)
    if facts is None or facts.institute_id != caller.institute_id:
        raise _refuse(404, "not_found")
    row = store.class_by_schedule(db, schedule_id)
    if row is None:
        return {"state": "not_given", "title": facts.title, "starts_at_ms": _ms(facts.starts_at)}
    summary = dict(row["summary"]) if isinstance(row["summary"], dict) else {}
    # Seat ids are of no use to a reader: a doubt is shown with the first name it was asked under.
    doubts = [{k: v for k, v in d.items() if k != "by"} for d in (summary.get("doubts") or []) if isinstance(d, dict)]
    return {
        "state": "ended" if row["status"] == store.ENDED else ("live" if row["status"] == store.LIVE else "open"),
        "class": _class_view(row), "started_at_ms": _ms(row["started_at"]), "ended_at_ms": _ms(row["ended_at"]),
        "end_reason": row["end_reason"], "minutes_charged": int(row["minutes_charged"] or 0),
        "completed": summary.get("completed"), "progress": summary.get("progress"), "questions": summary.get("questions"),
        "podium": summary.get("podium") or [], "doubts": doubts,
        **store.staff_report(db, row["id"]),
    }


__all__ = ["router"]
