"""Blog topic researcher API, prefix /blog-topics/v1 (BLOG_TOPIC_RESEARCHER_PLAN.md).

`Authorization: Bearer <JWT>` + `clientId: <instituteId>` -> get_pinned_principal. Staff use Find
topics; editing the brief and rejecting need an institute admin. Every endpoint is 403 not_available
when Vacademy has switched the feature off (blog_topics.enabled / blog_topics.institutes).

Find topics on Blog -> New post: POST /find starts one research run (charged to the institute's AI
credits) and GET /find/{job_id} polls it until it returns ONE topic with why it beat the runners-up.
"Find another" posts again with the topics already shown in exclude_ids.

Use this topic: POST /topics/{id}/write writes the post (charged to AI credits) and GET /write/{job_id}
returns its fields for the editor; POST /topics/{id}/use once the post is saved.

Blog engine: GET / PUT /engine (settings, recent runs), POST /engine/run (run now). The scheduler runs a
due engine overnight; nothing else runs in the background.
"""
from __future__ import annotations

import asyncio
from datetime import date, timedelta
from typing import Any, Dict, FrozenSet, List, Literal, Optional

from fastapi import APIRouter, Depends, HTTPException, Query, status
from pydantic import BaseModel, ConfigDict, Field, ValidationError

from ..core.security import get_pinned_principal
from ..schemas.auth import PinnedPrincipal
from ..services.blog_topics import brief as brief_mod
from ..services.blog_topics import db as btdb
from ..services.blog_topics import context as context_mod
from ..services.blog_topics import engine, finder, flags, form, store, writer

router = APIRouter(prefix="/blog-topics/v1", tags=["blog-topics"])

MANAGE_ROLES: FrozenSet[str] = frozenset({"ADMIN", "ADMIN_NON_ROOT", "SUPER_ADMIN", "OWNER"})
TOPIC_STATUSES = ("SUGGESTED", "ACCEPTED", "REJECTED", "IN_DRAFT", "WRITTEN", "EXPIRED")


def _err(code: int, error: str, message: str) -> HTTPException:
    return HTTPException(status_code=code, detail={"code": error, "message": message})


class Staff:
    def __init__(self, p: PinnedPrincipal):
        self.user_id = p.user_id
        self.institute_id = p.institute_id
        self.roles = frozenset(str(r).strip().upper().replace(" ", "_").replace("-", "_") for r in (p.roles or []) if r)
        self.can_manage = bool(self.roles & MANAGE_ROLES)


async def staff(principal: PinnedPrincipal = Depends(get_pinned_principal)) -> Staff:
    from ..services.tutor.roles import is_staff

    s = Staff(principal)
    if not is_staff(s.roles):
        raise _err(status.HTTP_403_FORBIDDEN, "forbidden", "Only the institute's staff can do this.")
    if not flags.available(s.institute_id):
        raise _err(status.HTTP_403_FORBIDDEN, "not_available",
                   "The blog topic researcher is not available for this institute.")
    return s


async def admin(s: Staff = Depends(staff)) -> Staff:
    if not s.can_manage:
        raise _err(status.HTTP_403_FORBIDDEN, "forbidden", "Only an institute admin can do this.")
    return s


def _db(fn, *a, **kw):
    with btdb.session() as db:
        return fn(db, *a, **kw)


async def _agent_or_404(s: Staff) -> Dict[str, Any]:
    agent = await asyncio.to_thread(_db, store.get_agent, s.institute_id)
    if agent is None:
        raise _err(status.HTTP_404_NOT_FOUND, "no_agent", "The researcher is not set up for this institute.")
    return agent


def _public_agent(agent: Dict[str, Any]) -> Dict[str, Any]:
    cursor = agent.get("cursor_json") or {}
    return {
        "id": agent["id"], "status": agent["status"], "brief": agent.get("brief_json"),
        "brief_source": agent.get("brief_source"), "brief_built_at": agent.get("brief_built_at"),
        "settings": agent.get("settings_json") or {}, "monthly_usd_cap": agent.get("monthly_usd_cap"),
        "last_tick_at": agent.get("last_tick_at"), "last_error": agent.get("last_error"),
        "last_daily_sweep": cursor.get("daily_day"), "last_news_sweep": cursor.get("news_at"),
        "last_weekly_sweep": cursor.get("weekly_at"),
        "watched_competitors": None,
        "created_at": agent.get("created_at"),
    }


class FindIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    exclude_ids: List[str] = Field(default_factory=list, max_length=200)
    # a context read next to Find topics (POST /context): ONLY keeps topics to it; WITH_INSTITUTE connects
    # it to what the institute sells
    context_id: Optional[str] = Field(None, max_length=64)
    mode: Literal["WITH_INSTITUTE", "ONLY"] = "WITH_INSTITUTE"


class RejectIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    reason: str = Field(min_length=3, max_length=500)


class UseIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    post_id: Optional[str] = Field(None, max_length=255)


class WrittenIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    post_id: Optional[str] = Field(None, max_length=255)


# ----------------------------------------------------------------------
# agent
# ----------------------------------------------------------------------
@router.get("/agent")
async def get_agent(s: Staff = Depends(staff)):
    agent = await asyncio.to_thread(_db, store.get_agent, s.institute_id)
    if agent is None:
        return {"agent": None}
    today = date.today()

    def extra():
        with btdb.session() as db:
            return (store.count_topics(db, agent["id"]), store.month_cost(db, agent["id"], today.replace(day=1)))
    counts, spent = await asyncio.to_thread(extra)
    out = _public_agent(agent)
    from ..services.blog_topics.collectors import competitor_domains
    out["watched_competitors"] = competitor_domains(agent.get("brief_json") or {}, agent.get("cursor_json") or {})
    return {"agent": out, "topic_counts": counts, "month_cost_usd": round(spent, 4)}


@router.put("/agent/brief")
async def edit_brief(body: Dict[str, Any], s: Staff = Depends(admin)):
    """An admin's brief (audience, offer, country, languages, seeds, buyer_queries, competitors, avoid).
    Fields left out keep their value. Stored as EDITED: never rebuilt on its own afterwards."""
    agent = await _agent_or_404(s)
    try:
        brief = await asyncio.to_thread(brief_mod.apply_edit, agent, body)
    except ValidationError as exc:
        raise _err(422, "bad_brief", str(exc)[:500]) from None
    return {"brief": brief}


@router.get("/agent/stats")
async def stats(days: int = Query(30, ge=1, le=120), s: Staff = Depends(staff)):
    agent = await _agent_or_404(s)
    rows = await asyncio.to_thread(_db, store.day_stats, agent["id"], date.today() - timedelta(days=days))
    return {"days": rows}


# ----------------------------------------------------------------------
# Find topics (Blog -> New post)
# ----------------------------------------------------------------------
def _job_view(agent: Dict[str, Any], job: Dict[str, Any], institute_id: str) -> Dict[str, Any]:
    out = finder.view(agent["id"], job, institute_id)
    t = out.pop("topic", None)
    if t:
        out["topic"] = {**_public_topic(t), "blog_type_label": form.TYPE_LABELS.get(t["format"], t["format"]),
                        "form": form.prefill(t, agent.get("brief_json"), agent.get("settings_json"))}
    elif out.get("status") == "done":
        out["topic"] = None
    return out


@router.post("/find", status_code=202)
async def find(body: Optional[FindIn] = None, s: Staff = Depends(staff)):
    """Start one research run. 402 no_credits when the AI credits cannot cover it, 429 monthly_cap when the
    institute's monthly budget for this feature is used up. A run already going is returned as is."""
    body = body or FindIn()

    def prepare():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id) or store.create_agent(db, s.institute_id, s.user_id)
            spent = store.month_cost(db, agent["id"], date.today().replace(day=1))
            return agent, spent
    agent, spent = await asyncio.to_thread(prepare)
    cap = float(agent.get("monthly_usd_cap") or 0)
    if cap and spent >= cap:
        raise _err(status.HTTP_429_TOO_MANY_REQUESTS, "monthly_cap",
                   "This month's limit for finding blog topics is used up. It resets on the 1st.")
    have, need = await asyncio.gather(asyncio.to_thread(finder.balance, s.institute_id),
                                      asyncio.to_thread(finder.estimate_credits))
    if have < need:
        raise _err(status.HTTP_402_PAYMENT_REQUIRED, "no_credits",
                   "Not enough AI credits to find a topic. Add credits and try again.")
    job = await finder.start(agent, s.user_id, body.exclude_ids, body.context_id, body.mode)
    return _job_view(agent, job, s.institute_id)


@router.get("/find/{job_id}")
async def find_status(job_id: str, s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id)
            return agent, (store.get_find(db, agent["id"]) if agent else None)
    agent, job = await asyncio.to_thread(load)
    if not agent or not job or job.get("id") != job_id:
        raise _err(404, "not_found", "No such search. Press Find topics again.")
    return _job_view(agent, job, s.institute_id)


# ----------------------------------------------------------------------
# Context next to Find topics: links, files, videos, Knowledge Base items, notes
# ----------------------------------------------------------------------
@router.post("/context/estimate")
async def context_estimate(body: context_mod.ContextIn, s: Staff = Depends(staff)):
    """What reading this context will cost in AI credits (transcription per minute), and the balance."""
    est = await asyncio.to_thread(context_mod.estimate, body)
    est["balance"] = float(await asyncio.to_thread(finder.balance, s.institute_id))
    return est


@router.post("/context", status_code=202)
async def read_context(body: context_mod.ContextIn, s: Staff = Depends(staff)):
    """Read the sources and make the context brief; poll GET /context/{job_id}. Its id then goes to
    POST /find (context_id) and to the writer (context_id in the write options)."""
    agent = await _ready_agent(s)
    est = await asyncio.to_thread(context_mod.estimate, body)
    await _afford_credits(s, agent, est["total_credits"], "read this context")
    job = await context_mod.start(agent, s.user_id, body)
    return context_mod.view(job)


@router.get("/context/{job_id}")
async def context_status(job_id: str, s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id)
            return store.get_job(db, agent["id"], "context") if agent else None
    job = await asyncio.to_thread(load)
    if not job or job.get("id") != job_id:
        raise _err(404, "not_found", "No such context being read. Add it again.")
    return context_mod.view(job)


# ----------------------------------------------------------------------
# Use this topic: write the post (Blog -> New post)
# ----------------------------------------------------------------------
async def _ready_agent(s: Staff) -> Dict[str, Any]:
    def prepare():
        with btdb.session() as db:
            return store.get_agent(db, s.institute_id) or store.create_agent(db, s.institute_id, s.user_id)
    return await asyncio.to_thread(prepare)


async def _afford_credits(s: Staff, agent: Dict[str, Any], credits: float, what: str) -> None:
    """Like _afford, for a cost already in credits (the write estimate includes images)."""
    spent = await asyncio.to_thread(_db, store.month_cost, agent["id"], date.today().replace(day=1))
    cap = float(agent.get("monthly_usd_cap") or 0)
    if cap and spent >= cap:
        raise _err(status.HTTP_429_TOO_MANY_REQUESTS, "monthly_cap",
                   "This month's limit for blog topics is used up. It resets on the 1st.")
    have = float(await asyncio.to_thread(finder.balance, s.institute_id))
    if have < credits:
        raise _err(status.HTTP_402_PAYMENT_REQUIRED, "no_credits",
                   f"Not enough AI credits to {what}: it needs about {credits:g} and you have {have:g}.")


async def _afford(s: Staff, agent: Dict[str, Any], usd: float, what: str) -> None:
    spent = await asyncio.to_thread(_db, store.month_cost, agent["id"], date.today().replace(day=1))
    cap = float(agent.get("monthly_usd_cap") or 0)
    if cap and spent >= cap:
        raise _err(status.HTTP_429_TOO_MANY_REQUESTS, "monthly_cap",
                   "This month's limit for blog topics is used up. It resets on the 1st.")
    have, need = await asyncio.gather(asyncio.to_thread(finder.balance, s.institute_id),
                                      asyncio.to_thread(finder.estimate_credits, usd))
    if have < need:
        raise _err(status.HTTP_402_PAYMENT_REQUIRED, "no_credits", f"Not enough AI credits to {what}. Add credits "
                                                                    "and try again.")


async def _topic_or_404(s: Staff, topic_id: str) -> Dict[str, Any]:
    topic = await asyncio.to_thread(_db, store.get_topic, topic_id, s.institute_id)
    if topic is None:
        raise _err(404, "not_found", "No such topic.")
    return topic


def _topic_length(agent: Dict[str, Any], topic: Dict[str, Any]) -> str:
    return form.prefill(topic, agent.get("brief_json"), agent.get("settings_json")).get("length") or "STANDARD"


@router.post("/topics/{topic_id}/write/estimate")
async def write_estimate(topic_id: str, body: Optional[writer.WriteOptions] = None, s: Staff = Depends(staff)):
    """What writing this topic with these options will cost in AI credits (shown before writing), and the
    institute's balance."""
    agent = await _ready_agent(s)
    topic = await _topic_or_404(s, topic_id)
    est = await asyncio.to_thread(writer.estimate, body or writer.WriteOptions(), _topic_length(agent, topic))
    est["balance"] = float(await asyncio.to_thread(finder.balance, s.institute_id))
    return est


@router.post("/topics/{topic_id}/write", status_code=202)
async def write_post(topic_id: str, body: Optional[writer.WriteOptions] = None, s: Staff = Depends(staff)):
    """Write the post for this topic with these options (length, cover and images inside); poll
    GET /write/{job_id}. A write already going for the institute is returned as is."""
    agent = await _ready_agent(s)
    topic = await _topic_or_404(s, topic_id)
    options = body or writer.WriteOptions()
    est = await asyncio.to_thread(writer.estimate, options, _topic_length(agent, topic))
    await _afford_credits(s, agent, est["total_credits"], "write this post")
    job = await writer.start(agent, s.user_id, topic, options)
    return writer.view(job)


@router.get("/write/{job_id}")
async def write_status(job_id: str, s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id)
            return store.get_job(db, agent["id"], "write") if agent else None
    job = await asyncio.to_thread(load)
    if not job or job.get("id") != job_id:
        raise _err(404, "not_found", "No such post being written. Press Use this topic again.")
    return writer.view(job)


# ----------------------------------------------------------------------
# blog engine (autopilot)
# ----------------------------------------------------------------------
def _engine_view(agent: Dict[str, Any], job: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    st = engine.state_of(agent)
    running = bool(job and job.get("status") == "running")
    settings = engine.settings_of(agent)
    nxt = engine.next_run(agent)
    per_post = writer.estimate(settings.write_options())
    per_post["total_credits"] = round(per_post["total_credits"] + float(finder.estimate_credits(finder.EST_USD)), 2)
    return {"settings": settings.model_dump(), "runs": st.get("runs") or [], "context": engine.context_view(agent),
            "next_run_at": nxt.isoformat() if nxt else None, "per_post": per_post,
            "last_run_day": st.get("last_run_day"), "running": running,
            "running_step": job.get("step") if running else None,
            "credits_this_month": round(engine.credits_this_month(agent), 2),
            "next_group": engine.next_group(agent), "groups": {k: list(v) for k, v in engine.MIX_GROUPS.items()},
            "tz": (agent.get("settings_json") or {}).get("tz") or "Asia/Kolkata"}


async def _engine_state(s: Staff) -> Dict[str, Any]:
    agent = await _ready_agent(s)
    job = await asyncio.to_thread(_db, store.get_job, agent["id"], "engine_run")
    return _engine_view(agent, job)


@router.get("/engine")
async def get_engine(s: Staff = Depends(staff)):
    return await _engine_state(s)


@router.put("/engine")
async def put_engine(body: engine.EngineSettings, s: Staff = Depends(admin)):
    """Save the engine's settings. Turning it on schedules the next run at the chosen hour."""
    agent = await _ready_agent(s)
    sched = body.schedule
    if not sched.start_date:  # anchors "every 2 weeks" and custom repeats on the day it is set up
        sched = sched.model_copy(update={"start_date": engine.local_now(agent).date().isoformat()})
    settings = body.model_copy(update={"updated_by": s.user_id, "schedule": sched}).model_dump()
    await asyncio.to_thread(_db, store.update_agent, agent["id"], status="ACTIVE", settings={"engine": settings})
    return await _engine_state(s)


@router.post("/engine/run", status_code=202)
async def run_engine(s: Staff = Depends(admin)):
    """Run the engine now (find, write, save a draft), whatever the schedule. 409 when a run is going."""
    agent = await _ready_agent(s)
    job = await asyncio.to_thread(_db, store.get_job, agent["id"], "engine_run")
    if job and job.get("status") == "running":
        raise _err(409, "running", "The blog engine is already writing a post.")
    est = await asyncio.to_thread(writer.estimate, engine.settings_of(agent).write_options())
    need = est["total_credits"] + float(await asyncio.to_thread(finder.estimate_credits, finder.EST_USD))
    ctx_view = await asyncio.to_thread(engine.context_view, agent)
    if ctx_view.get("set") and not ctx_view.get("read"):
        need += float(ctx_view.get("read_credits") or 0)  # its context is read on this run
    await _afford_credits(s, agent, need, "run the blog engine")
    engine.start_now(agent, s.user_id)
    return {"queued": True}


# ----------------------------------------------------------------------
# topics
# ----------------------------------------------------------------------
def _public_topic(t: Dict[str, Any]) -> Dict[str, Any]:
    m = t.get("metrics_json") or {}
    return {
        "id": t["id"], "kind": t["kind"], "status": t["status"], "title": t["title"],
        "primary_keyword": t["primary_keyword"], "secondary_keywords": t.get("secondary_keywords") or [],
        "questions": t.get("questions_json") or [], "format": t["format"], "intent": t["intent"],
        "buyer_fit": t["buyer_fit"], "language": t["language"], "why_now": t.get("why_now"),
        "target_post_id": t.get("target_post_id"), "post_id": t.get("post_id"), "plan": t.get("plan_json") or {},
        "score": t.get("score"),
        "score_parts": (t.get("score_json") or {}).get("parts"), "score_notes": (t.get("score_json") or {}).get("notes"),
        "metrics": {k: m.get(k) for k in ("volume", "volume_total", "competition", "cpc_low", "cpc_high",
                                           "difficulty", "own_rank", "momentum", "monthly", "top_results")},
        "evidence": t.get("evidence_json") or {}, "expires_at": t.get("expires_at"),
        "decided_by": t.get("decided_by"), "decided_at": t.get("decided_at"), "reject_reason": t.get("reject_reason"),
        "first_seen_at": t.get("first_seen_at"), "last_seen_at": t.get("last_seen_at"),
    }


@router.get("/topics")
async def list_topics(status_: str = Query("SUGGESTED,ACCEPTED", alias="status"),
                      kind: Optional[Literal["NEW", "REFRESH"]] = None,
                      limit: int = Query(50, ge=1, le=200), offset: int = Query(0, ge=0),
                      s: Staff = Depends(staff)):
    agent = await _agent_or_404(s)
    statuses = [x.strip().upper() for x in status_.split(",") if x.strip().upper() in TOPIC_STATUSES]
    if not statuses:
        raise _err(422, "bad_status", f"status must be among {', '.join(TOPIC_STATUSES)}.")
    rows = await asyncio.to_thread(_db, store.list_topics, agent["id"], statuses=statuses, kind=kind, limit=limit,
                                   offset=offset)
    return {"topics": [_public_topic(t) for t in rows], "limit": limit, "offset": offset}


@router.get("/suggestions")
async def suggestions(limit: int = Query(20, ge=1, le=50), kind: Optional[Literal["NEW", "REFRESH"]] = None,
                      s: Staff = Depends(staff)):
    """The Create blog form's "Find topics" list: the best open topics, each with `form` filled in.
    A topic someone already pressed Generate on (IN_DRAFT) is not offered again."""
    agent = await _agent_or_404(s)
    rows = await asyncio.to_thread(_db, store.list_topics, agent["id"], statuses=["SUGGESTED", "ACCEPTED"], kind=kind,
                                   limit=limit, offset=0)
    brief, settings = agent.get("brief_json") or {}, agent.get("settings_json") or {}
    out = []
    for t in rows:
        m = t.get("metrics_json") or {}
        out.append({
            "id": t["id"], "kind": t["kind"], "status": t["status"], "title": t["title"],
            "blog_type": t["format"], "blog_type_label": form.TYPE_LABELS.get(t["format"], t["format"]),
            "target_keyword": t["primary_keyword"], "why_now": t.get("why_now"), "score": t.get("score"),
            "monthly_searches": m.get("volume"), "difficulty": m.get("difficulty"), "own_rank": m.get("own_rank"),
            "sources": (t.get("evidence_json") or {}).get("sources") or {}, "expires_at": t.get("expires_at"),
            "form": form.prefill(t, brief, settings),
        })
    return {"suggestions": out, "refreshed_at": (agent.get("cursor_json") or {}).get("daily_day")}


@router.get("/topics/{topic_id}")
async def get_topic(topic_id: str, s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            t = store.get_topic(db, topic_id, s.institute_id)
            return t, (store.topic_signals(db, topic_id) if t else [])
    t, signals = await asyncio.to_thread(load)
    if t is None:
        raise _err(404, "not_found", "No such topic.")
    agent = await _agent_or_404(s)
    return {"topic": _public_topic(t), "signals": signals,
            "form": form.prefill(t, agent.get("brief_json"), agent.get("settings_json"))}


async def _decide(topic_id: str, s: Staff, status_: str, *, reason: Optional[str] = None,
                  post_id: Optional[str] = None) -> Dict[str, Any]:
    t = await asyncio.to_thread(_db, store.decide_topic, topic_id, s.institute_id, status=status_, user_id=s.user_id,
                                reason=reason, post_id=post_id)
    if t is None:
        raise _err(404, "not_found", "No such topic.")
    return {"topic": _public_topic(t)}


@router.post("/topics/{topic_id}/accept")
async def accept(topic_id: str, s: Staff = Depends(admin)):
    return await _decide(topic_id, s, "ACCEPTED")


@router.post("/topics/{topic_id}/reject")
async def reject(topic_id: str, body: RejectIn, s: Staff = Depends(staff)):
    """The reason is shown to the AI next time, so it stops suggesting topics like this one."""
    return await _decide(topic_id, s, "REJECTED", reason=body.reason.strip())


@router.post("/topics/{topic_id}/use")
async def use(topic_id: str, body: Optional[UseIn] = None, s: Staff = Depends(staff)):
    """Generate was pressed on this suggestion: it leaves the list (IN_DRAFT). 409 when someone took it
    first. post_id is the draft, when the form already has one; /written can set it later."""
    t, moved = await asyncio.to_thread(_db, store.use_topic, topic_id, s.institute_id, user_id=s.user_id,
                                       post_id=(body.post_id if body else None))
    if t is None:
        raise _err(404, "not_found", "No such topic.")
    if not moved:
        raise _err(409, "taken", f"This topic is already {t['status'].lower().replace('_', ' ')}.")
    return {"topic": _public_topic(t)}


@router.post("/topics/{topic_id}/written")
async def written(topic_id: str, body: Optional[WrittenIn] = None, s: Staff = Depends(staff)):
    """The post from this topic was published."""
    return await _decide(topic_id, s, "WRITTEN", post_id=(body.post_id if body else None))


@router.post("/topics/{topic_id}/reopen")
async def reopen(topic_id: str, s: Staff = Depends(admin)):
    """Back on the list, e.g. its draft was thrown away."""
    return await _decide(topic_id, s, "SUGGESTED")
