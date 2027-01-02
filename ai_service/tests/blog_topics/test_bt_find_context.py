"""Find topics around a context only (ONLY mode): a repeat Find must still return the context's topics."""
from __future__ import annotations

import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import context, finder  # noqa: E402

NOW = datetime(2026, 12, 22, 4, 16, 32, tzinfo=timezone.utc)


def _t(i, seen, ctx=None):
    return {"id": i, "last_seen_at": seen.isoformat(), "plan_json": {"context_id": ctx} if ctx else {}}


def test_a_repeat_find_keeps_the_topics_tagged_with_its_context():
    # The repeat run touched nothing (all signals were cached repeats); yesterday's context topics stay.
    pool = [_t("a", NOW - timedelta(days=1), "ctx-1"), _t("b", NOW - timedelta(days=1), "ctx-2"),
            _t("c", NOW - timedelta(days=1))]
    assert [t["id"] for t in finder.about_context(pool, NOW, "ctx-1", None)] == ["a"]


def test_topics_this_run_found_count_too():
    pool = [_t("a", NOW + timedelta(seconds=5)), _t("b", NOW - timedelta(days=2))]
    assert [t["id"] for t in finder.about_context(pool, NOW, "ctx-1", None)] == ["a"]


def test_untagged_topics_fall_back_to_those_seen_since_the_context_was_added():
    added = (NOW - timedelta(days=1, hours=1)).isoformat()
    pool = [_t("old", NOW - timedelta(days=5)), _t("after", NOW - timedelta(days=1))]
    assert [t["id"] for t in finder.about_context(pool, NOW, "ctx-1", added)] == ["after"]
    assert finder.about_context(pool, NOW, "ctx-1", None) == []


def test_added_at_reads_the_kept_context():
    agent = {"cursor_json": {"contexts": [{"id": "ctx-1", "at": "2026-12-21T08:00:00+00:00", "brief": {}}]}}
    assert context.added_at(agent, "ctx-1") == "2026-12-21T08:00:00+00:00"
    assert context.added_at(agent, "nope") is None
    assert context.added_at(agent, None) is None


def test_the_job_view_says_how_many_topics_were_shown():
    job = {"id": "j", "status": "failed", "exclude": ["t1", "t2"]}
    assert finder.view("agent", job, "inst")["shown"] == 2
    assert finder.view("agent", {"id": "j", "status": "failed"}, "inst")["shown"] == 0
