"""The researcher's background loop (one per ai_service replica, started from the app lifespan).

Every TICK_S it leases due ACTIVE agents of allow-listed institutes one at a time (tick_owner /
tick_until, SKIP LOCKED, like the Lead Agent) and for each runs what is due:

  daily  (first tick after settings.sweep_hour in the agent's time zone)
         brief check, autocomplete, SERP questions, forums, competitors, internal questions
  news   every 6 hours
  weekly AI answers, Keyword Planner ideas
  always cluster new signals, enrich the topics due, expire stale ones, rescore

It idles (touching only the settings cache) while blog_topics.enabled is off or nobody is allowed.
The monthly USD cap stops paid work for the rest of the month; free sources still run.
"""
from __future__ import annotations

import asyncio
import logging
import socket
import time
import uuid
from datetime import date, datetime, timedelta, timezone
from typing import Any, Dict, List, Optional
from zoneinfo import ZoneInfo

from . import brief as brief_mod
from . import clustering, collectors, flags, llm, scoring, store
from . import db as btdb
from .providers import Counter

logger = logging.getLogger(__name__)

TICK_S = 300
DISABLED_SLEEP_S = 60
NEWS_EVERY = timedelta(hours=6)
WEEKLY_EVERY = timedelta(days=7)
RETENTION_EVERY_S = 24 * 3600
MAX_AGENTS_PER_TICK = 20
SWEEPS = ("daily", "news", "weekly")
TICK_OWNER = f"bt:{socket.gethostname()[:40]}:{uuid.uuid4().hex[:8]}"

_TASK: Optional[asyncio.Task] = None
_last_retention = 0.0


class LeaseLost(Exception):
    pass


def _institutes() -> Optional[List[str]]:
    allowed = flags.allowed_institutes()
    return None if allowed == flags.ALL_INSTITUTES else sorted(allowed)


def active() -> bool:
    if not flags.platform_enabled():
        return False
    ids = _institutes()
    return ids is None or bool(ids)


def _tz(agent: Dict[str, Any]) -> ZoneInfo:
    try:
        return ZoneInfo((agent.get("settings_json") or {}).get("tz") or "Asia/Kolkata")
    except Exception:  # noqa: BLE001
        return ZoneInfo("Asia/Kolkata")


def local_now(agent: Dict[str, Any]) -> datetime:
    return datetime.now(timezone.utc).astimezone(_tz(agent))


def _ts(v: Any) -> Optional[datetime]:
    if not v:
        return None
    try:
        return datetime.fromisoformat(str(v))
    except ValueError:
        return None


def due_sweeps(agent: Dict[str, Any], cursor: Dict[str, Any], now: Optional[datetime] = None) -> List[str]:
    """Which sweeps run now: forced ones, the daily after sweep_hour once per local day, news every
    6 h, weekly every 7 days (both only once the first daily sweep has run)."""
    now = now or local_now(agent)
    force = set(cursor.get("force") or [])
    out = []
    hour = int((agent.get("settings_json") or {}).get("sweep_hour", 1))
    if "daily" in force or (cursor.get("daily_day") != now.date().isoformat() and now.hour >= hour):
        out.append("daily")
    started = bool(cursor.get("daily_day")) or "daily" in out
    last_news = _ts(cursor.get("news_at"))
    if "news" in force or (started and (last_news is None or now - last_news >= NEWS_EVERY)):
        out.append("news")
    last_week = _ts(cursor.get("weekly_at"))
    if "weekly" in force or (started and (last_week is None or now - last_week >= WEEKLY_EVERY)):
        out.append("weekly")
    return out


def month_start(day: date) -> date:
    return day.replace(day=1)


def _db(fn, *a, **kw):
    with btdb.session() as db:
        return fn(db, *a, **kw)


async def _keep(agent_id: str) -> None:
    if not await asyncio.to_thread(_db, store.renew_tick, agent_id, TICK_OWNER):
        raise LeaseLost(agent_id)


async def _save_signals(agent: Dict[str, Any], day: date, signals: List[Dict[str, Any]]) -> int:
    if not signals:
        return 0

    def save():
        with btdb.session() as db:
            new = store.add_signals(db, agent["id"], signals)
            store.bump_day(db, agent["id"], day, signals=new)
            return new
    return await asyncio.to_thread(save)


async def tick_agent(agent: Dict[str, Any]) -> Dict[str, Any]:
    now = local_now(agent)
    day = now.date()
    summary: Dict[str, Any] = {"agent_id": agent["id"], "signals": {}}
    problems: List[str] = []
    ctx = llm.CallContext(institute_id=agent["institute_id"], agent_id=agent["id"], day=day)
    counter = Counter(agent["id"], day)
    cursor: Dict[str, Any] = dict(agent.get("cursor_json") or {})

    spent = await asyncio.to_thread(_db, store.month_cost, agent["id"], month_start(day))
    cap = float(agent.get("monthly_usd_cap") or 0)
    over_cap = spent >= cap
    if over_cap:
        problems.append(f"Monthly budget reached (${spent:.2f} of ${cap:.2f}); paid sources and AI paused.")

    try:
        brief = agent.get("brief_json") if over_cap else await brief_mod.ensure_brief(
            agent, ctx=ctx, force="brief" in (cursor.get("force") or []))
    except (llm.LLMUnavailable, llm.InvalidOutput) as exc:
        brief = agent.get("brief_json")
        problems.append(f"Brief: {exc}")
    if not brief:
        await asyncio.to_thread(_db, store.set_error, agent["id"], "; ".join(problems) or "No niche brief yet")
        return summary

    sweeps = due_sweeps(agent, cursor, now)
    summary["sweeps"] = sweeps

    async def collect(name: str, coro) -> None:
        try:
            signals, note = await coro
        except Exception as exc:  # noqa: BLE001 - one source never stops the others
            logger.exception("blog topics: collector %s failed for %s", name, agent["id"])
            signals, note = [], f"{type(exc).__name__}: {str(exc)[:150]}"
        if note:
            problems.append(f"{name}: {note}")
        summary["signals"][name] = await _save_signals(agent, day, signals)
        await asyncio.to_thread(_db, store.set_cursor, agent["id"], cursor)
        await _keep(agent["id"])

    if "daily" in sweeps:
        if not over_cap:
            await collect("serp", collectors.serp(brief, cursor, counter))
            await collect("forums", collectors.forums(brief, cursor, counter))
        await collect("autocomplete", collectors.autocomplete(brief, cursor, counter))
        await collect("competitors", collectors.competitors(agent, brief, cursor))
        await collect("internal", collectors.internal(agent, cursor))
        cursor["daily_day"] = day.isoformat()
    if "news" in sweeps and not over_cap:
        await collect("news", collectors.news(brief, cursor, counter))
        cursor["news_at"] = now.isoformat()
    if "weekly" in sweeps and not over_cap:
        await collect("ai_answers", collectors.ai_answers(agent, brief, counter))
        await collect("planner_ideas", collectors.planner_ideas(brief, counter))
        cursor["weekly_at"] = now.isoformat()
    cursor.pop("force", None)
    await asyncio.to_thread(_db, store.set_cursor, agent["id"], cursor)

    if not over_cap:
        try:
            summary["clustering"] = await clustering.run(agent, brief, ctx=ctx)
        except (llm.LLMUnavailable, llm.InvalidOutput) as exc:
            problems.append(f"Grouping into topics: {exc}")
        await _keep(agent["id"])
        enrich = await scoring.enrich(agent, brief, counter)
        summary["enriched"] = enrich["enriched"]
        if enrich.get("planner"):
            problems.append("Search volume (Keyword Planner): " + enrich["planner"])
    summary["expired"] = await asyncio.to_thread(_db, store.expire_topics, agent["id"])
    summary["scored"] = await asyncio.to_thread(scoring.rescore_all, agent["id"])
    await asyncio.to_thread(_db, store.set_error, agent["id"], "; ".join(problems)[:2000] or None)
    return summary


def _retention() -> None:
    with btdb.session() as db:
        cache = store.delete_old_cache(db)
        signals = store.delete_old_signals(db)
    logger.info("blog topics retention: %d cached replies, %d old signals deleted", cache, signals)


async def run_once(only_agent: Optional[str] = None) -> List[Dict[str, Any]]:
    """One pass over the due agents (or one agent). Returns the tick summaries."""
    global _last_retention
    out = []
    ids = _institutes()
    for _ in range(1 if only_agent else MAX_AGENTS_PER_TICK):
        agent = await asyncio.to_thread(_db, store.claim_next_agent, institutes=ids, owner=TICK_OWNER,
                                        min_interval_s=TICK_S - 30, only_agent=only_agent)
        if agent is None:
            break
        try:
            out.append(await tick_agent(agent))
        except LeaseLost:
            logger.warning("blog topics: lost the lease on agent %s", agent["id"])
        except Exception as exc:  # noqa: BLE001
            logger.exception("blog topics: tick failed for agent %s", agent["id"])
            await asyncio.to_thread(_db, store.set_error, agent["id"], f"{type(exc).__name__}: {str(exc)[:300]}")
        finally:
            await asyncio.to_thread(_db, store.release_tick, agent["id"], TICK_OWNER)
    if time.monotonic() - _last_retention > RETENTION_EVERY_S:
        _last_retention = time.monotonic()
        try:
            await asyncio.to_thread(_retention)
        except Exception:  # noqa: BLE001
            logger.warning("blog topics: retention failed", exc_info=True)
    return out


async def _loop() -> None:
    while True:
        try:
            if not active():
                await asyncio.sleep(DISABLED_SLEEP_S)
                continue
            await run_once()
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.exception("blog topics: scheduler pass failed")
        await asyncio.sleep(TICK_S)


def start() -> None:
    global _TASK
    if _TASK is None or _TASK.done():
        _TASK = asyncio.get_event_loop().create_task(_loop(), name="blog-topics-scheduler")
        logger.info("blog topics: scheduler started (%s)", TICK_OWNER)


async def stop() -> None:
    global _TASK
    if _TASK is not None:
        _TASK.cancel()
        try:
            await _TASK
        except (asyncio.CancelledError, Exception):  # noqa: BLE001
            pass
        _TASK = None
