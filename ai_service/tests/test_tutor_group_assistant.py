"""Group AI class: a member of staff running the class with the AI teacher.

The assistant starts the class, speaks to the room (the AI teacher stops in
the middle of her sentence and says it again afterwards), has a step skipped
or said again, asks a question on the spot, and settles doubts. Run against
the fake room with a virtual clock (no network, no model, no database)."""
import asyncio

import pytest

from app.services.tutor.group import engine as eng
from app.services.tutor.group import lines, tokens
from app.services.tutor.runtime.speech import tutor_segments
from test_tutor_group_class import FakeBrain, FakeRoom, FakeStore, _cfg, _join, _plan, _right_answer, _run

# The first step's explanation, long enough to be said in two pieces.
EXPLANATION = ("A force is a push or a pull, {student_name}. It can start a thing moving, and it can also stop a thing "
               "that is already moving along the ground. Every push has a direction and a size. We measure it in newtons.")
FIRST, SECOND = [seg for seg, _i, _n in tutor_segments(EXPLANATION.replace("{student_name}", "everyone"))]


def _lesson():
    plan = _plan()
    plan.topics[0].concepts[0].say = EXPLANATION
    assert plan.topics[0].concepts[0].narration("en") == EXPLANATION
    return plan


class CuttableRoom(FakeRoom):
    """A room whose voice can be stopped in the middle of a piece, as the
    real one's can. `spoken` holds only what was heard to its end."""

    def __init__(self):
        super().__init__()
        self.begun, self.hushed_at, self._speaking = [], [], None
        self.rested_at = []

    async def speak(self, text_, *, lang):
        self.begun.append(text_)
        done = asyncio.ensure_future(self.sleep(max(len(text_) / 15.0, 0.5)))
        cut = asyncio.get_running_loop().create_future()
        self._speaking = cut
        await asyncio.wait([done, cut], return_when=asyncio.FIRST_COMPLETED)
        self._speaking = None
        if cut.done():
            done.cancel()
            return
        self.spoken.append(text_)

    async def hush(self):
        self.hushed_at.append(self.ms)
        if self._speaking is not None and not self._speaking.done():
            self._speaking.set_result(None)

    async def rest(self):
        self.rested_at.append(self.ms)


def _class(room=None, **cfg):
    room = room or CuttableRoom()
    store = FakeStore()
    e = eng.ClassEngine(_lesson(), _cfg(guesses=False, **cfg), room, brain=FakeBrain(), store=store)
    return room, store, e


def _everyone_answers(room, e, pick=_right_answer):
    def hook(event):
        if event["type"] == "quiz_open":
            for m in [m for m in e.members.values() if not m.staff and m.present]:
                msg = {"type": "answer", "round_id": event["round_id"], **pick(event)}
                room.at(1000, lambda ident=m.identity, msg=msg: e.on_message(ident, msg))
    return hook


def _chain(*hooks):
    def hook(event):
        for h in hooks:
            h(event)
    return hook


def _when_said(text_, then, *, once=True):
    """Call `then()` when this caption goes out (the piece is then being said)."""
    seen = []

    def hook(event):
        if event["type"] == "say" and event["text"] == text_ and not (once and seen):
            seen.append(1)
            then()
    return hook


# ── who runs a class ─────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_staff_run_a_class_unless_it_has_its_own_assistants_and_a_learner_never_does():
    room, _store, e = _class()
    await _join(e, 1)
    await e.on_join("s-any", "Any Staff", staff=True)                       # nobody assigned: staff who come in run it
    await e.on_join("s-watch", "Watching", staff=True, assistant=False)     # others were assigned: this one looks in
    await e.on_join("s-run", "Asha Rao", staff=True, assistant=True)
    await e.on_join("u-sly", "Sly", staff=False, assistant=True)            # a learner's seat never runs a class
    flags = {i: (room.to(i, "snapshot")[0]["staff"], room.to(i, "snapshot")[0]["assistant"])
             for i in ("u0", "s-any", "s-watch", "s-run", "u-sly")}
    assert flags == {"u0": (False, False), "s-any": (True, True), "s-watch": (True, False), "s-run": (True, True),
                     "u-sly": (False, False)}
    await e.on_message("s-watch", {"type": "control", "action": "pause"})
    await e.on_message("u-sly", {"type": "control", "action": "pause"})
    assert room.all("control") == []
    await e.on_message("s-run", {"type": "control", "action": "pause"})
    assert room.last("control")["paused"] is True
    # ... and the role survives a move to another server
    again = eng.ClassEngine(_plan(), _cfg(), FakeRoom(), resume=e.checkpoint())
    assert {i: m.assistant for i, m in again.members.items() if m.staff} == {"s-any": True, "s-watch": False, "s-run": True}


def test_an_assistants_pass_may_carry_a_microphone_and_a_camera_and_nothing_else():
    import jwt
    server = tokens.RoomServer(url="wss://rtc.example", api_key="key", api_secret="s" * 40)
    grant = jwt.decode(tokens.assistant_token(server, "cls_1", "u_0123456789abcdef"), "s" * 40, algorithms=["HS256"])["video"]
    assert (grant["canPublish"], grant["canSubscribe"], grant["canPublishData"]) == (True, True, True)
    assert grant["canPublishSources"] == ["camera", "microphone", "screen_share"] and grant["room"] == "cls_1"
    with pytest.raises(ValueError):
        tokens.assistant_token(server, "cls_1", "teacher")                  # never the teacher's own seat


def test_a_ticket_is_for_one_person_and_one_class_and_cannot_be_changed_or_used_as_a_sign_in():
    import jwt
    secret = b"platform-secret-of-some-length-0123456789"
    ticket = tokens.assist_ticket(secret, schedule_id="ss-1", institute_id="inst-1", user_id="teacher-1", name="Meera")
    assert tokens.read_assist_ticket(secret, ticket) == {"user_id": "teacher-1", "schedule_id": "ss-1",
                                                         "institute_id": "inst-1", "name": "Meera"}
    assert tokens.read_assist_ticket(b"another-secret-of-some-length-0123456789", ticket) is None
    assert tokens.read_assist_ticket(secret, ticket[:-3] + "abc") is None
    assert tokens.read_assist_ticket(secret, "") is None and tokens.read_assist_ticket(secret, None) is None
    old = tokens.assist_ticket(secret, schedule_id="ss-1", institute_id="inst-1", user_id="teacher-1", name="", ttl_seconds=-5)
    assert tokens.read_assist_ticket(secret, old) is None                   # past its time
    with pytest.raises(jwt.InvalidTokenError):                              # not signed with the platform's own key
        jwt.decode(ticket, secret, algorithms=["HS256"], options={"verify_aud": False})
    # a platform sign-in is not a ticket either
    sign_in = jwt.encode({"sub": "teacher-1", "user": "teacher-1", "exp": 4102444800}, secret, algorithm="HS256")
    assert tokens.read_assist_ticket(secret, sign_in) is None


# ── starting the class ───────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_class_that_waits_for_its_assistant_begins_when_they_press_start():
    room, _store, e = _class()
    bell = room.ms + 60_000
    e.cfg.starts_at_ms, e.cfg.start_wait_seconds = bell, 600.0
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True, assistant=True)

    async def learner_tries():
        await e.on_message("u0", {"type": "control", "action": "start"})

    async def start():
        await e.on_message("s-run", {"type": "control", "action": "start"})

    async def late():
        await e.on_join("u-late", "Late Comer")
    room.at(70_000, learner_tries)
    room.at(80_000, late)
    room.at(90_000, start)
    room.on_broadcast = _everyone_answers(room, e)
    summary = await _run(e, room)
    assert summary["completed"] is True
    waits = [(c["waiting"], c["t"]) for c in room.all("control")]
    assert waits[0] == (True, bell) and waits[1][0] is False             # every screen is told, on the bell
    assert bell + 30_000 <= waits[1][1] <= bell + 31_000                 # ... and it began when she pressed start
    assert bell + 30_000 <= e.started_ms <= bell + 31_000
    assert room.warmed_at and min(room.warmed_at) >= bell + 30_000       # the face is not kept up while waiting
    assert room.to("u-late", "snapshot")[0]["waiting"] is True and room.to("u-late", "snapshot")[0]["phase"] == "lobby"


@pytest.mark.asyncio
async def test_a_class_nobody_starts_begins_by_itself_and_one_that_does_not_wait_begins_on_the_bell():
    room, _store, e = _class()
    bell = room.ms + 60_000
    e.cfg.starts_at_ms, e.cfg.start_wait_seconds = bell, 600.0
    await _join(e, 2)
    room.on_broadcast = _everyone_answers(room, e)
    assert (await _run(e, room))["completed"] is True
    assert bell + 600_000 <= e.started_ms <= bell + 601_000
    assert [c["waiting"] for c in room.all("control")] == [True, False]

    room, _store, e = _class()
    bell = room.ms + 60_000
    e.cfg.starts_at_ms = bell
    await _join(e, 2)
    room.on_broadcast = _everyone_answers(room, e)
    assert (await _run(e, room))["completed"] is True
    assert bell <= e.started_ms <= bell + 1000 and room.all("control") == []


@pytest.mark.asyncio
async def test_an_assistant_can_start_a_class_a_little_early():
    room, _store, e = _class()
    bell = room.ms + 300_000
    e.cfg.starts_at_ms = bell
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def start():
        await e.on_message("s-run", {"type": "control", "action": "start"})
        await e.on_message("s-run", {"type": "control", "action": "start"})     # pressed twice: once is enough
    room.at(120_000, start)
    room.on_broadcast = _everyone_answers(room, e)
    assert (await _run(e, room))["completed"] is True
    assert room.ms - 300_000 < bell and e.started_ms < bell and e.started_ms >= bell - 180_000 - 1000
    assert e.started_ms <= bell - 179_000


# ── speaking to the room ─────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_the_ai_teacher_stops_mid_sentence_for_the_assistant_and_says_it_again_afterwards():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_join("s-two", "Bala K", staff=True)
    seen = {}

    async def take():
        await e.on_message("s-run", {"type": "control", "action": "take_floor", "camera": True})
        seen["begun"], seen["heard"] = list(room.begun), list(room.spoken)

    async def during():
        seen["standing"], seen["said_meanwhile"] = e.standing_still, room.begun[len(seen["begun"]):]
        await e.on_message("s-two", {"type": "control", "action": "take_floor"})   # one person at a time
        await e.on_join("u-late", "Late Comer")

    async def give_back():
        await e.on_message("s-run", {"type": "control", "action": "give_back"})
        seen["given_back_at"] = room.ms

    room.on_broadcast = _chain(
        _everyone_answers(room, e),
        _when_said(SECOND, lambda: (room.at(300, take), room.at(120_000, during), room.at(240_000, give_back))))
    summary = await _run(e, room)
    assert summary["completed"] is True
    # she was cut off in the middle of the piece, at once
    assert seen["begun"][-1] == SECOND and SECOND not in seen["heard"] and len(room.hushed_at) >= 1
    speaker_events = [c["speaker"] for c in room.all("control")]
    assert speaker_events == [{"identity": "s-run", "name": "Asha Rao", "camera": True}, None]
    # while the assistant speaks she says nothing, and nobody is being taught by her (so nothing is charged)
    assert seen["said_meanwhile"] == [] and seen["standing"] is True and e.standing_still is False
    assert room.to("s-two", "control_refused") == [{"type": "control_refused", "action": "take_floor",
                                                    "reason": "someone_is_speaking", "t": room.to("s-two", "control_refused")[0]["t"]}]
    assert room.to("u-late", "snapshot")[0]["speaker"] == {"identity": "s-run", "name": "Asha Rao", "camera": True}
    # the face is put down while the assistant speaks for long, and is back before she goes on
    assert len(room.rested_at) == 1 and room.warmed_at[-1] >= seen["given_back_at"]
    # then the piece that was cut is said again, whole, and the lesson goes on from there
    after = room.begun[len(seen["begun"]):]
    assert after[0] == SECOND and room.spoken.count(SECOND) == 1 and room.spoken.count(FIRST) == 1
    assert [r["round_id"] for r in room.all("quiz_reveal")][0] == "q1-t1c1"


@pytest.mark.asyncio
async def test_an_assistant_whose_connection_drops_does_not_leave_the_room_in_silence():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def take():
        await e.on_message("s-run", {"type": "control", "action": "take_floor"})

    async def drop():
        await e.on_leave("s-run")
        seen["left_at"] = room.ms
    room.on_broadcast = _chain(_everyone_answers(room, e),
                               _when_said(SECOND, lambda: (room.at(300, take), room.at(10_000, drop))))
    summary = await _run(e, room)
    assert summary["completed"] is True
    back = room.all("control")[-1]
    assert back["speaker"] is None and seen["left_at"] + 20_000 <= back["t"] <= seen["left_at"] + 21_000


@pytest.mark.asyncio
async def test_ending_the_class_while_speaking_ends_it_for_everyone():
    room, store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def take():
        await e.on_message("s-run", {"type": "control", "action": "take_floor"})

    async def end():
        await e.on_message("s-run", {"type": "control", "action": "end"})
    room.on_broadcast = _when_said(SECOND, lambda: (room.at(300, take), room.at(30_000, end)))
    summary = await _run(e, room)
    assert summary["reason"] == "ended_by_staff" and store.final is summary
    assert room.all("control")[-1]["speaker"] is None and room.all("control")[-1]["ending"] is True


# ── skipping a step, and saying it again ─────────────────────────────────────

@pytest.mark.asyncio
async def test_a_step_can_be_skipped_with_its_question_or_said_again():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def skip():
        await e.on_message("s-run", {"type": "control", "action": "skip"})

    async def repeat():
        await e.on_message("s-run", {"type": "control", "action": "repeat"})
    room.on_broadcast = _chain(
        _everyone_answers(room, e),
        _when_said(FIRST, lambda: room.at(300, skip)),
        _when_said("Gravity pulls at 9.8.", lambda: room.at(300, repeat)))
    summary = await _run(e, room)
    assert summary["completed"] is True
    opened = [r["round_id"] for r in room.all("quiz_open")]
    assert "q1-t1c1" not in opened and any("t1c2" in r for r in opened)       # the skipped step's question went with it
    assert SECOND not in room.begun                                           # the rest of the explanation was not said
    said_again = lines.say("say_again", "en")
    assert room.spoken.count(said_again) == 1 and room.spoken.count("Gravity pulls at 9.8.") == 1
    assert room.begun.count("Gravity pulls at 9.8.") == 2                     # cut off once, then said whole
    assert len([b for b in room.all("board") if b.get("concept_id") == "t1c2"]) == 1   # drawn once


# ── choosing where the lesson goes on from ───────────────────────────────────

@pytest.mark.asyncio
async def test_the_assistant_can_send_the_lesson_ahead_to_a_topic_they_pick():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def go():
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 1})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: room.at(300, go)))
    summary = await _run(e, room)
    assert summary["completed"] is True
    # What was being explained is left there, with the rest of that topic: its questions, and its summing up.
    assert SECOND not in room.begun and "Gravity pulls at 9.8." not in room.begun
    assert "So a force is a push or a pull." not in room.begun
    opened = [r["round_id"] for r in room.all("quiz_open")]
    assert opened == ["q1-t2c2"]
    # She says where she is going, and teaches it.
    assert room.spoken.index(lines.say("go_to", "en", title="Examples")) < room.spoken.index("Kicking a ball is a push.")
    # The assistant's list of topics: where the lesson is, and where it was sent.
    desks = room.to("s-run", "desk")
    assert desks[-1]["outline"] == [{"title": "Force"}, {"title": "Examples"}]
    assert any(d["going_to"] == 1 for d in desks) and desks[-1]["going_to"] is None and desks[-1]["topic_index"] == 1
    assert room.all("progress")[-1]["progress"]["percent"] == 100


@pytest.mark.asyncio
async def test_a_topic_can_be_taught_again_and_a_topic_that_is_not_there_is_refused():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def back():
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 7})
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": True})
        await e.on_message("u0", {"type": "control", "action": "goto", "topic": 0})      # a learner: not heard
        assert e._goto is None
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 0})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said("Kicking a ball is a push.", lambda: room.at(300, back)))
    summary = await _run(e, room)
    assert summary["completed"] is True
    assert [r["reason"] for r in room.to("s-run", "control_refused")] == ["bad_topic", "bad_topic"]
    # The first topic was taught twice, and its questions were asked again as new questions.
    assert room.spoken.count(lines.say("go_to", "en", title="Force")) == 1
    assert room.begun.count("Gravity pulls at 9.8.") == 2
    opened = [r["round_id"] for r in room.all("quiz_open")]
    assert opened[:2] == ["q1-t1c1", "q2-t1c2"] and opened[2:4] == ["q3-t1c1", "q4-t1c2"]
    assert len(opened) == len(set(opened)) == 5 and opened[4].endswith("-t2c2")
    # Then the lesson went on to its end from there.
    assert room.begun.count("Kicking a ball is a push.") == 2


@pytest.mark.asyncio
async def test_a_topic_picked_while_the_assistant_speaks_is_where_the_ai_teacher_carries_on():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def take():
        await e.on_message("s-run", {"type": "control", "action": "take_floor", "camera": False})
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 1})

    async def give():
        await e.on_message("s-run", {"type": "control", "action": "give_back"})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: (room.at(300, take), room.at(30_000, give))))
    summary = await _run(e, room)
    assert summary["completed"] is True
    # Nothing of the lesson was said while the assistant had the room, and the left topic was not taken up again.
    assert room.begun.count(FIRST) == 1 and SECOND not in room.begun and "Gravity pulls at 9.8." not in room.begun
    assert [r["round_id"] for r in room.all("quiz_open")] == ["q1-t2c2"]
    assert lines.say("go_to", "en", title="Examples") in room.spoken


def _when(match, then):
    """Call `then()` the first time an event matches."""
    seen = []

    def hook(event):
        if not seen and match(event):
            seen.append(1)
            then()
    return hook


@pytest.mark.asyncio
async def test_a_topic_picked_during_the_quick_guess_is_gone_to_without_the_explanation_after_it():
    """Seen in a real room: picked while the guess was being put, the whole
    explanation and its question were still given before the lesson moved."""
    room = CuttableRoom()
    e = eng.ClassEngine(_lesson(), _cfg(guesses=True), room, brain=FakeBrain(), store=FakeStore())
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def go():
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 1})
    room.on_broadcast = _chain(
        _everyone_answers(room, e),
        _when(lambda ev: ev["type"] == "say" and ev["text"].startswith("Before I show you"), lambda: room.at(200, go)))
    summary = await _run(e, room)
    assert summary["completed"] is True
    assert room.hushed_at                                                      # she stopped in the middle of putting it
    assert FIRST not in room.begun and "Gravity pulls at 9.8." not in room.begun
    assert [r["round_id"] for r in room.all("quiz_open")] == ["q1-t2c2"]       # the guess was never opened
    assert lines.say("poll_done", "en") not in room.begun
    assert room.spoken.index(lines.say("go_to", "en", title="Examples")) < room.spoken.index("Kicking a ball is a push.")


@pytest.mark.asyncio
async def test_a_question_that_is_open_runs_to_its_bell_before_the_lesson_goes_to_the_picked_topic():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def go():
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 1})
    room.on_broadcast = _chain(
        _everyone_answers(room, e),
        _when(lambda ev: ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1", lambda: room.at(300, go)))
    hushes = len(room.hushed_at)
    summary = await _run(e, room)
    assert summary["completed"] is True
    closed = [c for c in room.all("quiz_close") if c["round_id"] == "q1-t1c1"]
    assert closed and closed[0]["void"] is False                               # answered and marked as usual
    assert [r["round_id"] for r in room.all("quiz_reveal")][0] == "q1-t1c1"
    assert len(room.hushed_at) == hushes                                       # nothing was cut: she was not speaking
    # Then straight to the picked topic: no second step of the first topic, and no summing up of it.
    assert "Gravity pulls at 9.8." not in room.begun and "So a force is a push or a pull." not in room.begun
    assert [r["round_id"] for r in room.all("quiz_open")] == ["q1-t1c1", "q2-t2c2"]
    assert lines.say("go_to", "en", title="Examples") in room.spoken


@pytest.mark.asyncio
async def test_a_topic_picked_during_the_summing_up_cuts_it_short():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    recap = "So a force is a push or a pull."

    async def back():
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 0})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(recap, lambda: room.at(200, back)))
    summary = await _run(e, room)
    assert summary["completed"] is True
    # Cut off the first time; the second time round it is said whole, and the lesson goes on to its end.
    assert room.begun.count(recap) == 2 and room.spoken.count(recap) == 1
    said = room.begun
    assert said.index(lines.say("go_to", "en", title="Force")) == said.index(recap) + 1     # nothing said in between
    assert room.begun.count(FIRST) == 2 and "Kicking a ball is a push." in room.spoken


# ── a learner speaks aloud to the class ──────────────────────────────────────

class VoicedRoom(CuttableRoom):
    """A room whose server opens and closes a seat's microphone."""

    def __init__(self, opens=True):
        super().__init__()
        self.opens, self.mics = opens, []

    async def allow_voice(self, identity, on):
        self.mics.append((identity, on))
        return self.opens or not on


async def _live_class(room, n=3):
    _room, _store, e = _class(room)
    await _join(e, n)
    await e.on_join("s-run", "Asha Rao", staff=True)
    return e


async def _do(e, who, action, **more):
    await e.on_message(who, {"type": "control", "action": action, **more})
    await asyncio.sleep(0)                                  # a microphone is closed in the background
    await asyncio.sleep(0)


def _guest(room):
    return room.all("control")[-1]["guest"]


@pytest.mark.asyncio
async def test_a_learner_speaks_only_when_the_live_assistant_lets_them_and_they_turn_their_microphone_on():
    room = VoicedRoom()
    e = await _live_class(room)
    await _do(e, "s-run", "let_speak", identity="u0")       # not live: nobody can be given a turn
    assert room.to("s-run", "control_refused")[-1]["reason"] == "not_live" and room.mics == []
    await _do(e, "s-run", "take_floor", camera=False)
    await e.on_message("u0", {"type": "hand", "up": True})
    await e.on_message("u1", {"type": "guest_mic", "on": True})                # nobody asked them
    await _do(e, "u1", "let_speak", identity="u1")                             # nor can they let themselves
    assert room.mics == [] and _guest(room) is None
    await _do(e, "s-run", "let_speak", identity="u0")
    assert room.mics == [("u0", True)]
    assert _guest(room) == {"identity": "u0", "name": "Name0", "on": False}    # a first name, and not heard yet
    assert room.to("u0", "hand")[-1]["up"] is False and e.hands == []
    await e.on_message("u1", {"type": "guest_mic", "on": True})
    assert _guest(room)["on"] is False
    await e.on_message("u0", {"type": "guest_mic", "on": True})
    assert _guest(room)["on"] is True and e.snapshot("u2")["guest"] == _guest(room)
    await _do(e, "s-run", "stop_speak")
    assert _guest(room) is None and room.mics == [("u0", True), ("u0", False)]


@pytest.mark.asyncio
async def test_one_learner_at_a_time_and_the_turn_ends_with_the_assistants_own():
    room = VoicedRoom()
    e = await _live_class(room)
    await _do(e, "s-run", "take_floor", camera=False)
    await _do(e, "s-run", "let_speak", identity="u0")
    await _do(e, "s-run", "let_speak", identity="u1")
    assert _guest(room)["identity"] == "u1" and sorted(room.mics) == [("u0", False), ("u0", True), ("u1", True)]
    await e.on_message("u0", {"type": "guest_mic", "on": True})                # their turn went to somebody else
    assert _guest(room) == {"identity": "u1", "name": "Name1", "on": False}
    await _do(e, "s-run", "give_back")
    assert _guest(room) is None and room.mics[-1] == ("u1", False)
    # Taken back and given again to the same learner at once: the microphone is left open.
    room = VoicedRoom()
    e = await _live_class(room)
    await _do(e, "s-run", "take_floor", camera=False)
    await _do(e, "s-run", "let_speak", identity="u0")
    await e.on_message("s-run", {"type": "control", "action": "stop_speak"})
    await _do(e, "s-run", "let_speak", identity="u0")
    assert room.mics[-1] == ("u0", True) and _guest(room)["identity"] == "u0"
    for end in ("end", "suspend"):
        room = VoicedRoom()
        e = await _live_class(room)
        await _do(e, "s-run", "take_floor", camera=False)
        await _do(e, "s-run", "let_speak", identity="u0")
        await (e.end("ended_by_staff") if end == "end" else e.suspend())
        await asyncio.sleep(0)
        await asyncio.sleep(0)
        assert _guest(room) is None and room.mics[-1] == ("u0", False), end


@pytest.mark.asyncio
async def test_the_assistant_is_told_when_a_learner_does_not_speak():
    room = VoicedRoom()
    e = await _live_class(room)
    said = lambda: room.to("s-run", "control_refused")[-1]["reason"]  # noqa: E731
    await _do(e, "s-run", "take_floor", camera=False)
    await _do(e, "s-run", "let_speak", identity="u0")
    await e.on_message("u0", {"type": "guest_mic", "on": False})
    assert said() == "guest_declined" and _guest(room) is None
    await _do(e, "s-run", "let_speak", identity="u1")
    await e.on_leave("u1")
    assert said() == "guest_left" and _guest(room) is None
    await _do(e, "s-run", "let_speak", identity="u1")                          # gone
    await _do(e, "s-run", "let_speak", identity="s-run")                       # staff take the room themselves
    await _do(e, "s-run", "let_speak", identity=7)
    assert [r["reason"] for r in room.to("s-run", "control_refused")][-3:] == ["guest_left"] * 3
    # One who finishes by themselves needs no explaining.
    before = len(room.to("s-run", "control_refused"))
    await _do(e, "s-run", "let_speak", identity="u2")
    await e.on_message("u2", {"type": "guest_mic", "on": True})
    await e.on_message("u2", {"type": "guest_mic", "on": False})
    assert _guest(room) is None and len(room.to("s-run", "control_refused")) == before
    # The room server would not open the microphone, or there is no way to ask it.
    for shut in (VoicedRoom(opens=False), CuttableRoom()):
        e = await _live_class(shut)
        await _do(e, "s-run", "take_floor", camera=False)
        await _do(e, "s-run", "let_speak", identity="u0")
        assert shut.to("s-run", "control_refused")[-1]["reason"] == "guest_failed" and _guest(shut) is None


@pytest.mark.asyncio
async def test_a_learner_who_does_not_answer_loses_the_turn_after_a_while():
    room = VoicedRoom()
    e = await _live_class(room)

    async def ask():
        await e.on_message("s-run", {"type": "control", "action": "take_floor", "camera": False})
        await e.on_message("s-run", {"type": "control", "action": "let_speak", "identity": "u0"})

    async def give():
        await e.on_message("s-run", {"type": "control", "action": "give_back"})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: (room.at(300, ask), room.at(60_000, give))))
    assert (await _run(e, room))["completed"] is True
    assert [r["reason"] for r in room.to("s-run", "control_refused")] == ["guest_no_answer"]
    assert room.mics == [("u0", True), ("u0", False)]


# ── who came ─────────────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_only_the_assistant_sees_who_came_how_they_do_and_who_has_answered():
    room, _store, e = _class()
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_join("s-watch", "Watching", staff=True, assistant=False)

    def one_answers(event):
        if event["type"] == "quiz_open" and event["round_id"] == "q1-t1c1":
            room.at(1000, lambda: e.on_message("u0", {"type": "answer", "round_id": event["round_id"], **_right_answer(event)}))
            room.at(6000, lambda: e.on_leave("u2"))
    room.on_broadcast = one_answers
    await _run(e, room)
    rosters = room.to("s-run", "roster")
    assert [p["name"] for p in rosters[0]["people"]] == ["Name0 Surname0", "Name1 Surname1", "Name2 Surname2"]
    assert (rosters[0]["here"], rosters[0]["left"]) == (3, 0) and rosters[0]["people"][0]["now"] is None
    # While the question is open: who has answered it, never what they answered.
    during = [r for r in rosters if any(p["now"] for p in r["people"])]
    assert during and [p["now"] for p in during[0]["people"]] == [True, False, False]
    assert set(during[0]["people"][0]) == {"identity", "name", "here", "hand", "answered", "correct", "points", "now", "act"}
    last = rosters[-1]
    assert (last["here"], last["left"]) == (2, 1) and last["people"][-1]["identity"] == "u2" and not last["people"][-1]["here"]
    first = next(p for p in last["people"] if p["identity"] == "u0")
    assert first["correct"] == first["answered"] == 1 and first["points"] > 0
    # Learners never see each other, and staff who only watch do not run the class.
    assert all(room.to(who, "roster") == [] for who in ("u0", "u1", "u2", "s-watch"))
    assert room.all("roster") == []


@pytest.mark.asyncio
async def test_an_assistant_who_reloads_the_screen_is_sent_the_lists_again():
    room, _store, e = _class()
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e._send_desks()
    await e._send_desks()                                  # nothing changed: nothing sent
    assert len(room.to("s-run", "roster")) == len(room.to("s-run", "desk")) == 1
    await e.on_leave("s-run")
    await e.on_join("s-run", "Asha Rao", staff=True)       # back before anyone noticed they were gone
    await e._send_desks()
    assert len(room.to("s-run", "roster")) == len(room.to("s-run", "desk")) == 2


# ── the learners' cameras, and the names of who is here ──────────────────────

@pytest.mark.asyncio
async def test_a_learner_without_a_camera_waits_for_the_assistant_to_let_them_in():
    room, _store, e = _class(camera="required")
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_message("u0", {"type": "camera", "on": True})
    await e.on_message("u1", {"type": "camera", "on": False, "ask": True})
    await e._send_desks()
    people = {p["identity"]: (p["camera"], p["asks_in"]) for p in room.to("s-run", "roster")[-1]["people"]}
    assert people == {"u0": (True, False), "u1": (False, True)}
    assert e.snapshot("u1")["camera_ok"] is False and room.to("u1", "camera_ok") == []
    await e.on_message("u0", {"type": "control", "action": "excuse_camera", "identity": "u1"})      # not a learner's to give
    assert room.to("u1", "camera_ok") == []
    await e.on_message("s-run", {"type": "control", "action": "excuse_camera", "identity": "u1"})
    assert len(room.to("u1", "camera_ok")) == 1 and e.snapshot("u1")["camera_ok"] is True
    # Let in once is let in: also after the line dropped, and on another server.
    await e.on_leave("u1")
    await e.on_join("u1", "Name1 Surname1")
    assert e.snapshot("u1")["camera_ok"] is True
    assert {m["identity"]: m["excused"] for m in e.checkpoint()["members"]}["u1"] is True


@pytest.mark.asyncio
async def test_with_nobody_there_to_ask_a_missing_camera_keeps_no_one_out():
    room, _store, e = _class(camera="required")
    await _join(e, 1)
    await e.on_message("u0", {"type": "camera", "on": False, "ask": True})
    assert len(room.to("u0", "camera_ok")) == 1


@pytest.mark.asyncio
async def test_learners_see_names_only_in_a_class_that_shows_them():
    room, _store, e = _class()
    await _join(e, 2)
    await e._send_names()
    assert room.all("names") == [] and e.snapshot("u0")["names"] == []
    room, _store, e = _class(show_names=True)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e._send_names()
    await e._send_names()                                  # nothing changed: nothing sent
    assert [n["names"] for n in room.all("names")] == [["Name0 Surname0", "Name1 Surname1"]]
    assert e.snapshot("u0")["names"] == ["Name0 Surname0", "Name1 Surname1"]


# ── a question asked on the spot ─────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_question_asked_on_the_spot_is_timed_marked_kept_and_then_the_lesson_goes_on():
    room, store, e = _class()
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def ask():
        await e.on_message("s-run", {"type": "control", "action": "ask_now", "prompt": "  Which is a pull?  ",
                                     "options": ["Kicking", "Gravity"], "correct": 1, "seconds": 15})

    def pick(event):
        if event["round_id"].startswith("now-"):
            return {"choice": 1}
        return _right_answer(event)
    room.on_broadcast = _chain(_everyone_answers(room, e, pick), _when_said(SECOND, lambda: room.at(300, ask)))
    summary = await _run(e, room)
    assert summary["completed"] is True
    opened = room.all("quiz_open")
    assert opened[0]["round_id"].startswith("now-1-") and opened[0]["kind"] == "mcq" and opened[0]["seconds"] == 15
    assert opened[0]["prompt"] == "Which is a pull?" and opened[0]["options"] == ["Kicking", "Gravity"]
    assert opened[0]["number"] == 0                                           # not one of the lesson's numbered questions
    reveal = room.all("quiz_reveal")[0]
    assert (reveal["correct_index"], reveal["counts"], reveal["percent_correct"]) == (1, [0, 3], 100)
    assert room.to("s-run", "control_done") and room.to("u0", "quiz_result")[0]["correct"] is True
    kept = store.rounds[0]
    assert kept["round_id"] == opened[0]["round_id"] and kept["graded"] is True and kept["correct"] == 3
    # she said so, put the question, reacted, and picked up the sentence that was cut
    said = room.begun
    at = said.index(lines.say("ask_now", "en") + " Which is a pull?")
    assert said[at - 1] == SECOND and SECOND in said[at + 1:] and room.spoken.count(SECOND) == 1
    assert room.spoken.count(FIRST) == 1                                      # what was heard whole is not said twice
    # the lesson's own questions follow, numbered as if nothing had happened
    assert [r["round_id"] for r in opened[1:3]] == ["q1-t1c1", "q2-t1c2"]
    # ... and a result is out of everything that was marked, the question asked on the spot too: "4 of 4"
    assert summary["questions"] == 4 and [p["correct"] for p in summary["learners"]] == [4, 4, 4]
    assert [p["phase"] for p in room.all("phase")][2:6] == ["teaching", "quiz", "reveal", "teaching"]


@pytest.mark.asyncio
async def test_while_the_assistant_speaks_their_question_is_put_without_the_ai_voice_and_a_poll_has_no_marks():
    room, store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def take():
        await e.on_message("s-run", {"type": "control", "action": "take_floor"})
        seen["begun"] = len(room.begun)

    async def ask():
        await e.on_message("s-run", {"type": "control", "action": "ask_now", "prompt": "Did that make sense?",
                                     "options": ["Yes", "Not yet"]})

    async def give_back():
        seen["said_meanwhile"] = room.begun[seen["begun"]:]
        await e.on_message("s-run", {"type": "control", "action": "give_back"})

    def pick(event):
        return {"choice": 0} if event["round_id"].startswith("now-") else _right_answer(event)
    room.on_broadcast = _chain(
        _everyone_answers(room, e, pick),
        _when_said(SECOND, lambda: (room.at(300, take), room.at(10_000, ask), room.at(60_000, give_back))))
    summary = await _run(e, room)
    assert summary["completed"] is True and seen["said_meanwhile"] == []      # the assistant asked it in their own voice
    poll = room.all("quiz_reveal")[0]
    assert (poll["kind"], poll["counts"], poll["correct_index"], poll["percent_correct"]) == ("poll", [2, 0], None, None)
    assert store.rounds[0]["graded"] is False and room.to("u0", "quiz_result")[0]["correct"] is None


@pytest.mark.asyncio
async def test_a_question_that_cannot_be_put_is_refused_with_the_reason():
    room, _store, e = _class()
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    ask = lambda **more: e.on_message("s-run", {"type": "control", "action": "ask_now", **more})
    await ask(prompt="Too early?", options=["a", "b"])                        # the class has not begun
    assert room.to("s-run", "control_refused")[-1]["reason"] == "not_in_class"
    e.started_ms, e.phase = room.ms, eng.TEACHING
    for more, reason in ((dict(prompt="  "), "no_question"), (dict(prompt="One?", options=["only"]), "bad_options"),
                         (dict(prompt="Many?", options=list("abcdefg")), "bad_options"),
                         (dict(prompt="Blank?", options=["a", " "]), "bad_options"),
                         (dict(prompt="Key?", options=["a", "b"], correct=2), "bad_options")):
        await ask(**more)
        assert room.to("s-run", "control_refused")[-1]["reason"] == reason, more
    e.round = object()                                                        # a question is open: these wait their turn
    for i in range(3):
        await ask(prompt=f"Q{i}?")
    await ask(prompt="One too many?")
    assert room.to("s-run", "control_refused")[-1]["reason"] == "too_many_waiting" and len(e._asked_now) == 3
    assert [q["kind"] for q in e._asked_now] == ["open"] * 3 and e._asked_now[0]["seconds"] == 45


# ── doubts, and what the assistant sees ──────────────────────────────────────

@pytest.mark.asyncio
async def test_the_assistant_sees_every_doubt_and_raised_hand_and_can_settle_a_doubt_themselves():
    room = CuttableRoom()
    e = eng.ClassEngine(_lesson(), _cfg(guesses=False), room, brain=FakeBrain(unfit=("rude",)), store=FakeStore())
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_join("s-watch", "Watching", staff=True, assistant=False)
    seen = {}

    async def ask():
        await e.on_message("u0", {"type": "doubt", "text": "Why does a ball stop rolling?"})
        await e.on_message("u1", {"type": "doubt", "text": "This is rude nonsense"})
        await e.on_message("u2", {"type": "hand", "up": True})

    async def settle():
        desk = room.to("s-run", "desk")[-1]
        seen["desk"] = desk
        fit = next(d for d in desk["doubts"] if d["state"] == "shown")
        await e.on_message("s-run", {"type": "control", "action": "answer_doubt", "doubt_id": fit["id"]})
        seen["id"] = fit["id"]
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: (room.at(200, ask), room.at(9000, settle))))
    summary = await _run(e, room)
    assert summary["completed"] is True
    desk = seen["desk"]
    assert {(d["by"], d["state"]) for d in desk["doubts"]} == {("Name0", "shown"), ("Name1", "held")}
    assert desk["hands"] == [{"identity": "u2", "name": "Name2 Surname2"}] and (desk["people"], desk["staff"]) == (3, 2)
    assert room.to("s-watch", "desk") == [] and room.to("u0", "desk") == []   # only the ones who run the class
    assert room.to("u0", "doubt_ack")[-1] == {"type": "doubt_ack", "id": seen["id"], "state": "answered",
                                              "t": room.to("u0", "doubt_ack")[-1]["t"]}
    assert not any(a["id"] == seen["id"] for a in room.all("doubt_answer"))   # the AI teacher does not answer it again
    assert next(d for d in summary["doubts"] if d["id"] == seen["id"])["answered"] is True


# ── the summary for the staff who ran it ─────────────────────────────────────

@pytest.mark.asyncio
async def test_the_summary_says_which_topics_were_taught_and_how_long_a_person_had_the_class():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def take():
        await e.on_message("s-run", {"type": "control", "action": "take_floor", "camera": False})
        await e.on_message("s-run", {"type": "control", "action": "goto", "topic": 1})

    async def give():
        await e.on_message("s-run", {"type": "control", "action": "give_back"})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: (room.at(300, take), room.at(30_300, give))))
    summary = await _run(e, room)
    # The first topic was left in its first explanation: not taught, whatever the place in the lesson says.
    assert summary["topics"] == [{"title": "Force", "taught": "none"}, {"title": "Examples", "taught": "all"}]
    assert 29_000 <= summary["live_ms"] <= 31_000


@pytest.mark.asyncio
async def test_a_topic_with_a_skipped_step_is_partly_taught():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def skip():
        await e.on_message("s-run", {"type": "control", "action": "skip"})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said(FIRST, lambda: room.at(300, skip)))
    summary = await _run(e, room)
    assert [t["taught"] for t in summary["topics"]] == ["part", "all"] and summary["live_ms"] == 0


@pytest.mark.asyncio
async def test_a_step_the_class_ended_in_the_middle_of_was_not_taught():
    room, _store, e = _class()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def end():
        await e.on_message("s-run", {"type": "control", "action": "end"})
    room.on_broadcast = _chain(_everyone_answers(room, e), _when_said("Kicking a ball is a push.", lambda: room.at(300, end)))
    summary = await _run(e, room)
    assert summary["topics"] == [{"title": "Force", "taught": "all"}, {"title": "Examples", "taught": "none"}]


@pytest.mark.asyncio
async def test_time_and_topics_are_kept_when_another_server_carries_the_class_on():
    room = VoicedRoom()
    e = await _live_class(room)
    e._covered.add((0, 0))
    await _do(e, "s-run", "take_floor", camera=False)
    room.ms += 60_000
    saved = e.checkpoint()                                                    # still speaking when it was saved
    assert saved["live_ms"] == 60_000
    again = eng.ClassEngine(e.plan, _cfg(), FakeRoom(), resume=saved)
    assert (again._live_ms, again._covered) == (60_000, {(0, 0)})
    await _do(e, "s-run", "give_back")
    room.ms += 60_000
    assert e._live_ms == 60_000                                               # only while they had the class
