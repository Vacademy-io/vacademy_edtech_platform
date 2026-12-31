"""Readers each engine post brought: counted by the pages showing them, plus Google Search per page."""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine, search_console  # noqa: E402


def _runs():
    return [
        {"id": "r1", "post_id": "p1", "post_title": "AI calling in India", "post_status": "published",
         "post_url": "https://yourdomain.com/blog/ai-calling-in-india/"},
        {"id": "r2", "post_id": "p2", "post_title": "Draft post", "post_status": "drafted"},
        {"id": "r3", "post_id": "p3", "post_title": "Older post", "post_status": "published",
         "post_url": "https://yourdomain.com/blog/older/"},
        {"id": "r4", "status": "skipped"},
    ]


TRAFFIC = {"posts": {"p1": {"visitors": 120, "views": 150, "from_search": 80, "visitors_7d": 40},
                     "p3": {"visitors": 5, "views": 5, "from_search": 0, "visitors_7d": 0}},
           "daily": [{"day": "2026-12-22", "visitors": 30}]}


def test_each_post_and_the_engine_get_their_readers():
    runs = _runs()
    out = engine.with_traffic({"id": "a1", "cursor_json": {}}, runs, TRAFFIC)
    assert runs[0]["traffic"]["visitors"] == 120 and "traffic" not in runs[1]  # a draft has no readers
    assert out["visitors"] == 125 and out["from_search"] == 80 and out["posts_live"] == 2
    assert out["top"][0]["title"] == "AI calling in India" and out["daily"] == TRAFFIC["daily"]
    assert out["google_clicks"] is None  # Search Console not connected: not shown as zero


def test_google_search_per_post_when_search_console_is_connected():
    rows = [{"keys": ["ai calling india", "https://yourdomain.com/blog/ai-calling-in-india/"],
             "impressions": 900, "clicks": 30, "position": 6.0},
            {"keys": ["ai calling agent", "https://yourdomain.com/blog/ai-calling-in-india/"],
             "impressions": 100, "clicks": 2, "position": 16.0}]
    data = search_console.by_query(rows)
    page = data["pages"]["https://yourdomain.com/blog/ai-calling-in-india/"]
    assert page == {"impressions": 1000, "clicks": 32, "position": 7.0}
    agent = {"id": "a1", "cursor_json": {"gsc": {"ok": True, **data}}}
    assert search_console.page_stats(agent, "https://yourdomain.com/blog/ai-calling-in-india") == page
    runs = _runs()
    out = engine.with_traffic(agent, runs, TRAFFIC)
    assert runs[0]["traffic"]["google"]["clicks"] == 32
    assert out["google_clicks"] == 32 and out["google_impressions"] == 1000


def test_results_for_one_post_compare_with_the_period_before():
    runs = _runs()
    before = {"posts": {"p1": {"visitors": 60, "from_search": 20}, "p3": {"visitors": 9, "from_search": 9}}}
    out = engine.with_traffic({"id": "a1", "cursor_json": {}}, runs, TRAFFIC, days=7, post_id="p1", previous=before)
    assert out["days"] == 7 and out["post_id"] == "p1"
    assert out["visitors"] == 120 and [p["post_id"] for p in out["top"]] == ["p1"]
    assert out["previous"] == {"visitors": 60, "from_search": 20}  # only that post's period before
    # the filter offers every published post, not only the filtered one
    assert [p["post_id"] for p in out["posts"]] == ["p1", "p3"]


def test_results_without_the_period_before_say_so():
    out = engine.with_traffic({"id": "a1", "cursor_json": {}}, _runs(), TRAFFIC)
    assert out["previous"] is None and out["days"] == engine.TRAFFIC_DAYS
