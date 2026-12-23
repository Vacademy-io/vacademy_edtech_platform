"""Learn from the website (a website's blog engine): what it already published, what it sells, and how it writes.

Read from the site itself, with no AI and no credits: its sitemap and its pages.

  posts        every post under the blog address: real title, description, its section headings, the
               site pages it links to and its length. Coverage then uses what a post is really about,
               not a title guessed from its address.
  pages        the pages that sell: use cases, industries, comparisons, pricing and the other product
               pages, each with its title and description.
  gaps         selling pages no post is about yet (an industry, a use case or a competitor with no post
               behind it). They become research signals (source site_gap) and score higher, and a post
               written for one sends its readers to that page.
  style        how its posts are written: length, sections, FAQ, sources and takeaways, language, money
               format and the pages they link to most. The writer follows it.

Kept in the agent's cursor_json.site and learned again when older than RELEARN_DAYS (before a run) or
when someone presses Learn again. A failure keeps the last result.
"""
from __future__ import annotations

import asyncio
import logging
import re
from collections import Counter
from datetime import datetime, timedelta, timezone
from html import unescape
from typing import Any, Dict, Iterable, List, Optional, Tuple
from urllib.parse import urljoin, urlparse

from . import db as btdb
from . import providers, store
from .collectors import parse_feed_or_sitemap

logger = logging.getLogger(__name__)

RELEARN_DAYS = 7
MAX_POSTS = 80
MAX_PAGES = 60
MAX_CHILD_SITEMAPS = 10
CONCURRENCY = 6
HEADINGS_PER_POST = 10

# Pages that never sell: legal, account and utility pages.
SKIP = re.compile(r"/(privacy|terms|cookie|legal|delete-account|login|sign-?in|sign-?up|register|account|cart|"
                  r"checkout|careers?|jobs|press|sitemap|search|tag|tags|category|categories|author|feed|rss|"
                  r"wp-|cdn-cgi|404)(/|$)", re.I)
KIND_RULES = (
    ("compare", re.compile(r"/(compare|comparisons?|vs)/|-vs-|alternatives?", re.I)),
    ("industry", re.compile(r"/(industries|industry|for|solutions|sectors?)/[^/]+", re.I)),
    ("use_case", re.compile(r"/(use-?cases?|usecases?|use_cases?)/[^/]+", re.I)),
    ("pricing", re.compile(r"/(pricing|plans|price)(/|$)", re.I)),
    ("demo", re.compile(r"/(demo|book-?a-?demo|contact|get-started|trial|try[^/]*)(/|$)", re.I)),
)
# Pages a post can fill: a kind of buyer or a choice they make.
GAP_KINDS = ("industry", "use_case", "compare")
# Words too common to tell what a page is about.
STOP = {"a", "an", "the", "and", "or", "for", "of", "to", "in", "on", "with", "your", "you", "our", "vs", "versus",
        "best", "top", "how", "what", "why", "guide", "india", "ai", "software", "tool", "tools", "platform",
        "alternative", "alternatives", "compare", "comparison", "use", "case", "cases", "industry", "industries",
        "solutions", "solution", "for", "own", "call", "calls", "calling", "every", "new", "about", "that", "and",
        "within", "from", "into", "when", "after", "before", "more", "less", "it", "its", "is", "are", "be"}

_TAG = re.compile(r"<[^>]+>")
_DROP = re.compile(r"<(script|style|noscript|svg|nav|header|footer)\b[\s\S]*?</\1>", re.I)


def _text(html: str) -> str:
    return re.sub(r"\s+", " ", unescape(_TAG.sub(" ", html or ""))).strip()


def _first(pattern: str, html: str) -> Optional[str]:
    m = re.search(pattern, html or "", re.I | re.S)
    return _text(m.group(1)) if m else None


def _meta(name: str, html: str) -> Optional[str]:
    for pat in (rf'<meta[^>]+(?:name|property)="{name}"[^>]+content="([^"]*)"',
                rf'<meta[^>]+content="([^"]*)"[^>]+(?:name|property)="{name}"'):
        m = re.search(pat, html or "", re.I)
        if m:
            return unescape(m.group(1)).strip() or None
    return None


def strip_brand(title: Optional[str], brand_words: Iterable[str]) -> Optional[str]:
    """'Healthcare | Telleo' -> 'Healthcare'."""
    if not title:
        return title
    parts = [p.strip() for p in re.split(r"\s[|–—-]\s", title) if p.strip()]
    brands = {b.lower() for b in brand_words if b}
    kept = [p for p in parts if p.lower() not in brands] or parts
    return kept[0]


def page_kind(path: str) -> Optional[str]:
    """What a site page is for, or None for a page that does not sell."""
    if path in ("", "/") or SKIP.search(path):
        return None
    for kind, rule in KIND_RULES:
        if rule.search(path):
            return kind
    return "product"


PRICING_CHARS = 4000  # the pricing page's words kept, so the writer quotes the real plans


def read_page(url: str, html: str, brand_words: Iterable[str], keep_text: bool = False) -> Dict[str, Any]:
    """What a page says about itself: title, description, headings, links to the same site, words (and
    its text, when keep_text: the pricing page)."""
    host = (urlparse(url).hostname or "").lower()
    body = _DROP.sub(" ", re.search(r"<main[\s\S]*?</main>", html, re.I).group(0)
                     if re.search(r"<main[\s\S]*?</main>", html, re.I) else html)
    links = []
    for href in re.findall(r'href="([^"#?]+)', body):
        absolute = urljoin(url, href)
        u = urlparse(absolute)
        if (u.hostname or "").lower().removeprefix("www.") == host.removeprefix("www.") and u.path not in ("", "/"):
            links.append(u.path if u.path.endswith("/") else u.path + "/")
    text = _text(body)
    out = {
        "url": url,
        "path": urlparse(url).path,
        "title": strip_brand(_first(r"<h1[^>]*>(.*?)</h1>", html) or _first(r"<title[^>]*>(.*?)</title>", html),
                             brand_words),
        "description": _meta("description", html) or _meta("og:description", html),
        "headings": [h for h in (_text(x) for x in re.findall(r"<h2[^>]*>(.*?)</h2>", body, re.I | re.S)) if h]
        [:HEADINGS_PER_POST],
        "links": list(dict.fromkeys(links))[:40],
        "words": len(text.split()),
        "lang": (_first(r'<html[^>]*\slang="([^"]+)"', html) or "").lower() or None,
        "money": "₹" if "₹" in text else ("$" if re.search(r"\$\d", text) else None),
        "has_faq": bool(re.search(r"frequently asked|faq", body, re.I)),
        "has_takeaways": bool(re.search(r"key takeaways|tl;?dr|in short", body, re.I)),
        "has_sources": bool(re.search(r">\s*(sources|references)\s*<", body, re.I)),
        "has_table": "<table" in body.lower(),
    }
    if keep_text:
        out["text"] = text[:PRICING_CHARS]
    return out


def _stem(w: str) -> str:
    """telecallers / telecalling -> telecall, surveys -> survey, dealerships -> dealership."""
    for suffix in ("ings", "ing", "ers", "er", "es", "s"):
        if len(w) > len(suffix) + 3 and w.endswith(suffix):
            return w[: -len(suffix)]
    return w


def _tokens(s: str) -> set:
    return {_stem(w) for w in re.split(r"[^a-z0-9]+", (s or "").lower()) if w and w not in STOP and len(w) > 1}


def find_gaps(pages: List[Dict[str, Any]], posts: List[Dict[str, Any]], brand_words: Iterable[str]) -> List[Dict[str, Any]]:
    """Selling pages (industry, use case, comparison) that no post is about. A post is about a page when,
    in its address, title and section headings, it has most of the words of the page's address (stemmed:
    telecalling matches telecallers) or half of the words of the page's title."""
    brands = {_stem(w.lower()) for b in brand_words for w in re.split(r"[^a-zA-Z0-9]+", b or "") if w}
    post_words = [_tokens(p.get("path", "")) | _tokens(p.get("title") or "") | _tokens(" ".join(p.get("headings") or []))
                  for p in posts]
    out = []
    for pg in pages:
        if pg.get("kind") not in GAP_KINDS:
            continue
        if len([x for x in pg["path"].split("/") if x]) < 2 and pg["kind"] != "compare" or pg["path"].rstrip("/") in (
                "/compare", "/comparisons", "/use-cases", "/usecases", "/industries", "/for", "/solutions"):
            continue  # a section's index page (/compare/, /industries/), not one buyer's page
        slug = pg["path"].rstrip("/").rsplit("/", 1)[-1]
        words = _tokens(slug) - brands
        title_words = _tokens(pg.get("title") or "") - brands
        covered = any(
            (words and len(words & pw) / len(words) >= 0.6)
            or (len(title_words) >= 2 and len(title_words & pw) / len(title_words) >= 0.5)
            for pw in post_words)
        if not covered:
            out.append({"path": pg["path"], "url": pg["url"], "kind": pg["kind"], "title": pg.get("title"),
                        "description": pg.get("description")})
    return out


def house_style(posts: List[Dict[str, Any]]) -> Dict[str, Any]:
    """How the site's posts are written, measured from them."""
    if not posts:
        return {}
    n = len(posts)
    words = sorted(p["words"] for p in posts if p.get("words"))
    links = Counter(link for p in posts for link in p.get("links") or [] if "/blog/" not in link)
    share = lambda key: round(sum(1 for p in posts if p.get(key)) / n, 2)  # noqa: E731
    return {
        "posts": n,
        "median_words": words[len(words) // 2] if words else None,
        "avg_sections": round(sum(len(p.get("headings") or []) for p in posts) / n, 1),
        "faq": share("has_faq"), "takeaways": share("has_takeaways"), "sources": share("has_sources"),
        "tables": share("has_table"),
        "language": Counter(p.get("lang") for p in posts if p.get("lang")).most_common(1)[0][0]
        if any(p.get("lang") for p in posts) else None,
        "money": Counter(p.get("money") for p in posts if p.get("money")).most_common(1)[0][0]
        if any(p.get("money") for p in posts) else None,
        "top_links": [path for path, _ in links.most_common(8)],
        "example_headings": (max(posts, key=lambda p: len(p.get("headings") or [])).get("headings") or [])[:9],
    }


async def _all_urls(host: str) -> List[str]:
    xml = await providers.fetch_text(f"https://{host}/sitemap.xml")
    if not xml:
        return []
    items, children = parse_feed_or_sitemap(xml)
    urls = [i["url"] for i in items]
    for child in children[:MAX_CHILD_SITEMAPS]:
        sub = await providers.fetch_text(child)
        if sub:
            urls += [i["url"] for i in parse_feed_or_sitemap(sub)[0]]
    return list(dict.fromkeys(urls))


async def learn(site: Dict[str, Any], brand_words: Iterable[str]) -> Dict[str, Any]:
    """Read the website: its posts, its selling pages, the gaps and the house style."""
    from .site_posts import slug_of

    host, blog_path = site["host"], site["path"]
    urls = await _all_urls(host)
    same = [u for u in urls if (urlparse(u).hostname or "").lower().removeprefix("www.") == host]
    post_urls = [u for u in same if slug_of(u, blog_path)][:MAX_POSTS]
    page_urls = [u for u in same if u not in post_urls and page_kind(urlparse(u).path)
                 and not urlparse(u).path.rstrip("/") == blog_path.rstrip("/")]
    # the pages a post can fill first (comparisons, industries, use cases), then pricing and the rest
    rank = {"compare": 0, "industry": 1, "use_case": 2, "pricing": 3, "demo": 4, "product": 5}
    page_urls = sorted(page_urls, key=lambda u: rank.get(page_kind(urlparse(u).path) or "product", 9))[:MAX_PAGES]
    sem = asyncio.Semaphore(CONCURRENCY)
    brands = list(brand_words)

    async def fetch(url: str) -> Optional[Dict[str, Any]]:
        async with sem:
            html = await providers.fetch_text(url, max_bytes=1_500_000)
        return read_page(url, html, brands, keep_text=page_kind(urlparse(url).path) == "pricing") if html else None

    got_posts, got_pages = await asyncio.gather(asyncio.gather(*(fetch(u) for u in post_urls)),
                                                asyncio.gather(*(fetch(u) for u in page_urls)))
    posts = []
    for p in got_posts:
        if p:
            p["slug"] = slug_of(p["url"], blog_path)
            posts.append({k: p[k] for k in ("slug", "url", "path", "title", "description", "headings", "links",
                                            "words", "lang", "money", "has_faq", "has_takeaways", "has_sources",
                                            "has_table")})
    pages = [{"url": p["url"], "path": p["path"], "kind": page_kind(p["path"]), "title": p["title"],
              "description": p["description"], **({"text": p["text"]} if p.get("text") else {})}
             for p in got_pages if p]
    return {
        "learned_at": datetime.now(timezone.utc).isoformat(),
        "sitemap_urls": len(urls),
        "posts": posts,
        "pages": pages,
        "gaps": find_gaps(pages, posts, brands),
        "style": house_style(posts),
    }


def learned(agent: Dict[str, Any]) -> Dict[str, Any]:
    return (agent.get("cursor_json") or {}).get("site") or {}


def stale(agent: Dict[str, Any], now: Optional[datetime] = None) -> bool:
    at = learned(agent).get("learned_at")
    if not at:
        return True
    try:
        when = datetime.fromisoformat(at)
    except ValueError:
        return True
    return (now or datetime.now(timezone.utc)) - when > timedelta(days=RELEARN_DAYS)


async def learn_for(agent: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """Learn a website engine's site and keep it in cursor_json.site; None for the institute's own engine
    or when the site cannot be read (the last result is kept)."""
    if not agent.get("destination_id"):
        return None

    def site_row():
        with btdb.session() as db:
            rows = store.destination_sites(db, agent["institute_id"], agent["destination_id"], active_only=False)
            return rows[0] if rows else None
    site = await asyncio.to_thread(site_row)
    if not site:
        return None
    brand_words = [agent.get("name") or "", site.get("name") or "", site["host"].split(".")[0]]
    # the website's own Google searches (Search Console), read on the same weekly beat
    from . import search_console
    await search_console.refresh(agent, site["host"])
    try:
        result = await learn(site, brand_words)
    except Exception as exc:  # noqa: BLE001 - a site that cannot be read never stops a run
        logger.warning("blog engine: learning %s failed: %s", site["host"], exc)
        return None
    if not result["sitemap_urls"]:
        return None

    def save():
        with btdb.session() as db:
            store.set_cursor_key(db, agent["id"], "site", result)
    await asyncio.to_thread(save)
    cursor = dict(agent.get("cursor_json") or {})
    cursor["site"] = result
    agent["cursor_json"] = cursor
    # what the competitors write, against the posts just read (same weekly beat, no AI credits)
    from . import competitor_study
    try:
        await competitor_study.refresh(agent, result["posts"], competitor_study.brand_of(site["host"]),
                                       geo=((agent.get("brief_json") or {}).get("country") or "IN"))
    except Exception as exc:  # noqa: BLE001 - competitors never stop the website's own learning
        logger.warning("blog engine: reading competitors for %s failed: %s", site["host"], exc)
    return result


def gap_signals(agent: Dict[str, Any]) -> List[Dict[str, Any]]:
    """The gaps as research signals: what a buyer who needs that page would search, with the page."""
    out = []
    for g in learned(agent).get("gaps") or []:
        title = g.get("title") or g["path"].rstrip("/").rsplit("/", 1)[-1].replace("-", " ")
        text = f"{title}: {g['description']}" if g.get("description") else title
        out.append({"source": "site_gap", "text": text[:480], "url": g["url"],
                    "meta": {"kind": g["kind"], "page": g["path"]}})
    return out


def money_pages(agent: Dict[str, Any]) -> List[Dict[str, Any]]:
    """The selling pages a post may send its readers to (for the topic's target page)."""
    return [p for p in learned(agent).get("pages") or [] if p.get("kind") in GAP_KINDS + ("pricing", "product", "demo")]


def pricing_text(agent: Dict[str, Any]) -> str:
    """The website's own pricing page(s), as read: the only prices a post may use for the product."""
    texts = [f"{p['url']}: {p['text']}" for p in learned(agent).get("pages") or []
             if p.get("kind") == "pricing" and p.get("text")]
    return "\n".join(texts[:2])


def learned_posts(agent: Dict[str, Any]) -> List[Dict[str, Any]]:
    """Existing posts as coverage rows with their real titles (like site_posts.existing_site_posts)."""
    return [{"id": "site:" + p["url"].rstrip("/"), "slug": p["slug"], "title": p.get("title") or p["slug"],
             "url": p["url"], "status": "PUBLISHED", "external": True,
             "about": "; ".join((p.get("headings") or [])[:5])} for p in learned(agent).get("posts") or []]


def style_brief(agent: Dict[str, Any]) -> str:
    """The house style as lines for the writer: write like the website's own posts."""
    st = learned(agent).get("style") or {}
    if not st:
        return ""
    yes = lambda share: "yes" if (share or 0) >= 0.5 else "no"  # noqa: E731
    lines = ["", f"HOUSE STYLE OF THIS WEBSITE (from its {st.get('posts')} posts; write like them):"]
    if st.get("median_words"):
        lines.append(f"- length: about {st['median_words']} words; about {st.get('avg_sections')} sections (h2)")
    lines.append(f"- key takeaways at the top: {yes(st.get('takeaways'))}; FAQ: {yes(st.get('faq'))}; "
                 f"sources: {yes(st.get('sources'))}; tables: {yes(st.get('tables'))}")
    if st.get("language"):
        lines.append(f"- language: {st['language']}" + (f"; money written as {st['money']}" if st.get("money") else ""))
    if st.get("example_headings"):
        lines.append("- example section headings: " + " | ".join(st["example_headings"]))
    if st.get("top_links"):
        lines.append("- its posts link to these pages; link the ones that fit: " + ", ".join(st["top_links"]))
    return "\n".join(lines)


def target_for(agent: Dict[str, Any], topic: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """The selling page a post leads to: the topic's target page as the site knows it."""
    path = (topic.get("plan_json") or {}).get("target_page")
    if not path:
        return None
    for p in learned(agent).get("pages") or []:
        if p["path"] == path:
            return {"url": p["url"], "path": p["path"], "title": p.get("title"), "kind": p.get("kind")}
    return None


_LEARNING: set = set()  # engine ids being learned on this server (the page shows "Learning…")
_TASKS: set = set()


def start(agent: Dict[str, Any]) -> bool:
    """Learn in the background (the page polls the engine state). False when already learning."""
    if not agent.get("destination_id") or agent["id"] in _LEARNING:
        return False
    _LEARNING.add(agent["id"])

    async def go():
        try:
            await learn_for(agent)
        finally:
            _LEARNING.discard(agent["id"])
    task = asyncio.get_running_loop().create_task(go(), name=f"blog-learn-{agent['id']}")
    _TASKS.add(task)
    task.add_done_callback(_TASKS.discard)
    return True


def summary(agent: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """What the Blog engine page shows under "What we learned from your website"."""
    if not agent.get("destination_id"):
        return None
    site = learned(agent)
    kinds = Counter(p.get("kind") for p in site.get("pages") or [])
    return {
        "learning": agent["id"] in _LEARNING,
        "learned_at": site.get("learned_at"),
        "sitemap_urls": site.get("sitemap_urls") or 0,
        "posts": [{"title": p.get("title") or p["slug"], "url": p["url"], "words": p.get("words")}
                  for p in (site.get("posts") or [])][:120],
        "pages": {k: v for k, v in kinds.items() if k},
        "gaps": [{"path": g["path"], "url": g["url"], "kind": g["kind"], "title": g.get("title")}
                 for g in site.get("gaps") or []],
        "style": site.get("style") or {},
    }
