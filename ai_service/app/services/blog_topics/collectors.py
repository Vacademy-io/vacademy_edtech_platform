"""Collectors: each turns one source into signals ({source, text, seed?, url?, meta?}).

  autocomplete  daily   seeds x question modifiers through our own suggest scraper (Serper fallback)
  serp          daily   People also ask + related searches for a slice of seeds; result domains are
                        counted so frequent rivals become competitors to watch
  forums        daily   Reddit / Quora threads found through Google (site: search)
  competitors   daily   new URLs in competitors' sitemaps / feeds (own fetcher)
  internal      daily   questions and objections leads raised on calls, and site-assistant questions,
                        anonymised (no names, numbers, e-mails, links)
  news          6 h     news headlines of the past week for a slice of seeds
  ai_answers    weekly  what an AI answer says to buyer questions, its citations and follow-ups
  planner_ideas weekly  Keyword Planner ideas for the seeds (volume-backed)

Collectors never raise for a source problem: they return what they got and a note.
"""
from __future__ import annotations

import asyncio
import logging
import re
from typing import Any, Dict, List, Optional, Sequence, Tuple
from urllib.parse import unquote, urlparse
from xml.etree import ElementTree

from . import db as btdb
from . import providers, store
from .providers import Counter, ProviderFailed, ProviderUnavailable

logger = logging.getLogger(__name__)

MODIFIERS = ("", "how to", "what is", "which", "best", "vs", "fees", "after", "near me", "online")
SEEDS_PER_DAY = {"autocomplete": 6, "serp": 6, "forums": 3, "news": 3}
FORUM_SITES = "site:reddit.com OR site:quora.com"
MAX_COMPETITOR_URLS = 5000
PII_PATTERNS = (
    (re.compile(r"[\w.+-]+@[\w-]+\.[\w.]+"), " "),
    (re.compile(r"https?://\S+|www\.\S+"), " "),
    (re.compile(r"\+?\d[\d\s-]{7,}\d"), " "),
    (re.compile(r"\b\d{5,}\b"), " "),
)
Result = Tuple[List[Dict[str, Any]], Optional[str]]


def rotate(items: List[str], cursor: Dict[str, Any], name: str, n: int) -> List[str]:
    """The next n items of a list, round robin; the position is kept in cursor[name]."""
    if not items:
        return []
    start = int(cursor.get(name) or 0) % len(items)
    picked = (items[start:] + items[:start])[:n]
    cursor[name] = (start + n) % len(items)
    return picked


def redact(s: str) -> str:
    for pat, rep in PII_PATTERNS:
        s = pat.sub(rep, s)
    return " ".join(s.split())


def _ctx(brief: Dict[str, Any]) -> Tuple[str, str]:
    return brief.get("country") or "in", (brief.get("languages") or ["en"])[0]


def _is_own(url: str, brief: Dict[str, Any]) -> bool:
    host = (urlparse(url).hostname or "").lower()
    return any(host == h or host.endswith("." + h) for h in brief.get("own_hosts") or [])


async def autocomplete(brief: Dict[str, Any], cursor: Dict[str, Any], counter: Counter, *, n: Optional[int] = None,
                       modifiers: Sequence[str] = MODIFIERS) -> Result:
    gl, hl = _ctx(brief)
    out: List[Dict[str, Any]] = []
    sugg = providers.suggest()
    for seed in rotate(brief.get("seeds") or [], cursor, "ac_seed", n or SEEDS_PER_DAY["autocomplete"]):
        for mod in modifiers:
            q = f"{mod} {seed}".strip() if mod in ("how to", "what is", "which", "best") else f"{seed} {mod}".strip()
            try:
                items = await sugg.suggest(q, gl=gl, hl=hl, counter=counter)
            except ProviderUnavailable as exc:
                return out, str(exc)
            except ProviderFailed:
                continue
            out += [{"source": "autocomplete", "text": s, "seed": seed} for s in items if s.lower() != q.lower()]
    return out, None


async def serp(brief: Dict[str, Any], cursor: Dict[str, Any], counter: Counter, *, n: Optional[int] = None) -> Result:
    gl, hl = _ctx(brief)
    out: List[Dict[str, Any]] = []
    domains: Dict[str, int] = dict(cursor.get("serp_domains") or {})
    for seed in rotate(brief.get("seeds") or [], cursor, "serp_seed", n or SEEDS_PER_DAY["serp"]):
        try:
            res = await providers.serper().serp(seed, gl=gl, hl=hl, counter=counter)
        except ProviderUnavailable as exc:
            return out, str(exc)
        except ProviderFailed:
            continue
        for p in res.get("paa") or []:
            out.append({"source": "paa", "text": p["question"], "seed": seed, "url": p.get("url"),
                        "meta": {"snippet": p.get("snippet")}})
        out += [{"source": "related", "text": r, "seed": seed} for r in res.get("related") or []]
        for o in res.get("organic") or []:
            if o.get("url") and not _is_own(o["url"], brief):
                d = (urlparse(o["url"]).hostname or "").lower().removeprefix("www.")
                domains[d] = domains.get(d, 0) + 1
    cursor["serp_domains"] = dict(sorted(domains.items(), key=lambda kv: -kv[1])[:60])
    return out, None


async def forums(brief: Dict[str, Any], cursor: Dict[str, Any], counter: Counter, *, n: Optional[int] = None) -> Result:
    gl, hl = _ctx(brief)
    out: List[Dict[str, Any]] = []
    for seed in rotate(brief.get("seeds") or [], cursor, "forum_seed", n or SEEDS_PER_DAY["forums"]):
        try:
            res = await providers.serper().serp(f"{seed} {FORUM_SITES}", gl=gl, hl=hl, counter=counter)
        except ProviderUnavailable as exc:
            return out, str(exc)
        except ProviderFailed:
            continue
        for o in res.get("organic") or []:
            title = re.sub(r"\s*[-|:]\s*(Quora|Reddit|r/\w+).*$", "", str(o.get("title") or ""), flags=re.I)
            if len(title) > 10:
                out.append({"source": "forum", "text": title, "seed": seed, "url": o.get("url"),
                            "meta": {"snippet": o.get("snippet"), "date": o.get("date")}})
    return out, None


async def news(brief: Dict[str, Any], cursor: Dict[str, Any], counter: Counter, *, n: Optional[int] = None) -> Result:
    gl, hl = _ctx(brief)
    out: List[Dict[str, Any]] = []
    for seed in rotate(brief.get("seeds") or [], cursor, "news_seed", n or SEEDS_PER_DAY["news"]):
        try:
            items = await providers.serper().news(seed, gl=gl, hl=hl, counter=counter)
        except ProviderUnavailable as exc:
            return out, str(exc)
        except ProviderFailed:
            continue
        out += [{"source": "news", "text": n["title"], "seed": seed, "url": n.get("url"),
                 "meta": {"date": n.get("date"), "publisher": n.get("source"), "snippet": n.get("snippet")}}
                for n in items]
    return out, None


# ----------------------------------------------------------------------
# competitors: sitemaps and feeds
# ----------------------------------------------------------------------
def _local(tag: str) -> str:
    return tag.rsplit("}", 1)[-1].lower()


def parse_feed_or_sitemap(xml: str) -> Tuple[List[Dict[str, Any]], List[str]]:
    """([{url, title?, lastmod?}], [child sitemap urls]). Tolerates RSS, Atom, sitemap and sitemap index.
    Untrusted XML: a document declaring a DOCTYPE or entities is refused (no defusedxml here)."""
    if re.search(r"<!(DOCTYPE|ENTITY)", xml[:5000] if isinstance(xml, str) else "", re.I):
        return [], []
    try:
        root = ElementTree.fromstring(xml.encode("utf-8") if isinstance(xml, str) else xml)
    except ElementTree.ParseError:
        return [], []
    kind = _local(root.tag)
    items: List[Dict[str, Any]] = []
    children: List[str] = []
    if kind == "sitemapindex":
        for sm in root:
            loc = next((c.text for c in sm if _local(c.tag) == "loc" and c.text), None)
            if loc:
                children.append(loc.strip())
    elif kind == "urlset":
        for u in root:
            fields = {_local(c.tag): (c.text or "").strip() for c in u}
            if fields.get("loc"):
                items.append({"url": fields["loc"], "lastmod": fields.get("lastmod")})
    else:  # rss / atom
        for el in root.iter():
            if _local(el.tag) not in ("item", "entry"):
                continue
            title, link = None, None
            for c in el:
                t = _local(c.tag)
                if t == "title":
                    title = (c.text or "").strip()
                elif t == "link":
                    link = (c.text or "").strip() or c.attrib.get("href")
            if link:
                items.append({"url": link, "title": title})
    return items, children


def title_from_url(url: str) -> Optional[str]:
    path = [p for p in urlparse(url).path.split("/") if p]
    if not path:
        return None
    slug = re.sub(r"\.(html?|php|aspx?)$", "", unquote(path[-1]))
    words = [w for w in re.split(r"[-_+]+", slug) if w and not re.fullmatch(r"\d{3,}|[0-9a-f]{8,}", w)]
    return " ".join(words) if len(words) >= 3 else None


def _contentish(url: str) -> bool:
    p = urlparse(url).path.lower()
    if any(x in p for x in ("/tag/", "/category/", "/author/", "/page/", "/wp-content/", "/cart", "/login")):
        return False
    return p.count("/") >= 1 and len(p) > 8


async def _competitor_urls(domain: str) -> List[Dict[str, Any]]:
    for path in ("/feed", "/rss.xml", "/blog/feed", "/feed.xml", "/atom.xml"):
        xml = await providers.fetch_text(f"https://{domain}{path}", max_bytes=2_000_000)
        if xml and "<" in xml[:200]:
            items, _ = parse_feed_or_sitemap(xml)
            if items:
                return items
    xml = await providers.fetch_text(f"https://{domain}/sitemap.xml")
    if not xml:
        return []
    items, children = parse_feed_or_sitemap(xml)
    preferred = [c for c in children if re.search(r"post|blog|article|news", c, re.I)] or children[:3]
    for child in preferred[:4]:
        sub = await providers.fetch_text(child)
        if sub:
            items += parse_feed_or_sitemap(sub)[0]
        if len(items) >= MAX_COMPETITOR_URLS:
            break
    return items[:MAX_COMPETITOR_URLS]


def competitor_domains(brief: Dict[str, Any], cursor: Dict[str, Any]) -> List[str]:
    """The brief's competitors, plus domains that keep ranking for the seeds (not forums, not giants)."""
    big = ("reddit.com", "quora.com", "youtube.com", "wikipedia.org", "facebook.com", "instagram.com",
           "linkedin.com", "twitter.com", "x.com", "amazon.in", "amazon.com", "google.com")
    learned = [d for d, n in (cursor.get("serp_domains") or {}).items()
               if n >= 3 and not any(d == b or d.endswith("." + b) for b in big)]
    own = brief.get("own_hosts") or []
    return [d for d in dict.fromkeys((brief.get("competitors") or []) + learned[:5]) if d not in own][:10]


async def competitors(agent: Dict[str, Any], brief: Dict[str, Any], cursor: Dict[str, Any]) -> Result:
    out: List[Dict[str, Any]] = []
    for domain in competitor_domains(brief, cursor):
        items = [i for i in await _competitor_urls(domain) if _contentish(i.get("url") or "")]
        if not items:
            continue
        titles = {i["url"]: i.get("title") for i in items}

        def remember(d=domain, its=items):
            with btdb.session() as db:
                return store.new_competitor_urls(db, agent["id"], d, its)
        fresh = await asyncio.to_thread(remember)
        for url in fresh[:40]:
            title = titles.get(url) or title_from_url(url)
            if title:
                out.append({"source": "competitor", "text": title, "url": url, "meta": {"domain": domain}})
    return out, None


async def internal(agent: Dict[str, Any], cursor: Dict[str, Any]) -> Result:
    days = 30 if not cursor.get("internal_done") else 2

    def read():
        with btdb.session() as db:
            return (store.call_questions(db, agent["institute_id"], since_days=days),
                    store.chat_questions(db, agent["institute_id"], since_days=days))
    calls, chats = await asyncio.to_thread(read)
    cursor["internal_done"] = True
    out = []
    for src, texts in (("call", calls), ("chat", chats)):
        for t in texts:
            clean = redact(str(t))
            if 10 <= len(clean) <= 300:
                out.append({"source": src, "text": clean})
    return out, None


async def ai_answers(agent: Dict[str, Any], brief: Dict[str, Any], counter: Counter) -> Result:
    ai = providers.ai_answers()
    if not ai.available:
        return [], "AI answers: OPENROUTER_API_KEY is not set"
    out: List[Dict[str, Any]] = []
    country = brief.get("country") or "in"
    for q in (brief.get("buyer_queries") or [])[:8]:
        try:
            res = await ai.ask(q, country=country, counter=counter, institute_id=agent["institute_id"])
        except ProviderUnavailable as exc:
            return out, str(exc)
        except ProviderFailed:
            continue
        cited_own = any(_is_own(u, brief) for u in res.get("citations") or [])
        cited = [(urlparse(u).hostname or "").removeprefix("www.") for u in res.get("citations") or []]
        out.append({"source": "ai_answer", "text": q,
                    "meta": {"cited_domains": cited[:10], "cited_own": cited_own, "answer": res.get("answer", "")[:600]}})
        out += [{"source": "ai_followup", "text": f, "seed": q} for f in res.get("follow_ups") or []]
    return out, None


async def planner_ideas(brief: Dict[str, Any], counter: Counter) -> Result:
    gl, hl = _ctx(brief)
    try:
        ideas = await providers.planner().ideas((brief.get("seeds") or [])[:20], gl=gl, hl=hl, counter=counter)
    except (ProviderUnavailable, ProviderFailed) as exc:
        return [], str(exc)
    return [{"source": "planner", "text": i["keyword"],
             "meta": {"volume": i.get("avg_monthly_searches"), "competition": i.get("competition")}}
            for i in ideas if i.get("keyword") and (i.get("avg_monthly_searches") or 0) >= 50], None
