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
import logging
from datetime import date, timedelta
from typing import Any, Dict, FrozenSet, List, Literal, Optional

from fastapi import APIRouter, Depends, HTTPException, Query, status
from pydantic import BaseModel, ConfigDict, Field, ValidationError

from ..core.security import get_pinned_principal
from ..schemas.auth import PinnedPrincipal
from ..services.blog_topics import brief as brief_mod
from ..services.blog_topics import db as btdb
from ..services.blog_topics import context as context_mod
from ..services.blog_topics import competitor_study, connection, engine, finder, flags, form, search_console, site_learn, store, writer

router = APIRouter(prefix="/blog-topics/v1", tags=["blog-topics"])

MANAGE_ROLES: FrozenSet[str] = frozenset({"ADMIN", "ADMIN_NON_ROOT", "SUPER_ADMIN", "OWNER"})
TOPIC_STATUSES = ("SUGGESTED", "ACCEPTED", "REJECTED", "IN_DRAFT", "WRITTEN", "EXPIRED")


logger = logging.getLogger(__name__)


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


async def _agent_or_404(s: Staff, engine_id: Optional[str] = None) -> Dict[str, Any]:
    """The institute's own engine, or with engine_id one of its website engines."""
    agent = await asyncio.to_thread(_db, store.get_agent, s.institute_id, engine_id)
    if agent is None:
        if engine_id:
            raise _err(status.HTTP_404_NOT_FOUND, "no_engine", "No such blog engine.")
        raise _err(status.HTTP_404_NOT_FOUND, "no_agent", "The researcher is not set up for this institute.")
    return agent


def _public_agent(agent: Dict[str, Any]) -> Dict[str, Any]:
    cursor = agent.get("cursor_json") or {}
    return {
        "id": agent["id"], "status": agent["status"], "brief": agent.get("brief_json"),
        "destination_id": agent.get("destination_id"), "name": agent.get("name"),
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
    # a website's engine (Blog engine page); none = the institute's own
    engine_id: Optional[str] = Field(None, max_length=64)


class EngineIn(BaseModel):
    model_config = ConfigDict(extra="forbid")
    destination_id: str = Field(min_length=1, max_length=64)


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
async def get_agent(engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    agent = await asyncio.to_thread(_db, store.get_agent, s.institute_id, engine_id)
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
async def edit_brief(body: Dict[str, Any], engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(admin)):
    """An admin's brief (audience, offer, country, languages, seeds, buyer_queries, competitors, avoid).
    Fields left out keep their value. Stored as EDITED: never rebuilt on its own afterwards."""
    agent = await _agent_or_404(s, engine_id)
    try:
        brief = await asyncio.to_thread(brief_mod.apply_edit, agent, body)
    except ValidationError as exc:
        raise _err(422, "bad_brief", str(exc)[:500]) from None
    return {"brief": brief}


@router.get("/agent/stats")
async def stats(days: int = Query(30, ge=1, le=120), engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    agent = await _agent_or_404(s, engine_id)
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
            if body.engine_id:
                agent = store.get_agent(db, s.institute_id, body.engine_id)
            else:
                agent = store.get_agent(db, s.institute_id) or store.create_agent(db, s.institute_id, s.user_id)
            spent = store.month_cost(db, agent["id"], date.today().replace(day=1)) if agent else 0
            return agent, spent
    agent, spent = await asyncio.to_thread(prepare)
    if agent is None:
        raise _err(404, "no_engine", "No such blog engine.")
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
async def find_status(job_id: str, engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id, engine_id)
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
async def read_context(body: context_mod.ContextIn, engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    """Read the sources and make the context brief; poll GET /context/{job_id}. Its id then goes to
    POST /find (context_id) and to the writer (context_id in the write options)."""
    agent = await _ready_agent(s, engine_id)
    est = await asyncio.to_thread(context_mod.estimate, body)
    await _afford_credits(s, agent, est["total_credits"], "read this context")
    job = await context_mod.start(agent, s.user_id, body)
    return context_mod.view(job)


@router.get("/context/{job_id}")
async def context_status(job_id: str, engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id, engine_id)
            return store.get_job(db, agent["id"], "context") if agent else None
    job = await asyncio.to_thread(load)
    if not job or job.get("id") != job_id:
        raise _err(404, "not_found", "No such context being read. Add it again.")
    return context_mod.view(job)


# ----------------------------------------------------------------------
# Use this topic: write the post (Blog -> New post)
# ----------------------------------------------------------------------
async def _ready_agent(s: Staff, engine_id: Optional[str] = None) -> Dict[str, Any]:
    """The engine to work with: a website's (engine_id), else the institute's own, made on first use."""
    if engine_id:
        return await _agent_or_404(s, engine_id)

    def prepare():
        with btdb.session() as db:
            return store.get_agent(db, s.institute_id) or store.create_agent(db, s.institute_id, s.user_id)
    return await asyncio.to_thread(prepare)


async def _topic_agent(s: Staff, topic: Dict[str, Any]) -> Dict[str, Any]:
    """The engine that found this topic: it is written from that engine's brief and website."""
    agent = await asyncio.to_thread(_db, store.get_agent_by_id, topic["agent_id"])
    if agent and agent.get("institute_id") == s.institute_id:
        return agent
    return await _ready_agent(s)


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
    topic = await _topic_or_404(s, topic_id)
    agent = await _topic_agent(s, topic)
    est = await asyncio.to_thread(writer.estimate, body or writer.WriteOptions(), _topic_length(agent, topic))
    est["balance"] = float(await asyncio.to_thread(finder.balance, s.institute_id))
    return est


@router.post("/topics/{topic_id}/write", status_code=202)
async def write_post(topic_id: str, body: Optional[writer.WriteOptions] = None, s: Staff = Depends(staff)):
    """Write the post for this topic with these options (length, cover and images inside); poll
    GET /write/{job_id}. A write already going for the institute is returned as is."""
    topic = await _topic_or_404(s, topic_id)
    agent = await _topic_agent(s, topic)
    options = body or writer.WriteOptions()
    est = await asyncio.to_thread(writer.estimate, options, _topic_length(agent, topic))
    await _afford_credits(s, agent, est["total_credits"], "write this post")
    job = await writer.start(agent, s.user_id, topic, options)
    return writer.view(job)


@router.get("/write/{job_id}")
async def write_status(job_id: str, engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    def load():
        with btdb.session() as db:
            agent = store.get_agent(db, s.institute_id, engine_id)
            return store.get_job(db, agent["id"], "write") if agent else None
    job = await asyncio.to_thread(load)
    if not job or job.get("id") != job_id:
        raise _err(404, "not_found", "No such post being written. Press Use this topic again.")
    return writer.view(job)


# ----------------------------------------------------------------------
# blog engine (autopilot)
# ----------------------------------------------------------------------
# A run's steps in order, as the Blog engine page shows its progress (engine, then finder, then writer).
ENGINE_STEPS = ("find", "learn", "context", "brief", "plan", "collect", "group", "measure", "rank",
                "research", "outline", "write", "check", "images", "seo", "save", "next_topics")

def _engine_view(agent: Dict[str, Any], job: Optional[Dict[str, Any]],
                 runs: Optional[List[Dict[str, Any]]] = None) -> Dict[str, Any]:
    st = engine.state_of(agent)
    running = bool(job and job.get("status") == "running")
    settings = engine.settings_of(agent)
    nxt = engine.next_run(agent)
    per_post = writer.estimate(settings.write_options())
    per_post["total_credits"] = round(per_post["total_credits"] + float(finder.estimate_credits(finder.EST_USD)), 2)
    per_post["per_run_credits"] = round(per_post["total_credits"] * settings.posts_per_run, 2)
    return {"settings": settings.model_dump(), "runs": runs if runs is not None else (st.get("runs") or []),
            "context": engine.context_view(agent), "steps": list(ENGINE_STEPS),
            "running_since": job.get("started_at") if running else None,
            "next_run_at": nxt.isoformat() if nxt else None, "per_post": per_post,
            "last_run_day": st.get("last_run_day"), "running": running,
            "running_step": job.get("step") if running else None,
            # which post of the run is being written (posts per run)
            "running_post": job.get("post") if running else None,
            "running_posts": job.get("posts") if running else None,
            # picking the next topics only (Plan now, or a short queue), not writing
            "planning": running and job.get("kind") == "plan",
            # the topics picked ahead: each written at its planned time unless changed
            "queue": engine.queue_view(agent), "queue_size": engine.QUEUE_SIZE,
            "plan_note": (job or {}).get("reason") if job and job.get("kind") == "plan" and not running else None,
            "credits_this_month": round(engine.credits_this_month(agent), 2),
            "next_group": engine.next_group(agent), "groups": {k: list(v) for k, v in engine.MIX_GROUPS.items()},
            "tz": (agent.get("settings_json") or {}).get("tz") or "Asia/Kolkata"}


async def _engine_state(s: Staff, engine_id: Optional[str] = None) -> Dict[str, Any]:
    agent = await _ready_agent(s, engine_id)
    runs = engine.state_of(agent).get("runs") or []

    def load():
        with btdb.session() as db:
            job = store.get_job(db, agent["id"], "engine_run")
            posts = store.post_states(db, s.institute_id, [r.get("post_id") for r in runs])
            site = (store.destination_sites(db, s.institute_id, agent["destination_id"], active_only=False)
                    if agent.get("destination_id") else [])
            ids = [r.get("post_id") for r in runs]
            traffic = store.post_traffic(db, s.institute_id, ids, engine.TRAFFIC_DAYS)
            before = store.post_traffic(db, s.institute_id, ids, engine.TRAFFIC_DAYS, before=engine.TRAFFIC_DAYS)
            return job, posts, (site[0]["blog_url"] if site else None), traffic, before
    job, posts, blog_url, traffic, before = await asyncio.to_thread(load)
    live = engine.live_runs(runs, posts, blog_url)
    results = engine.with_traffic(agent, live, traffic, previous=before)  # adds each run's numbers too
    return {**_engine_view(agent, job, live), "engine": _engine_summary(agent), "traffic": results,
            "site": site_learn.summary(agent),
            "search_console": search_console.summary(agent) if agent.get("destination_id") else None,
            "competition": competitor_study.summary(agent) if agent.get("destination_id") else None}


@router.get("/engine")
async def get_engine(engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    return await _engine_state(s, engine_id)


@router.get("/engine/traffic")
async def get_engine_traffic(engine_id: Optional[str] = Query(None, max_length=64),
                             days: int = Query(engine.TRAFFIC_DAYS, ge=1, le=366),
                             post_id: Optional[str] = Query(None, max_length=64),
                             s: Staff = Depends(staff)):
    """Results for another period (7, 30, 90 or 365 days) or one post: readers, from search, page
    opens, readers per day, the busiest posts and the same totals for the period before."""
    if days not in engine.TRAFFIC_PERIODS:
        raise _err(422, "bad_period", f"The period is one of {', '.join(map(str, engine.TRAFFIC_PERIODS))} days.")
    agent = await _ready_agent(s, engine_id)
    runs = engine.state_of(agent).get("runs") or []

    def load():
        with btdb.session() as db:
            ids = [r.get("post_id") for r in runs]
            posts = store.post_states(db, s.institute_id, ids)
            site = (store.destination_sites(db, s.institute_id, agent["destination_id"], active_only=False)
                    if agent.get("destination_id") else [])
            now = store.post_traffic(db, s.institute_id, ids, days)
            before = store.post_traffic(db, s.institute_id, ids, days, before=days)
            return posts, (site[0]["blog_url"] if site else None), now, before
    posts, blog_url, now, before = await asyncio.to_thread(load)
    live = engine.live_runs(runs, posts, blog_url)
    if post_id and post_id not in {r.get("post_id") for r in live}:
        raise _err(404, "not_found", "That post is not one of this engine's posts.")
    return engine.with_traffic(agent, live, now, days=days, post_id=post_id, previous=before)


@router.put("/engine")
async def put_engine(body: engine.EngineSettings, engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(admin)):
    """Save the engine's settings. Turning it on schedules the next run at the chosen hour."""
    agent = await _ready_agent(s, engine_id)
    sched = body.schedule
    if not sched.start_date:  # anchors "every 2 weeks" and custom repeats on the day it is set up
        sched = sched.model_copy(update={"start_date": engine.local_now(agent).date().isoformat()})
    settings = body.model_copy(update={"updated_by": s.user_id, "schedule": sched}).model_dump()
    await asyncio.to_thread(_db, store.update_agent, agent["id"], status="ACTIVE", settings={"engine": settings})
    if settings["enabled"] and len(engine.queue_of(agent)) < engine.QUEUE_SIZE and agent["id"] not in engine._PLANNING:
        job = await asyncio.to_thread(_db, store.get_job, agent["id"], "engine_run")
        if not (job and job.get("status") == "running"):  # show the next topics as soon as it is on
            fresh = await asyncio.to_thread(_db, store.get_agent_by_id, agent["id"])
            engine.start_plan(fresh or agent, s.user_id)
    if agent.get("destination_id") and settings["competitors"] != engine.settings_of(agent).competitors:
        fresh = await asyncio.to_thread(_db, store.get_agent_by_id, agent["id"])  # read the new competitors
        site_learn.start(fresh or agent)
    return await _engine_state(s, engine_id)


class QueueChangeIn(BaseModel):
    topic_id: str = Field(..., max_length=64)
    reason: Optional[str] = Field(None, max_length=500)


@router.post("/engine/plan", status_code=202)
async def plan_engine(engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(admin)):
    """Pick the next topics now (fills the queue to its size). 409 when the engine is busy."""
    agent = await _ready_agent(s, engine_id)
    job = await asyncio.to_thread(_db, store.get_job, agent["id"], "engine_run")
    if (job and job.get("status") == "running") or agent["id"] in engine._PLANNING:
        raise _err(409, "running", "The blog engine is busy; try again when it finishes.")
    engine.start_plan(agent, s.user_id)
    return {"planning": True}


@router.post("/engine/queue/change")
async def change_queued(body: QueueChangeIn, engine_id: Optional[str] = Query(None, max_length=64),
                        s: Staff = Depends(admin)):
    """Change one of the next topics: it is set aside and the next best of the same type takes its place."""
    agent = await _ready_agent(s, engine_id)
    try:
        new = await asyncio.to_thread(engine.replace_queued, agent, body.topic_id, by=s.user_id, reason=body.reason)
    except engine.TopicBeingWritten:
        raise _err(409, "being_written", "This topic is already being written, so it can no longer be changed. "
                                         "You can change the next ones.")
    except KeyError:
        raise _err(404, "not_queued", "That topic is no longer in the queue. The page now shows the current ones.")
    except Exception as exc:  # noqa: BLE001 - say why on the page instead of a bare "Internal Server Error"
        logger.exception("blog engine %s: changing topic %s failed", agent["id"], body.topic_id)
        why = str(exc).split("[SQL:")[0].strip().splitlines()[0][:200] if str(exc) else ""
        raise _err(500, "change_failed", f"The topic could not be changed ({type(exc).__name__}"
                                         f"{': ' + why if why else ''}). Please share this message with support.")
    planning = False
    if new is None:  # nothing else to put in its place yet: research a new topic now
        job = await asyncio.to_thread(_db, store.get_job, agent["id"], "engine_run")
        if not (job and job.get("status") == "running") and agent["id"] not in engine._PLANNING:
            fresh = await asyncio.to_thread(_db, store.get_agent_by_id, agent["id"])
            engine.start_plan(fresh or agent, s.user_id)
            planning = True
    state = await _engine_state(s, engine_id)
    # how the change went, for the page: replaced by another topic, or a new one is being picked
    state["changed"] = {"replaced_by": (new or {}).get("title"), "picking_new": planning}
    return state


@router.post("/engine/learn", status_code=202)
async def learn_website(engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(admin)):
    """Read the website again now: its posts, selling pages, gaps and house style (no AI credits)."""
    agent = await _agent_or_404(s, engine_id)
    if not agent.get("destination_id"):
        raise _err(400, "not_a_website", "Only a website's engine learns from its website.")
    return {"learning": site_learn.start(agent) or agent["id"] in site_learn._LEARNING}


@router.post("/engine/search-console")
async def check_search_console(engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(admin)):
    """Read the website's Google searches now (after its owner added the platform's account in Search
    Console). Returns what the page shows: connected or why not, and the searches it nearly ranks for."""
    agent = await _agent_or_404(s, engine_id)
    if not agent.get("destination_id"):
        raise _err(400, "not_a_website", "Only a website's engine reads its website's Search Console.")
    site = await asyncio.to_thread(_db, store.destination_sites, s.institute_id, agent["destination_id"], False)
    if not site:
        raise _err(404, "no_website", "This engine's website was removed.")
    await search_console.refresh(agent, site[0]["host"])
    return search_console.summary(agent)


@router.post("/engine/run", status_code=202)
async def run_engine(engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(admin)):
    """Run the engine now (find, write, save a draft), whatever the schedule. 409 when a run is going."""
    agent = await _ready_agent(s, engine_id)
    job = await asyncio.to_thread(_db, store.get_job, agent["id"], "engine_run")
    if job and job.get("status") == "running":
        raise _err(409, "running", "The blog engine is already writing a post.")
    est = await asyncio.to_thread(writer.estimate, engine.settings_of(agent).write_options())
    # enough for the first post: each next post checks the balance again and stops the run when short
    need = est["total_credits"] + float(await asyncio.to_thread(finder.estimate_credits, finder.EST_USD))
    ctx_view = await asyncio.to_thread(engine.context_view, agent)
    if ctx_view.get("set") and not ctx_view.get("read"):
        need += float(ctx_view.get("read_credits") or 0)  # its context is read on this run
    await _afford_credits(s, agent, need, "run the blog engine")
    engine.start_now(agent, s.user_id)
    return {"queued": True}


# ----------------------------------------------------------------------
# engines: the institute's own and one per website (Blog -> Websites)
# ----------------------------------------------------------------------
def _engine_summary(agent: Dict[str, Any], site: Optional[Dict[str, Any]] = None,
                    conn: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    settings = engine.settings_of(agent)
    runs = engine.state_of(agent).get("runs") or []
    nxt = engine.next_run(agent) if settings.enabled else None
    return {"id": agent["id"], "name": agent.get("name"), "destination_id": agent.get("destination_id"),
            "website": ({"name": site.get("name"), "blog_url": site.get("blog_url")} if site else None),
            "enabled": settings.enabled, "approval": settings.approval,
            "next_run_at": nxt.isoformat() if nxt else None, "last_run": runs[0] if runs else None,
            # a website engine: is the website really showing the posts (see connection.py)
            "connection": conn}


@router.get("/engines")
async def list_engines(s: Staff = Depends(staff)):
    """The institute's engines: its own (always listed, made on first use) and one per website."""
    def load():
        with btdb.session() as db:
            if store.get_agent(db, s.institute_id) is None:
                store.create_agent(db, s.institute_id, s.user_id)
            agents = store.list_agents(db, s.institute_id)
            sites = {x["id"]: x for x in store.destination_sites(db, s.institute_id, active_only=False)}
            rows = {a["destination_id"]: connection.site_row(db, s.institute_id, a["destination_id"])
                    for a in agents if a.get("destination_id")}
            return agents, sites, rows
    agents, sites, rows = await asyncio.to_thread(load)
    conns = await connection.statuses(rows)
    return {"engines": [_engine_summary(a, sites.get(a.get("destination_id") or ""),
                                        conns.get(a.get("destination_id") or "")) for a in agents]}


@router.post("/engines")
async def add_engine(body: EngineIn, s: Staff = Depends(admin)):
    """An engine for one website: it writes about that website's product, from its own pages and
    context, and its posts go to that website only. Returns the existing one when there is one."""
    def make():
        with btdb.session() as db:
            site = store.destination_sites(db, s.institute_id, body.destination_id, active_only=False)
            if not site:
                return None, None
            name = site[0].get("name") or site[0]["host"]
            agent = store.create_site_agent(db, s.institute_id, site[0]["id"], name, s.user_id)
            if agent and not (agent.get("settings_json") or {}).get("engine"):
                # a new website engine starts from its own website as context
                start = engine.EngineSettings(context_sources=[{"kind": "URL", "value": site[0]["root"] + "/",
                                                                 "title": name}])
                store.update_agent(db, agent["id"], settings={"engine": start.model_dump()})
                agent = store.get_agent(db, s.institute_id, agent["id"])
            return agent, site[0]
    agent, site = await asyncio.to_thread(make)
    if agent is None:
        raise _err(404, "no_website", "No such website. Add it under Blog, Websites first.")
    site_learn.start(agent)  # read the website: its posts, selling pages, gaps and house style
    return {"engine": _engine_summary(agent, site)}


@router.delete("/engines/{engine_id}")
async def remove_engine(engine_id: str, s: Staff = Depends(admin)):
    """Removes a website's engine. Its posts stay; the institute's own engine cannot be removed."""
    done = await asyncio.to_thread(_db, store.archive_site_agent, engine_id, s.institute_id)
    if not done:
        raise _err(404, "no_engine", "No such website engine.")
    return {"removed": True}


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
                      engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    agent = await _agent_or_404(s, engine_id)
    statuses = [x.strip().upper() for x in status_.split(",") if x.strip().upper() in TOPIC_STATUSES]
    if not statuses:
        raise _err(422, "bad_status", f"status must be among {', '.join(TOPIC_STATUSES)}.")
    rows = await asyncio.to_thread(_db, store.list_topics, agent["id"], statuses=statuses, kind=kind, limit=limit,
                                   offset=offset)
    return {"topics": [_public_topic(t) for t in rows], "limit": limit, "offset": offset}


@router.get("/suggestions")
async def suggestions(limit: int = Query(20, ge=1, le=50), kind: Optional[Literal["NEW", "REFRESH"]] = None,
                      engine_id: Optional[str] = Query(None, max_length=64), s: Staff = Depends(staff)):
    """The Create blog form's "Find topics" list: the best open topics, each with `form` filled in.
    A topic someone already pressed Generate on (IN_DRAFT) is not offered again."""
    agent = await _agent_or_404(s, engine_id)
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
    agent = await _topic_agent(s, t)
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
