"""Group AI class: the web endpoints (`routers/tutor_class.py`) on a REAL
Postgres, with the caller, the course settings and the class starter stood
in for. What is checked: who may do what, what a pass to the room allows,
what each screen is told, and that nothing answers until it is switched on.

Skipped unless AI_LIMITS_PG_URL is set (see tutor_group_pg_helpers).
"""
import json
import time
from datetime import timedelta

import jwt
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import text

from app.db import db_dependency
from app.routers import tutor_class as api
from app.services import speech_to_text as stt
from app.services.tutor.group import billing, runner, store, tokens
from app.services.tutor.group.doubts import DoubtBoard
from app.services.tutor.runtime.settings import TutorSettings
from tutor_group_pg_helpers import (BATCH, INSTITUTE, OTHER_INSTITUTE, make_lesson, make_session, new_id, scope,
                                    scratch_database)

SECRET = "s" * 40
PACKAGE = "pkg-1"


@pytest.fixture(scope="module")
def Session():
    factory = scratch_database()
    with factory() as s:
        s.execute(text("INSERT INTO package (id, package_name) VALUES (:p, 'Physics')"), {"p": PACKAGE})
        s.execute(text("INSERT INTO package_session (id, package_id) VALUES (:b, :p)"), {"b": BATCH, "p": PACKAGE})
        s.execute(text("INSERT INTO package_institute (package_id, institute_id) VALUES (:p, :i)"),
                  {"p": PACKAGE, "i": INSTITUTE})
        for user, name in (("amit", "Amit Shah"), ("bela", "Bela Rao")):
            s.execute(text("INSERT INTO student (user_id, full_name) VALUES (:u, :n)"), {"u": user, "n": name})
            s.execute(text("INSERT INTO student_session_institute_group_mapping (user_id, package_session_id, institute_id, status) "
                           "VALUES (:u, :b, :i, 'ACTIVE')"), {"u": user, "b": BATCH, "i": INSTITUTE})
        s.commit()
    yield factory
    factory.close()


class World:
    def __init__(self, client, scratch):
        self.client, self.scratch = client, scratch
        self.caller = None
        self.on = {INSTITUTE}
        self.started, self.voice_used = [], []
        self.settings = TutorSettings(teacher_name="Asha", tts_provider="sarvam", languages=["en", "hi"])
        self.credit = {"ok": True, "credits": 100.0, "balance": 5000.0}

    def as_learner(self, user="amit", institute=INSTITUTE):
        self.caller = api.Caller(institute, user, ["STUDENT"], None)
        return self.client

    def as_staff(self, user="teacher-1", institute=INSTITUTE, name="Meera Nair"):
        self.caller = api.Caller(institute, user, ["TEACHER"], name)
        return self.client


@pytest.fixture
def world(Session, monkeypatch):
    scratch = scope(Session)
    for module in (store, runner, api):
        monkeypatch.setattr(module, "db_session", scratch)
    monkeypatch.setenv("LIVEKIT_URL", "wss://rtc.example")
    monkeypatch.setenv("LIVEKIT_API_KEY", "key")
    monkeypatch.setenv("LIVEKIT_API_SECRET", SECRET)
    monkeypatch.setattr(runner.bridge_proc, "available", lambda: True)
    api._plan_cache.clear()
    api._stt_used.clear()
    api._stt_class.clear()
    monkeypatch.setattr(api, "_stt_busy", 0)

    app = FastAPI()
    app.include_router(api.router)

    def db_dep():
        with scratch() as s:
            yield s
    app.dependency_overrides[db_dependency] = db_dep
    w = World(TestClient(app), scratch)
    app.dependency_overrides[api._caller] = lambda: w.caller

    monkeypatch.setattr(runner, "get_platform_setting", lambda key, default=None, db=None: json.dumps(sorted(w.on)))
    monkeypatch.setattr(runner, "resolve_settings", lambda db, package_id, institute_id: w.settings)
    monkeypatch.setattr(api, "resolve_settings", lambda db, package_id, institute_id: w.settings)
    monkeypatch.setattr(billing, "preflight", lambda db, institute_id, minutes: {**w.credit, "minutes": minutes})
    monkeypatch.setattr(billing, "credits_per_minute", lambda db: 10.0)
    monkeypatch.setattr(billing, "record_voice", lambda **kw: w.voice_used.append(kw))
    # Whose slide it is (the real check walks the whole course tree): the institute of its
    # teaching plan, and a slide with no plan at all is the home institute's.
    monkeypatch.setattr(api, "slide_belongs_to_institute", lambda db, slide_id, institute_id: db.execute(text(
        "SELECT 1 WHERE EXISTS (SELECT 1 FROM teaching_plan WHERE slide_id = :s AND institute_id = :i) "
        "OR (:i = :home AND EXISTS (SELECT 1 FROM slide WHERE id = :s) "
        "    AND NOT EXISTS (SELECT 1 FROM teaching_plan WHERE slide_id = :s))"),
        {"s": slide_id, "i": institute_id, "home": INSTITUTE}).first() is not None)
    monkeypatch.setattr(api, "check_rate_limit", lambda key: None)

    async def ensure(class_id):
        w.started.append(class_id)
        return True
    monkeypatch.setattr(runner, "ensure_running", ensure)
    return w


def scheduled(world, *, slides=None, **kwargs):
    """A scheduled AI class with its setup saved. Returns (live session id, schedule id, slide ids)."""
    with world.scratch() as db:
        slides = slides or [make_lesson(db)[0]]
        ls, ss = make_session(db, **kwargs)
        store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=slides, package_session_id=BATCH,
                         language=None, options={}, user_id="teacher-1")
    return ls, ss, slides


def reason(response):
    return response.json()["detail"]["reason"]


# ── switched off ─────────────────────────────────────────────────────────────

def test_nothing_answers_until_the_room_server_is_set_up_and_the_institute_is_listed(world, monkeypatch):
    ls, ss, slides = scheduled(world)
    world.on.clear()                                                # the room server is there, the institute is not listed
    assert world.as_staff().get("/tutor-class/v1/availability").json() == {"enabled": False, "link_type": "ai_class"}
    assert world.client.get("/tutor-class/v1/lessons", params={"package_session_id": BATCH}).status_code == 404
    assert world.client.put(f"/tutor-class/v1/setup/{ls}", json={"slide_ids": slides}).status_code == 404
    for call in (world.client.get(f"/tutor-class/v1/classes/{ss}/status"), world.client.post(f"/tutor-class/v1/classes/{ss}/join")):
        assert call.status_code == 404 and reason(call) == "off"
    assert world.as_learner().post(f"/tutor-class/v1/classes/{ss}/join").status_code == 404
    with world.scratch() as db:
        assert store.class_by_schedule(db, ss) is None

    world.on.add(INSTITUTE)                                         # listed, but this server has no room server
    monkeypatch.delenv("LIVEKIT_API_SECRET")
    assert world.as_staff().get("/tutor-class/v1/availability").json()["enabled"] is False
    r = world.client.post(f"/tutor-class/v1/classes/{ss}/join")
    assert r.status_code == 404 and reason(r) == "off" and world.started == []

    monkeypatch.setenv("LIVEKIT_API_SECRET", SECRET)                # both: on, for the listed institute only
    monkeypatch.setattr(api, "_prepare_rate", lambda db: 2.0)
    assert world.as_staff().get("/tutor-class/v1/availability").json() == {
        "enabled": True, "link_type": "ai_class", "meeting": True, "credits_per_minute": 10.0, "credits_per_hour": 600.0, "max_lessons": 8,
        "languages": ["en", "hi", "bn", "kn"], "max_agenda": 12, "max_assistants": 10,
        "topic": {"min_minutes": 5, "max_minutes": 90, "part_minutes": 5, "credits_per_part": 2.0},
        "quiz": {"max_questions": 30},
        "teacher": {"name": "Asha", "avatar_file_id": None, "languages": ["en", "hi"], "face_available": False}}
    assert world.as_learner().get("/tutor-class/v1/availability").json() == {"enabled": True, "link_type": "ai_class"}
    assert world.as_staff(institute=OTHER_INSTITUTE).get("/tutor-class/v1/availability").json()["enabled"] is False
    world.on.clear()
    world.on.add("*")
    assert world.as_staff(institute=OTHER_INSTITUTE).get("/tutor-class/v1/availability").json()["enabled"] is True


# ── the schedule screen ──────────────────────────────────────────────────────

def test_the_schedule_screen_lists_prepared_lessons_with_their_length(world, monkeypatch):
    with world.scratch() as db:
        ready, ready_plan = make_lesson(db, topics=2, concepts=3)
        raw = new_id("slide")
        db.execute(text("INSERT INTO slide (id, title, source_type, status, source_id) VALUES (:s, 'Raw notes', 'DOCUMENT', 'PUBLISHED', :d)"),
                   {"s": raw, "d": "doc-" + raw})
        db.execute(text("INSERT INTO document_slide (id, type) VALUES (:d, 'HTML')"), {"d": "doc-" + raw})
        # things a class is never taught: an activity (a simulation), an assignment, a one-to-one AI session
        lab, task, practice, quiz = new_id("slide"), new_id("slide"), new_id("slide"), new_id("slide")
        for sid, kind, doc in ((lab, "DOCUMENT", "SIMULATION"), (task, "ASSIGNMENT", None), (practice, "DOCUMENT", "AI_SESSION"),
                               (quiz, "QUIZ", None)):
            db.execute(text("INSERT INTO slide (id, title, source_type, status, source_id) VALUES (:s, :s, :k, 'PUBLISHED', :d)"),
                       {"s": sid, "k": kind, "d": ("doc-" + sid) if doc else None})
            if doc:
                db.execute(text("INSERT INTO document_slide (id, type) VALUES (:d, :t)"), {"d": "doc-" + sid, "t": doc})

    def row(sid, title, kind, teachable=False):
        return {"slide_id": sid, "title": title, "source_type": kind, "order": 1, "teachable": teachable}
    outline = [{"chapter_id": "ch1", "chapter_name": "Motion", "module_id": "m", "module_name": "Mechanics", "subject_id": "sj",
                "subject_name": "Physics", "slides": [
                    row(ready, "Speed", "DOCUMENT", True), row(raw, "Raw notes", "DOCUMENT"), row(lab, "Lab", "DOCUMENT"),
                    row(task, "Homework", "ASSIGNMENT"), row(practice, "Role play", "DOCUMENT"), row(quiz, "Final test", "QUIZ")]},
               {"chapter_id": "ch2", "chapter_name": "Practice", "module_id": "m", "module_name": "Mechanics",
                "subject_id": "sj", "subject_name": "Physics", "slides": [row(lab, "Lab", "DOCUMENT")]}]
    monkeypatch.setattr(api.svc, "course_outline", lambda db, package_session_id: json.loads(json.dumps(outline)))
    r = world.as_staff().get("/tutor-class/v1/lessons", params={"package_session_id": BATCH})
    assert r.status_code == 200
    body = r.json()
    # only what a class can be taught is listed; a chapter with nothing of the kind is left out
    assert [ch["chapter_id"] for ch in body["chapters"]] == ["ch1"]
    first, second, third = body["chapters"][0]["slides"]
    assert (first["teachable"], first["language"], first["kind"]) == (True, "en", "lesson") and first["minutes"] >= 2
    assert (second["teachable"], second["minutes"], second["language"]) == (False, None, None)
    assert (third["slide_id"], third["kind"], third["teachable"]) == (quiz, "quiz", False)
    assert body["course_name"] == "Physics" and body["credits_per_minute"] == 10.0 and body["max_lessons"] == 8
    assert body["teacher"] == {"name": "Asha", "avatar_file_id": None, "languages": ["en", "hi"], "face_available": False}
    assert world.as_learner().get("/tutor-class/v1/lessons", params={"package_session_id": BATCH}).status_code == 403
    assert world.as_staff(institute=OTHER_INSTITUTE).get("/tutor-class/v1/lessons", params={"package_session_id": BATCH}).status_code == 404
    assert world.as_staff().get("/tutor-class/v1/lessons", params={"package_session_id": "no-such-batch"}).status_code == 404


def test_staff_say_what_a_class_teaches_and_see_what_it_will_cost(world):
    with world.scratch() as db:
        one, plan_one = make_lesson(db, topics=2, concepts=2)
        two, _ = make_lesson(db, topics=1, concepts=2)
        theirs, _ = make_lesson(db, institute=OTHER_INSTITUTE)
        raw = new_id("slide")
        db.execute(text("INSERT INTO slide (id, title, source_type, status) VALUES (:s, 'Raw notes', 'DOCUMENT', 'PUBLISHED')"), {"s": raw})
        practice = make_lesson(db)[0]                               # an AI-session slide: has a plan, is not a class lesson
        db.execute(text("INSERT INTO document_slide (id, type) VALUES (:d, 'AI_SESSION')"), {"d": "doc-" + practice})
        db.execute(text("UPDATE slide SET source_id = :d WHERE id = :s"), {"d": "doc-" + practice, "s": practice})
        ls, ss = make_session(db)
        other_ls, _ = make_session(db, institute=OTHER_INSTITUTE)

    url = f"/tutor-class/v1/setup/{ls}"
    assert world.as_staff().get(url).status_code == 404             # nothing set up yet
    r = world.client.put(url, json={"slide_ids": [one, two, one], "package_session_id": BATCH, "language": "hi",
                                    "face": False, "quiz_seconds": {"mcq": 30}})
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["slide_ids"] == [one, two] and body["ready"] is True and body["not_ready"] == []
    assert [l["slide_id"] for l in body["lessons"]] == [one, two]
    assert (body["language"], body["face"], body["quiz_seconds"], body["package_session_id"]) == ("hi", False, {"mcq": 30}, BATCH)
    est = body["estimate"]
    assert est["minutes"] >= 3 and est["credits"] == est["minutes"] * 10 and est["credits_per_minute"] == 10.0
    assert (est["balance"], est["enough"]) == (5000.0, True)
    assert body["teacher"] == {"name": "Asha", "avatar_file_id": None, "languages": ["en", "hi"], "face_available": False,
                               "face": False}
    again = world.client.get(url).json()
    assert again.pop("enabled") is True and again == body

    world.credit = {"ok": False, "credits": 60.0, "balance": 12.0}  # short of credits: saved all the same, and said so
    assert world.client.get(url).json()["estimate"]["enough"] is False
    world.credit = {"ok": True, "credits": 60.0, "balance": 5000.0}

    assert world.as_learner().put(url, json={"slide_ids": [one]}).status_code == 403
    assert world.as_learner().get(url).status_code == 403
    assert world.as_staff().put(f"/tutor-class/v1/setup/{other_ls}", json={"slide_ids": [one]}).status_code == 404
    assert world.client.put("/tutor-class/v1/setup/no-such-session", json={"slide_ids": [one]}).status_code == 404
    assert world.client.put(url, json={"slide_ids": [theirs]}).status_code == 404        # another institute's lesson
    assert world.client.put(url, json={"slide_ids": [one], "package_session_id": "not-ours"}).status_code == 404
    r = world.client.put(url, json={"slide_ids": [one, raw]})
    assert r.status_code == 422 and "Raw notes" in r.json()["detail"]
    assert world.client.put(url, json={"slide_ids": [practice]}).status_code == 422
    # staff are told in a sentence, not in a list of validation errors
    r = world.client.put(url, json={"slide_ids": []})
    assert r.status_code == 422 and r.json()["detail"] == "Pick at least one lesson"
    r = world.client.put(url, json={"slide_ids": [" ", ""]})
    assert r.status_code == 422 and r.json()["detail"] == "Pick at least one lesson"
    r = world.client.put(url, json={"slide_ids": [f"s{i}" for i in range(9)]})
    assert r.status_code == 422 and r.json()["detail"].startswith("An AI class can teach at most 8 lessons.")
    assert world.client.put(url, json={"slide_ids": [one], "language": "fr"}).status_code == 422
    with world.scratch() as db:                                     # none of the refused calls changed what was saved
        assert store.get_setup(db, ls)["slide_ids"] == [one, two]

    # a lesson taken down after it was picked: the class is still ready, and the screen is told which one is missing
    with world.scratch() as db:
        db.execute(text("UPDATE teaching_plan SET status = 'DELETED' WHERE slide_id = :s"), {"s": two})
    body = world.client.get(url).json()
    assert body["ready"] is True and body["not_ready"] == [two] and [l["slide_id"] for l in body["lessons"]] == [one]
    with world.scratch() as db:
        db.execute(text("UPDATE teaching_plan SET status = 'DELETED' WHERE slide_id = :s"), {"s": one})
    body = world.client.get(url).json()
    assert body["ready"] is False and body["estimate"] is None and body["not_ready"] == [one, two]
    world.as_learner()
    r = world.client.get(f"/tutor-class/v1/classes/{ss}/status")
    assert r.json()["state"] == "unavailable" and r.json()["reason"] == "no_lesson" and r.json()["can_join"] is False
    r = world.client.post(f"/tutor-class/v1/classes/{ss}/join")
    assert r.status_code == 409 and reason(r) == "no_lesson"


# ── coming in ────────────────────────────────────────────────────────────────

def test_a_learner_comes_in_with_a_pass_that_can_watch_and_answer_but_never_be_seen_or_heard(world):
    ls, ss, slides = scheduled(world)
    status = world.as_learner("amit").get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["can_join"], status["role"]) == ("open", True, "learner")
    assert (status["teacher_name"], status["title"], status["language"]) == ("Asha", "Forces and motion", "en")
    assert status["minutes"] >= 2 and status["opens_at_ms"] == status["starts_at_ms"] - 600_000
    assert abs(status["server_ms"] - time.time() * 1000) < 5000

    r = world.client.post(f"/tutor-class/v1/classes/{ss}/join")
    assert r.status_code == 200, r.text
    body = r.json()
    with world.scratch() as db:
        row = store.class_by_schedule(db, ss)
    assert world.started == [row["id"]]                             # the class is started by the first person in
    assert (body["state"], body["role"], body["name"], body["face"]) == ("open", "learner", "Amit Shah", None)
    assert body["class"] == {"id": row["id"], "title": "Forces and motion", "teacher_name": "Asha",
                             "teacher_avatar_file_id": None, "language": "en", "starts_at_ms": status["starts_at_ms"],
                             "minutes": status["minutes"], "recorded": True, "camera": "off", "show_names": False,
                             "host": None, "led": False, "open": False}
    assert (body["teacher_identity"], body["avatar_identity"], body["topic"], body["big_topic"]) == \
        ("teacher", "spatius-avatar-agent", "class", "class.big")
    assert body["room"]["url"] == "wss://rtc.example"

    claims = jwt.decode(body["room"]["token"], SECRET, algorithms=["HS256"])
    grant = claims["video"]
    assert claims["sub"] == body["identity"] and tokens.is_learner_identity(claims["sub"]) and claims["iss"] == "key"
    assert (grant["room"], grant["roomJoin"]) == (row["room_name"], True)
    assert (grant["canPublish"], grant["canSubscribe"], grant["canPublishData"]) == (False, True, True)
    assert "name" not in claims and "metadata" not in claims and "kind" not in claims
    assert "amit" not in json.dumps(claims).lower()                 # the pass says nothing about who holds it
    # good until the class must be over (it can begin until its doors close, then run to its cap) and ten minutes
    # more: about an hour and a half here, not the four hours any pass used to last
    must_be_over = status["closes_at_ms"] / 1000.0 + row["config"]["max_minutes"] * 60
    assert abs(claims["exp"] - (must_be_over + 600)) < 5 and claims["exp"] - time.time() < 2 * 3600

    again = world.client.post(f"/tutor-class/v1/classes/{ss}/join").json()
    assert again["identity"] == body["identity"] and again["class"]["id"] == row["id"]       # the same seat on coming back
    other = world.as_learner("bela").post(f"/tutor-class/v1/classes/{ss}/join").json()
    assert other["identity"] != body["identity"] and other["name"] == "Bela Rao" and other["class"]["id"] == row["id"]

    # Nobody was assigned to this class, so a member of staff who comes in runs it with the AI teacher: their pass
    # may carry a microphone and a camera (heard and seen only while they choose to speak to the room), nothing else.
    teacher = world.as_staff().post(f"/tutor-class/v1/classes/{ss}/join").json()
    assert (teacher["role"], teacher["name"]) == ("assistant", "Meera Nair")
    staff_grant = jwt.decode(teacher["room"]["token"], SECRET, algorithms=["HS256"])["video"]
    assert staff_grant["canPublish"] is True and staff_grant["canPublishSources"] == ["camera", "microphone", "screen_share"]
    with world.scratch() as db:
        assert store.seat_of(row["id"], body["identity"]) == ("Amit Shah", False, False)
        assert store.seat_of(row["id"], teacher["identity"]) == ("Meera Nair", True, True)
    assert world.as_staff().get(f"/tutor-class/v1/classes/{ss}/status").json()["role"] == "staff"


def test_only_the_people_a_class_is_for_can_know_about_it_or_come_in(world):
    ls, ss, _ = scheduled(world)
    with world.scratch() as db:
        _, zoom = make_session(db, link_type="zoom")
        _, cancelled = make_session(db, schedule_status="DELETED")
        cancelled_ls = db.execute(text("SELECT session_id FROM session_schedules WHERE id = :s"), {"s": cancelled}).scalar()
        store.save_setup(db, live_session_id=cancelled_ls, institute_id=INSTITUTE, slide_ids=[make_lesson(db)[0]],
                         package_session_id=None, language=None, options={}, user_id="t")
    for path, method in ((f"/tutor-class/v1/classes/{ss}/status", "get"), (f"/tutor-class/v1/classes/{ss}/join", "post")):
        r = getattr(world.as_learner("stranger"), method)(path)     # in the institute, not in the batch
        assert r.status_code == 403 and reason(r) == "not_yours"
        r = getattr(world.as_learner("amit", institute=OTHER_INSTITUTE), method)(path)
        assert r.status_code == 404 and reason(r) == "not_found"
        r = getattr(world.as_staff(institute=OTHER_INSTITUTE), method)(path)
        assert r.status_code == 404
    assert world.as_learner().post(f"/tutor-class/v1/classes/{zoom}/join").status_code == 404     # an ordinary live class
    assert world.as_learner().get("/tutor-class/v1/classes/no-such-class/status").status_code == 404
    assert world.as_learner().get(f"/tutor-class/v1/classes/{cancelled}/status").json()["state"] == "cancelled"
    r = world.as_learner().post(f"/tutor-class/v1/classes/{cancelled}/join")
    assert r.status_code == 410 and reason(r) == "cancelled"
    assert world.started == []
    with world.scratch() as db:
        assert store.class_by_schedule(db, ss) is None              # none of that made a class


def test_the_doors_are_shut_before_time_and_after_a_missed_class(world):
    _, early, _ = scheduled(world, starts_in=timedelta(minutes=45))
    status = world.as_learner().get(f"/tutor-class/v1/classes/{early}/status").json()
    assert (status["state"], status["can_join"]) == ("not_open", False) and status["teacher_name"] == "Asha"
    r = world.client.post(f"/tutor-class/v1/classes/{early}/join")
    assert r.status_code == 409 and reason(r) == "not_open"
    assert r.json()["detail"]["opens_at_ms"] == status["opens_at_ms"] and r.json()["detail"]["server_ms"] < status["opens_at_ms"]

    _, missed, _ = scheduled(world, starts_in=timedelta(minutes=-90), length=timedelta(minutes=40))
    assert world.client.get(f"/tutor-class/v1/classes/{missed}/status").json()["state"] == "missed"
    r = world.client.post(f"/tutor-class/v1/classes/{missed}/join")
    assert r.status_code == 410 and reason(r) == "closed"
    assert world.started == []


def test_a_class_the_institute_cannot_pay_for_does_not_start_and_only_staff_are_told_why(world):
    _, ss, _ = scheduled(world)
    world.credit = {"ok": False, "credits": 90.0, "balance": 12.0}
    r = world.as_learner().post(f"/tutor-class/v1/classes/{ss}/join")
    assert r.status_code == 409 and r.json()["detail"] == {
        "reason": "credits", "message": "This class cannot start right now. Please tell your teacher."}
    r = world.as_staff().post(f"/tutor-class/v1/classes/{ss}/join")
    assert r.status_code == 402 and (r.json()["detail"]["credits"], r.json()["detail"]["balance"]) == (90.0, 12.0)
    assert world.started == []
    world.credit = {"ok": True, "credits": 90.0, "balance": 500.0}
    assert world.as_learner().post(f"/tutor-class/v1/classes/{ss}/join").status_code == 200


# ── during and after ─────────────────────────────────────────────────────────

def test_a_class_that_closed_without_beginning_is_not_said_to_have_been_given(world):
    _, ss, _ = scheduled(world)
    status = world.as_learner("amit").get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["given"]) == ("open", False)     # nothing has been made yet
    cid = world.client.post(f"/tutor-class/v1/classes/{ss}/join").json()["class"]["id"]
    assert store.claim(cid, "pod-a", 45)
    assert world.client.get(f"/tutor-class/v1/classes/{ss}/status").json()["given"] is False      # waiting for its bell
    store.end_unstartable(cid, "pod-a", "ended_by_staff")            # closed in its lobby: it stays closed
    status = world.client.get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["end_reason"], status["given"]) == ("ended", "ended_by_staff", False)
    mine = world.client.get(f"/tutor-class/v1/classes/{ss}/my-report").json()
    assert (mine["state"], mine["end_reason"], mine["given"], mine["result"]) == ("ended", "ended_by_staff", False, None)


def test_a_class_called_off_in_the_middle_keeps_its_ending_and_its_reports(world):
    _, ss, _ = scheduled(world)
    amit = world.as_learner("amit").post(f"/tutor-class/v1/classes/{ss}/join").json()
    cid = amit["class"]["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})
    with world.scratch() as db:
        db.execute(text("UPDATE session_schedules SET status = 'DELETED' WHERE id = :s"), {"s": ss})
    # called off while it is being given: its server has not closed it yet
    status = world.client.get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["can_join"], status["given"], status["end_reason"]) == ("cancelled", False, True, None)
    store.save_final(cid, "pod-a", {"reason": "cancelled", "completed": False, "questions": 0, "podium": [], "learners": [
        {"identity": amit["identity"], "name": "Amit Shah", "points": 0, "rank": 1, "of": 1, "correct": 0, "answered": 0,
         "questions": 0, "weak": []}]})
    status = world.client.get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["given"], status["end_reason"], status["class_id"]) == ("cancelled", True, "cancelled", cid)
    mine = world.client.get(f"/tutor-class/v1/classes/{ss}/my-report").json()
    assert (mine["state"], mine["end_reason"], mine["given"], mine["result"]["of"]) == ("ended", "cancelled", True, 1)

    # called off before anything was taught: there is no ending to tell of
    _, early, _ = scheduled(world)
    cid2 = world.client.post(f"/tutor-class/v1/classes/{early}/join").json()["class"]["id"]
    assert store.claim(cid2, "pod-a", 45)
    store.end_unstartable(cid2, "pod-a", "cancelled")
    with world.scratch() as db:
        db.execute(text("UPDATE session_schedules SET status = 'DELETED' WHERE id = :s"), {"s": early})
    status = world.client.get(f"/tutor-class/v1/classes/{early}/status").json()
    assert (status["state"], status["given"]) == ("cancelled", False) and "end_reason" not in status and "class_id" not in status


def test_the_screens_follow_a_class_from_live_to_its_reports(world):
    _, ss, _ = scheduled(world)
    amit = world.as_learner("amit").post(f"/tutor-class/v1/classes/{ss}/join").json()
    teacher = world.as_staff().post(f"/tutor-class/v1/classes/{ss}/join").json()
    cid = amit["class"]["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})
    status = world.as_learner("bela").get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["can_join"], status["class_id"]) == ("live", True, cid)
    assert status["given"] is True                                   # it has begun
    late = world.client.post(f"/tutor-class/v1/classes/{ss}/join").json()          # a late learner lands in the class
    assert late["state"] == "live" and late["class"]["id"] == cid
    # ... with a pass good for what is left of the class (its cap, counted from when it began) and ten minutes
    with world.scratch() as db:
        cap = store.class_by_id(db, cid)["config"]["max_minutes"] * 60
    late_exp = jwt.decode(late["room"]["token"], SECRET, algorithms=["HS256"])["exp"]
    assert abs(late_exp - (time.time() + cap + 600)) < 5

    mine = world.as_learner("amit").get(f"/tutor-class/v1/classes/{ss}/my-report").json()
    assert (mine["state"], mine["result"], mine["name"], mine["given"]) == ("live", None, "Amit Shah", True)
    store.save_round(cid, {"round_id": "q1-c", "number": 1, "kind": "mcq", "prompt": "Pick", "options": ["a", "b"],
                           "correct_index": 0, "people": 2, "answered": 2, "correct": 1, "counts": [1, 1],
                           "answers": [{"identity": amit["identity"], "choice": 0}]})
    store.set_minutes(cid, 7)
    store.save_final(cid, "pod-a", {
        "reason": "completed", "completed": True, "questions": 1, "progress": {"percent": 100},
        "topics": [{"title": "Speed", "taught": "all"}], "live_ms": 90_000,
        "podium": [{"rank": 1, "name": "Amit", "points": 900}],
        "doubts": [{"id": "d1", "text": "Why?", "by": late["identity"], "by_name": "Bela", "votes": 2, "answered": True}],
        "learners": [{"identity": amit["identity"], "name": "Amit Shah", "points": 900, "rank": 1, "of": 2, "correct": 1,
                      "answered": 1, "questions": 1, "weak": []},
                     {"identity": late["identity"], "name": "Bela Rao", "points": 0, "rank": 2, "of": 2, "correct": 0,
                      "answered": 1, "questions": 1, "weak": [{"concept_id": "c", "title": "Speed"}]}]})

    status = world.as_learner("amit").get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (status["state"], status["can_join"], status["end_reason"]) == ("ended", False, "completed")
    assert status["given"] is True
    r = world.client.post(f"/tutor-class/v1/classes/{ss}/join")
    assert r.status_code == 410 and reason(r) == "ended"

    mine = world.client.get(f"/tutor-class/v1/classes/{ss}/my-report").json()
    assert mine["state"] == "ended" and mine["result"]["rank"] == 1 and mine["result"]["points"] == 900
    assert mine["given"] is True
    assert mine["podium"] == [{"rank": 1, "name": "Amit", "points": 900}] and mine["questions"] == 1
    theirs = world.as_learner("bela").get(f"/tutor-class/v1/classes/{ss}/my-report").json()
    assert theirs["result"]["rank"] == 2 and theirs["result"]["weak"] == [{"concept_id": "c", "title": "Speed"}]
    assert world.as_learner("stranger").get(f"/tutor-class/v1/classes/{ss}/my-report").status_code == 404
    assert world.as_learner("amit").get(f"/tutor-class/v1/classes/{ss}/report").status_code == 403

    report = world.as_staff().get(f"/tutor-class/v1/classes/{ss}/report").json()
    assert (report["state"], report["end_reason"], report["minutes_charged"], report["completed"]) == ("ended", "completed", 7, True)
    assert [(l["user_id"], l["result"]["rank"]) for l in report["learners"]] == [("amit", 1), ("bela", 2)]
    assert [s["user_id"] for s in report["staff"]] == ["teacher-1"]
    assert report["rounds"][0]["counts"] == [1, 1] and "answers" not in report["rounds"][0]
    assert report["doubts"] == [{"id": "d1", "text": "Why?", "by_name": "Bela", "votes": 2, "answered": True}]
    for seat in (amit["identity"], late["identity"], teacher["identity"]):
        assert seat not in json.dumps(report)
    assert (report["topics"], report["live_ms"]) == ([{"title": "Speed", "taught": "all"}], 90_000)
    # The class screen of the staff who ran it asks with their ticket, and is not signed in.
    ticket = world.client.post(f"/tutor-class/v1/classes/{ss}/assist-ticket").json()["ticket"]
    assert world.client.post("/tutor-class/v1/assist/report", json={"ticket": ticket}).json() == report
    assert world.client.post("/tutor-class/v1/assist/report", json={"ticket": "not-a-ticket-at-all"}).status_code == 401
    assert world.as_staff(institute=OTHER_INSTITUTE).get(f"/tutor-class/v1/classes/{ss}/report").status_code == 404
    _, not_given, _ = scheduled(world, starts_in=timedelta(minutes=30))
    assert world.as_staff().get(f"/tutor-class/v1/classes/{not_given}/report").json()["state"] == "not_given"


def test_a_spoken_answer_is_turned_into_text_for_someone_with_a_seat_only(world, monkeypatch):
    _, ss, _ = scheduled(world)
    asked = []

    async def heard(audio, mime, **kw):
        asked.append((len(audio), mime, kw["language"], kw["max_seconds"], kw["require_decoded"]))
        return stt.SpeechToTextResult(transcript="  forty two  ", language="en-IN", duration_seconds=2.4, input_bytes=len(audio),
                                      transcode_note="transcoded", provider_called=True)
    monkeypatch.setattr(api.stt, "transcribe_audio", heard)
    monkeypatch.setattr(api, "SarvamService", lambda: None)
    limited = []
    monkeypatch.setattr(api, "check_rate_limit", lambda key: limited.append(key))
    url = f"/tutor-class/v1/classes/{ss}/speech-to-text"
    clip = {"file": ("answer.webm", b"\x1aE\xdf\xa3" + b"0" * 2000, "audio/webm;codecs=opus")}

    assert world.as_learner("amit").post(url, files=clip).status_code == 404            # no class yet, no seat
    cid = world.client.post(f"/tutor-class/v1/classes/{ss}/join").json()["class"]["id"]
    assert world.as_learner("bela").post(url, files=clip).status_code == 404            # may attend, but has not come in
    r = world.as_learner("amit").post(url, files=clip)
    assert r.status_code == 409 and reason(r) == "not_started"      # the lobby: nothing has been asked yet
    assert asked == [] and limited == []
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})       # the class begins

    r = world.as_learner("amit").post(url, files=clip)
    assert r.status_code == 200 and r.json() == {"transcript": "forty two", "language": "en-IN"}
    assert asked == [(2004, "audio/webm", "en-IN", 30, True)] and limited == [f"class-stt:{cid}:amit"]
    used = world.voice_used[-1]
    assert (used["kind"], used["class_id"], used["institute_id"], used["user_id"], used["seconds"], used["characters"]) == \
        ("stt", cid, INSTITUTE, "amit", 2.4, 9)

    assert world.client.post(url, files={"file": ("a.txt", b"hello", "text/plain")}).status_code == 415
    assert world.client.post(url, files={"file": ("a.webm", b"", "audio/webm")}).status_code == 400
    big = {"file": ("a.webm", b"0" * (api.STT_MAX_UPLOAD_BYTES + 1), "audio/webm")}
    assert world.client.post(url, files=big).status_code == 413
    assert api._stt_used == {(cid, "amit"): 1}                      # a recording refused unread is not one of the learner's

    async def silence(audio, mime, **kw):
        return stt.SpeechToTextResult(transcript="", language=None, duration_seconds=0.2, input_bytes=len(audio),
                                      transcode_note="x", provider_called=False)
    monkeypatch.setattr(api.stt, "transcribe_audio", silence)
    n = len(world.voice_used)
    assert world.client.post(url, files=clip).status_code == 422 and len(world.voice_used) == n   # nothing heard, nothing used

    async def too_long(audio, mime, **kw):
        raise stt.SpeechTooLongError(41.0, 30)
    monkeypatch.setattr(api.stt, "transcribe_audio", too_long)
    assert world.client.post(url, files=clip).status_code == 413

    assert store.claim(cid, "pod-a", 45)
    store.save_final(cid, "pod-a", {"reason": "completed", "learners": []})
    r = world.client.post(url, files=clip)
    assert r.status_code == 410 and reason(r) == "ended"            # the class is over


def _live_class(world, ss, *who):
    """Everyone in `who` comes in and the class begins. -> class id"""
    cid = None
    for user in who:
        cid = world.as_learner(user).post(f"/tutor-class/v1/classes/{ss}/join").json()["class"]["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})
    return cid


def test_voice_is_rationed_for_a_learner_and_for_a_class(world, monkeypatch):
    monkeypatch.setattr(api, "STT_CLIPS_PER_LEARNER", 3)
    monkeypatch.setattr(api, "STT_CLIPS_PER_CLASS_MINUTE", 5)
    clock = [5000.0]
    monkeypatch.setattr(api, "_now", lambda: clock[0])
    heard = []

    async def transcribe(audio, mime, **kw):
        heard.append(api._stt_busy)                                 # how many recordings are being read, this one included
        return stt.SpeechToTextResult(transcript="yes", language="en-IN", duration_seconds=1.0, input_bytes=len(audio),
                                      transcode_note="transcoded", provider_called=True)
    monkeypatch.setattr(api.stt, "transcribe_audio", transcribe)
    monkeypatch.setattr(api, "SarvamService", lambda: None)
    _, ss, _ = scheduled(world)
    cid = _live_class(world, ss, "amit", "bela")
    url = f"/tutor-class/v1/classes/{ss}/speech-to-text"
    clip = {"file": ("answer.webm", b"\x1aE\xdf\xa3" + b"0" * 2000, "audio/webm")}

    for _ in range(3):
        assert world.as_learner("amit").post(url, files=clip).status_code == 200
    r = world.client.post(url, files=clip)                          # a fourth from the same learner
    assert r.status_code == 429 and r.json()["detail"] == {
        "reason": "voice_limit", "message": "You have used all your voice answers for this class. Please type instead."}
    assert len(heard) == 3 and heard == [1, 1, 1] and api._stt_busy == 0

    # the class as a whole: five in a minute here, and two are left
    for _ in range(2):
        assert world.as_learner("bela").post(url, files=clip).status_code == 200
    r = world.client.post(url, files=clip)
    assert r.status_code == 429 and r.json()["detail"] == {
        "reason": "voice_busy", "message": "Voice is busy right now. Please type your answer."}
    assert len(heard) == 5 and api._stt_used[(cid, "bela")] == 2     # refused for the class's sake: not counted as hers
    clock[0] += 61.0                                                # a minute later the class may speak again
    assert world.client.post(url, files=clip).status_code == 200
    assert world.client.post(url, files=clip).status_code == 429    # ... and that was her own third
    assert reason(world.client.post(url, files=clip)) == "voice_limit"
    # another class is another count
    _, other, _ = scheduled(world)
    _live_class(world, other, "amit")
    assert world.as_learner("amit").post(f"/tutor-class/v1/classes/{other}/speech-to-text", files=clip).status_code == 200


def test_what_an_assistant_says_becomes_text_for_them_alone(world, monkeypatch):
    said = ["push and pull", ""]

    async def transcribe(audio, mime, **kw):
        return stt.SpeechToTextResult(transcript=said.pop(0), language="en-IN", duration_seconds=20.0, input_bytes=len(audio),
                                      transcode_note="transcoded", provider_called=True)
    monkeypatch.setattr(api.stt, "transcribe_audio", transcribe)
    monkeypatch.setattr(api, "SarvamService", lambda: None)
    monkeypatch.setattr(api, "LISTEN_CLIPS_PER_PERSON", 2)
    _, ss, _ = scheduled(world)
    cid = _live_class(world, ss, "amit")
    world.as_staff()
    ticket = world.client.post(f"/tutor-class/v1/classes/{ss}/assist-ticket").json()["ticket"]
    clip = {"file": ("recording.webm", b"\x1aE\xdf\xa3" + b"0" * 2000, "audio/webm")}

    def listen(t):
        return world.client.post("/tutor-class/v1/assist/listen", data={"ticket": t}, files=clip)
    assert listen("not-a-ticket-at-all").status_code == 401
    assert listen(ticket).status_code == 404                        # not in the class yet
    assert world.client.post("/tutor-class/v1/assist/join", json={"ticket": ticket}).status_code == 200
    r = listen(ticket)
    assert r.status_code == 200 and r.json() == {"transcript": "push and pull", "language": "en-IN"}
    r = listen(ticket)                                              # a silence is no error here
    assert r.status_code == 200 and r.json()["transcript"] == ""
    assert listen(ticket).status_code == 429
    assert not any(key[0] == cid for key in api._stt_used)          # counted apart from the learners' answers


def test_only_a_few_recordings_are_read_at_a_time_and_the_rest_are_asked_to_type(world, monkeypatch):
    monkeypatch.setattr(api, "STT_AT_ONCE", 2)
    monkeypatch.setattr(api, "STT_WAIT_SECONDS", 0.2)
    heard = []

    async def transcribe(audio, mime, **kw):
        heard.append(api._stt_busy)
        if len(heard) == 2:
            raise RuntimeError("the decoder fell over")
        return stt.SpeechToTextResult(transcript="yes", language="en-IN", duration_seconds=1.0, input_bytes=len(audio),
                                      transcode_note="transcoded", provider_called=True)
    monkeypatch.setattr(api.stt, "transcribe_audio", transcribe)
    monkeypatch.setattr(api, "SarvamService", lambda: None)
    _, ss, _ = scheduled(world)
    cid = _live_class(world, ss, "amit")
    url = f"/tutor-class/v1/classes/{ss}/speech-to-text"
    clip = {"file": ("answer.webm", b"\x1aE\xdf\xa3" + b"0" * 2000, "audio/webm")}

    monkeypatch.setattr(api, "_stt_busy", 2)                        # two recordings are being read right now
    t0 = time.monotonic()
    r = world.as_learner("amit").post(url, files=clip)
    assert r.status_code == 429 and reason(r) == "voice_busy" and 0.15 <= time.monotonic() - t0 < 2.0
    assert heard == [] and api._stt_busy == 2
    assert api._stt_used[(cid, "amit")] == 0                        # never read: not one of the learner's
    monkeypatch.setattr(api, "_stt_busy", 1)                        # one place is free
    assert world.client.post(url, files=clip).status_code == 200 and heard == [2] and api._stt_busy == 1
    assert world.client.post(url, files=clip).status_code == 500    # a recording that could not be read ...
    assert api._stt_busy == 1                                       # ... gives its place back all the same
    assert world.client.post(url, files=clip).status_code == 200 and api._stt_used[(cid, "amit")] == 3


def test_what_a_class_teaches_can_be_changed_until_it_begins_and_not_while_it_is_given(world):
    ls, ss, slides = scheduled(world)
    with world.scratch() as db:
        other = make_lesson(db)[0]
    url = f"/tutor-class/v1/setup/{ls}"
    assert world.as_staff().get(url).json()["locked"] is False
    cid = world.as_learner("amit").post(f"/tutor-class/v1/classes/{ss}/join").json()["class"]["id"]
    # people are waiting for the bell: the lesson can still be changed (the class is planned again from it)
    r = world.as_staff().put(url, json={"slide_ids": [other]})
    assert r.status_code == 200 and r.json()["slide_ids"] == [other] and r.json()["locked"] is False
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})       # the class begins
    assert world.client.get(url).json()["locked"] is True
    r = world.client.put(url, json={"slide_ids": slides})
    assert r.status_code == 409 and r.json()["detail"] == {
        "reason": "started", "message": "This class has already begun, so its lessons can no longer be changed."}
    with world.scratch() as db:
        assert store.get_setup(db, ls)["slide_ids"] == [other]      # nothing was saved
    # once it is over the lessons can be picked again (for a class given again another day)
    store.save_final(cid, "pod-a", {"reason": "completed", "learners": []})
    r = world.client.put(url, json={"slide_ids": slides})
    assert r.status_code == 200 and r.json()["locked"] is False


# ── the learners' cameras and names ──────────────────────────────────────────

def test_the_camera_and_names_settings_are_kept_and_told_at_the_door_and_inside(world):
    ls, ss, slides = scheduled(world)
    url = f"/tutor-class/v1/setup/{ls}"
    before = world.as_staff().get(url).json()
    assert (before["camera"], before["show_names"]) == ("off", False)      # set up before there was a choice
    r = world.client.put(url, json={"slide_ids": slides, "camera": "required", "show_names": True})
    assert r.status_code == 200, r.text
    assert (r.json()["camera"], r.json()["show_names"]) == ("required", True)
    assert world.client.put(url, json={"slide_ids": slides, "camera": "always"}).status_code == 422
    world.client.put(url, json={"slide_ids": slides, "camera": "required", "show_names": True})
    # An admin app that does not know them (a page opened before they came) changes something else: they stay.
    r = world.client.put(url, json={"slide_ids": slides, "face": False})
    assert (r.json()["camera"], r.json()["show_names"]) == ("required", True)
    assert world.client.put(url, json={"slide_ids": slides, "show_names": False}).json()["show_names"] is False
    world.client.put(url, json={"slide_ids": slides, "camera": "required", "show_names": True})
    door = world.as_learner("amit").get(f"/tutor-class/v1/classes/{ss}/status").json()
    assert (door["camera"], door["show_names"]) == ("required", True)
    inside = world.client.post(f"/tutor-class/v1/classes/{ss}/join").json()["class"]
    assert (inside["camera"], inside["show_names"]) == ("required", True)


# ── questions answered in writing ────────────────────────────────────────────

def test_written_answers_are_off_unless_staff_choose_them_and_go_with_the_class(world):
    ls, ss, slides = scheduled(world)
    url = f"/tutor-class/v1/setup/{ls}"
    assert world.as_staff().get(url).json()["answers"] == "off"            # set up before there was a choice
    for mode in ("auto", "draft", "off"):
        r = world.client.put(url, json={"slide_ids": slides, "answers": mode})
        assert r.status_code == 200 and r.json()["answers"] == mode == world.client.get(url).json()["answers"], r.text
    assert world.client.put(url, json={"slide_ids": slides, "answers": "always"}).status_code == 422
    assert world.client.put(url, json={"slide_ids": slides}).json()["answers"] == "off"
    world.client.put(url, json={"slide_ids": slides, "answers": "auto"})
    assert world.client.put(url, json={"slide_ids": slides}).json()["answers"] == "auto"     # an older admin app leaves it as it was
    world.as_learner("amit").post(f"/tutor-class/v1/classes/{ss}/join")
    with world.scratch() as db:
        row = store.class_by_schedule(db, ss)
    assert row["config"]["answers"] == "auto" and runner.class_config(row).answers == "auto"
    assert runner.class_config(row).recorded is True                       # she may say that it is
    assert runner.class_config({**row, "config": {**row["config"], "answers": "always", "record": False}}).answers == "off"


def test_the_report_after_a_class_keeps_a_private_message_with_those_who_run_it(world):
    ls, ss, _ = scheduled(world)
    amit, bela = (world.as_learner(u).post(f"/tutor-class/v1/classes/{ss}/join").json()["identity"] for u in ("amit", "bela"))
    with world.scratch() as db:
        cid = store.class_by_schedule(db, ss)["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})
    url = f"/tutor-class/v1/classes/{ss}"
    assert world.as_learner("amit").get(f"{url}/my-report").json()["asked"] == []      # still on: nothing is kept yet

    row = lambda i, text_, by, name, **more: {"id": i, "text": text_, "by": by, "by_name": name, "votes": 0, "answered": False, "same": [], **more}
    store.save_final(cid, "pod-a", {"reason": "completed", "learners": [
        {"identity": i, "name": n, "points": 0, "rank": 1, "of": 2} for i, n in ((amit, "Amit"), (bela, "Bela"))], "doubts": [
        row("d1", "what is a force", amit, "Amit", answered=True, answer="A push or a pull.", answer_by="ai", part="Push and pull"),
        row("d2", "why do things fall", bela, "Bela", same=[amit]),
        row("d3", "my uncle hits me", amit, "Amit", full_name="Amit Shah", care=True, held=True, care_by="Asha"),
        row("d4", "good morning", bela, "Bela", chat=True, held=True)]})
    mine = world.client.get(f"{url}/my-report").json()["asked"]
    # What is said of a question never says that somebody else asked it, and a private message is not in the list.
    assert mine == [
        {"text": "what is a force", "answered": True, "answer": "A push or a pull.", "by": "ai", "name": None, "part": "Push and pull"},
        {"text": "why do things fall", "answered": False, "answer": None, "by": None, "name": None, "part": None}]
    assert [a["text"] for a in world.as_learner("bela").get(f"{url}/my-report").json()["asked"]] == ["why do things fall"]

    def report(**who):
        got = world.as_staff(**who).get(f"{url}/report").json()
        assert [d["id"] for d in got["doubts"]] == ["d1", "d2"] and got["chat"] == 1
        assert amit not in json.dumps(got) and bela not in json.dumps(got) and "same" not in got["doubts"][1]
        return got["private"]
    kept = {"n": 1, "items": [{"id": "d3", "text": "my uncle hits me", "by_name": "Amit Shah", "answer": None, "answer_name": None, "care_by": "Asha"}]}
    assert report() == kept                                                 # teacher-1 set this class up
    other = report(user="teacher-9")
    assert other == {"n": 1, "items": None}                                 # another teacher: that there is one, not what it says
    assert "uncle" not in world.client.get(f"{url}/report").text
    world.caller = api.Caller(INSTITUTE, "boss", ["ADMIN"], "The Head")
    assert world.client.get(f"{url}/report").json()["private"] == kept
    world.caller = api.Caller(INSTITUTE, "someone", ["ACCOUNTANT"], "The Accountant")       # a role of the institute's own
    assert world.client.get(f"{url}/report").json()["private"]["items"] is None
    # Who was there to run the class reads it: on the dashboard, and from the class screen with their ticket.
    with world.scratch() as db:
        store.seat_for(db, class_id=cid, user_id="teacher-9", name="Ravi", staff=True, assistant=True)
        db.commit()
    assert report(user="teacher-9") == kept
    ticket = world.client.post(f"{url}/assist-ticket").json()["ticket"]
    assert world.client.post("/tutor-class/v1/assist/report", json={"ticket": ticket}).json()["private"] == kept


@pytest.mark.parametrize("begun", [True, False])
def test_a_private_message_is_in_the_report_while_the_class_is_still_on(world, begun):
    """Whoever set the class up is told of it, and is turned away at the door when others are its assistants."""
    ls, ss, slides = scheduled(world)
    world.as_staff().put(f"/tutor-class/v1/setup/{ls}", json={"slide_ids": slides, "assistants": ["teacher-7"], "answers": "auto"})
    amit = world.as_learner("amit").post(f"/tutor-class/v1/classes/{ss}/join").json()["identity"]
    with world.scratch() as db:
        cid = store.class_by_schedule(db, ss)["id"]
    url = f"/tutor-class/v1/classes/{ss}"
    r = world.as_staff().post(f"{url}/assist-ticket")
    assert r.status_code == 403 and reason(r) == "not_assigned"
    assert world.client.get(f"{url}/report").json()["private"] == {"n": 0, "items": None}      # nothing saved yet

    board = DoubtBoard()
    board.add(amit, "Amit", "what is a force", now_ms=1000)
    board.add(amit, "Amit", "my uncle hits me", now_ms=2000).care = True
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000) if begun else None, "doubts": board.dump()})
    got = world.client.get(f"{url}/report").json()
    assert got["state"] == ("live" if begun else "open")
    assert got["private"] == {"n": 1, "items": [
        {"id": "d2", "text": "my uncle hits me", "by_name": "Amit", "answer": None, "answer_name": None, "care_by": None}]}
    assert (got["doubts"], got["chat"]) == ([], 0) and amit not in json.dumps(got)      # the others: when it is over
    assert world.as_learner("amit").get(f"{url}/my-report").json()["asked"] == []
    assert world.as_staff(user="teacher-9").get(f"{url}/report").json()["private"] == {"n": 1, "items": None}
    store.end_unstartable(cid, "pod-a", "error")                      # closed, and nobody could write its ending
    after = world.as_staff().get(f"{url}/report").json()
    assert after["private"] == got["private"]
    # The other questions are there now as well, for staff and for whoever asked them; none of what is kept for the class itself.
    assert [(d["text"], d["waiting"]) for d in after["doubts"]] == [("what is a force", True)] and amit not in json.dumps(after)
    assert not {"by", "same", "others", "reply", "alerted_ms"} & set(after["doubts"][0])
    mine = world.as_learner("amit").get(f"{url}/my-report").json()["asked"]
    assert mine == [{"text": "what is a force", "answered": False, "answer": None, "by": None, "name": None, "part": None}]


def test_an_assistant_assigned_to_a_class_may_read_its_private_messages(world):
    ls, ss, slides = scheduled(world)
    world.as_staff().put(f"/tutor-class/v1/setup/{ls}", json={"slide_ids": slides, "assistants": ["teacher-7"]})
    amit = world.as_learner("amit").post(f"/tutor-class/v1/classes/{ss}/join").json()["identity"]
    with world.scratch() as db:
        cid = store.class_by_schedule(db, ss)["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_final(cid, "pod-a", {"reason": "completed", "learners": [], "doubts": [
        {"id": "d1", "text": "help me", "by": amit, "by_name": "Amit", "care": True}]})
    url = f"/tutor-class/v1/classes/{ss}/report"
    assert world.as_staff(user="teacher-7").get(url).json()["private"]["items"][0]["text"] == "help me"
    # Someone who only looked in is staff like any other.
    with world.scratch() as db:
        store.seat_for(db, class_id=cid, user_id="teacher-8", name="Ravi", staff=True, assistant=False)
        db.commit()
    assert world.as_staff(user="teacher-8").get(url).json()["private"] == {"n": 1, "items": None}
    # A class from before private messages were kept apart has none.
    _, before, _ = scheduled(world)
    world.as_learner("amit").post(f"/tutor-class/v1/classes/{before}/join")
    with world.scratch() as db:
        old = store.class_by_schedule(db, before)["id"]
    assert store.claim(old, "pod-a", 45)
    store.save_final(old, "pod-a", {"reason": "completed", "learners": [], "doubts": [{"id": "d1", "text": "Why?", "by": "x", "by_name": "B"}]})
    got = world.as_staff(user="teacher-8").get(f"/tutor-class/v1/classes/{before}/report").json()
    assert got["private"] == {"n": 0, "items": None} and got["chat"] == 0 and got["doubts"] == [{"id": "d1", "text": "Why?", "by_name": "B"}]
