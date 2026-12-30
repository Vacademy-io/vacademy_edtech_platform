"""Group AI class on a REAL Postgres: the V866 tables, who runs a class and
when (claim, heartbeat, handing over, taking over), what the conductor saves,
when the doors are open, and classes given end to end by the runner against
a stand-in room on a fast clock.

V866 is applied on the real definitions of ai_tool_pricing (V321) and
ai_use_case_catalog (V586); the live-class tables are stubs with their V1
column types. Driver: psycopg 3, as in production.

Skipped unless AI_LIMITS_PG_URL points at a throwaway Postgres 16 server (a
scratch database is created and dropped):

  AI_LIMITS_PG_URL=postgresql+psycopg://postgres@127.0.0.1:5432/postgres \
    python -m pytest tests/test_tutor_group_store.py -q
"""
import asyncio
import json
import math
import threading
import time
from datetime import datetime, timedelta, timezone
from types import SimpleNamespace

import pytest
from sqlalchemy import text

from app.services.tutor.group import billing, lessons, runner, store, tokens
from app.services.tutor.group import engine as engine_mod
from app.services.tutor.group.doubts import DoubtBoard
from app.services.tutor.runtime.settings import TutorSettings
from tutor_group_pg_helpers import (BATCH, INSTITUTE, OTHER_INSTITUTE, make_lesson, make_session, new_id,
                                    scope, scratch_database, v866_sql)


@pytest.fixture(scope="module")
def Session():
    factory = scratch_database()
    yield factory
    factory.close()


@pytest.fixture(autouse=True)
def _wired(Session, monkeypatch):
    """The code under test opens its own sessions: give it the scratch database."""
    scratch = scope(Session)
    monkeypatch.setattr(store, "db_session", scratch)
    monkeypatch.setattr(runner, "db_session", scratch)
    return scratch


@pytest.fixture
def db(_wired):
    with _wired() as s:
        yield s


# ── making things ────────────────────────────────────────────────────────────

def make_class(db, *, slides=None, starts_in=timedelta(minutes=-1), **session_kwargs):
    """A scheduled AI class with its setup, made as the first person in would make it."""
    ls, ss = make_session(db, starts_in=starts_in, **session_kwargs)
    slides = slides or [make_lesson(db)[0]]
    store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=slides, package_session_id=None,
                     language=None, options={}, user_id="staff-1")
    db.commit()
    facts = store.schedule_facts(db, ss)
    row = runner.class_for_entry(db, facts)
    db.commit()
    return row, facts


@pytest.fixture(autouse=True)
def _settings(monkeypatch):
    """The course's tutor settings and the credit check are not what is under test."""
    monkeypatch.setattr(runner, "resolve_settings", lambda db, package_id, institute_id: TutorSettings(
        teacher_name="Asha", tts_provider="sarvam", voice_pace=1.0, languages=["en", "hi"]))
    monkeypatch.setattr(billing, "preflight", lambda db, institute_id, minutes: {
        "ok": True, "minutes": minutes, "credits": minutes * 10, "balance": 5000})


def set_class(db, class_id, **cols):
    sets = ", ".join(f"{k} = :{k}" for k in cols)
    db.execute(text(f"UPDATE tutor_class SET {sets} WHERE id = :id"), {"id": class_id, **cols})
    db.commit()


def fresh(db, class_id):
    db.rollback()
    return store.class_by_id(db, class_id)


# ── the migration ────────────────────────────────────────────────────────────

def test_the_migration_runs_twice_and_prices_a_class_hour_at_600_credits(Session, db):
    with Session.engine.begin() as c:
        c.exec_driver_sql(v866_sql())                 # a second run changes nothing
    price = db.execute(text("SELECT request_type, flat_base_credits, per_unit_credits, unit_field, is_active "
                            "FROM ai_tool_pricing WHERE tool_key = 'tutor_class_minute'")).one()
    assert (price[0], float(price[1]), float(price[2]), price[3], price[4]) == ("conversation", 0.0, 10.0, "audio_minutes", True)
    assert float(price[2]) * 60 == 600
    cat = db.execute(text("SELECT feature_group, tool_keys, default_surface, actor_kind, unit_kind, plan_eligible, "
                          "limit_eligible, is_active FROM ai_use_case_catalog WHERE use_case = 'tutor_class'")).one()
    assert tuple(cat) == ("tutor", ["tutor_class_minute"], "SCHEDULED", "SYSTEM", "MINUTES", False, False, True)
    assert db.execute(text("SELECT count(*) FROM ai_tool_pricing WHERE tool_key = 'tutor_class_minute'")).scalar() == 1
    from app.services.tool_cost_estimator import DEFAULT_TOOL_PRICING, ToolCostEstimator
    assert float(ToolCostEstimator(db).estimate("tutor_class_minute", {"audio_minutes": 60})["estimated_credits"]) == 600.0
    built_in = DEFAULT_TOOL_PRICING["tutor_class_minute"]
    assert (float(built_in["per_unit_credits"]), built_in["unit_field"]) == (10.0, "audio_minutes")


# ── the scheduled class, as the live-class tables describe it ───────────────

def test_a_schedule_is_read_in_utc_whatever_its_timezone(db):
    ls, ss = new_id("ls"), new_id("ss")
    db.execute(text("INSERT INTO live_session (id, title, status, link_type, institute_id, timezone) "
                    "VALUES (:id, 'Maths', 'LIVE', 'ai_class', :i, 'Asia/Kolkata')"), {"id": ls, "i": INSTITUTE})
    db.execute(text("INSERT INTO session_schedules (id, session_id, meeting_date, start_time, last_entry_time, link_type, status) "
                    "VALUES (:id, :ls, '2027-01-15', '10:00', '10:45', 'UNKNOWN', 'LIVE')"), {"id": ss, "ls": ls})
    db.commit()
    f = store.schedule_facts(db, ss)
    assert f.starts_at == datetime(2027, 1, 15, 4, 30) and f.last_entry_at == datetime(2027, 1, 15, 5, 15)
    assert (f.live_session_id, f.institute_id, f.title, f.timezone) == (ls, INSTITUTE, "Maths", "Asia/Kolkata")
    assert f.is_ai_class and not f.cancelled          # 'UNKNOWN' on the occurrence falls back to the session's type
    assert runner.doors(f) == (datetime(2027, 1, 15, 4, 20), datetime(2027, 1, 15, 5, 15))

    # a class that runs past midnight, in a zone west of UTC, with no zone saved on a second one
    db.execute(text("UPDATE live_session SET timezone = 'America/New_York' WHERE id = :id"), {"id": ls})
    db.execute(text("UPDATE session_schedules SET start_time = '23:30', last_entry_time = '00:15' WHERE id = :id"), {"id": ss})
    db.commit()
    f = store.schedule_facts(db, ss)
    assert f.starts_at == datetime(2027, 1, 16, 4, 30) and f.last_entry_at == datetime(2027, 1, 16, 5, 15)
    db.execute(text("UPDATE live_session SET timezone = '' WHERE id = :id"), {"id": ls})
    db.commit()
    assert store.schedule_facts(db, ss).timezone == "Asia/Kolkata"

    # no end time on the schedule: the doors stay open for half an hour after the bell
    db.execute(text("UPDATE session_schedules SET last_entry_time = NULL, start_time = '10:00' WHERE id = :id"), {"id": ss})
    db.commit()
    f = store.schedule_facts(db, ss)
    assert f.last_entry_at is None and runner.doors(f)[1] == f.starts_at + timedelta(minutes=30)
    assert store.schedule_facts(db, "no-such-schedule") is None


def test_only_an_ai_class_that_is_not_cancelled_counts(db):
    _, zoom = make_session(db, link_type="zoom")
    assert not store.schedule_facts(db, zoom).is_ai_class
    _, own = make_session(db, link_type="zoom", schedule_link_type="AI_CLASS")
    assert store.schedule_facts(db, own).is_ai_class            # the occurrence's own type wins, any letter case
    _, gone = make_session(db, schedule_status="DELETED")
    assert store.schedule_facts(db, gone).cancelled
    _, live = make_session(db)
    assert not store.schedule_facts(db, live).cancelled


def test_a_learner_attends_a_class_of_their_batch_or_one_they_were_added_to(db):
    ls, _ = make_session(db)
    for user, batch, institute, status in (("amit", BATCH, INSTITUTE, "ACTIVE"), ("left", BATCH, INSTITUTE, "INACTIVE"),
                                           ("else", "batch-9", INSTITUTE, "ACTIVE"), ("other", BATCH, OTHER_INSTITUTE, "ACTIVE")):
        db.execute(text("INSERT INTO student_session_institute_group_mapping (user_id, package_session_id, institute_id, status) "
                        "VALUES (:u, :b, :i, :s)"), {"u": user, "b": batch, "i": institute, "s": status})
    db.execute(text("INSERT INTO live_session_participants (session_id, source_type, source_id) VALUES (:s, 'USER', 'guest')"),
               {"s": ls})
    db.commit()

    def may(user):
        return store.learner_may_attend(db, live_session_id=ls, institute_id=INSTITUTE, user_id=user)
    assert may("amit") and may("guest")
    assert not may("left") and not may("else") and not may("other") and not may("nobody")
    assert store.session_batches(db, ls) == [BATCH]


def test_what_a_class_teaches_is_saved_once_per_live_session_and_stays_with_its_institute(db):
    ls, _ = make_session(db)
    assert store.get_setup(db, ls) is None
    store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=["s1", "s2"], package_session_id="ps",
                     language="hi", options={"face": False}, user_id="staff-1")
    db.commit()
    first = store.get_setup(db, ls)
    saved_at = first.pop("updated_at")
    assert first == {"live_session_id": ls, "institute_id": INSTITUTE, "slide_ids": ["s1", "s2"],
                     "package_session_id": "ps", "language": "hi", "options": {"face": False}, "created_by_user_id": "staff-1"}
    assert isinstance(saved_at, str) and saved_at.startswith("20")
    # saved again with nothing changed is not a change (a class waiting on this lesson is left alone) ...
    store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=["s1", "s2"], package_session_id="ps",
                     language="hi", options={"face": False}, user_id="staff-2")
    db.commit()
    assert store.get_setup(db, ls)["updated_at"] == saved_at
    # ... and a real change is one
    store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=["s3"], package_session_id=None,
                     language=None, options={}, user_id="staff-2")
    store.save_setup(db, live_session_id=ls, institute_id=OTHER_INSTITUTE, slide_ids=["theirs"], package_session_id=None,
                     language=None, options={}, user_id="x")     # another institute cannot write over it
    db.commit()
    got = store.get_setup(db, ls)
    assert (got["slide_ids"], got["institute_id"], got["language"], got["options"]) == (["s3"], INSTITUTE, None, {})
    assert got["updated_at"] > saved_at and got["created_by_user_id"] == "staff-1"       # who set it up first
    assert db.execute(text("SELECT count(*) FROM tutor_class_setup WHERE live_session_id = :l"), {"l": ls}).scalar() == 1


# ── a class, its seats ───────────────────────────────────────────────────────

def test_two_people_arriving_together_get_the_same_class(Session, db):
    _, ss = make_session(db)
    facts = store.schedule_facts(db, ss)
    made, gate = [], threading.Barrier(6)

    def come_in():
        s = Session()
        try:
            gate.wait(timeout=10)
            row = store.create_class(s, facts=facts, language="en", plan_ids=["p"], config={"slide_ids": ["s"]},
                                     starts_at=facts.starts_at)
            s.commit()
            made.append(row["id"])
        finally:
            s.close()
    threads = [threading.Thread(target=come_in) for _ in range(6)]
    for t in threads:
        t.start()
    for t in threads:
        t.join(timeout=20)
    assert len(made) == 6 and len(set(made)) == 1
    row = store.class_by_schedule(db, ss)
    assert row["id"] == made[0] and row["status"] == store.WAITING and row["room_name"] == tokens.room_name(row["id"])
    assert (row["plan_ids"], row["config"], row["minutes_charged"], row["claimed_by"]) == (["p"], {"slide_ids": ["s"]}, 0, None)


def test_a_seat_is_random_and_the_same_every_time_its_owner_comes_back(db):
    row, _ = make_class(db)
    seat = store.seat_for(db, class_id=row["id"], user_id="amit", name="Amit Shah", staff=False)
    db.commit()
    assert tokens.is_learner_identity(seat) and "amit" not in seat.lower()
    assert store.seat_for(db, class_id=row["id"], user_id="amit", name="", staff=False) == seat    # a blank name keeps the old one
    other = store.seat_for(db, class_id=row["id"], user_id="bela", name="Bela", staff=True)
    db.commit()
    assert other != seat
    assert store.seat_of(row["id"], seat) == ("Amit Shah", False, False) and store.seat_of(row["id"], other) == ("Bela", True, False)
    runs = store.seat_for(db, class_id=row["id"], user_id="chitra", name="Chitra", staff=True, assistant=True)
    db.commit()
    assert store.seat_of(row["id"], runs) == ("Chitra", True, True)      # staff who run the class with the AI teacher
    assert store.seat_of(row["id"], "u_0000000000000000") is None
    other_class, _ = make_class(db)
    assert store.seat_of(other_class["id"], seat) is None           # a seat belongs to its class only
    assert store.is_member(db, row["id"], "amit") and not store.is_member(db, other_class["id"], "amit")


# ── which server runs a class ────────────────────────────────────────────────

def test_one_server_has_a_class_until_it_hands_it_back_or_goes_quiet(db):
    row, _ = make_class(db)
    cid = row["id"]
    assert cid in store.unowned(45, limit=500)
    assert store.claim(cid, "pod-a", 45) is True
    assert store.claim(cid, "pod-b", 45) is False and store.claim(cid, "pod-a", 45) is True
    assert store.heartbeat(cid, "pod-a") is True and store.heartbeat(cid, "pod-b") is False
    assert cid not in store.unowned(45, limit=500)

    # pod-a goes quiet: the class is free to take, and pod-a learns it has lost it
    db.execute(text("UPDATE tutor_class SET heartbeat_at = (now() AT TIME ZONE 'utc') - interval '60 seconds' WHERE id = :c"),
               {"c": cid})
    db.commit()
    assert cid in store.unowned(45, limit=500) and cid not in store.unowned(120, limit=500)
    assert store.claim(cid, "pod-b", 45) is True
    assert store.heartbeat(cid, "pod-a") is False and store.heartbeat(cid, "pod-b") is True
    store.release(cid, "pod-a")                                      # not its class to hand back
    assert fresh(db, cid)["claimed_by"] == "pod-b"
    store.release(cid, "pod-b")
    assert fresh(db, cid)["claimed_by"] is None and cid in store.unowned(45, limit=500)

    # a class that is over is nobody's to take
    assert store.claim(cid, "pod-a", 45) is True
    store.save_final(cid, "pod-a", {"reason": "completed", "learners": []})
    assert store.claim(cid, "pod-b", 45) is False and store.heartbeat(cid, "pod-a") is False
    assert cid not in store.unowned(45, limit=500)


def test_only_the_server_that_has_the_class_can_save_it(db):
    row, _ = make_class(db)
    cid = row["id"]
    seat = store.seat_for(db, class_id=cid, user_id="amit", name="Amit", staff=False)
    staff_seat = store.seat_for(db, class_id=cid, user_id="t1", name="Teacher", staff=True)
    db.commit()
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": None, "cursor": [0, 0]})
    got = fresh(db, cid)
    assert got["status"] == store.WAITING and got["started_at"] is None and got["checkpoint"]["cursor"] == [0, 0]

    began = int(time.time() * 1000)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": began, "cursor": [0, 1]})
    store.save_checkpoint(cid, "pod-b", {"v": 1, "started_ms": began, "cursor": [9, 9]})      # not its class
    got = fresh(db, cid)
    assert got["status"] == store.LIVE and got["checkpoint"]["cursor"] == [0, 1]
    assert abs(got["started_at"].replace(tzinfo=timezone.utc).timestamp() * 1000 - began) < 5
    first_start = got["started_at"]
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": began + 60_000, "cursor": [1, 0]})
    assert fresh(db, cid)["started_at"] == first_start              # a class begins once

    record = {"round_id": "q1-c1", "number": 1, "kind": "mcq", "prompt": "Pick", "options": ["a", "b"], "correct_index": 1,
              "people": 1, "answered": 1, "correct": 0, "counts": [1, 0], "answers": [{"identity": seat, "choice": 0}]}
    store.save_round(cid, record)
    store.save_round(cid, {**record, "correct": 1, "counts": [0, 1]})   # asked again after a restart: the later record stays
    assert db.execute(text("SELECT count(*) FROM tutor_class_round WHERE class_id = :c"), {"c": cid}).scalar() == 1
    store.set_minutes(cid, 3, 121.9)
    store.set_minutes(cid, 2, 90)                                    # never goes back
    assert (fresh(db, cid)["minutes_charged"], fresh(db, cid)["taught_seconds"]) == (3, 121)
    # the meter's seconds travel with the heartbeat and with handing the class back, from its own server only
    assert store.heartbeat(cid, "pod-a", 140.2) is True and store.heartbeat(cid, "pod-b", 900) is False
    assert fresh(db, cid)["taught_seconds"] == 140
    assert store.heartbeat(cid, "pod-a") is True and fresh(db, cid)["taught_seconds"] == 140      # asking is not counting
    store.release(cid, "pod-b", 900)                                 # not its class to hand back
    assert (fresh(db, cid)["claimed_by"], fresh(db, cid)["taught_seconds"]) == ("pod-a", 140)
    store.release(cid, "pod-a", 177.6)
    assert (fresh(db, cid)["claimed_by"], fresh(db, cid)["taught_seconds"]) == (None, 177)
    assert store.claim(cid, "pod-a", 45)

    summary = {"class_id": cid, "reason": "completed", "questions": 1, "podium": [{"rank": 1, "name": "Amit", "points": 900}],
               "learners": [{"identity": seat, "name": "Amit", "points": 900, "rank": 1, "of": 1, "correct": 1, "answered": 1},
                            {"identity": "u_ffffffffffffffff", "name": "Ghost", "points": 0, "rank": 2}]}
    store.save_final(cid, "pod-b", summary)                          # not its class: nothing is written
    assert fresh(db, cid)["status"] == store.LIVE
    store.save_final(cid, "pod-a", summary)
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["claimed_by"], got["checkpoint"]) == (store.ENDED, "completed", None, None)
    assert got["ended_at"] is not None and "learners" not in got["summary"] and got["summary"]["questions"] == 1
    mine = store.my_result(db, cid, "amit")
    assert mine == {"name": "Amit", "identity": seat, "result": {"points": 900, "rank": 1, "of": 1, "correct": 1, "answered": 1}}
    theirs = store.my_result(db, cid, "t1")
    assert (theirs["name"], theirs["result"]) == ("Teacher", None) and store.my_result(db, cid, "x") is None
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": began})   # nothing is saved after the end
    assert fresh(db, cid)["checkpoint"] is None

    report = store.staff_report(db, cid)
    assert [l["user_id"] for l in report["learners"]] == ["amit"] and [s["user_id"] for s in report["staff"]] == ["t1"]
    assert report["learners"][0]["result"]["rank"] == 1 and report["learners"][0]["joined_at"].endswith("Z")
    assert report["rounds"] == [{"round_id": "q1-c1", "number": 1, "kind": "mcq", "concept_id": None, "prompt": "Pick",
                                 "options": ["a", "b"], "correct_index": 1, "correct_text": None, "graded": None,
                                 "people": 1, "answered": 1, "correct": 1, "counts": [0, 1]}]
    assert staff_seat not in str(report) and seat not in str(report)   # seat ids never leave the server in a report


def test_a_class_that_never_began_can_be_given_again_one_that_began_or_was_ended_cannot(db):
    row, facts = make_class(db)
    cid = row["id"]
    assert not store.may_reopen(row)
    assert store.claim(cid, "pod-a", 45)
    store.save_final(cid, "pod-a", {"reason": "nobody_came", "learners": []})
    assert store.may_reopen(fresh(db, cid))
    again = runner.class_for_entry(db, facts)                        # the next person in gets the class made afresh
    db.commit()
    assert again["id"] == cid and again["status"] == store.WAITING and again["end_reason"] is None

    assert store.claim(cid, "pod-a", 45)
    store.save_final(cid, "pod-a", {"reason": "ended_by_staff", "learners": []})
    assert not store.may_reopen(fresh(db, cid))
    with pytest.raises(runner.CannotGive) as e:
        runner.class_for_entry(db, facts)
    assert e.value.reason == "ended"

    row2, facts2 = make_class(db)
    assert store.claim(row2["id"], "pod-a", 45)
    store.save_checkpoint(row2["id"], "pod-a", {"v": 1, "started_ms": int(time.time() * 1000)})
    store.save_final(row2["id"], "pod-a", {"reason": "empty", "learners": []})
    with pytest.raises(runner.CannotGive):
        runner.class_for_entry(db, facts2)

    row3, facts3 = make_class(db)
    assert store.claim(row3["id"], "pod-a", 45)
    store.end_unstartable(row3["id"], "pod-a", "room_down")
    got = fresh(db, row3["id"])
    assert (got["status"], got["end_reason"], got["claimed_by"]) == (store.ENDED, "room_down", None) and store.may_reopen(got)
    assert runner.class_for_entry(db, facts3)["status"] == store.WAITING


@pytest.mark.parametrize("ending", ["with its summary", "without one"])
def test_what_a_learner_in_trouble_wrote_stays_when_a_class_that_never_began_is_given_again(db, ending):
    for why in store.REOPENABLE:
        row, facts = make_class(db)
        cid = row["id"]
        board = DoubtBoard()
        board.add("s1", "Amit", "is there homework", now_ms=1)
        d = board.add("s1", "Amit Shah", "my uncle hits me", now_ms=2, reply=True)
        board.private(d, now_ms=3)
        d.alerted_ms = 4
        assert store.claim(cid, "pod-a", 45)
        store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": None, "doubts": board.dump()})
        if ending == "without one":
            store.end_unstartable(cid, "pod-a", why)
        else:
            store.save_final(cid, "pod-a", {"reason": why, "learners": [], "doubts": board.kept()})
        assert [m["text"] for m in store.private_messages(fresh(db, cid))] == ["my uncle hits me"], why
        again = runner.class_for_entry(db, facts)
        db.commit()
        assert again["id"] == cid and again["status"] == store.WAITING
        kept = store.private_messages(fresh(db, cid))
        assert [(m["text"], m["by_name"], m["alerted_ms"]) for m in kept] == [("my uncle hits me", "Amit Shah", 4)], why
        # The class that begins anew has it, for its assistants, and starts from the beginning.
        board = DoubtBoard.restore(fresh(db, cid)["checkpoint"]["doubts"])
        # They can still be written to, and nobody is told of it a second time.
        assert [(x.text, x.state, x.open, x.alerted_ms, x.reply, x.done_ms) for x in board.all()] == [("my uncle hits me", "care", True, 4, True, 3)]
        assert board.waiting() == [] and board.unsettled() == []       # and it is not looked at a second time
        assert fresh(db, cid)["checkpoint"].get("started_ms") is None and fresh(db, cid)["started_at"] is None


# ── the doors, and what a class is made with ─────────────────────────────────

def test_the_doors_open_ten_minutes_before_the_bell_and_close_at_the_end_of_the_slot(db):
    slide, plan_id = make_lesson(db)

    def entry(starts_in, length=timedelta(minutes=40), setup=True):
        ls, ss = make_session(db, starts_in=starts_in, length=length)
        if setup:
            store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=[slide], package_session_id=None,
                             language=None, options={}, user_id="s")
            db.commit()
        return store.schedule_facts(db, ss)

    early = entry(timedelta(minutes=30))
    with pytest.raises(runner.CannotGive) as e:
        runner.class_for_entry(db, early)
    assert e.value.reason == "not_open" and e.value.details["opens_at"] == early.starts_at - timedelta(minutes=10)
    assert store.class_by_schedule(db, early.schedule_id) is None

    soon = entry(timedelta(minutes=8))                              # the lobby: before the bell, doors open
    row = runner.class_for_entry(db, soon)
    db.commit()
    assert row["status"] == store.WAITING and row["starts_at"] == soon.starts_at and row["plan_ids"] == [plan_id]
    cfg = row["config"]
    assert (cfg["slide_ids"], cfg["teacher_name"], cfg["language"], cfg["course_language"], cfg["face"]) == \
        ([slide], "Asha", "en", "en", None)
    assert cfg["est_minutes"] >= 2 and cfg["max_minutes"] >= 45 and cfg["tts_provider"] == "sarvam"
    assert runner.class_for_entry(db, soon)["id"] == row["id"]      # the second person in: the same class

    over = entry(timedelta(minutes=-50))                            # the slot ended ten minutes ago, nobody ever came
    with pytest.raises(runner.CannotGive) as e:
        runner.class_for_entry(db, over)
    assert e.value.reason == "closed"

    bare = entry(timedelta(minutes=-1), setup=False)
    with pytest.raises(runner.CannotGive) as e:
        runner.class_for_entry(db, bare)
    assert e.value.reason == "no_lesson"


def test_a_class_on_after_its_slot_still_lets_people_in(db):
    row, facts = make_class(db, starts_in=timedelta(minutes=-5), length=timedelta(minutes=20))
    db.execute(text("UPDATE session_schedules SET start_time = start_time - interval '60 minutes', "
                    "last_entry_time = last_entry_time - interval '60 minutes' WHERE id = :s"), {"s": facts.schedule_id})
    db.commit()
    late = store.schedule_facts(db, facts.schedule_id)
    assert runner.db_now(db) > runner.doors(late)[1]
    assert runner.class_for_entry(db, late)["id"] == row["id"]


def test_a_class_is_not_made_when_the_institute_cannot_pay_for_it(db, monkeypatch):
    slide, _ = make_lesson(db)
    ls, ss = make_session(db)
    store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=[slide], package_session_id=None,
                     language=None, options={}, user_id="s")
    db.commit()
    asked = []

    def short(db_, institute_id, minutes):
        asked.append((institute_id, minutes))
        return {"ok": False, "minutes": minutes, "credits": 100.0, "balance": 12.0}
    monkeypatch.setattr(billing, "preflight", short)
    with pytest.raises(runner.CannotGive) as e:
        runner.class_for_entry(db, store.schedule_facts(db, ss))
    assert e.value.reason == "credits" and e.value.details == {"credits": 100.0, "balance": 12.0}
    assert asked and asked[0][0] == INSTITUTE and asked[0][1] >= 2
    assert store.class_by_schedule(db, ss) is None


def test_a_class_teaches_the_lesson_versions_it_was_made_with(db):
    first, plan_one = make_lesson(db, topics=1, concepts=2)
    second, plan_two = make_lesson(db, topics=2, concepts=1, language="hi")
    unprepared = new_id("slide")
    db.execute(text("INSERT INTO slide (id, title, source_type, status) VALUES (:s, 'Not ready', 'DOCUMENT', 'PUBLISHED')"),
               {"s": unprepared})
    db.commit()
    ls, _ = make_session(db)
    plan = runner.plan_class(db, institute_id=INSTITUTE, live_session_id=ls,
                             setup={"slide_ids": [first, unprepared, second], "language": "hi",
                                    "options": {"quiz_seconds": {"mcq": 5, "open": 999, "bad": 3}}})
    assert plan["plan_ids"] == [plan_one, plan_two] and plan["config"]["slide_ids"] == [first, second]
    assert [l["slide_id"] for l in plan["lessons"]] == [first, second] and plan["lessons"][0]["title"].startswith("Lesson")
    # the course language is the first lesson's; Hindi is its second language, so the class may be given in it
    assert (plan["language"], plan["config"]["course_language"], plan["languages"]) == ("hi", "en", ["en", "hi"])
    assert plan["config"]["quiz_seconds"] == {"mcq": 8, "open": 180}
    assert plan["minutes"] == plan["config"]["est_minutes"] >= 1

    lesson = lessons.load(db, [first, second], [plan_one, plan_two])
    assert lesson.plan_id.startswith("multi:") and len(lesson.topics) == 3 and lesson.total_concepts == 4
    assert lessons.load(db, [first, second], [plan_one, plan_two]).plan_id == lesson.plan_id      # the same on every server
    assert lessons.load(db, [first], [plan_one]).plan_id == plan_one

    # the lesson is prepared again: the class keeps the version it was made with ...
    _, newer = make_lesson(db, slide_id=first, version=2, topics=3, concepts=1)
    db.execute(text("UPDATE teaching_plan SET status = 'DELETED' WHERE id = :p"), {"p": plan_one})
    db.commit()
    kept = lessons.load(db, [first], [plan_one])
    assert kept.plan_id == plan_one and len(kept.topics) == 1
    # ... a new class gets the new one, and a version that is gone altogether falls back to the newest
    assert runner.plan_class(db, institute_id=INSTITUTE, live_session_id=ls, setup={"slide_ids": [first]})["plan_ids"] == [newer]
    assert lessons.load(db, [first], ["no-such-plan"]).plan_id == newer
    assert lessons.load(db, [unprepared], []) is None
    with pytest.raises(runner.CannotGive) as e:
        runner.plan_class(db, institute_id=INSTITUTE, live_session_id=ls, setup={"slide_ids": [unprepared]})
    assert e.value.reason == "no_lesson"

    quick = lessons.quick_minutes(db, [plan_two, newer, "nope"])
    assert set(quick) == {plan_two, newer} and all(m >= 1 for m in quick.values())
    assert lessons.slide_titles(db, [first, "nope"]) == {first: f"Lesson {first[-4:]}"}


# ── a class given by the runner ──────────────────────────────────────────────

SPEED = 200.0                       # class time runs this many times faster than the wall clock


class StandInRoom:
    """LiveKitClassRoom's place in the runner: the same constructor, the
    conductor's room on a fast clock, and learners the test seats in it."""
    made = []
    fail_open = 0

    def __init__(self, *, class_id, room_name, server, voice, who, face=None, on_room_lost=None, keep_seat=None,
                 bridge_factory=None):
        self.class_id, self.room_name, self.who, self.face = class_id, room_name, who, face
        self.on_room_lost, self.keep_seat = on_room_lost, keep_seat
        self.engine = None
        self.opened = self.closed = self.is_down = self.face_on = False
        self.events, self.private, self.said, self.present = [], [], [], set()
        self._t0, self._wall0 = time.monotonic(), time.time()
        StandInRoom.made.append(self)

    def attach(self, engine):
        self.engine = engine

    async def open(self):
        if StandInRoom.fail_open > 0:
            StandInRoom.fail_open -= 1
            raise RuntimeError("the class room could not be reached")
        self.opened = True

    async def close(self):
        self.closed = True

    def now_ms(self):
        return int((self._wall0 + (time.monotonic() - self._t0) * SPEED) * 1000)

    async def sleep(self, seconds):
        await asyncio.sleep(max(seconds, 0.0) / SPEED)

    async def broadcast(self, event):
        self.events.append(event)
        if event.get("type") == "quiz_open":                         # everyone here taps the first option
            for identity in sorted(self.present):
                asyncio.ensure_future(self.engine.on_message(
                    identity, {"type": "answer", "round_id": event["round_id"], "choice": 0}))

    async def send(self, identity, event):
        self.private.append((identity, event))

    async def speak(self, text_, *, lang):
        self.said.append(text_)
        await self.sleep(len(text_) / 14.0 + 0.5)

    async def hush(self):
        pass

    async def come_in(self, identity):
        seat = await self.who(identity)
        assert seat is not None, identity
        self.present.add(identity)
        await self.engine.on_join(identity, seat.name, staff=seat.staff)

    async def leave(self, identity):
        self.present.discard(identity)
        await self.engine.on_leave(identity)

    def types(self):
        return [e.get("type") for e in self.events]


@pytest.fixture
def given(monkeypatch):
    """The runner with a stand-in room, voice and model, a fast clock, and a
    record of every minute charged. Leaves no class running."""
    charged = []
    StandInRoom.made, StandInRoom.fail_open = [], 0
    monkeypatch.setenv("LIVEKIT_URL", "wss://rtc.example")
    monkeypatch.setenv("LIVEKIT_API_KEY", "key")
    monkeypatch.setenv("LIVEKIT_API_SECRET", "s" * 40)
    monkeypatch.setattr(runner.bridge_proc, "available", lambda: True)
    monkeypatch.setattr(runner, "LiveKitClassRoom", StandInRoom)
    monkeypatch.setattr(runner, "ClassVoice", lambda **kw: SimpleNamespace(stats={}))
    monkeypatch.setattr(runner, "ClassBrain", lambda **kw: None)
    monkeypatch.setattr(runner, "_clock", lambda: time.monotonic() * SPEED)
    monkeypatch.setattr(runner, "_nap", lambda seconds: asyncio.sleep(seconds / SPEED))
    monkeypatch.setattr(runner, "LOBBY_SECONDS", 2.0)
    monkeypatch.setattr(runner, "HANDOVER_SECONDS", 5.0)
    monkeypatch.setattr(runner, "RETRY_SECONDS", (0.05,) * 6)
    refuse = []                                                      # minute numbers the ledger will not take right now
    calls = []                                                       # every try, whatever came of it

    def charge_minute(**kw):
        calls.append((kw["class_id"], kw["minute_no"]))
        if kw["minute_no"] in refuse:
            return False
        if (kw["class_id"], kw["minute_no"]) not in [(c, m) for c, m, _ in charged]:     # a minute is on the books once
            charged.append((kw["class_id"], kw["minute_no"], kw.get("face", False)))
        return True
    monkeypatch.setattr(billing, "charge_minute", charge_minute)
    shut = []                                                        # rooms the room server was asked to shut

    async def delete_room(server, room):
        shut.append((server.url, room))
        return True
    monkeypatch.setattr(runner.room_admin, "delete_room", delete_room)
    monkeypatch.setattr(runner, "_stopping", False)
    runner._runs.clear()
    runner._failures.clear()
    runner._starting.clear()
    runner._room_shutters.clear()
    runner._alerts.clear()
    yield SimpleNamespace(charged=charged, refuse=refuse, calls=calls, rooms=StandInRoom.made, shut=shut)
    assert not runner._starting


async def until(check, timeout=20.0, what="it"):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        got = check()
        if got:
            return got
        await asyncio.sleep(0.01)
    raise AssertionError(f"timed out waiting for {what}")


async def settle():
    """Stop anything still running (a failed assertion must not leave a class behind)."""
    await runner.shutdown()
    runner._runs.clear()


def seat(db, class_id, user, name, staff=False):
    identity = store.seat_for(db, class_id=class_id, user_id=user, name=name, staff=staff)
    db.commit()
    return identity


@pytest.mark.asyncio
async def test_a_class_is_given_from_the_bell_to_the_goodbye_and_each_teaching_minute_is_charged_once(db, given):
    row, _ = make_class(db, slides=[make_lesson(db, topics=2, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit, bela = seat(db, cid, "amit", "Amit Shah"), seat(db, cid, "bela", "Bela Rao")
    try:
        assert await runner.ensure_running(cid) is True
        assert await runner.ensure_running(cid) is True and runner.running() == [cid]
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        assert fresh(db, cid)["claimed_by"] == runner.POD_ID
        assert given.charged == []                                   # nobody here yet: the lobby costs nothing
        await room.come_in(amit)
        await room.come_in(bela)
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["claimed_by"], got["checkpoint"]) == (store.ENDED, "completed", None, None)
    assert got["started_at"] is not None and got["summary"]["completed"] is True and got["summary"]["questions"] == 4
    assert room.closed and "ended" in room.types() and room.types().count("quiz_open") == 4
    # every minute once, in order, and the count the class row carries is the count that was charged
    minutes = [m for c, m, _ in given.charged if c == cid]
    assert minutes == list(range(1, len(minutes) + 1)) and len(minutes) >= 2
    assert got["minutes_charged"] == len(minutes)
    taught_seconds = (got["summary"]["ended_ms"] - got["summary"]["started_ms"]) / 1000.0
    assert len(minutes) <= int(taught_seconds // 60) + 1             # never more than the started minutes
    assert len(minutes) * 60 >= got["taught_seconds"] > (len(minutes) - 1) * 60      # and every started minute
    assert [m for c, m in given.calls if c == cid] == minutes       # each asked for once: nothing was tried twice
    assert store.my_result(db, cid, "amit")["result"]["answered"] == 4
    assert db.execute(text("SELECT count(*) FROM tutor_class_round WHERE class_id = :c"), {"c": cid}).scalar() == 4
    assert cid not in runner._failures


@pytest.mark.asyncio
async def test_a_server_that_stops_hands_its_class_over_and_another_carries_it_on(db, given, monkeypatch):
    row, _ = make_class(db, slides=[make_lesson(db, topics=3, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        first = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await first.come_in(amit)
        await until(lambda: first.types().count("quiz_reveal") >= 2, what="two questions")
        first_run = runner._runs[cid]
        await runner.shutdown()                                      # a deploy: this server goes away
        assert runner.running() == [] and first.closed
        got = fresh(db, cid)
        assert got["status"] == store.LIVE and got["claimed_by"] is None and got["checkpoint"]["started_ms"]
        assert {"type": "control", "handover": True} .items() <= next(
            e for e in reversed(first.events) if e.get("type") == "control").items()
        assert await runner.ensure_running(cid) is False             # a stopping server takes nothing new
        before = [m for c, m, _ in given.charged if c == cid]
        saved_cursor = got["checkpoint"]["cursor"]
        # the meter's seconds were handed back with the class, to the second: the next server carries on from them
        assert got["taught_seconds"] == int(first_run.taught) and first_run.taught > 60
        assert (len(before) - 1) * 60 <= got["taught_seconds"] <= len(before) * 60

        monkeypatch.setattr(runner, "POD_ID", "pod-b")               # another server
        monkeypatch.setattr(runner, "_stopping", False)
        assert cid in store.unowned(45, limit=500)
        assert await runner.ensure_running(cid)
        second = await until(lambda: len(given.rooms) > 1 and given.rooms[1].opened and given.rooms[1], what="the new room")
        assert fresh(db, cid)["claimed_by"] == "pod-b"
        await second.come_in(amit)
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"]) == (store.ENDED, "completed") and got["summary"]["completed"] is True
    # it carried on from the saved step: no question of an already finished step is asked twice
    asked_first = [e["round_id"] for e in first.events if e.get("type") == "quiz_reveal"]
    asked_second = [e["round_id"] for e in second.events if e.get("type") == "quiz_open"]
    done_before = saved_cursor[0] * 2 + min(saved_cursor[1], 2)
    assert len(asked_second) == 6 - done_before and not set(asked_first[:done_before]) & set(asked_second)
    assert min(e["seq"] for e in second.events) > max(e["seq"] for e in first.events)
    # the meter carried on too: no minute charged twice
    minutes = [m for c, m, _ in given.charged if c == cid]
    assert minutes == list(range(1, len(minutes) + 1)) and len(minutes) > len(before) >= 1
    assert got["minutes_charged"] == len(minutes)
    assert store.my_result(db, cid, "amit")["result"]["answered"] >= 5


class MeterClock:
    """Class time for the meter alone: every nap moves it on by exactly that long."""

    def __init__(self):
        self.now = 1000.0
        self.naps = 0

    def clock(self):
        return self.now

    async def nap(self, seconds):
        self.now += seconds
        self.naps += 1
        await asyncio.sleep(0)


async def meter(run, charged, taught, ticks, clock):
    """Run the meter of `run` for exactly `ticks` ticks, as its server would."""
    stop_at = clock.naps + ticks
    task = asyncio.ensure_future(run._bill(charged, taught))
    while clock.naps <= stop_at and not task.done():
        await asyncio.sleep(0)
    task.cancel()
    await asyncio.wait({task})
    assert task.cancelled(), task


def being_taught(class_id, **engine):
    run = runner.ClassRun(class_id)
    run._institute_id = INSTITUTE
    run.engine = SimpleNamespace(**{"ended": False, "phase": "teaching", "started_ms": 1, "audience": lambda: 3,
                                    "between_servers": False, "standing_still": False, **engine})
    run.room = SimpleNamespace(is_down=False, face_on=False)
    return run


@pytest.mark.asyncio
async def test_the_meter_is_carried_on_by_the_next_server_from_the_seconds_already_taught(db, given, monkeypatch):
    row, _ = make_class(db)
    cid = row["id"]
    clock = MeterClock()
    monkeypatch.setattr(runner, "_clock", clock.clock)
    monkeypatch.setattr(runner, "_nap", clock.nap)
    minutes = lambda: [m for c, m, _ in given.charged if c == cid]  # noqa: E731
    assert store.claim(cid, "pod-a", 45)

    # the first server teaches 176 seconds: three started minutes
    first = being_taught(cid)
    await meter(first, 0, 0.0, 88, clock)
    assert minutes() == [1, 2, 3] and first.taught == 176.0
    assert (fresh(db, cid)["minutes_charged"], fresh(db, cid)["taught_seconds"]) == (3, 122)   # saved with the third minute
    store.release(cid, "pod-a", first.taught)                        # it stops, and hands the class back
    got = fresh(db, cid)
    assert (got["claimed_by"], got["minutes_charged"], got["taught_seconds"]) == (None, 3, 176)

    # the second server takes it: "one moment" is on every screen, and that wait is not teaching
    second = being_taught(cid, between_servers=True)
    await meter(second, got["minutes_charged"], got["taught_seconds"], 6, clock)
    assert minutes() == [1, 2, 3] and second.taught == 176.0

    # she teaches again: minute four starts once three whole minutes have been taught, not a whole minute after the handover
    second.engine.between_servers = False
    await meter(second, second.minutes, second.taught, 1, clock)
    assert minutes() == [1, 2, 3] and second.taught == 178.0
    await meter(second, second.minutes, second.taught, 1, clock)
    assert minutes() == [1, 2, 3] and second.taught == 180.0         # exactly three minutes taught: three minutes charged
    await meter(second, second.minutes, second.taught, 1, clock)
    assert minutes() == [1, 2, 3, 4] and second.taught == 182.0
    assert (fresh(db, cid)["minutes_charged"], fresh(db, cid)["taught_seconds"]) == (4, 182)
    await meter(second, second.minutes, second.taught, 29, clock)
    assert minutes() == [1, 2, 3, 4] and second.taught == 240.0
    await meter(second, second.minutes, second.taught, 1, clock)
    assert minutes() == [1, 2, 3, 4, 5]                              # 242 seconds taught by two servers: five started minutes

    # nobody in the room, the room down, a pause, or the class lost to another server: not teaching, not counted
    for change in ("nobody", "room_down", "paused", "lost"):
        idle = being_taught(cid, **({"audience": lambda: 0} if change == "nobody" else {}),
                            **({"standing_still": True} if change == "paused" else {}))
        idle.room.is_down, idle.lost = change == "room_down", change == "lost"
        await meter(idle, 5, 242.0, 40, clock)
        assert minutes() == [1, 2, 3, 4, 5] and idle.taught == 242.0, change
    # ... and what a lost class still owes is the other server's to charge, not ours
    gone = being_taught(cid)
    gone.lost = True
    await meter(gone, 5, 400.0, 5, clock)
    assert minutes() == [1, 2, 3, 4, 5]


@pytest.mark.asyncio
async def test_the_meter_never_charges_a_minute_twice_or_runs_ahead_whatever_was_saved(db, given, monkeypatch):
    row, _ = make_class(db)
    cid = row["id"]
    clock = MeterClock()
    monkeypatch.setattr(runner, "_clock", clock.clock)
    monkeypatch.setattr(runner, "_nap", clock.nap)
    minutes = lambda: [m for c, m, _ in given.charged if c == cid]  # noqa: E731

    # the other server died before its seconds were saved: start inside the last minute charged (a little is given away)
    run = being_taught(cid)
    await meter(run, 3, 0.0, 30, clock)
    assert minutes() == [] and run.taught == 120.0 + 60.0
    await meter(run, 3, 0.0, 31, clock)
    assert minutes() == [4]

    # a minute was due when the other server stopped and was not charged: it is charged here, once, even
    # though nobody is being taught at that moment (it was taught, so it is owed)
    given.charged.clear()
    run = being_taught(cid, between_servers=True)
    await meter(run, 3, 181.0, 1, clock)
    assert minutes() == [4] and run.taught == 181.0
    # several were owed (the ledger could not be reached for a while): all of them, each once, in order
    given.charged.clear()
    run = being_taught(cid, between_servers=True)
    await meter(run, 3, 425.0, 2, clock)
    assert minutes() == [4, 5, 6, 7, 8] and run.taught == 425.0
    assert (fresh(db, cid)["minutes_charged"], fresh(db, cid)["taught_seconds"]) == (8, 425)
    # a saved figure that cannot be true is cut to the longest a class may run
    given.charged.clear()
    run = being_taught(cid, between_servers=True)
    await meter(run, runner.MAX_CLASS_MINUTES - 2, 10.0 ** 9, 2, clock)
    assert minutes() == [runner.MAX_CLASS_MINUTES - 1, runner.MAX_CLASS_MINUTES] and run.taught == runner.MAX_CLASS_MINUTES * 60.0

    # a server that hangs for a while does not charge for the time it was not looking
    given.charged.clear()
    run = being_taught(cid)
    real_nap = clock.nap

    async def long_nap(seconds):
        await real_nap(seconds)
        clock.now += 600.0                                           # ten minutes went by unseen
    monkeypatch.setattr(runner, "_nap", long_nap)
    await meter(run, 0, 0.0, 3, clock)
    assert minutes() == [1] and run.taught == 3 * 3 * runner.BILL_TICK_SECONDS


@pytest.mark.asyncio
async def test_a_server_that_steps_down_hands_back_the_seconds_it_taught(db, given):
    row, _ = make_class(db)
    cid = row["id"]
    assert store.claim(cid, runner.POD_ID, 45)
    run = runner.ClassRun(cid)
    run.taught = 177.4
    await run._clean_up("suspended")
    got = fresh(db, cid)
    assert (got["claimed_by"], got["taught_seconds"]) == (None, 177)

    # a class that could not be given from this server goes back with its seconds too
    assert store.claim(cid, runner.POD_ID, 45)
    run = runner.ClassRun(cid)
    run.taught = 190.0
    await run._clean_up("failed")
    got = fresh(db, cid)
    assert (got["claimed_by"], got["taught_seconds"]) == (None, 190)
    runner._failures.clear()

    # a server that lost the class to another writes nothing
    assert store.claim(cid, "pod-b", 45)
    run = runner.ClassRun(cid)
    run.taught, run.lost = 900.0, True
    await run._clean_up("suspended")
    got = fresh(db, cid)
    assert (got["claimed_by"], got["taught_seconds"]) == ("pod-b", 190)


@pytest.mark.asyncio
async def test_a_server_that_lost_its_class_to_another_steps_down_without_touching_it(db, given):
    row, _ = make_class(db, slides=[make_lesson(db, topics=3, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: "quiz_reveal" in room.types(), what="a question")
        assert await room.keep_seat() is True                        # still ours: the seat may be taken again
        set_class(db, cid, claimed_by="pod-other")                   # another server took the class
        assert await room.keep_seat() is False                       # put out of the seat: stay out
        await until(lambda: cid not in runner.running(), what="stepping down")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["claimed_by"]) == (store.LIVE, "pod-other")     # neither ended nor handed back
    assert room.closed and "ended" not in room.types()


@pytest.mark.asyncio
async def test_the_heartbeat_notices_a_lost_class_by_itself(db, given):
    row, _ = make_class(db, slides=[make_lesson(db, topics=3, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: fresh(db, cid)["status"] == store.LIVE, what="the class to begin")
        set_class(db, cid, claimed_by="pod-other")
        await until(lambda: cid not in runner.running(), what="stepping down")
    finally:
        await settle()
    assert fresh(db, cid)["claimed_by"] == "pod-other" and fresh(db, cid)["status"] == store.LIVE


@pytest.mark.asyncio
async def test_a_room_that_cannot_be_reached_is_tried_again_and_the_class_closed_after_enough_tries(db, given):
    row, facts = make_class(db)
    cid = row["id"]
    StandInRoom.fail_open = 2
    try:
        assert await runner.ensure_running(cid)
        await until(lambda: cid not in runner.running(), what="the first failure")
        got = fresh(db, cid)
        assert (got["status"], got["claimed_by"]) == (store.WAITING, None) and runner._failures[cid][0] == 1
        assert await runner.ensure_running(cid) is False             # not at once
        await asyncio.sleep(0.06)
        assert await runner.ensure_running(cid)
        await until(lambda: cid not in runner.running(), what="the second failure")
        await asyncio.sleep(0.06)
        assert await runner.ensure_running(cid)                      # third time lucky
        room = await until(lambda: len(given.rooms) == 3 and given.rooms[2].opened and given.rooms[2], what="the room")
        await runner.shutdown()
        assert room.closed and cid not in runner._failures and fresh(db, cid)["claimed_by"] is None

        runner._stopping = False
        StandInRoom.fail_open = 99
        for _ in range(runner.MAX_FAILURES):
            await until(lambda: cid not in runner.running(), what="a failure")
            await asyncio.sleep(0.06)
            await runner.ensure_running(cid)
        await until(lambda: fresh(db, cid)["status"] == store.ENDED, what="the class to be closed")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["end_reason"], got["claimed_by"], got["started_at"]) == ("error", None, None)
    StandInRoom.fail_open = 0
    assert runner.class_for_entry(db, facts)["status"] == store.WAITING          # and may be given once the room is back


@pytest.mark.asyncio
async def test_a_server_gives_only_so_many_classes_and_none_whose_lesson_is_gone(db, given, monkeypatch):
    monkeypatch.setenv("CLASSROOM_MAX_CLASSES", "1")
    one, _ = make_class(db)
    two, _ = make_class(db)
    slide, plan_id = make_lesson(db)
    gone, gone_facts = make_class(db, slides=[slide])
    try:
        assert await runner.ensure_running(one["id"]) is True
        assert await runner.ensure_running(two["id"]) is False       # full: another server's to take
        assert fresh(db, two["id"])["claimed_by"] is None
        await runner.shutdown()
        runner._stopping = False

        db.execute(text("DELETE FROM teaching_concept WHERE plan_id = :p"), {"p": plan_id})
        db.execute(text("UPDATE teaching_plan SET status = 'DELETED' WHERE id = :p"), {"p": plan_id})
        db.commit()
        assert await runner.ensure_running(gone["id"]) is True
        await until(lambda: gone["id"] not in runner.running(), what="the class to be closed")
    finally:
        await settle()
    got = fresh(db, gone["id"])
    assert (got["status"], got["end_reason"], got["claimed_by"]) == (store.ENDED, "no_lesson", None)
    with pytest.raises(runner.CannotGive) as e:                      # and it is not made again without a lesson
        runner.class_for_entry(db, gone_facts)
    assert e.value.reason == "no_lesson"


@pytest.mark.asyncio
async def test_an_empty_room_is_not_charged_and_the_class_ends_when_nobody_comes(db, given, monkeypatch):
    monkeypatch.setattr(runner, "class_config", lambda row, _orig=runner.class_config: _with(
        _orig(row), wait_for_people_seconds=20.0, empty_end_seconds=20.0))
    row, facts = make_class(db)
    cid = row["id"]
    try:
        assert await runner.ensure_running(cid)
        await until(lambda: cid not in runner.running(), what="giving up on an empty class")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["started_at"], got["minutes_charged"]) == (store.ENDED, "nobody_came", None, 0)
    assert given.charged == [] and store.may_reopen(got)


def _with(cfg, **changes):
    for k, v in changes.items():
        setattr(cfg, k, v)
    return cfg


# ── the store: who may write the ending, and a class that follows its schedule ──

def test_the_ending_is_written_by_the_server_whose_save_is_still_the_latest(db):
    summary = {"reason": "completed", "questions": 0, "podium": [], "learners": []}
    began = int(time.time() * 1000)

    # pod-a told every screen the class was over while the database was away; pod-b took the class meanwhile
    # and has saved nothing of its own yet: the ending is the truth and wins
    row, _ = make_class(db)
    cid = row["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": began, "cursor": [0, 1]})
    assert fresh(db, cid)["checkpoint"]["saved_by"] == "pod-a"
    set_class(db, cid, claimed_by="pod-b")
    store.save_final(cid, "pod-c", summary)                          # a third server: never its class, never its save
    assert fresh(db, cid)["status"] == store.LIVE
    store.save_final(cid, "pod-a", summary)
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["claimed_by"], got["checkpoint"]) == (store.ENDED, "completed", None, None)
    assert store.heartbeat(cid, "pod-b") is False                    # pod-b finds the class over at its next look

    # ... but once pod-b has carried the class on (a save of its own), pod-a's ending is too late: pod-b writes it
    row, _ = make_class(db)
    cid = row["id"]
    assert store.claim(cid, "pod-a", 45)
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": began, "cursor": [0, 1]})
    set_class(db, cid, claimed_by="pod-b")
    store.save_checkpoint(cid, "pod-b", {"v": 1, "started_ms": began, "cursor": [0, 2]})
    store.save_final(cid, "pod-a", summary)
    got = fresh(db, cid)
    assert (got["status"], got["checkpoint"]["cursor"], got["checkpoint"]["saved_by"]) == (store.LIVE, [0, 2], "pod-b")
    store.save_final(cid, "pod-b", {**summary, "reason": "time_limit"})
    assert fresh(db, cid)["end_reason"] == "time_limit"

    # a class nobody ever saved belongs to whoever has it, and to nobody else
    row, _ = make_class(db)
    cid = row["id"]
    assert store.claim(cid, "pod-b", 45)
    store.save_final(cid, "pod-a", summary)
    assert fresh(db, cid)["status"] == store.WAITING
    store.save_final(cid, "pod-b", {**summary, "reason": "nobody_came"})
    assert fresh(db, cid)["end_reason"] == "nobody_came"


def test_a_class_that_has_not_begun_follows_its_schedule_and_one_that_has_does_not(db):
    slide, plan_id = make_lesson(db)
    other_slide, other_plan = make_lesson(db, topics=1, concepts=1)
    row, facts = make_class(db, slides=[slide], starts_in=timedelta(minutes=5))
    cid = row["id"]
    assert store.claim(cid, "pod-a", 45)

    # what the server giving the class sees when it looks: the occurrence, when its lesson was saved, the time
    seen, setup_at, now = store.watch(facts.schedule_id, facts.live_session_id)
    assert seen.starts_at == facts.starts_at and not seen.cancelled and setup_at == row["config"]["setup_at"]
    assert abs((now - runner.db_now(db)).total_seconds()) < 5
    assert store.watch("no-such-occurrence", facts.live_session_id)[0] is None
    assert store.watch(facts.schedule_id, "no-such-session")[1] is None

    # moved: the bell moves, for the server that has the class only
    later = facts.starts_at + timedelta(minutes=3)
    assert store.set_starts_at(cid, "pod-b", later) is False and fresh(db, cid)["starts_at"] == facts.starts_at
    assert store.set_starts_at(cid, "pod-a", later) is True and fresh(db, cid)["starts_at"] == later

    # another lesson: planned again, for the server that has the class only
    plan = runner.plan_class(db, institute_id=INSTITUTE, live_session_id=facts.live_session_id,
                             setup={"slide_ids": [other_slide], "updated_at": "2027-01-01T00:00:00"})
    assert plan["config"]["setup_at"] == "2027-01-01T00:00:00"
    kw = dict(language=plan["language"], plan_ids=plan["plan_ids"], config=plan["config"])
    assert store.replan_waiting(db, cid, "pod-b", **kw) is False
    db.commit()
    assert fresh(db, cid)["plan_ids"] == [plan_id]
    assert store.replan_waiting(db, cid, "pod-a", **kw) is True
    db.commit()
    got = fresh(db, cid)
    assert (got["plan_ids"], got["config"]["slide_ids"], got["status"]) == ([other_plan], [other_slide], store.WAITING)

    # once the class has begun neither its bell nor its lesson changes
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000), "cursor": [0, 0]})
    assert store.set_starts_at(cid, "pod-a", facts.starts_at) is False
    first = runner.plan_class(db, institute_id=INSTITUTE, live_session_id=facts.live_session_id, setup={"slide_ids": [slide]})
    assert store.replan_waiting(db, cid, "pod-a", language="en", plan_ids=first["plan_ids"], config=first["config"]) is False
    db.commit()
    got = fresh(db, cid)
    assert (got["starts_at"], got["plan_ids"], got["status"]) == (later, [other_plan], store.LIVE)


def test_an_occurrence_or_a_whole_class_that_is_called_off_counts_as_cancelled(db):
    for column, table, key in (("status", "session_schedules", 1), ("status", "live_session", 0)):
        for word in ("CANCELLED", "DELETED", "cancelled"):
            ids = make_session(db)
            assert not store.schedule_facts(db, ids[1]).cancelled
            db.execute(text(f"UPDATE {table} SET {column} = :w WHERE id = :id"), {"w": word, "id": ids[key]})
            db.commit()
            assert store.schedule_facts(db, ids[1]).cancelled, (table, word)


# ── the runner: owed minutes ─────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_minute_the_ledger_will_not_take_stays_owed_and_is_charged_when_it_can_be(db, given):
    row, _ = make_class(db, slides=[make_lesson(db, topics=4, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    minutes = lambda: [m for c, m, _ in given.charged if c == cid]  # noqa: E731
    given.refuse.append(2)                                           # the ledger will not take the second minute
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        run = runner._runs[cid]
        await until(lambda: run.taught > 200, what="the fourth minute of teaching")
        # the class goes on; nothing is counted as charged that is not, and no later minute jumps the queue
        assert minutes() == [1] and run.minutes == 1 and fresh(db, cid)["minutes_charged"] == 1
        tries = [m for c, m in given.calls if c == cid].count(2)
        assert 2 <= tries <= 30                                      # tried again and again, but not at every tick
        assert "ended" not in room.types()
        given.refuse.clear()                                         # the ledger is back
        await until(lambda: len(minutes()) >= 4, what="the owed minutes")
        assert minutes()[:4] == [1, 2, 3, 4]
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert got["status"] == store.ENDED and got["minutes_charged"] == len(minutes()) == math.ceil(got["taught_seconds"] / 60)
    assert minutes() == list(range(1, len(minutes()) + 1))
    assert cid not in [r["id"] for r in store.owed(500)]


@pytest.mark.asyncio
async def test_minutes_still_owed_when_a_class_ends_stay_on_its_row_and_are_charged_afterwards(db, given):
    row, _ = make_class(db, slides=[make_lesson(db, topics=2, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    minutes = lambda: [m for c, m, _ in given.charged if c == cid]  # noqa: E731
    given.refuse.extend(range(2, 400))                               # the ledger goes away after the first minute
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["minutes_charged"]) == (store.ENDED, "completed", 1)
    assert minutes() == [1] and got["taught_seconds"] > 60
    due = math.ceil(got["taught_seconds"] / 60)
    assert cid in [r["id"] for r in store.owed(500)]
    assert runner.settle_owed(500) == 0 and fresh(db, cid)["minutes_charged"] == 1     # still away: still owed
    given.refuse.clear()
    assert runner.settle_owed(500) >= due - 1
    assert minutes() == list(range(1, due + 1)) and fresh(db, cid)["minutes_charged"] == due
    assert cid not in [r["id"] for r in store.owed(500)]
    before = list(given.calls)
    assert runner.settle_owed(500) == 0 and [c for c in given.calls[len(before):] if c[0] == cid] == []


# ── the runner: a class follows its schedule ─────────────────────────────────

def _teaching_began(room):
    return [e for e in room.events if e.get("type") == "phase" and e.get("phase") == "teaching"]


def _ended(room):
    return [e for e in room.events if e.get("type") == "ended"]


@pytest.mark.asyncio
@pytest.mark.parametrize("seen_by", ["the heartbeat", "the last look before the bell"])
async def test_a_class_called_off_while_people_wait_is_not_given(db, given, monkeypatch, seen_by):
    if seen_by != "the heartbeat":
        monkeypatch.setattr(runner, "HEARTBEAT_SECONDS", 10.0 ** 6)  # only the look at the bell can catch it
    row, facts = make_class(db, starts_in=timedelta(minutes=3))
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        db.execute(text("UPDATE session_schedules SET status = 'CANCELLED' WHERE id = :s"), {"s": facts.schedule_id})
        db.commit()
        await until(lambda: cid not in runner.running(), what="the class to close")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["started_at"], got["minutes_charged"]) == (store.ENDED, "cancelled", None, 0)
    assert [e["reason"] for e in _ended(room)] == ["cancelled"]      # every screen is told why
    assert room.said == [] and not _teaching_began(room) and given.calls == []     # not a word taught, nothing charged
    # on again: the next person in gets the class made afresh
    assert store.may_reopen(got)
    db.execute(text("UPDATE session_schedules SET status = 'LIVE' WHERE id = :s"), {"s": facts.schedule_id})
    db.commit()
    again = runner.class_for_entry(db, store.schedule_facts(db, facts.schedule_id))
    assert (again["id"], again["status"], again["end_reason"]) == (cid, store.WAITING, None)


@pytest.mark.asyncio
@pytest.mark.parametrize("how", ["the whole class deleted", "the occurrence gone", "no longer an AI class"])
async def test_a_class_called_off_while_it_is_given_ends_and_is_charged_for_what_was_taught(db, given, how):
    row, facts = make_class(db, slides=[make_lesson(db, topics=4, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: "quiz_reveal" in room.types(), what="a question")
        if how == "the whole class deleted":
            db.execute(text("UPDATE live_session SET status = 'DELETED' WHERE id = :l"), {"l": facts.live_session_id})
        elif how == "the occurrence gone":
            db.execute(text("DELETE FROM session_schedules WHERE id = :s"), {"s": facts.schedule_id})
        else:
            db.execute(text("UPDATE live_session SET link_type = 'zoom' WHERE id = :l"), {"l": facts.live_session_id})
        db.commit()
        await until(lambda: cid not in runner.running(), what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"]) == (store.ENDED, "cancelled") and got["started_at"] is not None
    assert [e["reason"] for e in _ended(room)] == ["cancelled"] and room.types().count("quiz_open") < 8
    assert not store.may_reopen(got)                                 # it began: it is never given a second time
    minutes = [m for c, m, _ in given.charged if c == cid]
    assert minutes == list(range(1, len(minutes) + 1)) and len(minutes) >= 1
    assert got["minutes_charged"] == len(minutes) == math.ceil(got["taught_seconds"] / 60)


@pytest.mark.asyncio
async def test_a_class_moved_a_little_while_people_wait_rings_on_its_new_bell(db, given):
    row, facts = make_class(db, slides=[make_lesson(db, topics=1, concepts=1)[0]], starts_in=timedelta(minutes=3))
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        db.execute(text("UPDATE session_schedules SET start_time = start_time + interval '5 minutes', "
                        "last_entry_time = last_entry_time + interval '5 minutes' WHERE id = :s"), {"s": facts.schedule_id})
        db.commit()
        moved = store.schedule_facts(db, facts.schedule_id)
        assert moved.starts_at == facts.starts_at + timedelta(minutes=5)
        await until(lambda: fresh(db, cid)["starts_at"] == moved.starts_at, what="the bell to move")
        assert not _teaching_began(room)
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"]) == (store.ENDED, "completed") and len(given.rooms) == 1
    # every countdown was moved, and she began on the new bell, not the old one
    assert [e for e in room.events if e.get("type") == "phase" and e.get("phase") == "lobby"][-1]["starts_at_ms"] \
        == runner.ms(moved.starts_at)
    assert _teaching_began(room)[0]["t"] >= runner.ms(moved.starts_at) > runner.ms(facts.starts_at)


@pytest.mark.asyncio
async def test_a_class_moved_to_another_time_closes_and_is_made_afresh_at_that_time(db, given):
    row, facts = make_class(db, starts_in=timedelta(minutes=3))
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        db.execute(text("UPDATE session_schedules SET meeting_date = meeting_date + 1 WHERE id = :s"), {"s": facts.schedule_id})
        db.commit()
        await until(lambda: cid not in runner.running(), what="the class to close")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["started_at"]) == (store.ENDED, "rescheduled", None)
    assert [e["reason"] for e in _ended(room)] == ["rescheduled"] and room.said == [] and given.calls == []
    tomorrow = store.schedule_facts(db, facts.schedule_id)
    with pytest.raises(runner.CannotGive) as e:                      # its doors are shut until the new time
        runner.class_for_entry(db, tomorrow)
    assert e.value.reason == "not_open" and e.value.details["opens_at"] == tomorrow.starts_at - timedelta(minutes=10)
    # ... and at the new time the first person in gets the class, on the new bell
    db.execute(text("UPDATE session_schedules SET meeting_date = meeting_date - 1, "
                    "start_time = start_time - interval '2 minutes' WHERE id = :s"), {"s": facts.schedule_id})
    db.commit()
    now_facts = store.schedule_facts(db, facts.schedule_id)
    again = runner.class_for_entry(db, now_facts)
    db.commit()
    assert (again["id"], again["status"], again["starts_at"]) == (cid, store.WAITING, now_facts.starts_at)
    assert now_facts.starts_at != facts.starts_at


def make_hosted(db, *, starts_in, lead="person"):
    """The same for a class in a Vacademy Meet meeting."""
    ls, ss = make_session(db, starts_in=starts_in, link_type="BBB_MEETING")
    store.save_setup(db, live_session_id=ls, institute_id=INSTITUTE, slide_ids=[make_lesson(db, topics=2, concepts=2)[0]],
                     package_session_id=None, language=None, options={"host": "bbb", "lead": lead}, user_id="staff-1")
    db.commit()
    facts = store.schedule_facts(db, ss)
    row = runner.class_for_entry(db, facts)
    db.commit()
    return row, facts


async def _begun_in_a_meeting(db, given, row):
    host = store.seat_for(db, class_id=row["id"], user_id="host-9", name="Asha Rao", staff=True, assistant=True)
    db.commit()
    amit = seat(db, row["id"], "amit", "Amit Shah")
    assert await runner.ensure_running(row["id"])
    room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
    await room.come_in(host)
    await room.come_in(amit)
    await until(lambda: room.engine.started_ms is not None, what="the class to begin")
    return room


@pytest.mark.asyncio
async def test_a_class_in_a_meeting_that_is_on_takes_a_small_move_into_its_length_and_is_not_ended_by_a_big_one(db, given):
    row, facts = make_hosted(db, starts_in=timedelta(minutes=20))

    def move(by):
        db.execute(text("UPDATE session_schedules SET meeting_date = CAST(meeting_date + start_time + CAST(:b AS interval) AS date), "
                        "start_time = CAST(start_time + CAST(:b AS interval) AS time), "
                        "last_entry_time = CAST(last_entry_time + CAST(:b AS interval) AS time) WHERE id = :s"),
                   {"b": by, "s": facts.schedule_id})
        db.commit()
        return runner.ms(store.schedule_facts(db, facts.schedule_id).starts_at)
    try:
        room = await _begun_in_a_meeting(db, given, row)             # twenty minutes early: they are both there
        engine = room.engine
        assert engine.cfg.starts_at_ms == runner.ms(facts.starts_at)
        moved = move(timedelta(minutes=10))
        await until(lambda: engine.cfg.starts_at_ms == moved, what="the class to have its length from the new bell")
        assert engine.cfg.doors_close_ms > moved
        move(timedelta(days=2))
        await asyncio.sleep(0.4)                                     # several looks at the schedule
        assert engine.cfg.starts_at_ms == moved and not _ended(room) and runner.running() == [row["id"]]
        assert room.said == [] and [c for c in given.calls if c[0] == row["id"]] == []        # a person teaches: free
        await engine.end("ended_by_leader")
        await until(lambda: row["id"] not in runner.running(), what="the class to end")
    finally:
        await settle()
    # ... and the day it was put off to has a class of its own
    later = store.schedule_facts(db, facts.schedule_id)
    assert runner.still_to_come(later, fresh(db, row["id"])) is True
    with pytest.raises(runner.CannotGive) as e:
        runner.class_for_entry(db, later)
    assert e.value.reason == "not_open"


@pytest.mark.asyncio
async def test_names_are_hidden_from_when_somebody_comes_with_a_pass_that_says_so(db, given):
    row, _facts = make_hosted(db, starts_in=timedelta(minutes=-1))
    try:
        room = await _begun_in_a_meeting(db, given, row)
        assert not room.engine.names_hidden
        store.hide_names(db, row["id"], from_class=True, from_staff=False)       # what coming in with it writes down
        bela = seat(db, row["id"], "bela", "Bela Rao")
        await room.come_in(bela)
        first = next(e for who, e in room.private if who == bela and e["type"] == "snapshot")
        assert room.engine.cfg.hide_from_class and not room.engine.cfg.hide_from_staff
        assert first["you"]["name"] == "Learner 2" and "Amit" not in json.dumps(first)
    finally:
        await settle()


@pytest.mark.asyncio
async def test_a_lesson_changed_before_the_bell_is_the_lesson_that_is_given(db, given):
    first_slide, first_plan = make_lesson(db, topics=2, concepts=2)
    new_slide, new_plan = make_lesson(db, topics=1, concepts=1)
    row, facts = make_class(db, slides=[first_slide], starts_in=timedelta(minutes=4))
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")

    def save(slides):
        store.save_setup(db, live_session_id=facts.live_session_id, institute_id=INSTITUTE, slide_ids=slides,
                         package_session_id=None, language=None, options={}, user_id="staff-1")
        db.commit()
    try:
        assert await runner.ensure_running(cid)
        first = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await first.come_in(amit)
        save([first_slide])                                          # saved again with nothing changed
        await asyncio.sleep(0.3)                                     # several looks at the schedule
        assert len(given.rooms) == 1 and not first.closed and cid in runner.running()
        assert fresh(db, cid)["plan_ids"] == [first_plan]

        save([new_slide])                                            # a different lesson
        second = await until(lambda: len(given.rooms) > 1 and given.rooms[1].opened and given.rooms[1],
                             what="the class to begin afresh")
        assert first.closed and not _ended(first) and first.said == []
        assert [e for e in first.events if e.get("type") == "control"][-1]["handover"] is True     # "one moment" meanwhile
        got = fresh(db, cid)
        assert (got["plan_ids"], got["status"], got["started_at"], got["claimed_by"]) == \
            ([new_plan], store.WAITING, None, runner.POD_ID)
        await second.come_in(amit)
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["plan_ids"]) == (store.ENDED, "completed", [new_plan])
    assert got["config"]["slide_ids"] == [new_slide] and len(given.rooms) == 2
    assert got["config"]["setup_at"] == store.get_setup(db, facts.live_session_id)["updated_at"]
    assert (first.types().count("quiz_open"), second.types().count("quiz_open")) == (0, 1)
    assert min(e["seq"] for e in second.events) > max(e["seq"] for e in first.events)   # no screen takes it for old news
    assert store.my_result(db, cid, "amit")["result"]["answered"] == 1


@pytest.mark.asyncio
@pytest.mark.parametrize("why", ["no_lesson", "credits"])
async def test_a_lesson_changed_to_one_that_cannot_be_given_closes_the_class_before_it_begins(db, given, monkeypatch, why):
    row, facts = make_class(db, starts_in=timedelta(minutes=4))
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        if why == "no_lesson":
            slide = new_id("slide")                                  # a slide nobody prepared a lesson for
            db.execute(text("INSERT INTO slide (id, title, source_type, status) VALUES (:s, 'Bare', 'DOCUMENT', 'PUBLISHED')"),
                       {"s": slide})
        else:
            slide = make_lesson(db)[0]
            monkeypatch.setattr(billing, "preflight", lambda db_, institute_id, minutes: {
                "ok": False, "minutes": minutes, "credits": 100.0, "balance": 1.0})
        store.save_setup(db, live_session_id=facts.live_session_id, institute_id=INSTITUTE, slide_ids=[slide],
                         package_session_id=None, language=None, options={}, user_id="staff-1")
        db.commit()
        await until(lambda: cid not in runner.running(), what="the class to close")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["started_at"]) == (store.ENDED, why, None)
    assert [e["reason"] for e in _ended(room)] == [why] and room.said == [] and len(given.rooms) == 1
    assert given.calls == [] and store.may_reopen(got)               # nothing charged; given again once it can be


@pytest.mark.asyncio
async def test_a_lesson_changed_after_the_class_began_is_not_swapped_in(db, given):
    first_slide, first_plan = make_lesson(db, topics=2, concepts=2, say_chars=280)
    row, facts = make_class(db, slides=[first_slide])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: "quiz_open" in room.types(), what="the first question")
        store.save_setup(db, live_session_id=facts.live_session_id, institute_id=INSTITUTE,
                         slide_ids=[make_lesson(db, topics=1, concepts=1)[0]], package_session_id=None, language=None,
                         options={}, user_id="staff-1")
        db.commit()
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["plan_ids"]) == (store.ENDED, "completed", [first_plan])
    assert len(given.rooms) == 1 and room.types().count("quiz_open") == 4


# ── the runner: an ending that cannot be stored ──────────────────────────────

@pytest.mark.asyncio
async def test_a_class_that_cannot_store_its_ending_keeps_its_claim_until_it_can(db, given, monkeypatch):
    row, _ = make_class(db, slides=[make_lesson(db, topics=1, concepts=1)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    real, away = store.save_final, {"on": True, "tries": 0}

    def save_final(class_id, me, summary):
        if away["on"]:
            away["tries"] += 1
            raise RuntimeError("the database is away")
        return real(class_id, me, summary)
    monkeypatch.setattr(store, "save_final", save_final)
    monkeypatch.setattr(engine_mod, "SAVE_FINAL_RETRY_SECONDS", (5.0,) * 2000)
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: _ended(room), timeout=40, what="the goodbye")
        await until(lambda: away["tries"] >= 3, what="tries to store the ending")
        got = fresh(db, cid)
        # every screen was told it is over, and it is not stored: the class is still this server's, and marked as ending
        assert (got["status"], got["claimed_by"]) == (store.LIVE, runner.POD_ID) and cid in runner.running()
        assert got["checkpoint"]["ending"]["reason"] == "completed"
        beat = got["heartbeat_at"]
        await until(lambda: fresh(db, cid)["heartbeat_at"] > beat, what="the next heartbeat")
        assert cid not in store.unowned(45, limit=500)               # so no other server takes it and teaches on
        charged = fresh(db, cid)["minutes_charged"]
        await asyncio.sleep(0.2)                                     # the goodbye and the wait are not teaching
        assert fresh(db, cid)["minutes_charged"] == charged
        away["on"] = False
        await until(lambda: cid not in runner.running(), what="the ending to be stored")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["claimed_by"], got["checkpoint"]) == (store.ENDED, "completed", None, None)
    assert store.my_result(db, cid, "amit")["result"]["answered"] == 1


@pytest.mark.asyncio
async def test_an_ending_two_servers_in_a_row_could_not_store_closes_the_class_and_charges_what_was_owed(db, given, monkeypatch):
    row, _ = make_class(db)
    cid = row["id"]
    assert store.claim(cid, "pod-a", 45)
    ending = {"class_id": cid, "reason": "completed", "questions": 1, "podium": [], "learners": []}
    store.save_checkpoint(cid, "pod-a", {"v": 1, "started_ms": int(time.time() * 1000), "cursor": [0, 1], "seq": 40,
                                         "ending": {"reason": "completed", "summary": ending}})
    store.release(cid, "pod-a", 100.0)                               # pod-a died with two minutes taught, none charged

    def save_final(class_id, me, summary):
        raise RuntimeError("the database is still away")
    monkeypatch.setattr(store, "save_final", save_final)
    monkeypatch.setattr(engine_mod, "SAVE_FINAL_RETRY_SECONDS", (1.0, 1.0))
    try:
        assert await runner.ensure_running(cid)
        await until(lambda: cid not in runner.running(), what="the class to be closed")
    finally:
        await settle()
    room = given.rooms[-1]
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["claimed_by"]) == (store.ENDED, "completed", None)
    assert room.said == [] and not room.types().count("quiz_open") and [e["reason"] for e in _ended(room)] == ["completed"]
    assert [m for c, m, _ in given.charged if c == cid] == [1, 2] and got["minutes_charged"] == 2


@pytest.mark.asyncio
async def test_a_server_carrying_a_class_on_checks_it_is_still_its_own_before_it_says_a_word(db, given, monkeypatch):
    row, _ = make_class(db, slides=[make_lesson(db, topics=3, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        first = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await first.come_in(amit)
        await until(lambda: "quiz_reveal" in first.types(), what="a question")
        await runner.shutdown()                                      # this server goes away

        monkeypatch.setattr(runner, "POD_ID", "pod-b")
        monkeypatch.setattr(runner, "_stopping", False)
        monkeypatch.setattr(runner, "HEARTBEAT_SECONDS", 10.0 ** 6)  # only the look before her first words can tell
        assert await runner.ensure_running(cid)
        second = await until(lambda: len(given.rooms) > 1 and given.rooms[1].opened and given.rooms[1], what="the new room")
        set_class(db, cid, claimed_by="pod-c")                       # a third server took the class meanwhile
        await second.come_in(amit)
        await until(lambda: cid not in runner.running(), what="stepping down")
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["claimed_by"]) == (store.LIVE, "pod-c")
    assert second.said == [] and not _ended(second) and second.closed     # not a word, and nothing ended


@pytest.mark.asyncio
async def test_what_is_owed_when_the_class_ends_is_tried_once_more_at_once(db, given, monkeypatch):
    monkeypatch.setattr(runner, "CHARGE_RETRY_SECONDS", 10.0 ** 6)   # after one refusal the meter would wait for ever
    row, _ = make_class(db, slides=[make_lesson(db, topics=2, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    minutes = lambda: [m for c, m, _ in given.charged if c == cid]  # noqa: E731
    given.refuse.append(2)
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: (cid, 2) in given.calls, what="the refused minute")
        given.refuse.clear()                                         # the ledger is back, but the meter is not asking
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    got = fresh(db, cid)
    due = math.ceil(got["taught_seconds"] / 60)
    assert due >= 2 and minutes() == list(range(1, due + 1)) and got["minutes_charged"] == due
    assert [m for c, m in given.calls if c == cid].count(2) == 2     # refused once in class, taken at the end


@pytest.mark.asyncio
async def test_the_last_reading_of_the_meter_counts_a_second_that_was_begun(db, given):
    row, _ = make_class(db)
    cid = row["id"]
    run = being_taught(cid)
    run.minutes, run.taught = 2, 120.4                               # a third minute had just begun when the class ended
    given.refuse.append(3)
    await run._settle()
    got = fresh(db, cid)
    assert (got["minutes_charged"], got["taught_seconds"]) == (2, 121)      # 121 > 2 x 60: found later as owed
    assert [m for c, m in given.calls if c == cid] == [3, 3, 3]      # three tries, then left for later
    given.refuse.clear()
    await run._settle()
    assert (fresh(db, cid)["minutes_charged"], run.minutes) == (3, 3)
    # a class another server has now is that server's to charge
    lost = being_taught(cid)
    lost.minutes, lost.taught, lost.lost = 3, 400.0, True
    await lost._settle()
    assert [m for c, m, _ in given.charged if c == cid] == [3]


@pytest.mark.asyncio
async def test_a_class_left_empty_waits_while_its_doors_are_open_and_ends_once_they_are_shut(db, given, monkeypatch):
    monkeypatch.setattr(runner, "class_config", lambda row, _orig=runner.class_config: _with(
        _orig(row), empty_end_seconds=20.0))
    row, facts = make_class(db, slides=[make_lesson(db, topics=3, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: "quiz_open" in room.types(), what="the first question")
        left_at = room.now_ms()
        await room.leave(amit)                                       # the only learner drops out for a while
        await until(lambda: room.now_ms() - left_at > 150_000, what="two and a half minutes of an empty room")
        # the doors are open for another half hour: the rest of the batch may still come, so the class waits
        assert cid in runner.running() and not _ended(room) and fresh(db, cid)["status"] == store.LIVE
        charged = len(given.charged)
        db.execute(text("UPDATE session_schedules SET last_entry_time = start_time + interval '1 second' WHERE id = :s"),
                   {"s": facts.schedule_id})                         # staff shut the doors
        db.commit()
        shut_at = room.now_ms()
        await until(lambda: cid not in runner.running(), timeout=3.0, what="the empty class to end")
        assert room.now_ms() - shut_at < 120_000                     # at the next look, not when the old doors would have shut
        assert len(given.charged) == charged                         # an empty room is never charged
    finally:
        await settle()
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"]) == (store.ENDED, "empty")


# ── after the class: its room is shut, and a pass does not outlast it ────────

@pytest.mark.asyncio
async def test_the_room_of_a_class_that_is_over_is_shut_a_little_later(db, given):
    row, _ = make_class(db)
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
        # not at once: the goodbye and the results are still on people's screens
        assert fresh(db, cid)["status"] == store.ENDED and given.shut == [] and len(runner._room_shutters) == 1
        await until(lambda: given.shut, timeout=5, what="the room to be shut")
        await until(lambda: not runner._room_shutters, timeout=2, what="the shutter to finish")
    finally:
        await settle()
    assert given.shut == [("wss://rtc.example", row["room_name"])]


@pytest.mark.asyncio
async def test_a_room_is_left_alone_when_its_class_goes_on_from_another_server_or_is_opened_again(db, given, monkeypatch):
    # stepping down in the middle of a class: another server carries it on in the same room
    row, _ = make_class(db, slides=[make_lesson(db, topics=3, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    amit = seat(db, cid, "amit", "Amit")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        await room.come_in(amit)
        await until(lambda: fresh(db, cid)["status"] == store.LIVE, what="the class to begin")
        await runner._runs[cid].hand_over()
        await until(lambda: cid not in runner.running(), what="stepping down")
        assert fresh(db, cid)["status"] == store.LIVE and not runner._room_shutters

        # a class nobody came to, asked for again while its doors are open: its room is in use once more
        monkeypatch.setattr(runner, "class_config", lambda row, _orig=runner.class_config: _with(
            _orig(row), wait_for_people_seconds=20.0, empty_end_seconds=20.0))
        empty, facts = make_class(db)
        assert await runner.ensure_running(empty["id"])
        await until(lambda: empty["id"] not in runner.running(), what="giving up on an empty class")
        assert fresh(db, empty["id"])["end_reason"] == "nobody_came" and len(runner._room_shutters) == 1
        again = runner.class_for_entry(db, facts)
        db.commit()
        assert again["status"] == store.WAITING
        await until(lambda: not runner._room_shutters, timeout=5, what="the look at the room")
        assert given.shut == []
    finally:
        await settle()


@pytest.mark.asyncio
async def test_only_a_class_that_ended_on_this_server_has_its_room_shut(db, given, monkeypatch):
    row, _ = make_class(db)
    cid = row["id"]
    cases = (("ended", False, False, 1), ("ended", True, False, 0), ("ended", False, True, 0),
             ("suspended", False, False, 0), ("failed", False, False, 0), ("gone", False, False, 0))
    for outcome, lost, stopping, shutters in cases:
        assert store.claim(cid, runner.POD_ID, 45)
        monkeypatch.setattr(runner, "_stopping", stopping)
        run = runner.ClassRun(cid)
        run._room_name, run.lost = row["room_name"], lost
        await run._clean_up(outcome)
        assert len(runner._room_shutters) == shutters, (outcome, lost, stopping)
        for task in list(runner._room_shutters):
            task.cancel()
        await asyncio.sleep(0)
        runner._room_shutters.clear()
        runner._failures.clear()
    # a server that is stopping leaves the rooms to close by themselves
    monkeypatch.setattr(runner, "_stopping", False)
    run = runner.ClassRun(cid)
    run._room_name = row["room_name"]
    await run._clean_up("ended")
    (task,) = runner._room_shutters
    await runner.shutdown()
    await asyncio.sleep(0.01)
    assert task.cancelled() and given.shut == []


def test_no_sign_a_device_may_send_can_stop_a_class_from_being_saved(db):
    """Postgres takes neither a NUL nor half of an emoji in JSON."""
    row, _ = make_class(db)
    cid = row["id"]
    assert store.claim(cid, runner.POD_ID, 45)
    odd = ["a\x00b", "\\\x00", "\\u0000", "\x00\x00", "half \ud83d", "\ude00", "whole \U0001f600", "c:\\temp\\u0000"]
    store.save_checkpoint(cid, runner.POD_ID, {"v": 1, "started_ms": int(time.time() * 1000), "odd": odd, "by": {"k\x00": 1}})
    got = fresh(db, cid)
    assert got["status"] == store.LIVE
    assert (got["checkpoint"]["odd"], got["checkpoint"]["by"]) == (
        ["ab", "\\", "\\u0000", "", "half ", "", "whole \U0001f600", "c:\\temp\\u0000"], {"k": 1})


# ── a learner who may be in trouble ──────────────────────────────────────────

def _alerts(monkeypatch, answers):
    """The platform's alert to staff, stood in for: what each try was given, and whether it went through."""
    sent = []

    async def system_alert(institute_id, user_ids, title, body, **kw):
        sent.append({"institute": institute_id, "to": list(user_ids), "title": title, "body": body, **kw})
        got = answers.pop(0) if answers else True
        if isinstance(got, Exception):
            raise got
        return got
    monkeypatch.setattr(runner.staff_notify, "system_alert", system_alert)
    return sent


@pytest.mark.asyncio
async def test_staff_are_told_of_a_learner_who_may_need_help_wherever_they_are(db, given, monkeypatch):
    """From the learner's message to the alert, through the real engine: with no model to ask, words like these are
    for a person."""
    sent = _alerts(monkeypatch, [False, RuntimeError("down"), True])
    row, _ = make_class(db, slides=[make_lesson(db, topics=1, concepts=2, say_chars=280)[0]])
    cid = row["id"]
    config = {**row["config"], "assistants": ["asha", "ravi"], "answers": "auto"}
    db.execute(text("UPDATE tutor_class SET title = 'Forces', config_json = CAST(:c AS jsonb) WHERE id = :i"),
               {"c": json.dumps(config), "i": cid})
    amit = seat(db, cid, "amit", "Amit Shah")
    try:
        assert await runner.ensure_running(cid)
        room = await until(lambda: given.rooms and given.rooms[0].opened and given.rooms[0], what="the room")
        assert room.engine.cfg.answers == "auto" and room.engine.cfg.recorded is (row["config"].get("record") is True)
        await room.come_in(amit)
        await room.engine.on_message(amit, {"type": "doubt", "text": "my father hits me every day", "reply": True})
        await until(lambda: len(sent) == 3 and not runner._alerts, what="the alert")
        await until(lambda: store.private_messages(fresh(db, cid)), what="the message in the class's report")
        assert fresh(db, cid)["status"] != store.ENDED
        await room.engine.on_message(amit, {"type": "doubt", "text": "i want to die", "reply": True})      # one alert for each learner
        await until(lambda: cid not in runner.running(), timeout=40, what="the class to end")
    finally:
        await settle()
    assert len(sent) == 3 and sent[0] == sent[1] == sent[2]                    # tried again until it went through
    told = sent[0]
    setup = store.get_setup(db, row["live_session_id"])
    assert told["to"] == ["asha", "ravi", setup["created_by_user_id"]] and told["institute"] == INSTITUTE
    assert told["title"] == "A learner may need help" and 'the class "Forces"' in told["body"]
    assert "Open the class or its report to read it. If you do not see it there, reload the page or update the app." in told["body"]
    # Not who it is, and not a word of what they wrote: this shows on locked phones.
    assert "amit" not in repr(told).lower() and "father" not in repr(told) and amit not in repr(told)
    assert (told["source"], told["source_id"], told["data"]) == (
        "LIVE_CLASS", cid, {"liveSessionId": row["live_session_id"], "scheduleId": row["schedule_id"]})
    assert told["must_arrive"] is True                                          # also where the school lets no admin send alerts
    kept = fresh(db, cid)["summary"]["doubts"]
    assert [(d["care"], d["held"], d["answered"], d["alerted_ms"] > 0) for d in kept] == [(True, True, False, True)] * 2


@pytest.mark.parametrize("words, alerted_ms, told", [("my father hits me every day", 0, 1), ("my father hits me every day", 7, 0),
                                                     ("what is a force", 0, 0)])
@pytest.mark.parametrize("looked", [True, False])
@pytest.mark.asyncio
async def test_a_class_that_closes_without_its_ending_still_tells_staff_of_a_learner_in_trouble(db, given, monkeypatch, words, alerted_ms, told, looked):
    """Its lesson is gone, or no server could give it: nobody else would tell them."""
    sent = _alerts(monkeypatch, [])
    row, _ = make_class(db)
    cid, board = row["id"], DoubtBoard()
    amit = seat(db, cid, "amit", "Amit Shah")
    d = board.add(amit, "Amit", words, now_ms=1, reply=True)
    if looked and d.worry:                                            # else the server went away before anybody could look at it
        board.private(d, now_ms=2)
    d.alerted_ms = alerted_ms
    assert store.claim(cid, runner.POD_ID, 45)
    store.save_checkpoint(cid, runner.POD_ID, {"v": 1, "started_ms": None, "doubts": board.dump()})
    await runner._close(cid, "no_lesson")
    await until(lambda: not runner._alerts, what="the alert")
    got = fresh(db, cid)
    assert (got["status"], got["end_reason"], got["summary"]) == (store.ENDED, "no_lesson", None)
    # (One that nobody had looked at and that was told of cannot be: it is told of again rather than not at all.)
    assert len(sent) == (told if looked or not d.worry or not alerted_ms else 0)
    assert [m["text"] for m in store.private_messages(got)] == ([words] if d.worry else [])
    assert [(q["text"], q["waiting"]) for q in store.questions(got)] == [(words, not d.worry)]
    # Closed already, by another server: that one has seen to it.
    await runner._close(cid, "error")
    assert fresh(db, cid)["end_reason"] == "no_lesson"


@pytest.mark.asyncio
async def test_a_class_whose_lesson_is_gone_is_closed_that_way(db, given, monkeypatch):
    sent = _alerts(monkeypatch, [])
    row, _ = make_class(db)
    cid, board = row["id"], DoubtBoard()
    board.add("s1", "Amit", "my father hits me", now_ms=1)
    assert store.claim(cid, "pod-gone", 45)
    store.save_checkpoint(cid, "pod-gone", {"v": 1, "started_ms": None, "doubts": board.dump()})
    store.release(cid, "pod-gone")
    monkeypatch.setattr(runner, "_load_lesson", lambda row: None)
    try:
        assert await runner.ensure_running(cid)
        await until(lambda: fresh(db, cid)["status"] == store.ENDED and sent, what="the class to be closed, and the alert")
    finally:
        await settle()
    assert len(sent) == 1 and fresh(db, cid)["end_reason"] == "no_lesson"


@pytest.mark.asyncio
async def test_an_alert_that_never_goes_through_is_given_up_and_one_under_way_is_waited_for(db, given, monkeypatch, caplog):
    sent = _alerts(monkeypatch, [False] * 4)
    row, _ = make_class(db)
    assert await runner._alert_staff(row) is False             # whoever asked for it knows, and asks again later
    assert len(sent) == len(runner.ALERT_WAIT_SECONDS) == 4 and "could not be told" in caplog.text
    # The server stops while one is on its way: it is let through.
    telling = runner._alert_staff_soon(row)
    await runner.shutdown()
    assert len(sent) == 5 and not runner._alerts and telling.result() is True


def test_a_pass_to_the_room_lasts_until_the_class_must_be_over_and_a_little_more():
    now = datetime(2026, 12, 25, 10, 0, 0)
    m = 60

    def a_class(*, cap, starts_in=0, began_ago=None):
        return {"id": "c", "title": "", "language": "en", "config": {"max_minutes": cap},
                "starts_at": now + timedelta(minutes=starts_in),
                "started_at": None if began_ago is None else now - timedelta(minutes=began_ago)}
    # being given: what is left of its cap, and ten minutes
    assert runner.pass_seconds(a_class(cap=80, began_ago=20), now) == (60 + 10) * m
    # nearly at its cap, or past it: never less than half an hour
    assert runner.pass_seconds(a_class(cap=45, began_ago=44), now) == 30 * m
    assert runner.pass_seconds(a_class(cap=45, began_ago=300), now) == 30 * m
    # not begun: it can still begin until its doors close (half an hour after the bell when nothing else is said)
    assert runner.pass_seconds(a_class(cap=45, starts_in=10), now) == (10 + 30 + 45 + 10) * m
    assert runner.pass_seconds(a_class(cap=45, starts_in=10), now, now + timedelta(minutes=70)) == (70 + 45 + 10) * m
    # doors already shut (people inside are waiting for the bell that has rung): it begins now or not at all
    assert runner.pass_seconds(a_class(cap=45, starts_in=-50), now, now - timedelta(minutes=10)) == (45 + 10) * m
    # the longest class fits under the four hours a pass may last at most, which is the ceiling
    assert runner.pass_seconds(a_class(cap=180, starts_in=10), now) == (10 + 30 + 180 + 10) * m
    assert runner.pass_seconds(a_class(cap=180, starts_in=10), now, now + timedelta(minutes=120)) == 4 * 60 * m
    assert runner.PASS_MAX_SECONDS == 4 * 60 * m
    # a class with no cap written down is taken to be the longest
    assert runner.pass_seconds({**a_class(cap=45, began_ago=0), "config": {}}, now) == (180 + 10) * m
