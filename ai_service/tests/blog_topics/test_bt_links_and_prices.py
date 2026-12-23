"""Links to the website open, and cost examples use the website's real plans."""
from __future__ import annotations

import asyncio
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import links, site_learn, writer  # noqa: E402

POSTS = [
    {"slug": "ai-copy-checking-cost-for-schools", "url": "https://yourdomain.com/blog/ai-copy-checking-cost-for-schools/"},
    {"slug": "acadine-alternatives-ai-answer-sheet-checking",
     "url": "https://yourdomain.com/blog/acadine-alternatives-ai-answer-sheet-checking/"},
    {"slug": "how-accurate-is-ai-copy-checking", "url": None},
]
PAGES = [{"url": "https://yourdomain.com/pricing/", "path": "/pricing/"},
         {"url": "https://yourdomain.com/compare/acadine/", "path": "/compare/acadine/"}]


def _fix(html, live=()):
    async def opens(u):
        return u in live
    return asyncio.run(links.fix(html, posts=POSTS, pages=PAGES, blog_url="https://yourdomain.com/blog",
                                 own_hosts=["yourdomain.com"], opens=opens))


def test_slugs_and_bare_paths_become_real_addresses():
    html = ('<p><a href="ai-copy-checking-cost-for-schools">cost</a> '
            '<a href="/how-accurate-is-ai-copy-checking">accuracy</a> '
            '<a href="/pricing">pricing</a> '
            '<a href="https://www.yourdomain.com/blog/acadine-alternatives-ai-answer-checking/">near miss</a> '
            '<a href="https://other.com/report">source</a></p>')
    out, stats = _fix(html)
    assert 'href="https://yourdomain.com/blog/ai-copy-checking-cost-for-schools/"' in out
    assert 'href="https://yourdomain.com/blog/how-accurate-is-ai-copy-checking/"' in out  # no url known: built
    assert 'href="https://yourdomain.com/pricing/"' in out
    assert 'href="https://yourdomain.com/blog/acadine-alternatives-ai-answer-sheet-checking/"' in out
    assert 'href="https://other.com/report"' in out  # another website's link is a fact's source: kept
    assert stats == {"fixed": 4, "removed": 0}


def test_a_link_to_a_page_that_does_not_open_is_removed_but_its_words_stay():
    html = '<p>See <a href="/teacher-review">teacher review</a> and <a href="/made-up-page">this page</a>.</p>'
    out, stats = _fix(html, live={"https://yourdomain.com/teacher-review"})
    assert '<a href="https://yourdomain.com/teacher-review">teacher review</a>' in out
    assert "this page" in out and "made-up-page" not in out
    assert stats == {"fixed": 1, "removed": 1}


def test_on_a_vacademy_site_an_unknown_slug_is_unlinked():
    async def never(u):
        raise AssertionError("nothing to check without a website address")
    out, stats = asyncio.run(links.fix('<a href="no-such-post">x</a> <a href="ai-copy-checking-cost-for-schools">y</a>',
                                       posts=[{"slug": "ai-copy-checking-cost-for-schools"}], pages=[],
                                       blog_url=None, own_hosts=[], opens=never))
    assert out == 'x <a href="ai-copy-checking-cost-for-schools">y</a>' and stats["removed"] == 1


def test_the_writer_gets_the_pricing_page_and_post_addresses():
    html = ("<main><h1>Pricing</h1><p>Starter ₹25,000 / year 35,000 pages · ₹0.71 a page. Add pages at ₹0.82."
            "</p><p>Scale ₹5,00,000 / year 11,00,000 pages · ₹0.45 a page</p></main>")
    page = site_learn.read_page("https://yourdomain.com/pricing/", html, ["brand"], keep_text=True)
    assert "₹0.82" in page["text"] and "11,00,000" in page["text"]
    assert "text" not in site_learn.read_page("https://yourdomain.com/blog/x/", html, ["brand"])
    agent = {"cursor_json": {"site": {"pages": [{"kind": "pricing", **page}]}}}
    assert site_learn.pricing_text(agent).startswith("https://yourdomain.com/pricing/: ")
    topic = {"id": "t1", "title": "T", "primary_keyword": "k", "format": "HOW_TO", "plan_json": {}}
    ctx = writer._context(topic, {}, {}, None, [{**POSTS[0], "title": "What it costs a school"}])
    assert "- https://yourdomain.com/blog/ai-copy-checking-cost-for-schools/ | What it costs a school" in ctx
