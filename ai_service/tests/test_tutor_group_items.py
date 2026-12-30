"""Group AI class: what a class does, written on the schedule screen.

A class's agenda mixes course lessons with topics ("teach this for 40
minutes") and quizzes (typed questions) written right there. Checked on a
REAL Postgres: what staff may write, how it is prepared, what a class is
allowed to be saved with, what the class then teaches, and who may run it.

Skipped unless AI_LIMITS_PG_URL is set (see tutor_group_pg_helpers).
"""
import json
import time

import jwt
import pytest
from fastapi import FastAPI
from fastapi.testclient import TestClient
from sqlalchemy import text

from app.db import db_dependency
from app.routers import tutor_class as api
from app.services.tutor import class_items, plan_compiler, plan_store, quiz_compiler
from app.services.tutor.group import billing, lessons, runner, store
from app.services.tutor.runtime.settings import TutorSettings
from tutor_group_pg_helpers import (BATCH, INSTITUTE, OTHER_INSTITUTE, make_lesson, make_session, new_id, scope,
                                    scratch_database)

SECRET = "s" * 40
PACKAGE = "pkg-1"

OUTLINE = """=== What a force is
## A force is a push or a pull
A force can start a thing moving, stop it, or change its direction. Example: kicking a ball.
Check: Which of these is a force? Options: A push | A colour | A smell. Answer: A push.

=== Gravity
## Gravity pulls things down
Everything near the Earth is pulled towards its centre at about 9.8 metres per second squared.
Check: What is g, in metres per second squared? Answer: 9.8.
"""


# ── what staff may write ─────────────────────────────────────────────────────

def test_a_topic_needs_something_to_teach_and_its_length_is_kept_within_bounds():
    with pytest.raises(class_items.Refused):
        class_items.clean_spec("topic", {"brief": "Intro"})
    spec = class_items.clean_spec("topic", {"brief": "  Introduce the course and what we will cover.  ", "minutes": 400,
                                            "audience": " Class 9 \n students ", "material": "x" * 50_000})
    assert spec["brief"] == "Introduce the course and what we will cover." and spec["minutes"] == class_items.TOPIC_MAX_MINUTES
    assert spec["audience"] == "Class 9 students" and len(spec["material"]) == 40_000
    assert class_items.clean_spec("topic", {"brief": "Teach photosynthesis well.", "minutes": 1})["minutes"] == class_items.TOPIC_MIN_MINUTES
    assert class_items.clean_spec("topic", {"brief": "Teach photosynthesis well.", "minutes": "40"})["minutes"] == 20
    assert [class_items.parts_wanted(m) for m in (5, 12, 40, 90)] == [1, 2, 8, 18]


def test_quiz_questions_are_tidied_and_the_right_option_keeps_its_place_when_blank_options_are_dropped():
    spec = class_items.clean_spec("quiz", {"questions": [
        {"stem": " What is  2 + 2? ", "options": ["3", "", "4", "  "], "correct": 2, "explanation": "Two pairs."},
        {"stem": "Name the force that pulls things down.", "answer": "Gravity"},
        {"stem": "Did you enjoy the class?", "options": ["Yes", "No"]},
    ]})
    q1, q2, q3 = spec["questions"]
    assert q1 == {"stem": "What is 2 + 2?", "options": ["3", "4"], "correct": 1, "answer": "", "explanation": "Two pairs."}
    assert (q2["options"], q2["correct"], q2["answer"]) == ([], None, "Gravity")
    assert (q3["options"], q3["correct"]) == (["Yes", "No"], None)           # no right answer: a poll
    for bad, says in (({"questions": []}, "at least one"), ({"questions": [{"stem": ""}]}, "Question 1 has no text"),
                      ({"questions": [{"stem": "Q", "options": ["only"]}]}, "Question 1 needs between"),
                      ({"questions": [{"stem": "Q", "options": ["Same", "same"]}]}, "same option twice"),
                      ({"questions": [{"stem": f"Q{i}"} for i in range(31)]}, "at most 30")):
        with pytest.raises(class_items.Refused) as err:
            class_items.clean_spec("quiz", bad)
        assert says in str(err.value)


def test_an_outline_is_read_into_parts_and_anything_else_is_turned_down_with_a_sentence():
    got = class_items.parse_outline(OUTLINE, wanted=2)
    assert [(p["n"], p["title"]) for p in got["parts"]] == [(1, "What a force is"), (2, "Gravity")]
    assert got["parts"][0]["notes"].startswith("## A force is a push or a pull") and "Check:" in got["parts"][1]["notes"]
    assert class_items.parse_outline("REJECT: That is not something to teach a class.", 2) == {
        "reject": "That is not something to teach a class."}
    assert "reject" in class_items.parse_outline("", 2) and "reject" in class_items.parse_outline("Sure! Here you go.", 2)
    assert "reject" in class_items.parse_outline("=== Too thin\n## One line\nShort.", 2)
    many = "\n".join(OUTLINE.split("\n\n")[0] + "\n" for _ in range(9))
    assert len(class_items.parse_outline(many, wanted=2)["parts"]) == 4      # a little over is kept, a lot is cut


def test_a_part_of_a_class_item_is_told_from_a_course_slide_by_its_id():
    sid = class_items.slide_id_for("item-1", 3)
    assert sid == "class:item-1:3" and class_items.is_item_slide(sid) and not class_items.is_item_slide("slide-1")
    assert class_items.split_slide_id(sid) == ("item-1", 3)
    assert class_items.split_slide_id("class:item-1:x") is None and class_items.split_slide_id("class::2") is None


# ── on a real database ───────────────────────────────────────────────────────

@pytest.fixture(scope="module")
def Session():
    factory = scratch_database()
    with factory() as s:
        s.execute(text("INSERT INTO package (id, package_name) VALUES (:p, 'Physics')"), {"p": PACKAGE})
        s.execute(text("INSERT INTO package_session (id, package_id) VALUES (:b, :p)"), {"b": BATCH, "p": PACKAGE})
        s.execute(text("INSERT INTO package_institute (package_id, institute_id) VALUES (:p, :i)"),
                  {"p": PACKAGE, "i": INSTITUTE})
        s.commit()
    yield factory
    factory.close()


class World:
    def __init__(self, client, scratch):
        self.client, self.scratch = client, scratch
        self.caller = None
        self.on = {INSTITUTE, OTHER_INSTITUTE}
        self.settings = TutorSettings(teacher_name="Asha", tts_provider="sarvam", languages=["en", "hi"])
        self.outlines, self.compiled = [], []
        self.outline, self.fail_parts = OUTLINE, set()

    def staff(self, user="teacher-1", institute=INSTITUTE, name="Meera Nair"):
        self.caller = api.Caller(institute, user, ["TEACHER"], name)
        return self.client

    def learner(self, user="amit"):
        self.caller = api.Caller(INSTITUTE, user, ["STUDENT"], None)
        return self.client


@pytest.fixture
def world(Session, monkeypatch):
    scratch = scope(Session)
    for module in (store, runner, api, class_items, plan_compiler):
        monkeypatch.setattr(module, "db_session", scratch)
    monkeypatch.setenv("LIVEKIT_URL", "wss://rtc.example")
    monkeypatch.setenv("LIVEKIT_API_KEY", "key")
    monkeypatch.setenv("LIVEKIT_API_SECRET", SECRET)
    monkeypatch.setattr(runner.bridge_proc, "available", lambda: True)
    api._plan_cache.clear()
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
    monkeypatch.setattr(class_items, "_settings", lambda institute_id: w.settings)
    monkeypatch.setattr(billing, "preflight", lambda db, institute_id, minutes: {"ok": True, "credits": 100.0, "balance": 5000.0, "minutes": minutes})
    monkeypatch.setattr(billing, "credits_per_minute", lambda db: 10.0)
    monkeypatch.setattr(api, "_prepare_rate", lambda db: 2.0)
    monkeypatch.setattr(api, "check_rate_limit", lambda key: None)
    monkeypatch.setattr(api, "slide_belongs_to_institute", lambda db, slide_id, institute_id: db.execute(text(
        "SELECT 1 FROM teaching_plan WHERE slide_id = :s AND institute_id = :i"), {"s": slide_id, "i": institute_id}).first() is not None)

    async def ensure(class_id):
        return True
    monkeypatch.setattr(runner, "ensure_running", ensure)

    # A topic is prepared by the model in real life: here its outline is the
    # one above, and each part's lesson is a small prepared plan.
    async def write_outline(item, *, model, user_id, job_id):
        w.outlines.append(item["id"])
        return class_items.parse_outline(w.outline, class_items.parts_wanted(item["spec"]["minutes"]))

    async def compile_part(item, slide_id, settings, user_id, job_id):
        if item["kind"] == class_items.QUIZ:
            return await real_compile(item, slide_id, settings, user_id, job_id)
        n = class_items.split_slide_id(slide_id)[1]
        if n in w.fail_parts:
            return {"type": "PLAN_ERROR", "error": "the model is away"}
        w.compiled.append(slide_id)
        with scratch() as db:
            if not plan_store.latest_plans_for_slides(db, [slide_id], ready_only=True):
                make_lesson(db, slide_id=slide_id, topics=1, concepts=2, institute=item["institute_id"])
        return {"type": "PLAN_READY"}
    real_compile = class_items._compile
    monkeypatch.setattr(class_items, "write_outline", write_outline)
    monkeypatch.setattr(class_items, "_compile", compile_part)
    return w


def prepared(world, item_id, *, tries=200):
    """Wait for a topic that is being prepared in the background of the test server."""
    for _ in range(tries):
        got = world.client.get(f"/tutor-class/v1/items/{item_id}").json()
        if got["status"] != "PREPARING":
            return got
        time.sleep(0.02)
    raise AssertionError("still preparing")


QUIZ = {"kind": "quiz", "title": "Warm-up quiz", "spec": {"questions": [
    {"stem": "What is a force?", "options": ["Energy", "A push or a pull", "Mass"], "correct": 1, "explanation": "It pushes or pulls."},
    {"stem": "Name the force that pulls things down.", "answer": "Gravity"},
    {"stem": "Did you revise last night?", "options": ["Yes", "No"]},
]}}
TOPIC = {"kind": "topic", "title": "Introduction to forces", "spec": {
    "brief": "Introduce forces: what a force is, and gravity. Keep it lively.", "minutes": 10, "audience": "Class 9"}}


def test_typed_questions_become_a_quiz_the_class_can_run_at_once_with_no_model(world):
    with world.client:
        r = world.staff().post("/tutor-class/v1/items", json=QUIZ)
        assert r.status_code == 200, r.text
        item = r.json()
        assert (item["status"], item["kind"], item["title"], item["revision"]) == ("READY", "quiz", "Warm-up quiz", 1)
        assert [p["ready"] for p in item["parts"]] == [True] and item["minutes"] >= 1 and world.outlines == []
        slide_id = item["parts"][0]["slide_id"]
        with world.scratch() as db:
            (_sid, plan), = lessons.ready_plans(db, [slide_id])
            plan_id = plan.id
            lesson = lessons.load(db, [slide_id], [plan_id])
        (topic,) = lesson.topics
        asked = [c for c in topic.concepts if c.has_check]
        assert [c.check["type"] for c in asked] == ["mcq", "open", "mcq"]
        assert asked[0].check["prompt"] == "What is a force?" and asked[0].check["options"] == ["Energy", "A push or a pull", "Mass"]
        assert asked[0].check["expected"] == "A push or a pull" and asked[1].check["expected"] == "Gravity"
        # the teacher only announces each question; the class reads it out as the timed question itself
        assert [c.narration("en") for c in asked] == ["Question 1.", "Question 2.", "Question 3."]
        assert all(not c.board_ops for c in asked)
        # the same questions saved again are not prepared again; changed ones are, as a new revision
        same = world.staff().put(f"/tutor-class/v1/items/{item['id']}", json=QUIZ).json()
        assert (same["revision"], same["status"]) == (1, "READY")
        changed = json.loads(json.dumps(QUIZ))
        changed["spec"]["questions"][0]["stem"] = "What do we call a push or a pull?"
        again = world.staff().put(f"/tutor-class/v1/items/{item['id']}", json=changed).json()
        assert (again["revision"], again["status"]) == (2, "READY")
        with world.scratch() as db:
            (_sid, plan2), = lessons.ready_plans(db, [slide_id])
            plan_id2 = plan2.id
            assert plan_id2 != plan_id
            assert lessons.load(db, [slide_id], [plan_id2]).topics[0].concepts[1].check["prompt"] == "What do we call a push or a pull?"


def test_a_quiz_that_cannot_be_asked_is_refused_with_a_sentence_and_only_staff_of_the_institute_can_write_one(world):
    with world.client:
        r = world.staff().post("/tutor-class/v1/items", json={"kind": "quiz", "title": "Q", "spec": {"questions": [
            {"stem": "Pick", "options": ["only one"]}]}})
        assert r.status_code == 422 and "Question 1 needs between" in r.json()["detail"]
        assert world.learner().post("/tutor-class/v1/items", json=QUIZ).status_code == 403
        item = world.staff().post("/tutor-class/v1/items", json=QUIZ).json()
        assert world.staff(institute=OTHER_INSTITUTE, user="them").get(f"/tutor-class/v1/items/{item['id']}").status_code == 404
        assert world.staff(institute=OTHER_INSTITUTE, user="them").put(f"/tutor-class/v1/items/{item['id']}", json=QUIZ).status_code == 404
        world.on = set()
        assert world.staff().post("/tutor-class/v1/items", json=QUIZ).status_code == 404       # switched off


def test_a_topic_is_outlined_once_and_prepared_part_by_part_and_a_failed_part_is_tried_again_alone(world):
    with world.client:
        world.fail_parts = {2}
        r = world.staff().post("/tutor-class/v1/items", json=TOPIC)
        assert r.status_code == 200, r.text
        assert r.json()["status"] in ("PREPARING", "FAILED") and r.json()["parts_wanted"] == 2
        item = prepared(world, r.json()["id"])
        assert item["status"] == "FAILED" and "1 of 2 parts" in item["error"]
        assert [(p["title"], p["ready"]) for p in item["parts"]] == [("What a force is", True), ("Gravity", False)]
        assert item["parts_ready"] == 1 and item["minutes"] is None and world.outlines == [item["id"]]
        # a class cannot be saved with it yet
        ls, _ss = make_ai_session(world)
        r = world.staff().put(f"/tutor-class/v1/setup/{ls}", json={"agenda": [{"kind": "topic", "item_id": item["id"]}]})
        assert r.status_code == 422 and "Introduction to forces is not prepared yet" in r.json()["detail"]

        world.fail_parts = set()
        world.staff().post(f"/tutor-class/v1/items/{item['id']}/prepare")
        item = prepared(world, item["id"])
        assert item["status"] == "READY" and item["parts_ready"] == 2 and item["minutes"] >= 2
        assert world.outlines == [item["id"]]                              # the outline was not paid for twice
        assert world.compiled.count(item["parts"][0]["slide_id"]) == 2     # asked again, and found already prepared
        # what the compiler is given for a part: where it sits in the class, who it is for, and its notes
        with world.scratch() as db:
            source = class_items.load_source(db, item["parts"][1]["slide_id"], INSTITUTE)
            assert class_items.load_source(db, item["parts"][1]["slide_id"], OTHER_INSTITUTE) is None
        assert source.kind == "document" and source.title == "Gravity"
        assert "part 2 of 2" in source.text and "do not greet" in source.text and "It is the last part" in source.text
        assert "The learners: Class 9." in source.text and "## Gravity pulls things down" in source.text
        assert "What a force is" in source.text                            # told what the other part covers


def test_a_brief_the_model_turns_down_is_shown_to_staff_with_its_reason(world):
    with world.client:
        world.outline = "REJECT: This asks for something a class should not be taught."
        item = prepared(world, world.staff().post("/tutor-class/v1/items", json=TOPIC).json()["id"])
        assert (item["status"], item["error"]) == ("REJECTED", "This asks for something a class should not be taught.")
        assert item["parts"] == [] and world.compiled == []


def make_ai_session(world, **kwargs):
    with world.scratch() as db:
        return make_session(db, **kwargs)


def test_a_class_is_saved_with_a_mixed_agenda_and_teaches_it_in_that_order(world):
    with world.client:
        quiz = world.staff().post("/tutor-class/v1/items", json=QUIZ).json()
        topic = prepared(world, world.staff().post("/tutor-class/v1/items", json=TOPIC).json()["id"])
        with world.scratch() as db:
            lesson_slide, _ = make_lesson(db)
        ls, ss = make_ai_session(world)
        agenda = [{"kind": "topic", "item_id": topic["id"]}, {"kind": "lesson", "slide_id": lesson_slide},
                  {"kind": "quiz", "item_id": quiz["id"]}, {"kind": "quiz", "item_id": quiz["id"]}]      # the same thing twice: once
        r = world.staff().put(f"/tutor-class/v1/setup/{ls}", json={
            "agenda": agenda, "assistants": ["teacher-2", "teacher-2", " "], "wait_for_assistant": True})
        assert r.status_code == 200, r.text
        saved = r.json()
        assert [(e["kind"], e.get("slide_id") or e["item_id"]) for e in saved["agenda"]] == [
            ("topic", topic["id"]), ("lesson", lesson_slide), ("quiz", quiz["id"])]
        assert saved["agenda"][0]["item"]["title"] == "Introduction to forces" and saved["agenda"][1]["ready"] is True
        topic_parts = [p["slide_id"] for p in topic["parts"]]
        assert saved["slide_ids"] == topic_parts + [lesson_slide, quiz["parts"][0]["slide_id"]]
        assert (saved["assistants"], saved["wait_for_assistant"], saved["ready"]) == (["teacher-2"], True, True)
        assert [l["title"] for l in saved["lessons"]][:2] == ["Introduction to forces: What a force is",
                                                               "Introduction to forces: Gravity"]
        assert saved["lessons"][-1]["title"] == "Warm-up quiz" and saved["estimate"]["minutes"] >= 4
        assert world.staff().get(f"/tutor-class/v1/setup/{ls}").json()["agenda"] == saved["agenda"]

        with world.scratch() as db:
            setup = store.get_setup(db, ls)
            plan = runner.plan_class(db, institute_id=INSTITUTE, live_session_id=ls, setup=setup)
            assert setup["options"]["agenda"][0] == {"kind": "topic", "item_id": topic["id"], "rev": 1}
        assert plan["config"]["slide_ids"] == saved["slide_ids"]
        assert (plan["config"]["assistants"], plan["config"]["wait_for_assistant"]) == (["teacher-2"], True)
        assert saved["lead"] == "ai" and plan["config"]["led"] is False

        # One of the assistants leads it instead: it waits for them, and may run as long as any class.
        led = world.staff().put(f"/tutor-class/v1/setup/{ls}", json={
            "agenda": agenda, "assistants": ["teacher-2"], "lead": "person"}).json()
        assert led["lead"] == "person"
        with world.scratch() as db:
            plan = runner.plan_class(db, institute_id=INSTITUTE, live_session_id=ls, setup=store.get_setup(db, ls))
        assert plan["config"]["led"] is True and plan["config"]["max_minutes"] == runner.MAX_CLASS_MINUTES
        cfg = runner.class_config({"id": "c", "title": "", "language": "en", "starts_at": None, "config": plan["config"]})
        assert cfg.led is True and cfg.start_wait_seconds == runner.ASSISTANT_WAIT_SECONDS
        # Nobody to lead it: the AI teacher does.
        alone = world.staff().put(f"/tutor-class/v1/setup/{ls}", json={"agenda": agenda, "lead": "person"}).json()
        assert alone["lead"] == "ai"

        # A topic changed after the class was saved is prepared again; until it is ready the class leaves it out
        # whole (never half a topic), and teaches the rest.
        world.fail_parts = {1}
        edited = json.loads(json.dumps(TOPIC))
        edited["spec"]["brief"] = "Introduce forces, friction and gravity."
        world.staff().put(f"/tutor-class/v1/items/{topic['id']}", json=edited)
        assert prepared(world, topic["id"])["status"] == "FAILED"
        with world.scratch() as db:
            plan = runner.plan_class(db, institute_id=INSTITUTE, live_session_id=ls, setup=store.get_setup(db, ls))
        assert plan["config"]["slide_ids"] == [lesson_slide, quiz["parts"][0]["slide_id"]]


def test_what_a_class_cannot_be_saved_with(world):
    with world.client:
        quiz = world.staff().post("/tutor-class/v1/items", json=QUIZ).json()
        theirs = world.staff(institute=OTHER_INSTITUTE, user="them").post("/tutor-class/v1/items", json=QUIZ).json()
        ls, _ss = make_ai_session(world)
        put = lambda body: world.staff().put(f"/tutor-class/v1/setup/{ls}", json=body)
        assert put({"agenda": []}).status_code == 422 and "add at least one thing" in put({"agenda": []}).json()["detail"]
        assert put({"slide_ids": []}).json()["detail"] == "Pick at least one lesson"         # the old screen's words
        assert put({"agenda": [{"kind": "quiz", "item_id": theirs["id"]}]}).status_code == 404     # another institute's
        assert put({"agenda": [{"kind": "topic", "item_id": quiz["id"]}]}).status_code == 404      # not that kind of thing
        assert put({"agenda": [{"kind": "lesson", "slide_id": quiz["parts"][0]["slide_id"]}]}).status_code == 404
        assert put({"agenda": [{"kind": "poem", "item_id": quiz["id"]}]}).status_code == 422
        many = [world.staff().post("/tutor-class/v1/items", json={**QUIZ, "title": f"Quiz {i}"}).json()["id"] for i in range(13)]
        r = put({"agenda": [{"kind": "quiz", "item_id": i} for i in many]})
        assert r.status_code == 422 and "at most 12 things" in r.json()["detail"]
        r = put({"agenda": [{"kind": "quiz", "item_id": quiz["id"]}], "assistants": [f"u{i}" for i in range(11)]})
        assert r.status_code == 422 and "at most 10 assistants" in r.json()["detail"]
        ok = put({"agenda": [{"kind": "quiz", "item_id": quiz["id"]}], "wait_for_assistant": True})
        assert ok.status_code == 200 and ok.json()["wait_for_assistant"] is False            # nobody to wait for


# ── who runs the class ───────────────────────────────────────────────────────

def test_once_it_is_over_any_of_the_staff_may_open_it_to_watch_it_again(world):
    with world.client:
        quiz = world.staff().post("/tutor-class/v1/items", json=QUIZ).json()
        ls, ss = make_ai_session(world)
        world.staff().put(f"/tutor-class/v1/setup/{ls}", json={"agenda": [{"kind": "quiz", "item_id": quiz["id"]}], "assistants": ["teacher-2"]})
        ask = lambda: world.staff(user="teacher-3").post(f"/tutor-class/v1/classes/{ss}/assist-ticket")  # noqa: E731
        assert ask().status_code == 403                                      # it is not made yet
        assert world.staff(user="teacher-2").post(f"/tutor-class/v1/classes/{ss}/join").status_code == 200
        with world.scratch() as db:
            class_id = store.class_by_schedule(db, ss)["id"]
        store.save_timeline(class_id, 10, 19, json.dumps([{"type": "snapshot", "t": 10}]))
        assert ask().status_code == 403                                      # it is on: only those who run it
        said = {"doubts": [{"id": "d1", "text": "help me", "by": "u_1", "by_name": "Amit", "care": True}]}
        with world.scratch() as db:
            db.execute(text("UPDATE tutor_class SET status = 'ENDED', started_at = now(), ended_at = now(), end_reason = 'completed', "
                            "summary_json = CAST(:s AS jsonb) WHERE id = :c"), {"c": class_id, "s": json.dumps(said)})
        assert world.learner().post(f"/tutor-class/v1/classes/{ss}/assist-ticket").status_code == 403
        r = ask()
        assert r.status_code == 200, r.text
        ticket = {"ticket": r.json()["ticket"]}
        world.caller = None
        status = world.client.post("/tutor-class/v1/assist/status", json=ticket).json()
        assert (status["state"], status["replay"], status["can_join"]) == ("ended", True, False)
        assert world.client.post("/tutor-class/v1/assist/replay", json=ticket).status_code == 200
        assert world.client.post("/tutor-class/v1/assist/join", json=ticket).status_code == 410
        # It opens nothing that was not theirs to read.
        assert world.client.post("/tutor-class/v1/assist/report", json=ticket).json()["private"] == {"n": 1, "items": None}
        with world.scratch() as db:
            db.execute(text("DELETE FROM tutor_class_timeline WHERE class_id = :c"), {"c": class_id})
        assert ask().status_code == 403                                      # nothing was kept of it to watch


def test_assigned_assistants_run_the_class_others_look_in_and_a_ticket_opens_it_without_a_sign_in(world):
    with world.client:
        quiz = world.staff().post("/tutor-class/v1/items", json=QUIZ).json()
        ls, ss = make_ai_session(world)
        world.staff().put(f"/tutor-class/v1/setup/{ls}", json={
            "agenda": [{"kind": "quiz", "item_id": quiz["id"]}], "assistants": ["teacher-2"], "wait_for_assistant": True})

        # someone not assigned gets no ticket, and coming in they only look in (never seen or heard)
        r = world.staff(user="teacher-1").post(f"/tutor-class/v1/classes/{ss}/assist-ticket")
        assert r.status_code == 403 and r.json()["detail"]["reason"] == "not_assigned"
        looking = world.staff(user="teacher-1").post(f"/tutor-class/v1/classes/{ss}/join").json()
        assert looking["role"] == "staff"
        assert jwt.decode(looking["room"]["token"], SECRET, algorithms=["HS256"])["video"]["canPublish"] is False
        assert world.learner().post(f"/tutor-class/v1/classes/{ss}/assist-ticket").status_code == 403

        got = world.staff(user="teacher-2", name="Asha Rao").post(f"/tutor-class/v1/classes/{ss}/assist-ticket").json()
        assert got["path"] == f"/ai-class-assist?c={ss}#t={got['ticket']}" and got["expires_in"] == 6 * 3600
        world.caller = None                                                 # the class screen is not signed in
        status = world.client.post("/tutor-class/v1/assist/status", json={"ticket": got["ticket"]}).json()
        assert (status["role"], status["can_join"], status["schedule_id"]) == ("assistant", True, ss)
        assert world.client.post("/tutor-class/v1/assist/status", json={"ticket": "not-a-ticket-at-all"}).status_code == 401
        r = world.client.post("/tutor-class/v1/assist/join", json={"ticket": got["ticket"]})
        assert r.status_code == 200, r.text
        seat = r.json()
        assert (seat["role"], seat["name"]) == ("assistant", "Asha Rao")
        grant = jwt.decode(seat["room"]["token"], SECRET, algorithms=["HS256"])["video"]
        assert grant["canPublish"] is True and grant["canPublishSources"] == ["camera", "microphone", "screen_share"]
        with world.scratch() as db:
            row = store.class_by_schedule(db, ss)
            assert store.seat_of(row["id"], seat["identity"]) == ("Asha Rao", True, True)
            assert store.seat_of(row["id"], looking["identity"]) == ("Meera Nair", True, False)
            assert runner.class_config(row).start_wait_seconds == runner.ASSISTANT_WAIT_SECONDS
        again = world.client.post("/tutor-class/v1/assist/join", json={"ticket": got["ticket"]}).json()
        assert again["identity"] == seat["identity"]                        # the same seat on coming back

        for bad in (got["ticket"][:-4] + "abcd", "not-a-ticket-at-all", seat["room"]["token"]):
            r = world.client.post("/tutor-class/v1/assist/join", json={"ticket": bad})
            assert r.status_code == 401 and r.json()["detail"]["reason"] == "bad_ticket"
