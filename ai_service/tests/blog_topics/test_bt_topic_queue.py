"""The next topics: picked ahead, shown on the page, written at their time unless changed.
And whether a website really shows the posts (connection)."""
from __future__ import annotations

import asyncio
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import connection, engine, finder, scoring, store, writer  # noqa: E402


def _t(i, fmt="HOW_TO"):
    return {"id": f"t{i}", "title": f"Topic {i}", "primary_keyword": f"keyword {i}", "format": fmt,
            "intent": "COMMERCIAL", "buyer_fit": 3, "plan_json": {}, "questions_json": [], "metrics_json": {},
            "evidence_json": {"sources": {"serp": 2}}, "score": 80 - i, "status": "SUGGESTED"}


def _agent(**settings):
    base = {"enabled": True, "schedule": {"repeat": "DAILY", "time": "10:00", "tz": "Asia/Kolkata"}}
    return {"id": "a1", "institute_id": "i1", "destination_id": None, "name": "Engine",
            "settings_json": {"engine": {**base, **settings}}, "cursor_json": {"engine": {"runs": []}}}


def test_each_queued_topic_has_its_time():
    now = datetime(2026, 12, 23, 6, 0, tzinfo=timezone.utc)  # 11:30 in India, after today's 10:00
    due = engine.planned_times(_agent(), 1, now)
    assert due[0][:16] == "2026-12-23T11:30"  # today's post not written yet: it is due now
    done = _agent()
    done["cursor_json"]["engine"]["last_run_day"] = "2026-12-23"
    times = engine.planned_times(done, 3, now)
    assert [t[:16] for t in times] == ["2026-12-24T10:00", "2026-12-25T10:00", "2026-12-26T10:00"]
    two_a = _agent(posts_per_run=2)
    two_a["cursor_json"]["engine"]["last_run_day"] = "2026-12-23"
    two = engine.planned_times(two_a, 3, now)
    assert two[0] == two[1] and two[2][:10] == "2026-12-25"
    assert engine.planned_times(_agent(enabled=False), 2, now) == [None, None]


def test_the_queue_follows_the_topic_mix():
    agent = _agent(mix_mode="MIX", mix={"comparison": 50, "how_to": 50, "alternatives": 0, "best_list": 0,
                                        "trend": 0, "case_study": 0})
    groups = engine.planned_groups(agent, 4)
    assert sorted(groups) == ["comparison", "comparison", "how_to", "how_to"]
    pool = [_t(1), _t(2, "COMPARISON"), _t(3), _t(4, "COMPARISON")]
    picked = engine.fill_queue([], pool, groups)
    for p in picked:
        assert p["topic"]["format"] in engine.MIX_GROUPS[p["group"]]
    assert len({p["topic"]["id"] for p in picked}) == 4
    # already queued topics keep their places; only the free ones are filled
    assert len(engine.fill_queue([{"topic_id": "t1"}] * 4, pool, groups + ["how_to"])) == 1


@pytest.fixture
def fake(monkeypatch):
    st = {"engine": {"runs": []}, "researched": 0, "runs": [], "rejected": []}
    topics = {f"t{i}": _t(i, "COMPARISON" if i % 2 else "HOW_TO") for i in range(1, 9)}

    def agent_now():
        a = _agent()
        a["cursor_json"] = {"engine": dict(st["engine"])}
        return a

    class S:
        def __enter__(self):
            return None

        def __exit__(self, *a):
            return False

    monkeypatch.setattr(engine.btdb, "session", lambda: S())
    monkeypatch.setattr(engine, "_db", lambda fn, *a, **kw: fn(None, *a, **kw))
    monkeypatch.setattr(store, "get_agent_by_id", lambda db, a: agent_now())
    monkeypatch.setattr(store, "set_engine_state", lambda db, a, patch: st["engine"].update(patch))
    monkeypatch.setattr(store, "get_topic", lambda db, tid, inst: topics.get(tid))
    monkeypatch.setattr(store, "claim_job", lambda *a, **kw: None)
    monkeypatch.setattr(store, "set_job", lambda *a, **kw: None)
    monkeypatch.setattr(store, "add_engine_run", lambda db, a, run: st["runs"].append(run))
    monkeypatch.setattr(store, "use_topic", lambda db, tid, *a, **kw: topics[tid].update(status="IN_DRAFT"))

    def decide(db, tid, inst, *, status, **kw):
        topics[tid]["status"] = status
        st["rejected"].append(tid)
    monkeypatch.setattr(store, "decide_topic", decide)
    monkeypatch.setattr(finder, "estimate_credits", lambda *a: 1)
    monkeypatch.setattr(finder, "balance", lambda inst: 1000)
    monkeypatch.setattr(finder, "charge", lambda *a, **kw: 3.0)
    monkeypatch.setattr(writer, "estimate", lambda opts, *a: {"total_credits": 5})

    async def research(agent, exclude, step, **kw):
        st["researched"] += 1
        pool = [t for t in topics.values() if t["id"] not in exclude and t["status"] in engine.OPEN]
        return {"top": pool[0] if pool else None, "why": None, "pool": pool, "found": {"serp": 4, "new": 2},
                "considered": len(pool), "brief": {}, "rivals": [], "econ": {}}
    monkeypatch.setattr(finder, "research", research)
    monkeypatch.setattr(finder, "candidates", lambda aid, exclude, *a, **kw: [
        t for t in topics.values() if t["id"] not in exclude and t["status"] in engine.OPEN])

    async def write(agent, top, **kw):
        return {"title": "Post on " + top["title"], "needs_review": False}

    async def admin_core(method, path, **kw):
        return {"id": f"post-{len(st['runs']) + 1}"}

    async def nothing(*a, **kw):
        return None

    async def checked(agent):
        return 10
    monkeypatch.setattr(writer, "write", write)
    monkeypatch.setattr(engine, "_admin_core", admin_core)
    monkeypatch.setattr(engine, "_notify", nothing)
    monkeypatch.setattr(engine, "_notify_plan", nothing)
    monkeypatch.setattr(engine, "_posts_checked", checked)
    monkeypatch.setattr(scoring, "explain", lambda t, others, *a, **kw: {"reasons": [f"why {t['id']}"], "versus": []})
    st["topics"], st["agent"] = topics, agent_now
    return st


async def _step(name):
    return None


def test_planning_fills_five_places_and_counts_its_credits(fake):
    out = asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    q = fake["engine"]["queue"]
    assert out["added"] == 5 and len(q) == 5 and fake["researched"] == 1
    assert q[0]["why"]["reasons"] == ["why " + q[0]["topic_id"]] and q[0]["research"]["considered"] == 8
    month = engine.local_now(fake["agent"]()).strftime("%Y-%m")
    assert fake["engine"]["plan_credits"] == {month: 3.0}
    assert engine.credits_this_month(fake["agent"]()) == 3.0
    view = engine.queue_view(fake["agent"]())
    assert view[0]["planned_for"] and view[0]["title"]
    # a full queue does no research
    asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    assert fake["researched"] == 1


def test_a_run_writes_the_queued_topic_without_research_then_refills(fake):
    asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    first = fake["engine"]["queue"][0]["topic_id"]
    asyncio.run(engine.run_once(fake["agent"](), by="u1"))
    run = fake["runs"][0]
    assert run["topic_id"] == first and run["from_queue"] and run["status"] == "drafted"
    assert run["why"]["reasons"] == ["why " + first]
    assert fake["researched"] == 2  # none to write it; one to pick the topic after the fifth
    q = fake["engine"]["queue"]
    assert len(q) == 5 and first not in [x["topic_id"] for x in q]


def test_changing_a_topic_sets_it_aside_and_fills_its_place(fake):
    asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    q = fake["engine"]["queue"]
    old = q[1]
    new = engine.replace_queued(fake["agent"](), old["topic_id"], by="u1", reason="Not for us")
    assert old["topic_id"] in fake["rejected"]
    assert new and new["topic_id"] not in [x["topic_id"] for x in q] and new["group"] == old["group"]
    assert fake["engine"]["queue"][1]["topic_id"] == new["topic_id"]
    with pytest.raises(KeyError):
        engine.replace_queued(fake["agent"](), "nope", by="u1", reason=None)


def test_changing_a_topic_a_run_already_took_says_so(fake):
    asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    taken = fake["engine"]["queue"][0]["topic_id"]
    asyncio.run(engine._take_queued(fake["agent"]()))  # the run takes it; the page still shows it
    fake["topics"][taken]["status"] = "IN_DRAFT"
    with pytest.raises(engine.TopicBeingWritten):
        engine.replace_queued(fake["agent"](), taken, by="u1", reason=None)
    assert taken not in fake["rejected"]


def test_with_no_other_topic_the_place_empties_and_none_is_returned(fake):
    asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    for t in fake["topics"].values():  # every open topic is already queued, or used
        if t["id"] not in [q["topic_id"] for q in fake["engine"]["queue"]]:
            t["status"] = "WRITTEN"
    first = fake["engine"]["queue"][0]["topic_id"]
    assert engine.replace_queued(fake["agent"](), first, by="u1", reason=None) is None
    assert first in fake["rejected"] and len(fake["engine"]["queue"]) == 4


def test_a_changed_or_used_topic_is_skipped_at_write_time(fake):
    asyncio.run(engine.plan(fake["agent"](), engine.settings_of(fake["agent"]()), _step, by="u1"))
    q = fake["engine"]["queue"]
    fake["topics"][q[0]["topic_id"]]["status"] = "WRITTEN"  # written by hand meanwhile
    taken = asyncio.run(engine._take_queued(fake["agent"]()))
    assert taken["topic_id"] == q[1]["topic_id"] and len(fake["engine"]["queue"]) == 3


def test_when_planning_is_needed():
    a = _agent()
    assert engine.needs_plan(a)
    a["cursor_json"]["engine"]["plan_tried_at"] = datetime.now(timezone.utc).isoformat()
    assert not engine.needs_plan(a)
    a["cursor_json"]["engine"]["plan_tried_at"] = (datetime.now(timezone.utc) - timedelta(hours=7)).isoformat()
    assert engine.needs_plan(a)
    assert not engine.needs_plan(_agent(enabled=False))


# ---------------------------------------------------------------- connection

def _row(**over):
    old = datetime.now(timezone.utc) - timedelta(days=2)
    return {"blog_url": "https://yourdomain.com/blog", "status": "ACTIVE", "has_hook": True, "pending_since": None,
            "last_triggered_at": old, "last_result": "OK", "last_http_status": 200, "last_error": None,
            "post": {"slug": "ai-calling-in-india", "title": "AI calling in India", "published_at": old}, **over}


def test_connection_states(monkeypatch):
    pages = {}

    async def fetch(url, **kw):
        return pages.get(url)
    monkeypatch.setattr(connection.providers, "fetch_text", fetch)
    connection._CACHE.clear()
    assert asyncio.run(connection.status(_row(post=None)))["state"] == "waiting"
    assert asyncio.run(connection.status(_row(status="PAUSED")))["state"] == "paused"
    assert asyncio.run(connection.status(_row()))["state"] == "not_showing"
    connection._CACHE.clear()
    assert asyncio.run(connection.status(_row(has_hook=False)))["state"] == "no_hook"
    connection._CACHE.clear()
    failed = asyncio.run(connection.status(_row(last_result="FAILED", last_http_status=404)))
    assert failed["state"] == "hook_failed" and "answered 404" in failed["detail"]
    connection._CACHE.clear()
    fresh = _row(post={"slug": "ai-calling-in-india", "title": "AI calling in India",
                       "published_at": datetime.now(timezone.utc)})
    assert asyncio.run(connection.status(fresh))["state"] == "updating"
    connection._CACHE.clear()
    pages["https://yourdomain.com/blog/ai-calling-in-india/"] = "<html><h1>AI calling in India</h1></html>"
    ok = asyncio.run(connection.status(_row()))
    assert ok["state"] == "connected" and ok["label"] == "Connected"
    assert ok["post_url"] == "https://yourdomain.com/blog/ai-calling-in-india/"
    # a website that answers every address with its home page is not counted as showing the post
    connection._CACHE.clear()
    pages["https://yourdomain.com/blog/ai-calling-in-india/"] = "<html>Welcome home</html>"
    assert asyncio.run(connection.status(_row()))["state"] == "not_showing"


def test_a_failed_change_says_why_instead_of_a_bare_server_error(monkeypatch):
    from fastapi import FastAPI
    from fastapi.testclient import TestClient
    from app.routers import blog_topics as R

    class S:
        institute_id, user_id, can_manage = "i1", "u1", True

    async def agent(s, engine_id=None):
        return {"id": "a1", "institute_id": "i1"}

    def boom(*a, **kw):
        raise RuntimeError("database said no\n[SQL: UPDATE secret]")
    monkeypatch.setattr(R, "_ready_agent", agent)
    monkeypatch.setattr(engine, "replace_queued", boom)
    app = FastAPI()
    app.include_router(R.router)
    app.dependency_overrides[R.admin] = lambda: S()
    r = TestClient(app, raise_server_exceptions=False).post("/blog-topics/v1/engine/queue/change?engine_id=e1",
                                                            json={"topic_id": "t1", "reason": "note"})
    assert r.status_code == 500
    msg = r.json()["detail"]["message"]
    assert "RuntimeError: database said no" in msg and "SQL" not in msg
