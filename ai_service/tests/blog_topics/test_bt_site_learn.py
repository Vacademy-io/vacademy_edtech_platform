"""Blog engine learns from its website: posts, selling pages, gaps and house style (no network)."""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import clustering, scoring, site_learn, writer  # noqa: E402

POST_HTML = """<html lang="en-IN"><head><title>AI Calling for Car Dealerships | Brand</title>
<meta name="description" content="Book better test drives."></head><body><nav><a href="/pricing/">Pricing</a></nav>
<main><h1>AI Calling for Car Dealerships: Book Better Test Drives</h1><h2>Key takeaways</h2><p>One call costs ₹4.</p>
<h2>Why dealers miss leads</h2><table><tr><td>x</td></tr></table><h2>Frequently asked questions</h2>
<h2>Sources</h2><a href="/industries/automotive/">Automotive</a> <a href="/demo/">Demo</a>
<a href="https://other.com/x">x</a></main></body></html>"""


def test_page_kinds():
    assert site_learn.page_kind("/compare/brand-vs-ringg/") == "compare"
    assert site_learn.page_kind("/industries/healthcare/") == "industry"
    assert site_learn.page_kind("/for/schools/") == "industry"
    assert site_learn.page_kind("/use-cases/payment-reminders/") == "use_case"
    assert site_learn.page_kind("/pricing/") == "pricing"
    assert site_learn.page_kind("/demo/") == "demo"
    assert site_learn.page_kind("/voices-and-languages/") == "product"
    for skip in ("/", "/privacy/", "/terms/", "/delete-account/", "/careers/", "/blog/tag/ai/"):
        assert site_learn.page_kind(skip) is None


def test_read_page_takes_what_the_page_says_about_itself():
    p = site_learn.read_page("https://yourdomain.com/blog/ai-calling-for-car-dealerships/", POST_HTML, ["Brand"])
    assert p["title"] == "AI Calling for Car Dealerships: Book Better Test Drives"
    assert p["description"] == "Book better test drives."
    assert p["headings"] == ["Key takeaways", "Why dealers miss leads", "Frequently asked questions", "Sources"]
    assert p["links"] == ["/industries/automotive/", "/demo/"]  # same site only, nav left out
    assert p["has_faq"] and p["has_takeaways"] and p["has_sources"] and p["has_table"]
    assert p["lang"] == "en-in" and p["money"] == "₹"


def _page(path, kind, title):
    return {"path": path, "url": "https://yourdomain.com" + path, "kind": kind, "title": title, "description": None}


def test_gaps_are_selling_pages_no_post_is_about():
    posts = [
        {"path": "/blog/ai-calling-for-car-dealerships/", "title": "AI Calling for Car Dealerships", "headings": []},
        {"path": "/blog/ai-calling-vs-human-telecalling/", "title": "AI Calling vs Human Telecalling", "headings": []},
        {"path": "/blog/ai-customer-feedback-calls/", "title": "AI Customer Feedback Calls: A Survey Script",
         "headings": []},
    ]
    pages = [
        _page("/industries/automotive/", "industry", "AI calling for car and two-wheeler dealerships"),
        _page("/compare/brand-vs-telecallers/", "compare", "Brand vs an in-house telecalling team"),
        _page("/use-cases/feedback-surveys/", "use_case", "Feedback and NPS calls"),
        _page("/industries/healthcare/", "industry", "AI calling for clinics and hospitals"),
        _page("/use-cases/payment-reminders/", "use_case", "Payment reminder calls"),
        _page("/industries/", "industry", "Industries"),           # an index page: never a gap
        _page("/pricing/", "pricing", "Pricing"),                  # not a kind a post fills
    ]
    gaps = [g["path"] for g in site_learn.find_gaps(pages, posts, ["Brand"])]
    assert gaps == ["/industries/healthcare/", "/use-cases/payment-reminders/"]


def test_house_style_is_measured_from_the_posts():
    posts = [site_learn.read_page(f"https://yourdomain.com/blog/p{i}/", POST_HTML, ["Brand"]) for i in range(3)]
    st = site_learn.house_style(posts)
    assert st["posts"] == 3 and st["faq"] == 1.0 and st["takeaways"] == 1.0 and st["tables"] == 1.0
    assert st["language"] == "en-in" and st["money"] == "₹"
    assert st["top_links"][:2] == ["/industries/automotive/", "/demo/"]
    assert site_learn.house_style([]) == {}


def _agent_with_site():
    return {"id": "a1", "institute_id": "i1", "destination_id": "d1", "name": "Brand", "cursor_json": {"site": {
        "learned_at": "2026-12-22T00:00:00+00:00",
        "posts": [{"slug": "ai-calling-for-car-dealerships", "url": "https://yourdomain.com/blog/ai-calling-for-car-dealerships/",
                   "title": "AI Calling for Car Dealerships", "headings": ["Why dealers miss leads"]}],
        "pages": [_page("/industries/healthcare/", "industry", "AI calling for clinics"),
                  _page("/pricing/", "pricing", "Pricing"), _page("/about/", "product", "About")],
        "gaps": [{**_page("/industries/healthcare/", "industry", "AI calling for clinics"),
                  "description": "Confirm appointments and cut no-shows"}],
        "style": {"posts": 1, "median_words": 1300, "avg_sections": 9.6, "faq": 0.96, "takeaways": 0.92,
                  "sources": 0.48, "tables": 0.9, "language": "en-in", "money": "₹",
                  "example_headings": ["Key takeaways", "Costs"], "top_links": ["/demo/", "/pricing/"]},
    }}}


def test_gaps_become_research_signals_and_posts_keep_real_titles():
    agent = _agent_with_site()
    sig = site_learn.gap_signals(agent)
    assert sig == [{"source": "site_gap", "text": "AI calling for clinics: Confirm appointments and cut no-shows",
                    "url": "https://yourdomain.com/industries/healthcare/",
                    "meta": {"kind": "industry", "page": "/industries/healthcare/"}}]
    posts = site_learn.learned_posts(agent)
    assert posts[0]["title"] == "AI Calling for Car Dealerships" and posts[0]["about"] == "Why dealers miss leads"
    assert [p["path"] for p in site_learn.money_pages(agent)] == ["/industries/healthcare/", "/pricing/", "/about/"]


def test_the_writer_follows_the_house_style_and_leads_to_the_page():
    agent = _agent_with_site()
    brief = site_learn.style_brief(agent)
    assert "about 1300 words" in brief and "FAQ: yes" in brief and "sources: no" in brief and "₹" in brief
    topic = {"plan_json": {"target_page": "/industries/healthcare/"}}
    target = site_learn.target_for(agent, topic)
    assert target["url"] == "https://yourdomain.com/industries/healthcare/"
    html = writer.assemble(writer.Article(title="t", excerpt="e", seo_title="s", seo_description="d", html="<p>x</p>",
                                          faq=[], tags=[]),
                           {"pages": []}, course=None, site=None, today="23 Dec 2026", cta=target, brand="Brand")
    assert '<a href="https://yourdomain.com/industries/healthcare/">AI calling for clinics</a>' in html


def test_a_topic_that_fills_a_gap_scores_higher_and_says_why():
    base = {"title": "AI calls for clinics", "primary_keyword": "ai calling for clinics", "intent": "COMMERCIAL",
            "buyer_fit": 2, "format": "HOW_TO", "metrics_json": {}, "plan_json": {"target_page": "/industries/healthcare/"},
            "evidence_json": {"sources": {"serp": 2}}}
    gap = {**base, "evidence_json": {"sources": {"serp": 2, "site_gap": 1}}}
    assert scoring.fills_gap(gap) and not scoring.fills_gap(base)
    assert scoring.score(gap)["score"] > scoring.score(base)["score"]
    assert scoring.reasons(gap)[0].startswith("It fills a gap on your website: no post leads to /industries/healthcare/")
    assert scoring.reasons(base)[0] == "It sends its readers to /industries/healthcare/"


def test_topic_grouping_sees_the_pages_and_keeps_only_real_target_pages():
    agent = _agent_with_site()
    prompt = clustering._prompt({}, [{"source": "site_gap", "text": "AI calling for clinics", "hits": 1}], [], [],
                                pages=site_learn.money_pages(agent), gaps=site_learn.learned(agent)["gaps"])
    assert "/industries/healthcare/ | industry | AI calling for clinics | NO POST" in prompt
    out = clustering.ClusterOut.model_validate({"topics": [
        {"title": "AI calls for clinics", "primary_keyword": "ai calling for clinics", "format": "HOW_TO",
         "intent": "COMMERCIAL", "buyer_fit": 2, "why_now": "gap", "kind": "NEW", "signal_ids": [1],
         "target_page": "/industries/healthcare/"},
        {"title": "Made up", "primary_keyword": "made up", "format": "HOW_TO", "intent": "COMMERCIAL",
         "buyer_fit": 2, "why_now": "x", "kind": "NEW", "signal_ids": [1], "target_page": "/not-a-page/"},
    ]})
    rows = clustering.to_rows(out, [{"id": 1, "source": "site_gap", "text": "x"}], [], [],
                              page_paths={p["path"] for p in site_learn.money_pages(agent)})
    assert rows[0]["plan"]["target_page"] == "/industries/healthcare/"
    assert rows[1]["plan"]["target_page"] is None


def test_learning_is_weekly_and_only_for_websites():
    agent = _agent_with_site()
    from datetime import datetime, timezone
    assert not site_learn.stale(agent, datetime(2026, 12, 25, tzinfo=timezone.utc))
    assert site_learn.stale(agent, datetime(2026, 12, 30, tzinfo=timezone.utc))
    assert site_learn.stale({"cursor_json": {}})
    assert asyncio.run(site_learn.learn_for({"id": "own", "destination_id": None})) is None
    assert site_learn.summary({"id": "own", "destination_id": None}) is None
    s = site_learn.summary(agent)
    assert s["gaps"][0]["path"] == "/industries/healthcare/" and s["pages"] == {"industry": 1, "pricing": 1, "product": 1}
