"""The blog engine: autopilot that finds a topic and writes a post on a schedule (blog generator spec,
"Scheduler: autopilot").

Settings (settings_json.engine, edited on the Blog engine screen): on/off; the schedule (like the
engagement engine's: daily, weekly on chosen weekdays, every 2 weeks, monthly on a day, or custom - every
N days, or every N weeks on chosen weekdays - at a time, in a time zone); the post's length and images
(cover and images inside, as on "Use this topic"); the topic mix; approval (a person approves - the
default - or auto-publish); who is told; a monthly AI-credit limit and the author name.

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
import calendar
from datetime import date, datetime, time, timedelta, timezone
from typing import Any, Dict, List, Literal, Optional
from zoneinfo import ZoneInfo

import httpx
from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

from . import db as btdb
from . import context as context_mod
from . import finder, llm, scoring, site_learn, store, writer
from .images import ImageOptions
from .cost import RunCost

logger = logging.getLogger(__name__)

TICK_S = 600
# One share per article type the writer knows (form.TYPE_LABELS).
MIX_GROUPS = {
    "comparison": ("COMPARISON",),
    "alternatives": ("ALTERNATIVES",),
    "best_list": ("BEST_LIST",),
    "how_to": ("HOW_TO",),
    "trend": ("TREND",),
    "case_study": ("CASE_STUDY",),
}
DEFAULT_MIX = {"comparison": 20, "alternatives": 20, "best_list": 30, "how_to": 20, "trend": 5, "case_study": 5}
# Settings and runs saved before the mix had one share per type: three groups.
LEGACY_GROUPS = {"compare": ("comparison", "alternatives"), "lists": ("best_list",),
                 "guides": ("how_to", "trend", "case_study")}
# The engine picks the best topic whatever its type ("Let the engine decide").
BEST_GROUP = "best"
INTERNAL_BLOG = "/admin-core-service/internal/catalogue-blog/v1"


class Schedule(BaseModel):
    """When the engine writes a post (ISO weekdays: 1 = Monday ... 7 = Sunday)."""
    model_config = ConfigDict(extra="ignore")
    repeat: Literal["DAILY", "WEEKLY", "BIWEEKLY", "MONTHLY", "CUSTOM"] = "DAILY"
    every: int = Field(1, ge=1, le=90)                      # CUSTOM: every N days / weeks
    unit: Literal["DAY", "WEEK"] = "DAY"                     # CUSTOM
    weekdays: List[int] = Field(default_factory=lambda: [1, 3, 5])  # WEEKLY, BIWEEKLY, CUSTOM weeks
    day_of_month: int = Field(1, ge=1, le=31)                # MONTHLY (31 = the month's last day)
    time: str = "02:00"                                      # HH:MM in tz
    tz: Optional[str] = None                                 # None = the institute's time zone
    start_date: Optional[str] = None                         # first day it may run; anchors every-N

    @field_validator("weekdays")
    @classmethod
    def _days(cls, v: List[int]) -> List[int]:
        days = sorted({int(d) for d in v if 1 <= int(d) <= 7})
        return days or [1]

    @field_validator("time")
    @classmethod
    def _time(cls, v: str) -> str:
        try:
            h, m = (int(x) for x in str(v).split(":")[:2])
            return f"{min(max(h, 0), 23):02d}:{min(max(m, 0), 59):02d}"
        except (ValueError, TypeError):
            return "02:00"

    @field_validator("tz")
    @classmethod
    def _tz(cls, v: Optional[str]) -> Optional[str]:
        if not v:
            return None
        try:
            ZoneInfo(v)
            return v
        except Exception:  # noqa: BLE001
            return None

    @field_validator("start_date")
    @classmethod
    def _start(cls, v: Optional[str]) -> Optional[str]:
        if not v:
            return None
        try:
            return date.fromisoformat(str(v)[:10]).isoformat()
        except ValueError:
            return None


MAX_POSTS_PER_RUN = 10


def split_legacy_mix(old: Dict[str, Any]) -> Dict[str, int]:
    """A three-group mix (compare / lists / guides) as one share per type, each group's share split
    evenly over its types (the remainder to the first), so the totals stay the same."""
    out: Dict[str, int] = {}
    for group, kinds in LEGACY_GROUPS.items():
        share = max(0, int(old.get(group, 0) or 0))
        each, rest = divmod(share, len(kinds))
        for i, k in enumerate(kinds):
            out[k] = each + (rest if i == 0 else 0)
    return out


class EngineSettings(BaseModel):
    model_config = ConfigDict(extra="ignore")
    enabled: bool = False
    schedule: Schedule = Field(default_factory=Schedule)
    length: Optional[Literal["SHORT", "STANDARD", "LONG"]] = None
    images: ImageOptions = Field(default_factory=ImageOptions)
    mix: Dict[str, int] = Field(default_factory=lambda: dict(DEFAULT_MIX))
    # MIX: follow the shares above; BEST: always the best topic, whatever its type
    mix_mode: Literal["MIX", "BEST"] = "MIX"
    approval: Literal["REVIEW", "AUTO_PUBLISH"] = "REVIEW"
    reviewer_emails: List[str] = Field(default_factory=list, max_length=5)
    # what the posts should be about beyond the courses (as Add context on New post); read once, re-read
    # only when the sources change
    context_sources: List[context_mod.ContextSource] = Field(default_factory=list, max_length=context_mod.MAX_SOURCES)
    context_mode: Literal["WITH_INSTITUTE", "ONLY"] = "WITH_INSTITUTE"
    monthly_credit_limit: Optional[float] = Field(None, ge=0)
    # posts written each time the engine runs, each on its own topic (more would force weak topics and
    # look like mass-produced content to Google)
    posts_per_run: int = Field(1, ge=1, le=MAX_POSTS_PER_RUN)
    author_name: Optional[str] = Field(None, max_length=120)
    # a website engine's competitors (their websites): read every week for the topics they cover and the
    # website does not; empty = the ones the engine found itself
    competitors: List[str] = Field(default_factory=list, max_length=20)
    updated_by: Optional[str] = None

    @model_validator(mode="before")
    @classmethod
    def _legacy(cls, data: Any) -> Any:
        """Settings saved before the schedule existed: frequency + run_hour."""
        if isinstance(data, dict) and "schedule" not in data and ("frequency" in data or "run_hour" in data):
            freq = data.get("frequency") or "DAILY"
            hour = int(data.get("run_hour") or 2)
            sched = {"time": f"{hour:02d}:00"}
            if freq == "THREE_A_WEEK":
                sched.update(repeat="WEEKLY", weekdays=[1, 3, 5])
            elif freq == "WEEKLY":
                sched.update(repeat="WEEKLY", weekdays=[1])
            else:
                sched.update(repeat="DAILY")
            data = {**data, "schedule": sched}
        return data

    @field_validator("mix", mode="before")
    @classmethod
    def _mix(cls, v: Any) -> Dict[str, int]:
        v = dict(v or {})
        if any(k in v for k in LEGACY_GROUPS) and not any(k in v for k in MIX_GROUPS):
            v = split_legacy_mix(v)
        out = {k: max(0, min(100, int(v.get(k, 0) or 0))) for k in MIX_GROUPS}
        return out if sum(out.values()) > 0 else dict(DEFAULT_MIX)

    @field_validator("competitors")
    @classmethod
    def _competitors(cls, v: List[str]) -> List[str]:
        from .competitor_study import MAX_COMPETITORS, host_of
        return list(dict.fromkeys(h for h in (host_of(c) for c in v) if h))[:MAX_COMPETITORS]

    @field_validator("reviewer_emails")
    @classmethod
    def _emails(cls, v: List[str]) -> List[str]:
        return [e.strip() for e in v if "@" in (e or "") and len(e.strip()) <= 254][:5]

    def write_options(self, context_id: Optional[str] = None) -> "writer.WriteOptions":
        return writer.WriteOptions(length=self.length, images=self.images, context_id=context_id)


def settings_of(agent: Dict[str, Any]) -> EngineSettings:
    return EngineSettings.model_validate((agent.get("settings_json") or {}).get("engine") or {})


def state_of(agent: Dict[str, Any]) -> Dict[str, Any]:
    return (agent.get("cursor_json") or {}).get("engine") or {}


def _tz(agent: Dict[str, Any]) -> ZoneInfo:
    name = settings_of(agent).schedule.tz or (agent.get("settings_json") or {}).get("tz") or "Asia/Kolkata"
    try:
        return ZoneInfo(name)
    except Exception:  # noqa: BLE001
        return ZoneInfo("Asia/Kolkata")


def local_now(agent: Dict[str, Any], now: Optional[datetime] = None) -> datetime:
    return (now or datetime.now(timezone.utc)).astimezone(_tz(agent))


def _monday(d: date) -> date:
    return d - timedelta(days=d.weekday())


def runs_on(sched: Schedule, d: date) -> bool:
    """Whether the schedule writes a post on day d (in its own time zone)."""
    start = date.fromisoformat(sched.start_date) if sched.start_date else None
    if start and d < start:
        return False
    anchor = start or d
    weeks = (_monday(d) - _monday(anchor)).days // 7
    if sched.repeat == "DAILY":
        return True
    if sched.repeat == "WEEKLY":
        return d.isoweekday() in sched.weekdays
    if sched.repeat == "BIWEEKLY":
        return d.isoweekday() in sched.weekdays and weeks % 2 == 0
    if sched.repeat == "MONTHLY":
        return d.day == min(sched.day_of_month, calendar.monthrange(d.year, d.month)[1])
    if sched.unit == "DAY":
        return (d - anchor).days % sched.every == 0
    return d.isoweekday() in sched.weekdays and weeks % sched.every == 0


def _at(sched: Schedule) -> time:
    h, m = (int(x) for x in sched.time.split(":"))
    return time(h, m)


def is_due(agent: Dict[str, Any], now: Optional[datetime] = None) -> bool:
    s = settings_of(agent)
    if not s.enabled:
        return False
    t = local_now(agent, now)
    return (runs_on(s.schedule, t.date()) and t.time() >= _at(s.schedule)
            and state_of(agent).get("last_run_day") != t.date().isoformat())


def next_run(agent: Dict[str, Any], now: Optional[datetime] = None) -> Optional[datetime]:
    """When the next post is written (local time): now-ish when one is due, else the next scheduled slot."""
    s = settings_of(agent)
    if not s.enabled:
        return None
    t = local_now(agent, now)
    if is_due(agent, now):
        return t
    for i in range(0, 400):
        d = t.date() + timedelta(days=i)
        if not runs_on(s.schedule, d):
            continue
        at = datetime.combine(d, _at(s.schedule), tzinfo=t.tzinfo)
        if at > t and not (i == 0 and state_of(agent).get("last_run_day") == d.isoformat()):
            return at
    return None


def month_runs(agent: Dict[str, Any], now: Optional[datetime] = None) -> List[Dict[str, Any]]:
    month = local_now(agent, now).strftime("%Y-%m")
    return [r for r in state_of(agent).get("runs") or [] if str(r.get("day") or "").startswith(month)]


def next_group(agent: Dict[str, Any], now: Optional[datetime] = None) -> str:
    """The blog-type group furthest below its share of this month's posts."""
    s = settings_of(agent)
    if s.mix_mode == "BEST":
        return BEST_GROUP
    mix = s.mix
    done = [r for r in month_runs(agent, now) if r.get("status") in ("drafted", "published")]
    total = len(done) + 1

    def kind_of(group: Optional[str]) -> Optional[str]:  # a run from before one share per type
        return LEGACY_GROUPS[group][0] if group in LEGACY_GROUPS else group

    counts = {g: sum(1 for r in done if kind_of(r.get("group")) == g) for g in MIX_GROUPS}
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


def post_body(post: Dict[str, Any], author: Optional[str], destination_id: Optional[str] = None) -> Dict[str, Any]:
    """The admin_core create payload. A website's engine names its website, so the post goes to that
    website only (its feed), never to the institute's own sites or its other websites."""
    return {**_post_body(post, author), "destination_id": destination_id}


def _post_body(post: Dict[str, Any], author: Optional[str]) -> Dict[str, Any]:
    return {"title": post["title"], "slug": post.get("slug"), "excerpt": post.get("excerpt"),
            "cover_image_url": post.get("cover_image_url"),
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
    # several engines (one per website) may tell the same people: say which website it is for
    where = f" ({agent['name']})" if agent.get("destination_id") and agent.get("name") else ""
    title = ("New blog post published" if published else "New blog draft to review") + where + ": " + run["post_title"]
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


_LIVE = {"PUBLISHED": "published", "DRAFT": "drafted", "ARCHIVED": "archived"}


def live_runs(runs: List[Dict[str, Any]], posts: Dict[str, Dict[str, Any]],
              blog_url: Optional[str]) -> List[Dict[str, Any]]:
    """Runs with their post as it is now: post_status published / drafted / archived / deleted (the
    run's own status is what happened when it ran), and the post's address on the website when live."""
    out = []
    for r in runs:
        r = dict(r)
        pid = r.get("post_id")
        if pid:
            p = posts.get(pid)
            r["post_status"] = _LIVE.get((p or {}).get("status") or "", "deleted") if p else "deleted"
            if p and r["post_status"] == "published" and blog_url and p.get("slug"):
                r["post_url"] = f"{blog_url.rstrip('/')}/{p['slug']}/"
        out.append(r)
    return out


def run_why(why: Optional[Dict[str, Any]]) -> Optional[Dict[str, Any]]:
    """What the Blog engine page shows under a run: why the topic won (the same reasons Find topics
    shows), trimmed so 60 kept runs stay small."""
    if not why:
        return None
    return {
        "score": why.get("score"),
        "reasons": list(why.get("reasons") or [])[:6],
        "versus": [{"id": v.get("id"), "title": v.get("title"), "score": v.get("score"), "lost_on": v.get("lost_on")}
                   for v in (why.get("versus") or [])[:3]],
        "competing_with": list(why.get("competing_with") or [])[:5],
        "value": why.get("value"),
        "context": why.get("context"),
        "plan": why.get("plan"),
        "notes": list(why.get("notes") or [])[:4],
    }


PART_CHECKS = (
    ("fit", "Fits what you sell"),
    ("buyer", "Searcher is close to buying"),
    ("value", "Worth to you"),
    ("volume", "How many people search for it"),
    ("winnability", "Chance to rank on Google"),
    ("momentum", "Searches are rising"),
    ("evidence", "Backed by real questions"),
)
SOURCE_LABELS = {
    "autocomplete": "Google search suggestions", "serp": "Google results and People also ask",
    "forums": "Forums and Q&A sites", "news": "News", "competitors": "Competitors' new posts",
    "internal": "Your leads' and calls' questions", "planner_ideas": "Google keyword ideas",
    "local_and_rivals": "Local searches and rivals",
    "site_gap": "Your website's pages with no post yet",
    "search_console": "Searches your site nearly ranks for (Search Console)",
    "competitor_gap": "Topics your competitors cover and you do not",
    "competitor_brand": "Competitors people search for by name (Google Trends)",
}


def _check_result(key: str, topic: Dict[str, Any]) -> Optional[str]:
    """What was found for one check, in words (None when the check had nothing to measure)."""
    m = topic.get("metrics_json") or {}
    if key == "volume":
        src = scoring.demand_source(m)
        if src == "planner":
            return f"{int(m.get('volume_total') or m.get('volume') or 0):,} searches a month (Google Ads)"
        if src == "search_console":
            return (f"Google showed your site {int(m['gsc_impressions']):,} times in 28 days for "
                    f"\u201c{m.get('gsc_query')}\u201d, at position {m.get('gsc_position')} (Search Console)")
        if src == "trends":
            if not m.get("trends_avg"):
                return "Almost no Google searches for this exact phrase (Google Trends)"
            return f"Google Trends {int(m['trends_relative'])}/100 against the other topics in the running"
        return "No search volume data yet"
    if key == "winnability":
        d = m.get("difficulty")
        if d is None:
            return None
        ease = "easy" if d < 35 else "medium" if d < 65 else "hard"
        rank = f"; you already rank #{m['own_rank']}" if m.get("own_rank") else ""
        return f"Difficulty {int(d)}/100 ({ease}){rank}"
    if key == "buyer":
        stage = (topic.get("plan_json") or {}).get("stage")
        return {"BUYING": "Ready to buy", "CONSIDERING": "Comparing options", "LEARNING": "Still learning"}.get(
            stage or "", topic.get("intent", "").title() or None)
    if key == "evidence":
        src = (topic.get("evidence_json") or {}).get("sources") or {}
        n = sum(int(v or 0) for v in src.values())
        return f"Seen {n} time{'s' if n != 1 else ''} in {len(src)} source{'s' if len(src) != 1 else ''}" if n else None
    if key == "value":
        v = (topic.get("score_json") or {}).get("value")
        return "Estimated from your enquiries and prices" if v else None
    if key == "momentum":
        mom = m.get("momentum")
        if mom is None and m.get("trends_trend"):
            change = m.get("trends_change")
            pct = f" ({'+' if (change or 0) >= 0 else ''}{round(100 * float(change or 0))}% in the last 3 months)"
            return f"{m['trends_trend'].capitalize()} on Google Trends{pct if change is not None else ''}"
        return None if mom is None else ("Rising" if float(mom) > 0.55 else "Steady" if float(mom) > 0.4 else "Falling")
    if key == "fit":
        fit = int(topic.get("buyer_fit") or 0)
        return {3: "Directly about what you sell", 2: "Close to what you sell", 1: "Loosely related"}.get(fit, "Weak link")
    return None


def research_trail(res: Dict[str, Any], top: Dict[str, Any], posts_checked: int) -> Dict[str, Any]:
    """What the Blog engine page shows under "How it was chosen": what was researched (each source and
    what it brought), how many topics were in the running, every check the topic was scored on, what
    Google shows for it today, and that existing posts were checked so it is not a repeat."""
    parts = (top.get("score_json") or {}).get("parts") or {}
    m = top.get("metrics_json") or {}
    found = res.get("found") or {}
    return {
        "sources": [{"key": k, "label": SOURCE_LABELS.get(k, k), "count": int(v or 0)}
                    for k, v in found.items() if k != "new"],
        "new_signals": int(found.get("new") or 0),
        "considered": int(res.get("considered") or 0),
        "posts_checked": posts_checked,
        "score": float(top.get("score") or 0),
        "checks": [{"key": k, "label": label, "result": _check_result(k, top),
                    "points": round(float((parts.get(k) or {}).get("points") or 0), 1), "max": scoring.WEIGHTS[k]}
                   for k, label in PART_CHECKS if k in scoring.WEIGHTS],
        "top_results": [{"title": r.get("title"), "domain": r.get("domain") or r.get("host"), "position": r.get("position")}
                        for r in (m.get("top_results") or [])[:5] if isinstance(r, dict)],
        "keyword": top.get("primary_keyword"),
        "questions": list(top.get("questions_json") or [])[:5],
        "target_page": (top.get("plan_json") or {}).get("target_page"),
        "fills_gap": scoring.fills_gap(top),
        "competitors_covering": list(m.get("competitor_hosts") or []),
    }


async def _posts_checked(agent: Dict[str, Any]) -> int:
    """How many existing posts the topic was checked against (its own and the website's)."""
    from . import site_learn, site_posts

    known = site_learn.learned_posts(agent)

    def own():
        with btdb.session() as db:
            return len(store.institute_posts(db, agent["institute_id"], limit=300,
                                             destination_id=agent.get("destination_id")))
    try:
        mine = await asyncio.to_thread(own)
        on_site = known or await site_posts.existing_site_posts(agent["institute_id"],
                                                                destination_id=agent.get("destination_id"))
        return mine + len(on_site)
    except Exception:  # noqa: BLE001 - only a number on the page
        return 0


async def _one_post(agent: Dict[str, Any], s: EngineSettings, job: Dict[str, Any], step, *, by: Optional[str],
                    exclude: List[str], brief_ctx: Optional[Dict[str, Any]], ctx_id: Optional[str],
                    extra_cost: Optional[RunCost] = None, n: int = 1, total: int = 1) -> Dict[str, Any]:
    """Find a topic (not one in exclude), write the post, save it, publish it with auto-publish. Each post
    is its own run on the page and its own AI-credit charge."""
    now = datetime.now(timezone.utc)
    group = next_group(agent)
    run: Dict[str, Any] = {"id": str(uuid.uuid4()), "day": local_now(agent, now).date().isoformat(), "at": now.isoformat(),
                           "by": by or "schedule", "group": group, "status": "failed", "credits": 0}
    if total > 1:
        run.update(post_no=n, posts=total)
    if ctx_id:
        run["context_id"] = ctx_id
    cost = extra_cost or RunCost()
    try:
        limit = s.monthly_credit_limit
        if limit is not None and credits_this_month(agent) >= limit:
            run.update(status="skipped", reason="This month's AI credit limit for the blog engine is used up.")
            return run
        est = await asyncio.to_thread(writer.estimate, s.write_options())
        need = float(await asyncio.to_thread(finder.estimate_credits, finder.EST_USD)) + est["total_credits"]
        if float(await asyncio.to_thread(finder.balance, agent["institute_id"])) < need:
            run.update(status="skipped", reason="Not enough AI credits.")
            return run
        res = await finder.research(agent, exclude, step, cost=cost, prefer=MIX_GROUPS.get(group), context=brief_ctx,
                                    mode=s.context_mode, context_id=ctx_id)
        top = res["top"]
        if not top:
            run.update(status="skipped", reason="No new topic was found today.")
            return run
        exclude.append(top["id"])
        run.update(topic_id=top["id"], topic_title=top["title"], topic_keyword=top.get("primary_keyword"),
                   why=run_why(res.get("why")), research=research_trail(res, top, await _posts_checked(agent)))
        fresh = await asyncio.to_thread(_db, store.get_agent_by_id, agent["id"]) or agent
        await step("write")
        post = await writer.write(fresh, top, cost=cost, step=step, econ=res["econ"],
                                  options=s.write_options(ctx_id), user_id=s.updated_by)
        await step("save")
        saved = await _admin_core("POST", "/post", body=post_body(post, s.author_name, agent.get("destination_id")),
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
        logger.exception("blog engine: post failed for %s", agent["id"])
        run.update(status="failed", reason=f"{type(exc).__name__}: something went wrong; it tries again next time.")
        return run
    finally:
        run["credits"] = await asyncio.to_thread(finder.charge, agent["institute_id"], by or s.updated_by, run["id"],
                                                 cost, kind="engine", description="Blog engine: a post")
        await asyncio.to_thread(_db, store.add_engine_run, agent["id"], run)


async def run_once(agent: Dict[str, Any], *, by: Optional[str] = None) -> Optional[Dict[str, Any]]:
    """One engine run: posts_per_run posts, each on its own topic (never the same one twice in a run).
    None when another run is going. Returns the last recorded post run."""
    s = settings_of(agent)
    now = datetime.now(timezone.utc)
    total = s.posts_per_run
    job = {"id": str(uuid.uuid4()), "status": "running", "step": "find", "started_at": now.isoformat(), "by": by,
           "post": 1, "posts": total}
    if await asyncio.to_thread(_db, store.claim_job, agent["id"], "engine_run", job) is not None:
        return None

    async def step(name: str) -> None:
        await asyncio.to_thread(_db, store.set_job, agent["id"], "engine_run", job["id"], {"step": name})

    last: Optional[Dict[str, Any]] = None
    try:
        if agent.get("destination_id") and site_learn.stale(agent):
            await step("learn")  # what the website published, sells and how it writes (weekly)
            await site_learn.learn_for(agent)
        brief_ctx, ctx_id, ctx_cost = None, None, RunCost()
        if s.context_sources:
            await step("context")
            got = await engine_context(agent, s, ctx_cost)
            if got is None:
                last = {"id": str(uuid.uuid4()), "day": local_now(agent, now).date().isoformat(), "at": now.isoformat(),
                        "by": by or "schedule", "group": next_group(agent), "status": "skipped", "credits": 0,
                        "reason": "The engine's context could not be read; check its sources."}
                last["credits"] = await asyncio.to_thread(finder.charge, agent["institute_id"], by or s.updated_by,
                                                          last["id"], ctx_cost, kind="engine",
                                                          description="Blog engine: reading its context")
                await asyncio.to_thread(_db, store.add_engine_run, agent["id"], last)
                return last
            brief_ctx, ctx_id = got
        used: List[str] = []
        for n in range(1, total + 1):
            if n > 1:
                await asyncio.to_thread(_db, store.set_job, agent["id"], "engine_run", job["id"],
                                        {"post": n, "step": "find"})
                agent = await asyncio.to_thread(_db, store.get_agent_by_id, agent["id"]) or agent
            last = await _one_post(agent, s, job, step, by=by, exclude=used, brief_ctx=brief_ctx, ctx_id=ctx_id,
                                   extra_cost=ctx_cost if n == 1 else None, n=n, total=total)
            if last["status"] in ("skipped", "failed"):
                break  # out of credits, no topic left or an error: the next posts would fail the same way
        return last
    finally:
        await asyncio.to_thread(_db, store.set_job, agent["id"], "engine_run", job["id"],
                                {"status": "done", "finished_at": datetime.now(timezone.utc).isoformat(),
                                 "run_status": (last or {}).get("status")})


async def engine_context(agent: Dict[str, Any], s: EngineSettings,
                         cost: RunCost) -> Optional[tuple]:
    """(brief, id) of the engine's context: the one read before while its sources are the same, else read
    now (charged to this run). None when none of the sources can be read."""
    h = context_mod.sources_hash(s.context_sources)
    st = state_of(agent)
    if st.get("context_hash") == h and st.get("context_id"):
        brief = context_mod.load(agent, st["context_id"])
        if brief:
            return brief, st["context_id"]
    ctx = llm.CallContext(institute_id=agent["institute_id"], agent_id=agent["id"],
                          day=datetime.now(timezone.utc).date(), run=cost)
    try:
        got = await context_mod.read_all(s.context_sources, cost=cost, ctx=ctx)
    except (ValueError, llm.LLMUnavailable, llm.InvalidOutput) as exc:
        logger.warning("blog engine: context for %s not read: %s", agent["id"], exc)
        return None
    cid = f"engine-{uuid.uuid4()}"
    now = datetime.now(timezone.utc).isoformat()
    await asyncio.to_thread(_db, store.keep_context, agent["id"],
                            {"id": cid, "at": now, "brief": got["brief"], "sources": got["sources"]})
    await asyncio.to_thread(_db, store.set_engine_state, agent["id"], {
        "context_id": cid, "context_hash": h, "context_at": now, "context_summary": got["brief"]["summary"],
        "context_sources": got["sources"]})
    return got["brief"], cid


def context_view(agent: Dict[str, Any]) -> Dict[str, Any]:
    """For the Blog engine page: what the engine last read, and whether the saved sources changed since."""
    s, st = settings_of(agent), state_of(agent)
    if not s.context_sources:
        return {"set": False}
    fresh = st.get("context_hash") == context_mod.sources_hash(s.context_sources)
    est = context_mod.estimate(context_mod.ContextIn(sources=s.context_sources))
    return {"set": True, "read": fresh and bool(st.get("context_id")), "read_at": st.get("context_at") if fresh else None,
            "summary": st.get("context_summary") if fresh else None,
            "sources": st.get("context_sources") if fresh else None,
            "read_credits": est["total_credits"]}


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
