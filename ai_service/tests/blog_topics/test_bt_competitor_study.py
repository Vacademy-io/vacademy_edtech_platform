"""What competitors write: their posts, the topics they cover and the website does not (no network)."""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import competitor_study as cs, engine, finder, scoring, store, trends  # noqa: E402


def test_addresses_and_names():
    assert cs.host_of("https://www.Ringg.ai/blog/x") == "ringg.ai"
    assert cs.host_of("vomyra.com") == "vomyra.com"
    assert cs.host_of("not a site") is None
    assert cs.brand_of("bolna.ai") == "bolna ai" and cs.brand_of("squadstack.com") == "squadstack"
    assert cs.brand_of("retellai.com") == "retellai"
    s = engine.EngineSettings.model_validate({"competitors": ["https://www.ringg.ai/", "ringg.ai", "nope", "bolna.ai"]})
    assert s.competitors == ["ringg.ai", "bolna.ai"]


def test_only_english_blog_posts_count():
    urls = ["https://ringg.ai/blog/best-voice-ai-for-debt-collection-in-2026/", "https://ringg.ai/pricing",
            "https://ringg.ai/blog/tag/voice/", "https://ringg.ai/ja/blog/best-voice-ai/",
            "https://ringg.ai/en/blog/ai-calling-in-india", "https://other.com/blog/x-y"]
    assert cs.post_urls(urls, "ringg.ai") == [urls[0], urls[4]]
    assert cs._title(urls[0]) == "best voice ai for debt collection"


def _read():
    return [
        {"host": "ringg.ai", "ok": True, "posts": ["best voice ai for debt collection", "ringg ai pricing explained",
                                                     "ai calling for real estate"]},
        {"host": "vomyra.com", "ok": True, "posts": ["best voice ai for debt collection agencies",
                                                       "ai calling real estate leads"]},
        {"host": "squadstack.ai", "ok": True, "posts": ["voice ai debt collection playbook", "edtech admissions calls"]},
    ]


OWN = [{"path": "/blog/ai-calling-for-real-estate/", "title": "AI calling for real estate", "headings": []}]


def test_topics_two_competitors_cover_and_you_do_not():
    res = cs.study(_read(), OWN, ["telleo ai"])
    gap_titles = [g["title"] for g in res["gaps"]]
    assert gap_titles[0] == "best voice ai for debt collection"
    assert res["gaps"][0]["hosts"] == ["ringg.ai", "squadstack.ai", "vomyra.com"]
    assert not any("real estate" in t for t in gap_titles)  # the website already has that post
    assert any(g["yours"] and "real estate" in g["title"] for g in res["groups"])
    assert "edtech admissions calls" not in gap_titles  # one competitor only


def test_searched_competitors_become_alternatives_and_pricing_topics(monkeypatch):
    async def fake(keywords, geo="IN", **kw):
        assert keywords[0] == "telleo ai" and len(keywords) <= trends.MAX_KEYWORDS
        vals = {"telleo ai": 0, "ringg ai": 5, "vomyra": 0.1, "squadstack": 40, "bolna ai": 60, "x": 1}
        return {k: {"avg": vals.get(k, 0), "trend": "rising", "change": 0.5, "relative": 0} for k in keywords}
    monkeypatch.setattr(trends, "interest", fake)

    class NoSuggest:
        async def suggest(self, q, **kw):
            return [q, q + " price", q + " india"]
    monkeypatch.setattr(finder.providers, "suggest", lambda: NoSuggest())
    hosts = ["ringg.ai", "vomyra.com", "squadstack.com", "bolna.ai", "x.com"]
    got = asyncio.run(cs.brand_interest(hosts, "telleo ai"))
    assert got["ringg.ai"]["searched"] and not got["vomyra.com"]["searched"] and got["x.com"]["searched"]
    assert got["_own"]["avg"] == 0
    own = [{"path": "/blog/ringg-ai-alternatives/", "title": "Ringg AI alternatives"}]
    topics = cs.brand_topics(got, own)
    texts = [t["text"] for t in topics]
    assert "ringg ai alternatives" not in texts and "ringg ai pricing" in texts
    assert "bolna ai alternatives" in texts and not any("vomyra" in t for t in texts)


def _agent(**settings):
    res = cs.study(_read(), OWN, ["telleo ai"])
    res.update(competitors=[{"host": r["host"], "ok": True, "posts": len(r["posts"]), "types": {}} for r in _read()],
               brand_topics=[{"host": "bolna.ai", "kind": "pricing", "text": "bolna ai pricing", "trend": "rising"}],
               read_at="2026-12-23T00:00:00+00:00")
    return {"id": "a1", "destination_id": "d1", "brief_json": {"competitors": ["gnani.ai"], "own_hosts": ["telleo.ai"]},
            "settings_json": {"engine": settings}, "cursor_json": {"competition": res}}


def test_signals_matching_and_summary():
    agent = _agent(competitors=["ringg.ai", "telleo.ai"])
    assert cs.domains(agent) == ["ringg.ai"]  # listed ones first, never the website itself
    assert cs.domains(_agent()) == ["gnani.ai"]  # none listed: the ones the engine found
    sig = cs.signals(agent)
    assert {s["source"] for s in sig} == {"competitor_gap", "competitor_brand"}
    assert cs.covering(agent, "voice ai for debt collection") == ["ringg.ai", "squadstack.ai", "vomyra.com"]
    assert cs.covering(agent, "ai receptionist") == []
    summ = cs.summary(agent)
    assert summ["gaps"][0]["title"] == "best voice ai for debt collection" and summ["brand_topics"]
    assert "competitor_gap" in cs.prompt_lines(agent)[0]


def test_scoring_and_research_say_which_competitors(monkeypatch):
    t = {"intent": "COMMERCIAL", "buyer_fit": 2, "format": "BEST_LIST",
         "evidence_json": {"sources": {"competitor_gap": 1}},
         "metrics_json": {"competitor_hosts": ["ringg.ai", "vomyra.com"]}}
    plain = {**t, "evidence_json": {}, "metrics_json": {}}
    assert scoring.beats_competitors(t) and not scoring.beats_competitors(plain)
    assert scoring.score(t)["parts"]["fit"]["value"] > scoring.score(plain)["parts"]["fit"]["value"]
    assert any(r.startswith("2 competitors already write about it (ringg.ai, vomyra.com)") for r in scoring.reasons(t))
    assert engine.research_trail({"found": {}}, t, 0)["competitors_covering"] == ["ringg.ai", "vomyra.com"]

    agent = _agent(competitors=["ringg.ai"])
    pool = [{"id": "t1", "primary_keyword": "voice ai for debt collection", "title": "", "metrics_json": {}}]
    saved = {}

    async def no_trends(*a, **kw):
        return {}

    class S:
        def __enter__(self):
            return None

        def __exit__(self, *a):
            return False
    monkeypatch.setattr(trends, "interest", no_trends)
    monkeypatch.setattr(finder.btdb, "session", lambda: S())
    monkeypatch.setattr(store, "set_metrics", lambda db, tid, m: saved.__setitem__(tid, m))
    asyncio.run(finder.demand(agent, pool, {}))
    assert saved["t1"]["competitor_hosts"] == ["ringg.ai", "squadstack.ai", "vomyra.com"]
