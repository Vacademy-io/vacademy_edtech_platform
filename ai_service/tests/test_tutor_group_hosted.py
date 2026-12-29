"""Group AI class inside a Vacademy Meet (BigBlueButton) meeting.

Everyone comes with the ticket the meeting gave them; people speak and show
themselves in the meeting, so nobody's pass carries a microphone here. Two
kinds: a person teaches and the AI teacher helps (she never speaks unless
called), or the AI teacher gives the class. Checked on the fake room with a
virtual clock, and on a REAL Postgres for the web endpoints (skipped unless
AI_LIMITS_PG_URL is set)."""
import json
import time
from datetime import timedelta
from types import SimpleNamespace

import jwt
import pytest
from sqlalchemy import text

from app.routers import tutor_class as api
from app.services.tutor.group import engine as eng
from app.services.tutor.group import lessons, lines, runner, store, tokens
from test_tutor_group_api import SECRET, Session, reason, scheduled, world  # noqa: F401 - fixtures
from test_tutor_group_assistant import FIRST, SECOND, CuttableRoom, _class, _everyone_answers
from test_tutor_group_class import FakeBrain, FakeStore, _cfg, _join, _run
from tutor_group_pg_helpers import BATCH, INSTITUTE, OTHER_INSTITUTE, make_lesson, make_session

SERVICE = "service-token-1"
BACK = lines.say("back_to_teacher", "en")
V1 = "/tutor-class/v1"


def _do(e, action, **more):
    async def go():
        await e.on_message("s-run", {"type": "control", "action": action, **more})
    return go


# ── a person teaches in the meeting, the AI teacher helps ────────────────────

@pytest.mark.asyncio
async def test_a_class_a_person_leads_in_a_meeting_begins_in_silence_when_they_come():
    room, _store, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0, starts_at_ms=30 * 60_000)
    await _join(e, 3)
    phases = []

    async def note():
        phases.append((e.phase, e._waiting, e.started_ms))
    room.at(20 * 60_000, note)                                   # twenty minutes with learners only
    room.at(20 * 60_000 + 1000, lambda: e.on_join("s-run", "Asha Rao", staff=True))
    room.at(20 * 60_000 + 5000, note)                            # ten minutes before its bell: the meeting is on, so it is on
    room.at(21 * 60_000, _do(e, "end"))
    summary = await _run(e, room)
    assert phases[0] == (eng.LOBBY, True, None)
    assert phases[1][0] == eng.TEACHING and phases[1][1] is False and phases[1][2] is not None
    assert room.spoken == [] and room.begun == []                # not a word of hers, not even a goodbye
    assert summary["reason"] == "ended_by_leader"


@pytest.mark.asyncio
async def test_she_never_gives_a_meetings_class_by_herself_when_its_teacher_does_not_come():
    room, _store, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0, starts_at_ms=1000)
    await _join(e, 3)
    room.at(50 * 60_000, lambda: e.on_leave("u0"))
    room.at(50 * 60_000, lambda: e.on_leave("u1"))
    room.at(50 * 60_000, lambda: e.on_leave("u2"))
    summary = await _run(e, room)
    assert room.spoken == [] and summary["reason"] == "nobody_came" and summary["started_ms"] is None


@pytest.mark.asyncio
async def test_the_class_goes_on_while_the_teachers_panel_is_shut_and_she_comes_when_called():
    room, _store, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    still = []

    async def look():
        still.append((e.standing_still, e.phase))
    room.at(10_000, lambda: e.on_leave("s-run"))
    room.at(30 * 60_000, look)                                   # half an hour without the panel
    room.at(31 * 60_000, lambda: e.on_join("s-run", "Asha Rao", staff=True))
    room.at(32 * 60_000, _do(e, "call", what="step", topic=0, step=0))
    room.at(40 * 60_000, _do(e, "end"))
    summary = await _run(e, room)
    assert still == [(True, eng.TEACHING)]                       # nobody is charged for it either
    assert room.spoken == [FIRST, SECOND, BACK]
    assert summary["reason"] == "ended_by_leader"


def _bare(**cfg):
    room, kept = CuttableRoom(), FakeStore()
    e = eng.ClassEngine(lessons.open_lesson("Optics", "en"), _cfg(guesses=False, hosted=True, led=True, start_wait_seconds=600,
                                                                 leader_gone_seconds=0, title="Optics", **cfg),
                        room, brain=FakeBrain(), store=kept)
    return room, kept, e


@pytest.mark.asyncio
async def test_with_nothing_prepared_the_teacher_can_still_put_questions_and_nothing_else_is_offered():
    room, kept, e = _bare()
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    room.at(5_000, _do(e, "call", what="topic", topic=0))
    room.at(6_000, _do(e, "call", what="step", topic=0, step=0))
    room.at(7_000, _do(e, "call", what="rest"))
    room.at(10_000, _do(e, "ask_now", prompt="Which bends light?", options=["Mirror", "Lens"], correct=1))
    room.at(120_000, _do(e, "end"))
    summary = await _run(e, room)
    refused = [m["reason"] for m in room.to("s-run", "control_refused")]
    assert refused == ["bad_topic", "bad_topic", "nothing_left"]
    assert [q["prompt"] for q in room.all("quiz_open")] == ["Which bends light?"]
    assert summary["questions"] == 1 and [p["correct"] for p in summary["learners"]] == [1, 1, 1]
    assert room.to("s-run", "desk")[-1]["outline"] == [] and room.to("s-run", "desk")[-1]["more_to_teach"] is False
    assert all(o["topics"] == [] for o in room.to("s-run", "outline"))
    assert room.spoken == [] and kept.final is not None            # the teacher reads their own question out


@pytest.mark.asyncio
async def test_a_question_she_is_not_called_for_is_silent_free_and_stays_up_long_enough():
    room, _store, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    during = []

    async def look():
        during.append((e.phase, e.standing_still))
    room.at(10_000, _do(e, "ask_now", prompt="Which pulls?", options=["Push", "Gravity"], correct=1))
    room.at(10_500, look)
    room.at(18_000, look)
    room.at(60_000, _do(e, "call", what="quiz", topic=0, step=0))
    room.at(200_000, _do(e, "end"))
    await _run(e, room)
    assert during == [(eng.QUIZ, True), (eng.REVEAL, True)]
    # Called for a question of the lesson she does read it out, and hands back.
    assert room.spoken and room.spoken[-1] == BACK


@pytest.mark.asyncio
async def test_with_nothing_prepared_a_raised_question_can_be_answered_aloud_and_the_class_can_change_servers():
    room, kept, e = _bare()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.at(3_000, lambda: e.on_message("u0", {"type": "doubt", "text": "What is a lens?"}))
    room.at(30_000, _do(e, "call", what="questions"))
    room.at(120_000, lambda: e.suspend())
    out = await _run(e, room)
    assert out.get("suspended") is True
    assert lines.say("doubts_intro", "en") in room.spoken and room.spoken[-1] == BACK
    state = kept.checkpoints[-1]
    again = eng.ClassEngine(lessons.open_lesson("Optics", "en"), e.cfg, CuttableRoom(), brain=FakeBrain(), store=FakeStore(), resume=state)
    assert again._led is True and again.started_ms is not None


def test_what_she_is_told_of_a_meetings_class_claims_nothing_about_recordings():
    _room, _kept, e = _bare(answers="auto")
    facts = " ".join(e.answers.about())
    assert "recorded" not in facts and "Nothing was prepared" in facts and "step by step" not in facts


# ── tickets ──────────────────────────────────────────────────────────────────

def _ticket(role="learner", user="amit", schedule="sched-1", institute=INSTITUTE, name="Amit Shah", token=SERVICE, **kw):
    return tokens.hosted_ticket(token, schedule_id=schedule, institute_id=institute, user_id=user, name=name, role=role, **kw)


def test_a_ticket_is_read_only_when_it_is_whole_in_time_and_signed_with_an_accepted_value():
    good = _ticket()
    assert tokens.read_hosted_ticket([SERVICE], good) == {
        "user_id": "amit", "schedule_id": "sched-1", "institute_id": INSTITUTE, "role": "learner", "name": "Amit Shah"}
    assert tokens.read_hosted_ticket(["new-value", SERVICE], good) is not None      # while the shared value is being changed
    assert tokens.read_hosted_ticket(["new-value", None, ""], good) is None
    assert tokens.read_hosted_ticket([], good) is None
    assert tokens.read_hosted_ticket([SERVICE], _ticket(ttl_seconds=-5)) is None
    assert tokens.read_hosted_ticket([SERVICE], _ticket(role="admin")) is None
    assert tokens.read_hosted_ticket([SERVICE], _ticket(user="")) is None
    head, body, sig = good.split(".")
    assert tokens.read_hosted_ticket([SERVICE], f"{head}.{_ticket(role='staff').split('.')[1]}.{sig}") is None
    for junk in (None, 5, "", "x", "a.b.c", good + "x" * 3000):
        assert tokens.read_hosted_ticket([SERVICE], junk) is None
    # Neither kind of ticket passes for the other.
    assert tokens.read_assist_ticket(b"platform", good) is None
    assert tokens.read_hosted_ticket([SERVICE], tokens.assist_ticket(
        b"platform", schedule_id="s", institute_id="i", user_id="u", name="n")) is None


def test_a_ticket_made_by_the_meetings_service_is_read_here():
    """The same words are in admin_core's BbbAiClassTokenServiceTest: both sides must agree on them."""
    made = ("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
            "eyJhdWQiOiJhaS1jbGFzcy1ob3N0ZWQiLCJzdWIiOiJ1c2VyLTEiLCJjbHMiOiJzY2hlZC0xIiwiaW5zIjoiaW5zdC0xIiwicm9sZSI6InN0YWZmIiwi"
            "bmFtZSI6IkFzaGEgUmFvIiwiaWF0IjoxNzk4NTg4ODAwLCJleHAiOjQxMDI0NDQ4MDB9.")
    signed = made + _vector_signature(made[:-1])
    assert tokens.read_hosted_ticket(["shared-secret"], signed) == {
        "user_id": "user-1", "schedule_id": "sched-1", "institute_id": "inst-1", "role": "staff", "name": "Asha Rao"}


def _vector_signature(signed_part):
    import base64
    import hashlib
    import hmac
    key = hmac.new(b"shared-secret", b"ai-class-hosted", hashlib.sha256).digest()
    return base64.urlsafe_b64encode(hmac.new(key, signed_part.encode(), hashlib.sha256).digest()).rstrip(b"=").decode()


# ── the web endpoints ────────────────────────────────────────────────────────

@pytest.fixture
def meet(world, monkeypatch):  # noqa: F811
    settings = SimpleNamespace(internal_service_token=SERVICE, internal_service_token_accept=None,
                               jwt_secret_key=api.get_settings().jwt_secret_key)
    monkeypatch.setattr(api, "get_settings", lambda: settings)
    world.settings_used = settings
    return world


def in_meeting(world, *, lead="person", options=None, slides=None, link_type="BBB_MEETING", **kwargs):  # noqa: F811
    with world.scratch() as db:
        if slides is None:
            slides = [make_lesson(db)[0]]
        ls, ss = make_session(db, link_type=link_type, **kwargs)
        store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=slides, package_session_id=BATCH, language=None,
                         options={"host": "bbb", **({"lead": "person"} if lead == "person" else {}), **(options or {})}, user_id="teacher-1")
    return ls, ss, slides


def _post(world, path, **body):  # noqa: F811
    return world.client.post(f"{V1}{path}", json=body)


def test_everyone_in_the_meeting_comes_in_with_their_ticket_and_nobody_can_send_sound_or_pictures(meet):
    _ls, ss, _slides = in_meeting(meet)
    meet.caller = None                                           # nobody is signed in here
    for role, user, seat in (("staff", "host-9", "assistant"), ("learner", "guest-77", "learner")):
        ticket = _ticket(role, user, ss, name="Some One")
        state = _post(meet, "/hosted/status", ticket=ticket).json()
        assert state["state"] == "open" and state["role"] == seat and state["host"] == "bbb" and state["led"] is True
        got = _post(meet, "/hosted/join", ticket=ticket)
        assert got.status_code == 200, got.text
        body = got.json()
        assert body["role"] == seat and body["name"] == "Some One" and body["class"]["host"] == "bbb"
        assert body["class"]["camera"] == "off" and body["class"]["recorded"] is False
        grant = jwt.decode(body["room"]["token"], SECRET, algorithms=["HS256"], options={"verify_aud": False})["video"]
        assert grant["canPublish"] is False and grant["canPublishData"] is True
    with meet.scratch() as db:
        row = store.class_by_schedule(db, ss)
        assert store.staff_in(db, row["id"]) == ["host-9"]
        cfg = runner.class_config(row)
    assert cfg.hosted and cfg.led and cfg.leader_gone_seconds == 0 and cfg.start_wait_seconds > 0


def test_a_learners_ticket_opens_nothing_that_is_for_staff(meet):
    _ls, ss, _slides = in_meeting(meet)
    learner, staff = _ticket("learner", "amit", ss), _ticket("staff", "host-9", ss)
    assert _post(meet, "/hosted/join", ticket=learner).status_code == 200
    for call in ("status", "join", "report", "replay"):
        got = _post(meet, f"/assist/{call}", ticket=learner)
        assert got.status_code == 401 and reason(got) == "bad_ticket", call
    heard = meet.client.post(f"{V1}/assist/listen", data={"ticket": learner}, files={"file": ("a.webm", b"x", "audio/webm")})
    assert heard.status_code == 401
    assert _post(meet, "/assist/join", ticket=staff).json()["role"] == "assistant"
    assert _post(meet, "/assist/report", ticket=staff).status_code == 200


def test_a_ticket_is_good_for_its_own_class_and_only_for_one_in_a_meeting(meet):
    _ls, ss, _slides = in_meeting(meet)
    _ls2, ordinary, _s = scheduled(meet)
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", ordinary))) == "not_found"
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", ss, institute=OTHER_INSTITUTE))) == "not_found"
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", ss, token="other"))) == "bad_ticket"
    meet.settings_used.internal_service_token, meet.settings_used.internal_service_token_accept = "next", f" {SERVICE} "
    assert _post(meet, "/hosted/join", ticket=_ticket("staff", "x", ss)).status_code == 200
    meet.settings_used.internal_service_token = None
    meet.settings_used.internal_service_token_accept = None
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", ss))) == "bad_ticket"
    # A meeting whose AI was never set up, and one of an institute that is not switched on.
    with meet.scratch() as db:
        _l, plain = make_session(db, link_type="BBB_MEETING")
    meet.settings_used.internal_service_token = SERVICE
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", plain))) == "not_found"
    meet.on.clear()
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", ss))) == "off"


def test_the_meeting_decides_when_a_class_in_it_is_on(meet):
    early = in_meeting(meet, starts_in=timedelta(hours=1))[1]
    late = in_meeting(meet, starts_in=timedelta(hours=-3), length=timedelta(minutes=40))[1]
    ai_early = in_meeting(meet, lead="ai", starts_in=timedelta(hours=1))[1]
    ai_late = in_meeting(meet, lead="ai", starts_in=timedelta(hours=-3), length=timedelta(minutes=40))[1]
    for ss in (early, late, ai_late):
        ticket = _ticket("staff", "host-9", ss)
        assert _post(meet, "/hosted/status", ticket=ticket).json()["can_join"] is True
        assert _post(meet, "/hosted/join", ticket=ticket).status_code == 200
    ticket = _ticket("staff", "host-9", ai_early)
    assert _post(meet, "/hosted/status", ticket=ticket).json()["state"] == "not_open"
    assert reason(_post(meet, "/hosted/join", ticket=ticket)) == "not_open"


def test_a_class_with_nothing_prepared_is_for_a_person_who_teaches_in_a_meeting(meet):
    with meet.scratch() as db:
        ls, ss = make_session(db, link_type="BBB_MEETING")
    client = meet.as_staff()
    assert client.put(f"{V1}/setup/{ls}", json={"agenda": [], "lead": "person"}).status_code == 422      # not on our own screen
    assert client.put(f"{V1}/setup/{ls}", json={"agenda": [], "host": "bbb"}).status_code == 422          # she has nothing to teach
    assert client.put(f"{V1}/setup/{ls}", json={"agenda": [], "host": "zoom", "lead": "person"}).status_code == 422
    got = client.put(f"{V1}/setup/{ls}", json={"agenda": [], "host": "bbb", "lead": "person", "answers": "auto", "language": "hi",
                                               "camera": "required", "show_names": True})
    assert got.status_code == 200, got.text
    view = got.json()
    assert (view["host"], view["lead"], view["ready"], view["language"], view["answers"]) == ("bbb", "person", True, "hi", "auto")
    assert (view["camera"], view["show_names"], view["record"], view["estimate"]["minutes"]) == ("off", False, False, 0)
    body = _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss)).json()
    assert body["class"]["open"] is True and body["class"]["led"] is True
    with meet.scratch() as db:
        lesson = runner._load_lesson(store.class_by_schedule(db, ss))
    assert lesson.total_concepts == 0 and lesson.slide_title == "Forces and motion"


def test_taking_the_ai_out_of_a_meeting_leaves_other_classes_alone(meet):
    ls, ss, _slides = in_meeting(meet)
    ordinary = scheduled(meet)[0]
    client = meet.as_staff()
    assert client.delete(f"{V1}/setup/{ordinary}").json() == {"removed": False}
    assert client.get(f"{V1}/setup/{ordinary}").status_code == 200
    assert meet.as_staff(institute=OTHER_INSTITUTE).delete(f"{V1}/setup/{ls}").status_code == 404
    assert meet.as_staff().delete(f"{V1}/setup/{ls}").json() == {"removed": True}
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "x", ss))) == "not_found"
    assert client.delete(f"{V1}/setup/{ls}").json() == {"removed": False}


@pytest.mark.asyncio
async def test_whoever_hosts_the_meeting_is_told_of_a_learner_in_trouble(meet, monkeypatch):
    _ls, ss, _slides = in_meeting(meet)
    _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss))
    _post(meet, "/hosted/join", ticket=_ticket("learner", "amit", ss))
    told = []

    async def alert(institute, people, *a, **kw):
        told.append(people)
        return True
    monkeypatch.setattr(runner.staff_notify, "system_alert", alert)
    with meet.scratch() as db:
        row = store.class_by_schedule(db, ss)
    assert await runner._alert_staff(row) is True
    assert told == [["host-9", "teacher-1"]]


def test_a_learners_voice_answer_goes_with_their_ticket(meet, monkeypatch):
    _ls, ss, _slides = in_meeting(meet)
    ticket = _ticket("learner", "amit", ss)
    _post(meet, "/hosted/join", ticket=ticket)

    def clip():
        return meet.client.post(f"{V1}/hosted/speech-to-text", data={"ticket": ticket}, files={"file": ("a.webm", b"abc", "audio/webm")})
    assert reason(clip()) == "not_started"

    async def read(row, caller, file, **kw):
        return "a push", "en-IN"
    monkeypatch.setattr(api, "_read_clip", read)
    monkeypatch.setattr(api, "_member_class", lambda caller, schedule_id, open_only: {"id": "c", "status": store.LIVE, "user": caller.user_id})
    assert clip().json() == {"transcript": "a push", "language": "en-IN"}


def test_a_ticket_lasts_longer_than_any_class():
    got = jwt.decode(_ticket(), options={"verify_signature": False})
    assert got["exp"] - time.time() > runner.MAX_CLASS_MINUTES * 60


def test_the_ai_in_a_meeting_has_a_switch_of_its_own(meet, monkeypatch):
    """Where only AI classes are on, nothing of a meeting's opens; AI classes themselves do not mind."""
    ls, ss, _slides = in_meeting(meet)
    staff, learner = _ticket("staff", "host-9", ss), _ticket("learner", "guest-77", ss)
    lists = {runner.SETTING_INSTITUTES: json.dumps([INSTITUTE]), runner.SETTING_MEETING_INSTITUTES: "[]"}
    monkeypatch.setattr(runner, "get_platform_setting", lambda key, default=None, db=None: lists[key])
    c = meet.as_staff()
    got = c.get(f"{V1}/availability").json()
    assert got["enabled"] is True and got["meeting"] is False
    body = {"agenda": [], "host": "bbb", "lead": "person"}
    assert reason(c.put(f"{V1}/setup/{ls}", json=body)) == "off"
    assert c.get(f"{V1}/setup/{ls}").json()["enabled"] is False
    for who in (staff, learner):
        assert reason(c.post(f"{V1}/hosted/status", json={"ticket": who})) == "off"
        assert reason(c.post(f"{V1}/hosted/join", json={"ticket": who})) == "off"
    lists[runner.SETTING_MEETING_INSTITUTES] = json.dumps([INSTITUTE])
    assert c.get(f"{V1}/availability").json()["meeting"] is True
    assert c.post(f"{V1}/hosted/status", json={"ticket": learner}).status_code == 200
    # The meeting's list alone is not enough: the class service itself is off.
    lists[runner.SETTING_INSTITUTES] = "[]"
    assert c.get(f"{V1}/availability").json() == {"enabled": False, "link_type": store.AI_CLASS_LINK_TYPE}
    assert reason(c.post(f"{V1}/hosted/status", json={"ticket": learner})) == "off"


def test_what_is_being_taught_is_not_taken_out_and_the_meetings_host_runs_it_whoever_was_named(meet):
    ls, ss, slides = in_meeting(meet)
    client = meet.as_staff()
    with meet.scratch() as db:
        options = {"host": "bbb", "lead": "person", "assistants": ["teacher-1"]}
        store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=slides, package_session_id=BATCH,
                         language=None, options=options, user_id="teacher-1")
    joined = _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss))
    assert joined.status_code == 200, joined.text
    with meet.scratch() as db:
        class_id = store.class_by_schedule(db, ss)["id"]
        assert store.staff_in(db, class_id) == ["host-9"]            # not the one who was named: whoever came to host
        db.execute(text("UPDATE tutor_class SET status = 'LIVE', started_at = now() WHERE id = :c"), {"c": class_id})
    refused = client.delete(f"{V1}/setup/{ls}")
    assert refused.status_code == 409 and reason(refused) == "started"
    assert client.get(f"{V1}/setup/{ls}").status_code == 200


def test_a_class_moved_to_another_platform_has_no_ai_in_it_any_more(meet):
    ls, ss, _slides = in_meeting(meet)
    assert _post(meet, "/hosted/status", ticket=_ticket("staff", "host-9", ss)).status_code == 200
    with meet.scratch() as db:
        db.execute(text("UPDATE live_session SET link_type = 'ZOOM_MEETING' WHERE id = :l"), {"l": ls})
        db.execute(text("UPDATE session_schedules SET link_type = 'ZOOM_MEETING' WHERE id = :s"), {"s": ss})
    assert reason(_post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss))) == "not_found"
