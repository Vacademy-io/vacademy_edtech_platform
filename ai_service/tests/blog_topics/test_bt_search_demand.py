"""Real search demand for a website's topics: Google Search Console and Google Trends (no network)."""
from __future__ import annotations

import asyncio
import json
import sys
from datetime import date
from pathlib import Path

import httpx
import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine, finder, scoring, search_console, store, trends  # noqa: E402

# ---------------------------------------------------------------- Google Trends

TIMELINE = [{"value": [10, 0, 50]} for _ in range(39)] + [{"value": [20, 0, 50]} for _ in range(13)] + [
    {"value": [99, 99, 99], "isPartial": True}]


def test_trends_are_relative_and_say_whether_rising():
    out = trends.summarise(["ai calling agent", "ai calling for clinics", "telecaller"], TIMELINE)
    assert out["telecaller"]["relative"] == 100 and out["telecaller"]["trend"] == "steady"
    assert out["ai calling agent"]["trend"] == "rising" and out["ai calling agent"]["change"] == 1.0
    assert out["ai calling for clinics"]["avg"] == 0 and out["ai calling for clinics"]["relative"] == 0
    assert out["ai calling agent"]["weeks"] == 52  # the partial week left out


def test_trends_reads_google_and_fails_quietly():
    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.path == "/trends/api/explore":
            req = json.loads(request.url.params["req"])
            assert [c["keyword"] for c in req["comparisonItem"]] == ["a", "b"] and req["comparisonItem"][0]["geo"] == "IN"
            return httpx.Response(200, text=")]}'\n" + json.dumps({"widgets": [
                {"id": "TIMESERIES", "token": "tok", "request": {"x": 1}}]}))
        if request.url.path == "/trends/api/widgetdata/multiline":
            assert request.url.params["token"] == "tok"
            return httpx.Response(200, text=")]}',\n" + json.dumps({"default": {"timelineData": [
                {"value": [40, 20]} for _ in range(52)]}}))
        return httpx.Response(200, text="ok")

    got = asyncio.run(trends.interest(["a", "b", "a"], "in", transport=httpx.MockTransport(handler)))
    assert got["a"]["relative"] == 100 and got["b"]["relative"] == 50

    busy = httpx.MockTransport(lambda r: httpx.Response(429 if "api" in r.url.path else 200, text=""))
    assert asyncio.run(trends.interest(["a"], "IN", transport=busy)) == {}
    assert asyncio.run(trends.interest([], "IN")) == {}


# ---------------------------------------------------------------- Search Console

def _key():
    from cryptography.hazmat.primitives import serialization
    from cryptography.hazmat.primitives.asymmetric import rsa
    k = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    return k.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                           serialization.NoEncryption()).decode()


@pytest.fixture
def account(monkeypatch):
    acct = {"client_email": "blog@project.iam.gserviceaccount.com", "private_key": _key(),
            "token_uri": "https://oauth2.googleapis.com/token"}
    monkeypatch.setattr(search_console, "account", lambda: acct)
    search_console._token.clear()
    return acct


ROWS = [
    {"keys": ["ai calling agent india", "https://yourdomain.com/"], "impressions": 900, "clicks": 12, "position": 14.2},
    {"keys": ["ai calling agent india", "https://yourdomain.com/blog/a/"], "impressions": 100, "clicks": 3, "position": 30},
    {"keys": ["brand pricing", "https://yourdomain.com/pricing/"], "impressions": 400, "clicks": 90, "position": 1.2},
    {"keys": ["ai receptionist for clinics", "https://yourdomain.com/use-cases/ai-receptionist/"],
     "impressions": 60, "clicks": 0, "position": 22.0},
    {"keys": ["rare search", "https://yourdomain.com/"], "impressions": 3, "clicks": 0, "position": 9.0},
]


def test_search_console_reads_the_website_searches(account):
    seen = {}

    def handler(request: httpx.Request) -> httpx.Response:
        if request.url.host == "oauth2.googleapis.com":
            body = dict(x.split("=") for x in request.content.decode().split("&"))
            assert body["grant_type"].startswith("urn") and body["assertion"].count(".") == 2  # a signed JWT
            return httpx.Response(200, json={"access_token": "at", "expires_in": 3600})
        assert request.headers["Authorization"] == "Bearer at"
        if request.url.path.endswith("/sites"):
            return httpx.Response(200, json={"siteEntry": [
                {"siteUrl": "https://other.com/", "permissionLevel": "siteRestrictedUser"},
                {"siteUrl": "sc-domain:yourdomain.com", "permissionLevel": "siteRestrictedUser"}]})
        seen["path"] = request.url.raw_path.decode()
        seen["body"] = json.loads(request.content)
        return httpx.Response(200, json={"rows": ROWS})

    got = asyncio.run(search_console.read("www.yourdomain.com", transport=httpx.MockTransport(handler),
                                         today=date(2026, 12, 23)))
    assert got["ok"] and got["property"] == "sc-domain:yourdomain.com"
    assert seen["path"].endswith("/sites/sc-domain%3Ayourdomain.com/searchAnalytics/query")
    assert seen["body"]["startDate"] == "2026-11-24" and seen["body"]["endDate"] == "2026-12-21"
    q = got["queries"][0]
    assert q == {"query": "ai calling agent india", "impressions": 1000, "clicks": 15, "position": 14.2,
                 "page": "https://yourdomain.com/"}
    assert got["totals"]["searches"] == 4


def test_search_console_says_why_when_it_cannot_read(account, monkeypatch):
    def no_property(request):
        if request.url.host == "oauth2.googleapis.com":
            return httpx.Response(200, json={"access_token": "at", "expires_in": 3600})
        return httpx.Response(200, json={"siteEntry": [{"siteUrl": "https://other.com/", "permissionLevel": "siteOwner"}]})
    got = asyncio.run(search_console.read("yourdomain.com", transport=httpx.MockTransport(no_property)))
    assert got == {"ok": False, "error": "no_access", "email": "blog@project.iam.gserviceaccount.com"}
    monkeypatch.setattr(search_console, "account", lambda: None)
    assert asyncio.run(search_console.read("yourdomain.com")) == {"ok": False, "error": "not_configured"}


def test_pick_property_prefers_the_domain_property():
    sites = [{"siteUrl": "https://www.yourdomain.com/", "permissionLevel": "siteFullUser"},
             {"siteUrl": "sc-domain:yourdomain.com", "permissionLevel": "siteRestrictedUser"},
             {"siteUrl": "https://unverified.com/", "permissionLevel": "siteUnverifiedUser"}]
    assert search_console.pick_property(sites, "yourdomain.com") == "sc-domain:yourdomain.com"
    assert search_console.pick_property(sites[:1], "yourdomain.com") == "https://www.yourdomain.com/"
    assert search_console.pick_property(sites[2:], "unverified.com") is None


def _agent_with_gsc():
    data = search_console.by_query(ROWS)
    return {"id": "a1", "name": "Brand", "destination_id": "d1",
            "cursor_json": {"gsc": {"ok": True, "property": "sc-domain:yourdomain.com", **data}}}


def test_searches_the_site_nearly_ranks_for_become_signals():
    sig = search_console.signals(_agent_with_gsc(), ["Brand"])
    assert [s["text"] for s in sig] == ["ai calling agent india", "ai receptionist for clinics"]  # not brand, not rare, not #1
    assert sig[0]["meta"] == {"impressions": 1000, "position": 14.2, "volume": 1000}
    q = search_console.lookup(_agent_with_gsc(), "AI calling agent")
    assert q["query"] == "ai calling agent india"
    assert search_console.lookup(_agent_with_gsc(), "ai calling for hospitals") is None


# ---------------------------------------------------------------- scoring and the trail

def test_demand_uses_the_best_real_source_and_says_which():
    assert scoring.demand_source({"volume_total": 1900}) == "planner"
    gsc = {"gsc_impressions": 1000, "gsc_query": "ai calling agent india", "gsc_position": 14.2}
    assert scoring.demand_source(gsc) == "search_console" and scoring.demand_part(gsc) > 0.7
    low = {"trends_relative": 0, "trends_avg": 0}
    high = {"trends_relative": 100, "trends_avg": 60}
    assert scoring.demand_part(low) == 0.05 and scoring.demand_part(high) == pytest.approx(0.85)
    assert scoring.demand_part({}) is None
    t = {"intent": "COMMERCIAL", "buyer_fit": 2, "format": "HOW_TO", "evidence_json": {},
         "metrics_json": {"trends_relative": 80, "trends_avg": 40, "trends_trend": "rising"}}
    parts = scoring.score(t)["parts"]
    assert parts["momentum"]["value"] == 0.8 and parts["volume"]["value"] is not None

    assert engine._check_result("volume", {"metrics_json": gsc}).startswith("Google showed your site 1,000 times")
    assert engine._check_result("volume", {"metrics_json": low}) == \
        "Almost no Google searches for this exact phrase (Google Trends)"
    assert engine._check_result("volume", {"metrics_json": high}) == \
        "Google Trends 100/100 against the other topics in the running"
    assert engine._check_result("momentum", {"metrics_json": {"trends_trend": "rising", "trends_change": 0.4}}) == \
        "Rising on Google Trends (+40% in the last 3 months)"


def test_research_saves_real_demand_on_the_candidates(monkeypatch):
    agent = _agent_with_gsc()
    pool = [{"id": "t1", "primary_keyword": "ai calling agent", "metrics_json": {}},
            {"id": "t2", "primary_keyword": "ai calling for hospitals", "metrics_json": {}}]
    saved = {}

    async def fake_trends(keywords, geo="IN", **kw):
        assert keywords == ["ai calling agent", "ai calling for hospitals"] and geo == "in"
        return {"ai calling agent": {"avg": 20, "relative": 100, "trend": "rising", "change": 0.3},
                "ai calling for hospitals": {"avg": 0, "relative": 0, "trend": "steady", "change": 0}}

    class S:
        def __enter__(self):
            return None

        def __exit__(self, *a):
            return False

    monkeypatch.setattr(trends, "interest", fake_trends)

    class NoSuggest:
        async def suggest(self, q, **kw):
            return [q, q + " price", q + " india"]
    monkeypatch.setattr(finder.providers, "suggest", lambda: NoSuggest())
    monkeypatch.setattr(finder.btdb, "session", lambda: S())
    monkeypatch.setattr(store, "set_metrics", lambda db, tid, m: saved.__setitem__(tid, m))
    asyncio.run(finder.demand(agent, pool, {"country": "in"}))
    assert saved["t1"]["gsc_impressions"] == 1000 and saved["t1"]["trends_relative"] == 100
    assert "gsc_impressions" not in saved["t2"] and saved["t2"]["trends_avg"] == 0
    assert pool[0]["metrics_json"]["gsc_query"] == "ai calling agent india"  # the candidate in memory too
