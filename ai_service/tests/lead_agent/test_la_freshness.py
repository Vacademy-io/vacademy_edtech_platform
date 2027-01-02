"""Approved leads age (P8).

An approved lead waits for delivery while the wallet is empty or the day's quota is used, and its signals
("hiring now", "admissions open") were judged on the day it was researched. A fresher lead now wins over a
slightly better-scored old one, and a lead researched more than STALE_APPROVED_DAYS ago is researched again
before it goes out. The first tests need no database.
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone

from sqlalchemy import text

from conftest import make_candidate, make_world
from app.services.lead_agent import store

NOW = datetime(2026, 12, 24, 10, 0, tzinfo=timezone.utc)


def _row(score, days_ago, *, stamped=True):
    when = NOW - timedelta(days=days_ago)
    return {"score": score, "score_json": {"researched_at": when.isoformat()} if stamped else {},
            "created_at": when.replace(tzinfo=None)}


def test_a_fresher_lead_beats_a_slightly_better_old_one():
    assert store.delivery_rank(_row(60, 0), NOW) == 60
    assert store.delivery_rank(_row(62, 15), NOW) == 57        # 5 points for 15 days
    assert store.delivery_rank(_row(60, 0), NOW) > store.delivery_rank(_row(62, 15), NOW)
    # capped: an old lead is ranked lower, never thrown away by the order alone
    assert store.delivery_rank(_row(90, 200), NOW) == 90 - store.FRESHNESS_MAX_POINTS


def test_research_time_falls_back_to_created_at():
    assert store.researched_at(_row(50, 4, stamped=False)) == NOW - timedelta(days=4)
    assert store.researched_at({"score_json": {"researched_at": "garbage"}, "created_at": None}) is None


def _approved(la_db, agent, domain, score, days_ago, **extra):
    cand = make_candidate(la_db, agent, domain, status="APPROVED", score=score, decision="AUTO",
                          score_json={"score": score, "researched_at":
                                      (datetime.now(timezone.utc) - timedelta(days=days_ago)).isoformat()},
                          **extra)
    return cand["id"]


def test_a_stale_lead_is_not_claimed_and_is_researched_again(la_db):
    agent = make_world(la_db)
    fresh = _approved(la_db, agent, "fresh.in", 55, 2)
    stale = _approved(la_db, agent, "stale.in", 90, store.STALE_APPROVED_DAYS + 5)
    with la_db() as db:
        picked = [c["id"] for c in store.claim_approved(db, agent["id"], 5)]
        db.commit()
    assert picked == [fresh]
    with la_db() as db:
        db.execute(text("INSERT INTO lead_fetch_task (institute_id, agent_id, candidate_id, org_id, url, page_type, "
                        "mode, status) SELECT institute_id, agent_id, id, org_id, 'https://stale.in/', 'home', "
                        "'AUTO', 'DONE' FROM lead_candidate WHERE id = :i"), {"i": stale})
        assert store.requeue_stale_approved(db, agent["id"], 5) == [stale]
        db.commit()
    with la_db() as db:
        row = db.execute(text("SELECT status, decision, delivery_note FROM lead_candidate WHERE id = :i"),
                         {"i": stale}).first()
        tasks = db.execute(text("SELECT COUNT(*) FROM lead_fetch_task WHERE candidate_id = :i"), {"i": stale}).scalar()
    assert row[0] == "DISCOVERED" and row[1] is None and "Researched again" in row[2]
    assert tasks == 0  # its pages are read again


def test_an_admin_pick_and_a_started_delivery_still_go_out(la_db):
    agent = make_world(la_db)
    picked_by_admin = _approved(la_db, agent, "a.in", 70, store.STALE_APPROVED_DAYS + 5)
    started = _approved(la_db, agent, "b.in", 70, store.STALE_APPROVED_DAYS + 5,
                        intake_attempted_at="now()")
    with la_db() as db:
        assert [c["id"] for c in store.claim_approved(db, agent["id"], 5, ids=[picked_by_admin])] == [picked_by_admin]
        assert [c["id"] for c in store.claim_approved(db, agent["id"], 5)] == [started]
        assert store.requeue_stale_approved(db, agent["id"], 5) == []
