"""What competitors write, for a website's Blog engine (no AI credits).

Every week, with the website's own learning (site_learn.learn_for), the engine reads each competitor's
sitemap, keeps its blog posts (titles from their addresses), and groups posts on the same topic across
competitors. Three things come out of it:

  gaps    topics two or more competitors write about and the website has no post on: picked first
          (signals with source competitor_gap)
  brands  whether people search each competitor by name (Google Trends, against the website's own
          name): a searched competitor's "pricing" and "alternatives" become topics (competitor_brand)
  per-competitor counts of posts and of buyer post types (comparisons, alternatives, best-of lists ...)

Competitors are the ones the admin lists in the engine's settings, else the ones the brief names.
Nothing here is estimated: counts come from the competitors' own sitemaps, demand from Google Trends.
"""
from __future__ import annotations

import asyncio
import logging
import re
from collections import Counter, defaultdict
from datetime import datetime, timezone
from typing import Any, Dict, Iterable, List, Optional, Sequence
from urllib.parse import urlparse

from . import providers, site_learn, store, trends
from . import db as btdb
from .collectors import parse_feed_or_sitemap

logger = logging.getLogger(__name__)

MAX_COMPETITORS = 8
MAX_POSTS_EACH = 1500           # read per competitor (big sites keep thousands of translated posts)
MAX_CHILD_SITEMAPS = 25
MAX_GROUPS_KEPT = 300           # topic groups kept for matching a candidate topic to its competitors
MAX_GAPS = 30
MIN_COMPETITORS_FOR_GAP = 2
MATCH = 0.6                     # share of a topic's words two titles must share to be the same topic

POST_PATH = re.compile(r"/(blog|blogs|resources|articles?|insights|guides?|learn|posts?|knowledge-base|library)"
                       r"/(?!(tag|tags|category|categories|author|authors|page)/)[^/?#]+/?$", re.I)
LOCALE = re.compile(r"^/([a-z]{2})(-[a-z]{2})?/", re.I)
YEAR = re.compile(r"^(19|20)\d\d$")
# words that say how a post is written, not what it is about
FILLER = {"guide", "complete", "ultimate", "everything", "need", "know", "what", "how", "why", "when", "is", "are",
          "can", "does", "do", "top", "best", "vs", "versus", "alternative", "alternatives", "pricing", "price",
          "cost", "costs", "review", "reviews", "explain", "explained", "tip", "tips", "way", "ways", "use", "case",
          "playbook", "step", "steps", "list", "new", "really", "work", "works", "it", "its", "this", "that",
          "here", "which", "who", "should", "will", "get", "make", "help", "helps", "more", "most", "than"}
FILLER = {site_learn._stem(w) for w in FILLER}

TAIL = {"in", "for", "and", "of", "the", "to", "a", "with", "on"}

TYPE_RULES = (
    ("comparisons", r"-vs-|versus"),
    ("alternatives", r"alternative|competitor"),
    ("best-of lists", r"(^|-)best-|(^|-)top-\d+"),
    ("pricing", r"pric|cost|roi"),
    ("how-to", r"(^|-)how-|guide|step-by-step"),
)


def host_of(s: str) -> Optional[str]:
    """ringg.ai, https://www.ringg.ai/blog -> ringg.ai (None when it is not a website address)."""
    s = (s or "").strip().lower()
    if not s:
        return None
    host = (urlparse(s if "://" in s else f"https://{s}").hostname or "").removeprefix("www.")
    return host if re.fullmatch(r"[a-z0-9-]+(\.[a-z0-9-]+)+", host) else None


def brand_of(host: str) -> str:
    """The name people would search: bolna.ai -> bolna ai, squadstack.com -> squadstack."""
    label, _, tld = host.partition(".")
    return f"{label} ai" if tld == "ai" and not label.endswith("ai") else label


def domains(agent: Dict[str, Any]) -> List[str]:
    """The competitors to read: the ones listed in the engine's settings, else the brief's."""
    from . import engine
    chosen = [h for h in (host_of(c) for c in engine.settings_of(agent).competitors) if h]
    if not chosen:
        chosen = [h for h in (host_of(c) for c in (agent.get("brief_json") or {}).get("competitors") or []) if h]
    own = set((agent.get("brief_json") or {}).get("own_hosts") or [])
    return [h for h in dict.fromkeys(chosen) if h not in own][:MAX_COMPETITORS]


def _title(url: str) -> Optional[str]:
    slug = urlparse(url).path.rstrip("/").rsplit("/", 1)[-1]
    words = [w for w in re.split(r"[-_+]+", slug) if w and not re.fullmatch(r"\d{3,}|[0-9a-f]{8,}", w)]
    while words and words[-1].lower() in TAIL:  # "best voice ai tools in 2026" -> "best voice ai tools"
        words.pop()
    return " ".join(words) if len(words) >= 2 else None


def post_urls(urls: Iterable[str], host: str) -> List[str]:
    """The blog posts among a site's addresses: same site, a blog-like section, not a translated copy."""
    out = []
    for u in urls:
        p = urlparse(u)
        if (p.hostname or "").lower().removeprefix("www.") != host:
            continue
        loc = LOCALE.match(p.path)
        if loc and loc.group(1).lower() != "en":
            continue
        if POST_PATH.search(p.path):
            out.append(u)
    return list(dict.fromkeys(out))


async def _sitemap_urls(host: str) -> List[str]:
    robots = await providers.fetch_text(f"https://{host}/robots.txt", max_bytes=200_000) or ""
    seeds = re.findall(r"(?im)^\s*sitemap:\s*(\S+)", robots) or [f"https://{host}/sitemap.xml"]
    seen, urls, queue = set(), [], list(dict.fromkeys(seeds))
    while queue and len(seen) < MAX_CHILD_SITEMAPS:
        sm = queue.pop(0)
        if sm in seen:
            continue
        seen.add(sm)
        xml = await providers.fetch_text(sm)
        if not xml:
            continue
        items, children = parse_feed_or_sitemap(xml)
        urls += [i["url"] for i in items]
        # post sitemaps first: big sites list pages, products and translations in other files
        queue += sorted(children, key=lambda c: 0 if re.search(r"post|blog|article|resource", c, re.I) else 1)
        if len(urls) > 20 * MAX_POSTS_EACH:
            break
    return list(dict.fromkeys(urls))


async def read_competitor(host: str) -> Dict[str, Any]:
    """{host, posts: [title], types: {type: n}, ok}. A site that cannot be read returns ok False."""
    try:
        urls = await _sitemap_urls(host)
    except Exception as exc:  # noqa: BLE001 - one competitor never stops the others
        logger.warning("blog engine: reading competitor %s failed: %s", host, exc)
        urls = []
    posts = post_urls(urls, host)[:MAX_POSTS_EACH]
    slugs = [urlparse(u).path.rstrip("/").rsplit("/", 1)[-1].lower() for u in posts]
    types = {name: sum(1 for s in slugs if re.search(rx, s)) for name, rx in TYPE_RULES}
    titles = [t for t in (_title(u) for u in posts) if t]
    return {"host": host, "ok": bool(urls), "pages": len(urls), "posts": titles,
            "types": {k: v for k, v in types.items() if v}}


def words_of(text: str, brands: set) -> frozenset:
    return frozenset(w for w in site_learn._tokens(text) if w not in FILLER and w not in brands and not YEAR.match(w))


def group_topics(read: Sequence[Dict[str, Any]], brands: set) -> List[Dict[str, Any]]:
    """Posts on the same topic across competitors, grouped when they share most of their words."""
    groups: List[Dict[str, Any]] = []
    index: Dict[str, List[int]] = defaultdict(list)
    freq: Counter = Counter()
    rows = []
    for r in read:
        for title in r["posts"]:
            w = words_of(title, brands)
            if len(w) >= 2:
                rows.append((r["host"], title, w))
                freq.update(w)
    for host, title, w in rows:
        rare = sorted(w, key=lambda x: (freq[x], x))[:2]
        best, best_j = None, 0.0
        for gi in {i for x in rare for i in index[x]}:
            g = groups[gi]["words"]
            j = len(w & g) / len(w | g)
            if j > best_j:
                best, best_j = gi, j
        if best is not None and best_j >= MATCH:
            g = groups[best]
            g["hosts"].add(host)
            g["posts"] += 1
            if len(title) < len(g["title"]):
                g["title"] = title
        else:
            groups.append({"words": w, "title": title, "hosts": {host}, "posts": 1})
            for x in w:
                index[x].append(len(groups) - 1)
    return groups


def _buyer(title: str) -> int:
    return 1 if re.search(r"\b(vs|versus|alternative|best|top|pric|cost|for)\b", title.lower()) else 0


def covered(words: frozenset, own: Sequence[frozenset]) -> bool:
    return any(len(words & o) / len(words) >= MATCH for o in own if o)


def study(read: Sequence[Dict[str, Any]], own_posts: Sequence[Dict[str, Any]], own_brand: Iterable[str]) -> Dict[str, Any]:
    """The topic groups (ranked: most competitors first, buyer topics first), and the gaps among them."""
    brands = {site_learn._stem(w) for h in [r["host"] for r in read] for w in re.split(r"[^a-z0-9]+", brand_of(h)) if w}
    brands |= {site_learn._stem(w.lower()) for b in own_brand for w in re.split(r"[^a-zA-Z0-9]+", b or "") if w}
    brands.discard("ai")
    own = [words_of(" ".join([p.get("path") or "", p.get("title") or "", " ".join(p.get("headings") or [])]), brands)
           for p in own_posts]
    groups = group_topics(read, brands)
    for g in groups:
        g["yours"] = covered(g["words"], own)
    groups.sort(key=lambda g: (-len(g["hosts"]), -_buyer(g["title"]), -g["posts"], g["title"]))
    kept = [{"title": g["title"], "words": sorted(g["words"]), "hosts": sorted(g["hosts"]), "posts": g["posts"],
             "yours": g["yours"]} for g in groups if len(g["hosts"]) >= 2 or g["posts"] >= 2][:MAX_GROUPS_KEPT]
    gaps = [g for g in kept if not g["yours"] and len(g["hosts"]) >= MIN_COMPETITORS_FOR_GAP][:MAX_GAPS]
    return {"groups": kept, "gaps": gaps}


async def brand_interest(hosts: Sequence[str], own_brand: str, geo: str = "IN") -> Dict[str, Dict[str, Any]]:
    """Google Trends for each competitor's name next to the website's own (4 competitors a request)."""
    out: Dict[str, Dict[str, Any]] = {}
    names = {h: brand_of(h) for h in hosts}
    for i in range(0, len(hosts), trends.MAX_KEYWORDS - 1):
        chunk = list(hosts[i:i + trends.MAX_KEYWORDS - 1])
        got = await trends.interest([own_brand] + [names[h] for h in chunk], geo=geo)
        for h in chunk:
            tr = got.get(names[h])
            if tr:
                out[h] = {"name": names[h], "avg": tr["avg"], "trend": tr["trend"], "change": tr["change"],
                          "searched": tr["avg"] >= 1}
        mine = got.get(own_brand.strip())
        if mine and "_own" not in out:
            out["_own"] = {"name": own_brand, "avg": mine["avg"], "trend": mine["trend"], "change": mine["change"],
                           "searched": mine["avg"] >= 1}
    return out


def brand_topics(interest: Dict[str, Dict[str, Any]], own_posts: Sequence[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """A searched competitor's pricing and alternatives, unless the website already has that post."""
    own = [site_learn._tokens(" ".join([p.get("path") or "", p.get("title") or ""])) for p in own_posts]
    out = []
    for host, b in interest.items():
        if host == "_own" or not b.get("searched"):
            continue
        name = b["name"]
        for kind, phrase in (("alternatives", f"{name} alternatives"), ("pricing", f"{name} pricing")):
            need = site_learn._tokens(phrase)
            if not any(need <= o for o in own):
                out.append({"host": host, "kind": kind, "text": phrase, "trend": b["trend"]})
    return out


async def refresh(agent: Dict[str, Any], own_posts: Sequence[Dict[str, Any]], own_brand: str,
                  geo: str = "IN") -> Optional[Dict[str, Any]]:
    """Read the competitors and save what came out in cursor_json.competition (old result kept on failure)."""
    hosts = domains(agent)
    if not hosts:
        return None
    read = list(await asyncio.gather(*(read_competitor(h) for h in hosts)))
    ok = [r for r in read if r["ok"]]
    if not ok:
        return None
    result = study(ok, own_posts, [own_brand])
    interest = await brand_interest([r["host"] for r in ok], own_brand, geo=geo)
    result.update({
        "read_at": datetime.now(timezone.utc).isoformat(),
        "competitors": [{"host": r["host"], "ok": r["ok"], "posts": len(r["posts"]), "types": r["types"],
                         "search": interest.get(r["host"])} for r in read],
        "own_search": interest.get("_own"),
        "brand_topics": brand_topics(interest, own_posts),
    })

    def save():
        with btdb.session() as db:
            store.set_cursor_key(db, agent["id"], "competition", result)
    await asyncio.to_thread(save)
    cursor = dict(agent.get("cursor_json") or {})
    cursor["competition"] = result
    agent["cursor_json"] = cursor
    return result


def data(agent: Dict[str, Any]) -> Dict[str, Any]:
    return (agent.get("cursor_json") or {}).get("competition") or {}


def signals(agent: Dict[str, Any]) -> List[Dict[str, Any]]:
    """Research signals: topics competitors cover and the website does not, and searched competitors."""
    d = data(agent)
    out = [{"source": "competitor_gap", "text": g["title"][:480], "url": None,
            "meta": {"competitors": g["hosts"], "posts": g["posts"]}} for g in d.get("gaps") or []]
    out += [{"source": "competitor_brand", "text": b["text"], "url": None,
             "meta": {"competitor": b["host"], "kind": b["kind"], "trend": b["trend"]}}
            for b in d.get("brand_topics") or []]
    return out


def covering(agent: Dict[str, Any], keyword: str, title: str = "") -> List[str]:
    """The competitors already writing about a topic (its keyword and title against their topic groups)."""
    d = data(agent)
    if not d:
        return []
    brands = {site_learn._stem(w) for c in d.get("competitors") or [] for w in re.split(r"[^a-z0-9]+", brand_of(c["host"])) if w}
    brands.discard("ai")
    w = words_of(f"{keyword} {title}", brands)
    if len(w) < 2:
        return []
    hosts: set = set()
    for g in d.get("groups") or []:
        gw = frozenset(g["words"])
        if gw and len(gw & w) / len(gw) >= MATCH:
            hosts.update(g["hosts"])
    return sorted(hosts)


def prompt_lines(agent: Dict[str, Any]) -> List[str]:
    """For the AI that groups signals into topics."""
    d = data(agent)
    if not d:
        return []
    names = ", ".join(c["host"] for c in d.get("competitors") or [] if c.get("ok"))
    return [f"COMPETITORS read: {names}. Signals with source competitor_gap are topics two or more of them "
            "write about and the website has no post on: keep their buyer angle and make the website's post "
            "better and more useful. Signals with source competitor_brand are competitors people search for by "
            "name: make fair ALTERNATIVES or pricing COMPARISON topics, citing facts only, with the website one "
            "of the options, and name the competitor in competitors.", ""]


def summary(agent: Dict[str, Any]) -> Dict[str, Any]:
    """What the Blog engine page shows under "What your competitors write"."""
    d = data(agent)
    return {
        "listed": domains(agent),
        "read_at": d.get("read_at"),
        "competitors": d.get("competitors") or [],
        "own_search": d.get("own_search"),
        "gaps": [{k: g[k] for k in ("title", "hosts", "posts")} for g in (d.get("gaps") or [])[:15]],
        "brand_topics": d.get("brand_topics") or [],
        "groups": len(d.get("groups") or []),
    }
