"""Blog writer (Use this topic) and blog engine (autopilot): no database, no network."""
from __future__ import annotations

import asyncio
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import engine, finder, images, llm, providers, store, writer  # noqa: E402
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
    monkeypatch.setattr(store, "institute_posts", lambda db, i, limit=80, destination_id=None: [])
    monkeypatch.setattr(writer, "_sanitize", lambda html: html)

    class _S:
        def __enter__(self):
            return None

        def __exit__(self, *a):
            return False
    monkeypatch.setattr(writer.btdb, "session", lambda: _S())

    async def for_post(institute_id, opts, **kw):
        if opts.cover == "NONE" and not opts.inline:
            return {"cover": None, "inline": [], "generated": 0}
        return {"cover": {"url": "https://cdn/cover.png", "alt": kw["title"]},
                "inline": [{"url": "https://cdn/in1.png", "alt": kw["sections"][0] if kw["sections"] else "x"}],
                "generated": 2}
    monkeypatch.setattr(images, "for_post", for_post)
    monkeypatch.setattr(images, "credits_per_image", lambda: __import__("decimal").Decimal("5"))


def test_write_runs_every_step_rewrites_once_and_fills_the_editor_fields(monkeypatch):
    calls = _fake_ai(monkeypatch)
    _fake_web(monkeypatch)
    steps = []

    async def step(name):
        steps.append(name)
    cost = RunCost()
    post = asyncio.run(writer.write(AGENT, TOPIC, cost=cost, step=step, econ=ECON))
    # the draft used a banned phrase, so it was written again with the problem listed
    assert calls == ["write.research", "write.outline", "write.draft", "write.check", "write.draft", "write.check"]
    assert steps == ["research", "outline", "write", "check", "write", "check", "images", "seo"]
    # default options: an AI cover and one image inside; both generated and charged at the image price
    assert post["cover_image_url"] == "https://cdn/cover.png" and post["images_generated"] == 2
    assert cost.summary()["images"] == 2 and cost.summary()["extra_credits"] == 10
    assert '<img src="https://cdn/in1.png"' in post["content_html"]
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
    # a mix saved as three groups becomes one share per type (40 -> 20 + 20, 30 -> 10 + 10 + 10)
    s = {"enabled": True, "mix": {"compare": 40, "lists": 30, "guides": 30}}
    assert engine.settings_of(_agent(s)).mix == {"comparison": 20, "alternatives": 20, "best_list": 30,
                                                 "how_to": 10, "trend": 10, "case_study": 10}
    assert engine.next_group(_agent(s), IST_MON_3AM) == "best_list"
    runs = [{"day": "2026-12-01", "group": "compare", "status": "drafted", "credits": 12.5},
            {"day": "2026-12-02", "group": "compare", "status": "published", "credits": 10},
            {"day": "2026-12-03", "group": "lists", "status": "failed", "credits": 1},
            {"day": "2026-11-30", "group": "guides", "status": "drafted", "credits": 99}]
    # runs from before count as their group's first type: two comparisons done, best-of list is furthest behind
    assert engine.next_group(_agent(s, runs), IST_MON_3AM) == "best_list"
    assert engine.credits_this_month(_agent(s, runs), IST_MON_3AM) == pytest.approx(23.5)


def test_engine_settings_validate_mix_emails_and_schedule():
    s = engine.EngineSettings.model_validate({"mix": {"compare": 0, "lists": 0, "guides": 0},
                                              "reviewer_emails": ["a@b.in", "nope", " c@d.com "],
                                              "schedule": {"weekdays": [9, 2, 2, 7], "time": "25:70", "tz": "Nowhere/X"}})
    assert s.mix == engine.DEFAULT_MIX and s.reviewer_emails == ["a@b.in", "c@d.com"]
    assert s.approval == "REVIEW" and s.enabled is False
    assert s.schedule.weekdays == [2, 7] and s.schedule.time == "23:59" and s.schedule.tz is None
    assert s.images.cover == "AI" and s.images.inline == 1
    with pytest.raises(Exception):
        engine.EngineSettings.model_validate({"schedule": {"every": 0}})
    # settings saved before the schedule existed keep working
    old = engine.EngineSettings.model_validate({"frequency": "THREE_A_WEEK", "run_hour": 5})
    assert (old.schedule.repeat, old.schedule.weekdays, old.schedule.time) == ("WEEKLY", [1, 3, 5], "05:00")


def _sched(**kw):
    return engine.Schedule.model_validate(kw)


def test_schedule_repeats_daily_weekly_biweekly_monthly_custom():
    from datetime import date
    mon = date(2026, 12, 21)  # a Monday
    days = [mon + timedelta(days=i) for i in range(28)]

    def on(sch):
        return [d.isoformat() for d in days if engine.runs_on(sch, d)]
    assert len(on(_sched(repeat="DAILY"))) == 28
    assert on(_sched(repeat="WEEKLY", weekdays=[2, 5]))[:3] == ["2026-12-22", "2026-12-25", "2026-12-29"]
    assert on(_sched(repeat="BIWEEKLY", weekdays=[1], start_date="2026-12-21")) == ["2026-12-21", "2027-01-04"]
    assert on(_sched(repeat="MONTHLY", day_of_month=5)) == ["2027-01-05"]
    assert engine.runs_on(_sched(repeat="MONTHLY", day_of_month=31), date(2027, 2, 28))  # the last day
    assert on(_sched(repeat="CUSTOM", every=3, unit="DAY", start_date="2026-12-21"))[:3] == [
        "2026-12-21", "2026-12-24", "2026-12-27"]
    assert on(_sched(repeat="CUSTOM", every=3, unit="WEEK", weekdays=[3], start_date="2026-12-21")) == [
        "2026-12-23", "2027-01-13"]
    assert not engine.runs_on(_sched(repeat="DAILY", start_date="2026-12-25"), mon)


def test_next_run_is_the_next_slot_in_the_schedule_time_zone():
    a = _agent({"enabled": True, "schedule": {"repeat": "WEEKLY", "weekdays": [3], "time": "09:30",
                                              "tz": "Asia/Kolkata"}})
    nxt = engine.next_run(a, IST_MON_3AM)
    assert nxt.isoformat().startswith("2026-12-23T09:30") and str(nxt.tzinfo) == "Asia/Kolkata"
    assert engine.next_run(_agent({"enabled": False}), IST_MON_3AM) is None
    due = _agent({"enabled": True, "schedule": {"repeat": "DAILY", "time": "02:00"}})
    assert engine.next_run(due, IST_MON_3AM) == engine.local_now(due, IST_MON_3AM)  # due now
    done = _agent({"enabled": True, "schedule": {"repeat": "DAILY", "time": "02:00"}}, last_day="2026-12-21")
    assert engine.next_run(done, IST_MON_3AM).isoformat().startswith("2026-12-22T02:00")


# ----------------------------------------------------------------------
# images
# ----------------------------------------------------------------------
def test_image_options_count_what_may_be_generated():
    assert images.ImageOptions().max_generated() == 2  # AI cover + 1 inside (library first may fall back)
    assert images.ImageOptions(cover="LIBRARY", inline=2, source="LIBRARY").max_generated() == 0
    assert images.ImageOptions(cover="NONE", inline=2, source="AI").max_generated() == 2
    with pytest.raises(Exception):
        images.ImageOptions(inline=3)


def test_images_go_after_alternate_sections_and_leftovers_at_the_end():
    html = "<p>intro</p><h2>A</h2><p>a</p><h2>B</h2><p>b</p><h2>C</h2><p>c</p>"
    out = images.insert_after_sections(html, ["[1]", "[2]", "[3]"])
    assert out == "<p>intro</p><h2>A</h2><p>a</p>[1]<h2>B</h2><p>b</p><h2>C</h2><p>c</p>[2][3]"
    assert images.figure("https://x/a.png", 'He said "hi"') == (
        '<figure><img src="https://x/a.png" alt="He said &quot;hi&quot;" loading="lazy"></figure>')


def test_for_post_prefers_the_library_and_generates_only_what_is_missing(monkeypatch):
    lib = [{"url": "https://cdn/classroom.jpg", "about": "students in our classroom", "width": 1600, "height": 900}]
    monkeypatch.setattr(images, "library", lambda i, limit=60: lib)

    async def pick(slots, library, *, ctx):
        return {"inline1": {"url": library[0]["url"], "alt": "Students in class"}}
    made = []

    async def gen(i, prompt, *, aspect="16:9", user_id=None):
        made.append(prompt)
        return "https://cdn/gen.png"
    monkeypatch.setattr(images, "pick_from_library", pick)
    monkeypatch.setattr(images, "generate", gen)
    out = asyncio.run(images.for_post("inst", images.ImageOptions(cover="AI", inline=2, source="LIBRARY_FIRST"),
                                      title="Fees", blog_type="How-to guide", sections=["S1", "S2", "S3"],
                                      brand="Sharma", ctx=None))
    assert out["cover"] == {"url": "https://cdn/gen.png", "alt": "Fees"}
    # inline 1 from the library; inline 2 (section S3: images follow every other section) generated
    assert out["inline"] == [{"url": "https://cdn/classroom.jpg", "alt": "Students in class"},
                             {"url": "https://cdn/gen.png", "alt": "S3"}]
    assert out["generated"] == 2 and len(made) == 2


def test_write_estimate_adds_image_credits(monkeypatch):
    monkeypatch.setattr(finder, "estimate_credits", lambda usd=0: __import__("decimal").Decimal(str(round(usd * 100, 2))))
    monkeypatch.setattr(images, "credits_per_image", lambda: __import__("decimal").Decimal("5"))
    est = writer.estimate(writer.WriteOptions(length="LONG", images=images.ImageOptions(cover="AI", inline=2)))
    assert est == {"length": "LONG", "text_credits": 20.0, "image_credits": 15.0, "credits_per_image": 5.0,
                   "max_generated_images": 3, "total_credits": 35.0}
    none = writer.estimate(writer.WriteOptions(images=images.ImageOptions(cover="NONE", inline=0)), "SHORT")
    assert none["image_credits"] == 0 and none["total_credits"] == 8.0


def test_charge_adds_image_credits_to_the_text(monkeypatch):
    run = RunCost()
    run.add_images(2, 5)
    assert run.summary()["extra_credits"] == 10 and run.summary()["images"] == 2


def test_engine_saves_a_draft_never_published_by_default():
    body = engine.post_body({"title": "T", "content_html": "<p>x</p>", "tags": ["a"]}, "Team")
    assert body["status"] == "DRAFT" and body["source"] == "AI" and body["author_name"] == "Team"
