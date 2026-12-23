"""Blog topic researcher: pure logic (no database, no network)."""
from __future__ import annotations

import asyncio
import json
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import brief as brief_mod  # noqa: E402
from app.services.blog_topics import clustering, collectors, form, providers, scoring, store  # noqa: E402


# ----------------------------------------------------------------------
# keywords, rotation, redaction
# ----------------------------------------------------------------------
def test_norm_keyword_is_topic_identity():
    assert store.norm_keyword("  NEET 2027: Syllabus?! ") == "neet 2027 syllabus"
    assert store.norm_keyword("NEET-2027 syllabus") == "neet 2027 syllabus"
    assert store.text_hash("A  b") == store.text_hash("a b")


def test_rotate_walks_round_robin_and_keeps_position():
    cur: dict = {}
    seeds = ["a", "b", "c", "d", "e"]
    assert collectors.rotate(seeds, cur, "s", 2) == ["a", "b"]
    assert collectors.rotate(seeds, cur, "s", 2) == ["c", "d"]
    assert collectors.rotate(seeds, cur, "s", 2) == ["e", "a"]
    assert collectors.rotate([], cur, "x", 3) == []


@pytest.mark.parametrize("raw, leaked", [
    ("Call me on +91 98765 43210 about fees", "98765"),
    ("mail rahul.k@gmail.com the brochure", "gmail"),
    ("see https://example.com/x?id=55 please", "example.com"),
    ("my roll no is 2398112", "2398112"),
])
def test_redact_drops_contact_details(raw, leaked):
    out = collectors.redact(raw)
    assert leaked not in out
    assert out == " ".join(out.split())


# ----------------------------------------------------------------------
# feeds and sitemaps
# ----------------------------------------------------------------------
RSS = """<?xml version="1.0"?><rss><channel>
<item><title>NEET cutoff 2027 explained</title><link>https://rival.in/blog/neet-cutoff-2027</link></item>
<item><title>Untitled</title><link>https://rival.in/blog/x</link></item></channel></rss>"""
ATOM = """<feed xmlns="http://www.w3.org/2005/Atom"><entry><title>A</title>
<link href="https://rival.in/a-b-c"/></entry></feed>"""
INDEX = """<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<sitemap><loc>https://rival.in/post-sitemap.xml</loc></sitemap><sitemap><loc>https://rival.in/page-sitemap.xml</loc></sitemap>
</sitemapindex>"""
URLSET = """<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
<url><loc>https://rival.in/blog/how-to-crack-neet-in-first-attempt</loc><lastmod>2026-12-01</lastmod></url>
</urlset>"""


def test_parse_rss_atom_index_urlset():
    items, _ = collectors.parse_feed_or_sitemap(RSS)
    assert items[0] == {"url": "https://rival.in/blog/neet-cutoff-2027", "title": "NEET cutoff 2027 explained"}
    items, _ = collectors.parse_feed_or_sitemap(ATOM)
    assert items[0]["url"] == "https://rival.in/a-b-c"
    _, children = collectors.parse_feed_or_sitemap(INDEX)
    assert children == ["https://rival.in/post-sitemap.xml", "https://rival.in/page-sitemap.xml"]
    items, _ = collectors.parse_feed_or_sitemap(URLSET)
    assert items[0]["lastmod"] == "2026-12-01"


def test_parse_refuses_entities_and_garbage():
    bomb = '<?xml version="1.0"?><!DOCTYPE x [<!ENTITY a "aaaa">]><rss><channel><item><link>&a;</link></item></channel></rss>'
    assert collectors.parse_feed_or_sitemap(bomb) == ([], [])
    assert collectors.parse_feed_or_sitemap("<html><body>not xml") == ([], [])


def test_title_from_url_and_contentish():
    assert collectors.title_from_url("https://x.in/blog/how-to-crack-neet-in-first-attempt/") == \
        "how to crack neet in first attempt"
    assert collectors.title_from_url("https://x.in/p/12345") is None
    assert collectors.title_from_url("https://x.in/blog/neet-tips-4f9a2b7c11") is None  # 2 words left
    assert not collectors._contentish("https://x.in/tag/neet/")
    assert collectors._contentish("https://x.in/blog/neet-cutoff")


def test_competitor_domains_merge_brief_and_ranking_rivals():
    brief = {"competitors": ["allen.ac.in"], "own_hosts": ["myinst.in"]}
    cursor = {"serp_domains": {"quora.com": 9, "rival.in": 4, "myinst.in": 5, "rare.in": 1}}
    assert collectors.competitor_domains(brief, cursor) == ["allen.ac.in", "rival.in"]


# ----------------------------------------------------------------------
# scoring
# ----------------------------------------------------------------------
def _org(*hosts, title="x"):
    return [{"rank": i, "url": f"https://{h}/p", "title": title} for i, h in enumerate(hosts, start=1)]


def test_difficulty_forums_easy_portals_hard_own_rank():
    easy = scoring.difficulty(_org("www.quora.com", "reddit.com", "medium.com"), "neet tips", [])
    hard = scoring.difficulty(_org("shiksha.com", "nta.ac.in", "en.wikipedia.org"), "neet tips", [])
    assert easy["difficulty"] < 25 < 80 < hard["difficulty"]
    assert easy["weak_results"] == 3 and hard["strong_results"] == 3
    mine = scoring.difficulty(_org("a.in", "blog.myinst.in"), "neet tips", ["myinst.in"])
    assert mine["own_rank"] == 2
    assert scoring.difficulty([], "k", [])["difficulty"] is None


def _months(vals):
    start = datetime(2025, 1, 1)
    out = []
    for i, v in enumerate(vals):
        y, m = start.year + (start.month - 1 + i) // 12, (start.month - 1 + i) % 12 + 1
        out.append({"year": y, "month": m, "searches": v})
    return out


def test_momentum_flat_rising_falling_and_unknown():
    assert scoring.momentum(_months([100] * 12)) == pytest.approx(0.5)
    assert scoring.momentum(_months([100] * 9 + [400] * 3)) == 1.0
    assert scoring.momentum(_months([100] * 9 + [20] * 3)) == 0.0
    assert scoring.momentum(_months([100] * 4)) is None


def test_score_neutral_without_data_and_rewards_fit():
    base = {"intent": "COMMERCIAL", "buyer_fit": 3, "metrics_json": {}, "evidence_json": {"sources": {"paa": 2}}}
    s = scoring.score(base)
    assert set(s["parts"]) == {"fit", "buyer", "value", "volume", "winnability", "momentum", "evidence"}
    assert "volume: no data yet" in s["notes"] and "value: no data yet" in s["notes"]
    assert s["parts"]["volume"]["points"] == 5.0  # half of 10
    assert s["value"] is None
    low = scoring.score({**base, "buyer_fit": 0, "intent": "INFORMATIONAL"})
    assert low["score"] < s["score"]
    rich = scoring.score({**base, "metrics_json": {"volume_total": 10000, "difficulty": 10, "momentum": 1.0},
                          "evidence_json": {"sources": {"paa": 3, "call": 2, "forum": 1}}})
    assert rich["score"] > 70
    # comparison and alternatives readers are closest to buying
    info = {**base, "buyer_fit": 2, "intent": "INFORMATIONAL"}
    assert scoring.score({**info, "format": "COMPARISON"})["score"] > scoring.score({**info, "format": "HOW_TO"})["score"]


# ----------------------------------------------------------------------
# Find topics: why this topic, what the run cost, the job's view
# ----------------------------------------------------------------------
def _scored(t):
    sc = scoring.score(t)
    return {**t, "score": sc["score"], "score_json": {"parts": sc["parts"], "notes": sc["notes"]}}


def test_explain_gives_reasons_and_where_each_runner_up_lost():
    top = _scored({"id": "a", "title": "Allen vs Aakash", "format": "COMPARISON", "intent": "COMMERCIAL",
                   "buyer_fit": 3, "evidence_json": {"sources": {"call": 4, "paa": 2}},
                   "metrics_json": {"volume": 1300, "volume_total": 1300, "difficulty": 20, "momentum": 0.8}})
    fewer_searches = _scored({**top, "id": "b", "title": "NEET fees 2027",
                              "metrics_json": {**top["metrics_json"], "volume": 30, "volume_total": 30}})
    weak_fit = _scored({**top, "id": "c", "title": "History of exams", "format": "HOW_TO",
                        "intent": "INFORMATIONAL", "buyer_fit": 0})
    why = scoring.explain(top, [fewer_searches, weak_fit])
    assert why["reasons"][0] == "Your leads asked about it on sales calls (4 times)"
    assert "People comparing options are the closest to enrolling" in why["reasons"]
    assert "About 1,300 searches a month" in why["reasons"]
    assert any(r.startswith("Easy to rank for") for r in why["reasons"])
    assert [v["id"] for v in why["versus"]] == ["b", "c"]
    assert why["versus"][0]["lost_on"] == "fewer people search for it"
    assert why["versus"][1]["lost_on"] == "a weaker link to your courses"


def test_explain_tie_says_slightly_lower():
    t = _scored({"id": "a", "title": "x", "format": "HOW_TO", "intent": "INFORMATIONAL", "buyer_fit": 1,
                 "evidence_json": {"sources": {"paa": 1}}, "metrics_json": {}})
    assert scoring.explain(t, [{**t, "id": "b"}])["versus"][0]["lost_on"] == "a slightly lower score overall"


def test_run_cost_adds_searches_and_ai_calls():
    from app.services.blog_topics.cost import RunCost
    from app.services.blog_topics.llm import CallContext, _account

    run = RunCost()
    counter = providers.Counter("agent-x", datetime(2026, 12, 18).date(), run=run)
    counter.count(0.001, search=True)   # the day counter fails without a database; the run still counts
    counter.count(0.005)
    _account(CallContext(institute_id="i", run=run), "some/model", {"prompt_tokens": 100, "completion_tokens": 20,
                                                                      "cost": 0.002}, "cluster")
    s = run.summary()
    assert (s["searches"], s["paid_calls"], s["llm_calls"]) == (1, 1, 1)
    assert s["usd"] == pytest.approx(0.008) and s["prompt_tokens"] == 100 and s["model"] == "some/model"


def test_find_view_marks_a_stale_run_failed():
    from app.services.blog_topics import finder

    old = (datetime.now(timezone.utc) - timedelta(minutes=10)).isoformat()
    v = finder.view("a", {"id": "j", "status": "running", "step": "group", "started_at": old}, "inst")
    assert v["status"] == "failed" and "too long" in v["error"]
    fresh = finder.view("a", {"id": "j", "status": "running", "step": "group",
                              "started_at": datetime.now(timezone.utc).isoformat()}, "inst")
    assert fresh["status"] == "running" and fresh["steps"] == list(finder.STEPS)


# ----------------------------------------------------------------------
# brief and clustering output
# ----------------------------------------------------------------------
def test_brief_normalize_cleans_country_domains_and_dupes():
    b = brief_mod.normalize({
        "audience": "NEET aspirants", "offer": "NEET coaching", "country": "India", "languages": ["EN", "hi", "en"],
        "seeds": ["NEET syllabus", "neet syllabus", " neet  cutoff "], "buyer_queries": ["best neet coaching online"],
        "competitors": ["https://www.allen.ac.in/courses", "not a domain"], "avoid": []})
    assert b["country"] == "in" and b["languages"] == ["en", "hi"]
    assert b["seeds"] == ["NEET syllabus", "neet cutoff"]
    assert b["competitors"] == ["allen.ac.in"]
    assert brief_mod.normalize({**b, "country": "zz"})["country"] == "in"


def test_brief_rebuild_rules():
    now = datetime.now(timezone.utc)
    auto = {"brief_json": {"x": 1, "version": brief_mod.BRIEF_VERSION}, "brief_source": "AUTO", "brief_hash": "h",
            "brief_built_at": now.isoformat()}
    assert not brief_mod.needs_rebuild(auto, "h")
    # a brief from before the institute data (version 1) is rebuilt once
    assert brief_mod.needs_rebuild({**auto, "brief_json": {"x": 1}}, "h")
    assert brief_mod.needs_rebuild(auto, "other")
    assert brief_mod.needs_rebuild({**auto, "brief_built_at": (now - timedelta(days=31)).isoformat()}, "h")
    assert not brief_mod.needs_rebuild({**auto, "brief_source": "EDITED"}, "other")
    assert brief_mod.needs_rebuild({}, "h")


def test_cluster_rows_check_signals_existing_keywords_and_refresh_targets():
    signals = [{"id": 11, "source": "paa", "text": "is neet hard", "url": None},
               {"id": 12, "source": "call", "text": "fees for dropper batch", "url": None}]
    topics = [{"keyword_norm": "neet dropper batch fees", "primary_keyword": "neet dropper batch fees",
               "status": "SUGGESTED", "title": "t"}]
    posts = [{"id": "p1", "title": "NEET guide"}]
    out = clustering.ClusterOut.model_validate({"topics": [
        {"title": "Is NEET hard?", "primary_keyword": "Is NEET Hard", "format": "HOW_TO", "intent": "INFORMATIONAL",
         "buyer_fit": 1, "why_now": "PAA", "kind": "REFRESH", "target_post_id": "nope", "signal_ids": [1, 1, 9]},
        {"title": "Dropper fees", "primary_keyword": "dropper fees", "existing_keyword": "NEET dropper batch fees",
         "format": "COMPARISON", "intent": "COMMERCIAL", "buyer_fit": 3, "why_now": "calls", "kind": "NEW",
         "trend": True, "signal_ids": [2], "competitors": ["Allen", " allen", "Allen", "Aakash"],
         "angle": " Batch fees side by side. "},
        {"title": "orphan", "primary_keyword": "x", "format": "HOW_TO", "intent": "INFORMATIONAL", "buyer_fit": 0,
         "why_now": "", "kind": "NEW", "signal_ids": [7]},
    ]})
    rows = clustering.to_rows(out, signals, topics, posts)
    assert len(rows) == 2
    assert rows[0]["kind"] == "NEW" and rows[0]["target_post_id"] is None and rows[0]["_signal_ids"] == [11]
    assert rows[0]["primary_keyword"] == "is neet hard"
    assert rows[1]["primary_keyword"] == "neet dropper batch fees" and rows[1]["expires_at"] is not None
    assert rows[1]["evidence"]["sources"] == {"call": 1}
    assert rows[1]["plan"] == {"audience": None, "competitors": ["Allen", "allen", "Aakash"],
                               "angle": "Batch fees side by side.", "course_id": None, "stage": "LEARNING",
                               "target_page": None}
    assert rows[0]["plan"]["competitors"] == [] and rows[0]["plan"]["angle"] == ""


def test_cluster_rejects_a_blog_type_the_form_does_not_have():
    with pytest.raises(Exception):
        clustering.TopicOut.model_validate({"title": "t", "primary_keyword": "k", "format": "PRICING",
                                            "intent": "COMMERCIAL", "buyer_fit": 1, "why_now": "", "kind": "NEW",
                                            "signal_ids": [1]})


# ----------------------------------------------------------------------
# the Create blog form, filled from a topic
# ----------------------------------------------------------------------
def _topic(**kw):
    t = {"id": "t1", "kind": "NEW", "title": "Allen vs Aakash for NEET droppers", "format": "COMPARISON",
         "primary_keyword": "allen vs aakash", "language": "en", "target_post_id": None,
         "questions_json": ["Which has lower fees?", ""],
         "plan_json": {"audience": None, "competitors": ["Allen", "Aakash"], "angle": "Fees and results side by side."},
         "evidence_json": {"signals": [
             {"source": "news", "text": "Allen fee hike", "url": "https://news.example/a"},
             {"source": "forum", "text": "dupe", "url": "https://news.example/a"},
             {"source": "call", "text": "is allen better", "url": None},
             {"source": "competitor", "text": "bad", "url": "javascript:alert(1)"}]}}
    t.update(kw)
    return t


def test_form_prefill_fills_every_form_field():
    f = form.prefill(_topic(), {"audience": "NEET aspirants"}, {"tone": "friendly", "lead_campaign_id": "c1"})
    assert f["title"] == "Allen vs Aakash for NEET droppers" and f["blog_type"] == "COMPARISON"
    assert f["target_keyword"] == "allen vs aakash" and f["audience"] == "NEET aspirants"
    assert f["competitors"] == ["Allen", "Aakash"]
    assert f["angle"] == "Fees and results side by side.\n\nQuestions to answer:\n- Which has lower fees?"
    assert f["sources"] == [{"url": "https://news.example/a", "title": "Allen fee hike", "source": "news"}]
    assert (f["length"], f["layout"], f["tone"], f["lead_campaign_id"]) == ("STANDARD", "SIDEBAR_TOC", "FRIENDLY", "c1")
    assert f["refresh_post_id"] is None and f["topic_id"] == "t1" and f["category"] is None


def test_form_prefill_topic_audience_refresh_and_defaults():
    f = form.prefill(_topic(kind="REFRESH", target_post_id="p9", format="TREND",
                            plan_json={"audience": "Droppers"}), None, {"tone": "SHOUTY"})
    assert f["audience"] == "Droppers" and f["refresh_post_id"] == "p9"
    assert (f["length"], f["layout"], f["tone"]) == ("SHORT", "CLASSIC", "PROFESSIONAL")
    assert f["competitors"] == [] and f["angle"] == "Questions to answer:\n- Which has lower fees?"
    assert set(form.LENGTH_BY_TYPE) == set(form.LAYOUT_BY_TYPE) == set(form.TYPE_LABELS) == set(clustering.FORMATS)


# ----------------------------------------------------------------------
# providers (mock transports, no cache)
# ----------------------------------------------------------------------
@pytest.fixture
def no_cache(monkeypatch):
    monkeypatch.setattr(providers, "_get_cached", lambda key, kind: None)
    monkeypatch.setattr(providers, "_put_cached", lambda *a, **k: None)


def test_serper_serp_parses_paa_related_and_rotates_refused_key(no_cache):
    seen = []

    def handler(req: httpx.Request):
        seen.append(req.headers["X-API-KEY"])
        if req.headers["X-API-KEY"] == "bad":
            return httpx.Response(403)
        return httpx.Response(200, json={
            "organic": [{"position": 1, "title": "T", "link": "https://a.in/x", "snippet": "s"}],
            "peopleAlsoAsk": [{"question": "Is NEET hard?", "snippet": "yes", "link": "https://b.in"}],
            "relatedSearches": [{"query": "neet tips"}], "credits": 1})
    s = providers.Serper(keys=["bad", "good"], transport=httpx.MockTransport(handler))
    out = asyncio.run(s.serp("neet", gl="in"))
    assert out["paa"][0]["question"] == "Is NEET hard?" and out["related"] == ["neet tips"]
    assert out["organic"][0]["url"] == "https://a.in/x"
    assert seen == ["bad", "good"]


def test_suggest_own_scraper_then_serper_fallback(no_cache, monkeypatch):
    monkeypatch.setattr(providers, "SUGGEST_MIN_GAP_S", 0)
    own = httpx.MockTransport(lambda r: httpx.Response(200, content=json.dumps(["neet", ["neet 2027", "neet result"]])))
    sg = providers.Suggest(providers.Serper(keys=[]), transport=own)
    assert asyncio.run(sg.suggest("neet", gl="in")) == ["neet 2027", "neet result"]

    serper = providers.Serper(keys=["k"], transport=httpx.MockTransport(
        lambda r: httpx.Response(200, json={"suggestions": [{"value": "neet exam date"}]})))
    blocked = providers.Suggest(serper, transport=httpx.MockTransport(lambda r: httpx.Response(429)))
    assert asyncio.run(blocked.suggest("neet", gl="in")) == ["neet exam date"]
    assert blocked._cooldown_until > 0


def test_keyword_planner_batches_misses_and_turns_off_on_503(no_cache, monkeypatch):
    async def headers(extra=None):
        return dict(extra or {})
    monkeypatch.setattr("app.services.internal_auth.internal_auth_headers", headers)
    bodies = []

    def ok(req: httpx.Request):
        body = json.loads(req.content)
        bodies.append(body)
        return httpx.Response(200, json={"results": [
            {"keyword": k, "avg_monthly_searches": 1000, "monthly": []} for k in body["keywords"][:1]]})
    kp = providers.KeywordPlanner(base_url="http://core", transport=httpx.MockTransport(ok))
    got = asyncio.run(kp.metrics(["NEET Syllabus", "neet syllabus", "neet cutoff"], gl="in", hl="hi"))
    assert bodies[0]["keywords"] == ["neet syllabus", "neet cutoff"] and bodies[0]["geo"] == "2356"
    assert bodies[0]["language"] == "1023"
    assert got["neet syllabus"]["avg_monthly_searches"] == 1000
    assert got["neet cutoff"]["avg_monthly_searches"] == 0  # asked, not returned = no volume

    calls = []

    def down(req):
        calls.append(1)
        return httpx.Response(503, text="No active Google Ads account is connected for Keyword Planner")
    off = providers.KeywordPlanner(base_url="http://core", transport=httpx.MockTransport(down))
    with pytest.raises(providers.ProviderUnavailable):
        asyncio.run(off.metrics(["a b"], gl="in"))
    with pytest.raises(providers.ProviderUnavailable):
        asyncio.run(off.metrics(["c d"], gl="in"))
    assert len(calls) == 1  # the second call did not go out


def test_ai_answers_parses_followups_and_citations(no_cache, monkeypatch):
    monkeypatch.setattr(providers, "_record_sonar", lambda *a: None)
    content = "NEET is tough.\nFOLLOW-UPS:\n1. How many hours should I study for NEET?\n- Is coaching needed for NEET?\nok"
    ai = providers.AIAnswers(api_key="k", transport=httpx.MockTransport(lambda r: httpx.Response(200, json={
        "choices": [{"message": {"content": content}}], "citations": ["https://allen.ac.in/x"],
        "usage": {"cost": 0.004}})))
    out = asyncio.run(ai.ask("is neet hard", country="in"))
    assert out["answer"] == "NEET is tough."
    assert out["follow_ups"] == ["How many hours should I study for NEET?", "Is coaching needed for NEET?"]
    assert out["citations"] == ["https://allen.ac.in/x"]


# ----------------------------------------------------------------------
# SQL: no accidental bind parameters (no Postgres needed)
# ----------------------------------------------------------------------
def test_store_sql_has_no_digit_bind_params():
    """A JSON literal such as '{"sweep_hour":1}' inside text() makes ":1" a bind parameter, so the
    statement fails at run time (it broke POST /agent). Every bind in the store must be a real name."""
    import re
    from sqlalchemy import text

    src = Path(store.__file__).read_text(encoding="utf-8")
    blocks = re.findall(r'text\((f?)"""(.*?)"""', src, re.S)
    assert blocks
    for is_f, sql in blocks:
        if is_f:
            sql = re.sub(r"\{[A-Z_]+\}", "x", sql)
        bad = [n for n in text(sql).compile().binds if not re.match(r"[A-Za-z_]", n)]
        assert not bad, f"bind params {bad} in: {sql.strip()[:120]}"


# ----------------------------------------------------------------------
# institute data, local searches and rivals
# ----------------------------------------------------------------------
BRIEF = {"brand": "Sharma Academy", "category": "NEET coaching", "local_areas": ["Indore", "Dewas"],
         "rival_names": ["Allen"], "own_hosts": ["sharmaacademy.in"], "country": "in", "languages": ["en"]}


def test_website_text_keeps_readable_copy_only():
    site = json.dumps({"pages": [{"sections": [
        {"type": "hero", "props": {"title": "Indore's NEET coaching since 2009", "subtitle": "<b>Small batches</b> of 30",
                                   "image": "https://cdn.x/y.png", "bg": "#ff0000"}},
        {"type": "testimonials", "items": [{"quote": "Got AIR 512 after one year here", "name": "Riya"}]},
        {"type": "stats", "props": {"title": "Indore's NEET coaching since 2009"}}]}]})
    t = brief_mod.website_text([site, "not json"])
    assert t.splitlines() == ["Indore's NEET coaching since 2009", "Small batches of 30",
                              "Got AIR 512 after one year here"]


def test_brief_normalize_keeps_institute_fields():
    b = brief_mod.normalize({"audience": "a", "offer": "o", "country": "India", "languages": ["en"], "seeds": ["x"],
                             "buyer_queries": [], "competitors": [], "brand": " Sharma  Academy ",
                             "category": "NEET coaching", "local_areas": ["Indore", "indore", "Dewas"],
                             "selling_points": ["Since 2009"], "rival_names": ["Allen", "Aakash"]})
    assert b["brand"] == "Sharma Academy" and b["local_areas"] == ["Indore", "Dewas"]
    assert b["rival_names"] == ["Allen", "Aakash"] and b["version"] == brief_mod.BRIEF_VERSION


def test_merge_rivals_leads_maps_and_search_without_self():
    places = [{"name": "Allen Career Institute Indore", "rating": 4.5, "reviews": 900, "website": "https://allen.ac.in"},
              {"name": "Sharma Academy", "rating": 4.8, "reviews": 50, "website": "https://sharmaacademy.in"},
              {"name": "Motion Education", "rating": 4.2, "reviews": 300, "website": None}]
    out = collectors.merge_rivals([], places, BRIEF, {"pw.live": 3, "reddit.com": 9, "allen.ac.in": 4, "once.in": 1})
    names = [r["name"] for r in out]
    # the lead-named "Allen" and the Maps "Allen Career Institute Indore" are one rival, with the Maps rating
    assert names == ["Allen", "Motion Education", "pw.live"]
    assert out[0]["source"] == "leads" and out[0]["rating"] == 4.5 and out[0]["domain"] == "allen.ac.in"
    assert out[2]["source"] == "search"
    assert collectors.merge_rivals([], [{"name": "IIT Academy"}], {**BRIEF, "rival_names": ["IIT"]}, {}) \
        == [{"name": "IIT", "domain": None, "rating": None, "reviews": None, "address": None, "source": "leads"},
            {"name": "IIT Academy", "domain": None, "rating": None, "reviews": None, "address": None, "source": "maps"}]


def test_local_and_rivals_collects_maps_local_and_rival_searches(no_cache, monkeypatch):
    calls = []

    class FakeSerper:
        async def places(self, q, **kw):
            calls.append(("places", q))
            return [{"name": "Allen Career Institute", "rating": 4.5, "reviews": 900, "website": "https://allen.ac.in"}]

        async def serp(self, q, **kw):
            calls.append(("serp", q))
            return {"paa": [{"question": "Which is the best NEET coaching in Indore?"}],
                    "organic": [{"url": "https://allen.ac.in/indore", "rank": 1}]}

    class FakeSuggest:
        async def suggest(self, q, **kw):
            calls.append(("suggest", q))
            return [f"{q} 2027"]

    monkeypatch.setattr(providers, "serper", lambda: FakeSerper())
    monkeypatch.setattr(providers, "suggest", lambda: FakeSuggest())
    cursor = {}
    signals, note = asyncio.run(collectors.local_and_rivals(BRIEF, cursor, None))
    assert note is None
    by = {}
    for s in signals:
        by.setdefault(s["source"], []).append(s["text"])
    assert by["maps"][0].startswith("Top NEET coaching in Indore on Google Maps: Allen Career Institute (4.5★")
    assert "best NEET coaching in Indore 2027" in by["local"]
    assert "Which is the best NEET coaching in Indore?" in by["local"]
    assert "NEET coaching in Dewas 2027" in by["local"]
    assert by["rival"][:2] == ["Allen vs 2027", "Allen fees 2027"]
    assert cursor["rivals"][0]["name"] == "Allen" and cursor["rivals"][0]["rating"] == 4.5


def test_explain_names_the_rivals_and_the_place():
    rivals = [{"name": "Allen Career Institute", "domain": "allen.ac.in", "rating": 4.5, "reviews": 900,
               "source": "maps"}, {"name": "Motion", "domain": None, "source": "leads"}]
    top = _scored({"id": "a", "title": "Allen vs Motion: NEET coaching in Indore", "format": "COMPARISON",
                   "primary_keyword": "allen vs motion indore", "intent": "COMMERCIAL", "buyer_fit": 3,
                   "plan_json": {"competitors": ["Allen", "Motion"]}, "evidence_json": {"sources": {"rival": 2}},
                   "metrics_json": {"top_results": [{"rank": 2, "url": "https://www.allen.ac.in/indore"}]}})
    why = scoring.explain(top, [], BRIEF, rivals)
    assert why["reasons"][0] == "It targets people searching in Indore, where you are"
    assert "Allen Career Institute (4.5★, 900 reviews) ranks #2 for it today; a better post can take that traffic" \
        in why["reasons"]
    assert "Your leads compare you with Motion" in why["reasons"]
    assert [c["name"] for c in why["competing_with"]] == ["Allen Career Institute", "Motion"]


# ----------------------------------------------------------------------
# the growth plan and the money
# ----------------------------------------------------------------------
from app.services.blog_topics import strategy  # noqa: E402

SNAP = {
    "courses": [
        {"id": "c-drop", "name": "NEET Dropper 2027", "min_price": 40000, "max_price": 50000, "currency": "INR",
         "payments": 20, "revenue": 900000, "enrolments": 22, "leads": 180, "converted": 20},
        {"id": "c-crash", "name": "Crash course", "min_price": 8000, "max_price": 8000, "currency": "INR",
         "payments": 0, "revenue": 0, "enrolments": 3, "leads": 4, "converted": 1},
        {"id": "c-free", "name": "Free demo", "min_price": None, "currency": None, "payments": 0, "revenue": 0,
         "enrolments": 50, "leads": 0, "converted": 0}],
    "funnel": {"leads": 400, "converted": 40, "by_month": [], "by_source": []},
}


def test_economics_prefers_paid_then_price_and_own_rate_then_institute_rate():
    e = strategy.economics(SNAP)
    assert e["c-drop"]["value"] == 45000 and e["c-drop"]["value_from"] == "paid"
    assert e["c-drop"]["rate"] == pytest.approx(20 / 180) and e["c-drop"]["rate_from"] == "course"
    assert e["c-crash"]["value"] == 8000 and e["c-crash"]["value_from"] == "price"
    assert e["c-crash"]["rate"] == pytest.approx(0.1) and e["c-crash"]["rate_from"] == "institute"
    assert e["c-free"]["value"] is None
    assert strategy.economics({"courses": SNAP["courses"][:1], "funnel": {}})["c-drop"]["rate_from"] == "course"


def test_strategy_rebuilds_weekly():
    now = datetime.now(timezone.utc)
    assert strategy.needs_rebuild({})
    assert not strategy.needs_rebuild({"strategy": {"built_at": now.isoformat()}})
    assert strategy.needs_rebuild({"strategy": {"built_at": (now - timedelta(days=8)).isoformat()}})


def _biz_topic(stage, course, **metrics):
    return {"id": f"{stage}-{course}", "title": "t", "primary_keyword": "k", "intent": "COMMERCIAL", "buyer_fit": 3,
            "format": "HOW_TO", "plan_json": {"stage": stage, "course_id": course},
            "evidence_json": {"sources": {"paa": 1}}, "metrics_json": metrics}


def test_value_estimate_from_own_numbers_and_none_without_them():
    econ = strategy.economics(SNAP)
    est = scoring.value_estimate(_biz_topic("BUYING", "c-drop", volume=2400, difficulty=20), econ)
    # 2400 searches x 15% (easy to rank) x 5% enquiry rate = 18 enquiries; x 1/9 x 45,000
    assert est["leads"] == 18.0 and est["students"] == 2.0 and est["monthly"] == 90000
    assert est["per_lead"] == 5000 and est["course"] == "NEET Dropper 2027"
    no_volume = scoring.value_estimate(_biz_topic("BUYING", "c-drop"), econ)
    assert no_volume["monthly"] is None and no_volume["per_lead"] == 5000
    assert scoring.value_estimate(_biz_topic("BUYING", "c-free"), econ) is None
    assert scoring.value_estimate(_biz_topic("BUYING", None), econ) is None


def test_money_outranks_browsing():
    econ = strategy.economics(SNAP)
    brief = {"strategy": {"priority_courses": [{"course_id": "c-drop", "why": "most revenue"}]}}
    buying = scoring.score(_biz_topic("BUYING", "c-drop", volume=2400, difficulty=20), brief, None, econ)
    learning = scoring.score(_biz_topic("LEARNING", "c-crash", volume=9000, difficulty=20), brief, None, econ)
    assert buying["score"] > learning["score"]
    assert buying["parts"]["buyer"]["value"] == 1.0 and learning["parts"]["buyer"]["value"] == 0.15


def test_explain_leads_with_the_money_and_the_plan():
    econ = strategy.economics(SNAP)
    brief = {"strategy": {"summary": "Push the dropper course nationwide.", "market_scope": "NATIONAL",
                          "priority_courses": [{"course_id": "c-drop", "why": "it earns 9 lakh a year"}]},
             "local_areas": ["Indore"]}

    def scored(t):
        sc = scoring.score(t, brief, None, econ)
        return {**t, "score": sc["score"], "score_json": {"parts": sc["parts"], "notes": sc["notes"],
                                                          "value": sc["value"]}}
    top = scored({**_biz_topic("BUYING", "c-drop", volume=2400, difficulty=20), "title": "NEET dropper fees in Indore"})
    other = scored(_biz_topic("LEARNING", "c-crash", volume=2400, difficulty=20))
    why = scoring.explain(top, [other], brief, None)
    assert why["reasons"][0] == ("If it reaches the top results it could bring about 18 enquiries a month: "
                                 "about ₹90,000 a month in fees")
    assert why["reasons"][1] == ("Each enquiry from it is worth about ₹5,000 to you (1 in 9 enquiries for NEET "
                                 "Dropper 2027 becomes a student, and one student pays you ₹45,000)")
    assert "It sells a course your plan puts first: it earns 9 lakh a year" in why["reasons"]
    assert not any("Indore" in r for r in why["reasons"])  # a national plan does not sell the city
    assert why["value"]["monthly"] == 90000 and why["plan"] == "Push the dropper course nationwide."
    assert why["versus"][0]["lost_on"].startswith("it is worth less to you (about ₹")
