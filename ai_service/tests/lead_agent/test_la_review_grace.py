"""Leads the gate keeps for a person are decided after REVIEW_GRACE_DAYS when nobody reviews (P6).

On an agent that needs no approval nobody works the REVIEW queue, so a Maps-only listing or a possible
duplicate waited there for ever and never reached an engine.
"""
from __future__ import annotations

from sqlalchemy import text

from conftest import make_candidate, make_world
from app.services.lead_agent import scheduler, store

LEAD = {"organisation": {"name": "A", "city": "Indore"},
        "contacts": [{"kind": "institute_phone", "value": "+91 98765 12345", "quality": "likely"}],
        "contact_quality": {"level": "likely", "label": "Desk mobile"}}


def _scored(score, flags=()):
    return {"score": score, "base_score": score, "fit": 60, "intent": 0, "reach": 70, "risk": 0,
            "has_intent": False, "reach_level": "likely", "flags": list(flags), "reasons": ["Fit 60/100"]}


def _waiting(la_db, agent, domain, score, flags, *, days_ago, lead=None):
    cand = make_candidate(la_db, agent, domain, status="REVIEW", decision="REVIEW", score=score,
                          score_json=_scored(score, flags), lead_json=lead or LEAD)
    with la_db() as db:
        db.execute(text("UPDATE lead_candidate SET updated_at = now() - make_interval(days => :d) WHERE id = :i"),
                   {"d": days_ago, "i": cand["id"]})
        db.commit()
    return cand["id"]


def _status(la_db, cid):
    with la_db() as db:
        return db.execute(text("SELECT status, reject_reason FROM lead_candidate WHERE id = :i"), {"i": cid}).first()


def test_an_unreviewed_maps_only_lead_at_the_bar_goes_out(la_db):
    agent = make_world(la_db)
    good = _waiting(la_db, agent, "good.in", 60, ["maps_only"], days_ago=3, lead={**LEAD, "maps_only": True})
    weak = _waiting(la_db, agent, "weak.in", 30, ["maps_only"], days_ago=3, lead={**LEAD, "maps_only": True})
    fresh = _waiting(la_db, agent, "fresh.in", 60, ["maps_only"], days_ago=0, lead={**LEAD, "maps_only": True})
    with la_db() as db:
        out = scheduler.resolve_unreviewed(db, agent)
        db.commit()
    assert out == {"approved": 1, "rejected": 1}
    assert _status(la_db, good)[0] == "APPROVED"
    assert _status(la_db, weak)[0] == "REJECTED"
    assert _status(la_db, fresh)[0] == "REVIEW"  # still inside the grace days


def test_an_unreviewed_possible_duplicate_is_left_out(la_db):
    agent = make_world(la_db)
    dup = _waiting(la_db, agent, "dup.in", 80, ["possible_duplicate:Quantum Coaching"], days_ago=5)
    with la_db() as db:
        assert scheduler.resolve_unreviewed(db, agent) == {"approved": 0, "rejected": 1}
        db.commit()
    status, reason = _status(la_db, dup)
    assert status == "REJECTED" and "Quantum Coaching" in reason and "Nobody reviewed it" in reason


def test_an_agent_that_needs_approval_keeps_its_queue(la_db):
    agent = make_world(la_db)
    with la_db() as db:
        store.update_agent(db, agent["id"], agent["institute_id"], {"gate_json": {"require_approval": True}})
        db.commit()
        agent = store.get_agent(db, agent["id"])
    cid = _waiting(la_db, agent, "a.in", 90, ["maps_only"], days_ago=10, lead={**LEAD, "maps_only": True})
    with la_db() as db:
        assert scheduler.resolve_unreviewed(db, agent) == {"approved": 0, "rejected": 0}
    assert _status(la_db, cid)[0] == "REVIEW"
