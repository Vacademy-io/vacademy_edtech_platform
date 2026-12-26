"""Blog engine: posts already on the institute's external websites (no database, no network)."""
from __future__ import annotations

import asyncio
import sys
from contextlib import contextmanager
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import clustering, site_posts  # noqa: E402

SITEMAP_INDEX = """<?xml version="1.0"?>
<sitemapindex xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <sitemap><loc>https://telleo.ai/sitemap-0.xml</loc></sitemap>
</sitemapindex>"""

SITEMAP = """<?xml version="1.0"?>
<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">
  <url><loc>https://telleo.ai/</loc></url>
  <url><loc>https://telleo.ai/blog/</loc></url>
  <url><loc>https://telleo.ai/blog/hindi-ai-calling-agent/</loc></url>
  <url><loc>https://www.telleo.ai/blog/ai-calling-vs-human-telecalling</loc></url>
  <url><loc>https://telleo.ai/blog/tag/ai/</loc></url>
  <url><loc>https://telleo.ai/pricing</loc></url>
  <url><loc>https://other.com/blog/not-ours</loc></url>
  <url><loc>https://telleo.ai/blog/our-engine-post/</loc></url>
</urlset>"""

SITE = {"id": "d1", "blog_url": "https://telleo.ai/blog", "host": "telleo.ai", "path": "/blog"}


def test_slug_of_takes_only_posts_directly_under_the_blog():
    assert site_posts.slug_of("https://telleo.ai/blog/hindi-ai-calling-agent/", "/blog") == "hindi-ai-calling-agent"
    assert site_posts.slug_of("https://telleo.ai/blog/Old-Post.html", "/blog") == "old-post"
    assert site_posts.slug_of("https://telleo.ai/blog/", "/blog") is None
    assert site_posts.slug_of("https://telleo.ai/blog/tag/ai/", "/blog") is None
    assert site_posts.slug_of("https://telleo.ai/blogging-tips", "/blog") is None
    assert site_posts.slug_of("https://telleo.ai/pricing", "/blog") is None
    # A blog at the site root: every one-segment page counts.
    assert site_posts.slug_of("https://evalezy.com/case-study-x/", "") == "case-study-x"


def test_from_urls_keeps_this_host_and_marks_rows_external():
    rows = site_posts.from_urls(
        ["https://telleo.ai/blog/hindi-ai-calling-agent/", "https://www.telleo.ai/blog/hindi-ai-calling-agent",
         "https://other.com/blog/x-y-z"], "telleo.ai", "/blog", "https://telleo.ai/blog")
    assert rows == [{"id": "site:https://telleo.ai/blog/hindi-ai-calling-agent", "slug": "hindi-ai-calling-agent",
                     "title": "Hindi ai calling agent", "url": "https://telleo.ai/blog/hindi-ai-calling-agent",
                     "status": "PUBLISHED", "external": True}]


def test_existing_site_posts_reads_the_sitemap_and_drops_our_own(monkeypatch):
    pages = {"https://telleo.ai/sitemap.xml": SITEMAP_INDEX, "https://telleo.ai/sitemap-0.xml": SITEMAP}

    async def fetch_text(url, **kw):
        return pages.get(url)

    @contextmanager
    def session():
        yield None

    monkeypatch.setattr(site_posts.providers, "fetch_text", fetch_text)
    monkeypatch.setattr(site_posts.btdb, "session", session)
    monkeypatch.setattr(site_posts.store, "destination_sites", lambda db, i, d=None: [SITE])
    site_posts._cache.clear()

    rows = asyncio.run(site_posts.existing_site_posts("inst-1", {"our-engine-post"}))
    assert [r["slug"] for r in rows] == ["hindi-ai-calling-agent", "ai-calling-vs-human-telecalling"]

    # Cached: a second call does not fetch again.
    pages.clear()
    assert len(asyncio.run(site_posts.existing_site_posts("inst-1"))) == 3


def test_an_unreadable_website_gives_no_posts(monkeypatch):
    async def fetch_text(url, **kw):
        return None

    @contextmanager
    def session():
        yield None

    monkeypatch.setattr(site_posts.providers, "fetch_text", fetch_text)
    monkeypatch.setattr(site_posts.btdb, "session", session)
    monkeypatch.setattr(site_posts.store, "destination_sites", lambda db, i, d=None: [SITE])
    site_posts._cache.clear()
    assert asyncio.run(site_posts.existing_site_posts("inst-2")) == []


def test_taken_slug_avoids_pages_already_on_the_site():
    on_site = [{"slug": "hindi-ai-calling-agent"}, {"slug": "hindi-ai-calling-agent-2"}]
    assert site_posts.taken_slug("hindi-ai-calling-agent", on_site) == "hindi-ai-calling-agent-3"
    assert site_posts.taken_slug("new-topic", on_site) == "new-topic"


def test_a_topic_the_website_already_covers_is_dropped_not_refreshed():
    signals = [{"id": 1, "source": "paa", "text": "hindi ai calling", "url": None},
               {"id": 2, "source": "paa", "text": "ai calling cost", "url": None}]
    posts = [{"id": "p1", "title": "Our post"},
             {"id": "site:https://telleo.ai/blog/hindi-ai-calling-agent", "title": "Hindi ai calling agent",
              "external": True}]
    out = clustering.ClusterOut.model_validate({"topics": [
        {"title": "Hindi AI calling", "primary_keyword": "hindi ai calling", "format": "HOW_TO",
         "intent": "INFORMATIONAL", "buyer_fit": 2, "why_now": "PAA", "kind": "REFRESH",
         "target_post_id": "site:https://telleo.ai/blog/hindi-ai-calling-agent", "signal_ids": [1]},
        {"title": "AI calling cost", "primary_keyword": "ai calling cost", "format": "HOW_TO",
         "intent": "COMMERCIAL", "buyer_fit": 3, "why_now": "PAA", "kind": "REFRESH", "target_post_id": "p1",
         "signal_ids": [2]},
    ]})
    rows = clustering.to_rows(out, signals, [], posts)
    assert [r["primary_keyword"] for r in rows] == ["ai calling cost"]
    assert rows[0]["kind"] == "REFRESH" and rows[0]["target_post_id"] == "p1"
