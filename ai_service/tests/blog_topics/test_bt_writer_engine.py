"""Blog writer (Use this topic) and blog engine (autopilot): no database, no network."""
from __future__ import annotations

import asyncio
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine, finder, llm, providers, store, writer  # noqa: E402
from app.services.blog_topics.cost import RunCost  # noqa: E402


# ----------------------------------------------------------------------
# writer pieces
# ----------------------------------------------------------------------
def test_page_text_drops_scripts_and_chrome():
    html = ("<html><head><style>.a{}</style><script>var x=1</script></head><body><nav>Menu</nav>"
            "<h1>Fees&nbsp;2027</h1><p>Allen &amp; Aakash</p><footer>(c)</footer></body></html>")
    assert writer.page_text(html) == "Fees 2027 Allen & Aakash"
    assert writer.page_text(None) == ""


def test_banned_phrases_found_in_text_not_tags():
    assert writer.banned_found("<p>Let us <b>delve</b> into it. In conclusion, join.</p>") == ["delve", "in conclusion"]
    assert writer.banned_found("<p>Plain and useful.</p>") == []


def test_assemble_adds_faq_enquiry_and_only_used_sources():
    art = writer.Article(title="t", excerpt="e", seo_title="s", seo_description="d",
                         html='<p>Fees are <a href="https://a.com/x">₹45,000</a>.</p>',
                         faq=[writer.Faq(q="Is it online?", a="Yes <b>live</b>")], tags=[])
    research = {"pages": [{"url": "https://a.com/x", "title": "A fees"}, {"url": "https://b.com", "title": "B"}]}
    html = writer.assemble(art, research, course={"name": "NEET Dropper"}, site="https://x.in", today="21 Dec 2026")
    assert "<h2>Frequently asked questions</h2><h3>Is it online?</h3><p>Yes &lt;b&gt;live&lt;/b&gt;</p>" in html
    assert '<h2>Interested in NEET Dropper?</h2>' in html and '<a href="https://x.in">Enquire now</a>' in html
    assert '<li><a href="https://a.com/x">A fees</a> (checked on 21 Dec 2026)</li>' in html
    assert "https://b.com" not in html


def test_write_view_marks_a_stale_job_failed():
    old = (datetime.now(timezone.utc) - timedelta(minutes=10)).isoformat()
    assert writer.view({"id": "j", "status": "running", "step": "write", "started_at": old})["status"] == "failed"
    done = writer.view({"id": "j", "status": "done", "post": {"title": "x"}, "started_at": old})
    assert done["post"] == {"title": "x"} and done["steps"] == list(writer.STEPS)


TOPIC = {"id": "t1", "title": "Allen vs Aakash for NEET droppers", "primary_keyword": "allen vs aakash",
         "format": "COMPARISON", "language": "en", "kind": "NEW",
         "plan_json": {"competitors": ["Allen"], "course_id": "c-drop", "stage": "BUYING", "angle": "fees"},
         "questions_json": ["Which is cheaper?"], "evidence_json": {}}
AGENT = {"id": "a1", "institute_id": "inst", "settings_json": {}, "cursor_json": {"rivals": [
    {"name": "Allen Career Institute", "domain": "allen.ac.in", "source": "maps"}]},
    "brief_json": {"brand": "Sharma Academy", "selling_points": ["Batches of 30"], "own_hosts": ["sharma.in"]}}
ECON = {"c-drop": {"name": "NEET Dropper 2027", "value": 45000, "rate": 0.11, "currency": "INR"}}


def _fake_ai(monkeypatch, *, first_check_ok=True):
    calls = []
    checks = iter([first_check_ok, True])

    async def ask(system, user, output, *, purpose, ctx=None, max_tokens=0):
        calls.append(purpose)
        if output is writer.Research:
            return writer.Research(facts=[writer.Fact(fact="Allen fee is 1.6 lakh", url="https://allen.ac.in"),
                                          writer.Fact(fact="made up", url="https://not-fetched.com")],
                                   covered=["fees"], missing=["batch size"])
        if output is writer.Outline:
            return writer.Outline(title="Allen vs Aakash (2027)", answer_first="a", sections=[], faq=["q"])
        if output is writer.Article:
            html = ('<p>Allen costs <a href="https://allen.ac.in">1.6 lakh</a>.</p>' if "FAILED" in user
                    else "<p>Let us delve into fees.</p>")
            return writer.Article(title="Allen vs Aakash for NEET droppers (2027)", excerpt="Fees compared.",
                                  seo_title="Allen vs Aakash for NEET droppers: fees, batches and results 2027",
                                  seo_description="d" * 200, html=html, faq=[], tags=["NEET", "allen"])
        if output is writer.Check:
            return writer.Check(ok=next(checks), unsupported_claims=[], problems=[])
        raise AssertionError(output)
    monkeypatch.setattr(llm, "ask", ask)
    return calls


def _fake_web(monkeypatch):
    class FakeSerper:
        async def serp(self, q, **kw):
            return {"organic": [{"url": "https://pw.live/x", "title": "PW", "rank": 1}]}

    async def fetch_text(url, **kw):
        return f"<p>page {url}</p>"
    monkeypatch.setattr(providers, "serper", lambda: FakeSerper())
    monkeypatch.setattr(providers, "fetch_text", fetch_text)
    monkeypatch.setattr(store, "institute_posts", lambda db, i, limit=80: [])
    monkeypatch.setattr(writer, "_sanitize", lambda html: html)

    class _S:
        def __enter__(self):
            return None

        def __exit__(self, *a):
            return False
    monkeypatch.setattr(writer.btdb, "session", lambda: _S())


def test_write_runs_every_step_rewrites_once_and_fills_the_editor_fields(monkeypatch):
    calls = _fake_ai(monkeypatch)
    _fake_web(monkeypatch)
    steps = []

    async def step(name):
        steps.append(name)
    post = asyncio.run(writer.write(AGENT, TOPIC, cost=RunCost(), step=step, econ=ECON))
    # the draft used a banned phrase, so it was written again with the problem listed
    assert calls == ["write.research", "write.outline", "write.draft", "write.check", "write.draft", "write.check"]
    assert steps == ["research", "outline", "write", "check", "write", "check", "seo"]
    assert post["needs_review"] is False and post["review_notes"] == []
    assert post["slug"] == "allen-vs-aakash" and post["tags"][:2] == ["allen vs aakash", "NEET"]
    assert len(post["seo_title"]) <= 60 and len(post["seo_description"]) <= 160
    assert post["category"] == "Comparison" and post["template"] == "SIDEBAR_TOC"
    assert post["recommended_course_ids"] == ["c-drop"]
    assert "<h2>Interested in NEET Dropper 2027?</h2>" in post["content_html"]
    assert "https://sharma.in" in post["content_html"]
    # the rival's own page was read for the comparison, and it is the source the post links
    assert post["sources"] == [{"url": "https://allen.ac.in", "title": "Allen Career Institute"}]


def test_write_flags_for_review_when_the_rewrite_still_fails(monkeypatch):
    _fake_ai(monkeypatch)

    async def ask(system, user, output, *, purpose, ctx=None, max_tokens=0):
        if output is writer.Check:
            return writer.Check(ok=False, unsupported_claims=["Allen has 2 lakh students"], problems=[])
        return await orig(system, user, output, purpose=purpose, ctx=ctx, max_tokens=max_tokens)
    orig = llm.ask
    monkeypatch.setattr(llm, "ask", ask)
    _fake_web(monkeypatch)

    async def step(_):
        return None
    post = asyncio.run(writer.write(AGENT, TOPIC, cost=RunCost(), step=step, econ=ECON))
    assert post["needs_review"] is True
    assert "Unsupported claim: Allen has 2 lakh students" in post["review_notes"]


# ----------------------------------------------------------------------
# finder pick and engine
# ----------------------------------------------------------------------
def test_pick_prefers_the_mix_group_then_the_best():
    pool = [{"id": "a", "format": "HOW_TO"}, {"id": "b", "format": "COMPARISON"}, {"id": "c", "format": "TREND"}]
    assert [t["id"] for t in finder._pick(pool, ("COMPARISON", "ALTERNATIVES"))] == ["b", "a", "c"]
    assert [t["id"] for t in finder._pick(pool, ("BEST_LIST",))] == ["a", "b", "c"]
    assert finder._pick(pool, None) == pool


def _agent(engine_settings, runs=None, last_day=None):
    return {"id": "a", "institute_id": "i", "settings_json": {"tz": "Asia/Kolkata", "engine": engine_settings},
            "cursor_json": {"engine": {"runs": runs or [], "last_run_day": last_day}}}


IST_MON_3AM = datetime(2026, 12, 21, 3, 0, tzinfo=timezone(timedelta(hours=5, minutes=30)))  # a Monday


def test_engine_is_due_by_hour_days_and_once_a_day():
    on = {"enabled": True, "frequency": "DAILY", "run_hour": 2}
    assert engine.is_due(_agent(on), IST_MON_3AM)
    assert not engine.is_due(_agent({**on, "enabled": False}), IST_MON_3AM)
    assert not engine.is_due(_agent({**on, "run_hour": 4}), IST_MON_3AM)
    assert not engine.is_due(_agent(on, last_day="2026-12-21"), IST_MON_3AM)
    assert engine.is_due(_agent({**on, "frequency": "WEEKLY"}), IST_MON_3AM)
    assert not engine.is_due(_agent({**on, "frequency": "WEEKLY"}), IST_MON_3AM + timedelta(days=1))
    assert engine.is_due(_agent({**on, "frequency": "THREE_A_WEEK"}), IST_MON_3AM + timedelta(days=2))


def test_engine_mix_picks_the_group_furthest_behind_and_counts_credits():
    s = {"enabled": True, "mix": {"compare": 40, "lists": 30, "guides": 30}}
    assert engine.next_group(_agent(s), IST_MON_3AM) == "compare"
    runs = [{"day": "2026-12-01", "group": "compare", "status": "drafted", "credits": 12.5},
            {"day": "2026-12-02", "group": "compare", "status": "published", "credits": 10},
            {"day": "2026-12-03", "group": "lists", "status": "failed", "credits": 1},
            {"day": "2026-11-30", "group": "guides", "status": "drafted", "credits": 99}]
    assert engine.next_group(_agent(s, runs), IST_MON_3AM) == "lists"
    assert engine.credits_this_month(_agent(s, runs), IST_MON_3AM) == pytest.approx(23.5)


def test_engine_settings_validate_mix_and_emails():
    s = engine.EngineSettings.model_validate({"mix": {"compare": 0, "lists": 0, "guides": 0},
                                              "reviewer_emails": ["a@b.in", "nope", " c@d.com "]})
    assert s.mix == engine.DEFAULT_MIX and s.reviewer_emails == ["a@b.in", "c@d.com"]
    assert s.approval == "REVIEW" and s.enabled is False
    with pytest.raises(Exception):
        engine.EngineSettings.model_validate({"run_hour": 25})


def test_engine_saves_a_draft_never_published_by_default():
    body = engine.post_body({"title": "T", "content_html": "<p>x</p>", "tags": ["a"]}, "Team")
    assert body["status"] == "DRAFT" and body["source"] == "AI" and body["author_name"] == "Team"
