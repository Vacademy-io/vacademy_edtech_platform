"""The blog engine: autopilot that finds a topic and writes a post on a schedule (blog generator spec,
"Scheduler: autopilot").

Settings (settings_json.engine, edited on the Blog engine screen): on/off, how often (daily, Mon/Wed/Fri,
weekly on Monday) and at what hour in the institute's time zone, the topic mix, approval (a person
approves - the default - or auto-publish), who is told, a monthly AI-credit limit and the author name.

A run (overnight from the scheduler, or Run now): the Find research (finder.research) picks the best
topic of the blog-type group furthest below its share of this month's posts; the writer writes it; the
post is saved as a DRAFT through admin_core's internal blog endpoint (published only with auto-publish
and a post that passed its check); the topic is marked used; the run is charged to AI credits as one
row; the setter and the reviewers get a bell alert and an email with the link. Every run is recorded in
cursor_json.engine.runs (the newest 60).
"""
from __future__ import annotations

import asyncio
import logging
import uuid
from datetime import datetime, timezone
from typing import Any, Dict, List, Literal, Optional
from zoneinfo import ZoneInfo

import httpx
from pydantic import BaseModel, ConfigDict, Field, field_validator

from . import db as btdb
from . import finder, store, writer
from .cost import RunCost

logger = logging.getLogger(__name__)

TICK_S = 600
MIX_GROUPS = {
    "compare": ("COMPARISON", "ALTERNATIVES"),
    "lists": ("BEST_LIST",),
    "guides": ("HOW_TO", "TREND", "CASE_STUDY"),
}
DEFAULT_MIX = {"compare": 40, "lists": 30, "guides": 30}
WEEKDAYS = {"DAILY": (0, 1, 2, 3, 4, 5, 6), "THREE_A_WEEK": (0, 2, 4), "WEEKLY": (0,)}
INTERNAL_BLOG = "/admin-core-service/internal/catalogue-blog/v1"


class EngineSettings(BaseModel):
    model_config = ConfigDict(extra="ignore")
    enabled: bool = False
    frequency: Literal["DAILY", "THREE_A_WEEK", "WEEKLY"] = "DAILY"
    run_hour: int = Field(2, ge=0, le=23)
    mix: Dict[str, int] = Field(default_factory=lambda: dict(DEFAULT_MIX))
    approval: Literal["REVIEW", "AUTO_PUBLISH"] = "REVIEW"
    reviewer_emails: List[str] = Field(default_factory=list, max_length=5)
    monthly_credit_limit: Optional[float] = Field(None, ge=0)
    author_name: Optional[str] = Field(None, max_length=120)
    updated_by: Optional[str] = None

    @field_validator("mix")
    @classmethod
    def _mix(cls, v: Dict[str, int]) -> Dict[str, int]:
        out = {k: max(0, min(100, int(v.get(k, 0)))) for k in MIX_GROUPS}
        return out if sum(out.values()) > 0 else dict(DEFAULT_MIX)

    @field_validator("reviewer_emails")
    @classmethod
    def _emails(cls, v: List[str]) -> List[str]:
        return [e.strip() for e in v if "@" in (e or "") and len(e.strip()) <= 254][:5]


def settings_of(agent: Dict[str, Any]) -> EngineSettings:
    return EngineSettings.model_validate((agent.get("settings_json") or {}).get("engine") or {})


def state_of(agent: Dict[str, Any]) -> Dict[str, Any]:
    return (agent.get("cursor_json") or {}).get("engine") or {}


def local_now(agent: Dict[str, Any], now: Optional[datetime] = None) -> datetime:
    try:
        tz = ZoneInfo((agent.get("settings_json") or {}).get("tz") or "Asia/Kolkata")
    except Exception:  # noqa: BLE001
        tz = ZoneInfo("Asia/Kolkata")
    return (now or datetime.now(timezone.utc)).astimezone(tz)


def is_due(agent: Dict[str, Any], now: Optional[datetime] = None) -> bool:
    s = settings_of(agent)
    if not s.enabled:
        return False
    t = local_now(agent, now)
    return (t.hour >= s.run_hour and t.weekday() in WEEKDAYS[s.frequency]
            and state_of(agent).get("last_run_day") != t.date().isoformat())


def month_runs(agent: Dict[str, Any], now: Optional[datetime] = None) -> List[Dict[str, Any]]:
    month = local_now(agent, now).strftime("%Y-%m")
    return [r for r in state_of(agent).get("runs") or [] if str(r.get("day") or "").startswith(month)]


def next_group(agent: Dict[str, Any], now: Optional[datetime] = None) -> str:
    """The blog-type group furthest below its share of this month's posts."""
    mix = settings_of(agent).mix
    done = [r for r in month_runs(agent, now) if r.get("status") in ("drafted", "published")]
    total = len(done) + 1
    counts = {g: sum(1 for r in done if r.get("group") == g) for g in MIX_GROUPS}
    want = {g: mix.get(g, 0) / max(1, sum(mix.values())) for g in MIX_GROUPS}
    return max(MIX_GROUPS, key=lambda g: (want[g] - counts[g] / total, want[g]))


def credits_this_month(agent: Dict[str, Any], now: Optional[datetime] = None) -> float:
    return sum(float(r.get("credits") or 0) for r in month_runs(agent, now))


# ----------------------------------------------------------------------
# admin_core: save and publish the post (internal HMAC call)
# ----------------------------------------------------------------------
async def _admin_core(method: str, path: str, *, params: Dict[str, Any], body: Optional[dict] = None) -> dict:
    from ...config import get_settings
    from ..internal_auth import internal_auth_headers

    url = get_settings().admin_core_service_base_url.rstrip("/") + INTERNAL_BLOG + path
    headers = await internal_auth_headers({"Content-Type": "application/json"})
    async with httpx.AsyncClient(timeout=60.0) as client:
        resp = await client.request(method, url, params={k: v for k, v in params.items() if v}, json=body,
                                    headers=headers)
    resp.raise_for_status()
    return resp.json()


def post_body(post: Dict[str, Any], author: Optional[str]) -> Dict[str, Any]:
    return {"title": post["title"], "slug": post.get("slug"), "excerpt": post.get("excerpt"),
            "content_html": post.get("content_html"), "category": post.get("category"), "tags": post.get("tags"),
            "seo_title": post.get("seo_title"), "seo_description": post.get("seo_description"),
            "template": post.get("template"), "recommended_course_ids": post.get("recommended_course_ids"),
            "author_name": author, "status": "DRAFT", "source": "AI"}


# ----------------------------------------------------------------------
# a run
# ----------------------------------------------------------------------
def _db(fn, *a, **kw):
    with btdb.session() as db:
        return fn(db, *a, **kw)


async def _noop(_: str) -> None:
    return None


def _admin_url(institute_id: str) -> Optional[str]:
    try:
        with btdb.session() as db:
            return store.admin_portal_url(db, institute_id)
    except Exception:  # noqa: BLE001
        return None


async def _notify(agent: Dict[str, Any], s: EngineSettings, run: Dict[str, Any]) -> None:
    from ..staff_notify import email, system_alert

    published = run["status"] == "published"
    title = ("New blog post published: " if published else "New blog draft to review: ") + run["post_title"]
    base = _admin_url(agent["institute_id"])
    link = f"{base.rstrip('/')}/manage-pages?blog={run['post_id']}" if base else None
    body = (f"The blog engine wrote \"{run['post_title']}\" on {run['topic_title']}."
            + ("" if published else " It is saved as a draft: open it, check it and press Publish.")
            + (" The automatic check flagged a few things to look at." if run.get("needs_review") else ""))
    if s.updated_by:
        await system_alert(agent["institute_id"], [s.updated_by], title, body, source="BLOG_ENGINE",
                           source_id=run["post_id"], data={"post_id": run["post_id"]})
    if s.reviewer_emails:
        html = f"<p>{body}</p>" + (f'<p><a href="{link}">Open the post</a></p>' if link else "")
        await email(agent["institute_id"], [{"email": e} for e in s.reviewer_emails], title, html,
                    source="BLOG_ENGINE", source_id=run["post_id"])


async def run_once(agent: Dict[str, Any], *, by: Optional[str] = None) -> Optional[Dict[str, Any]]:
    """One engine run for this institute; None when another run is going. Returns the recorded run."""
    s = settings_of(agent)
    now = datetime.now(timezone.utc)
    job = {"id": str(uuid.uuid4()), "status": "running", "step": "find", "started_at": now.isoformat(), "by": by}
    if await asyncio.to_thread(_db, store.claim_job, agent["id"], "engine_run", job) is not None:
        return None
    group = next_group(agent)
    run: Dict[str, Any] = {"id": job["id"], "day": local_now(agent, now).date().isoformat(), "at": now.isoformat(),
                           "by": by or "schedule", "group": group, "status": "failed", "credits": 0}
    cost = RunCost()

    async def step(name: str) -> None:
        await asyncio.to_thread(_db, store.set_job, agent["id"], "engine_run", job["id"], {"step": name})

    try:
        limit = s.monthly_credit_limit
        if limit is not None and credits_this_month(agent) >= limit:
            run.update(status="skipped", reason="This month's AI credit limit for the blog engine is used up.")
            return run
        need = await asyncio.to_thread(finder.estimate_credits, finder.EST_USD + writer.EST_USD)
        if await asyncio.to_thread(finder.balance, agent["institute_id"]) < need:
            run.update(status="skipped", reason="Not enough AI credits.")
            return run
        res = await finder.research(agent, [], step, cost=cost, prefer=MIX_GROUPS[group])
        top = res["top"]
        if not top:
            run.update(status="skipped", reason="No new topic was found today.")
            return run
        run.update(topic_id=top["id"], topic_title=top["title"])
        fresh = await asyncio.to_thread(_db, store.get_agent_by_id, agent["id"]) or agent
        await step("write")
        post = await writer.write(fresh, top, cost=cost, step=step, econ=res["econ"])
        await step("save")
        saved = await _admin_core("POST", "/post", body=post_body(post, s.author_name),
                                  params={"instituteId": agent["institute_id"], "actorUserId": s.updated_by})
        run.update(post_id=saved["id"], post_title=saved.get("title") or post["title"],
                   needs_review=post["needs_review"], status="drafted")
        await asyncio.to_thread(_db, store.use_topic, top["id"], agent["institute_id"], user_id=by, post_id=saved["id"])
        if s.approval == "AUTO_PUBLISH" and not post["needs_review"]:
            await _admin_core("POST", "/post/publish", params={"instituteId": agent["institute_id"],
                                                               "postId": saved["id"], "actorUserId": s.updated_by})
            run["status"] = "published"
            await asyncio.to_thread(_db, store.decide_topic, top["id"], agent["institute_id"], status="WRITTEN",
                                    user_id=by, post_id=saved["id"])
        try:
            await _notify(agent, s, run)
        except Exception:  # noqa: BLE001 - a missed alert never fails the run
            logger.warning("blog engine: notify failed for %s", agent["id"], exc_info=True)
        return run
    except Exception as exc:  # noqa: BLE001
        logger.exception("blog engine: run failed for %s", agent["id"])
        run.update(status="failed", reason=f"{type(exc).__name__}: something went wrong; it tries again next time.")
        return run
    finally:
        run["credits"] = await asyncio.to_thread(finder.charge, agent["institute_id"], by or s.updated_by, job["id"],
                                                 cost, kind="engine", description="Blog engine: a post")
        await asyncio.to_thread(_db, store.add_engine_run, agent["id"], run)
        await asyncio.to_thread(_db, store.set_job, agent["id"], "engine_run", job["id"],
                                {"status": "done", "finished_at": datetime.now(timezone.utc).isoformat(),
                                 "run_status": run["status"]})


_TASKS: set = set()


def start_now(agent: Dict[str, Any], by: Optional[str]) -> None:
    """Run now, in the background; the screen polls the engine state."""
    task = asyncio.get_running_loop().create_task(run_once(agent, by=by), name=f"blog-engine-{agent['id']}")
    _TASKS.add(task)
    task.add_done_callback(_TASKS.discard)


async def tick() -> int:
    """Run every engine that is due, one after the other. Returns how many ran."""
    agents = await asyncio.to_thread(_db, store.engine_agents)
    ran = 0
    for agent in agents:
        if not is_due(agent):
            continue
        from . import flags
        if not flags.available(agent["institute_id"]):
            continue
        if await run_once(agent) is not None:
            ran += 1
    return ran
