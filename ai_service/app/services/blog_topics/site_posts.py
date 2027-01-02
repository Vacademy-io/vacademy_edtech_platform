"""Posts already on the institute's external blog websites (Blog, Websites: telleo.ai, evalezy.com...).

Those sites had articles before the blog engine existed, written straight into the site, so
catalogue_blog_post does not know them. Without them the engine would pick a topic the site already
covers, and could give a new post the slug of an existing page (the site keeps its own page, so the new
post would never show). This module reads each website's sitemap and returns the posts under its blog
address as coverage rows shaped like store.institute_posts, marked external:

    {"id": "site:<url>", "slug", "title", "url", "status": "PUBLISHED", "external": True}

An external row can be covered or linked to, never REFRESHed (there is no post of ours to update).
Posts the engine itself published also appear in the sitemap; they are dropped by slug, because they
are already in catalogue_blog_post.

Sitemaps change slowly, so each institute's list is kept for CACHE_SECONDS in this process. Failures
(no sitemap, site down) give an empty list: coverage then falls back to our own posts, as before.
"""
from __future__ import annotations

import asyncio
import logging
import re
import time
from typing import Any, Dict, Iterable, List, Optional, Set, Tuple
from urllib.parse import unquote, urlparse

from . import db as btdb
from . import providers, store
from .collectors import parse_feed_or_sitemap

logger = logging.getLogger(__name__)

CACHE_SECONDS = 6 * 3600
MAX_POSTS_PER_SITE = 400
MAX_CHILD_SITEMAPS = 6

_cache: Dict[str, Tuple[float, List[Dict[str, Any]]]] = {}


def slug_of(url: str, blog_path: str) -> Optional[str]:
    """The post slug when url is a post directly under the blog address (blog_path + '/<slug>'), else None.
    The blog page itself, deeper pages (tag/category/page) and other sections of the site are not posts."""
    path = unquote(urlparse(url).path).rstrip("/")
    prefix = blog_path.rstrip("/") + "/"
    if not path.startswith(prefix):
        return None
    rest = path[len(prefix):]
    if not rest or "/" in rest:
        return None
    rest = re.sub(r"\.(html?|php|aspx?)$", "", rest, flags=re.I)
    return rest.lower() or None


def title_of(slug: str) -> str:
    words = [w for w in re.split(r"[-_+]+", slug) if w]
    text = " ".join(words)
    return text[:1].upper() + text[1:]


def from_urls(urls: Iterable[str], host: str, blog_path: str, blog_url: str) -> List[Dict[str, Any]]:
    """Coverage rows for the post URLs of one website (same host, under the blog path), deduplicated."""
    out: Dict[str, Dict[str, Any]] = {}
    for url in urls:
        h = (urlparse(url).hostname or "").lower()
        if h != host and h != "www." + host:
            continue
        slug = slug_of(url, blog_path)
        if not slug or slug in out:
            continue
        out[slug] = {"id": "site:" + blog_url + "/" + slug, "slug": slug, "title": title_of(slug),
                     "url": blog_url + "/" + slug, "status": "PUBLISHED", "external": True}
        if len(out) >= MAX_POSTS_PER_SITE:
            break
    return list(out.values())


async def _sitemap_urls(host: str) -> List[str]:
    urls: List[str] = []
    xml = await providers.fetch_text(f"https://{host}/sitemap.xml")
    if not xml:
        return urls
    items, children = parse_feed_or_sitemap(xml)
    urls += [i["url"] for i in items]
    preferred = [c for c in children if re.search(r"post|blog|article", c, re.I)] or children
    for child in preferred[:MAX_CHILD_SITEMAPS]:
        sub = await providers.fetch_text(child)
        if sub:
            urls += [i["url"] for i in parse_feed_or_sitemap(sub)[0]]
    return urls


async def _read_site(site: Dict[str, Any]) -> List[Dict[str, Any]]:
    try:
        urls = await _sitemap_urls(site["host"])
    except Exception as e:  # never let a website break a run
        logger.info("[blog-topics] sitemap of %s unreadable: %s", site["host"], e)
        return []
    return from_urls(urls, site["host"], site["path"], site["blog_url"])


async def existing_site_posts(institute_id: str, own_slugs: Optional[Set[str]] = None,
                              destination_id: Optional[str] = None) -> List[Dict[str, Any]]:
    """Posts on the institute's external websites that are not ours (by slug); with destination_id, on
    that website only (a website's own engine). Cached per institute and website."""
    key = f"{institute_id}:{destination_id or '*'}"
    hit = _cache.get(key)
    if hit and hit[0] > time.monotonic():
        rows = hit[1]
    else:
        def sites():
            with btdb.session() as db:
                return store.destination_sites(db, institute_id, destination_id)
        try:
            found = await asyncio.to_thread(sites)
        except Exception as e:
            logger.info("[blog-topics] websites of %s unreadable: %s", institute_id, e)
            found = []
        rows = []
        for chunk in await asyncio.gather(*(_read_site(s) for s in found)):
            rows += chunk
        _cache[key] = (time.monotonic() + CACHE_SECONDS, rows)
    own = own_slugs or set()
    return [r for r in rows if r["slug"] not in own]


def taken_slug(slug: str, site_posts: List[Dict[str, Any]], own_slugs: Iterable[str] = ()) -> str:
    """slug, or slug-2, -3... when an existing page on the website already uses it."""
    taken = {p["slug"] for p in site_posts} | set(own_slugs)
    if not slug or slug not in taken:
        return slug
    n = 2
    while f"{slug}-{n}" in taken:
        n += 1
    return f"{slug}-{n}"[:120]
