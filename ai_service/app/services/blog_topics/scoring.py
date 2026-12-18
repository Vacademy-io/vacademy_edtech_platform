"""Enrichment and scoring.

Enrichment (per tick, the ENRICH_PER_TICK open topics with the oldest metrics):
  * Keyword Planner: volume, competition, bids and 12 months for the primary + secondary keywords
  * Serper top 10 for the primary keyword -> our own difficulty estimate, and where the institute ranks

Score 0-100 (score_json keeps the parts):
  buyer fit + intent 35 | volume 20 | winnability 20 | momentum 15 | evidence 10
Comparison and alternatives topics get extra intent (the spec: their readers are closest to buying).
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
WEIGHTS = {"fit": 35, "volume": 20, "winnability": 20, "momentum": 15, "evidence": 10}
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


def score(topic: Dict[str, Any]) -> Dict[str, Any]:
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
    for name, value in (("fit", fit), ("volume", vol), ("winnability", win), ("momentum", mom), ("evidence", evidence)):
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
    for t in topics:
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
    return {"enriched": len(topics), "planner": planner_note}


def rescore_all(agent_id: str) -> int:
    with btdb.session() as db:
        topics = store.open_topics(db, agent_id)
        for t in topics:
            s = score(t)
            store.set_score(db, t["id"], s["score"], {"parts": s["parts"], "notes": s["notes"]})
    return len(topics)
