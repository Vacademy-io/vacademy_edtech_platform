"""The growth plan: what makes THIS institute money, decided by the AI from its own business numbers.

Before topics are picked, the AI reads a business snapshot (aggregates only, never a person):
  * per course: list price, paid payments and revenue, new enrolments, enquiries for it and how many of
    those enquirers then enrolled (course_economics)
  * all enquiries: by month (when people buy) and by source (website, ads, ...) (lead_funnel)
  * where leads come from (lead cities), the rivals, and the brief
and writes a plan: which courses to push and why, which buyers, which searches bring buyers and which
only bring browsers, whether the market is local or nationwide, and the timing.

Topics are grouped against this plan (clustering) and valued with its numbers (scoring.value_estimate).
The plan is kept in brief_json.strategy and rebuilt after REBUILD_AFTER or when it is missing.
"""
from __future__ import annotations

import asyncio
import json
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, ConfigDict, Field

from . import db as btdb
from . import llm, store

REBUILD_AFTER = timedelta(days=7)
MIN_LEADS_FOR_RATE = 10  # a course's own enquiry-to-student rate is used from this many enquiries


class PriorityCourse(BaseModel):
    model_config = ConfigDict(extra="ignore")
    course_id: str = Field(description="The course id exactly as listed")
    why: str = Field(description="One sentence with the numbers that make it worth pushing")


class Strategy(BaseModel):
    model_config = ConfigDict(extra="ignore")
    summary: str = Field(description="2-3 plain sentences: where the money is and what the blog should do")
    market_scope: Literal["LOCAL", "REGIONAL", "NATIONAL", "MIXED"] = Field(
        description="Where its buyers are: LOCAL (one city, in-person), REGIONAL (a state), NATIONAL (online, "
                    "anywhere), MIXED. Decide from the courses, website text and where leads come from")
    scope_reason: str = Field("", description="One sentence: why that scope")
    priority_courses: List[PriorityCourse] = Field(default_factory=list,
                                                   description="Up to 5 courses to push, most valuable first")
    segments: List[str] = Field(default_factory=list,
                                description="Up to 5 buyer groups, each 'who + what they buy + when', "
                                            "e.g. 'NEET droppers choosing an online course in June'")
    buyer_searches: List[str] = Field(default_factory=list,
                                      description="Up to 12 search patterns whose readers are close to paying "
                                                  "THIS institute (fees, comparisons, 'is X worth it', 'best X for "
                                                  "Y', admission, objections its leads raise)")
    browser_searches: List[str] = Field(default_factory=list,
                                        description="Up to 8 search patterns that bring readers who will not buy "
                                                    "(free notes, syllabus pdf, ...); topics like these rank low")
    timing: str = Field("", description="When enquiries peak and what to write ahead of it")


SYSTEM = (
    "You are the growth strategist of an education institute. From its business numbers decide what its "
    "blog should bring in: paying students on the courses that earn the most, from the buyers who convert. "
    "Revenue and enrolments outrank enquiry counts; a course with many enquiries but few conversions needs "
    "topics that answer the objections that stop people. Do not assume the institute is local: decide the "
    "market scope from the evidence (online courses and leads from many cities mean NATIONAL). Use only the "
    "numbers given; when a number is missing say so instead of guessing."
)


def _money(v: Any, cur: Optional[str]) -> str:
    try:
        return f"{(cur or '').upper()} {float(v):,.0f}".strip()
    except (TypeError, ValueError):
        return "-"


def snapshot(institute_id: str) -> Dict[str, Any]:
    """The business numbers the plan is built from. A reader that fails (a table missing on this database)
    leaves its part empty."""
    def safe(fn, *a, default=None, **kw):
        try:
            with btdb.session() as db:
                return fn(db, *a, **kw)
        except Exception:  # noqa: BLE001
            return default
    return {
        "courses": safe(store.course_economics, institute_id, default=[]) or [],
        "funnel": safe(store.lead_funnel, institute_id, default={}) or {},
        "cities": safe(store.lead_cities, institute_id, default=[]) or [],
    }


def economics(snap: Dict[str, Any]) -> Dict[str, Dict[str, Any]]:
    """Per course id: value of one paying student and the enquiry-to-student rate, with where each came from.
    The institute-wide rate stands in for a course with too few enquiries of its own."""
    funnel = snap.get("funnel") or {}
    overall = (funnel.get("converted") or 0) / funnel["leads"] if (funnel.get("leads") or 0) >= MIN_LEADS_FOR_RATE else None
    out: Dict[str, Dict[str, Any]] = {}
    for c in snap.get("courses") or []:
        payments, revenue = int(c.get("payments") or 0), float(c.get("revenue") or 0)
        if payments and revenue > 0:
            value, value_from = revenue / payments, "paid"
        elif c.get("min_price"):
            value, value_from = (float(c["min_price"]) + float(c.get("max_price") or c["min_price"])) / 2, "price"
        else:
            value, value_from = None, None
        leads, conv = int(c.get("leads") or 0), int(c.get("converted") or 0)
        if leads >= MIN_LEADS_FOR_RATE:
            rate, rate_from = conv / leads, "course"
        elif overall is not None:
            rate, rate_from = overall, "institute"
        else:
            rate, rate_from = None, None
        out[c["id"]] = {"name": c.get("name"), "value": value, "value_from": value_from, "rate": rate,
                        "rate_from": rate_from, "currency": c.get("currency") or "INR", "revenue": revenue,
                        "enrolments": int(c.get("enrolments") or 0), "leads": leads}
    return out


def _prompt(brief: Dict[str, Any], snap: Dict[str, Any], rivals: List[Dict[str, Any]]) -> str:
    lines = ["BRIEF:", json.dumps({k: brief.get(k) for k in ("brand", "category", "audience", "offer", "country",
                                                              "local_areas", "selling_points")}, ensure_ascii=False),
             "", f"TODAY: {datetime.now(timezone.utc).date().isoformat()}", "",
             "COURSES, last 12 months (id | name | price | paid students | revenue | new enrolments | "
             "enquiries for it | enquirers who enrolled):"]
    for c in snap.get("courses") or []:
        price = _money(c.get("min_price"), c.get("currency"))
        if c.get("max_price") and c.get("max_price") != c.get("min_price"):
            price += f" - {_money(c['max_price'], c.get('currency'))}"
        lines.append(f"- {c['id']} | {c.get('name')} | {price} | {c.get('payments') or 0} | "
                     f"{_money(c.get('revenue') or 0, c.get('currency'))} | {c.get('enrolments') or 0} | "
                     f"{c.get('leads') or 0} | {c.get('converted') or 0}")
    if not snap.get("courses"):
        lines.append("- (no course numbers available)")
    f = snap.get("funnel") or {}
    lines += ["", f"ALL ENQUIRIES, last 12 months: {f.get('leads', 0)}, of whom {f.get('converted', 0)} enrolled",
              "By month: " + (", ".join(f"{m['month']}: {m['leads']}" for m in f.get("by_month") or []) or "-"),
              "By source: " + (", ".join(f"{s['source']}: {s['leads']}" for s in f.get("by_source") or []) or "-"),
              "Lead cities: " + (", ".join(f"{c['city']}: {c['leads']}" for c in snap.get("cities") or []) or "-")]
    if rivals:
        lines += ["", "RIVALS: " + "; ".join(
            r["name"] + (f" ({r['rating']}★, {r.get('reviews') or 0} reviews)" if r.get("rating") else "")
            for r in rivals[:10])]
    return "\n".join(lines)


def needs_rebuild(brief: Dict[str, Any]) -> bool:
    plan = (brief or {}).get("strategy") or {}
    built = plan.get("built_at")
    if not built:
        return True
    try:
        when = datetime.fromisoformat(str(built))
    except ValueError:
        return True
    if when.tzinfo is None:
        when = when.replace(tzinfo=timezone.utc)
    return datetime.now(timezone.utc) - when > REBUILD_AFTER


async def ensure(agent: Dict[str, Any], brief: Dict[str, Any], rivals: List[Dict[str, Any]], *,
                 ctx: llm.CallContext) -> Dict[str, Any]:
    """The plan and the per-course economics. The economics are read every run (cheap); the AI plan is
    rebuilt weekly. On an AI failure the last plan is kept, or an empty one is used. A website's engine
    has none: the institute's courses and revenue are not what that website sells."""
    if agent.get("destination_id"):
        return {"plan": {}, "economics": {}}
    snap = await asyncio.to_thread(snapshot, agent["institute_id"])
    econ = economics(snap)
    plan = dict(brief.get("strategy") or {})
    if needs_rebuild(brief):
        try:
            out = await llm.ask(SYSTEM, _prompt(brief, snap, rivals), Strategy, purpose="strategy", ctx=ctx,
                                max_tokens=2500)
            known = set(econ)
            plan = out.model_dump()
            plan["priority_courses"] = [p for p in plan["priority_courses"] if p["course_id"] in known][:5]
            plan["built_at"] = datetime.now(timezone.utc).isoformat()

            def save():
                with btdb.session() as db:
                    store.set_strategy(db, agent["id"], plan)
            await asyncio.to_thread(save)
            brief["strategy"] = plan
        except (llm.LLMUnavailable, llm.InvalidOutput):
            pass
    return {"plan": plan, "economics": econ}
