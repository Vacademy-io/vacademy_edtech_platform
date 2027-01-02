"""Group AI class: picking any step of the lesson, and a class a person leads.

The assistant sends the AI teacher to a step inside a topic; or leads the
class themselves, with the AI teacher quiet until she is called for one
thing. Run against the fake room with a virtual clock (no network, no model,
no database)."""
import pytest

from app.services.tutor.group import engine as eng
from app.services.tutor.group import lines
from test_tutor_group_assistant import FIRST, SECOND, CuttableRoom, _chain, _class, _everyone_answers, _lesson, _when_said
from test_tutor_group_class import FakeBrain, FakeStore, _cfg, _join, _run

BACK = lines.say("back_to_teacher", "en")
GRAVITY, KICK = "Gravity pulls at 9.8.", "Kicking a ball is a push."


def _do(e, action, **more):
    async def go():
        await e.on_message("s-run", {"type": "control", "action": action, **more})
    return go


async def _led(room=None, learners=2, **cfg):
    """A class the assistant leads: they start it 1 s in."""
    room, store, e = _class(room, led=True, start_wait_seconds=600, **cfg)
    await _join(e, learners)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _everyone_answers(room, e)
    room.at(1000, _do(e, "start"))
    return room, store, e


def _calls(room):
    """What the screens were told about the AI teacher being called: (what, on), without repeats."""
    out = []
    for c in room.all("control"):
        now = (c["call"]["what"], c["call"]["on"]) if c.get("call") else None
        if not out or out[-1] != now:
            out.append(now)
    return out


# ── picking a step ───────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_the_assistant_sees_the_steps_of_each_topic_and_can_send_the_lesson_to_one():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    room.on_broadcast = _chain(_everyone_answers(room, e),
                               _when_said(FIRST, lambda: room.at(300, _do(e, "goto", topic=0, step=1))))
    summary = await _run(e, room)
    assert summary["completed"] is True
    # The rest of the first step is left; the lesson goes on from the second, and through the next topic.
    assert SECOND not in room.begun
    assert room.spoken.index(lines.say("go_to", "en", title=e.plan.topics[0].concepts[1].title)) < room.spoken.index(GRAVITY)
    assert KICK in room.spoken
    # The board has what the step before it drew.
    first = room.to("s-run", "outline")[0]
    assert [[s["i"] for s in t["steps"]] for t in first["topics"]] == [
        [i for i, c in enumerate(t.concepts) if not c.is_media_task] for t in e.plan.topics]
    assert not any(s["done"] for t in first["topics"] for s in t["steps"])
    last = room.to("s-run", "outline")[-1]["topics"]
    assert last[0]["steps"][0]["done"] is False and last[0]["steps"][1]["done"] is True
    desks = room.to("s-run", "desk")
    assert any(d["going_to_step"] == [0, 1] and d["going_to"] == 0 for d in desks)
    assert any(d["at"] == [0, 0] for d in desks) and desks[-1]["going_to_step"] is None
    assert room.to("u0", "outline") == []


@pytest.mark.asyncio
async def test_a_step_that_is_not_there_or_is_never_given_in_a_room_is_refused():
    _room, _store, e = _class()
    media = next(((ti, ci) for ti, t in enumerate(e.plan.topics) for ci, c in enumerate(t.concepts) if c.is_media_task), None)
    assert e._place({"topic": 0, "step": 0}) == (0, 0) and e._place({"topic": 1}) == (1, 0)
    for bad in ({"topic": 0, "step": 99}, {"topic": 0, "step": -1}, {"topic": 0, "step": True}, {"topic": 9}, {"step": 0}):
        assert e._place(bad) is None
    assert media is None or e._place({"topic": media[0], "step": media[1]}) is None


# ── a person leads ───────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_person_leads_and_the_ai_teacher_only_comes_when_called():
    room, _store, e = await _led()
    idle, during = [], []

    async def look(into):
        into.append((e.standing_still, room.rested_at[:], len(room.begun), e._speaker))
    room.at(2000, _do(e, "take_floor", camera=True))
    room.at(60_000, lambda: look(idle))
    room.at(61_000, _do(e, "call", what="step", topic=0, step=0))
    room.at(66_000, lambda: look(during))
    room.at(120_000, _do(e, "end"))
    summary = await _run(e, room)
    # Nothing was said, or charged, for a whole minute; then the step, and back.
    assert idle == [(True, [], 0, "s-run")]
    assert during[0][0] is False and during[0][3] is None
    assert room.spoken == [FIRST, SECOND, BACK]
    assert room.all("quiz_open") == []                   # called to explain: no question
    assert _calls(room) == [None, ("step", False), ("step", True), None]
    assert all(c["led"] for c in room.all("control"))
    assert summary["reason"] == "ended_by_leader" and summary["topics"][0]["taught"] == "part"
    assert summary["live_ms"] >= 55_000


@pytest.mark.asyncio
async def test_she_can_be_called_for_a_question_alone_and_for_a_whole_topic():
    room, _store, e = await _led()
    room.at(3000, _do(e, "call", what="quiz", topic=0, step=0))
    room.at(60_000, _do(e, "call", what="topic", topic=1))
    room.at(180_000, _do(e, "end"))
    summary = await _run(e, room)
    assert [r["round_id"] for r in room.all("quiz_open")] == ["q1-t1c1", "q2-t2c2"]
    assert FIRST not in room.begun and KICK in room.spoken and room.spoken.count(BACK) == 2
    # A question alone is not the step being taught.
    assert [t["taught"] for t in summary["topics"]] == ["none", "all"]
    assert summary["questions"] == 2 and all(p["answered"] == 2 for p in summary["learners"])


@pytest.mark.asyncio
async def test_taking_the_room_back_or_stopping_her_ends_what_she_was_called_for():
    for action, more in (("take_floor", {"camera": False}), ("call_stop", {})):
        room, _store, e = await _led()
        room.at(3000, _do(e, "call", what="topic", topic=0))
        room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: room.at(300, _do(e, action, **more))))
        room.at(60_000, _do(e, "give_back"))
        room.at(90_000, _do(e, "end"))
        summary = await _run(e, room)
        # She stops in the middle, does not come back to it, and does not say goodbye to it either.
        assert room.begun == [FIRST] and room.spoken == []
        assert _calls(room) == [None, ("topic", False), ("topic", True), None]
        assert summary["topics"][0]["taught"] == "none"


@pytest.mark.asyncio
async def test_a_question_that_is_open_runs_to_its_bell_when_the_person_takes_the_room_back():
    room, _store, e = await _led()
    room.on_broadcast = _everyone_answers(room, e)
    room.at(3000, _do(e, "call", what="quiz", topic=0, step=0))

    def on_open(event):
        if event["type"] == "quiz_open":
            room.at(200, _do(e, "take_floor", camera=False))
    room.on_broadcast = _chain(_everyone_answers(room, e), on_open)
    room.at(60_000, _do(e, "end"))
    summary = await _run(e, room)
    assert summary["questions"] == 1 and len(room.all("quiz_reveal")) == 1
    assert BACK not in room.begun and room.all("quiz_close")[0]["void"] is False


@pytest.mark.asyncio
async def test_calls_that_cannot_be_done_are_refused_with_the_reason():
    room, _store, e = await _led()
    await e.on_join("s-two", "Ravi", staff=True)

    async def other():
        await e.on_message("s-two", {"type": "control", "action": "call", "what": "step", "topic": 0, "step": 0})
    room.at(3000, _do(e, "call", what="questions"))
    room.at(3100, _do(e, "call", what="step", topic=0))
    room.at(3200, _do(e, "call", what="dance"))
    room.at(4000, _do(e, "take_floor", camera=False))
    room.at(4100, other)
    room.at(5000, _do(e, "call", what="step", topic=0, step=0))
    room.at(9000, _do(e, "call", what="step", topic=1, step=0))
    room.at(60_000, _do(e, "end"))
    await _run(e, room)
    assert [r["reason"] for r in room.to("s-run", "control_refused")] == ["no_questions", "bad_topic", "not_led", "busy"]
    assert [r["reason"] for r in room.to("s-two", "control_refused")] == ["someone_is_speaking"]


@pytest.mark.asyncio
async def test_she_answers_the_classs_questions_when_called():
    room, _store, e = await _led()

    async def ask():
        await e.on_message("u0", {"type": "doubt", "text": "Is pulling a force too?"})
    room.at(3000, ask)
    room.at(15_000, _do(e, "call", what="questions"))
    room.at(90_000, _do(e, "end"))
    summary = await _run(e, room)
    assert lines.say("doubts_intro", "en") in room.spoken and room.spoken[-1] == BACK
    assert summary["doubts"][0]["answered"] is True


@pytest.mark.asyncio
async def test_the_rest_of_the_lesson_can_be_given_to_her_and_the_lead_taken_back():
    room, _store, e = await _led()
    room.at(3000, _do(e, "call", what="step", topic=0, step=0))
    room.at(60_000, _do(e, "call", what="rest"))
    summary = await _run(e, room)
    # She goes on after the step she was called for, to the end, and closes the class.
    assert room.begun.count(FIRST) == 1 and GRAVITY in room.spoken and KICK in room.spoken
    assert summary["reason"] == "completed" and room.all("control")[-1]["led"] is False

    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    # The lead is taken while the person is already live: the lesson does not wait for them to hand back.
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: (
        room.at(300, _do(e, "take_floor", camera=False)), room.at(5000, _do(e, "lead")),
        room.at(9000, _do(e, "call", what="step", topic=1, step=1)), room.at(60_000, _do(e, "end")))))
    summary = await _run(e, room)
    assert SECOND not in room.begun and GRAVITY not in room.begun and KICK in room.spoken
    assert summary["reason"] == "ended_by_leader"


@pytest.mark.asyncio
async def test_her_face_is_down_while_she_is_not_needed_and_back_before_the_person_stops_speaking():
    class Faced(CuttableRoom):
        def __init__(self):
            super().__init__()
            self.warmed = []

        async def warm_up(self):
            await self.sleep(4.0)
            self.warmed.append((self.ms, e._speaker, e.standing_still))
    room, _store, e = await _led(Faced())
    room.at(2000, _do(e, "take_floor", camera=False))
    room.at(5000, _do(e, "call", what="step", topic=1, step=1))
    room.at(150_000, _do(e, "end"))
    await _run(e, room)
    # Not brought up at the bell; brought up for the call, with the person still speaking and nothing charged.
    assert len(room.warmed) == 1 and room.warmed[0][1:] == ("s-run", True)
    said = next(ev for ev in room.all("say") if ev["text"] == KICK)
    assert said["t"] >= room.warmed[0][0] + 3000         # every screen has time to show it
    assert len(room.rested_at) == 1                       # and down again, some time after


@pytest.mark.asyncio
async def test_a_class_nobody_comes_to_lead_is_given_by_the_ai_teacher():
    room, _store, e = _class(led=True, start_wait_seconds=600)
    await _join(e, 2)
    room.on_broadcast = _everyone_answers(room, e)
    summary = await _run(e, room)
    assert summary["reason"] == "completed" and FIRST in room.spoken
    assert room.all("control")[-1]["led"] is False


@pytest.mark.asyncio
async def test_a_class_ends_when_the_person_leading_it_has_been_gone_for_long():
    room, _store, e = await _led()
    room.at(5000, lambda: e.on_leave("s-run"))
    summary = await _run(e, room)
    assert summary["reason"] == "leader_left" and summary["ended_ms"] - summary["started_ms"] >= 600_000


@pytest.mark.asyncio
async def test_another_server_carries_on_a_class_a_person_leads_quietly():
    room, store, e = await _led()
    room.at(3000, _do(e, "call", what="step", topic=0, step=0))
    room.at(60_000, e.suspend)
    assert (await _run(e, room))["suspended"] is True
    assert [c for c in room.all("control") if c.get("handover")][-1]["led"] is True
    room2 = CuttableRoom()
    e2 = eng.ClassEngine(_lesson(), _cfg(guesses=False, led=True, start_wait_seconds=600), room2, brain=FakeBrain(),
                         store=FakeStore(), resume=e.checkpoint())
    await _join(e2, 2)
    await e2.on_join("s-run", "Asha Rao", staff=True)
    room2.at(20_000, _do(e2, "call", what="rest"))
    room2.on_broadcast = _everyone_answers(room2, e2)
    summary = await _run(e2, room2)
    assert room2.begun[0] == GRAVITY and summary["reason"] == "completed"
    # Handed the rest before it moved: still hers on the next server.
    e.led = False
    state = {**e.checkpoint(), "led": False}
    assert eng.ClassEngine(_lesson(), _cfg(led=True), CuttableRoom(), resume=state)._led is False
