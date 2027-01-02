"""Group AI class: what an assistant sees of the learners (`group/watch.py`).

Whose seats the learners' devices send their small photos to, one learner's
camera opened live in a room of its own, and how active each learner is. Run
against the fake room with a virtual clock (no network, no database)."""
import asyncio

import jwt
import pytest

from app.services.tutor.group import engine as eng
from app.services.tutor.group import recording, tokens
from app.services.tutor.group import room as room_mod
from app.services.tutor.group.watch import FACE_AWAY_MS, LOOK_WAIT_MS, SCREEN_AWAY_MS
from test_tutor_group_class import FakeRoom, _cfg, _join, _plan, _right_answer, _run


class LookRoom(FakeRoom):
    """A room that can open a room of its own for one look."""

    def __init__(self):
        super().__init__()
        self.closed = []

    def look_pass(self, look_id, identity, *, sends):
        return f"pass:{look_id}:{identity}:{'sends' if sends else 'watches'}"

    async def close_look(self, look_id):
        self.closed.append(look_id)


async def _class(*, learners=3, camera="on", assistants=1, open_cameras=True, **cfg):
    room = LookRoom()
    e = eng.ClassEngine(_plan(), _cfg(camera=camera, guesses=False, **cfg), room)
    await _join(e, learners)
    for i in range(assistants):
        await e.on_join(f"s{i}", f"Asha{i} Rao", staff=True)
    if open_cameras:
        for i in range(learners):
            await e.on_message(f"u{i}", {"type": "camera", "on": True})
    return room, e


def _looks(room, identity):
    return room.to(identity, "look")


async def _open(e, by, identity):
    await e.on_message(by, {"type": "control", "action": "look", "identity": identity})
    await asyncio.sleep(0)


async def _act(room, e, identity):
    """How this learner is doing, as an assistant is told."""
    await e._send_desks()
    person = next(p for p in room.to("s0", "roster")[-1]["people"] if p["identity"] == identity)
    return {k: person[k] for k in ("act", "why", "n", "since") if k in person}


# ── the photos ───────────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_devices_are_told_whose_seats_take_their_photos_only_while_an_assistant_looks():
    room, e = await _class(assistants=2)
    assert e.snapshot("u0")["watched"] is None and room.all("watched") == []
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})             # said twice: told once
    assert [(w["to"], w["every_s"], w["spread_s"]) for w in room.all("watched")] == [(["s0"], 20, 2)]
    assert e.snapshot("u0")["watched"] == {"to": ["s0"], "every_s": 20, "spread_s": 2}       # who comes in later is told too
    await e.on_message("s1", {"type": "control", "action": "watch", "on": True})
    await e.on_message("s0", {"type": "control", "action": "watch", "on": False})
    await e.on_leave("s1")                                                                   # gone without a word
    assert [w["to"] for w in room.all("watched")] == [["s0"], ["s0", "s1"], ["s1"], []]
    assert e.snapshot("u0")["watched"] is None


@pytest.mark.asyncio
async def test_nobody_else_can_ask_for_the_photos_or_a_camera():
    room, e = await _class()
    await e.on_join("s-looks-in", "Only Watching", staff=True, assistant=False)
    for who in ("u1", "s-looks-in"):
        await e.on_message(who, {"type": "control", "action": "watch", "on": True})
        await _open(e, who, "u0")
    assert room.all("watched") == [] and _looks(room, "u0") == [] and room.to("u1", "looking") == []


@pytest.mark.asyncio
async def test_a_class_that_asks_for_no_camera_shows_nobody():
    room, e = await _class(camera="off")
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    await _open(e, "s0", "u0")
    await e.on_message("u0", {"type": "here", "screen": False, "face": False})
    room.ms += 10 * 60_000
    assert room.all("watched") == [] and _looks(room, "u0") == []
    assert room.to("s0", "looking")[-1]["reason"] == "camera_off"
    assert await _act(room, e, "u0") == {"act": "active"}                                    # learners were not told of it


@pytest.mark.asyncio
async def test_the_first_photos_of_a_large_class_come_spread_out():
    room, e = await _class(learners=200, open_cameras=False)
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    assert room.last("watched")["spread_s"] == 17
    room, e = await _class(learners=290, open_cameras=False)
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    assert room.last("watched")["spread_s"] == 20                                            # never longer than one round


# ── one learner, live ────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_one_learners_camera_is_opened_in_a_room_of_its_own_and_the_learner_is_told():
    room, e = await _class()
    await _open(e, "s0", "u1")
    told, = _looks(room, "u1")
    assert told["on"] is True and told["token"] == f"pass:{told['id']}:u1:sends"
    looking = room.to("s0", "looking")[-1]
    assert (looking["identity"], looking["name"], looking["id"]) == ("u1", "Name1 Surname1", told["id"])
    assert looking["token"] == f"pass:{told['id']}:s0:watches"
    assert "token" not in str(room.broadcasts) and _looks(room, "u0") == []                  # nobody else hears of it
    await _open(e, "s0", None)
    assert _looks(room, "u1")[-1] == {"type": "look", "id": told["id"], "on": False, "t": room.ms}
    assert room.closed == [told["id"]]


@pytest.mark.asyncio
async def test_opening_another_learner_closes_the_one_before():
    room, e = await _class()
    await _open(e, "s0", "u0")
    await _open(e, "s0", "u1")
    first, second = _looks(room, "u0")[0]["id"], _looks(room, "u1")[0]["id"]
    assert first != second and [x["on"] for x in _looks(room, "u0")] == [True, False]
    assert room.closed == [first] and list(e.watch._looks) == ["u1"]


@pytest.mark.asyncio
async def test_two_assistants_may_look_at_the_same_learner_and_it_ends_with_the_last():
    room, e = await _class(assistants=2)
    await _open(e, "s0", "u0")
    await _open(e, "s1", "u0")
    assert len(_looks(room, "u0")) == 1                                                      # told, and sending, once
    assert room.to("s0", "looking")[-1]["id"] == room.to("s1", "looking")[-1]["id"]
    await _open(e, "s0", None)
    assert room.closed == [] and _looks(room, "u0")[-1]["on"] is True
    await e.on_leave("s1")
    await asyncio.sleep(0)
    assert room.closed == [_looks(room, "u0")[0]["id"]] and _looks(room, "u0")[-1]["on"] is False


@pytest.mark.asyncio
async def test_a_look_ends_when_the_camera_shuts_or_the_learner_goes_and_the_assistant_is_told_why():
    async def ends(then):
        room, e = await _class()
        await _open(e, "s0", "u0")
        await then(room, e)
        await asyncio.sleep(0)
        assert e.watch._looks == {} and len(room.closed) == 1
        over = room.to("s0", "looking")[-1]
        assert over["identity"] is None
        return over["reason"]

    look_id = lambda room: _looks(room, "u0")[0]["id"]                                       # noqa: E731
    assert await ends(lambda room, e: e.on_message("u0", {"type": "camera", "on": False})) == "camera_off"
    assert await ends(lambda room, e: e.on_leave("u0")) == "left"
    assert await ends(lambda room, e: e.on_join("u0", "Name0 Surname0")) == "again"
    assert await ends(lambda room, e: e.on_message("u0", {"type": "look", "id": look_id(room), "on": False})) == "failed"

    async def silence(room, e):
        await e.on_message("u0", {"type": "look", "id": "another", "on": True})              # not about this one
        room.ms += LOOK_WAIT_MS
        await e.watch.pulse()
    assert await ends(silence) == "no_answer"


@pytest.mark.asyncio
async def test_a_learner_who_is_sending_is_not_cut_off_and_one_without_a_camera_is_not_asked():
    room, e = await _class()
    await _open(e, "s0", "u0")
    await e.on_message("u0", {"type": "look", "id": _looks(room, "u0")[0]["id"], "on": True})
    room.ms += 20 * LOOK_WAIT_MS
    await e.watch.pulse()
    assert list(e.watch._looks) == ["u0"]
    await e.on_message("u1", {"type": "camera", "on": False})
    for identity, reason in (("u1", "camera_off"), ("s0", "left"), ("nobody", "left"), (7, "left")):
        await _open(e, "s0", identity)
        assert room.to("s0", "looking")[-1]["reason"] == reason
    assert _looks(room, "u1") == []


@pytest.mark.asyncio
@pytest.mark.parametrize("over", ["end", "suspend"])
async def test_nobody_looks_any_more_once_the_class_is_over_or_moves_to_another_server(over):
    room, e = await _class()
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    await _open(e, "s0", "u0")
    await (e.end("ended_by_staff") if over == "end" else e.suspend())
    await asyncio.sleep(0)
    assert room.last("watched")["to"] == [] and _looks(room, "u0")[-1]["on"] is False and len(room.closed) == 1
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    await _open(e, "s0", "u0")
    assert room.last("watched")["to"] == [] and _looks(room, "u0")[-1]["on"] is False
    assert "watched" not in str(e.checkpoint()) and "look" not in str(e.checkpoint())       # none of it is kept


@pytest.mark.asyncio
async def test_a_look_that_cannot_be_shut_disturbs_nothing():
    room, e = await _class()

    async def broken(_look_id):
        raise RuntimeError("the room server is away")
    room.close_look = broken
    await _open(e, "s0", "u0")
    await _open(e, "s0", None)
    await asyncio.sleep(0)
    assert e.watch._looks == {}


def test_a_look_has_passes_that_let_the_learner_send_a_camera_and_the_assistant_only_watch():
    server = tokens.RoomServer(url="wss://rtc.example", api_key="key", api_secret="s" * 40)
    room = object.__new__(room_mod.LiveKitClassRoom)
    room.server, room.room_name = server, "cls_1"
    seat = "u_0123456789abcdef"

    def grant(sends):
        got = jwt.decode(room.look_pass("abc", seat, sends=sends), "s" * 40, algorithms=["HS256"])
        assert got["sub"] == seat and got["exp"] - got["nbf"] <= tokens.LOOK_TTL_SECONDS + tokens.NOT_BEFORE_SLACK_SECONDS
        return got["video"]
    assert grant(True) == {"roomJoin": True, "room": "cls_1_look_abc", "canPublish": True, "canPublishSources": ["camera"],
                           "canSubscribe": False, "canPublishData": False}
    assert grant(False) == {"roomJoin": True, "room": "cls_1_look_abc", "canPublish": False, "canSubscribe": True,
                            "canPublishData": False}
    with pytest.raises(ValueError):
        tokens.look_token(server, "cls_1_look_abc", "teacher", sends=False)


# ── how active they are ──────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_away_is_the_class_off_the_screen_or_nobody_at_the_camera_for_a_while():
    room, e = await _class()
    began = room.ms
    await e.on_message("u0", {"type": "here", "screen": False, "face": None})
    assert await _act(room, e, "u0") == {"act": "active"}                                    # a glance at a message is nothing
    room.ms += SCREEN_AWAY_MS
    assert await _act(room, e, "u0") == {"act": "away", "why": "screen", "since": began}
    room.ms += 60_000
    sent = len(room.to("s0", "roster"))
    assert await _act(room, e, "u0") == {"act": "away", "why": "screen", "since": began}
    assert len(room.to("s0", "roster")) == sent                                              # still away: nothing new to send
    await e.on_message("u0", {"type": "here", "screen": True, "face": True})
    assert await _act(room, e, "u0") == {"act": "active"}

    await e.on_message("u0", {"type": "here", "screen": True, "face": False})
    room.ms += FACE_AWAY_MS - 1_000
    await e.on_message("u0", {"type": "reaction", "emoji": "👍"})                            # out of the picture, but there
    acted = room.ms
    room.ms += 5_000
    assert await _act(room, e, "u0") == {"act": "active"}
    room.ms += FACE_AWAY_MS
    assert await _act(room, e, "u0") == {"act": "away", "why": "face", "since": acted}
    await e.on_message("u0", {"type": "here", "screen": True})                               # it cannot tell any more
    assert await _act(room, e, "u0") == {"act": "active"}
    await e.on_leave("u0")
    assert await _act(room, e, "u0") == {}                                                   # gone is gone, not away


@pytest.mark.asyncio
async def test_quiet_is_questions_left_unanswered_in_a_row_until_they_do_something():
    room, e = await _class()
    seen = {}

    def hook(event):
        if event["type"] == "quiz_open":
            n = seen["n"] = seen.get("n", 0) + 1
            room.at(1000, lambda: e.on_message("u0", {"type": "answer", "round_id": event["round_id"], **_right_answer(event)}))
            if n == 2:
                room.at(1500, lambda: e.on_join("u-late", "Late Comer"))                     # came in the middle of the second
            if n == 3:
                room.at(1000, lambda: e.on_message("u2", {"type": "hand", "up": True}))
        elif event["type"] == "quiz_close":
            seen[seen["n"]] = {m.identity: m.missed for m in e.learners_present()}
    room.on_broadcast = hook
    await _run(e, room)
    assert seen[1] == {"u0": 0, "u1": 1, "u2": 1}
    assert seen[2] == {"u0": 0, "u1": 2, "u2": 2, "u-late": 0}                               # not asked from the beginning
    assert seen[3] == {"u0": 0, "u1": 3, "u2": 1, "u-late": 1}                               # a raised hand: they are there
    people = {p["identity"]: (p["act"], p.get("why"), p.get("n")) for p in e.roster()["people"]}
    assert people["u0"] == ("active", None, None) and people["u1"][:2] == ("quiet", "missed")


# ── the recording ────────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_the_recording_does_not_say_who_looked_at_the_learners():
    room, e = await _class()
    e.started_ms = room.ms
    kept = []
    rec = object.__new__(recording.ClassRecorder)
    rec.class_id, rec.engine, rec.room, rec._stopped, rec._begun = "cls-1", e, room, False, False
    rec._add = lambda at, event: kept.append(event)
    await e.on_message("s0", {"type": "control", "action": "watch", "on": True})
    rec._note(dict(room.last("watched")))
    rec._note({"type": "people", "count": 3, "t": room.ms})
    assert [k["type"] for k in kept] == ["snapshot", "people"] and kept[0]["watched"] is None
