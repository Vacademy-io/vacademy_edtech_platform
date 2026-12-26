"""Find topics: one research run when someone presses the button on Blog -> New post.

Nothing runs in the background. A run:
  1. brief    the niche brief (built by AI the first time, then reused for 30 days)
  2. plan     the growth plan from the institute's business numbers (strategy.py): which courses earn
              and convert, which buyers, which searches bring buyers; the AI part is rebuilt weekly
  2. collect  Google suggestions, People also ask, forums, news, competitors' new posts, the leads'
              questions and Keyword Planner ideas, plus local searches and the rivals around the
              institute (Google Maps) and what people search about them, all at once, on search terms
              rotated each run so "Find another" digs somewhere new
  3. group    the AI groups what was found into topics (merging into the ones found before)
  4. measure  search volume and the top 10 for the best few candidates
  5. rank     score, pick ONE new-post topic, and say why it beats the runners-up

The job's state lives in blog_topic_agent.cursor_json.find, so whichever replica answers the poll sees
it. One run at a time per institute. The run's cost (searches + AI) is charged to the institute's AI
credits as one row once it succeeds.
"""
from __future__ import annotations

import asyncio
import logging
import uuid
from datetime import datetime, timedelta, timezone
from decimal import Decimal
from typing import Any, Dict, List, Optional, Sequence

from . import brief as brief_mod
from . import (clustering, collectors, competitor_study, llm, providers, scoring, search_console, site_learn, store,
               strategy, trends)
from . import db as btdb
from .cost import RunCost
from .providers import Counter

logger = logging.getLogger(__name__)

STEPS = ("brief", "plan", "collect", "group", "measure", "rank")
AC_SEEDS, AC_MODIFIERS = 3, ("", "best", "vs", "how to", "fees")
SERP_SEEDS, FORUM_SEEDS, NEWS_SEEDS = 3, 2, 2
COMPETITOR_TIMEOUT_S = 25
GROUP_BATCHES = 2
MEASURE_TOP = 6
METRICS_FRESH_DAYS = 14
EST_USD = 0.06  # the affordability check before a run: ~25 searches + 2 AI calls, rounded up
USE_CASE = "blog_topics"

_TASKS: set = set()  # keeps the running tasks referenced


def _db(fn, *a, **kw):
    with btdb.session() as db:
        return fn(db, *a, **kw)


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


# ----------------------------------------------------------------------
# credits
# ----------------------------------------------------------------------
def estimate_credits(usd: float = EST_USD) -> Decimal:
    from ..credit_service import CreditService
    with btdb.session() as db:
        return CreditService(db).usd_to_credits(usd)


def balance(institute_id: str) -> Decimal:
    from ..credit_service import CreditService
    with btdb.session() as db:
        return CreditService(db).ensure_credits_exist(institute_id).current_balance


def charge(institute_id: str, user_id: Optional[str], job_id: str, run: RunCost, *,
           kind: str = "find", description: str = "Blog topics: find a topic") -> float:
    """The run's cost as one AI-credit charge (use case blog_topics). Best-effort: the topic is already
    found, so a billing failure is logged, never raised. Returns the credits charged."""
    spent = run.summary()
    if spent["usd"] <= 0 and spent["extra_credits"] <= 0:
        return 0.0
    try:
        from ...models.ai_token_usage import RequestType
        from ..ai_billing import provider_for_model
        from ..credit_service import CreditService
        from ..token_usage_service import TokenUsageService

        with btdb.session() as db:
            credits = CreditService(db).usd_to_credits(spent["usd"]) + Decimal(str(spent["extra_credits"]))
            if credits <= 0:
                return 0.0
            model = spent["model"] or "blog-topics"
            TokenUsageService(db).record_usage_and_deduct_credits(
                api_provider=provider_for_model(model), request_type=RequestType.AGENT,
                prompt_tokens=spent["prompt_tokens"], completion_tokens=spent["completion_tokens"],
                total_tokens=spent["prompt_tokens"] + spent["completion_tokens"],
                institute_id=institute_id, user_id=user_id, model=model, request_id=job_id,
                total_price=spent["usd"], precomputed_credits=credits,
                idempotency_key=f"blog-topics:{kind}:{job_id}", allow_negative=True,
                description=description, use_case=USE_CASE,
                metadata={"feature": "blog_topics", "job_id": job_id, **spent},
            )
            return float(credits)
    except Exception:  # noqa: BLE001
        logger.exception("blog topics: could not charge find %s to %s", job_id, institute_id)
        return 0.0


# ----------------------------------------------------------------------
# the run
# ----------------------------------------------------------------------
def _fresh(t: Dict[str, Any]) -> bool:
    at = t.get("metrics_at")
    if not at:
        return False
    try:
        when = datetime.fromisoformat(str(at))
    except ValueError:
        return False
    if when.tzinfo is None:
        when = when.replace(tzinfo=timezone.utc)
    return (datetime.now(timezone.utc) - when).days < METRICS_FRESH_DAYS


def candidates(agent_id: str, exclude: Sequence[str], brief: Optional[Dict[str, Any]] = None,
               rivals: Optional[List[Dict[str, Any]]] = None,
               econ: Optional[Dict[str, Dict[str, Any]]] = None) -> List[Dict[str, Any]]:
    """Open new-post topics not yet shown in this sitting, best first by their current score."""
    skip = set(exclude or ())
    with btdb.session() as db:
        rows = store.list_topics(db, agent_id, statuses=["SUGGESTED", "ACCEPTED"], kind="NEW", limit=300, offset=0)
    out = [t for t in rows if t["id"] not in skip]
    for t in out:
        if not (t.get("score_json") or {}).get("parts"):
            s = scoring.score(t, brief, rivals, econ)
            t["score"], t["score_json"] = s["score"], {"parts": s["parts"], "notes": s["notes"], "value": s["value"]}
    return sorted(out, key=lambda t: -float(t.get("score") or 0))


async def _collect(agent: Dict[str, Any], brief: Dict[str, Any], cursor: Dict[str, Any],
                   counter: Counter, *, only_context: bool = False) -> Dict[str, Any]:
    async def guarded(name: str, coro):
        try:
            return name, await coro
        except Exception as exc:  # noqa: BLE001 - one source never stops the others
            logger.warning("blog topics: %s failed for %s: %s", name, agent["id"], exc)
            return name, ([], f"{type(exc).__name__}")

    async def competitors_capped():
        try:
            return await asyncio.wait_for(collectors.competitors(agent, brief, cursor), COMPETITOR_TIMEOUT_S)
        except asyncio.TimeoutError:
            return [], "timed out"

    jobs = [
        guarded("autocomplete", collectors.autocomplete(brief, cursor, counter, n=AC_SEEDS, modifiers=AC_MODIFIERS)),
        guarded("serp", collectors.serp(brief, cursor, counter, n=SERP_SEEDS)),
        guarded("forums", collectors.forums(brief, cursor, counter, n=FORUM_SEEDS)),
        guarded("news", collectors.news(brief, cursor, counter, n=NEWS_SEEDS)),
    ]
    if not only_context:  # around a context only, the institute's own sources would pull topics away from it
        jobs += [
            guarded("competitors", competitors_capped()),
            guarded("planner_ideas", collectors.planner_ideas(brief, counter)),
        ]
        # The institute's leads, calls, city and local rivals: not a website engine's market.
        if not agent.get("destination_id"):
            jobs += [
                guarded("internal", collectors.internal(agent, cursor)),
                guarded("local_and_rivals", collectors.local_and_rivals(brief, cursor, counter)),
            ]
    results = await asyncio.gather(*jobs)
    signals: List[Dict[str, Any]] = []
    found: Dict[str, int] = {}
    for name, (sig, _note) in results:
        signals += sig
        found[name] = len(sig)

    def save():
        with btdb.session() as db:
            new = store.add_signals(db, agent["id"], signals) if signals else 0
            store.set_cursor(db, agent["id"], cursor)
            return new
    found["new"] = await asyncio.to_thread(save)
    return found


def _pick(pool: List[Dict[str, Any]], prefer: Optional[Sequence[str]]) -> List[Dict[str, Any]]:
    """The pool with the best topic of a preferred blog type first (the blog engine's topic mix); the
    overall best when no topic of those types is open."""
    if prefer:
        for i, t in enumerate(pool):
            if t.get("format") in prefer:
                return [t] + pool[:i] + pool[i + 1:]
    return pool


def context_signals(ctx: Dict[str, Any]) -> List[Dict[str, Any]]:
    """The context's questions and subjects as signals (source context), so grouping starts from them."""
    out = [{"source": "context", "text": q, "meta": {"context": True}} for q in ctx.get("questions") or []]
    out += [{"source": "context", "text": s, "meta": {"context": True}} for s in ctx.get("subjects") or []]
    return [s for s in out if 3 <= len(s["text"]) <= 500]


def context_brief(brief: Dict[str, Any], ctx: Dict[str, Any], only: bool) -> Dict[str, Any]:
    """The brief for this run: the context's search terms first (only them when ONLY)."""
    terms = list(ctx.get("search_terms") or []) or [s.lower() for s in ctx.get("subjects") or []][:6]
    seeds = terms if only else list(dict.fromkeys(terms + list(brief.get("seeds") or [])))
    return {**brief, "seeds": seeds or list(brief.get("seeds") or [])}


def about_context(pool: List[Dict[str, Any]], started: datetime, context_id: Optional[str],
                  context_at: Optional[str]) -> List[Dict[str, Any]]:
    """The topics of a Find around a context only: tagged with that context or touched by this run. A
    repeat Find the same day usually brings no new signal (search results are cached for the day), so
    the run alone touches nothing; the tag keeps its earlier topics. Topics grouped before tags existed
    fall back to those seen since the context was added."""
    mine = [t for t in pool if (context_id and (t.get("plan_json") or {}).get("context_id") == context_id)
            or _since(t, started)]
    if mine or not context_at:
        return mine
    try:
        added = datetime.fromisoformat(str(context_at))
    except ValueError:
        return mine
    if added.tzinfo is None:
        added = added.replace(tzinfo=timezone.utc)
    return [t for t in pool if _since(t, added)]


TRENDS_TOP = 5  # candidates compared on Google Trends per pick (Trends answers 429 when asked too often)


def related(keyword: str, suggestion: str) -> bool:
    """A Google suggestion about the same thing: it has at least half of the keyword's words (Google also
    suggests unrelated searches that only share "price" or "test")."""
    want = site_learn._tokens(keyword)
    return bool(want) and len(want & site_learn._tokens(suggestion)) / len(want) >= 0.5


async def demand(agent: Dict[str, Any], pool: List[Dict[str, Any]], brief: Dict[str, Any]) -> None:
    """Real demand for the best candidates, saved on each: the website's own Google searches (Search Console:
    impressions and position for the matching search) and Google Trends (interest relative to each other and
    whether it is rising). Missing data stays missing: never estimated."""
    saves: Dict[str, Dict[str, Any]] = {}
    if search_console.data(agent).get("ok"):
        for t in pool[:MEASURE_TOP]:
            q = search_console.lookup(agent, t["primary_keyword"])
            if q:
                saves.setdefault(t["id"], {}).update(gsc_impressions=q["impressions"], gsc_clicks=q["clicks"],
                                                     gsc_position=q["position"], gsc_query=q["query"])
    if competitor_study.data(agent):
        for t in pool[:MEASURE_TOP]:
            hosts = competitor_study.covering(agent, t["primary_keyword"], t.get("title") or "")
            if hosts:
                saves.setdefault(t["id"], {}).update(competitor_hosts=hosts)
    top = pool[:TRENDS_TOP]
    # what people type into Google around each top topic's keyword (free; shown as its evidence)
    gl, hl = (brief.get("country") or "in"), ((brief.get("languages") or ["en"])[0])
    for t in top:
        kw = t["primary_keyword"].strip()
        try:
            said = await providers.suggest().suggest(kw, gl=gl, hl=hl)
        except Exception:  # noqa: BLE001 - suggestions only explain a topic
            said = []
        said = [x for x in dict.fromkeys(" ".join(str(x).split()) for x in said)
                if x and x.lower() != kw.lower() and related(kw, x)]
        if said:
            saves.setdefault(t["id"], {}).update(suggestions=said[:6])
    got = await trends.interest([t["primary_keyword"] for t in top], geo=(brief.get("country") or "in"))
    for t in top:
        tr = got.get(t["primary_keyword"].strip())
        if tr:
            saves.setdefault(t["id"], {}).update(trends_avg=tr["avg"], trends_relative=tr["relative"],
                                                 trends_trend=tr["trend"], trends_change=tr["change"],
                                                 trends_compared=len(got))
    if not saves:
        return
    for t in pool:
        if t["id"] in saves:
            t["metrics_json"] = {**(t.get("metrics_json") or {}), **saves[t["id"]]}

    def save():
        with btdb.session() as db:
            for tid, m in saves.items():
                store.set_metrics(db, tid, m)
    await asyncio.to_thread(save)


def _since(t: Dict[str, Any], start: datetime) -> bool:
    try:
        seen = datetime.fromisoformat(str(t.get("last_seen_at")))
    except ValueError:
        return False
    if seen.tzinfo is None:
        seen = seen.replace(tzinfo=timezone.utc)
    return seen >= start


async def research(agent: Dict[str, Any], exclude: Sequence[str], step, *, cost: RunCost,
                   prefer: Optional[Sequence[str]] = None, context: Optional[Dict[str, Any]] = None,
                   mode: str = "WITH_INSTITUTE", context_id: Optional[str] = None,
                   context_at: Optional[str] = None) -> Dict[str, Any]:
    """The research of one Find, without its job: {"top", "why", "brief", "econ", "rivals", "found"} (top
    None when nothing new). `step(name)` is awaited at each stage. Used by Find and by the blog engine."""
    agent_id, institute_id = agent["id"], agent["institute_id"]
    day = datetime.now(timezone.utc).date()
    ctx = llm.CallContext(institute_id=institute_id, agent_id=agent_id, day=day, run=cost)
    counter = Counter(agent_id, day, run=cost)

    await step("brief")
    brief = await brief_mod.ensure_brief(agent, ctx=ctx)
    cursor = dict(agent.get("cursor_json") or {})

    await step("plan")
    biz = await strategy.ensure(agent, brief, cursor.get("rivals") or [], ctx=ctx)
    econ = biz["economics"]

    only = bool(context) and mode == "ONLY"
    run_brief = brief
    started = datetime.now(timezone.utc) - timedelta(seconds=30)
    if context:
        run_brief = context_brief(brief, context, only)
        for k in ("ac_seed", "serp_seed", "forum_seed", "news_seed"):
            cursor[k] = 0  # start at the context's own terms
        sig = context_signals(context)
        if sig:
            await asyncio.to_thread(_db, store.add_signals, agent_id, sig)

    gaps = site_learn.gap_signals(agent)  # a website engine: its pages with no post yet
    gsc = search_console.signals(agent, [agent.get("name") or ""])  # searches it nearly ranks for
    rivals_say = competitor_study.signals(agent)  # what competitors cover and the website does not
    if gaps or gsc or rivals_say:
        await asyncio.to_thread(_db, store.add_signals, agent_id, gaps + gsc + rivals_say)

    await step("collect")
    found = await _collect(agent, run_brief, cursor, counter, only_context=only)
    if gaps:
        found["site_gap"] = len(gaps)
    if gsc:
        found["search_console"] = len(gsc)
    for src in ("competitor_gap", "competitor_brand"):
        n = sum(1 for s in rivals_say if s["source"] == src)
        if n:
            found[src] = n
    rivals = cursor.get("rivals") or []

    await step("group")
    try:
        await clustering.run(agent, run_brief, ctx=ctx, max_batches=GROUP_BATCHES, rivals=rivals,
                             plan=biz["plan"], courses=econ, context=context, context_only=only,
                             context_id=context_id)
    except (llm.LLMUnavailable, llm.InvalidOutput) as exc:
        logger.warning("blog topics: grouping failed for %s: %s", agent_id, exc)

    await step("measure")
    pool = await asyncio.to_thread(candidates, agent_id, exclude, brief, rivals, econ)
    stale = [t for t in pool[:MEASURE_TOP] if not _fresh(t)]
    await scoring.enrich_topics(stale, brief, counter)
    await demand(agent, pool, brief)

    await step("rank")
    await asyncio.to_thread(scoring.rescore_all, agent_id, brief, rivals, econ)
    pool = await asyncio.to_thread(candidates, agent_id, exclude, brief, rivals, econ)
    if only:  # around the context only: its own topics (tagged), or what this run found
        pool = about_context(pool, started, context_id, context_at)
    pool = _pick(pool, prefer)
    # considered = the open topics in the running for this pick (after the ones already shown or used)
    out = {"top": None, "why": None, "brief": brief, "econ": econ, "rivals": rivals, "found": found,
           "considered": len(pool), "pool": pool[:40]}
    if pool:
        out["top"] = pool[0]
        out["why"] = scoring.explain(pool[0], pool[1:4], brief, rivals)
        if context:
            out["why"]["context"] = context.get("summary")
    return out


async def run(agent: Dict[str, Any], job_id: str, user_id: Optional[str], exclude: Sequence[str],
              context_id: Optional[str] = None, mode: str = "WITH_INSTITUTE") -> None:
    """One Find run; writes its progress and result to the job."""
    agent_id, institute_id = agent["id"], agent["institute_id"]
    cost = RunCost()

    async def step(name: str) -> None:
        await asyncio.to_thread(_db, store.set_find, agent_id, job_id, {"step": name})

    try:
        from .context import added_at, load
        res = await research(agent, exclude, step, cost=cost, context=load(agent, context_id), mode=mode,
                             context_id=context_id, context_at=added_at(agent, context_id))
        credits = await asyncio.to_thread(charge, institute_id, user_id, job_id, cost)
        top = res["top"]
        await asyncio.to_thread(_db, store.set_find, agent_id, job_id, {
            "status": "done", "topic_id": top["id"] if top else None, "why": res["why"], "found": res["found"],
            "finished_at": _now(), "credits": credits})
    except Exception as exc:  # noqa: BLE001
        logger.exception("blog topics: find %s failed for %s", job_id, agent_id)
        msg = ("The AI could not read your courses right now." if isinstance(exc, (llm.LLMUnavailable, llm.InvalidOutput))
               else "Something went wrong while finding topics.")
        await asyncio.to_thread(_db, store.set_find, agent_id, job_id, {
            "status": "failed", "error": msg, "finished_at": _now()})


async def start(agent: Dict[str, Any], user_id: Optional[str], exclude: Sequence[str],
                context_id: Optional[str] = None, mode: str = "WITH_INSTITUTE") -> Dict[str, Any]:
    """Claims the institute's Find slot and starts the run in this process. Returns the job (the one
    already running when the slot was taken)."""
    job = {"id": str(uuid.uuid4()), "status": "running", "step": "brief", "started_at": _now(), "by": user_id,
           "exclude": list(exclude or [])[:200]}
    running = await asyncio.to_thread(_db, store.claim_find, agent["id"], job)
    if running is not None:
        return running
    task = asyncio.get_running_loop().create_task(run(agent, job["id"], user_id, job["exclude"], context_id, mode),
                                                name=f"blog-topics-find-{job['id']}")
    _TASKS.add(task)
    task.add_done_callback(_TASKS.discard)
    return job


def view(agent_id: str, job: Dict[str, Any], institute_id: str) -> Dict[str, Any]:
    """What the dialog shows: progress, or the topic and why."""
    out = {"id": job.get("id"), "status": job.get("status"), "step": job.get("step"), "steps": list(STEPS),
           "started_at": job.get("started_at"), "error": job.get("error"), "credits": job.get("credits"),
           # How many topics were already shown in this sitting: an empty result with none shown is
           # "nothing found", not "everything was shown".
           "shown": len(job.get("exclude") or [])}
    if job.get("status") == "running":
        try:
            started = datetime.fromisoformat(str(job.get("started_at")))
            if (datetime.now(timezone.utc) - started).total_seconds() > store.FIND_STALE_S:
                out.update(status="failed", error="Finding topics took too long. Please try again.")
        except ValueError:
            pass
    if job.get("status") == "done":
        out["topic"] = None
        if job.get("topic_id"):
            with btdb.session() as db:
                out["topic"] = store.get_topic(db, job["topic_id"], institute_id)
        out["why"] = job.get("why")
    return out
