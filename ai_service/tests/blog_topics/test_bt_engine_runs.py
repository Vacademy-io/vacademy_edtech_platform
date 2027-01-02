"""Blog engine page: a run shows its post as it is now, and why its topic was picked."""
from __future__ import annotations

import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine  # noqa: E402

RUNS = [
    {"id": "r1", "status": "drafted", "post_id": "p1"},   # published later in the Blog list
    {"id": "r2", "status": "drafted", "post_id": "p2"},   # still a draft
    {"id": "r3", "status": "published", "post_id": "p3"},  # taken down later
    {"id": "r4", "status": "drafted", "post_id": "p4"},   # deleted
    {"id": "r5", "status": "skipped", "reason": "No new topic was found today."},
]
POSTS = {
    "p1": {"id": "p1", "status": "PUBLISHED", "slug": "ai-calling-cost"},
    "p2": {"id": "p2", "status": "DRAFT", "slug": "x"},
    "p3": {"id": "p3", "status": "DRAFT", "slug": "y"},
}


def test_a_run_shows_its_post_as_it_is_now():
    out = {r["id"]: r for r in engine.live_runs(RUNS, POSTS, "https://yourdomain.com/blog")}
    assert out["r1"]["post_status"] == "published" and out["r1"]["status"] == "drafted"
    assert out["r1"]["post_url"] == "https://yourdomain.com/blog/ai-calling-cost/"
    assert out["r2"]["post_status"] == "drafted" and "post_url" not in out["r2"]
    assert out["r3"]["post_status"] == "drafted"
    assert out["r4"]["post_status"] == "deleted"
    assert "post_status" not in out["r5"]


def test_no_website_address_for_the_institute_engine():
    out = engine.live_runs(RUNS[:1], POSTS, None)
    assert out[0]["post_status"] == "published" and "post_url" not in out[0]


def test_why_is_kept_small_but_complete():
    why = {"score": 71.5, "reasons": [f"r{i}" for i in range(9)],
           "versus": [{"id": f"t{i}", "title": f"T{i}", "score": 50, "lost_on": "fewer searches", "extra": 1}
                      for i in range(5)],
           "competing_with": [{"name": "Rival"}], "value": None, "context": "About the product",
           "plan": None, "notes": ["n"]}
    w = engine.run_why(why)
    assert len(w["reasons"]) == 6 and len(w["versus"]) == 3
    assert w["versus"][0] == {"id": "t0", "title": "T0", "score": 50, "lost_on": "fewer searches"}
    assert w["context"] == "About the product"
    assert engine.run_why(None) is None
