"""Group AI class inside a meeting: when she begins, waits, goes on and stops;
what a result is out of; and learners' names where the meeting hides them.
All on the fake room with a virtual clock (no network, no database)."""
import json

import pytest

from app.services.tutor.group import engine as eng
from test_tutor_group_answers import ASKED, COVERED, SAID, WritingBrain
from test_tutor_group_assistant import FIRST, SECOND, CuttableRoom, _class, _everyone_answers, _lesson
from test_tutor_group_class import FakeBrain, FakeStore, _join, _run

MIN = 60_000


def _do(e, action, *, who="s-run", **more):
    async def go():
        await e.on_message(who, {"type": "control", "action": action, **more})
    return go


def _host(e):
    return e.on_join("s-run", "Asha Rao", staff=True)


def _desk(room):
    return room.to("s-run", "desk")[-1]


def _led(room=None, **cfg):
    return _class(room, hosted=True, led=True, start_wait_seconds=600, leader_gone_seconds=0, **cfg)


# ── she gives the class: with learners there ─────────────────────────────────

@pytest.mark.asyncio
async def test_a_class_she_gives_in_a_meeting_waits_for_a_learner_however_long_only_its_host_is_there():
    room, _store, e = _class(hosted=True, starts_at_ms=1_000_000 + MIN)
    await _host(e)
    seen = []

    async def note():
        seen.append((e.phase, e._waiting, e.started_ms, _desk(room)["no_learner"], list(room.spoken)))
    room.at(15 * MIN, note)                                      # a quarter of an hour past her bell
    room.at(15 * MIN + 1000, lambda: e.on_join("u0", "Name0 Surname0"))
    summary = await _run(e, room)
    assert seen == [(eng.LOBBY, True, None, True, [])]           # the lesson was not given to nobody
    assert summary["completed"] is True and summary["started_ms"] >= 1_000_000 + 15 * MIN
    assert _desk(room)["no_learner"] is False


@pytest.mark.asyncio
async def test_with_no_learner_there_she_begins_when_the_host_says_so_and_waits_again_once_one_has_come_and_gone():
    room, _store, e = _class(hosted=True, starts_at_ms=1_000_000 + 5 * MIN)
    await _host(e)
    marks = {}
    room.at(10_000, _do(e, "start"))                             # before the bell, and nobody but them

    async def look():
        marks["alone"] = (e.phase, e._solo, FIRST in room.begun, _desk(room)["no_learner"])
    room.at(35_000, look)
    room.at(36_000, lambda: e.on_join("u0", "Name0 Surname0"))
    room.at(37_000, lambda: e.on_leave("u0"))

    async def later():
        marks["left"] = (e._solo, e.standing_still or e.audience() == 0, len(room.begun), e.ended)
    room.at(75_000, later)
    room.at(20 * MIN, lambda: _note(marks, "much later", len(room.begun), e.ended))
    room.at(20 * MIN + 1000, _do(e, "start"))                    # ... and on without them once more
    summary = await _run(e, room)
    assert marks["alone"] == (eng.TEACHING, True, True, False)
    assert marks["left"][0] is False and marks["left"][1] is True and marks["left"][3] is False
    assert marks["much later"] == (marks["left"][2], False)      # not a word to an empty class, and it did not end
    assert summary["completed"] is True


async def _note(marks, key, *what):
    marks[key] = what


@pytest.mark.asyncio
async def test_told_to_go_on_without_learners_she_still_does_after_the_class_changed_servers():
    room, kept, e = _class(hosted=True)
    await _host(e)
    await e.on_message("s-run", {"type": "control", "action": "start"})
    assert e.audience() == 1
    for told, state in ((True, e.checkpoint()), (False, {**e.checkpoint(), "solo": False})):
        again = eng.ClassEngine(_lesson(), e.cfg, CuttableRoom(), brain=FakeBrain(), store=kept, resume=json.loads(json.dumps(state)))
        await _host(again)
        assert (again.audience(), again.people()) == (1 if told else 0, 0)


@pytest.mark.asyncio
async def test_a_class_whose_learners_have_all_left_is_over_only_when_its_host_has_left_too():
    room, _store, e = _class(hosted=True, empty_end_seconds=60)
    await _join(e, 2)
    await _host(e)
    marks = {}
    room.at(8_000, lambda: e.on_leave("u0"))
    room.at(8_000, lambda: e.on_leave("u1"))
    room.at(15 * MIN, lambda: _note(marks, "host alone", e.ended, _desk(room)["no_learner"]))
    room.at(15 * MIN + 1000, lambda: e.on_leave("s-run"))
    room.at(15 * MIN + 30_000, lambda: _note(marks, "just gone", e.ended))
    summary = await _run(e, room)
    assert marks == {"host alone": (False, True), "just gone": (False,)}
    assert summary["reason"] == "empty" and room.ms < 1_000_000 + 18 * MIN


@pytest.mark.asyncio
async def test_on_our_own_screen_staff_alone_are_still_an_audience():
    room, _store, e = _class()
    await _host(e)
    summary = await _run(e, room)
    assert summary["completed"] is True and _desk(room)["no_learner"] is False


@pytest.mark.asyncio
@pytest.mark.parametrize("learners, on", [(2, True), (0, False)])
async def test_when_whoever_took_her_class_over_is_gone_she_goes_on_with_it(learners, on):
    room, _store, e = _class(hosted=True, leader_gone_seconds=300, leader_gone_takes_back=True, empty_end_seconds=60)
    await _join(e, 2)
    await _host(e)
    marks = {}
    room.at(4_000, _do(e, "lead"))
    room.at(10 * MIN, lambda: _note(marks, "led", e._led, e.standing_still, len(room.begun)))
    room.at(10 * MIN, lambda: e.on_leave("s-run"))               # their panel is gone; they may well still be teaching
    room.at(14 * MIN, lambda: _note(marks, "not yet", e._led, len(room.begun)))
    if not learners:
        room.at(11 * MIN, lambda: e.on_leave("u0"))
        room.at(11 * MIN, lambda: e.on_leave("u1"))
    summary = await _run(e, room)
    assert marks["led"][:2] == (True, True)
    if on:
        assert marks["not yet"] == (True, marks["led"][2])
        assert summary["completed"] is True and SECOND in room.spoken
    else:
        assert summary["reason"] == "empty" and summary["completed"] is False


@pytest.mark.asyncio
async def test_a_class_that_was_taken_over_and_is_taught_to_its_end_is_over_when_they_have_gone():
    room, _store, e = _class(hosted=True, leader_gone_seconds=300, leader_gone_takes_back=True)
    await _join(e, 1)
    await _host(e)
    room.at(4_000, _do(e, "lead"))
    for n in range(2):
        room.at((1 + 4 * n) * MIN, _do(e, "call", what="topic", topic=n, step=0))
    room.at(8 * MIN, lambda: e.on_leave("s-run"))
    e._more_to_teach = lambda: False                             # nothing of the lesson is left
    summary = await _run(e, room)
    assert summary["reason"] == "leader_left" and room.ms >= 1_000_000 + 13 * MIN


# ── a person teaches: when it begins ─────────────────────────────────────────

@pytest.mark.asyncio
async def test_whoever_opens_the_meeting_early_to_look_does_not_begin_the_class():
    room, _store, e = _led(starts_at_ms=1_000_000 + 60 * MIN)
    await _host(e)
    marks = {}
    room.at(5 * MIN, lambda: _note(marks, "looked", e.phase, e.started_ms, _desk(room)["no_learner"]))
    room.at(5 * MIN, lambda: e.on_leave("s-run"))
    room.at(6 * MIN, lambda: e.on_join("u0", "Name0 Surname0"))
    room.at(8 * MIN, lambda: _note(marks, "learner only", e.phase, e.started_ms))
    room.at(9 * MIN, lambda: _host(e))
    room.at(9 * MIN + 5_000, lambda: _note(marks, "both", e.phase, e.started_ms is not None))
    room.at(10 * MIN, _do(e, "end"))
    await _run(e, room)
    assert marks == {"looked": (eng.LOBBY, None, True), "learner only": (eng.LOBBY, None), "both": (eng.TEACHING, True)}
    assert room.begun == []


@pytest.mark.asyncio
async def test_a_teacher_may_begin_their_class_before_any_learner_is_there():
    room, _store, e = _led(starts_at_ms=1_000_000 + 10 * MIN)
    await _host(e)
    marks = {}
    room.at(5_000, _do(e, "start"))
    room.at(9_000, lambda: _note(marks, "began", e.phase, e.started_ms is not None, _desk(room)["no_learner"]))
    room.at(30_000, _do(e, "end"))
    summary = await _run(e, room)
    assert marks == {"began": (eng.TEACHING, True, False)} and summary["reason"] == "ended_by_leader"


# ── how long it may last ─────────────────────────────────────────────────────

@pytest.mark.asyncio
@pytest.mark.parametrize("early", [9, 0])
async def test_a_class_in_a_meeting_has_its_whole_length_from_its_bell(early):
    room, _store, e = _led(starts_at_ms=1_000_000 + early * MIN, max_minutes=5, led_max_minutes=5)
    await _join(e, 1)
    await _host(e)
    summary = await _run(e, room)
    assert summary["reason"] == "time_limit"
    assert (early + 5) * MIN <= room.ms - 1_000_000 < (early + 6) * MIN


# ── charging, and her face ───────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_class_a_person_teaches_is_never_charged_from_its_first_moment_until_she_is_called():
    room, _store, e = _led()
    await _join(e, 1)
    await _host(e)
    paid = []

    async def look():
        paid.append((room.ms - 1_000_000, e.standing_still))
    for ms in (0, 100, 1000, 5_000, 60_000):
        room.at(ms, look)
    began = []
    real = e._set_phase

    async def set_phase(phase):
        if phase == eng.TEACHING:
            began.append(e.standing_still)                       # nothing awaited yet: the very first moment
        await real(phase)
    e._set_phase = set_phase
    room.at(2 * MIN, _do(e, "call", what="step", topic=0, step=0))
    room.at(2 * MIN + 1500, look)
    room.at(10 * MIN, _do(e, "end"))
    await _run(e, room)
    assert [still for at, still in paid if at < 2 * MIN and at >= 1000] == [True, True, True]
    assert began[0] is True and paid[-1][1] is False             # only while she does what she was called for


@pytest.mark.asyncio
async def test_a_question_she_does_not_read_out_does_not_bring_her_face_back():
    room, _store, e = _led(speaker_rest_seconds=30)
    await _join(e, 1)
    await _host(e)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    marks = {}
    room.at(5 * MIN, lambda: _note(marks, "before", e._resting, len(room.warmed_at)))
    room.at(5 * MIN, _do(e, "take_floor", camera=False))
    room.at(6 * MIN, _do(e, "ask_now", prompt="Which pulls?", options=["Push", "Gravity"], correct=1))
    room.at(7 * MIN, _do(e, "give_back"))
    room.at(8 * MIN, _do(e, "ask_now", prompt="And which pushes?", options=["Gravity", "A kick"], correct=1))
    room.at(9 * MIN, lambda: _note(marks, "after", e._resting, len(room.warmed_at)))
    room.at(10 * MIN, _do(e, "end"))
    await _run(e, room)
    assert marks["before"][0] is True and marks["after"] == marks["before"]
    assert len(room.all("quiz_open")) == 2 and room.begun == []


# ── what a result is out of ──────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_result_is_out_of_every_question_that_was_marked_and_a_poll_is_none():
    room, _store, e = _led()
    await _join(e, 2)
    await _host(e)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    room.at(10_000, _do(e, "ask_now", prompt="Which pulls?", options=["Push", "Gravity"], correct=1))
    room.at(2 * MIN, _do(e, "ask_now", prompt="All clear?", options=["Not yet", "Yes"]))
    room.at(4 * MIN, _do(e, "call", what="quiz", topic=0, step=0))
    room.at(8 * MIN, _do(e, "ask_now", prompt="Which pushes?", options=["Gravity", "A kick"], correct=0))
    room.at(10 * MIN, _do(e, "end"))
    summary = await _run(e, room)
    opened = room.all("quiz_open")
    assert len(opened) == 4 and [q["number"] for q in opened] == [0, 0, 1, 0]       # "Question 1" is the lesson's first
    assert summary["questions"] == 3 and [(p["correct"], p["questions"]) for p in summary["learners"]] == [(2, 3), (2, 3)]
    assert room.to("u0", "report")[-1]["questions"] == 3


@pytest.mark.asyncio
async def test_marks_of_a_question_asked_on_the_spot_are_there_when_another_server_carries_the_class_on():
    room, kept, e = _led()
    await _join(e, 2)
    await _host(e)
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    room.at(10_000, _do(e, "ask_now", prompt="Which pulls?", options=["Push", "Gravity"], correct=1))
    room.at(40_000, _do(e, "ask_now", prompt="Which pushes?", options=["Gravity", "A kick"], correct=1))
    room.at(70_000, lambda: e.suspend())
    out = await _run(e, room)
    assert out.get("suspended") is True
    again = eng.ClassEngine(_lesson(), e.cfg, CuttableRoom(), brain=FakeBrain(), store=FakeStore(), resume=kept.checkpoints[-1])
    assert again.marked == 2 and [s.correct for _r, s in again.scores.ranked()] == [2, 2]
    # ... also when the server died the moment after the marks were given, before anything else was saved
    first = [c for c in kept.checkpoints if c.get("marked") == 1]
    assert first
    died = eng.ClassEngine(_lesson(), e.cfg, CuttableRoom(), brain=FakeBrain(), store=FakeStore(), resume=first[0])
    assert died.marked == 1 and [s.correct for _r, s in died.scores.ranked()] == [1, 1]


# ── names ────────────────────────────────────────────────────────────────────

SHOWN = ("Asha", "Bela", "Verma", "Khan")


def _names_in(what):
    said = json.dumps(what)
    return sorted({n for n in SHOWN if n in said})


async def _hidden(*, staff, **cfg):
    room, store, e = _led(hide_from_class=True, hide_from_staff=staff, **cfg)
    await _host(e)
    await e.on_join("u-a", "Asha Verma")
    await e.on_join("u-b", "Bela Khan")
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    room.at(5_000, lambda: e.on_message("u-b", {"type": "doubt", "text": "What is a pull?"}))
    room.at(6_000, lambda: e.on_message("u-a", {"type": "hand", "up": True}))
    room.at(10_000, _do(e, "ask_now", prompt="Which pulls?", options=["Push", "Gravity"], correct=1))
    room.at(60_000, _do(e, "watch", on=True))
    return room, store, e


@pytest.mark.asyncio
async def test_where_the_meeting_hides_names_no_learner_is_sent_anybodys():
    room, _store, e = await _hidden(staff=False, show_names=True, answers="off")
    room.at(90_000, _do(e, "end"))
    summary = await _run(e, room)
    assert room.all("leaderboard") and _names_in(room.broadcasts) == []
    top = room.last("leaderboard")["top"]
    assert sorted(x["name"] for x in top) == ["Learner 1", "Learner 2"]
    for who, n in (("u-a", 1), ("u-b", 2)):
        # Their own name may be in what only they are sent; nobody else's is.
        assert set(_names_in(room.sent[who])) <= ({"Asha", "Verma"} if who == "u-a" else {"Bela", "Khan"})
        assert room.to(who, "quiz_result")[-1]["you"]["name"] == f"Learner {n}"
        assert room.to(who, "snapshot")[0]["you"]["name"] == f"Learner {n}"     # which of the list they are
    # Whoever teaches knows who is who.
    assert "Bela Khan (Learner 2)" in json.dumps(_desk(room)["doubts"]) and "Asha Verma (Learner 1)" in json.dumps(room.sent["s-run"])
    assert [(p["name"], p["label"]) for p in sorted(summary["learners"], key=lambda p: p["name"])] == [
        ("Asha Verma", "Learner 1"), ("Bela Khan", "Learner 2")]
    assert _names_in(summary["podium"]) == []


@pytest.mark.asyncio
async def test_where_they_are_hidden_from_the_people_who_run_it_too_those_see_none_either():
    room, _store, e = await _hidden(staff=True)
    room.at(90_000, _do(e, "end"))
    await _run(e, room)
    assert _names_in(room.broadcasts) == [] and _names_in(room.sent["s-run"]) == []
    assert [d["by"] for d in _desk(room)["doubts"]] == ["Learner 2"]


@pytest.mark.asyncio
@pytest.mark.parametrize("staff", [False, True])
async def test_what_was_answered_in_writing_says_who_asked_only_to_staff_who_may_know(staff):
    room = CuttableRoom()
    room, _store, e = _led(room, hide_from_class=True, hide_from_staff=staff, answers="auto")
    e.brain = WritingBrain(room, {**COVERED, "yes": {"do": "chat"}})
    await _host(e)
    await e.on_join("u-a", "Asha Verma")
    for at, said in ((5_000, ASKED), (15_000, "yes")):
        room.at(at, lambda said=said: e.on_message("u-a", {"type": "doubt", "text": said, "reply": True}))
    room.at(40_000, _do(e, "end"))
    await _run(e, room)
    told = room.to("s-run", "answers")[-1]
    assert [i["answer"] for i in told["items"]] == [SAID] and [i["text"] for i in told["chat"]["items"]] == ["yes"]
    known = "Learner 1" if staff else "Asha Verma (Learner 1)"
    assert {i["by"] for i in told["items"] + told["chat"]["items"]} == {known}


@pytest.mark.asyncio
async def test_a_message_about_being_in_trouble_always_has_its_writers_name():
    room, _store, e = _led(hide_from_class=True, hide_from_staff=True, answers="auto")
    e.brain = FakeBrain(fail=True)                               # it cannot be asked: such words count by themselves then
    await _host(e)
    await e.on_join("u-a", "Asha Verma")
    await e.on_join("u-b", "Bela Khan")
    room.at(5_000, lambda: e.on_message("u-a", {"type": "doubt", "text": "What is a pull?"}))
    room.at(6_000, lambda: e.on_message("u-b", {"type": "doubt", "text": "My uncle hits me every day"}))
    room.at(40_000, _do(e, "end"))
    await _run(e, room)
    by = {d["text"]: d["by"] for ev in room.to("s-run", "desk") for d in ev["doubts"]}
    assert by["My uncle hits me every day"] == "Bela Khan"       # whoever reads it must know who needs help
    assert by.get("What is a pull?", "Learner 1") == "Learner 1"
    assert _names_in(room.broadcasts) == [] and "uncle" not in json.dumps(room.broadcasts)


@pytest.mark.asyncio
async def test_names_hidden_after_people_have_come_are_taken_off_what_everyone_sees_and_never_put_back():
    room, _store, e = _led()
    await _host(e)
    await e.on_join("u-a", "Asha Verma")
    room.on_broadcast = _everyone_answers(room, e, pick=lambda event: {"choice": 1})
    marks = {}
    room.at(5_000, lambda: e.on_message("u-a", {"type": "doubt", "text": "What is a pull?"}))
    room.at(10_000, _do(e, "ask_now", prompt="Which pulls?", options=["Push", "Gravity"], correct=1))

    async def hide():
        marks["n"] = len(room.broadcasts)
        await e.hide_names(True, False)
        marks["shown"] = [b for b in room.broadcasts[marks["n"]:] if b["type"] == "leaderboard"]
        await e.hide_names(False, False)                         # an older pass, that does not say so
        marks["still"] = e.names_hidden
    room.at(60_000, hide)
    room.at(70_000, _do(e, "end"))
    await _run(e, room)
    assert marks["shown"][-1]["top"][0]["name"] == "Learner 1" and marks["still"] is True
    assert _names_in(room.broadcasts[:marks["n"]]) == ["Asha"] and _names_in(room.broadcasts[marks["n"]:]) == []


@pytest.mark.asyncio
async def test_a_learner_keeps_their_number_when_they_come_back_and_when_the_class_changes_servers():
    room, kept, e = _led(hide_from_class=True)
    await _host(e)
    await e.on_join("u-a", "Asha Verma")
    await e.on_join("u-b", "Bela Khan")
    await e.on_leave("u-a")
    await e.on_join("u-c", "Chand Bose")
    await e.on_join("u-a", "Asha Verma")
    assert [e.label(e.members[i]) for i in ("u-a", "u-b", "u-c")] == ["Learner 1", "Learner 2", "Learner 3"]
    again = eng.ClassEngine(_lesson(), e.cfg, CuttableRoom(), brain=FakeBrain(), store=kept, resume=e.checkpoint())
    await again.on_join("u-d", "Dev Rao")
    assert [again.label(again.members[i]) for i in ("u-a", "u-b", "u-c", "u-d")] == [
        "Learner 1", "Learner 2", "Learner 3", "Learner 4"]
    assert e.names_here() == []


def test_what_she_may_say_about_the_class_does_not_promise_names_that_are_hidden():
    _room, _kept, e = _led(answers="auto", hide_from_class=True)
    said = " ".join(e.answers.about())
    assert "without names" in said and "first names of the top" not in said
    _room, _kept, e = _led(answers="auto")
    assert "first names of the top" in " ".join(e.answers.about())
