"""Enrichment and scoring.

Enrichment (per tick, the ENRICH_PER_TICK open topics with the oldest metrics):
  * Keyword Planner: volume, competition, bids and 12 months for the primary + secondary keywords
  * Serper top 10 for the primary keyword -> our own difficulty estimate, and where the institute ranks

Score 0-100 (score_json keeps the parts):
  fit 20 | buyer 15 | value 25 | volume 10 | winnability 15 | momentum 5 | evidence 10
Comparison and alternatives topics get extra intent (the spec: their readers are closest to buying).
Buyer: the searcher's stage (buying / considering / learning) and whether the topic sells one of the
growth plan's priority courses (strategy.py). Value: expected money from the topic, from the institute's
own numbers (value_estimate): searches x the click share it can win x the enquiry rate for that stage x
the course's enquiry-to-student rate x what one student pays.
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
WEIGHTS = {"fit": 20, "buyer": 15, "value": 25, "volume": 10, "winnability": 15, "momentum": 5, "evidence": 10}
STAGE_BUYER = {"BUYING": 1.0, "CONSIDERING": 0.6, "LEARNING": 0.15}
# visitor -> enquiry, by the searcher's stage (typical education-site rates; an estimate, said so)
ENQUIRY_RATE = {"BUYING": 0.05, "CONSIDERING": 0.02, "LEARNING": 0.005}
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


TRENDS_MOMENTUM = {"rising": 0.8, "steady": 0.5, "falling": 0.25}


def demand_source(m: Dict[str, Any]) -> Optional[str]:
    """Where a topic's demand comes from, best first: Google Ads monthly searches, the impressions Google
    showed the site for it (Search Console), or Google Trends against the other candidates."""
    if m.get("volume_total") is not None:
        return "planner"
    if m.get("gsc_impressions") is not None:
        return "search_console"
    if m.get("trends_relative") is not None:
        return "trends"
    return None


def demand_part(m: Dict[str, Any]) -> Optional[float]:
    """The volume check from the best real source there is (None = no data, scored as neutral)."""
    src = demand_source(m)
    if src == "planner":
        return volume_part(m.get("volume_total"))
    if src == "search_console":  # impressions in 28 days, a floor on the monthly searches
        return volume_part(float(m["gsc_impressions"]) * 30 / 28)
    if src == "trends":  # relative only: the busiest candidate scores high, almost-no-searches scores low
        return 0.05 if not m.get("trends_avg") else 0.15 + 0.7 * float(m["trends_relative"]) / 100
    return None


def volume_part(volume: Optional[float]) -> Optional[float]:
    if volume is None:
        return None
    return max(0.0, min(1.0, math.log10(volume + 1) / 4))  # 10,000+ a month = full marks


def _named(text: str, names: List[str]) -> List[str]:
    t = f" {store.norm_keyword(text)} "
    return [n for n in names if n and len(store.norm_keyword(n)) >= 3 and f" {store.norm_keyword(n)} " in t]


def _plan(topic: Dict[str, Any]) -> Dict[str, Any]:
    return topic.get("plan_json") or {}


def buyer(topic: Dict[str, Any], brief: Optional[Dict[str, Any]] = None) -> Optional[float]:
    """0-1: how close the searcher is to paying, from the topic's stage, plus the growth plan's priority
    courses. None for a topic grouped before stages existed."""
    stage = _plan(topic).get("stage")
    if stage not in STAGE_BUYER:
        return None
    v = STAGE_BUYER[stage]
    priority = {p.get("course_id") for p in ((brief or {}).get("strategy") or {}).get("priority_courses") or []}
    if _plan(topic).get("course_id") and _plan(topic)["course_id"] in priority:
        v += 0.2
    return min(1.0, v)


def click_share(m: Dict[str, Any]) -> float:
    """Share of a keyword's searches a good post can win, from where the institute ranks or who ranks today."""
    if m.get("own_rank"):
        return 0.25 if int(m["own_rank"]) <= 3 else 0.12 if int(m["own_rank"]) <= 10 else 0.06
    d = m.get("difficulty")
    if d is None:
        return 0.05
    return 0.15 if float(d) < 35 else 0.06 if float(d) < 65 else 0.02


def value_estimate(topic: Dict[str, Any], econ: Optional[Dict[str, Dict[str, Any]]]) -> Optional[Dict[str, Any]]:
    """What the topic could be worth, from the institute's own numbers. None when its course has no price or
    payments, or no enquiry-to-student rate (then nothing is guessed)."""
    course = (econ or {}).get(_plan(topic).get("course_id") or "")
    if not course or not course.get("value") or course.get("rate") is None:
        return None
    stage = _plan(topic).get("stage") or "LEARNING"
    enquiry = ENQUIRY_RATE.get(stage, ENQUIRY_RATE["LEARNING"])
    per_lead = float(course["rate"]) * float(course["value"])
    out = {"course_id": _plan(topic)["course_id"], "course": course.get("name"), "currency": course.get("currency"),
           "student_value": round(float(course["value"])), "value_from": course.get("value_from"),
           "rate": round(float(course["rate"]), 4), "rate_from": course.get("rate_from"), "stage": stage,
           "per_lead": round(per_lead), "per_visit": per_lead * enquiry, "monthly": None, "leads": None,
           "students": None}
    volume = (topic.get("metrics_json") or {}).get("volume")
    if volume:
        visits = float(volume) * click_share(topic.get("metrics_json") or {})
        leads = visits * enquiry
        out.update(leads=round(leads, 1), students=round(leads * float(course["rate"]), 2),
                   monthly=round(leads * per_lead))
    return out


def value_part(est: Optional[Dict[str, Any]], econ: Optional[Dict[str, Dict[str, Any]]]) -> Optional[float]:
    """0-1 against the institute's own best: two students a month of its most valuable course is full marks;
    without search volume, the value of one visitor against the best possible visitor."""
    if not est:
        return None
    best_value = max((float(c["value"]) for c in (econ or {}).values() if c.get("value")), default=0)
    if est.get("monthly") is not None and best_value:
        return min(1.0, math.sqrt(est["monthly"] / (2 * best_value)))
    best_visit = max((ENQUIRY_RATE["BUYING"] * float(c["rate"]) * float(c["value"])
                      for c in (econ or {}).values() if c.get("value") and c.get("rate") is not None), default=0)
    return min(1.0, math.sqrt(est["per_visit"] / best_visit)) if best_visit else None


def score(topic: Dict[str, Any], brief: Optional[Dict[str, Any]] = None,
          rivals: Optional[List[Dict[str, Any]]] = None,
          econ: Optional[Dict[str, Dict[str, Any]]] = None) -> Dict[str, Any]:
    """{score, parts:{name: {value 0-1 | None, points}}, notes, value: value_estimate | None}."""
    m = topic.get("metrics_json") or {}
    ev = (topic.get("evidence_json") or {}).get("sources") or {}
    intent_bonus = {"TRANSACTIONAL": 0.25, "COMMERCIAL": 0.25, "INFORMATIONAL": 0.1}.get(topic.get("intent"), 0.0)
    fit = min(1.0, (int(topic.get("buyer_fit") or 0) / 3) * 0.75 + intent_bonus
              + FORMAT_INTENT.get(topic.get("format"), 0.0) + GAP_BONUS * fills_gap(topic)
              + COMPETITOR_BONUS * beats_competitors(topic))
    vol = demand_part(m)
    win = None if m.get("difficulty") is None else 1 - float(m["difficulty"]) / 100
    if win is not None and m.get("own_rank"):
        win = min(1.0, win + (0.3 if int(m["own_rank"]) <= 10 else 0))
    mom = m.get("momentum")
    if mom is None and m.get("trends_trend"):  # Google Trends: the last 3 months against the 9 before
        mom = TRENDS_MOMENTUM.get(m["trends_trend"])
    if topic.get("expires_at") and mom is None:
        mom = 0.8  # a news-driven topic: rising now, by definition
    n_sources = len(ev)
    evidence = min(1.0, 0.25 * n_sources + (0.25 if any(s in ev for s in INTERNAL_SOURCES) else 0)
                   + min(0.25, 0.05 * sum(int(v) for v in ev.values())))
    parts: Dict[str, Dict[str, Any]] = {}
    total = 0.0
    notes: List[str] = []
    est = value_estimate(topic, econ)
    for name, value in (("fit", fit), ("buyer", buyer(topic, brief)), ("value", value_part(est, econ)),
                        ("volume", vol), ("winnability", win), ("momentum", mom), ("evidence", evidence)):
        used = 0.5 if value is None else float(value)
        if value is None:
            notes.append(f"{name}: no data yet")
        pts = used * WEIGHTS[name]
        parts[name] = {"value": None if value is None else round(float(value), 3), "points": round(pts, 1)}
        total += pts
    return {"score": round(total, 2), "parts": parts, "notes": notes, "value": est}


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
                rivals: Optional[List[Dict[str, Any]]] = None,
                econ: Optional[Dict[str, Dict[str, Any]]] = None) -> int:
    with btdb.session() as db:
        if brief is None:
            agent = store.get_agent_by_id(db, agent_id) or {}
            brief = agent.get("brief_json") or {}
            rivals = rivals if rivals is not None else (agent.get("cursor_json") or {}).get("rivals")
        topics = store.open_topics(db, agent_id)
        for t in topics:
            s = score(t, brief, rivals, econ)
            store.set_score(db, t["id"], s["score"], {"parts": s["parts"], "notes": s["notes"], "value": s["value"]})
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
    "context": "it comes from the context you added",
    "competitor_gap": "your competitors write about it and your website does not yet",
    "competitor_brand": "people search for this competitor by name on Google",
}
LOSES_ON = {
    "fit": "a weaker link to your courses",
    "buyer": "its searchers are further from buying",
    "value": "it is worth less to you",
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


GAP_BONUS = 0.3  # a topic that leads to a selling page no post leads to yet
COMPETITOR_BONUS = 0.15  # competitors already win buyers with it, or people search the competitor by name


def fills_gap(t: Dict[str, Any]) -> bool:
    """A website engine's topic grouped from one of the site's pages with no post yet, and leading to it."""
    sources = (t.get("evidence_json") or {}).get("sources") or {}
    return bool(sources.get("site_gap")) and bool((t.get("plan_json") or {}).get("target_page"))


def beats_competitors(t: Dict[str, Any]) -> bool:
    """Two or more competitors write about it and the website does not, or it answers a competitor people
    search for by name."""
    sources = (t.get("evidence_json") or {}).get("sources") or {}
    return bool(sources.get("competitor_gap") or sources.get("competitor_brand")) or \
        len((t.get("metrics_json") or {}).get("competitor_hosts") or []) >= 2


def reasons(t: Dict[str, Any], brief: Optional[Dict[str, Any]] = None,
            rivals: Optional[List[Dict[str, Any]]] = None) -> List[str]:
    """The plain reasons a topic is worth writing, strongest first."""
    out: List[str] = []
    brief = brief or {}
    text = f"{t.get('primary_keyword') or ''} {t.get('title') or ''}"
    page = (t.get("plan_json") or {}).get("target_page")
    if fills_gap(t):
        out.append(f"It fills a gap on your website: no post leads to {page} yet, and this one sends its readers there")
    elif page:
        out.append(f"It sends its readers to {page}")
    hosts = list((t.get("metrics_json") or {}).get("competitor_hosts") or [])
    if hosts:
        shown = ", ".join(hosts[:3]) + (f" and {len(hosts) - 3} more" if len(hosts) > 3 else "")
        out.append(f"{len(hosts)} competitor{'s' if len(hosts) > 1 else ''} already write about it ({shown}); "
                   "a better post can win those readers")
    out += value_reasons((t.get("score_json") or {}).get("value"))
    priority = {p.get("course_id"): p.get("why") for p in (brief.get("strategy") or {}).get("priority_courses") or []}
    cid = (t.get("plan_json") or {}).get("course_id")
    if cid in priority:
        out.append(f"It sells a course your plan puts first: {priority[cid]}")
    areas = _named(text, brief.get("local_areas") or [])
    scope = (brief.get("strategy") or {}).get("market_scope")
    if areas and scope != "NATIONAL":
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


def _money(v: Any, cur: Optional[str]) -> str:
    sym = {"INR": "₹", "USD": "$", "GBP": "£", "EUR": "€", "AUD": "A$"}.get((cur or "INR").upper())
    return f"{sym}{float(v):,.0f}" if sym else f"{(cur or '').upper()} {float(v):,.0f}"


def value_reasons(est: Optional[Dict[str, Any]]) -> List[str]:
    """The money, in plain words, saying which numbers are the institute's own and which are estimates."""
    if not est:
        return []
    cur = est.get("currency")
    rate_n = round(1 / est["rate"]) if est.get("rate") else None
    paid = "pays you" if est.get("value_from") == "paid" else "is priced at"
    basis = (f"1 in {rate_n} enquiries for {est['course']} becomes a student" if rate_n and est.get("rate_from") == "course"
             else f"about 1 in {rate_n} of all your enquiries becomes a student" if rate_n else "")
    out = []
    if est.get("monthly") is not None:
        out.append(f"If it reaches the top results it could bring about {est['leads']:g} enquiries a month: about "
                   f"{_money(est['monthly'], cur)} a month in fees")
    out.append(f"Each enquiry from it is worth about {_money(est['per_lead'], cur)} to you ({basis}, and one "
               f"student {paid} {_money(est['student_value'], cur)})")
    return out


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
        lost = LOSES_ON[part] if gap > 0.5 else "a slightly lower score overall"
        ov = (o.get("score_json") or {}).get("value")
        if part == "value" and gap > 0.5 and ov:
            lost += (f" (about {_money(ov['monthly'], ov.get('currency'))} a month)" if ov.get("monthly") is not None
                     else f" (about {_money(ov['per_lead'], ov.get('currency'))} per enquiry)")
        versus.append({"id": o.get("id"), "title": o.get("title"), "score": float(o.get("score") or 0),
                       "lost_on": lost})
    return {"score": float(top.get("score") or 0), "reasons": reasons(top, brief, rivals), "versus": versus,
            "competing_with": competing_with(top, rivals),
            "value": (top.get("score_json") or {}).get("value"),
            "plan": ((brief or {}).get("strategy") or {}).get("summary"),
            "notes": (top.get("score_json") or {}).get("notes") or []}
