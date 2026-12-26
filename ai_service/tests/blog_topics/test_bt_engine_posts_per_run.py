"""Blog engine: several posts per run, each on its own topic, each with its research trail."""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine, finder, store, writer  # noqa: E402


def _topic(i: int):
    return {
        "id": f"t{i}", "title": f"Topic {i}", "primary_keyword": f"keyword {i}", "intent": "COMMERCIAL",
        "buyer_fit": 3, "plan_json": {"stage": "CONSIDERING"}, "questions_json": [f"Question {i}?"],
        "metrics_json": {"volume_total": 1900, "difficulty": 30, "own_rank": None, "momentum": 0.7,
                         "top_results": [{"title": "A rival guide", "domain": "rival.com", "position": 1}]},
        "evidence_json": {"sources": {"serp": 3, "forums": 2}},
        "score": 70.0 + i,
        "score_json": {"parts": {"fit": {"points": 18}, "buyer": {"points": 9}, "value": {"points": 0},
                                 "volume": {"points": 7}, "winnability": {"points": 10},
                                 "momentum": {"points": 4}, "evidence": {"points": 6}}},
    }


@pytest.fixture
def fake(monkeypatch):
    state = {"runs": [], "excluded_seen": [], "topics": [_topic(1), _topic(2), _topic(3)], "jobs": [], "charges": []}

    monkeypatch.setattr(engine, "_db", lambda fn, *a, **kw: fn(None, *a, **kw))
    monkeypatch.setattr(store, "claim_job", lambda db, a, k, job: None)
    monkeypatch.setattr(store, "set_job", lambda db, a, k, jid, patch: state["jobs"].append(patch))
    monkeypatch.setattr(store, "add_engine_run", lambda db, a, run: state["runs"].append(run))
    monkeypatch.setattr(store, "get_agent_by_id", lambda db, a: None)
    monkeypatch.setattr(store, "use_topic", lambda db, *a, **kw: None)
    monkeypatch.setattr(store, "decide_topic", lambda db, *a, **kw: None)
    monkeypatch.setattr(store, "set_engine_state", lambda db, a, patch: state.setdefault("engine_state", []).append(patch))
    monkeypatch.setattr(writer, "estimate", lambda opts, *a: {"total_credits": 5})
    monkeypatch.setattr(finder, "estimate_credits", lambda *a: 1)
    monkeypatch.setattr(finder, "balance", lambda inst: 1000)
    monkeypatch.setattr(finder, "charge", lambda inst, user, ref, cost, **kw: state["charges"].append(ref) or 2.5)

    async def research(agent, exclude, step, **kw):
        state["excluded_seen"].append(list(exclude))
        left = [t for t in state["topics"] if t["id"] not in exclude]
        top = left[0] if left else None
        return {"top": top, "why": {"reasons": ["Many searches"], "versus": [], "score": 70, "notes": []} if top else None,
                "econ": {}, "found": {"autocomplete": 12, "serp": 8, "forums": 20, "news": 0, "new": 5},
                "considered": len(left)}

    async def write(agent, top, **kw):
        return {"title": "Post about " + top["title"], "needs_review": False}

    async def admin_core(method, path, **kw):
        return {"id": "post-" + str(len(state["runs"]) + 1), "title": None}

    async def nothing(*a, **kw):
        return None

    async def posts_checked(agent):
        return 42

    monkeypatch.setattr(finder, "research", research)
    monkeypatch.setattr(writer, "write", write)
    monkeypatch.setattr(engine, "_admin_core", admin_core)
    monkeypatch.setattr(engine, "_notify", nothing)
    monkeypatch.setattr(engine, "_posts_checked", posts_checked)

    async def plan(agent, s, step, **kw):  # picking the next topics after a run (tested on its own)
        state.setdefault("plans", []).append(agent["id"])
        return {"added": 0}
    monkeypatch.setattr(engine, "plan", plan)
    return state


def _agent(posts: int):
    return {"id": "a1", "institute_id": "inst-1", "destination_id": None, "cursor_json": {},
            "settings_json": {"engine": {"enabled": True, "posts_per_run": posts}}}


def test_three_posts_per_run_each_on_its_own_topic(fake):
    asyncio.run(engine.run_once(_agent(3), by="u1"))

    runs = fake["runs"]
    assert [r["topic_id"] for r in runs] == ["t1", "t2", "t3"]
    assert fake["excluded_seen"] == [[], ["t1"], ["t1", "t2"]]  # never the same topic twice in a run
    assert [r["post_no"] for r in runs] == [1, 2, 3] and all(r["posts"] == 3 for r in runs)
    assert len({r["id"] for r in runs}) == 3 and fake["charges"] == [r["id"] for r in runs]  # one charge each
    assert {"post": 2, "step": "find"} in fake["jobs"] and {"post": 3, "step": "find"} in fake["jobs"]
    assert fake["jobs"][-1]["status"] == "done"


def test_the_run_stops_when_topics_run_out(fake):
    fake["topics"] = [_topic(1)]
    asyncio.run(engine.run_once(_agent(3), by="u1"))
    assert [r["status"] for r in fake["runs"]] == ["drafted", "skipped"]
    assert fake["runs"][1]["reason"] == "No new topic was found today."


def test_the_run_stops_when_credits_run_out(fake, monkeypatch):
    calls = {"n": 0}

    def balance(inst):
        calls["n"] += 1
        return 1000 if calls["n"] == 1 else 0
    monkeypatch.setattr(finder, "balance", balance)
    asyncio.run(engine.run_once(_agent(3), by="u1"))
    assert [r["status"] for r in fake["runs"]] == ["drafted", "skipped"]
    assert fake["runs"][1]["reason"] == "Not enough AI credits."


def test_one_post_by_default(fake):
    asyncio.run(engine.run_once(_agent(1), by="u1"))
    assert len(fake["runs"]) == 1 and "post_no" not in fake["runs"][0]


def test_each_post_keeps_its_research_trail(fake):
    asyncio.run(engine.run_once(_agent(1), by="u1"))
    trail = fake["runs"][0]["research"]
    assert {s["label"]: s["count"] for s in trail["sources"]} == {
        "Google search suggestions": 12, "Google results and People also ask": 8, "Forums and Q&A sites": 20, "News": 0}
    assert trail["new_signals"] == 5 and trail["considered"] == 3 and trail["posts_checked"] == 42
    checks = {c["key"]: c for c in trail["checks"]}
    assert checks["volume"]["result"] == "1,900 searches a month (Google Ads)" and checks["volume"]["max"] == 10
    assert checks["winnability"]["result"] == "Difficulty 30/100 (easy)"
    assert checks["buyer"]["result"] == "Comparing options"
    assert checks["evidence"]["result"] == "Seen 5 times in 2 sources"
    assert checks["fit"]["points"] == 18
    assert trail["top_results"][0] == {"title": "A rival guide", "domain": "rival.com", "position": 1}
    assert trail["questions"] == ["Question 1?"]


def test_posts_per_run_is_limited():
    with pytest.raises(Exception):
        engine.EngineSettings.model_validate({"posts_per_run": 11})
    assert engine.EngineSettings.model_validate({"posts_per_run": 7}).posts_per_run == 7  # custom
    assert engine.EngineSettings.model_validate({}).posts_per_run == 1


def test_six_article_types_and_let_the_engine_decide():
    s = engine.EngineSettings.model_validate({"mix": {"comparison": 50, "how_to": 50}})
    assert s.mix["comparison"] == 50 and s.mix["trend"] == 0 and set(s.mix) == set(engine.MIX_GROUPS)
    best = _agent(1)
    best["settings_json"]["engine"]["mix_mode"] = "BEST"
    assert engine.next_group(best) == engine.BEST_GROUP
    assert engine.MIX_GROUPS.get(engine.BEST_GROUP) is None  # no type preferred: the best topic wins


def test_the_best_topic_mode_asks_research_for_no_type(fake, monkeypatch):
    seen = {}
    original = finder.research

    async def research(agent, exclude, step, **kw):
        seen["prefer"] = kw.get("prefer")
        return await original(agent, exclude, step, **kw)
    monkeypatch.setattr(finder, "research", research)
    agent = _agent(1)
    agent["settings_json"]["engine"]["mix_mode"] = "BEST"
    asyncio.run(engine.run_once(agent, by="u1"))
    assert seen["prefer"] is None and fake["runs"][0]["group"] == "best"
