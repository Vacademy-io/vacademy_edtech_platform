"""Group AI class: learners' questions answered in writing while the class goes
on (`group/answers.py`), drafts for the assistant, and a learner who may be in
trouble. Run against the fake room with a virtual clock (no network, no model,
no database)."""
import asyncio
import json

import pytest

from app.services.tutor.group import answers as answers_mod
from app.services.tutor.group import care
from app.services.tutor.group import doubts as doubts_mod
from app.services.tutor.group import engine as eng
from app.services.tutor.group import lines
from test_tutor_group_assistant import (FIRST, SECOND, CuttableRoom, _chain, _everyone_answers, _lesson, _when_said)
from test_tutor_group_class import FakeBrain, FakeStore, _cfg, _join, _run
from test_tutor_group_lead import GRAVITY, KICK, _do

SAID = "Any push or any pull is a force."          # what the stand-in writes: words nothing else in the class has
ASKED = "what is a force"
COVERED = {ASKED: {"do": "answer", "text": SAID, "part": 1}}


class WritingBrain(FakeBrain):
    """A stand-in model that also answers in writing. `does` = what it makes
    of a question, by its words (an exception is raised); of anything else it
    says it is the teacher's. Each look takes `takes` seconds of the class."""

    def __init__(self, room, does=None, *, takes=1.0, refuse=(), trouble=(), **kw):
        super().__init__(**kw)
        self.room, self.does, self.takes, self.refuse, self.trouble = room, dict(does or {}), takes, tuple(refuse), tuple(trouble)
        self.given, self.checked = [], []

    async def answer_covered(self, *, question, before, again, notes, lang):
        self.given.append({"question": question, "before": before, "again": again, "at": self.room.ms,
                           "notes": json.loads(json.dumps(notes))})
        await self.room.sleep(self.takes)
        got = self.does.get((question, "again") if again else question, {"do": "teacher"})
        if isinstance(got, Exception):
            raise got
        return got

    async def check_written(self, *, question, before, answer, notes):
        self.checked.append((question, answer))
        await self.room.sleep(self.takes / 2)
        return None if self.refuse == ("nobody",) else not any(w in answer for w in self.refuse)

    async def check_texts(self, *, texts, kind, lesson_title, lang):
        ok = await super().check_texts(texts=texts, kind=kind, lesson_title=lesson_title, lang=lang)
        return ["care" if kind == "question" and any(w in t.lower() for w in self.trouble) else v for t, v in zip(texts, ok)]


def _written(does=None, *, mode="auto", brain=None, room=None, resume=None, cfg=None, **kw):
    room = room or CuttableRoom()
    brain = brain or WritingBrain(room, COVERED if does is None else does, **kw)
    e = eng.ClassEngine(_lesson(), _cfg(guesses=False, answers=mode, **(cfg or {})), room, brain=brain, store=FakeStore(), resume=resume)
    room.on_broadcast = _everyone_answers(room, e)
    return room, e, brain


def _asks(e, who, text_, **more):
    async def go():
        await e.on_message(who, {"type": "doubt", "text": text_, "reply": True, **more})
    return go


def _on(room, *hooks):
    room.on_broadcast = _chain(room.on_broadcast, *hooks)


def _school(e, *got_through):
    """The school's people, who are told of a learner in trouble: when each alert went out. `got_through` = whether
    the first ones did (after them, all do)."""
    sent, left = [], list(got_through)

    def alert():
        sent.append(e.room.now_ms())
        done = asyncio.get_running_loop().create_future()
        done.set_result(left.pop(0) if left else True)
        return done
    e.on_care = alert
    return sent


def _states(room, who):
    return [(m["state"], m["by"]) for m in room.to(who, "my_doubt")]


def _first(room, kind, **having):
    return next(ev for ev in room.broadcasts if ev["type"] == kind and all(ev.get(k) == v for k, v in having.items()))


def _phases_told(room, e, who="u0"):
    """The class's phase each time this learner was told something about a question."""
    phases, send = [], room.send

    async def noted(identity, event):
        if identity == who and event["type"] == "my_doubt":
            for _ in range(5):
                await asyncio.sleep(0)                                # a message is on its way for a moment
            phases.append(e.phase)
        await send(identity, event)
    room.send = noted
    return phases


def _saved(e):
    return json.loads(json.dumps(e.checkpoint()))


class LookingBrain(WritingBrain):
    """A look at a text with these words takes so many seconds of the class and ends so (an exception is raised);
    any other look is quick."""

    def __init__(self, room, does=None, *, words, seconds, verdict, **kw):
        super().__init__(room, does, **kw)
        self.words, self.seconds, self.verdict = words, seconds, verdict

    async def check_texts(self, *, texts, kind, lesson_title, lang):
        if not any(self.words in t for t in texts):
            return await super().check_texts(texts=texts, kind=kind, lesson_title=lesson_title, lang=lang)
        self.looked_at.append((kind, list(texts)))
        await self.room.sleep(self.seconds)
        if isinstance(self.verdict, Exception):
            raise self.verdict
        return [self.verdict if self.words in t else True for t in texts]


def _question_time(room, words="What is a force?"):
    """From the first word of a question to its answer on every screen."""
    start = next(ev["t"] for ev in room.broadcasts if ev["type"] == "say" and words in ev["text"])
    return start, next(ev["t"] for ev in room.broadcasts if ev["type"] == "quiz_reveal" and ev["t"] > start)


# ── she answers by herself ───────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_question_on_what_was_taught_is_answered_in_writing_to_its_author_alone():
    room, e, brain = _written()
    await _join(e, 3)
    _on(room, _when_said(FIRST, lambda: room.at(200, _asks(e, "u0", ASKED, ref="k1"))))
    summary = await _run(e, room)

    first, last = room.to("u0", "my_doubt")
    assert (first["state"], first["answer"], first["ref"]) == ("reading", None, "k1")
    assert last == {"type": "my_doubt", "id": "d1", "text": ASKED, "state": "answered", "answer": SAID, "by": "ai", "name": None,
                    "part": "Push and pull", "corrected": False, "mine": True, "more": True, "t": last["t"]}
    assert last["t"] - first["t"] == 1500                            # one look, and one look at the answer
    assert brain.checked == [(ASKED, SAID)]
    # Nobody else is told anything, and the class goes on as if nothing had happened.
    assert room.to("u1", "my_doubt") == room.to("u2", "my_doubt") == [] and room.to("u0", "doubt_ack") == []
    assert SAID not in repr(room.broadcasts) + " ".join(room.spoken) and ASKED not in repr(room.broadcasts)
    assert not room.all("doubts") and "doubts" not in [p["phase"] for p in room.all("phase")]
    assert brain.calls["check_texts"] == brain.calls["answer_doubts"] == 0
    # It is kept with the class, and in its author's own report.
    d = summary["doubts"][0]
    assert (d["answered"], d["answer"], d["answer_by"], d["part"], d["held"]) == (True, SAID, "ai", "Push and pull", False)
    mine = {"text": ASKED, "answered": True, "answer": SAID, "by": "ai", "name": None, "part": "Push and pull"}
    assert room.to("u0", "report")[0]["asked"] == [mine] and room.to("u1", "report")[0]["asked"] == []
    assert e.snapshot("u0")["my_questions"][0]["answer"] == SAID and e.snapshot("u1")["my_questions"] == []


@pytest.mark.asyncio
async def test_she_answers_only_from_what_was_taught_until_then_and_the_facts_of_the_class():
    room, e, brain = _written(cfg={"recorded": True, "camera": "required", "title": "Forces around us"})
    await _join(e, 1)
    _on(room, _when_said(SECOND, lambda: room.at(200, _asks(e, "u0", "one"))),
        _when_said(GRAVITY, lambda: room.at(200, _asks(e, "u0", "two"))),
        _when_said(KICK, lambda: room.at(200, _asks(e, "u0", "three"))))
    await _run(e, room)
    one, two, three = [g["notes"] for g in brain.given]
    assert [(p["kind"], p["title"]) for p in one["taught"]] == [("step", "Push and pull")] and one["now"] == "part 1 (Push and pull)"
    assert "everyone" in one["taught"][0]["said"] and "{student_name}" not in repr(one) and one["taught"][0]["board"] == "Force"
    assert one["lesson"] == [] and "9.8" not in repr(one["taught"])  # what comes later is known by its name only
    assert [n["later"] for n in (one, two, three)] == ["Force: Gravity; Examples: A push", "Examples: A push", ""]
    assert one["about"][:4] == ["Title of the class: Forces around us", "Teacher: Meera, an AI teacher (a computer program, not a person)",
                                "The lesson, step by step: Force: Push and pull, Gravity; Examples: A push",      # the video is no step here
                                "The class is recorded. After it ends, it can be watched again from the same class page"]
    assert any("camera on" in a and "never by other" in a for a in one["about"])
    # A question to the class is there with its right answer, once it is over.
    assert [p["kind"] for p in two["taught"]] == ["step", "asked", "step"] and two["now"] == "part 2 (Gravity)"
    assert "Right answer: A push or a pull" in two["taught"][1]["said"]
    # What the class heard answered aloud is there too, without a name.
    replied = next(p for p in three["taught"] if p["kind"] == "reply")
    assert replied["said"].startswith("Answer to number") and "Name0" not in repr(three)
    # The beginning stays as it was, so it is paid for once.
    assert three["taught"][:3] == two["taught"] and three["about"] == two["about"] == one["about"]


@pytest.mark.asyncio
async def test_what_was_not_taught_goes_the_way_of_any_question_and_its_author_is_told():
    room, e, brain = _written(unfit=("ugly",))
    await _join(e, 3)

    async def ask():
        await _asks(e, "u0", "why is the sky blue")()
        await _asks(e, "u1", "Riya is ugly")()
        await e.on_message("u2", {"type": "doubt", "text": "does air push"})          # an app that cannot show an answer in writing
    _on(room, _when_said(FIRST, lambda: room.at(200, ask)))
    summary = await _run(e, room)
    assert _states(room, "u0") == [("reading", None), ("waiting", None), ("shown", None), ("answered", "aloud")]
    assert room.to("u0", "my_doubt")[-1]["answer"].startswith("Answer to number") and room.to("u0", "my_doubt")[-1]["more"] is False
    assert _states(room, "u1") == [("reading", None), ("waiting", None), ("held", None)]
    assert [a["state"] for a in room.to("u2", "doubt_ack")] == ["waiting", "shown", "answered"] and room.to("u2", "my_doubt") == []
    assert [g["question"] for g in brain.given] == ["why is the sky blue", "Riya is ugly"]      # never the one from the old app
    assert "ugly" not in repr(room.broadcasts)
    asked = room.to("u1", "report")[0]["asked"]
    assert asked == [{"text": "Riya is ugly", "answered": False, "answer": None, "by": None, "name": None, "part": None}]
    assert [d["answer_by"] for d in summary["doubts"]] == ["aloud", "", "aloud"]


@pytest.mark.asyncio
async def test_an_answer_that_fails_the_second_look_or_holds_a_link_is_never_sent():
    does = {"one": {"do": "answer", "text": "Wrong thing to say.", "part": 1},
            "two": {"do": "answer", "text": "See www.example.com for it.", "part": 1}, "three": {"do": "answer", "text": SAID, "part": 99}}
    room, e, brain = _written(does, refuse=("Wrong",))
    await _join(e, 3)

    async def ask():
        for i, q in enumerate(("one", "two", "three")):
            await _asks(e, f"u{i}", q)()
    _on(room, _when_said(FIRST, lambda: room.at(200, ask)))
    await _run(e, room)
    assert [s for s, _by in _states(room, "u0")] == ["reading", "waiting", "shown", "answered"]
    assert [s for s, _by in _states(room, "u1")] == ["reading", "waiting", "shown", "answered"]
    assert "Wrong thing" not in repr(room.sent) and "example.com" not in repr(room.sent)
    assert [a for _q, a in brain.checked] == ["Wrong thing to say.", SAID]      # a link never even gets there
    assert room.to("u2", "my_doubt")[-1]["answer"] == SAID and room.to("u2", "my_doubt")[-1]["part"] is None


@pytest.mark.asyncio
async def test_a_greeting_is_out_of_everyones_way_and_counts_for_nothing():
    room, e, brain = _written({"yes": {"do": "chat"}, "ok thanks": {"do": "chat"}})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def ask():
        await _asks(e, "u0", "yes")()
        await _asks(e, "u1", "ok thanks")()
    _on(room, _when_said(FIRST, lambda: room.at(200, ask)), _when_said(SECOND, lambda: room.at(200, _asks(e, "u2", "Yes!"))))
    summary = await _run(e, room)
    assert _states(room, "u0") == [("reading", None), ("chat", None)] and _states(room, "u2") == [("chat", None)]
    assert len(brain.given) == 2                                     # known by then to ask for nothing
    assert not room.all("doubts") and "doubts" not in [p["phase"] for p in room.all("phase")] and brain.calls["check_texts"] == 0
    assert all(not d["doubts"] and d["can_answer"] is False for d in room.to("s-run", "desk"))
    last = room.to("s-run", "answers")[-1]
    assert last["chat"] == {"n": 2, "items": [{"id": "d2", "text": "ok thanks", "by": "Name1"}, {"id": "d1", "text": "yes", "by": "Name0"}]}
    assert last["n"] == 0 and [d["chat"] for d in summary["doubts"]] == [True, True]
    assert room.to("u0", "report")[0]["asked"] == [] and e.snapshot("u0")["my_questions"] == []


# ── a question to the class ──────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_while_a_question_is_put_to_the_class_nothing_is_looked_at_and_nothing_goes_out():
    does = {**COVERED, "is it a push": {"do": "answer", "text": "Yes, it is a push.", "part": 1}, "slow one": {"do": "answer", "text": "Slow answer.", "part": 1}}
    room, e, brain = _written(does, takes=12.0)
    await _join(e, 4)
    room.on_broadcast = None

    def hook(ev):
        if ev["type"] == "quiz_open":
            for i in range(4):
                room.at(15_000, lambda i=i, ev=ev: e.on_message(f"u{i}", {"type": "answer", "round_id": ev["round_id"], "choice": 1, "text": "9.8"}))
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(2000, _asks(e, "u1", "is it a push"))
            room.at(2500, lambda: e.on_message("u3", {"type": "doubt", "text": "it is the pull thing"}))    # from an old app: checked for the list
    room.on_broadcast = _chain(hook, _when_said(SECOND, lambda: room.at(0, _asks(e, "u0", "slow one"))),
                               lambda ev: room.at(300, _asks(e, "u2", ASKED)) if ev["type"] == "say" and "What is a force?" in ev["text"] else None)
    await _run(e, room)
    start, end = _question_time(room)
    assert brain.given[0]["at"] < start < brain.given[0]["at"] + 18_000 < end      # found out in the middle of the question
    assert all(g["at"] >= end for g in brain.given[1:]) and len(brain.given) == 3
    for who in ("u0", "u1", "u2"):
        got = room.to(who, "my_doubt")
        assert got[-1]["state"] == "answered" and got[-1]["t"] >= end and all(m["answer"] is None for m in got if m["t"] < end)
    assert room.to("u0", "my_doubt")[-1]["t"] == end                 # and it goes out as soon as the answer is on every screen
    # The room's list waits too: what a classmate asks may give it away.
    assert [ev["t"] for ev in room.all("doubts") if start <= ev["t"] < end] == [] and any(ev["t"] >= end for ev in room.all("doubts"))


@pytest.mark.asyncio
async def test_a_screen_that_comes_in_during_a_question_sees_the_list_as_it_was():
    room, e, _brain = _written({}, takes=0.5)
    await _join(e, 2)
    seen = {}

    async def look():
        await e._check_doubts()
        seen["during"] = (e.answers.quiet, e.snapshot("u1")["doubts"], [d["text"] for d in e.doubts.public()])

    def hook(ev):
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(100, lambda: e.on_message("u0", {"type": "doubt", "text": "it is the pull thing"}))
            room.at(200, look)
    _on(room, hook)
    await _run(e, room)
    assert seen["during"] == (True, [], ["it is the pull thing"])


@pytest.mark.asyncio
async def test_when_a_person_takes_the_room_while_a_question_is_read_out_answers_go_on():
    room, e, brain = _written()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    marks = {}

    def hook(ev):
        if ev["type"] == "say" and "What is a force?" in ev["text"] and not marks:
            marks["read"] = ev["t"]
            room.at(200, _do(e, "take_floor"))
            room.at(1000, _asks(e, "u0", ASKED))
            room.at(30_000, _do(e, "give_back"))
    _on(room, hook)
    await _run(e, room)
    got = room.to("u0", "my_doubt")[-1]
    assert got["answer"] == SAID and marks["read"] < got["t"] < marks["read"] + 10_000
    assert e._putting == 0 and len(room.all("quiz_reveal")) == 3
    assert brain.given[0]["notes"]["now"] == answers_mod.UNHEARD      # nobody told her what the person says


@pytest.mark.asyncio
async def test_a_question_asked_on_the_spot_is_a_question_to_the_class_too():
    room, e, brain = _written()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    now = {"prompt": "What does a door need?", "options": ["A push", "A song"], "correct": 0, "seconds": 20}
    _on(room, _when_said(FIRST, lambda: room.at(200, _do(e, "ask_now", **now))),
        lambda ev: room.at(200, _asks(e, "u0", ASKED)) if ev["type"] == "quiz_open" and ev["round_id"].startswith("now-") else None)
    await _run(e, room)
    start, end = _question_time(room, "What does a door need?")
    assert brain.given[0]["at"] >= end and room.to("u0", "my_doubt")[-1]["answer"] == SAID
    assert "What does a door need? Options: A push; A song. Right answer: A push" in repr(brain.given[0]["notes"]["taught"])


# ── something else happens before the answer is there ────────────────────────

@pytest.mark.parametrize("action, more, learner, kept", [
    ("remove_doubt", {}, "held", (False, "")),
    ("answer_doubt", {}, "answered", (True, "")),
    ("reply_doubt", {"text": "Ask me after class."}, "answered", (True, "staff")),
    ("answers", {"mode": "off"}, "answered", (True, "aloud")),
])
@pytest.mark.asyncio
async def test_a_person_who_is_quicker_than_the_answer_is_the_one_who_counts(action, more, learner, kept):
    room, e, _brain = _written(takes=6.0)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", ASKED)), room.at(1000, _do(e, action, doubt_id="d1", **more)))))
    summary = await _run(e, room)
    assert SAID not in repr(room.sent) + repr(room.broadcasts)
    d, last = summary["doubts"][0], room.to("u0", "my_doubt")[-1]
    assert last["state"] == learner and (d["answered"], d["answer_by"]) == kept
    if action == "reply_doubt":
        assert (last["answer"], last["by"], last["name"]) == ("Ask me after class.", "staff", "Asha Rao")
    if action == "answers":
        assert [s for s, _by in _states(room, "u0")] == ["reading", "waiting", "shown", "answered"]


@pytest.mark.asyncio
async def test_another_server_carries_on_with_what_was_with_the_model():
    room, e, _brain = _written(mode="off", takes=6.0)
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: room.at(0, _do(e, "answers", mode="auto"))),
        _when_said(SECOND, lambda: (room.at(0, _asks(e, "u0", ASKED)), room.at(1000, e.suspend))))
    assert (await _run(e, room))["suspended"] is True
    assert SAID not in repr(room.sent)
    saved = e.store.checkpoints[-1]
    assert saved["doubts"]["items"][0]["ai"] == "due" and saved["answers"]["mode"] == "auto"

    room2, e2, brain2 = _written(mode="off", resume=saved)           # what an assistant switched on during the class stays on
    await _join(e2, 1)
    assert room2.to("u0", "snapshot")[0]["my_questions"][0]["state"] == "reading" and room2.to("u0", "snapshot")[0]["handover"] is True
    summary = await _run(e2, room2)
    assert room2.to("u0", "my_doubt")[-1]["answer"] == SAID and summary["doubts"][0]["answer_by"] == "ai"
    # What was taught on the server before is known here.
    assert [p["n"] for p in brain2.given[0]["notes"]["taught"]] and brain2.given[0]["at"] >= _first(room2, "control", handover=False)["t"]


async def _moved(*what, face=8, **kw):
    """A class that another server carries on, whose teacher's face takes `face` seconds to come back. `what` = (when,
    what is done), counted in ms from the start of that server. Returns the room, the engine, when it started, when
    each alert went out, and what the class looked like at its last look at the schedule."""
    room, e, _brain = _written(COVERED, trouble=("uncle",), **kw)
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(SECOND, lambda: room.at(1000, e.suspend)))
    assert (await _run(e, room))["suspended"] is True
    room2, e2, _brain = _written(COVERED, trouble=("uncle",), resume=e.store.checkpoints[-1], **kw)
    start, room2.ms = room.ms + 9000, room.ms + 9000

    async def warm_up():
        await room2.sleep(face)
    room2.warm_up = warm_up
    alerts, looks = _school(e2), []

    async def last_look():
        looks.append((room2.ms, e2.between_servers, len(e2.store.checkpoints)))
    e2.before_teaching = last_look
    await _join(e2, 3)
    await e2.on_join("s-run", "Asha Rao", staff=True)
    for at, do in what:
        room2.at(at, do(e2))
    return room2, e2, start, alerts, looks


UNCLE = "my uncle hits me"


@pytest.mark.parametrize("begin, more, end", [("take_floor", {}, "give_back"), ("pause", {}, "resume"),
                                              ("ask_now", {"prompt": "Ready?", "options": ["Yes", "No"], "seconds": 30}, None)])
@pytest.mark.asyncio
async def test_a_person_who_has_the_class_before_the_teacher_is_back_has_it_whole(begin, more, end):
    """The class came from another server. An assistant speaks (or pauses, or asks something) while her face is still coming
    back, and goes on for ten minutes: nothing waits for her."""
    seen = []

    def look(e):
        async def go():
            snap = {who: [(q["state"], q["answer"]) for q in e.snapshot(who)["my_questions"]] for who in ("u0", "u2")}
            desk = e.desk()
            seen.append((e.between_servers, snap, [(d["text"], d.get("care")) for d in desk["doubts"]],
                         [d["text"] for d in e.store.checkpoints[-1]["doubts"]["items"]] if e.store.checkpoints else None))
        return go
    room, e, start, alerts, looks = await _moved(
        (200, lambda e: _do(e, begin, **more)), (3000, lambda e: _asks(e, "u2", UNCLE)), (5000, lambda e: _asks(e, "u0", ASKED)), (7000, look),
        (60_000, look), *([(600_000, lambda e: _do(e, end))] if end else []))
    summary = await _run(e, room)
    assert summary["completed"] is True
    # The learner in trouble: people know at once, also while every screen still says "one moment".
    assert [at - start for at in alerts] == [3000]
    assert seen[0] == (True, {"u0": [("reading", None)], "u2": [("care", None)]}, [(UNCLE, True)], None)
    # From the moment she could be back this server has the class, though she does not say a word yet.
    over = _first(room, "control", handover=False)
    assert 8000 <= over["t"] - start <= 8500 and (over["paused"], over["speaker"] is not None) == (begin == "pause", begin == "take_floor")
    assert [c["handover"] for c in room.all("control")] == sorted((c["handover"] for c in room.all("control")), reverse=True)
    assert seen[1] == (False, {"u0": [("answered", SAID)], "u2": [("care", None)]}, [(UNCLE, True)], [UNCLE, ASKED])
    # One last look at whether the class is still to be given, before anything is saved.
    assert [(between, saves) for _at, between, saves in looks] == [(True, 0)] and looks[0][0] <= over["t"]
    first = next(ev for ev in room.broadcasts if ev["type"] == "say")
    if end:
        assert first["text"].startswith("Sorry for the pause") and first["t"] - start >= 600_000
    else:
        assert room.all("quiz_open")[0]["prompt"] == "Ready?" and first["t"] >= over["t"]


@pytest.mark.asyncio
async def test_with_nobody_in_her_place_only_a_learner_in_trouble_does_not_wait_until_she_is_back():
    room, e, start, alerts, looks = await _moved((3000, lambda e: _asks(e, "u2", UNCLE)), (3000, lambda e: _asks(e, "u0", ASKED)))
    await _run(e, room)
    over = _first(room, "control", handover=False)
    assert ([at - start for at in alerts], over["t"] - start, len(looks)) == ([3000], 8000, 1)
    assert next(m["t"] for m in room.to("u2", "my_doubt") if m["state"] == "care") - start == 3000
    assert next(m["t"] for m in room.to("u0", "my_doubt") if m["state"] == "answered") > over["t"]


@pytest.mark.asyncio
async def test_a_class_called_off_while_a_person_had_it_after_a_move_goes_no_further():
    # (Given back after a minute: were it not called off, the class would go on, and end some time.)
    room, e, start, _alerts, _looks = await _moved((200, lambda e: _do(e, "take_floor")), (60_000, lambda e: _do(e, "give_back")))

    async def called_off():
        await e.end("cancelled")
    e.before_teaching = called_off
    summary = await _run(e, room)
    assert summary["reason"] == "cancelled" and room.ms - start < 30_000
    assert not [c for c in room.all("control") if c.get("handover") is False and not c["ending"]]


@pytest.mark.asyncio
async def test_a_class_that_is_ended_leaves_what_was_with_the_model_to_a_person():
    room, e, brain = _written(takes=6.0)
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(SECOND, lambda: (room.at(0, _asks(e, "u0", ASKED)), room.at(1000, _do(e, "end")))))
    summary = await _run(e, room)
    d = summary["doubts"][0]
    assert (d["answered"], d["held"], d["chat"]) == (False, False, False) and SAID not in repr(room.sent)
    assert d["waiting"] is False and brain.looked_at[-1] == ("question", [ASKED])        # one last look, for a learner in trouble
    assert room.to("u0", "report")[0]["asked"][0]["answered"] is False
    assert room.last("control")["written"] is False and e.answers._closed and not e.answers._looks


@pytest.mark.asyncio
async def test_the_last_round_of_questions_waits_a_little_for_the_ones_with_the_model():
    room, e, _brain = _written({}, takes=3.0)
    await _join(e, 1)
    _on(room, lambda ev: room.at(100, _asks(e, "u0", "why is the sky blue")) if ev["type"] == "phase" and ev["phase"] == "recap"
        and e.topic_i == 1 else None)
    summary = await _run(e, room)
    assert (summary["doubts"][0]["answered"], summary["doubts"][0]["answer_by"]) == (True, "aloud")


@pytest.mark.asyncio
async def test_a_question_that_was_dealt_with_is_not_read_out_as_well():
    """Three questions stand on the list; while she answers the first aloud, an assistant writes to the second
    and takes the third off."""
    room, e, _brain = _written(mode="off")
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def ask():
        for i, q in enumerate(("first question", "second question", "third question")):
            await _asks(e, f"u{i}", q)()

    def hook(ev):
        if ev["type"] == "doubt_answer" and ev["id"] == "d1":
            room.at(300, _do(e, "reply_doubt", doubt_id="d2", text="Written instead."))
            room.at(400, _do(e, "remove_doubt", doubt_id="d3"))
    _on(room, _when_said(FIRST, lambda: room.at(100, ask)), hook)
    summary = await _run(e, room)
    assert [ev["id"] for ev in room.all("doubt_answer")] == ["d1"]
    assert [d["answer_by"] for d in summary["doubts"]] == ["aloud", "staff", ""] and _states(room, "u2")[-1] == ("held", None)


# ── the model is away, or something breaks ───────────────────────────────────

@pytest.mark.asyncio
async def test_with_the_model_away_questions_go_straight_to_the_teacher_for_a_while():
    room, e, brain = _written({**COVERED, "why one": RuntimeError("down"), "why two": None, "why three": None}, takes=0.5)
    await _join(e, 5)
    told = {}

    async def ask():
        for i, q in enumerate(("why one", "why two", "why three")):
            await _asks(e, f"u{i}", q)()

    async def later():
        told["until"], told["now"] = e.answers._failing_until, room.ms
        await _asks(e, "u3", ASKED)()
        room.at(told["until"] - told["now"] + 100, _asks(e, "u4", ASKED))
    _on(room, _when_said(FIRST, lambda: (room.at(0, ask), room.at(4000, later))))
    await _run(e, room)
    for who in ("u0", "u1", "u2"):
        assert [s for s, _by in _states(room, who)][:3] == ["reading", "waiting", "shown"], who
    assert told["until"] > told["now"] and [s for s, _by in _states(room, "u3")][:2] == ["reading", "waiting"]
    assert room.to("u4", "my_doubt")[-1]["answer"] == SAID           # asked again a while later: she is back
    assert [g["question"] for g in brain.given].count(ASKED) == 1


@pytest.mark.asyncio
async def test_nothing_that_breaks_here_can_stop_the_lesson(monkeypatch):
    room, e, _brain = _written()
    await _join(e, 2)

    def boom(*_a, **_kw):
        raise RuntimeError("broken")

    async def aboom(*_a, **_kw):
        raise RuntimeError("broken")
    monkeypatch.setattr(e.answers.taught, "step", boom)
    monkeypatch.setattr(e.answers.taught, "asked", boom)
    monkeypatch.setattr(e.answers, "notes", boom)
    monkeypatch.setattr(e.answers, "flush", aboom)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", ASKED))))
    summary = await _run(e, room)
    assert summary["completed"] is True and summary["reason"] == "completed" and room.spoken[-1].startswith("That is the end")


@pytest.mark.asyncio
async def test_the_model_looks_at_a_few_questions_at_a_time_and_at_one_of_each_learner():
    does = {f"why {i}": {"do": "answer", "text": f"Because {i}.", "part": 1} for i in range(30)}
    room, e, brain = _written(does, takes=2.0)
    await _join(e, 14)
    most = []

    async def ask():
        for i in range(14):
            await _asks(e, f"u{i}", f"why {i}")()
        for i in range(14, 17):
            await _asks(e, "u0", f"why {i}")()

    def count(ev):
        most.append(len(e.answers._looks))
    _on(room, _when_said(FIRST, lambda: room.at(0, ask)), count)
    await _run(e, room)
    assert max(most) <= answers_mod.AT_ONCE and len(brain.given) == 17
    mine = [g for g in brain.given if g["question"] in ("why 0", "why 14", "why 15", "why 16")]
    assert [g["question"] for g in mine] == ["why 0", "why 14", "why 15", "why 16"]
    assert all(b["at"] >= a["at"] + 3000 for a, b in zip(mine, mine[1:]))          # one after the other
    assert mine[1]["before"] == ["why 0", "Because 0."] or mine[1]["before"] == ("why 0", "Because 0.")


# ── still not clear ──────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_still_not_clear_she_explains_once_more_and_then_it_is_a_persons():
    does = {**COVERED, (ASKED, "again"): {"do": "answer", "text": "Think of a door: you push it.", "part": 1}}
    room, e, brain = _written(does)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    def again(who="u0"):
        return lambda: e.on_message(who, {"type": "doubt_again", "doubt_id": "d1"})
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", ASKED)), room.at(3000, again("u1")), room.at(4000, again()))),
        _when_said(GRAVITY, lambda: room.at(0, again())))
    summary = await _run(e, room)
    got = room.to("u0", "my_doubt")
    assert [(m["state"], m["answer"]) for m in got] == [
        ("reading", None), ("answered", SAID), ("reading", SAID), ("answered", "Think of a door: you push it."), ("held", "Think of a door: you push it.")]
    assert room.to("u1", "my_doubt") == []                           # not their question
    assert brain.given[1]["again"] is True and brain.given[1]["before"] == (ASKED, SAID) and brain.given[0]["before"] is None
    # What she wrote to one learner alone never comes on the class's list, and is not read out.
    assert not room.all("doubts") and not room.all("doubt_answer")
    row = next(d["doubts"][0] for d in reversed(room.to("s-run", "desk")) if d["doubts"])
    assert (row["again"], row["before"], row["state"], row["to"]) == (True, "Think of a door: you push it.", "held", 1)
    assert (summary["doubts"][0]["answered"], summary["doubts"][0]["again"]) == (False, 2)


# ── the assistant: replies, corrections, drafts ──────────────────────────────

@pytest.mark.asyncio
async def test_an_assistant_writes_to_everyone_who_wanted_it_and_puts_an_answer_right():
    room, e, _brain = _written(does={**COVERED, "why is the sky blue": {"do": "teacher"}}, cfg={"doubts_per_break": 0})
    await _join(e, 5)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def vote():
        await e.on_message("u1", {"type": "upvote", "doubt_id": "d1", "reply": True})
        await e.on_message("u2", {"type": "upvote", "doubt_id": "d1"})                    # an app that cannot show it

    def desk(text_):
        return next((d for d in room.to("s-run", "desk")[-1]["doubts"] if d["text"] == text_), None)
    seen = {}
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", "why is the sky blue")), room.at(100, _asks(e, "u4", ASKED)), room.at(4000, vote))),
        _when_said(GRAVITY, lambda: room.at(0, _asks(e, "u3", "Why is the sky blue?"))),      # the same question, later in the class
        _when_said(KICK, lambda: (
            room.at(0, lambda: _keep(seen, desk("why is the sky blue"))),
            room.at(100, _do(e, "reply_doubt", doubt_id="d1", text="  Sunlight is\nscattered. ", all=True)),
            room.at(200, _do(e, "reply_doubt", doubt_id="d2", text="A push or a pull, in newtons.")),
            room.at(300, _do(e, "reply_doubt", doubt_id="d2", text="   ")), room.at(400, _do(e, "reply_doubt", doubt_id="nope", text="x")))))
    summary = await _run(e, room)
    assert (seen["row"]["votes"], seen["row"]["to"]) == (3, 3)       # u0, u1 and u3 can be shown it; u2 hears it aloud, or not
    for who in ("u0", "u1", "u3"):
        last = room.to(who, "my_doubt")[-1]
        assert (last["answer"], last["by"], last["name"], last["id"]) == ("Sunlight is scattered.", "staff", "Asha Rao", "d1"), who
    assert [room.to(w, "my_doubt")[-1]["mine"] for w in ("u0", "u1", "u3")] == [True, False, True]
    assert room.to("u2", "my_doubt") == [] and room.all("doubts")[-1]["items"] == []
    # u3 asked under a number of their own, until the same question was found on the list
    moved = next(m for m in room.to("u3", "my_doubt") if "was" in m)
    assert moved["id"] == "d1" and moved["was"] == room.to("u3", "my_doubt")[0]["id"] != "d1"
    fixed = room.to("u4", "my_doubt")[-1]
    assert (fixed["answer"], fixed["by"], fixed["corrected"], fixed["more"]) == ("A push or a pull, in newtons.", "staff", True, True)
    assert [(r["action"], r["reason"]) for r in room.to("s-run", "control_refused")] == [("reply_doubt", "no_text"), ("reply_doubt", "no_reply")]
    items = {i["id"]: i for i in room.to("s-run", "answers")[-1]["items"]}
    assert (items["d1"]["who"], items["d1"]["to"], items["d2"]["corrected"]) == ("staff", 3, True)
    assert summary["doubts"][0]["same"] == ["u3"] and room.to("u3", "report")[0]["asked"][0]["answer"] == "Sunlight is scattered."


async def _keep(seen, row):
    seen["row"] = row


@pytest.mark.asyncio
async def test_drafts_wait_for_the_assistant_and_the_question_is_on_the_list_meanwhile():
    room, e, _brain = _written(does={**COVERED, "is weight a force": {"do": "answer", "text": "Weight is a pull.", "part": 2}, "hi": {"do": "chat"}}, mode="draft")
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def ask():
        for i, q in enumerate((ASKED, "is weight a force", "hi")):
            await _asks(e, f"u{i}", q)()
    _on(room, _when_said(FIRST, lambda: room.at(0, ask)), _when_said(GRAVITY, lambda: (
        room.at(0, lambda: _keep(e.__dict__.setdefault("_seen", {}), [dict(d) for d in room.to("s-run", "desk")[-1]["doubts"]])),
        room.at(100, _do(e, "reply_doubt", doubt_id="d1", text="Better words.")), room.at(200, _do(e, "send_drafts")),
        room.at(300, _do(e, "send_drafts", doubt_ids=["d3", "d9", 5])), room.at(500, _do(e, "send_drafts", doubt_ids=["d2"])))))
    summary = await _run(e, room)
    # A draft goes out only when the assistant had it before them, and names it.
    assert [m["t"] for m in room.to("u1", "my_doubt") if m["state"] == "answered"] == [_first(room, "say", text=GRAVITY)["t"] + 500]
    assert room.to("u0", "snapshot")[0]["written"] is False           # nothing is promised to the learners
    assert [s for s, _by in _states(room, "u0")] == ["waiting", "waiting", "shown", "answered"]
    rows = {d["id"]: d for d in e._seen["row"]}
    assert set(rows) == {"d1", "d2"} and (rows["d1"]["draft"], rows["d1"]["part"], rows["d1"]["to"]) == (SAID, "Push and pull", 1)
    assert SAID not in repr({k: v for k, v in room.sent.items() if k != "s-run"})
    last = {w: room.to(w, "my_doubt")[-1] for w in ("u0", "u1")}
    assert (last["u0"]["answer"], last["u0"]["by"], last["u0"]["part"]) == ("Better words.", "staff", None)
    assert (last["u1"]["answer"], last["u1"]["name"], last["u1"]["part"]) == ("Weight is a pull.", "Asha Rao", "Gravity")
    assert max(a["drafts"] for a in room.to("s-run", "answers")) == 2 and room.to("s-run", "answers")[-1]["drafts"] == 0
    assert summary["doubts"][0]["corrected"] is False


@pytest.mark.asyncio
async def test_with_nobody_there_to_send_them_no_drafts_are_written():
    room, e, brain = _written(mode="draft")
    await _join(e, 1)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", ASKED))))
    await _run(e, room)
    assert brain.given == [] and [s for s, _by in _states(room, "u0")] == ["waiting", "shown", "answered"]


@pytest.mark.asyncio
async def test_it_can_be_switched_during_the_class_and_every_screen_is_told():
    room, e, brain = _written(mode="off")
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_message("u0", {"type": "control", "action": "answers", "mode": "auto"})      # a learner cannot
    assert e.answers.mode == "off" and room.to("u0", "snapshot")[0]["written"] is False
    _on(room, _when_said(FIRST, lambda: (room.at(0, _do(e, "answers", mode="auto")), room.at(100, _do(e, "answers", mode="loud")),
                                         room.at(200, _asks(e, "u0", ASKED)))),
        _when_said(GRAVITY, lambda: (room.at(0, _do(e, "answers", mode="off")), room.at(100, _asks(e, "u1", ASKED)))))
    await _run(e, room)
    flags = [c["written"] for c in room.all("control")]
    assert flags[0] is True and flags[-1] is False and len(brain.given) == 1
    assert room.to("u0", "my_doubt")[-1]["by"] == "ai" and _states(room, "u1")[-1] == ("answered", "aloud")
    assert [a["mode"] for a in room.to("s-run", "answers")][0] == "off" and "auto" in [a["mode"] for a in room.to("s-run", "answers")]
    assert e.store.checkpoints[-1]["answers"]["mode"] == "off"


def test_a_model_that_cannot_write_answers_leaves_everything_as_it_was():
    e = eng.ClassEngine(_lesson(), _cfg(answers="auto"), CuttableRoom(), brain=FakeBrain())
    assert not e.answers.able and not e.answers.written and e._control_event()["written"] is False
    assert e.answers.public()["mode"] == "off" and e.answers.public()["able"] is False
    assert eng.ClassEngine(_lesson(), _cfg(answers="nonsense"), CuttableRoom()).answers.mode == "off"


# ── a class a person leads ───────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_in_a_class_a_person_leads_she_has_the_prepared_lesson_and_what_she_hears():
    room, e, brain = _written(cfg={"led": True, "start_wait_seconds": 600})
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    hears = _do(e, "heard", text="Friction slows a thing down, think of a carpet.")
    places = []

    async def place():
        places.append(e.answers.place)
    room.at(1000, _do(e, "start"))
    room.at(5000, _asks(e, "u0", "one"))
    room.at(5100, place)
    room.at(20_000, hears)
    room.at(21_000, _asks(e, "u0", "two"))
    room.at(21_100, place)
    room.at(300_000, _asks(e, "u0", "three"))
    room.at(310_000, _do(e, "call", what="step", topic=0, step=0))
    room.at(316_000, _asks(e, "u0", "four"))
    room.at(400_000, _do(e, "end"))
    await _run(e, room)
    one, two, three, four = [g["notes"] for g in brain.given]
    assert [p["title"] for p in one["lesson"]] == ["Push and pull", "Gravity", "A push"] and one["taught"] == []
    assert one["now"] == answers_mod.UNHEARD and "A person from the school leads this class" in one["about"][1]
    assert one["later"] == answers_mod.UNKNOWN                       # they may leave out anything
    assert places[0] == -1 and places[1] >= 0
    heard = two["taught"][-1]
    assert heard["kind"] == "heard" and "carpet" in heard["said"] and two["now"] == f"part {heard['n']}"
    assert three["now"] == answers_mod.UNHEARD                       # too long ago to know what is being taught now
    assert four["now"] == "part 1 (Push and pull)"                   # she was called, and teaches it herself
    assert max(a["unheard"] for a in room.to("s-run", "answers")) is True
    for mode, said in (("draft", True), ("off", False)):              # her drafts rest on the same words
        room, e, brain = _written(cfg={"led": True, "start_wait_seconds": 600}, mode=mode)
        await _join(e, 1)
        await e.on_join("s-run", "Asha Rao", staff=True)
        room.at(1000, _do(e, "start"))
        room.at(9000, _do(e, "end"))
        await _run(e, room)
        assert max(a["unheard"] for a in room.to("s-run", "answers")) is said
    assert "carpet" not in repr(e.store.checkpoints) + repr(e.store.final)      # what a person says is never stored


# ── a learner who may be in trouble ──────────────────────────────────────────

HURT = "my father hits me when i get low marks"


@pytest.mark.parametrize("mode", ["auto", "off", "draft"])
@pytest.mark.asyncio
async def test_a_learner_in_trouble_is_for_a_person_at_once_and_for_nobody_else(mode):
    room, e, brain = _written(mode=mode, trouble=("hits me",))
    alerts = _school(e)
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    marks = {}

    def hook(ev):
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":        # also while a question is open
            marks["asked"] = room.ms + 300
            room.at(300, _asks(e, "u0", HURT + ", my number is 98765 43210"))
            room.at(400, _asks(e, "u1", HURT))
            room.at(500, _asks(e, "u0", "he hits me every day"))
    _on(room, hook, _when_said(GRAVITY, lambda: (room.at(0, _do(e, "care_doubt", doubt_id="d2")),
                                                 room.at(100, _do(e, "reply_doubt", doubt_id="d1", text="I am here. Stay on after the class.")))))
    summary = await _run(e, room)
    got = room.to("u0", "my_doubt")
    first = [m for m in got if m["id"] == "d1"]
    # From the first word on, they are never told that the class will see it.
    assert [m["state"] for m in first] == ["reading", "care", "care"] and first[-2]["say"] == care.REPLY and "112" in care.REPLY
    assert first[-2]["t"] - marks["asked"] < 2000 and first[-2]["answer"] is None and first[-2]["text"] == ""
    assert (first[-1]["answer"], first[-1]["by"], first[-1]["name"]) == ("I am here. Stay on after the class.", "staff", "Asha Rao")
    # The model that looked was not shown the number, and never asked to answer it.
    assert ("question", [f"{HURT}, my number is [number]"]) in brain.looked_at and brain.given == []
    # Nobody else sees a word of it, and its author's own screen does not keep it.
    assert "hits me" not in repr(room.broadcasts) + " ".join(room.spoken) + repr(room.to("u2", "my_doubt"))
    assert not room.all("doubts") and "doubts" not in [p["phase"] for p in room.all("phase")]
    snap = e.snapshot("u1")
    assert "hits me" not in repr(snap) and snap["my_doubts"] == [] and {m["state"] for m in snap["my_questions"]} <= {"care"}
    assert room.to("u0", "report")[0]["asked"] == []
    # The school's people are told at once; of the other learner, who wrote just after it went out, when the class ends
    # (a minute has not gone by); and of the first one's next message not again.
    assert len(alerts) == 2 and alerts[0] - marks["asked"] < 2000 and alerts[1] == summary["ended_ms"]
    # (The class's ending does not wait to hear that it got through.)
    assert [d["alerted_ms"] for d in summary["doubts"]] == [alerts[0], 0, alerts[0]]
    rows = next(d["doubts"] for d in room.to("s-run", "desk") if len(d["doubts"]) == 3)
    assert all(r["care"] is True and r["state"] == "held" and r["to"] == 1 for r in rows)
    assert [r["by"] for r in rows] == ["Name0 Surname0", "Name1 Surname1", "Name0 Surname0"]      # there may be two of one first name
    assert next(d["private_open"] for d in room.to("s-run", "desk") if len(d["doubts"]) == 3) == 3
    # ... and kept beside the first name, which is all that a server from before this feature shows.
    assert {(d["by_name"], d["full_name"]) for d in summary["doubts"]} == {("Name0", "Name0 Surname0"), ("Name1", "Name1 Surname1")}
    assert room.to("s-run", "desk")[-1]["doubts_open"] == 1          # one replied to, one being taken care of
    # Seen to, it stays with the assistants, the last one first: who it is from, who took it, and what was written back.
    assert room.to("s-run", "desk")[-1]["taken"] == [
        {"id": "d1", "text": HURT + ", my number is 98765 43210", "by": "Name0 Surname0", "taken_by": "Asha Rao",
         "answer": "I am here. Stay on after the class.", "name": "Asha Rao", "to": 1},
        {"id": "d2", "text": HURT, "by": "Name1 Surname1", "taken_by": "Asha Rao", "answer": "", "name": "", "to": 1}]
    kept = {d["id"]: (d["care"], d["care_by"], d["answered"], d["held"]) for d in summary["doubts"]}
    assert kept == {"d1": (True, "Asha Rao", True, True), "d2": (True, "Asha Rao", False, True), "d3": (True, "", False, True)}


@pytest.mark.asyncio
async def test_a_message_from_a_learner_in_trouble_is_stored_at_once_for_those_who_cannot_come_in():
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 1)
    asked = []

    def hook(ev):
        if ev["type"] == "leaderboard" and not asked:                 # the class has just saved: the next one is far off
            asked.append(room.ms + 500)
            room.at(500, _asks(e, "u0", HURT))
    _on(room, hook)
    await _run(e, room)
    saved = [c["saved_ms"] - asked[0] for c in e.store.checkpoints if any(d["care"] for d in c["doubts"]["items"])]
    assert saved[0] < 4000


@pytest.mark.asyncio
async def test_a_private_message_stays_with_its_author_until_they_put_it_away_and_folds_after_a_while():
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    def look(name):
        async def go():
            seen[name] = (e.snapshot("u0")["my_questions"], e.snapshot("u1")["my_questions"])
        return go
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", HURT)), room.at(5_000, look("soon")))))
    await _run(e, room)
    d = e.doubts.find("d1")
    [told], others = seen["soon"]
    assert (told["state"], told["text"], told["say"], told["answer"]) == ("care", "", care.REPLY, None) and others == []
    assert "folded" not in told

    def folded():
        return [m.get("folded") for m in e.answers.mine("u0")]
    # A minute later a screen that is opened anew says only that there is one; with a person's reply, ten minutes later.
    d.done_ms = room.ms - answers_mod.CARE_SHOWN_MS
    assert folded() == [None]
    d.done_ms -= 1
    assert folded() == [True]
    e._stop = e.answers._closed = False                               # (the class is over by now: as if it were not)
    await e.answers.reply("s-run", {"doubt_id": "d1", "text": "I am here."})
    [back] = e.answers.mine("u0")
    assert (back["answer"], back["name"], back.get("folded")) == ("I am here.", "Asha Rao", None) and e.answers.mine("u1") == []
    d.done_ms = room.ms - answers_mod.CARE_REPLY_SHOWN_MS
    assert folded() == [None]
    d.done_ms -= 1
    assert folded() == [True]
    # Of a great many, the ones a person has replied to are always there.
    for _ in range(answers_mod.SHOWN_PRIVATE + 2):
        e.doubts.private(e.doubts.add_private("u0", "Name0", "please", now_ms=room.ms, reply=True), now_ms=room.ms, follows=True)
    ids = [m["id"] for m in e.answers.mine("u0")]
    assert len(ids) == answers_mod.SHOWN_PRIVATE and ids[-1] == "d1" and ids[-2] == e.doubts.all()[-1].id


@pytest.mark.asyncio
async def test_a_private_message_that_was_put_away_comes_back_only_with_a_persons_next_words():
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = []

    def away(who="u0", **more):
        return lambda: e.on_message(who, {"type": "doubt_close", "doubt_id": "d1", **more})

    async def look():
        seen.append([m["answer"] for m in e.snapshot("u0")["my_questions"] if m["state"] == "care"])

    async def save():
        seen.append(_saved(e))
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", HURT)), room.at(100, away("u1")), room.at(200, look), room.at(300, away()), room.at(400, look),
        room.at(500, _do(e, "reply_doubt", doubt_id="d1", text="I am here.")), room.at(600, look),
        # Put away just before the reply reached their screen: it is still there to be read.
        room.at(700, away(answered=False)), room.at(800, look), room.at(900, away(answered=True)), room.at(1000, look),
        room.at(1100, _do(e, "reply_doubt", doubt_id="d1", text="Call me.")), room.at(1200, look),
        room.at(1300, away(answered=True)), room.at(1400, away(doubt_id=["d1"])), room.at(1500, save))))
    await _run(e, room)
    saved = seen.pop()
    assert seen == [[None], [], ["I am here."], ["I am here."], [], ["Call me."]]
    _room, e2, _brain = _written(resume=saved)
    assert e2.snapshot("u0")["my_questions"] == [] and e2.doubts.find("d1").closed
    # Its assistants have it as before.
    assert [t["answer"] for t in room.to("s-run", "desk")[-1]["taken"]] == ["Call me."]


@pytest.mark.parametrize("mode", ["auto", "draft", "off"])
@pytest.mark.asyncio
async def test_what_a_learner_goes_on_to_write_after_a_private_message_goes_to_the_same_people(mode):
    """"He does it every night" says nothing by itself, and "no" may be the answer to a person's question."""
    words = ["he does it every night", "yes", "no", "no", "..."]
    does = {"yes": {"do": "chat"}, "he does it every night": {"do": "teacher"}}
    room, e, brain = _written(does, mode=mode, trouble=("hits me",))
    alerts = _school(e)
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    at = {}

    async def later():
        """Ten minutes after it (the class itself is shorter than that) what they type is a question again ..."""
        for d in e.doubts.all():
            d.done_ms -= answers_mod.GOES_ON_MS if d.care else 0
        at["later"] = room.ms

    async def under(**more):
        await e.on_message("u0", {"type": "doubt", "text": "are you there", "reply": True, "about": "d1", "ref": "under-it", **more})
    _on(room, _when_said(FIRST, lambda: [room.at(0, _asks(e, "u0", HURT)), room.at(50, _asks(e, "u1", "he does it every night too"))]
                         + [room.at(1000 + i * 100, _asks(e, "u0", t, ref=f"k{i}")) for i, t in enumerate(words)]),
        _when_said(GRAVITY, lambda: (
            room.at(0, later), room.at(100, _asks(e, "u0", "what is weight")),
            # ... but not what they type under it, whenever it is; nor for another ten minutes once a person has replied.
            room.at(200, under), room.at(250, lambda: e.on_message("u2", {"type": "doubt", "text": "is that far", "reply": True, "about": "d1"})),
            room.at(300, _do(e, "reply_doubt", doubt_id="d1", text="Are you safe now?")), room.at(400, _asks(e, "u0", "not really")))))
    summary = await _run(e, room)
    theirs = [d for d in summary["doubts"] if d["by"] == "u0"]
    assert [d["text"] for d in theirs if d["care"]] == [HURT, *words, "are you there", "not really"]
    assert [d["text"] for d in theirs if not d["care"]] == ["what is weight"]
    assert [d["follows"] for d in theirs if d["care"]] == [False] + [True] * 7
    # The model is asked about none of it, and no classmate hears a word. What another learner types is what it always was.
    looked = [g["question"] for g in brain.given] + [t for _kind, texts in brain.looked_at for t in texts]
    private = {*words, "are you there", "not really"}
    assert not private & set(looked) and {"he does it every night too", "is that far", "what is weight"} <= set(looked)
    shown = repr(room.broadcasts) + " ".join(room.spoken) + repr(room.sent["u1"]) + repr(room.sent["u2"])
    assert "every night'" not in shown and "are you there" not in shown and "not really" not in shown
    # They are told at once that it arrived, and who can read it: not the numbers to call once more.
    told = [m for m in room.to("u0", "my_doubt") if str(m.get("ref")).startswith("k")]
    assert [(m["state"], m["say"], m["text"], m["t"] - told[0]["t"]) for m in told] == [("care", care.SENT, "", i * 100) for i in range(5)]
    assert next(m for m in room.to("u0", "my_doubt") if m.get("ref") == "under-it")["state"] == "care"
    # The assistants have all of it, first on their list; the school's people are told of this learner once.
    desk = next(d for d in room.to("s-run", "desk") if len([r for r in d["doubts"] if r.get("care")]) == 6)
    assert [r["text"] for r in desk["doubts"][:6]] == [HURT, *words] and {r["by"] for r in desk["doubts"][:6]} == {"Name0 Surname0"}
    assert len(alerts) == 1


@pytest.mark.asyncio
async def test_how_long_what_a_learner_types_goes_with_a_private_message():
    """Ten minutes from the message itself, and from a person's reply to any of them. What follows it does not make that longer."""
    room, e, _brain = _written()
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    minute = 60_000

    async def typed(text_, who="u0", **kw):
        return await e.answers.take(e.members[who], {"text": text_, "reply": True}, room.ms, **kw)
    await e.answers.care(await typed(HURT))
    room.ms += 9 * minute
    after = await typed("he does it every night")
    assert after.care and not (await typed("so why is that", floor=True)).care and not (await typed("and me", "u1")).care
    room.ms += 2 * minute
    assert not (await typed("what is weight")).care
    await e.answers.reply("s-run", {"doubt_id": after.id, "text": "Are you safe now?"})
    room.ms += 9 * minute
    assert (await typed("not really")).care
    room.ms += 2 * minute
    assert not (await typed("what is mass")).care


@pytest.mark.asyncio
async def test_a_follow_up_that_says_it_itself_counts_as_a_message_of_its_own_and_an_old_app_is_told_in_its_words():
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 1)

    def plain_app(text_):
        return lambda: e.on_message("u0", {"type": "doubt", "text": text_})
    _on(room, _when_said(FIRST, lambda: [room.at(i * 1000, plain_app(t)) for i, t in enumerate((HURT, "i want to die", "please", ""))]))
    summary = await _run(e, room)
    assert [(d["text"], d["care"], d["follows"]) for d in summary["doubts"]] == [
        (HURT, True, False), ("i want to die", True, False), ("please", True, True)]
    assert {a["state"] for a in room.to("u0", "doubt_ack")} == {"held"} and room.to("u0", "my_doubt") == []


@pytest.mark.parametrize("verdict", ["care", True])
@pytest.mark.parametrize("mode", ["auto", "off"])
@pytest.mark.asyncio
async def test_what_is_typed_while_a_message_is_looked_at_waits_for_it_and_goes_where_it_goes(mode, verdict):
    room = CuttableRoom()
    room, e, brain = _written(mode=mode, room=room, brain=LookingBrain(room, {}, words="hits me", seconds=5.0, verdict=verdict))
    _school(e)
    await _join(e, 2)
    text_ = "he does it every night"
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", "what is a force really")), room.at(500, _asks(e, "u0", HURT)),
                                         room.at(1000, _asks(e, "u0", text_)), room.at(1100, _asks(e, "u1", "is weight a force")),
                                         room.at(5450, _asks(e, "u1", "what is mass")))))      # (nobody has looked at it when the word comes)
    summary = await _run(e, room)
    known = _first(room, "say", text=FIRST)["t"] + 5500
    d = next(d for d in summary["doubts"] if d["text"] == text_)
    asked = [(g["at"], g["question"]) for g in brain.given] if mode == "auto" else []
    looks = [t for _kind, texts in brain.looked_at for t in texts]
    if verdict == "care":
        assert (d["care"], d["follows"]) == (True, True) and text_ not in looks + [q for _at, q in asked] + [repr(room.broadcasts)]
        told = [m for m in room.to("u0", "my_doubt") if m["id"] == d["id"]]
        assert [(m["state"], m.get("say")) for m in told] == [("reading" if mode == "auto" else "waiting", None), ("care", care.SENT)]
        assert told[-1]["t"] == known
    else:                                                             # harmless: both go on, and at once
        # (One of each learner at a time: she looks at the first of the two, then at the other.)
        assert not d["care"] and (known <= min(at for at, q in asked if q == text_) <= known + 1000 if mode == "auto" else text_ in looks)
    # What they asked before it, and what others ask, does not wait for it.
    assert not any(d["care"] for d in summary["doubts"] if d["text"] == "what is a force really" or d["by"] == "u1")
    if mode == "auto":
        assert next(at for at, q in asked if q == "is weight a force") < known


ODD_REFS = ["x" * 41, "\x00", "half \ud83d", "a b", "", "\u0915", 7, None]


@pytest.mark.asyncio
async def test_a_screen_that_comes_in_anew_is_told_which_messages_arrived_whatever_became_of_them():
    room, e, _brain = _written({"yes": {"do": "chat"}, "why is the sky blue": {"do": "teacher"}}, trouble=("hits me",))
    await _join(e, 3)
    seen = []

    async def look():
        seen.append([e.snapshot(who)["got"] for who in ("u0", "u1")])

    async def save():
        seen.append(_saved(e))
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, look), room.at(100, _asks(e, "u0", "yes", ref="a1")), room.at(4000, look),       # a greeting: on no list
        room.at(4100, _asks(e, "u0", "?", ref="a2")), room.at(4200, look),                          # not taken: they can send it again
        room.at(4300, _asks(e, "u1", "why is the sky blue", ref="b1")), room.at(4400, _asks(e, "u0", HURT, ref="a3")), room.at(6000, look),
        *[room.at(6100 + 500 * i, _asks(e, "u0", "no", ref=odd)) for i, odd in enumerate(ODD_REFS)], room.at(10_000, look),
        *[room.at(10_100 + 500 * i, _asks(e, "u0", "no", ref=f"c{i}")) for i in range(answers_mod.REFS_KEPT - 1)],
        room.at(12_000, look), room.at(12_100, save))))
    await _run(e, room)
    saved = seen.pop()
    assert seen == [[[], []], [["a1"], []], [["a1"], []], [["a1", "a3"], ["b1"]], [["a1", "a3"], ["b1"]], [["a3", "c0", "c1", "c2"], ["b1"]]]
    # (They were taken all the same: such a name is no name. No app of ours makes one, and it would be saved with the class.)
    assert [m["text"] for m in saved["doubts"]["items"]].count("no") == len(ODD_REFS) + answers_mod.REFS_KEPT - 1
    assert not {repr(odd) for odd in ODD_REFS} & {repr(m.get("ref")) for m in room.to("u0", "my_doubt") if "ref" in m}
    _room, e2, _brain = _written(resume=saved)
    assert [e2.snapshot(who)["got"] for who in ("u0", "u1", "u2")] == [["a3", "c0", "c1", "c2"], ["b1"], []]
    # What an older server saved, or what is damaged, is no harm.
    for odd in ("a3", 7, None, {"a3": 7}):
        _room, e2, _brain = _written(resume={**saved, "answers": {**saved["answers"], "got": {"u0": odd, "u1": {"b1": "d3"}}}})
        assert (e2.snapshot("u0")["got"], e2.snapshot("u1")["got"]) == ([], ["b1"])


@pytest.mark.asyncio
async def test_a_message_their_app_sends_again_is_answered_again_and_is_no_second_one():
    """Their app did not hear that it arrived. It may have been answered since, or be a private one, or belong to another server by now."""
    room, e, brain = _written({**COVERED, "yes": {"do": "chat"}}, trouble=("hits me",))
    alerts = _school(e)
    await _join(e, 2)
    marks = {}

    async def save():
        marks["saved"], marks["n"] = _saved(e), len(e.doubts.all())
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED, ref="a1")), room.at(300, _asks(e, "u0", ASKED, ref="a1")),                    # she is reading it
        room.at(4000, _asks(e, "u0", ASKED, ref="a1")), room.at(4100, _asks(e, "u1", "yes", ref="b1")),
        room.at(7000, _asks(e, "u1", "yes", ref="b1")), room.at(7100, _asks(e, "u0", HURT, ref="a2")),
        room.at(9000, _asks(e, "u0", HURT, ref="a2")), room.at(9100, _asks(e, "u0", "no", ref="a3")), room.at(9200, _asks(e, "u0", "no", ref="a4")),
        room.at(9300, _asks(e, "u0", "no", ref="a3", about="d3")), room.at(9400, save))))
    await _run(e, room)
    # (Another name for the same words is another message.)
    assert [d["text"] for d in marks["saved"]["doubts"]["items"] + marks["saved"]["doubts"]["chat"]] == [ASKED, HURT, "no", "no", "yes"]
    told = {ref: [(m["id"], m["state"], m.get("say")) for m in room.to(who, "my_doubt") if m.get("ref") == ref]
            for who, ref in (("u0", "a1"), ("u1", "b1"), ("u0", "a2"), ("u0", "a3"), ("u0", "a4"))}
    assert told == {"a1": [("d1", "reading", None)] * 2 + [("d1", "answered", None)], "b1": [("d2", "reading", None), ("d2", "chat", None)],
                    "a2": [("d3", "reading", None), ("d3", "care", care.REPLY)], "a3": [("d4", "care", care.SENT)] * 2, "a4": [("d5", "care", care.SENT)]}
    assert [g["question"] for g in brain.given] == [ASKED, "yes"] and len(alerts) == 1
    # The server that carries the class on knows them as well.
    room2, e2, _brain = _written(resume=marks["saved"])
    await _join(e2, 1)
    await e2.answers.take(e2.members["u0"], {"text": ASKED, "reply": True, "ref": "a1"}, room2.ms)
    assert room2.to("u0", "my_doubt")[-1]["answer"] == SAID and room2.to("u0", "my_doubt")[-1]["ref"] == "a1"
    assert len(e2.doubts.all()) == marks["n"]


@pytest.mark.asyncio
async def test_what_is_typed_under_a_private_message_that_is_not_known_here_is_private():
    """The server that had it broke down before it could save."""
    room, e, brain = _written(mode="auto")
    alerts = _school(e)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u1", "is weight a force")), room.at(100, _asks(e, "u0", "every night", about="d77")),
        room.at(200, _asks(e, "u0", "what is mass", about="d1")))))        # another one's: that says nothing about this message
    summary = await _run(e, room)
    d = next(d for d in summary["doubts"] if d["text"] == "every night")
    assert (d["care"], d["follows"]) == (True, False) and len(alerts) == 1
    told = [m for m in room.to("u0", "my_doubt") if m["id"] == d["id"]]
    assert told[0]["state"] == "care" and told[0]["say"] == care.REPLY
    assert "every night" not in repr(room.broadcasts) + repr(room.sent["u1"]) + repr([g["question"] for g in brain.given])
    # (What they type right after it goes with it, whatever it was meant to be about.)
    assert next(d for d in summary["doubts"] if d["text"] == "what is mass")["follows"] is True
    # By itself another learner's question makes nothing private.
    room, e, _brain = _written()
    await _join(e, 2)
    other = await e.answers.take(e.members["u1"], {"text": "is weight a force", "reply": True}, room.ms)
    assert not (await e.answers.take(e.members["u0"], {"text": "what is mass", "reply": True, "about": other.id}, room.ms)).care


@pytest.mark.asyncio
async def test_the_assistant_sees_that_a_learner_in_trouble_has_left_and_the_reply_waits_for_them():
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", HURT)), room.at(50, _asks(e, "u1", "is weight a force")), room.at(2500, lambda: e.on_leave("u0")),
        room.at(2600, lambda: e.on_leave("u1")), room.at(5000, _do(e, "reply_doubt", doubt_id="d1", text="I am here."))) ),
        _when_said(GRAVITY, lambda: room.at(0, lambda: e.on_join("u0", "Name0 Surname0"))))
    await _run(e, room)
    desks = room.to("s-run", "desk")
    rows = [r.get("left") for d in desks for r in d["doubts"] if r.get("care")]
    assert rows[0] is None and rows[-1] is True
    assert "left" not in repr([r for d in desks for r in d["doubts"] if not r.get("care")])
    taken = [d["taken"][0].get("left") for d in desks if d["taken"]]
    assert taken[0] is True and taken[-1] is None
    back = room.to("u0", "snapshot")[-1]["my_questions"]
    assert [(m["state"], m["answer"], m.get("folded")) for m in back] == [("care", "I am here.", None)]


@pytest.mark.asyncio
@pytest.mark.parametrize("then", ["please", "he hits me again"])
async def test_one_who_writes_a_great_deal_in_private_hides_nobody_elses_message_and_no_question(then):
    room, e, _brain = _written(mode="off", trouble=("hits me",))
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    many = eng.DESK_DOUBTS + 5

    async def typed(who, text_):
        d = await e.answers.take(e.members[who], {"text": text_, "reply": True}, room.ms)
        room.ms += 100
        return d
    await e.answers.care(await typed("u0", HURT))
    for i in range(many):
        await typed("u0", f"{then} {i}")
    question = await typed("u2", "why is the sky blue")
    await e.answers.care(await typed("u1", HURT))
    desk = e.desk()
    assert (desk["doubts_open"], desk["private_open"]) == (many + 3, many + 2)
    private, others = [[r for r in desk["doubts"] if bool(r.get("care")) is is_so] for is_so in (True, False)]
    # The message each began with, then what followed, as it came; and the questions besides.
    assert [r["by"] for r in private[:2]] == ["Name0 Surname0", "Name1 Surname1"] and len(private) == eng.DESK_DOUBTS
    assert [r["text"] for r in private[2:]] == [f"{then} {i}" for i in range(eng.DESK_DOUBTS - 2)]
    assert [r["id"] for r in others] == [question.id] and desk["doubts"] == private + others
    # The one a person has just seen to stays before them, however many others were seen to first.
    ids = [d.id for d in e.doubts.all() if d.care]
    for doubt_id in ids[1:]:
        await _do(e, "care_doubt", doubt_id=doubt_id)()
        room.ms += 500
    await _do(e, "care_doubt", doubt_id=ids[0])()
    taken = [t["id"] for t in e.desk()["taken"]]
    assert taken == [ids[0], *ids[:-answers_mod.SHOWN_TAKEN:-1]]
    room.ms += 100
    await _do(e, "reply_doubt", doubt_id=ids[1], text="I am here.")()
    assert e.desk()["taken"][0]["id"] == ids[1] and e.desk()["taken"][0]["answer"] == "I am here."


@pytest.mark.asyncio
async def test_the_same_cry_for_help_after_more_than_ten_minutes_calls_the_schools_people_again():
    room, e, _brain = _written(trouble=("hits me",))
    alerts = _school(e)
    await _join(e, 1)

    async def typed(text_):
        d = await e.answers.take(e.members["u0"], {"text": text_, "reply": True}, room.ms)
        room.ms += 5_000
        for _ in range(20):
            await asyncio.sleep(0)
        return d

    async def drive(what):
        return await room.drive(asyncio.ensure_future(what))
    first = await drive(typed(HURT))
    await drive(room.sleep(10))
    assert first.care and len(alerts) == 1
    room.ms += 12 * 60_000
    again = await drive(typed(HURT))
    await drive(room.sleep(10))
    assert again is not first and again.care and not again.follows and len(alerts) == 2
    assert (await typed("he is coming now")).care


@pytest.mark.parametrize("found", [{"do": "chat"}, {"do": "answer", "text": SAID, "part": 1}, None])
@pytest.mark.parametrize("asked, check_takes", [(0, 1.5), (0, 6.0), (10_000, 5.0)], ids=["check ends first", "check ends later", "answer waits"])
@pytest.mark.asyncio
async def test_what_went_with_a_private_message_stays_private_whatever_the_model_says_of_it(found, asked, check_takes):
    """The first message is on its way to the list when it is found to be a cry for help; the next one is with her, or what
    she says of it waits for a question to the class to be over."""
    first, then = "he comes to my room at night", "please"
    room = CuttableRoom()

    class Brain(WritingBrain):
        async def check_texts(self, *, texts, kind, lesson_title, lang):
            await self.room.sleep(check_takes)
            return ["care" if first in t else True for t in texts]
    brain = Brain(room, {first: {"do": "teacher"}, then: found}, takes=2.0)
    room, e, brain = _written(room=room, brain=brain)
    alerts = _school(e)
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    waited = []

    async def cared(d, take=e.answers.care):
        waited.append([w[0].text for w in e.answers._ready])
        await take(d)
    e.answers.care = cared
    _on(room, _when_said(FIRST, lambda: (room.at(asked, _asks(e, "u0", first)), room.at(asked + 500, _asks(e, "u0", then)))))
    summary = await _run(e, room)
    assert waited == [[then] if asked and found else []]
    d = summary["doubts"][1]
    told = [(m["state"], m.get("say")) for m in room.to("u0", "my_doubt") if m["id"] == d["id"]]
    if check_takes == 6.0 and found and found["do"] == "answer":
        # It was answered before anybody knew: that stands, as an answer.
        assert told[-1] == ("answered", None) and not d["care"]
        return
    assert (d["text"], d["care"], d["follows"], d["chat"], d["answered"], d["answer"]) == (then, True, True, False, False, "")
    assert told[-1] == ("care", care.SENT) and len(alerts) == 1
    assert [g["question"] for g in brain.given].count(then) == (2 if check_takes == 6.0 and not found else 1)      # nobody shows it to her once more
    last = room.to("s-run", "desk")[-1]
    assert [r["text"] for r in last["doubts"] if r.get("care")] == [first, then]
    assert room.to("s-run", "answers")[-1]["chat"]["n"] == 0
    assert then not in repr(room.broadcasts)


@pytest.mark.parametrize("action", ["answer_doubt", "remove_doubt"])
@pytest.mark.asyncio
async def test_an_assistant_on_an_old_app_can_neither_hide_a_private_message_nor_close_it_without_a_name(action):
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_join("s-too", "Omar Khan", staff=True)
    away = []

    async def put_away():
        away.append(len(e.answers.mine("u0")))
        await e.on_message("u0", {"type": "doubt_close", "doubt_id": "d1", "answered": False})
        away.append(len(e.answers.mine("u0")))
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", HURT)), room.at(5000, _do(e, action, doubt_id="d1")), room.at(5500, put_away))))
    summary = await _run(e, room)
    d = summary["doubts"][0]
    assert (d["care"], d["care_by"], d["removed"], d["answered"]) == (True, "Asha Rao", False, False) and away == [1, 0]
    for who in ("s-run", "s-too"):
        desk = room.to(who, "desk")[-1]
        assert desk["doubts_open"] == 0 and [(t["id"], t["taken_by"], t["to"]) for t in desk["taken"]] == [("d1", "Asha Rao", 1)]
    assert [m["state"] for m in room.to("u0", "my_doubt")] == ["reading", "care"]


@pytest.mark.asyncio
async def test_a_question_whose_author_cannot_be_shown_an_answer_is_answered_aloud_and_not_in_writing_to_others():
    q = "why is the sky blue"
    room, e, _brain = _written({q: {"do": "teacher"}})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    rows = []

    async def look():
        rows.extend(e.desk()["doubts"])
        await _do(e, "reply_doubt", doubt_id="d1", text="Sunlight is scattered.")()
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, lambda: e.on_message("u0", {"type": "doubt", "text": q})),                    # an app that cannot show an answer in writing
        room.at(5000, _asks(e, "u1", q)), room.at(5000, lambda: e.on_message("u2", {"type": "upvote", "doubt_id": "d1", "reply": True})),
        room.at(8000, look))))
    await _run(e, room)
    [row] = rows
    assert row["votes"] == 2 and "to" not in row
    assert [r["reason"] for r in room.to("s-run", "control_refused")] == ["no_reply"]
    assert [a["id"] for a in room.all("doubt_answer")] == ["d1"] and room.to("u0", "doubt_ack")[-1]["state"] == "answered"
    # A draft that came to it with the same question of somebody else is not one to send either.
    d = e.doubts.find("d1")
    d.answered, d.draft, d.draft_part = False, "Sunlight is scattered.", "Light"
    assert not {"draft", "part", "to"} & set(e.answers.more(d)) and e.answers.public()["drafts"] == 0
    d.reply = True
    assert e.answers.public()["drafts"] == 1
    assert (e.answers.more(d)["draft"], e.answers.more(d)["part"], e.answers.more(d)["to"] > 1) == ("Sunlight is scattered.", "Light", True)


@pytest.mark.asyncio
async def test_words_that_only_sound_like_trouble_go_on_as_a_question():
    does = {"can a ball hit me with a force": {"do": "answer", "text": SAID, "part": 1}}
    room, e, brain = _written(does)
    alerts = _school(e)
    await _join(e, 2)
    text_ = "when a ball hits me is that a force"
    brain.does[text_] = {"do": "answer", "text": SAID, "part": 1}
    assert care.sounds_like(text_)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", text_)),
                                         room.at(0, lambda: e.on_message("u1", {"type": "doubt", "text": text_})))))
    await _run(e, room)
    assert [s for s, _by in _states(room, "u0")] == ["reading", "reading", "answered"] and alerts == []
    assert [a["state"] for a in room.to("u1", "doubt_ack")] == ["held", "shown", "answered"]         # an old app: the list, as ever


@pytest.mark.asyncio
async def test_with_no_model_to_ask_words_of_trouble_count_and_nothing_of_it_is_refused():
    room, e, _brain = _written(brain=FakeBrain(fail=True))
    alerts = _school(e)
    await _join(e, 1)

    async def ask():
        for i in range(8):                                            # past what one learner may have open
            await e.on_message("u0", {"type": "doubt", "text": f"{HURT} {i}"})
    _on(room, _when_said(FIRST, lambda: room.at(0, ask)))
    summary = await _run(e, room)
    assert len(summary["doubts"]) == 8 and all(d["care"] for d in summary["doubts"]) and len(alerts) == 1
    assert {a["state"] for a in room.to("u0", "doubt_ack")} == {"held"}                 # an app that does not know more


@pytest.mark.asyncio
async def test_the_model_finds_trouble_in_words_no_list_has():
    text_ = "i cannot do all this any more"
    assert not care.sounds_like(text_)
    # Asked whether it can answer it ...
    room, e, _brain = _written({text_: {"do": "care"}})
    alerts = _school(e)
    await _join(e, 1)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", text_))))
    summary = await _run(e, room)
    assert _states(room, "u0") == [("reading", None), ("care", None)] and len(alerts) == 1 and summary["doubts"][0]["care"]
    # ... and, where nothing is answered in writing, whether the room may see it.
    room, e, _brain = _written(mode="off", trouble=("any more",))
    e.on_care = lambda: 1 / 0                                         # an alert that fails changes nothing
    await _join(e, 1)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", text_))))
    summary = await _run(e, room)
    assert _states(room, "u0") == [("waiting", None), ("care", None)] and summary["doubts"][0]["care"] and not room.all("doubts")


@pytest.mark.asyncio
async def test_a_class_that_ends_before_anyone_could_look_keeps_words_of_trouble_for_a_person():
    room, e, brain = _written()
    alerts = _school(e)
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    hold = asyncio.get_running_loop().create_future()

    async def never(**_kw):
        await hold
    brain.check_texts = never
    phases = _phases_told(room, e)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", HURT)), room.at(500, _do(e, "end")))))
    summary = await _run(e, room)
    assert summary["doubts"][0]["care"] is True and len(alerts) == 1
    assert _states(room, "u0")[-1] == ("care", None)
    assert phases[-1] != eng.ENDED                                    # told before their screen says that it is over


@pytest.mark.asyncio
async def test_words_of_trouble_said_aloud_from_the_floor_are_not_answered_aloud():
    room, e, _brain = _written(trouble=("hits me",))
    alerts = _school(e)
    await _join(e, 1)
    _on(room, _when_said(FIRST, lambda: room.at(0, lambda: e.on_message("u0", {"type": "hand", "up": True}))),
        lambda ev: room.at(1000, lambda: e.on_message("u0", {"type": "floor_say", "text": HURT, "reply": True}))
        if ev["type"] == "floor" and ev["state"] == "given" else None)
    await _run(e, room)
    assert _states(room, "u0")[-1] == ("care", None) and len(alerts) == 1 and not room.all("doubt_answer")
    assert "hits me" not in repr(room.broadcasts) + " ".join(room.spoken)
    assert lines.say("doubt_noted", "en") in " ".join(room.spoken)    # she does not fall silent on them


# ── the queue behind it ──────────────────────────────────────────────────────

def test_the_same_words_from_two_learners_are_two_questions_until_one_stands_on_the_list():
    b = doubts_mod.DoubtBoard()
    a = b.add("u1", "Asha", "but why?", now_ms=1, reply=True, ai="auto", place=1)
    c = b.add("u2", "Bela", "but why?", now_ms=2, reply=True, ai="auto", place=1)
    assert a is not c and a.state == c.state == "reading" and b.open_count() == 0
    assert b.add("u1", "Asha", "But why", now_ms=3, reply=True, ai="auto", place=1) is a          # sent twice
    # She passed it on here, and it stands on the list: the same words at the same place are a vote for it.
    a.ai, a.place, a.checked = "done", 1, True
    assert b.add("u3", "Chi", "but why?", now_ms=4, reply=True, ai="auto", place=1) is a and a.same == a.able == {"u3"}
    # Later in the class they may mean what was taught since; and where she cannot know the place, nothing is joined.
    assert b.add("u4", "Dev", "but why?", now_ms=5, reply=True, ai="auto", place=2) is not a
    assert b.add("u5", "Esha", "but why?", now_ms=6, reply=True, ai="auto", place=-1) is not a
    # Found fit for the list as well, the second becomes a vote for the first.
    c.ai, c.checked = "done", True
    assert b.fold(c) is a and c not in b.all() and a.voters == {"u2", "u3"} and a.same == {"u2", "u3"}
    # A question held back may be about its author alone: nobody joins it, and nobody is told of it.
    held = b.add("u6", "Farah", "am i failing", now_ms=7, reply=True, ai="auto", place=2)
    held.ai, held.checked = "done", False
    assert b.add("u7", "Gita", "am i failing", now_ms=8, reply=True, ai="auto", place=2) is not held


def test_a_cry_for_help_that_comes_again_is_one_more_and_a_question_that_is_being_read_is_not():
    b = doubts_mod.DoubtBoard()
    first = b.add("u1", "Asha", HURT, now_ms=1, reply=True, ai="auto", place=1)
    assert first.worry and b.add("u1", "Asha", HURT.upper(), now_ms=2, reply=True, ai="auto", place=1) is first      # it is being looked at
    b.private(first, now_ms=3)
    again = b.add("u1", "Asha", HURT, now_ms=4, reply=True, ai="auto", place=1)
    assert again is not first and again.worry and again.checked is None
    # So is one in whose words nothing sounds like it: the model found that one.
    quiet = b.add("u2", "Bela", "he comes to my room", now_ms=5, reply=True, ai="auto", place=1)
    b.private(quiet, now_ms=6)
    assert b.add("u2", "Bela", "he comes to my room", now_ms=7, reply=True, ai="auto", place=1) is not quiet


def test_what_turns_private_takes_with_it_what_the_same_learner_typed_after_it():
    b = doubts_mod.DoubtBoard()

    def asks(who, text_, **more):
        d = b.add(who, who, text_, now_ms=1, reply=True, ai="auto", place=1)
        for k, v in more.items():
            setattr(d, k, v)
        return d
    before = asks("u1", "what is a force", ai="done")
    d = asks("u1", "he comes to my room", ai="done")
    after = [asks("u1", "please", ai="now"), asks("u1", "are you there"), asks("u1", "ok bye")]
    b.mark_chat(after[2])
    apart = [asks("u1", "is weight a force", ai="done", answered=True, answer=SAID, answer_by="ai"), asks("u1", "what is mass", ai="done", checked=True),
             asks("u1", "from the floor", ai="", pinned=True), asks("u2", "hello")]
    assert b.private(d, now_ms=9) == [d, *after]
    assert all(x.care and not x.chat and not x.with_ai and x.checked is False and x.state == "care" and x.done_ms == 9 for x in [d, *after])
    assert [x.follows for x in [d, *after]] == [False, True, True, True] and not any(x.care for x in [before, *apart])


def test_sums_with_other_signs_are_other_questions_and_plain_ones_are_not():
    b = doubts_mod.DoubtBoard()
    first = b.add("u1", "A", "what is 5+3", now_ms=1)
    assert b.add("u2", "B", "what is 5-3", now_ms=2) is not first and b.add("u3", "C", "what is 5 + 3?", now_ms=3) is first
    assert b.add("u4", "D", "push-pull", now_ms=4) is b.add("u5", "E", "push pull!", now_ms=5)
    assert b.add("u6", "F", "क्या है", now_ms=6) is not b.add("u7", "G", "क्यों है", now_ms=7)


def test_what_is_refused_and_why():
    b = doubts_mod.DoubtBoard()
    assert b.add("u1", "A", "?", now_ms=1, reply=True, ai="auto") is None and b.why_not("?") == "short"
    d = b.add("u1", "A", "is maths fun", now_ms=2, reply=True, ai="auto")
    b.remove(d.id)
    assert d.state == "held" and b.add("u1", "A", "Is maths fun?", now_ms=3, reply=True, ai="auto") is None and b.why_not("is maths fun") == "held"
    # Taken off the list for one, it may still be answered to another, alone; without written answers it stays off.
    other = b.add("u2", "B", "is maths fun", now_ms=4, reply=True, ai="auto")
    assert other.ai == "due" and other.checked is False and b.add("u3", "C", "is maths fun", now_ms=5) is None
    for i in range(doubts_mod.MAX_PER_LEARNER + 5):
        b.add("u9", "Nia", f"question number {i}", now_ms=10 + i, reply=True, ai="auto")
    assert sum(1 for x in b.all() if x.by == "u9") == doubts_mod.MAX_PER_LEARNER and b.why_not("one more") == "full"
    assert b.add("u9", "Nia", "my uncle hits me", now_ms=99, reply=True, ai="auto").worry is True          # never refused
    # A question that was dealt with no longer counts toward the three on the list.
    c = doubts_mod.DoubtBoard()
    three = [c.add("u1", "A", f"question number {i}", now_ms=i) for i in range(3)]
    assert c.add("u1", "A", "a fourth one", now_ms=9) is None
    three[0].checked = False
    assert c.add("u1", "A", "a fourth one", now_ms=9) is not None


def test_a_save_of_the_queue_keeps_every_field_and_looks_anew_at_what_was_with_the_model():
    b = doubts_mod.DoubtBoard()
    a = b.add("u1", "Asha", "what is a force", now_ms=5, reply=True, ai="auto", place=3)
    a.ai = "now"
    d = b.add("u2", "Bela", HURT, now_ms=6)
    d.care, d.care_by, d.taken_ms, d.alerted_ms, d.checked, d.follows, d.closed = True, "Asha Rao", 43, 41, False, True, True
    d.full_name = "Bela Shah"
    w = b.add("u3", "Chi", "is weight a force", now_ms=7, reply=True, ai="draft")
    w.answered, w.answer, w.answer_by, w.answer_name, w.part, w.again, w.done_ms = True, SAID, "staff", "Asha Rao", "Gravity", 2, 77
    w.same, w.able, w.voters, w.draft = {"u4"}, {"u4", "u5"}, {"u4", "u5"}, "a draft"
    again = doubts_mod.DoubtBoard.restore(json.loads(json.dumps(b.dump())))
    assert [x.id for x in again.all()] == ["d1", "d2", "d3"] and again.all()[0].ai == "due"
    a.ai = "due"
    assert again.all() == b.all()
    assert again.add("u9", "N", "a new one", now_ms=9).id == f"d{3 + doubts_mod.ID_JUMP + 1}"
    # Damaged rows and values of another kind do no harm.
    odd = doubts_mod.DoubtBoard.restore({"n": "x", "items": [None, {"id": "d1"}, {"id": "d7", "text": "why", "by": 5, "ai": 9, "again": True, "able": None}]})
    assert [(x.id, x.by, x.ai, x.again, x.able) for x in odd.all()] == [("d7", "5", "", 0, set())]


def test_when_a_class_has_asked_a_great_deal_whoever_asked_little_still_can(monkeypatch):
    monkeypatch.setattr(doubts_mod, "MAX_QUEUE", 6)
    b = doubts_mod.DoubtBoard()
    for i in range(6):
        d = b.add("u1", "A", f"question number {i}", now_ms=i, reply=True, ai="auto")
        d.ai, d.answered = "done", True
    assert b.add("u1", "A", "one more", now_ms=10, reply=True, ai="auto") is None and b.why_not("one more") == "full"
    assert [b.add("u2", "B", f"mine {i}", now_ms=20 + i, reply=True, ai="auto") is not None for i in range(5)] == [True, True, True, False, False]


def test_a_question_joined_to_another_is_still_found_by_the_number_it_had():
    b = doubts_mod.DoubtBoard()
    a, c = (b.add(who, who, "why is it so", now_ms=1, reply=True, ai="auto", place=1) for who in ("u1", "u2"))
    a.ai, a.checked, c.ai, c.checked, c.draft, c.draft_part = "done", True, "done", True, "Because.", "Gravity"
    assert b.fold(c) is a and b.find("d2") is a and b.was(a) == ["d2"] and (a.draft, a.draft_part) == ("Because.", "Gravity")
    again = doubts_mod.DoubtBoard.restore(json.loads(json.dumps(b.dump())))
    assert again.find("d2").id == "d1" and again.remove("d2").id == "d1" and again.find("d1").removed and again.remove("d2") is None
    assert again.find("d3") is None and again.find(None) is None and again.find(["d1"]) is None


def test_a_save_keeps_greetings_apart_from_the_questions_an_older_server_would_count():
    b = doubts_mod.DoubtBoard()
    hello, asked, thanks = (b.add("u1", "A", t, now_ms=i, reply=True, ai="auto") for i, t in enumerate(("hello maam", "what is a force", "thank you")))
    for d in (hello, thanks):
        b.mark_chat(d)
    saved = json.loads(json.dumps(b.dump()))
    assert [d["id"] for d in saved["items"]] == ["d2"] and [d["id"] for d in saved["chat"]] == ["d1", "d3"]
    again = doubts_mod.DoubtBoard.restore(saved)
    assert [(d.id, d.chat) for d in again.all()] == [("d1", True), ("d2", False), ("d3", True)]


# ── nobody is told what is not theirs, nor at the wrong time ─────────────────

@pytest.mark.asyncio
async def test_what_the_model_finds_about_a_learner_in_trouble_does_not_wait_for_a_question_to_be_over():
    text_ = "i cannot do all this any more"
    room, e, _brain = _written({text_: {"do": "care"}}, takes=3.0)
    alerts = _school(e)
    await _join(e, 1)
    _on(room, _when_said(SECOND, lambda: room.at(0, _asks(e, "u0", text_))))
    await _run(e, room)
    start, over = _question_time(room)
    told = room.to("u0", "my_doubt")[-1]
    assert told["state"] == "care" and start < told["t"] < over and alerts == [told["t"]]


@pytest.mark.parametrize("verdict", ["care", RuntimeError("away"), True, False])
@pytest.mark.parametrize("mode", ["auto", "off"])
@pytest.mark.asyncio
async def test_words_that_may_be_trouble_are_looked_at_alone_and_no_classmate_sees_them_meanwhile(mode, verdict):
    room = CuttableRoom()
    room, e, brain = _written(mode=mode, room=room, brain=LookingBrain(room, {}, words="hits me", seconds=5.0, verdict=verdict))
    alerts = _school(e)
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", HURT)), room.at(0, _asks(e, "u1", "is weight a force")))))
    summary = await _run(e, room)
    known = _first(room, "say", text=FIRST)["t"] + 5000
    looks = [texts for _kind, texts in brain.looked_at if any("hits me" in t for t in texts)]
    # (Harmless, and she answers here: then it goes the way of any question, and is looked at again for the class.)
    assert looks[0] == [HURT] and len(looks) == (2 if mode == "auto" and verdict in (True, False) else 1)
    meanwhile = [ev for ev in room.broadcasts if ev["type"] == "doubts" and ev["t"] < known]
    assert [i["text"] for i in meanwhile[-1]["items"]] == ["is weight a force"] and "hits me" not in repr(meanwhile)
    assert "hits me" not in repr([d for d in room.to("s-run", "desk") if d["t"] < known])
    assert room.to("u0", "my_doubt")[0]["state"] == "reading"         # never "the class will see it"
    if verdict in (True, False):
        assert alerts == [] and summary["doubts"][0]["care"] is False
        assert ("hits me" in repr(room.all("doubts"))) is verdict
    else:
        assert _states(room, "u0") == [("reading", None), ("care", None)] and len(alerts) == 1
        assert "hits me" not in repr(room.broadcasts)


@pytest.mark.parametrize("verdict, comes_to", [("care", "care"), (True, "held"), (False, "held"), (RuntimeError("away"), "held")])
@pytest.mark.parametrize("mode", ["auto", "off"])
@pytest.mark.asyncio
async def test_a_message_with_a_number_is_kept_from_the_class_but_somebody_looks_whether_it_calls_for_help(mode, verdict, comes_to):
    text_ = "please talk to me tonight 98765 43210"
    assert not care.sounds_like(text_)
    room = CuttableRoom()
    room, e, brain = _written(mode=mode, room=room, brain=LookingBrain(room, {}, words="talk to me", seconds=1.0, verdict=verdict))
    alerts = _school(e)
    await _join(e, 2)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", text_))))
    summary = await _run(e, room)
    assert [texts for _kind, texts in brain.looked_at] == [["please talk to me tonight [number]"]] and brain.given == []
    assert _states(room, "u0")[-1] == (comes_to, None) and len(alerts) == (comes_to == "care")
    assert "98765" not in repr(room.broadcasts) and not room.all("doubts") and summary["doubts"][0]["held"] is True


@pytest.mark.asyncio
async def test_what_follows_still_not_clear_is_between_its_author_and_whoever_explains_it():
    q, first, private = "why is the sky blue", "Sunlight is scattered.", "Your marks show where you are stuck. Stay on after class."
    room, e, _brain = _written({}, cfg={"doubts_per_break": 0})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    def look(name):
        async def go():
            seen[name] = [[(m["state"], m["answer"], m["mine"]) for m in e.snapshot(f"u{i}")["my_questions"]] for i in range(3)]
            seen["saved"], seen["to"] = _saved(e), [d["to"] for d in e.desk()["doubts"]]
        return go

    async def count():
        seen["one"] = seen["to"]
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", q)), room.at(4000, _asks(e, "u1", q)),
                                         room.at(4100, lambda: e.on_message("u2", {"type": "upvote", "doubt_id": "d1", "reply": True})))),
        _when_said(GRAVITY, lambda: (
            room.at(0, _do(e, "reply_doubt", doubt_id="d1", text=first, all=True)),
            room.at(300, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})), room.at(400, look("not clear")), room.at(500, count),
            room.at(600, _do(e, "reply_doubt", doubt_id="d1", text=private)), room.at(700, look("explained")))))
    await _run(e, room)
    others = [[("answered", first, True)], [("answered", first, False)]]
    assert seen["one"] == [1]                                         # one learner gets what is written now
    assert seen["not clear"] == [[("held", first, True)], *others]
    assert seen["explained"] == [[("answered", private, True)], *others]
    assert private not in repr(room.sent["u1"]) + repr(room.sent["u2"]) + repr(room.broadcasts)
    unclear = next(m["t"] for m in room.to("u0", "my_doubt") if m["state"] == "held")
    assert [m for who in ("u1", "u2") for m in room.to(who, "my_doubt") if m["t"] >= unclear] == []
    asked = {who: [(a["answered"], a["answer"], a["name"]) for a in room.to(who, "report")[0]["asked"]] for who in ("u0", "u1")}
    assert asked == {"u0": [(True, private, "Asha Rao")], "u1": [(True, first, "Asha Rao")]}
    # The server that carries the class on knows it too.
    _room, e2, _brain = _written({}, resume=seen["saved"])
    assert [[(m["state"], m["answer"]) for m in e2.snapshot(who)["my_questions"]] for who in ("u0", "u1", "u2")] == [
        [("answered", private)], [("answered", first)], [("answered", first)]]


@pytest.mark.parametrize("quiz", [False, True])
@pytest.mark.asyncio
async def test_after_still_not_clear_the_right_answer_can_be_sent_to_everyone_who_asked(quiz):
    """The one to whom it was not clear may have shown that the answer was wrong: the others have it too."""
    right = "A push or a pull, and never a thing you have."
    room, e, _brain = _written({**COVERED, (ASKED, "again"): {"do": "teacher"}}, cfg={"doubts_per_break": 0})
    room.on_broadcast = None
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def look():
        seen["rows"] = [(d.get("others"), d["to"], d["before"]) for d in e.desk()["doubts"]]
        seen["kept"] = [m["answer"] for m in e.snapshot("u1")["my_questions"]]

    async def joined():
        # The same words from another learner stand as one question here (as they do on the room's list).
        e.doubts.find("d1").same |= {"u1"}
        e.doubts.find("d1").able |= {"u1"}
    asks = _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED)), room.at(3000, joined), room.at(3100, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})),
        room.at(6000, look), *([] if quiz else [room.at(6100, _do(e, "reply_doubt", doubt_id="d1", text=right, all=True))])))

    def hook(ev):
        if quiz and ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(100, _do(e, "reply_doubt", doubt_id="d1", text=right, all=True))
            room.at(200, look)
    room.on_broadcast = _chain(hook, asks)
    summary = await _run(e, room)
    # (While a question is open the others still have the answer they had.)
    assert seen["rows"] == ([(1, 1, SAID)] if not quiz else []) and seen["kept"] == [SAID]
    for who in ("u0", "u1"):
        last = room.to(who, "my_doubt")[-1]
        assert (last["state"], last["answer"], last["by"], last["name"], last["corrected"]) == ("answered", right, "staff", "Asha Rao", True), who
    over = _question_time(room)[1]
    assert (room.to("u1", "my_doubt")[-1]["t"] >= over) is quiz
    assert room.to("u2", "my_doubt") == []
    d = summary["doubts"][0]
    assert (d["again"], d["others"], d["corrected"]) == (0, {}, True)
    assert [a["answer"] for a in room.to("u1", "report")[0]["asked"]] == [right]
    item = room.to("s-run", "answers")[-1]["items"][0]
    assert item["to"] == 2 and "others" not in item


@pytest.mark.parametrize("quiz", [False, True])
@pytest.mark.asyncio
async def test_what_is_written_to_one_learner_alone_never_reaches_the_others_who_asked(quiz):
    """Two assistants are at the same question: one writes to all who asked
    it, and the other, who does not see that yet, to the one learner to whom
    it was still not clear. That may be personal."""
    right, alone = "A push or a pull, and never a thing you have.", "Your marks show where you are stuck. Stay on after class."
    before = "You have failed this twice."
    room, e, _brain = _written({**COVERED, (ASKED, "again"): {"do": "teacher"}}, cfg={"doubts_per_break": 0})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    await e.on_join("s-two", "Omar Ali", staff=True)
    seen = {}

    async def joined():
        e.doubts.find("d1").same |= {"u1"}
        e.doubts.find("d1").able |= {"u1", "u2"}

    def to_one(text_):
        return lambda: e.on_message("s-two", {"type": "control", "action": "reply_doubt", "doubt_id": "d1", "text": text_, "one": True})

    def both(at):
        room.at(at, _do(e, "reply_doubt", doubt_id="d1", text=right, all=True))
        for i, text_ in enumerate((before, alone)):        # and puts that right again
            room.at(at + 100 + i * 100, to_one(text_))

    async def save():
        seen["saved"] = _saved(e)
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED)), room.at(3000, joined), room.at(3100, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})),
        None if quiz else both(6000))),
        lambda ev: both(100) if quiz and ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None,
        _when_said(GRAVITY, lambda: room.at(0, save)))
    summary = await _run(e, room)
    last = {who: room.to(who, "my_doubt")[-1] for who in ("u0", "u1", "u2")}
    assert (last["u0"]["answer"], last["u0"]["name"]) == (alone, "Omar Ali")
    for who in ("u1", "u2"):
        assert (last[who]["state"], last[who]["answer"], last[who]["name"], last[who]["corrected"]) == ("answered", right, "Asha Rao", True), who
        assert not any(words in repr(room.sent[who]) for words in (before, alone))
        assert [m["answer"] for m in room.to(who, "my_doubt")] == [right]
        assert (last[who]["t"] >= _question_time(room)[1]) is quiz
    assert not any(words in repr(room.broadcasts) for words in (before, alone))
    item = room.to("s-two", "answers")[-1]["items"][0]
    assert (item["answer"], item["name"], item["to"], item["others"]) == (alone, "Omar Ali", 1, 2)
    assert [a["answer"] for a in room.to("u1", "report")[0]["asked"]] == [right] and summary["doubts"][0]["others"]["answer"] == right
    # The server that carries the class on knows it too.
    _room, e2, _brain = _written({}, resume=seen["saved"])
    assert [[m["answer"] for m in e2.snapshot(who)["my_questions"]] for who in ("u0", "u1", "u2")] == [[alone], [right], [right]]


@pytest.mark.asyncio
async def test_what_is_for_one_learner_alone_stays_so_where_the_answer_before_it_is_not_known():
    """The server that had answered all of them went down, and the assistant's words came to the next one."""
    q, alone = "why is the sky blue", "Your marks show where you are stuck."
    room, e, _brain = _written({}, cfg={"doubts_per_break": 0})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", q)), room.at(4000, _asks(e, "u1", q)),
                                         room.at(4100, lambda: e.on_message("u2", {"type": "upvote", "doubt_id": "d1", "reply": True})),
                                         room.at(4200, _do(e, "reply_doubt", doubt_id="d1", text=alone, one=True)))))
    summary = await _run(e, room)
    assert room.to("u0", "my_doubt")[-1]["answer"] == alone and summary["doubts"][0]["same"] == ["u1"]
    assert alone not in repr(room.sent["u1"]) + repr(room.sent["u2"]) + repr(room.broadcasts)


@pytest.mark.asyncio
@pytest.mark.parametrize("since", ["voted for", "voted for, and answered aloud", "voted for, and answered by another", "joined to another",
                                   "joined to another, which is not clear", "joined to another, which is private"])
async def test_what_is_written_to_one_learner_comes_back_when_the_question_is_not_theirs_alone_by_then(since):
    """The screen it was written on says "Send to 1 learner" until it hears of it: such words may be personal."""
    alone, both = "Your marks show where you are stuck. Stay on after class.", "Sunlight is scattered."
    room, e, _brain = _written(mode="off", takes=0.5, cfg={"doubts_per_break": 0})
    await _join(e, 2)
    for who, name in (("s-run", "Asha Rao"), ("s-two", "Omar Ali")):
        await e.on_join(who, name, staff=True)
    joined, private = since.startswith("joined"), since.endswith("private")
    its = "d2" if joined else "d1"                                    # the number their screen has it under

    async def turns_private():
        e.doubts.find("d1").care = True

    async def omar():
        await e.on_message("s-two", {"type": "control", "action": "reply_doubt", "doubt_id": "d1", "text": both, "all": True})
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", "why is the sky blue")), room.at(10, _asks(e, "u1", "why is the sky blue")) if joined else None)),
        _when_said(GRAVITY, lambda: (
            None if joined else room.at(0, lambda: e.on_message("u1", {"type": "upvote", "doubt_id": "d1", "reply": True})),
            room.at(1, _do(e, "answer_doubt", doubt_id="d1")) if since.endswith("aloud") else None,
            room.at(1, omar) if since.endswith(("by another", "clear")) else None,
            room.at(2, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})) if since.endswith("clear") else None,
            room.at(2, turns_private) if private else None,
            room.at(3, _do(e, "reply_doubt", doubt_id=its, text=alone)),
            room.at(4, _do(e, "reply_doubt", doubt_id=its, text=alone, one=True)) if joined else None,
            room.at(3000, _do(e, "reply_doubt", doubt_id=its, text=both + " By air.", all=True)))))
    await _run(e, room)
    assert alone not in repr(room.sent["u0"]) + repr(room.sent["u1"]) + repr(room.sent["s-two"]) + repr(room.broadcasts)
    refused = room.to("s-run", "control_refused")
    if private:                                                       # its author is another learner, and this one has no way to be written to
        assert [r["reason"] for r in refused] == ["no_reply"] * 3
        return
    assert [(r["action"], r["doubt_id"], r["reason"], r["to"]) for r in refused] == [("reply_doubt", its, "more", 2)] * (2 if joined else 1)
    if since in ("voted for", "joined to another"):                   # the number was on their screen before it came back
        told = room.sent["s-run"]
        assert [d["to"] for d in [m for m in told[:told.index(refused[0])] if m["type"] == "desk"][-1]["doubts"]] == [2]
    for who in ("u0", "u1"):                                          # said to be for whoever asked: they all have it
        assert room.to(who, "my_doubt")[-1]["answer"] == both + " By air.", who


@pytest.mark.asyncio
async def test_a_message_that_turned_private_after_others_voted_for_it_can_be_replied_to():
    """The reply goes to nobody but its author in any case: it must not come back to whoever wrote it."""
    room, e, _brain = _written(mode="off", takes=0.5, cfg={"doubts_per_break": 0})
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", "why is the sky blue"))),
        _when_said(GRAVITY, lambda: (
            room.at(0, lambda: e.on_message("u1", {"type": "upvote", "doubt_id": "d1", "reply": True})),
            room.at(1, lambda: e.answers.care(e.doubts.find("d1"))),
            room.at(2, _do(e, "reply_doubt", doubt_id="d1", text="Come and talk to me.")))))
    await _run(e, room)
    assert e.doubts.find("d1").able == {"u1"} and room.to("s-run", "control_refused") == []
    assert room.to("u0", "my_doubt")[-1]["answer"] == "Come and talk to me."
    assert "Come and talk to me." not in repr(room.sent["u1"]) + repr(room.broadcasts)


@pytest.mark.asyncio
@pytest.mark.parametrize("before", ["still not clear", "answered", "not answered"])
async def test_a_reply_to_one_alone_during_a_question_to_the_class_tells_the_others_nothing(before):
    """They have their answer: the same one once more would look like news. Where there is none, nothing is said of one."""
    room, e, _brain = _written({} if before == "not answered" else {**COVERED, (ASKED, "again"): {"do": "teacher"}}, cfg={"doubts_per_break": 0})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def joined():
        e.doubts.find("d1").same |= {"u1"}
        e.doubts.find("d1").able |= {"u1", "u2"}
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED)), room.at(3000, joined),
        room.at(3100, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})) if before == "still not clear" else None)),
        lambda ev: room.at(100, _do(e, "reply_doubt", doubt_id="d1", text="Only for you.", one=True))
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1" else None)
    await _run(e, room)
    last = room.to("u0", "my_doubt")[-1]
    assert last["answer"] == "Only for you." and last["t"] >= _question_time(room)[1]
    assert room.to("u1", "my_doubt") == room.to("u2", "my_doubt") == []


@pytest.mark.asyncio
@pytest.mark.parametrize("once_more", [{"do": "teacher"}, {"do": "answer", "text": "A push or a pull, and never a thing you have.", "part": 1}],
                         ids=["their own words", "what she had explained to one"])
async def test_a_class_that_is_ended_during_a_question_still_tells_the_others_what_was_put_right_for_all(once_more):
    """One assistant wrote to all who asked it, then another to its author alone; and the class was ended with that question open."""
    right, alone = "A push or a pull, and never a thing you have.", "Only for you."
    room, e, _brain = _written({**COVERED, (ASKED, "again"): once_more}, cfg={"doubts_per_break": 0})
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def joined():
        e.doubts.find("d1").same |= {"u1"}
        e.doubts.find("d1").able |= {"u1", "u2"}

    def during(ev):
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(100, _do(e, "reply_doubt", doubt_id="d1", text=right, all=True))
            room.at(200, _do(e, "reply_doubt", doubt_id="d1", text=alone, one=True))
            room.at(300, _do(e, "end"))
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED)), room.at(3000, joined), room.at(3100, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})))),
        during)
    summary = await _run(e, room)
    assert summary["reason"] == "ended_by_staff" and room.to("u0", "my_doubt")[-1]["answer"] == alone
    for who in ("u1", "u2"):
        assert [m["answer"] for m in room.to(who, "my_doubt")] == [right] and alone not in repr(room.sent[who]), who


@pytest.mark.asyncio
async def test_explained_once_more_to_one_the_first_answer_can_still_be_put_right_for_all():
    more = "Think of a door: you push it, or you pull it."
    room, e, _brain = _written({**COVERED, (ASKED, "again"): {"do": "answer", "text": more, "part": 1}})
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def joined():
        e.doubts.find("d1").able |= {"u1"}

    async def look():
        seen["item"] = e.answers.public()["items"][0]
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED)), room.at(3000, joined), room.at(3100, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})))),
        _when_said(GRAVITY, lambda: (
            room.at(0, look),
            room.at(100, _do(e, "reply_doubt", doubt_id="d1", text="Only for you.")), room.at(200, _do(e, "reply_doubt", doubt_id="d1", text="For all.", all=True)))))
    await _run(e, room)
    assert (seen["item"]["answer"], seen["item"]["to"], seen["item"]["others"]) == (more, 1, 1)
    assert "Only for you." not in repr(room.sent["u1"]) and room.to("u1", "my_doubt")[-1]["answer"] == "For all."
    assert room.to("u1", "my_doubt")[-1]["corrected"] is True


@pytest.mark.asyncio
async def test_after_a_person_gives_her_the_rest_what_they_taught_is_still_answered_from():
    room, e, brain = _written(cfg={"led": True, "start_wait_seconds": 600})
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def save():
        seen["saved"] = _saved(e)
    room.at(1000, _do(e, "start"))
    room.at(5000, _asks(e, "u0", "one"))
    room.at(20_000, _do(e, "call", what="rest", topic=0, step=1))         # the person taught the first step, and gives her the others
    room.at(26_000, _asks(e, "u0", "two"))
    room.at(27_500, save)
    await _run(e, room)
    one, two = [g["notes"] for g in brain.given]
    assert [p["title"] for p in one["lesson"]] == ["Push and pull", "Gravity", "A push"] and one["later"] == answers_mod.UNKNOWN
    assert [p["title"] for p in two["lesson"]] == ["Push and pull"] and [p["title"] for p in two["taught"]] == ["Gravity"]
    assert two["later"] == "Examples: A push" and two["now"] == "part 2 (Gravity)"
    _room, e2, _brain = _written(cfg={"led": True}, resume=seen["saved"])
    assert e2._led is False and [p["title"] for p in e2.answers.notes()["lesson"]] == ["Push and pull"]


@pytest.mark.asyncio
async def test_what_an_assistant_writes_goes_out_when_the_question_to_the_class_is_over():
    better, sky, here = "A push, or a pull, in newtons.", "Sunlight is scattered.", "I am here."
    room, e, _brain = _written(trouble=("hits me",), cfg={"doubts_per_break": 0})
    room.on_broadcast = None                                          # nobody answers: a question stays open to its bell
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def look():
        seen.update({w: [(m["state"], m["answer"]) for m in e.snapshot(w)["my_questions"]] for w in ("u0", "u1")})
        seen["waits"] = {i["id"]: i.get("waits") for i in e.answers.public()["items"]}

    def hook(ev):
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(50, _do(e, "reply_doubt", doubt_id="d1", text="A push, in newtons."))             # and thinks better of it
            room.at(100, _do(e, "reply_doubt", doubt_id="d1", text=better))
            room.at(200, _do(e, "reply_doubt", doubt_id="d2", text=sky))
            room.at(300, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"}))       # the right one is on its way
            room.at(400, _do(e, "reply_doubt", doubt_id="d3", text=here))
            room.at(5000, look)
    room.on_broadcast = _chain(hook, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", ASKED)), room.at(0, _asks(e, "u1", "why is the sky blue")), room.at(0, _asks(e, "u2", HURT)))))
    await _run(e, room)
    start, over = _question_time(room)
    assert over - start > 15_000
    for who, text_ in (("u0", better), ("u1", sky)):
        assert "in newtons" not in repr([m for m in room.sent[who] if m["t"] < over]) and text_ not in repr([m for m in room.sent[who] if m["t"] < over]), who
        [told] = [m for m in room.to(who, "my_doubt") if m["answer"] == text_]
        assert over <= told["t"] < over + 1000 and told["by"] == "staff"
    assert seen == {"u0": [("answered", SAID)], "u1": [("shown", None)], "waits": {"d1": True, "d2": True}}
    assert "waits" not in repr(room.to("s-run", "answers")[-1]["items"])
    # What is for a learner in trouble never waits.
    [told] = [m for m in room.to("u2", "my_doubt") if m["answer"] == here]
    assert start < told["t"] < over


@pytest.mark.parametrize("how", ["drafts", "ended"])
@pytest.mark.asyncio
async def test_drafts_wait_for_the_question_as_well_and_a_class_that_ends_in_it_keeps_nothing_back(how):
    room, e, _brain = _written(mode="draft")
    room.on_broadcast = None
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    phases = _phases_told(room, e)

    def hook(ev):
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(100, _do(e, "send_drafts", doubt_ids=["d1"]))
            if how == "ended":
                room.at(3000, _do(e, "end"))
    room.on_broadcast = _chain(hook, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", ASKED))))
    await _run(e, room)
    [told] = [m for m in room.to("u0", "my_doubt") if m["answer"]]
    asked = _first(room, "quiz_open")["t"] + 100
    assert (told["answer"], told["by"], told["name"]) == (SAID, "staff", "Asha Rao") and phases[-1] != eng.ENDED
    assert told["t"] == asked + 2900 if how == "ended" else told["t"] >= _question_time(room)[1]
    assert room.to("u0", "report")[0]["asked"][0]["answer"] == SAID


@pytest.mark.asyncio
async def test_what_staff_take_off_the_list_leaves_every_screen_at_once_and_nothing_is_added_meanwhile():
    room, e, _brain = _written(mode="off", cfg={"doubts_per_break": 0})
    room.on_broadcast = None
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = []

    async def look():
        seen.extend(i["id"] for i in e.snapshot("u2")["doubts"])

    def hook(ev):
        if ev["type"] == "quiz_open" and ev["round_id"] == "q1-t1c1":
            room.at(100, _asks(e, "u2", "a third question"))
            room.at(8000, _do(e, "remove_doubt", doubt_id="d1"))
            room.at(8100, look)
    room.on_broadcast = _chain(hook, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", "a first question")), room.at(0, _asks(e, "u1", "a second question")))))
    await _run(e, room)
    start, over = _question_time(room)
    lists = [(ev["t"], sorted(i["id"] for i in ev["items"])) for ev in room.all("doubts")]
    assert [ids for t, ids in lists if start <= t < over] == [["d2"]] and seen == ["d2"]
    assert next(t for t, ids in lists if ids == ["d2"]) == _first(room, "quiz_open")["t"] + 8000
    assert next(ids for t, ids in lists if t >= over) == ["d2", "d3"]


# ── the school's people hear of it ───────────────────────────────────────────

@pytest.mark.asyncio
async def test_an_alert_that_did_not_get_through_is_sent_again_until_it_does():
    room, e, _brain = _written(trouble=("hits me",))
    alerts = _school(e, False)
    await _join(e, 2)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", HURT))))
    summary = await _run(e, room)
    assert len(alerts) == 2 and 60_000 <= alerts[1] - alerts[0] < 63_000 and summary["doubts"][0]["alerted_ms"] == alerts[1]
    saves = [(c, d["alerted_ms"]) for c in e.store.checkpoints for d in c["doubts"]["items"] if d["care"]]
    assert saves[0][1] == 0 and saves[-1][1] == alerts[1]
    # Another server that takes the class up in between sends it.
    room, e, _brain = _written(resume=saves[0][0])
    alerts = _school(e)
    await _join(e, 2)
    summary = await _run(e, room)
    assert len(alerts) == 1 and summary["doubts"][0]["alerted_ms"] == alerts[0]


@pytest.mark.asyncio
async def test_the_schools_people_are_told_of_each_learner_but_not_of_every_message():
    room, e, _brain = _written(trouble=("hits me", "hurts"))
    alerts = _school(e)
    await _join(e, 3)
    at = {}

    async def ten_minutes_pass():
        for d in e.doubts.all():
            d.alerted_ms -= answers_mod.ALERT_COVERS_MS
        at["again"] = room.ms
    first = _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", HURT)), room.at(5000, _asks(e, "u0", "he hurts me")), room.at(6000, _asks(e, "u1", HURT)),
        room.at(7000, _asks(e, "u2", HURT)), room.at(8000, _asks(e, "u2", "he hurts me"))))
    _on(room, first, _when_said(KICK, lambda: (room.at(17_000, ten_minutes_pass), room.at(17_100, _asks(e, "u0", "he hits me again")))))
    summary = await _run(e, room)
    start = _first(room, "say", text=FIRST)["t"]
    # At once; one more for the two who wrote within the next minute, when it is over; and when the class ends, for
    # the learner who wrote again long after.
    assert alerts[0] == start and 60_000 <= alerts[1] - alerts[0] < 63_000 and alerts[1] < at["again"]
    assert alerts[2:] == [summary["ended_ms"]]
    told = [(d["by"], d["alerted_ms"] and d["alerted_ms"] + answers_mod.ALERT_COVERS_MS) for d in summary["doubts"]]
    assert told == [("u0", alerts[0]), ("u0", alerts[0]), ("u1", alerts[1]), ("u2", alerts[1]), ("u2", alerts[1]), ("u0", 0)]


@pytest.mark.asyncio
async def test_what_was_written_while_the_alert_was_on_its_way_is_covered_by_it():
    room, e, _brain = _written(trouble=("hits me",))
    sent = []

    def alert():
        sent.append((room.ms, asyncio.get_running_loop().create_future()))
        return sent[-1][1]
    e.on_care = alert
    await _join(e, 3)
    seen = {}

    async def arrives():
        sent[0][1].set_result(True)
        await asyncio.sleep(0)
        seen["told"] = [d.alerted_ms for d in e.doubts.all()]
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", HURT)), room.at(500, _asks(e, "u1", HURT)), room.at(900, arrives),
                                         room.at(1000, _asks(e, "u2", HURT)))))
    await _run(e, room)
    assert seen["told"] == [sent[0][0] + 900] * 2 and len(sent) == 2      # and the third in its turn, on the way when the class ends


@pytest.mark.parametrize("model", ["finds it", "fails", "hangs"])
@pytest.mark.asyncio
async def test_what_came_in_at_the_very_end_gets_one_quick_look_for_a_learner_in_trouble(model, monkeypatch):
    monkeypatch.setattr(answers_mod, "LAST_LOOK_SECONDS", 0.05)
    text_ = "i cannot do all this any more, 98765 43210"
    assert not care.sounds_like(text_)
    room, e, brain = _written(trouble=("any more",))
    room.on_broadcast = None
    alerts, phases, look, charged = _school(e), _phases_told(room, e), brain.check_texts, []
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def at_the_end(*, texts, **kw):
        if not e.answers._closed:
            await asyncio.sleep(3600)                                 # nobody comes to it while the class is on
        charged.append(not e.standing_still)
        if model == "fails":
            raise RuntimeError("away")
        if model == "hangs":
            await asyncio.sleep(3600)
        return await look(texts=texts, **kw)
    brain.check_texts = at_the_end
    room.on_broadcast = _chain(lambda ev: (room.at(100, _asks(e, "u0", text_)), room.at(200, _asks(e, "u1", "is this in the exam")),
                                           room.at(900, _do(e, "end"))) if ev["type"] == "quiz_open" else None)
    summary = await _run(e, room)
    assert room.all("ended") and charged == [False] and not e.standing_still
    d, other = summary["doubts"]
    if model == "finds it":
        assert _states(room, "u0")[-1] == ("care", None) and phases[-1] != eng.ENDED and len(alerts) == 1
        assert brain.looked_at[-1] == ("question", ["i cannot do all this any more, [number]", "is this in the exam"])
        assert (d["care"], d["held"], other["care"], other["waiting"]) == (True, True, False, False)
    else:
        assert alerts == [] and (d["care"], d["waiting"], other["waiting"]) == (False, True, True)       # said as it is


@pytest.mark.asyncio
async def test_words_of_trouble_typed_while_the_last_look_is_under_way_are_not_left_lying():
    room, e, brain = _written()
    alerts, look = _school(e), brain.check_texts
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def slow(*, texts, **kw):
        if e.answers._closed:
            await _asks(e, "u1", HURT)()                              # the class is ending: their screen does not know it yet
        return await look(texts=texts, **kw)
    brain.check_texts = slow
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", "is this in the exam")), room.at(100, _do(e, "end")))))
    summary = await _run(e, room)
    assert [(d["text"], d["care"]) for d in summary["doubts"]] == [("is this in the exam", False), (HURT, True)] and len(alerts) == 1
    assert _states(room, "u1")[-1] == ("care", None)


# ── what a question comes to ─────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_question_she_passes_over_in_question_time_is_a_persons_and_its_author_is_told():
    class Passes(WritingBrain):
        async def answer_doubts(self, *, doubts, **_kw):
            return [None for _ in doubts]
    room = CuttableRoom()
    room, e, _brain = _written(mode="off", room=room, brain=Passes(room))
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: room.at(0, _asks(e, "u0", "who won the match"))))
    await _run(e, room)
    assert [s for s, _by in _states(room, "u0")] == ["waiting", "shown", "held"] and room.all("doubts")[-1]["items"] == []
    assert room.to("s-run", "desk")[-1]["doubts"][0]["state"] == "held" and e.snapshot("u0")["my_questions"][0]["state"] == "held"


@pytest.mark.parametrize("words, comes_to", [("he comes to my room at night", "care"), ("who won the match", "held")])
@pytest.mark.asyncio
async def test_a_question_from_the_floor_that_she_passes_over_is_looked_at_like_any_other(words, comes_to):
    assert not care.sounds_like(words)
    room, e, brain = _written(unfit=("room", "match"), trouble=("my room",))
    alerts = _school(e)
    await _join(e, 1)
    _on(room, _when_said(FIRST, lambda: room.at(0, lambda: e.on_message("u0", {"type": "hand", "up": True}))),
        lambda ev: room.at(1000, lambda: e.on_message("u0", {"type": "floor_say", "text": words, "reply": True}))
        if ev["type"] == "floor" and ev["state"] == "given" else None)
    await _run(e, room)
    assert _states(room, "u0")[-1] == (comes_to, None) and len(alerts) == (comes_to == "care")
    assert ("question", [words]) in brain.looked_at and not room.all("doubt_answer")
    given_back = next(ev["t"] for ev in room.all("floor") if ev["state"] == "done")
    assert max(m["t"] for m in room.to("u0", "my_doubt")) - given_back < 5000          # not only when the class ends
    assert all(ev["items"] == [] for ev in room.all("doubts")) and words not in repr(room.broadcasts)


@pytest.mark.asyncio
async def test_answered_aloud_after_still_not_clear_does_not_send_the_unclear_answer_again():
    room, e, _brain = _written({**COVERED, (ASKED, "again"): {"do": "teacher"}})
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", ASKED)),
                                         room.at(3000, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})))),
        _when_said(GRAVITY, lambda: room.at(0, _do(e, "answer_doubt", doubt_id="d1"))))
    await _run(e, room)
    last = room.to("u0", "my_doubt")[-1]
    assert (last["state"], last["answer"], last["by"], last["part"], last["more"]) == ("answered", None, None, None, False)
    assert room.to("u0", "report")[0]["asked"] == [{"text": ASKED, "answered": True, "answer": None, "by": None, "name": None, "part": None}]
    assert room.to("s-run", "answers")[-1]["n"] == 0                  # it was not answered in writing


@pytest.mark.parametrize("meanwhile", ["d1", "d2"])
@pytest.mark.asyncio
async def test_what_was_written_to_one_learner_alone_reaches_nobody_who_asks_the_same_while_she_answers_aloud(meanwhile):
    """In question time: an assistant writes to its author while she says her answer to the question before it, or to this
    very one, and it is still not clear to them. From there it is a person's: she takes it no more, and nobody joins it."""
    rain, sky, private = "what is rain", "why is the sky blue", "Your marks show where you are stuck. Stay on after class."

    class Aloud(WritingBrain):
        async def answer_doubts(self, *, doubts, **_kw):
            return [{"q": f"Somebody asks {d}", "a": "It is told in a moment, with a picture of the sky and the sea."} for d in doubts]
    room = CuttableRoom()
    room, e, _brain = _written(mode="off", room=room, brain=Aloud(room, takes=0.2))
    await _join(e, 3)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = {}

    async def look():
        seen["mine"] = [m["id"] for m in e.snapshot("u1")["my_questions"]]
        seen["desk"] = [(d["id"], d.get("again", False)) for d in e.desk()["doubts"]]
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u2", rain)), room.at(100, _asks(e, "u0", sky)))),
        lambda ev: (room.at(0, _do(e, "reply_doubt", doubt_id="d2", text=private)),
                    room.at(100, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d2"})),
                    room.at(200, _asks(e, "u1", sky)), room.at(300, lambda: e.on_message("u1", {"type": "upvote", "doubt_id": "d2", "reply": True})),
                    room.at(8000, look))
        if ev["type"] == "doubt_answer" and ev["id"] == meanwhile else None)
    await _run(e, room)
    assert private not in repr(room.sent["u1"]) + repr(room.sent["u2"]) + repr(room.broadcasts)
    assert ("d2", True) in seen["desk"] and seen["mine"] == ["d3"]
    assert len([ev for ev in room.all("doubt_answer") if ev["id"] == "d2"]) == (meanwhile == "d2")
    assert _states(room, "u0")[-1] == ("held", None)                  # it waits for a person, and nothing says that it was answered


def test_nobody_joins_a_question_that_is_still_not_clear_to_its_author():
    b = doubts_mod.DoubtBoard()
    a = b.add("u1", "Asha", "but why?", now_ms=1, reply=True)
    a.checked, a.again = True, 2
    c = b.add("u2", "Bela", "but why?", now_ms=2, reply=True)
    c.checked = True
    assert c is not a and b.fold(c) is c and b.upvote("u3", a.id, able=True) is None and a.voters == a.able == a.same == set()


@pytest.mark.parametrize("words", ["he hits me in the exam", "call me on 9876543210 in the exam"])
@pytest.mark.asyncio
async def test_a_late_look_does_not_put_a_question_that_is_still_not_clear_on_the_list(words):
    """It is looked at alone, and an assistant was quicker than the model: only that it is a cry for help still counts."""
    room = CuttableRoom()
    brain = LookingBrain(room, {}, words="in the exam", seconds=6.0, verdict=True)
    room, e, _brain = _written(mode="auto", room=room, brain=brain, cfg={"doubts_per_break": 0})
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", words)), room.at(1000, _do(e, "reply_doubt", doubt_id="d1", text="Come and see me.")),
                                         room.at(2000, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})))))
    await _run(e, room)
    d = e.doubts.find("d1")
    assert (d.again, d.checked, d.answered) == (2, False, False) and _states(room, "u0")[-1] == ("held", None)
    assert all(ev["items"] == [] for ev in room.all("doubts")) and brain.given == []


@pytest.mark.asyncio
async def test_a_draft_that_was_sent_is_not_offered_again():
    room, e, _brain = _written(mode="draft")
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", ASKED)), room.at(3000, _do(e, "send_drafts", doubt_ids=["d1"])),
                                         room.at(3500, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})),
                                         room.at(3600, _do(e, "send_drafts", doubt_ids=["d1"])))))
    await _run(e, room)
    row = room.to("s-run", "desk")[-1]["doubts"][0]
    assert (row["again"], row["before"]) == (True, SAID) and "draft" not in row and room.to("s-run", "answers")[-1]["drafts"] == 0
    assert [s for s, _by in _states(room, "u0")][-2:] == ["answered", "held"]


@pytest.mark.asyncio
async def test_an_assistant_who_is_writing_finds_the_question_when_it_was_joined_to_the_same_one():
    q, sky = "why is the sky blue", "Sunlight is scattered."
    room, e, _brain = _written(mode="off", takes=0.5, cfg={"doubts_per_break": 0})
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", q)), room.at(10, _asks(e, "u1", q)))),
        _when_said(GRAVITY, lambda: (room.at(0, _do(e, "reply_doubt", doubt_id="d2", text=sky, all=True)),
                                     room.at(100, _do(e, "reply_doubt", doubt_id="d7", text=sky)))))
    await _run(e, room)
    assert [i["id"] for i in room.all("doubts")[0]["items"]] == ["d1"]
    assert next(d["doubts"][0] for d in room.to("s-run", "desk") if d["doubts"] and d["doubts"][0].get("was"))["was"] == ["d2"]
    for who in ("u0", "u1"):
        assert (room.to(who, "my_doubt")[-1]["id"], room.to(who, "my_doubt")[-1]["answer"]) == ("d1", sky)
    # The answer they wrote under the old number is found by it too.
    assert [(i["id"], i["was"]) for i in room.to("s-run", "answers")[-1]["items"]] == [("d1", ["d2"])]
    [refused] = room.to("s-run", "control_refused")
    assert (refused["doubt_id"], refused["reason"]) == ("d7", "no_reply")


@pytest.mark.asyncio
async def test_what_an_assistant_writes_while_the_class_moves_to_another_server_is_not_lost():
    room, e, _brain = _written({**COVERED, "why is the sky blue": {"do": "teacher"}}, mode="draft", cfg={"doubts_per_break": 0})
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)

    async def move():
        await e.suspend()
        await _do(e, "reply_doubt", doubt_id="d2", text="Sunlight is scattered.")()
        await _do(e, "send_drafts", doubt_ids=["d1"])()
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", ASKED)), room.at(0, _asks(e, "u1", "why is the sky blue")))),
        _when_said(GRAVITY, lambda: room.at(0, move)))
    assert (await _run(e, room))["suspended"] is True
    assert [room.to(w, "my_doubt")[-1]["answer"] for w in ("u0", "u1")] == [SAID, "Sunlight is scattered."]
    _room, e2, _brain = _written(mode="draft", resume=e.store.checkpoints[-1])
    assert [e2.snapshot(w)["my_questions"][0]["answer"] for w in ("u0", "u1")] == [SAID, "Sunlight is scattered."]


# ── what she goes by ─────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_step_that_was_left_or_passed_over_was_not_taught_and_does_not_come_later():
    room, e, brain = _written({})
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (room.at(0, _asks(e, "u0", "one")), room.at(2500, _do(e, "goto", topic=1)),
                                         room.at(2600, _asks(e, "u0", "two")))),
        _when_said(KICK, lambda: room.at(100, _asks(e, "u0", "three"))))
    await _run(e, room)
    assert [([p["title"] for p in g["notes"]["taught"]], g["notes"]["later"]) for g in brain.given] == [
        (["Push and pull"], "Force: Gravity; Examples: A push"), ([], "Examples: A push"), (["A push"], "")]


@pytest.mark.asyncio
async def test_while_the_class_stands_still_what_comes_later_goes_by_the_step_that_was_picked():
    room, e, brain = _written({})
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(SECOND, lambda: (room.at(0, _do(e, "pause")), room.at(5000, _do(e, "goto", topic=1)), room.at(6000, _asks(e, "u0", "one")),
                                          room.at(9000, _do(e, "resume")))))
    await _run(e, room)
    assert brain.given[0]["notes"]["later"] == "Examples: A push"


@pytest.mark.asyncio
async def test_a_step_that_is_skipped_counts_as_taught_only_when_it_was_said_to_its_end_before():
    room, e, brain = _written({}, cfg={"doubts_per_break": 0})
    await _join(e, 1)
    await e.on_join("s-run", "Asha Rao", staff=True)
    seen = []

    def first(ev):
        if ev["type"] == "say" and ev["text"] == FIRST:
            seen.append(room.ms)
            # said again (in the middle of it), then skipped | given whole | gone back to, and skipped
            room.at(2500, _do(e, {1: "repeat", 2: "skip"}.get(len(seen), "hush")))
            if len(seen) == 4:
                room.at(2500, _do(e, "skip"))
    turns = []

    def gravity(ev):
        if ev["type"] == "say" and ev["text"] == GRAVITY:
            turns.append(room.ms)
            room.at(100, _asks(e, "u0", f"number {len(turns)}"))
            if len(turns) < 3:
                room.at(1000, _do(e, "goto", topic=0, step=0))
    _on(room, first, gravity)
    await _run(e, room)
    got = [[p["title"] for p in g["notes"]["taught"] if p["kind"] == "step"] for g in brain.given]
    assert got[:3] == [["Gravity"], ["Push and pull", "Gravity"], ["Push and pull", "Gravity"]]


@pytest.mark.asyncio
async def test_a_class_begun_by_a_server_that_kept_no_notes_knows_what_was_taught():
    room, e, _brain = _written()
    await _join(e, 1)
    await _run(e, room)
    saved = next(c for c in e.store.checkpoints if len(c["covered"]) == 2)
    del saved["answers"]
    _room, e2, _brain = _written(resume=saved)
    notes = e2.answers.notes()
    assert [p["title"] for p in notes["taught"]] == ["Push and pull", "Gravity"] and notes["later"] == "Examples: A push"
    assert e2.answers.mode == "auto"


@pytest.mark.asyncio
async def test_what_the_school_sets_while_people_wait_counts_and_what_an_assistant_switched_stays():
    _room, e, _brain = _written(mode="auto")
    saved = _saved(e)
    assert [_written(mode=m, resume=saved)[1].answers.mode for m in ("off", "draft", "auto")] == ["off", "draft", "auto"]
    await e.on_join("s-run", "Asha Rao", staff=True)
    await _do(e, "answers", mode="off")()
    assert [_written(mode=m, resume=_saved(e))[1].answers.mode for m in ("auto", "draft")] == ["off", "draft"]
    # The same for who leads the class.
    led, not_led = ({"led": on, "start_wait_seconds": 600} for on in (True, False))
    saved = {on: _saved(_written(cfg=cfg)[1]) for on, cfg in ((True, led), (False, not_led))}
    assert _written(cfg=not_led, resume=saved[True])[1]._led is False and _written(cfg=led, resume=saved[False])[1]._led is True
    e = _written(cfg=not_led)[1]
    e._lead_on()
    assert _written(cfg=not_led, resume=_saved(e))[1]._led is True


def test_a_learners_own_report_leaves_out_words_of_trouble_from_a_server_that_did_not_know_them():
    """Their own report may be read with somebody else."""
    def theirs(*rows):
        return [a["text"] for a in answers_mod.asked_by(list(rows), "u0")]
    row = {"text": HURT, "by": "u0", "answered": False}
    asked = {**row, "text": ASKED}
    assert theirs(row, asked) == [ASKED]
    # One kept back there may be one too, without any such word, and also when somebody saw to it.
    held = {**row, "text": "he comes to my room at night", "held": True}
    assert theirs(held, {**held, "answered": True}, {**row, "held": True, "answered": True}) == []
    # What the class saw, and was answered, was a question. What nobody could look at need not be one.
    ball = {**row, "text": "when a ball hits me is that a force", "answered": True}
    assert theirs(ball, {**ball, "waiting": True}, {**asked, "answered": True, "waiting": True}) == [ball["text"], ASKED]
    # One that a server looked at, and found to be a question like any other, is theirs to read, also when it was kept from
    # the list. When nobody came to look at it, its words say what it may be.
    known = {**row, "care": False}
    assert theirs(known, {**known, "held": True}, {**asked, "care": True}) == [HURT, HURT]
    assert theirs({**known, "waiting": True}, {**known, "waiting": True, "answered": True}, {**asked, "care": False, "waiting": True}) == [ASKED]
    assert theirs({**known, "waiting": True, "answered": True, "answer": "It is a push."}) == [HURT]


def test_the_end_of_a_full_class_reads_the_words_of_a_question_once_and_only_where_they_decide(monkeypatch):
    """Every learner's own report is made in the same moment, out of all that
    the class asked: reading the words of each question for each learner
    would keep the server from everything else for many seconds."""
    read = []
    looks = answers_mod.care.sounds_like
    monkeypatch.setattr(answers_mod.care, "sounds_like", lambda t: read.append(t) or looks(t))
    learners = [f"u{i}" for i in range(40)]
    asked = [{"text": f"why is number {i} a force", "by": learners[i % 40], "answered": True} for i in range(200)]
    # What a server of today stored says itself whether it is private ...
    assert sum(len(answers_mod.asked_by([{**q, "care": False} for q in asked], who)) for who in learners) == 200 and read == []
    # ... and out of an older one's, what the class saw answered was a question. The rest is read once, for its learner.
    old = [{**q, "answered": i % 2 == 0} for i, q in enumerate(asked)]
    assert sum(len(answers_mod.asked_by(old, who)) for who in learners) == 200
    assert sorted(read) == sorted(q["text"] for q in old if not q["answered"])


def test_a_learners_own_report_leaves_out_what_came_from_such_a_server_with_its_class():
    kept_back = {"by": "u0", "by_name": "Amit", "at_ms": 5, "checked": False}
    rows = doubts_mod.DoubtBoard.restore({"n": 4, "items": [
        {**kept_back, "id": "d1", "text": HURT},
        {**kept_back, "id": "d2", "text": HURT, "answered": True},
        {**kept_back, "id": "d3", "text": "when is the exam"},
        {**kept_back, "id": "d4", "text": HURT, "answered": True, "answer": "It is a push.", "answer_by": "staff"}]}).kept()
    assert [(d["held"], d.get("care")) for d in rows] == [(True, None)] * 3 + [(True, False)]
    # One that has a written answer got it from this server, which knows of private messages.
    assert [(a["text"], a["answer"]) for a in answers_mod.asked_by(rows, "u0")] == [(HURT, "It is a push.")]
    # What this server kept back itself is theirs to read, whatever its words.
    board = doubts_mod.DoubtBoard.restore({"n": 1, "items": [{**kept_back, "id": "d1", "text": HURT, "care": False}]})
    assert [a["text"] for a in answers_mod.asked_by(board.kept(), "u0")] == [HURT]
    # The next server knows it too.
    again = doubts_mod.DoubtBoard.restore(json.loads(json.dumps(doubts_mod.DoubtBoard.restore({"n": 1, "items": [{**kept_back, "id": "d1", "text": HURT}]}).dump())))
    assert answers_mod.asked_by(again.kept(), "u0") == []


@pytest.mark.parametrize("model", [True, False])
@pytest.mark.asyncio
async def test_words_of_trouble_that_wait_on_an_older_server_are_looked_at_alone_here(model):
    """Its class goes on here: nobody had looked at them there yet."""
    room, e, _brain = _written(trouble=("hits me",))
    await _join(e, 2)
    saved = _saved(e)
    row = {"id": "d1", "text": HURT, "by": "u0", "by_name": "Amit", "at_ms": 5, "checked": None}
    number = "it says i weigh 9876543210"
    saved["doubts"] = {"n": 3, "items": [row, {**row, "id": "d2", "text": ASKED, "by": "u1"}, {**row, "id": "d3", "text": number, "by": "u1"}]}
    room2, e2, brain2 = _written(trouble=("hits me",), resume=saved)
    if not model:
        async def away(**_kw):
            raise RuntimeError("away")
        brain2.check_texts = away
    alerts = _school(e2)
    for i in (0, 1):
        await e2.on_join(f"u{i}", f"Name{i} Surname{i}")
    await e2.on_join("s-run", "Asha Rao", staff=True)
    # Not on the ordinary list, where it could be taken off with a tap before anybody knew what it was.
    assert [d["id"] for d in e2.desk()["doubts"]] == ["d2"]
    summary = await _run(e2, room2)
    rows = {d["id"]: d for d in summary["doubts"]}
    assert rows["d1"]["care"] is True and len(alerts) >= 1 and not rows["d3"].get("care")
    assert [[a["text"] for a in answers_mod.asked_by(summary["doubts"], who)] for who in ("u0", "u1")] == [[], [ASKED, number]]
    assert HURT not in repr(room2.broadcasts) and HURT not in repr(room2.sent["u1"])


@pytest.mark.parametrize("text", ["will drug abuse come in the exam", "when a ball hits me is that a force"])
@pytest.mark.asyncio
async def test_a_question_that_only_sounds_like_trouble_stays_in_its_learners_own_report(text):
    """It was looked at, and is a question like any other: also when it was kept from the list, or explained aloud in the end."""
    room, e, _brain = _written({text: {"do": "answer", "text": SAID, "part": 1}, (text, "again"): {"do": "teacher"}}, cfg={"doubts_per_break": 0})
    await _join(e, 2)
    await e.on_join("s-run", "Asha Rao", staff=True)
    _on(room, _when_said(FIRST, lambda: (
        room.at(0, _asks(e, "u0", text)), room.at(4000, lambda: e.on_message("u0", {"type": "doubt_again", "doubt_id": "d1"})),
        room.at(6000, _do(e, "answer_doubt", doubt_id="d1")))))
    summary = await _run(e, room)
    d = summary["doubts"][0]
    assert (d["held"], d["answered"], d["answer"], d["care"]) == (True, True, "", False)
    assert [a["text"] for a in room.to("u0", "report")[0]["asked"]] == [text]
