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
from app.services import platform_settings_service as settings
from app.services.tutor.group import engine as eng
from app.services.tutor.group import lessons, lines, runner, store, tokens
from app.services.tutor.group.doubts import DoubtBoard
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


@pytest.mark.asyncio
async def test_given_the_rest_of_the_lesson_in_a_meeting_she_hands_the_class_back_and_stays():
    room, _store, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    after = []

    async def look():
        after.append((e.phase, e._led, e.standing_still, e._more_to_teach()))
    room.at(5_000, _do(e, "call", what="rest"))
    room.at(4 * 60_000, look)                                    # well after the lesson's end: the teacher's class goes on
    room.at(4 * 60_000 + 5_000, _do(e, "call", what="rest"))    # nothing is left to give her
    room.at(4 * 60_000 + 10_000, _do(e, "call", what="step", topic=0, step=0))   # but she comes for a step, as before
    room.at(6 * 60_000, _do(e, "end"))
    summary = await _run(e, room)
    assert after == [(eng.TEACHING, True, True, False)]          # theirs again, and nobody is charged for her silence
    leds = [c["led"] for c in room.all("control")]
    assert False in leds and leds[-1] is True
    assert [m["reason"] for m in room.to("s-run", "control_refused")] == ["nothing_left"]
    # She says that it is theirs again, both times; the goodbye is the teacher's.
    assert room.spoken.count(BACK) == 2 and room.spoken[-1] == BACK and e._closing_line() not in room.spoken
    assert room.all("ended") and len(room.all("ended")) == 1
    assert summary["reason"] == "ended_by_leader" and summary["completed"] is True


def _noting(e, room, name, at):
    """Keeps when a step of the engine was done, by the room's clock."""
    real = getattr(e, name)

    async def noted(*args, **kwargs):
        out = await real(*args, **kwargs)
        at.setdefault(name, room.ms)
        return out
    setattr(e, name, noted)


@pytest.mark.asyncio
async def test_a_server_that_dies_right_after_she_gave_the_class_back_leaves_it_with_the_teacher():
    room, kept, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    at = {}
    _noting(e, room, "_back_to_person", at)
    room.at(5_000, _do(e, "call", what="rest"))
    room.at(6 * 60_000, _do(e, "end"))
    await _run(e, room)
    # Stored with the next beat, not a quarter of a minute later: until then a server that carries the class on would
    # take it for hers, speak over the teacher and ask for the meeting's main part again.
    saved = next(c for c in kept.checkpoints if c["saved_ms"] >= at["_back_to_person"])
    assert saved["led"] is True and saved["saved_ms"] - at["_back_to_person"] <= 1_000 * eng.PULSE_SECONDS + 500
    again = eng.ClassEngine(e.plan, e.cfg, CuttableRoom(), brain=FakeBrain(), store=FakeStore(), resume=saved)
    assert again._led is True and again._more_to_teach() is False


@pytest.mark.asyncio
async def test_a_server_that_dies_right_after_the_teacher_took_the_class_back_does_not_teach_on():
    room, kept, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    at = {}
    _noting(e, room, "_take_lead", at)
    room.at(5_000, _do(e, "call", what="rest"))
    room.at(21_000, _do(e, "lead"))                              # in the middle of what she gives
    room.at(2 * 60_000, _do(e, "end"))
    await _run(e, room)
    assert e._more_to_teach() is True                            # she was not at the lesson's end
    saved = next(c for c in kept.checkpoints if c["saved_ms"] >= at["_take_lead"])
    assert saved["led"] is True and saved["saved_ms"] - at["_take_lead"] <= 1_000 * eng.PULSE_SECONDS + 500
    assert eng.ClassEngine(e.plan, e.cfg, CuttableRoom(), brain=FakeBrain(), store=FakeStore(), resume=saved)._led is True


@pytest.mark.asyncio
async def test_calling_her_again_after_the_whole_lesson_was_given_leaves_it_given():
    room, _store, e = _class(hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    total, seen = e.plan.total_concepts, []

    async def look():
        seen.append((e.done, e.progress()["percent"]))
    # The teacher gave the first step themselves and has her give the rest from the second one.
    room.at(5_000, _do(e, "call", what="rest", topic=0, step=1))
    room.at(4 * 60_000, look)
    room.at(4 * 60_000 + 5_000, _do(e, "call", what="step", topic=0, step=1))    # one step once more
    room.at(5 * 60_000, look)
    room.at(6 * 60_000, _do(e, "end"))
    summary = await _run(e, room)
    assert seen == [(total, 100), (total, 100)]                  # what a person taught before her still counts
    assert summary["completed"] is True and summary["progress"]["percent"] == 100


@pytest.mark.asyncio
async def test_on_her_own_screen_the_rest_of_the_lesson_still_ends_the_class():
    room, _store, e = _class(led=True, leader_gone_seconds=0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    room.at(5_000, _do(e, "start"))
    room.at(8_000, _do(e, "call", what="rest"))
    summary = await _run(e, room)
    assert summary["reason"] == "completed" and room.all("control")[-1]["led"] is False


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
        "user_id": "amit", "schedule_id": "sched-1", "institute_id": INSTITUTE, "role": "learner", "name": "Amit Shah",
        "guest": False, "hide": []}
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
        "user_id": "user-1", "schedule_id": "sched-1", "institute_id": "inst-1", "role": "staff", "name": "Asha Rao",
        "guest": False, "hide": []}


def test_a_visitors_ticket_made_by_the_meetings_service_is_read_here():
    """Also in BbbAiClassTokenServiceTest (sharedVectorOfAVisitor)."""
    signed = ("eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9."
              "eyJhdWQiOiJhaS1jbGFzcy1ob3N0ZWQiLCJzdWIiOiJyZWctMSIsImNscyI6InNjaGVkLTEiLCJpbnMiOiJpbnN0LTEiLCJyb2xlIjoibGVhcm"
              "5lciIsIm5hbWUiOiJCZWxhIiwiZ3Vlc3QiOnRydWUsImhpZGUiOlsiY2xhc3MiLCJzdGFmZiJdLCJpYXQiOjE3OTg1ODg4MDAsImV4cCI6NDEw"
              "MjQ0NDgwMH0."
              "-7g3On0jvqgjDe6TwghyyCRetV9X56wNFYC8I68ZCrg")
    assert tokens.read_hosted_ticket(["shared-secret"], signed) == {
        "user_id": "reg-1", "schedule_id": "sched-1", "institute_id": "inst-1", "role": "learner", "name": "Bela",
        "guest": True, "hide": ["class", "staff"]}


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
    assert cfg.leader_gone_takes_back is False                   # it is that person's class: nobody goes on without them


def test_in_a_class_of_her_own_she_goes_on_when_whoever_took_it_over_is_gone():
    row = {"id": "c", "title": "Optics", "language": "en", "starts_at": None}
    in_meeting_, alone = (runner.class_config({**row, "config": {**more, "assistants": ["t"]}}) for more in ({"host": "bbb"}, {}))
    assert in_meeting_.hosted and in_meeting_.leader_gone_takes_back and in_meeting_.leader_gone_seconds == 300
    assert not alone.leader_gone_takes_back and alone.leader_gone_seconds == eng.ClassConfig.leader_gone_seconds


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
    early = in_meeting(meet, starts_in=timedelta(minutes=50))[1]
    late = in_meeting(meet, starts_in=timedelta(hours=-3), length=timedelta(minutes=40))[1]
    ai_early = in_meeting(meet, lead="ai", starts_in=timedelta(hours=1))[1]
    ai_late = in_meeting(meet, lead="ai", starts_in=timedelta(hours=-3), length=timedelta(minutes=40))[1]
    for ss in (early, late, ai_late):
        ticket = _ticket("staff", "host-9", ss)
        assert _post(meet, "/hosted/status", ticket=ticket).json()["can_join"] is True
        assert _post(meet, "/hosted/join", ticket=ticket).status_code == 200
    morning = in_meeting(meet, starts_in=timedelta(hours=3))[1]      # whoever opens it hours before only looks at it
    for ss, minutes in ((ai_early, 10), (morning, 60)):
        ticket = _ticket("staff", "host-9", ss)
        state = _post(meet, "/hosted/status", ticket=ticket).json()
        assert state["state"] == "not_open" and state["can_join"] is False
        assert state["opens_at_ms"] == state["starts_at_ms"] - minutes * 60_000
        assert reason(_post(meet, "/hosted/join", ticket=ticket)) == "not_open"
        with meet.scratch() as db:
            assert store.class_by_schedule(db, ss) is None           # nothing is used up by looking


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
    assert (view["camera"], view["show_names"], view["record"], view["estimate"]["minutes"]) == ("off", False, True, 0)   # "record" as it was chosen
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


def test_both_switches_can_really_be_saved_and_read_back(monkeypatch):
    """Through the settings service itself: a switch it does not know can be neither saved nor read."""
    saved = {}

    class Table:
        def execute(self, query, values=None):
            if values:
                saved[values["k"]] = json.loads(values["v"])
            return self

        def fetchall(self):
            return list(saved.items())

        def commit(self):
            pass

    monkeypatch.setattr(runner, "server_ready", lambda: True)
    settings.invalidate_platform_settings_cache()
    try:
        db = Table()
        assert not runner.enabled_for(db, INSTITUTE) and not runner.meeting_enabled_for(db, INSTITUTE)
        settings.set_platform_setting(db, runner.SETTING_INSTITUTES, json.dumps([INSTITUTE]), "a test")
        assert runner.enabled_for(db, INSTITUTE) and not runner.meeting_enabled_for(db, INSTITUTE)
        settings.set_platform_setting(db, runner.SETTING_MEETING_INSTITUTES, json.dumps([INSTITUTE]), "a test")
        assert runner.meeting_enabled_for(db, INSTITUTE)
        assert not runner.enabled_for(db, "another school") and not runner.meeting_enabled_for(db, "another school")
    finally:
        settings._cache.values = {}
        settings.invalidate_platform_settings_cache()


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


# ── who teaches, as the meeting itself was saved ─────────────────────────────

def _saved_meeting(world, ls, **config):  # noqa: F811
    with world.scratch() as db:
        db.execute(text("UPDATE live_session SET bbb_config_json = :c WHERE id = :l"), {"c": json.dumps(config) if config else None, "l": ls})


def test_the_meeting_and_the_class_never_disagree_about_who_teaches(meet):
    """Two services save them, one after the other: the meeting is laid out by its own word."""
    ls, ss, _slides = in_meeting(meet, lead="ai")
    client = meet.as_staff()

    def says():
        with meet.scratch() as db:
            return store.schedule_facts(db, ss).led, runner.led_by_person(store.get_setup(db, ls)), store.get_setup(db, ls)["updated_at"]
    assert says()[:2] == (False, False) and client.get(f"{V1}/setup/{ls}").json()["lead"] == "ai"
    before = says()[2]
    _saved_meeting(meet, ls, ai_class="TEACHER", hide_user_list=True)
    assert says()[:2] == (True, True) and says()[2] != before        # a class that waits is planned afresh for it
    assert client.get(f"{V1}/setup/{ls}").json()["lead"] == "person"
    body = _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss)).json()
    assert body["class"]["led"] is True
    ls2, ss2, _s = in_meeting(meet, lead="person")
    _saved_meeting(meet, ls2, ai_class="AI")
    assert _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss2)).json()["class"]["led"] is False
    # What says nothing about it, or cannot be read, leaves the class's own setup as it is.
    for raw in (None, "", "{", "[]", "3", json.dumps({"ai_class": "OFF"}), json.dumps({"ai_class": None}), json.dumps({"ai_class": 4})):
        assert store._lead_in_meeting(raw) == ""
    assert store._lead_in_meeting({"ai_class": "teacher"}) == "person"


def test_a_class_on_our_own_screen_does_not_ask_the_meeting_who_leads(meet):
    ls, ss, _slides = scheduled(meet)
    _saved_meeting(meet, ls, ai_class="TEACHER")
    with meet.scratch() as db:
        assert store.schedule_facts(db, ss).led is False and "lead" not in store.get_setup(db, ls)["options"]


# ── a class that is over, and is to be given all the same ────────────────────

def _over(world, ss, *, began=True, reason_="ended_by_leader", ago=timedelta(0), said="somebody hits me"):  # noqa: F811
    with world.scratch() as db:
        db.execute(text("UPDATE tutor_class SET status = 'ENDED', ended_at = (now() AT TIME ZONE 'utc') - CAST(:ago AS interval), "
                        "started_at = CASE WHEN :b THEN (now() AT TIME ZONE 'utc') - CAST(:ago AS interval) - interval '5 minutes' END, "
                        "end_reason = :r, summary_json = CAST(:s AS jsonb) WHERE schedule_id = :ss"),
                   {"ago": ago, "b": began, "r": reason_, "ss": ss, "s": json.dumps({"doubts": [
                       {"id": "d1", "text": said, "by": "u_1", "by_name": "Amit", "full_name": "Amit Shah", "care": True}]})})
        return store.class_by_schedule(db, ss)


def _move(world, ss, by):  # noqa: F811
    with world.scratch() as db:
        db.execute(text("UPDATE session_schedules SET meeting_date = CAST(meeting_date + start_time + CAST(:b AS interval) AS date), "
                        "start_time = CAST(meeting_date + start_time + CAST(:b AS interval) AS time), "
                        "last_entry_time = CAST(meeting_date + last_entry_time + CAST(:b AS interval) AS time) WHERE id = :s"), {"b": by, "s": ss})


def test_a_class_a_person_tried_out_before_its_bell_is_given_at_its_bell_all_the_same(meet):
    ls, ss, _slides = in_meeting(meet, starts_in=timedelta(minutes=40))
    host = _ticket("staff", "host-9", ss)
    assert _post(meet, "/hosted/join", ticket=host).status_code == 200
    tried = _over(meet, ss)
    state = _post(meet, "/hosted/status", ticket=host).json()
    assert (state["state"], state["can_join"]) == ("open", True)
    assert _post(meet, "/hosted/join", ticket=host).status_code == 200
    with meet.scratch() as db:
        now = store.class_by_schedule(db, ss)
        kept = store.class_by_id(db, tried["id"]) if hasattr(store, "class_by_id") else None
        assert now["id"] != tried["id"] and now["status"] == store.WAITING
        assert kept["status"] == store.ENDED and kept["schedule_id"].startswith(ss + "#")
        assert [r["id"] for r in store.set_aside_before(db, ls, ss)] == [tried["id"]]
    # What a learner in trouble wrote in the first one is still found in the report, by whoever may read it.
    private = meet.as_staff("teacher-1").get(f"{V1}/classes/{ss}/report").json()["private"]
    assert private["n"] == 1 and private["items"][0]["text"] == "somebody hits me" and private["items"][0]["by_name"] == "Amit Shah"
    other = meet.as_staff("teacher-2").get(f"{V1}/classes/{ss}/report").json()["private"]
    assert other["n"] == 1 and not other.get("items")


def test_each_class_of_a_date_that_was_put_off_keeps_its_private_messages_with_its_own_people(meet):
    ls, ss, _slides = in_meeting(meet, starts_in=timedelta(minutes=40))
    for host, said in (("host-1", "somebody hits me"), ("host-2", "my uncle shouts")):
        assert _post(meet, "/hosted/join", ticket=_ticket("staff", host, ss)).status_code == 200
        _over(meet, ss, said=said)

    def read(user, roles=("TEACHER",)):
        meet.caller = api.Caller(INSTITUTE, user, list(roles), "Somebody")
        got = meet.client.get(f"{V1}/classes/{ss}/report").json()["private"]
        assert got["items"] is None or got["items"]
        return got["n"], [d["text"] for d in got["items"] or []]
    both = ["my uncle shouts", "somebody hits me"]
    # Everyone on the staff sees how many there are; each host reads what was written in the class they ran.
    assert read("host-1") == (2, both[1:]) and read("host-2") == (2, both[:1]) and read("teacher-5") == (2, [])
    assert read("teacher-1") == (2, both) and read("boss", ["ADMIN"]) == (2, both)      # who set it up; the institute's admins
    # The AI is taken out of the meeting: what learners wrote is still found, and the class's page says on which date.
    assert meet.as_staff().delete(f"{V1}/setup/{ls}").status_code == 200
    assert read("host-1") == (2, both[1:]) and read("host-2") == (2, both[:1]) and read("boss", ["ADMIN"]) == (2, both)
    assert [(c["schedule_id"], c["private"]) for c in meet.as_staff().get(f"{V1}/sessions/{ls}/classes").json()["classes"]] == [(ss, 2)]


def test_a_class_that_is_over_stays_over_unless_it_was_put_off(meet):
    _ls, given_, _s = in_meeting(meet, starts_in=timedelta(minutes=-30))
    _ls, early, _s = in_meeting(meet, lead="ai", starts_in=timedelta(minutes=8))
    for ss in (given_, early):
        ticket = _ticket("staff", "host-9", ss)
        assert _post(meet, "/hosted/join", ticket=ticket).status_code == 200
        _over(meet, ss, reason_="ended_by_staff")
        # Taught at its time; or hers, and ended by staff before the bell: they did not want her.
        assert _post(meet, "/hosted/status", ticket=ticket).json()["state"] == "ended"
        assert reason(_post(meet, "/hosted/join", ticket=ticket)) == "ended"
    for ss in (given_, early):
        with meet.scratch() as db:
            over = store.class_by_schedule(db, ss)["id"]
        _move(meet, ss, timedelta(days=2))
        ticket = _ticket("staff", "host-9", ss)
        assert _post(meet, "/hosted/status", ticket=ticket).json()["state"] == "not_open"      # the new day has its own
        assert reason(_post(meet, "/hosted/join", ticket=ticket)) == "not_open"
        with meet.scratch() as db:
            assert store.class_by_schedule(db, ss)["id"] == over                              # not set aside by looking
        _move(meet, ss, timedelta(days=-2, minutes=35 if ss == given_ else 1))
        assert _post(meet, "/hosted/join", ticket=ticket).status_code == 200
        with meet.scratch() as db:
            assert store.class_by_schedule(db, ss)["id"] != over


def test_a_class_on_our_own_screen_that_is_over_is_not_given_again(meet):
    _ls, ss, _slides = scheduled(meet, starts_in=timedelta(minutes=5))
    assert meet.as_staff().post(f"{V1}/classes/{ss}/join").status_code == 200
    _over(meet, ss)
    assert reason(meet.as_staff().post(f"{V1}/classes/{ss}/join")) == "ended"
    _move(meet, ss, timedelta(minutes=2))
    assert reason(meet.as_staff().post(f"{V1}/classes/{ss}/join")) == "ended"


def test_a_pass_lasts_to_the_end_of_a_meetings_class_counted_from_its_bell(meet):
    _ls, ss, _slides = in_meeting(meet, starts_in=timedelta(minutes=50))
    _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss))
    with meet.scratch() as db:
        row = store.class_by_schedule(db, ss)
        cap = runner.class_config(row).max_minutes * 60
        now = row["starts_at"] - timedelta(minutes=50)
        began = {**row, "started_at": now}
        ahead = runner.pass_seconds(began, now)
        assert ahead >= cap + 50 * 60 - 1
        ordinary = {**began, "config": {k: v for k, v in row["config"].items() if k != "host"}}
        assert runner.pass_seconds(ordinary, now) < ahead - 45 * 60


# ── whose names are shown ────────────────────────────────────────────────────

def test_what_the_meeting_hides_is_kept_with_its_class_and_never_shown_again(meet):
    ls, ss, slides = in_meeting(meet)
    config = lambda: _class_row(meet, ss)["config"].get("hide")  # noqa: E731
    assert _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss)).status_code == 200
    assert config() is None
    assert _post(meet, "/hosted/join", ticket=_ticket("learner", "amit", ss, hide=["class"])).status_code == 200
    assert config() == {"class": True, "staff": False}
    assert _post(meet, "/hosted/join", ticket=_ticket("learner", "bela", ss)).status_code == 200          # a pass from before
    assert config() == {"class": True, "staff": False}
    assert _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss, hide=["staff"])).status_code == 200
    assert config() == {"class": True, "staff": True}
    row = _class_row(meet, ss)
    cfg = runner.class_config(row)
    assert (cfg.hide_from_class, cfg.hide_from_staff) == (True, True) and store.hidden_names(row["id"]) == (True, True)
    # Planned afresh (its lesson was changed, or nobody had come): the class goes on hiding them.
    with meet.scratch() as db:
        db.execute(text("UPDATE tutor_class SET claimed_by = 'me' WHERE id = :c"), {"c": row["id"]})
        assert store.replan_waiting(db, row["id"], "me", language="en", plan_ids=row["plan_ids"], config={"host": "bbb", "led": True})
    assert config() == {"class": True, "staff": True} and _class_row(meet, ss)["config"]["led"] is True
    with meet.scratch() as db:
        db.execute(text("UPDATE tutor_class SET status = 'ENDED', end_reason = 'nobody_came', ended_at = now() WHERE id = :c"), {"c": row["id"]})
        assert store.reopen_unattended(db, row["id"], language="en", plan_ids=row["plan_ids"], config={"host": "bbb"})
    assert config() == {"class": True, "staff": True}
    for odd in (None, [], "x", {"class": "yes"}, {"class": 1}):
        assert store.hides(odd) == (False, False)


def _class_row(world, ss):  # noqa: F811
    with world.scratch() as db:
        return store.class_by_schedule(db, ss)


@pytest.mark.parametrize("hide", [["class"], ["class", "staff"]])
def test_a_report_shows_names_to_those_who_may_have_them(meet, hide):
    _ls, ss, _slides = in_meeting(meet)
    host = _ticket("staff", "host-9", ss, hide=hide)
    assert _post(meet, "/hosted/join", ticket=host).status_code == 200
    assert _post(meet, "/hosted/join", ticket=_ticket("learner", "amit", ss, name="Amit Shah", hide=hide)).status_code == 200
    class_id = _class_row(meet, ss)["id"]
    with meet.scratch() as db:
        db.execute(text("UPDATE tutor_class_member SET result_json = CAST(:r AS jsonb) WHERE class_id = :c AND user_id = 'amit'"),
                   {"c": class_id, "r": json.dumps({"points": 900, "rank": 1, "of": 1, "correct": 1, "answered": 1, "questions": 1,
                                                    "label": "Learner 1"})})
        db.execute(text("UPDATE tutor_class SET status = 'ENDED', started_at = now(), ended_at = now(), end_reason = 'completed', "
                        "summary_json = CAST(:s AS jsonb) WHERE id = :c"), {"c": class_id, "s": json.dumps({
                            "podium": [{"rank": 1, "name": "Learner 1", "points": 900}],
                            "doubts": [{"id": "d1", "text": "What is a pull?", "by": "u_1", "by_name": "Learner 1", "care": False}]})})
    inside = _post(meet, "/assist/report", ticket=host).json()
    outside = meet.as_staff().get(f"{V1}/classes/{ss}/report").json()

    def shown(got):
        return got["learners"][0]["name"], got["podium"][0]["name"], got["doubts"][0]["by_name"]
    assert shown(outside) == ("Amit Shah", "Amit Shah", "Amit Shah")
    assert shown(inside) == (("Learner 1",) * 3 if "staff" in hide else ("Amit Shah",) * 3)


# ── whoever comes into an open meeting only says who they are ────────────────

def test_a_guests_seat_goes_with_their_browser_and_is_never_a_staff_seat(meet):
    _ls, ss, _slides = in_meeting(meet)
    ticket = _ticket("learner", "friend@example.com", ss, name="A Friend", guest=True)
    first = _post(meet, "/hosted/join", ticket=ticket, device="phone-1").json()
    again = _post(meet, "/hosted/join", ticket=ticket, device="phone-1").json()
    other = _post(meet, "/hosted/join", ticket=ticket, device="phone-2").json()
    bare = _post(meet, "/hosted/join", ticket=ticket).json()

    def seat(body):
        return jwt.decode(body["room"]["token"], SECRET, algorithms=["HS256"], options={"verify_aud": False})["sub"]
    assert seat(first) == seat(again) and len({seat(first), seat(other), seat(bare)}) == 3
    with meet.scratch() as db:
        users = [r[0] for r in db.execute(text("SELECT user_id FROM tutor_class_member WHERE class_id = :c"),
                                          {"c": store.class_by_schedule(db, ss)["id"]}).fetchall()]
    assert len(users) == 3 and all(u.startswith("guest:") and "example" not in u for u in users)
    # Another person who knows the address reads nothing of theirs.
    with meet.scratch() as db:
        db.execute(text("UPDATE tutor_class_member SET result_json = CAST(:r AS jsonb) WHERE user_id = :u"),
                   {"r": json.dumps({"points": 700}), "u": api._hosted_caller(ticket, "phone-1")[0].user_id})
        db.execute(text("UPDATE tutor_class SET status = 'ENDED', started_at = now(), ended_at = now() WHERE schedule_id = :s"), {"s": ss})
    mine, theirs = (_post(meet, "/hosted/my-report", ticket=ticket, device=d).json()["result"] for d in ("phone-1", "phone-2"))
    assert mine == {"points": 700} and theirs is None
    # Called staff in a pass that nobody checked: not staff.
    sly = _ticket("staff", "teacher-1", ss, guest=True)
    assert api._hosted_caller(sly, "x")[0].is_staff is False
    assert _post(meet, "/hosted/status", ticket=sly).json()["role"] == "learner"


def test_a_person_who_signed_in_keeps_their_seat_on_any_device(meet):
    _ls, ss, _slides = in_meeting(meet)
    ticket = _ticket("learner", "amit", ss)
    assert {api._hosted_caller(ticket, d)[0].user_id for d in (None, "a", "b")} == {"amit"}
    assert _post(meet, "/hosted/status", ticket=ticket, device="x" * 81).status_code == 422


def test_what_a_ticket_says_about_names_is_read_strictly():
    assert tokens.read_hosted_ticket([SERVICE], _ticket(hide=["staff", "class", "everyone"]))["hide"] == ["class", "staff"]
    assert tokens.read_hosted_ticket([SERVICE], _ticket(guest=True))["guest"] is True
    for odd in ("class", {"class": True}, 1, None):
        made = jwt.encode({"aud": "ai-class-hosted", "sub": "u", "cls": "s", "ins": "i", "role": "learner", "name": "n", "guest": "yes",
                           "hide": odd, "iat": int(time.time()), "exp": int(time.time()) + 60}, tokens._hosted_key(SERVICE), algorithm="HS256")
        got = tokens.read_hosted_ticket([SERVICE], made)
        assert got["hide"] == [] and got["guest"] is False


# ── how it went, on the class's page ─────────────────────────────────────────

def test_the_classs_page_finds_every_date_that_was_held_even_after_the_ai_was_taken_out(meet):
    ls, first, slides = in_meeting(meet)
    with meet.scratch() as db:
        second, third = (make_session(db, link_type="BBB_MEETING", starts_in=timedelta(days=d))[1] for d in (-7, 7))
        db.execute(text("UPDATE session_schedules SET session_id = :l WHERE id IN (:a, :b)"), {"l": ls, "a": second, "b": third})
        _other, elsewhere = make_session(db, link_type="BBB_MEETING")
        for n, (ss, session, status, begun) in enumerate(((first, ls, "LIVE", "now()"), (second, ls, "ENDED", "now() - interval '7 days'"),
                                                          (second + "#1700000000", ls, "ENDED", "now() - interval '8 days'"),
                                                          (elsewhere, _other, "ENDED", "now()"))):
            db.execute(text(f"INSERT INTO tutor_class (id, institute_id, live_session_id, schedule_id, title, language, room_name, status, "
                            f"starts_at, started_at, created_at, updated_at) VALUES (:id, :i, :l, :s, 'T', 'en', :id, :st, {begun}, {begun}, "
                            f"now(), now())"), {"id": f"held-{n}", "i": INSTITUTE, "l": session, "s": ss, "st": status})
        # What a learner in trouble wrote: in the one that is still on it is in its last save, in the one from before in what it kept.
        board = DoubtBoard()
        board.add("u_1", "Amit", "what is a force", now_ms=1000)
        db.execute(text("UPDATE tutor_class SET checkpoint_json = CAST(:c AS jsonb) WHERE id = 'held-0'"), {"c": json.dumps({"doubts": board.dump()})})
        db.execute(text("UPDATE tutor_class SET summary_json = CAST(:s AS jsonb), checkpoint_json = CAST(:c AS jsonb) WHERE id = 'held-1'"),
                   {"s": json.dumps({"doubts": [{"id": "d1", "text": "why", "care": False}, {"id": "d2", "text": "how"}]}),
                    "c": json.dumps({"doubts": {"items": [{"id": "d9", "text": "x", "care": True}]}})})
    listed = lambda: meet.as_staff().get(f"{V1}/sessions/{ls}/classes").json()["classes"]  # noqa: E731
    assert [c["private"] for c in listed()] == [0, 0]
    with meet.scratch() as db:
        board.add("u_1", "Amit", "my uncle hits me", now_ms=2000).care = True
        db.execute(text("UPDATE tutor_class SET checkpoint_json = CAST(:c AS jsonb) WHERE id = 'held-0'"), {"c": json.dumps({"doubts": board.dump()})})
        db.execute(text("UPDATE tutor_class SET summary_json = CAST(:s AS jsonb) WHERE id = 'held-2'"),
                   {"s": json.dumps({"doubts": [{"id": f"d{n}", "text": "help", "care": n > 1} for n in (1, 2, 3)]})})
    got = listed()
    assert [c["private"] for c in got] == [1, 2]
    assert [(c["schedule_id"], c["state"]) for c in got] == [(first, "live"), (second, "ended")]     # the date to come has none yet
    assert got[0]["at_ms"] > got[1]["at_ms"] > 0
    with meet.scratch() as db:
        store.drop_setup(db, ls, INSTITUTE)
    assert listed() == got
    assert meet.as_staff().get(f"{V1}/classes/{second}/report").json()["state"] == "ended"
    assert meet.as_staff(institute=OTHER_INSTITUTE).get(f"{V1}/sessions/{ls}/classes").status_code == 404
    assert meet.as_learner("amit").get(f"{V1}/sessions/{ls}/classes").status_code == 403


def test_the_report_says_whether_the_class_can_be_watched_again(meet):
    _ls, ss, _slides = in_meeting(meet, lead="ai")
    assert _post(meet, "/hosted/join", ticket=_ticket("staff", "host-9", ss)).status_code == 200
    recorded = lambda: meet.as_staff().get(f"{V1}/classes/{ss}/report").json()["recorded"]  # noqa: E731
    class_id = _class_row(meet, ss)["id"]
    assert recorded() is False
    store.save_timeline(class_id, 10, 19, json.dumps([{"type": "snapshot", "t": 10}]))
    assert recorded() is False                                   # it is still on
    with meet.scratch() as db:
        db.execute(text("UPDATE tutor_class SET status = 'ENDED', started_at = now(), ended_at = now() WHERE id = :c"), {"c": class_id})
    assert recorded() is True
    with meet.scratch() as db:
        store.drop_setup(db, _ls, INSTITUTE)
    assert recorded() is False and meet.as_staff().get(f"{V1}/classes/{ss}/replay").status_code == 404
