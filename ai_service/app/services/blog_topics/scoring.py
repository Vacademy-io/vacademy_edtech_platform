"""Enrichment and scoring.

Enrichment (per tick, the ENRICH_PER_TICK open topics with the oldest metrics):
  * Keyword Planner: volume, competition, bids and 12 months for the primary + secondary keywords
  * Serper top 10 for the primary keyword -> our own difficulty estimate, and where the institute ranks

Score 0-100 (score_json keeps the parts):
  buyer fit 30 | lead intent 15 | volume 15 | winnability 15 | momentum 10 | evidence 15
Comparison and alternatives topics get extra intent (the spec: their readers are closest to buying).
Lead intent is about THIS institute: its place or areas in the keyword, its brand or a rival named,
comparison / best-of types, buying words, and questions its own leads asked.
A part with no data (no Keyword Planner yet) counts as neutral, half its weight, and says so.
"""
from __future__ import annotations

import asyncio
import logging
import math
from typing import Any, Dict, List, Optional
from urllib.parse import urlparse

from . import db as btdb
from . import providers, store
from .providers import Counter, ProviderFailed, ProviderUnavailable

logger = logging.getLogger(__name__)

ENRICH_PER_TICK = 20
WEIGHTS = {"fit": 30, "lead": 15, "volume": 15, "winnability": 15, "momentum": 10, "evidence": 15}
BUY_WORDS = ("fees", "fee", "price", "cost", "admission", "near me", " vs ", "versus", "review", "best ",
             "top ", "alternative", "batch", "scholarship", "demo", "join", "which is better")
WEAK_DOMAINS = ("reddit.com", "quora.com", "youtube.com", "medium.com", "blogspot.com", "wordpress.com",
                "facebook.com", "linkedin.com", "pinterest.com", "scribd.com", "slideshare.net", "brainly.in",
                "brainly.com", "instagram.com", "x.com", "twitter.com")
STRONG_DOMAINS = ("wikipedia.org", "shiksha.com", "collegedunia.com", "careers360.com", "byjus.com", "unacademy.com",
                  "testbook.com", "jagranjosh.com", "ndtv.com", "timesofindia.indiatimes.com", "indiatoday.in",
                  "hindustantimes.com", "coursera.org", "udemy.com", "geeksforgeeks.org", "investopedia.com",
                  "britannica.com", "vedantu.com", "toppr.com", "physicswallah.live", "pw.live",
                  "simplilearn.com", "upgrad.com", "nirf.ac.in", "nta.ac.in")
INTERNAL_SOURCES = ("call", "chat")
FORMAT_INTENT = {"COMPARISON": 0.15, "ALTERNATIVES": 0.15, "BEST_LIST": 0.1}


def _host(url: str) -> str:
    return (urlparse(url or "").hostname or "").lower().removeprefix("www.")


def _matches(host: str, domains) -> bool:
    return any(host == d or host.endswith("." + d) for d in domains)


def difficulty(organic: List[Dict[str, Any]], keyword: str, own_hosts: List[str]) -> Dict[str, Any]:
    """Our own 0-100 estimate from who ranks: forums and user-generated pages are easy to beat, big
    portals and .gov / .edu / .ac.in are hard, an exact-match title makes a result a little harder."""
    kw = store.norm_keyword(keyword)
    hard: List[float] = []
    weak = strong = 0
    own_rank: Optional[int] = None
    for o in organic[:10]:
        host = _host(o.get("url"))
        if own_hosts and _matches(host, own_hosts):
            own_rank = own_rank or int(o.get("rank") or len(hard) + 1)
        if _matches(host, WEAK_DOMAINS):
            h = 0.15
            weak += 1
        elif _matches(host, STRONG_DOMAINS) or host.endswith((".gov", ".gov.in", ".edu", ".ac.in", ".nic.in")):
            h = 0.9
            strong += 1
        else:
            h = 0.5
        if kw and kw in store.norm_keyword(o.get("title") or ""):
            h = min(1.0, h + 0.1)
        hard.append(h)
    if not hard:
        return {"difficulty": None, "weak_results": 0, "strong_results": 0, "own_rank": None}
    # the top 3 decide most of it
    w = [3, 3, 3, 1, 1, 1, 1, 1, 1, 1][:len(hard)]
    d = sum(h * x for h, x in zip(hard, w)) / sum(w)
    return {"difficulty": round(d * 100), "weak_results": weak, "strong_results": strong, "own_rank": own_rank}


def momentum(monthly: List[Dict[str, Any]]) -> Optional[float]:
    """0-1 from the last 3 months vs the 3 before (and the same 3 a year earlier when there are 12+):
    0.5 = flat, 1 = doubled or more, 0 = halved or less. None without enough history."""
    pts = sorted(((int(m["year"]), int(m["month"]), float(m.get("searches") or 0)) for m in monthly or []
                  if m.get("year") and m.get("month")))
    vals = [p[2] for p in pts]
    if len(vals) < 6:
        return None
    recent = sum(vals[-3:]) / 3
    prev = sum(vals[-6:-3]) / 3
    ratios = [recent / prev] if prev > 0 else []
    if len(vals) >= 12:
        yoy = sum(vals[-12:-9]) / 3
        if yoy > 0:
            ratios.append(recent / yoy)
    if not ratios:
        return 1.0 if recent > 0 else None
    r = sum(ratios) / len(ratios)
    return max(0.0, min(1.0, 0.5 + math.log2(max(r, 1e-6)) / 2))


def volume_part(volume: Optional[float]) -> Optional[float]:
    if volume is None:
        return None
    return max(0.0, min(1.0, math.log10(volume + 1) / 4))  # 10,000+ a month = full marks


def _named(text: str, names: List[str]) -> List[str]:
    t = f" {store.norm_keyword(text)} "
    return [n for n in names if n and len(store.norm_keyword(n)) >= 3 and f" {store.norm_keyword(n)} " in t]


def lead_intent(topic: Dict[str, Any], brief: Optional[Dict[str, Any]] = None,
                rivals: Optional[List[Dict[str, Any]]] = None) -> float:
    """0-1: how directly the topic can bring THIS institute enquiries."""
    brief = brief or {}
    text = f"{topic.get('primary_keyword') or ''} {topic.get('title') or ''}"
    low = f" {text.lower()} "
    ev = (topic.get("evidence_json") or {}).get("sources") or {}
    v = 0.0
    if _named(text, brief.get("local_areas") or []):
        v += 0.35
    if _named(text, [brief.get("brand") or ""] + [r.get("name") or "" for r in rivals or []]
              + list(brief.get("rival_names") or [])):
        v += 0.3
    if topic.get("format") in ("COMPARISON", "ALTERNATIVES", "BEST_LIST"):
        v += 0.25
    if any(w in low for w in BUY_WORDS):
        v += 0.2
    if any(s in ev for s in INTERNAL_SOURCES):
        v += 0.2
    if any(s in ev for s in ("local", "maps", "rival")):
        v += 0.1
    return min(1.0, v)


def score(topic: Dict[str, Any], brief: Optional[Dict[str, Any]] = None,
          rivals: Optional[List[Dict[str, Any]]] = None) -> Dict[str, Any]:
    """{score, parts:{name: {value 0-1 | None, points}}, notes}."""
    m = topic.get("metrics_json") or {}
    ev = (topic.get("evidence_json") or {}).get("sources") or {}
    intent_bonus = {"TRANSACTIONAL": 0.25, "COMMERCIAL": 0.25, "INFORMATIONAL": 0.1}.get(topic.get("intent"), 0.0)
    fit = min(1.0, (int(topic.get("buyer_fit") or 0) / 3) * 0.75 + intent_bonus
              + FORMAT_INTENT.get(topic.get("format"), 0.0))
    vol = volume_part(m.get("volume_total"))
    win = None if m.get("difficulty") is None else 1 - float(m["difficulty"]) / 100
    if win is not None and m.get("own_rank"):
        win = min(1.0, win + (0.3 if int(m["own_rank"]) <= 10 else 0))
    mom = m.get("momentum")
    if topic.get("expires_at") and mom is None:
        mom = 0.8  # a news-driven topic: rising now, by definition
    n_sources = len(ev)
    evidence = min(1.0, 0.25 * n_sources + (0.25 if any(s in ev for s in INTERNAL_SOURCES) else 0)
                   + min(0.25, 0.05 * sum(int(v) for v in ev.values())))
    parts: Dict[str, Dict[str, Any]] = {}
    total = 0.0
    notes: List[str] = []
    lead = lead_intent(topic, brief, rivals)
    for name, value in (("fit", fit), ("lead", lead), ("volume", vol), ("winnability", win), ("momentum", mom),
                        ("evidence", evidence)):
        used = 0.5 if value is None else float(value)
        if value is None:
            notes.append(f"{name}: no data yet")
        pts = used * WEIGHTS[name]
        parts[name] = {"value": None if value is None else round(float(value), 3), "points": round(pts, 1)}
        total += pts
    return {"score": round(total, 2), "parts": parts, "notes": notes}


async def enrich(agent: Dict[str, Any], brief: Dict[str, Any], counter: Counter) -> Dict[str, Any]:
    """Metrics for the topics due; returns {"enriched", "planner"} where planner says why volume is missing."""
    def load():
        with btdb.session() as db:
            return store.topics_to_enrich(db, agent["id"], ENRICH_PER_TICK)
    topics = await asyncio.to_thread(load)
    return await enrich_topics(topics, brief, counter)


async def enrich_topics(topics: List[Dict[str, Any]], brief: Dict[str, Any], counter: Counter) -> Dict[str, Any]:
    """Keyword Planner volume + Serper top 10 for these topics, saved on each; the Serper calls run at once.
    Returns {"enriched", "planner"} where planner says why volume is missing."""
    if not topics:
        return {"enriched": 0, "planner": None}
    gl, hl = brief.get("country") or "in", (brief.get("languages") or ["en"])[0]
    keywords: List[str] = []
    for t in topics:
        keywords += [t["primary_keyword"], *(t.get("secondary_keywords") or [])]
    planner_note = None
    vols: Dict[str, Dict[str, Any]] = {}
    try:
        vols = await providers.planner().metrics(keywords, gl=gl, hl=hl, counter=counter)
    except (ProviderUnavailable, ProviderFailed) as exc:
        planner_note = str(exc)[:300]

    async def one(t: Dict[str, Any]) -> None:
        metrics: Dict[str, Any] = {}
        primary = vols.get(store.norm_keyword(t["primary_keyword"]))
        if primary:
            secondary = [vols.get(store.norm_keyword(k)) for k in t.get("secondary_keywords") or []]
            sec_total = sum(float((s or {}).get("avg_monthly_searches") or 0) for s in secondary)
            metrics.update({
                "volume": primary.get("avg_monthly_searches"),
                "volume_total": float(primary.get("avg_monthly_searches") or 0) + 0.5 * sec_total,
                "competition": primary.get("competition"), "competition_index": primary.get("competition_index"),
                "cpc_low": (primary.get("low_bid_micros") or 0) / 1e6 or None,
                "cpc_high": (primary.get("high_bid_micros") or 0) / 1e6 or None,
                "monthly": primary.get("monthly") or [], "momentum": momentum(primary.get("monthly") or []),
            })
        try:
            serp = await providers.serper().serp(t["primary_keyword"], gl=gl, hl=hl, counter=counter)
            metrics.update(difficulty(serp.get("organic") or [], t["primary_keyword"], brief.get("own_hosts") or []))
            metrics["top_results"] = [{"rank": o.get("rank"), "title": o.get("title"), "url": o.get("url")}
                                      for o in (serp.get("organic") or [])[:5]]
        except (ProviderUnavailable, ProviderFailed) as exc:
            metrics["serp_error"] = str(exc)[:200]

        def save(tid=t["id"], mm=metrics):
            with btdb.session() as db:
                store.set_metrics(db, tid, mm)
        await asyncio.to_thread(save)

    await asyncio.gather(*(one(t) for t in topics))
    return {"enriched": len(topics), "planner": planner_note}


def rescore_all(agent_id: str, brief: Optional[Dict[str, Any]] = None,
                rivals: Optional[List[Dict[str, Any]]] = None) -> int:
    with btdb.session() as db:
        if brief is None:
            agent = store.get_agent_by_id(db, agent_id) or {}
            brief = agent.get("brief_json") or {}
            rivals = rivals if rivals is not None else (agent.get("cursor_json") or {}).get("rivals")
        topics = store.open_topics(db, agent_id)
        for t in topics:
            s = score(t, brief, rivals)
            store.set_score(db, t["id"], s["score"], {"parts": s["parts"], "notes": s["notes"]})
    return len(topics)


# ----------------------------------------------------------------------
# why this topic, over the others (plain words for the Find topics card)
# ----------------------------------------------------------------------
SOURCE_PHRASES = {
    "call": "your leads asked about it on sales calls",
    "chat": "visitors asked your website assistant about it",
    "paa": "Google lists it under People also ask",
    "autocomplete": "Google suggests it as people type",
    "related": "it shows up in Google's related searches",
    "forum": "people discuss it on Reddit and Quora",
    "news": "it is in the news this week",
    "competitor": "a competitor has just written about it",
    "planner": "Google Ads lists it as a searched keyword",
    "ai_answer": "AI assistants are asked about it",
    "ai_followup": "AI assistants are asked about it",
    "local": "people search for it in your area",
    "maps": "your local rivals show up for it on Google Maps",
    "rival": "people search for it about your rivals",
}
LOSES_ON = {
    "fit": "a weaker link to your courses",
    "lead": "less likely to bring you enquiries",
    "volume": "fewer people search for it",
    "winnability": "it is harder to rank for",
    "momentum": "searches for it are not rising as fast",
    "evidence": "fewer signals back it up",
}


def _points(t: Dict[str, Any], brief: Optional[Dict[str, Any]] = None,
            rivals: Optional[List[Dict[str, Any]]] = None) -> Dict[str, float]:
    parts = ((t.get("score_json") or {}).get("parts")) or score(t, brief, rivals)["parts"]
    return {k: float((v or {}).get("points") or 0) for k, v in parts.items()}


def _rival_label(r: Dict[str, Any]) -> str:
    return r["name"] + (f" ({r['rating']}★, {r.get('reviews') or 0} reviews)" if r.get("rating") else "")


def competing_with(t: Dict[str, Any], rivals: Optional[List[Dict[str, Any]]]) -> List[Dict[str, Any]]:
    """The rivals this topic goes up against: named in it, or ranking for its keyword today."""
    rivals = rivals or []
    plan = t.get("plan_json") or {}
    named = [store.norm_keyword(n) for n in plan.get("competitors") or [] if store.norm_keyword(n)]
    text = f"{t.get('title') or ''} {t.get('primary_keyword') or ''}"

    def same(a: str, b: str) -> bool:  # "allen" and "allen career institute" are one rival
        return f" {a} " in f" {b} " or f" {b} " in f" {a} "
    ranked = {(urlparse(r.get("url") or "").hostname or "").lower().removeprefix("www."): r.get("rank")
              for r in ((t.get("metrics_json") or {}).get("top_results") or [])}
    out: List[Dict[str, Any]] = []
    for r in rivals:
        rn = store.norm_keyword(r["name"])
        hit_name = bool(rn) and (any(same(rn, n) for n in named) or bool(_named(text, [r["name"]])))
        rank = ranked.get(r.get("domain") or "")
        if hit_name or rank:
            out.append({"name": r["name"], "rating": r.get("rating"), "reviews": r.get("reviews"),
                        "source": r.get("source"), "rank": rank})
    return out[:3]


def reasons(t: Dict[str, Any], brief: Optional[Dict[str, Any]] = None,
            rivals: Optional[List[Dict[str, Any]]] = None) -> List[str]:
    """The plain reasons a topic is worth writing, strongest first."""
    out: List[str] = []
    brief = brief or {}
    text = f"{t.get('primary_keyword') or ''} {t.get('title') or ''}"
    areas = _named(text, brief.get("local_areas") or [])
    if areas:
        out.append(f"It targets people searching in {areas[0]}, where you are")
    for c in competing_with(t, rivals):
        if c.get("rank"):
            out.append(f"{_rival_label(c)} ranks #{c['rank']} for it today; a better post can take that traffic")
        elif c.get("source") == "leads":
            out.append(f"Your leads compare you with {c['name']}")
    m = t.get("metrics_json") or {}
    ev = (t.get("evidence_json") or {}).get("sources") or {}
    for src in sorted(ev, key=lambda k: (k not in INTERNAL_SOURCES, -int(ev[k] or 0))):
        phrase = SOURCE_PHRASES.get(src)
        if phrase:
            n = int(ev[src] or 0)
            sentence = phrase[0].upper() + phrase[1:] + (f" ({n} times)" if src in INTERNAL_SOURCES and n > 1 else "")
            if sentence not in out:
                out.append(sentence)
    if t.get("format") in ("COMPARISON", "ALTERNATIVES"):
        out.append("People comparing options are the closest to enrolling")
    elif int(t.get("buyer_fit") or 0) >= 3:
        out.append("The reader is choosing a course, which is what you sell")
    if m.get("volume"):
        out.append(f"About {int(m['volume']):,} searches a month")
    if m.get("own_rank"):
        out.append(f"You already rank #{int(m['own_rank'])} for it, so a post can climb fast")
    elif m.get("difficulty") is not None and float(m["difficulty"]) < 35:
        out.append("Easy to rank for: forums and small sites hold the top results")
    if m.get("momentum") is not None and float(m["momentum"]) >= 0.65:
        out.append("Searches have been rising over the last months")
    return list(dict.fromkeys(out))[:7]


def explain(top: Dict[str, Any], others: List[Dict[str, Any]], brief: Optional[Dict[str, Any]] = None,
            rivals: Optional[List[Dict[str, Any]]] = None) -> Dict[str, Any]:
    """Why `top` was picked: its reasons, the rivals it goes up against, and for each runner-up the part
    where it falls furthest behind."""
    tp = _points(top, brief, rivals)
    versus = []
    for o in others[:3]:
        op = _points(o, brief, rivals)
        gaps = {k: tp.get(k, 0) - op.get(k, 0) for k in WEIGHTS}
        part, gap = max(gaps.items(), key=lambda kv: kv[1])
        versus.append({"id": o.get("id"), "title": o.get("title"), "score": float(o.get("score") or 0),
                       "lost_on": LOSES_ON[part] if gap > 0.5 else "a slightly lower score overall"})
    return {"score": float(top.get("score") or 0), "reasons": reasons(top, brief, rivals), "versus": versus,
            "competing_with": competing_with(top, rivals),
            "notes": (top.get("score_json") or {}).get("notes") or []}
