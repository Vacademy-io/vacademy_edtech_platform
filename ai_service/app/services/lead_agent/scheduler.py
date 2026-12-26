"""The Lead Agent's background loops (one set per ai_service replica).

Started from the app lifespan like the course-knowledge worker (lazy import,
idempotent start, stopped on shutdown). Every loop idles, touching nothing but
the platform-settings cache, while `lead_agent.enabled` is off or the institute
allowlist is empty.

  * agent tick, every 60 s: re-arm stale fetch tasks and RESEARCHING
    candidates, move finished FETCHING candidates to READY, then lease the due
    ACTIVE agents of allow-listed institutes ONE AT A TIME (tick_owner /
    tick_until, SKIP LOCKED, renewed between steps, released at the end; no
    second worker or run-now ticks an agent while its lease lives) and for each:
    plan (cached weekly); judge the leads waiting in REVIEW again with the
    agent's current gate (no AI; agents that need no approval); discover while
    the pool of leads ready to send plus those on their way is short of
    POOL_DAYS days of the quota, and the wallet / monthly cap allows; deliver
    inside the window, best score first. Once a day:
    retention (expired lead_org_page rows, search cache older than 7 days).
  * research pool: up to lead_agent.max_concurrency candidates researched at
    once (READY claimed with SKIP LOCKED, 15-minute lease, 3 attempts -> FAILED).
  * server fetcher: REMOTE tasks and AUTO tasks unclaimed for 5 minutes, one
    per site at a time.
"""
from __future__ import annotations

import asyncio
import logging
import socket
import time
import uuid
from datetime import datetime, timezone
from typing import Any, Dict, List, Optional, Set

from . import billing, delivery, discovery, engine_api, fetcher, flags, frontier, llm, pacing, planner, research, store
from . import db as ladb

logger = logging.getLogger(__name__)

TICK_S = 60
DISABLED_SLEEP_S = 60
RESEARCH_IDLE_S = 15
FETCH_IDLE_S = 10
FETCH_BUSY_S = 2
FETCH_BATCH = 6
RETENTION_EVERY_S = 24 * 3600
# Rank and fill (2026-10-30): discovery keeps this many days of the daily quota ready to send (or on its
# way), so each day's delivery picks the best of a pool instead of whatever cleared a fixed bar.
POOL_DAYS = 2
# REVIEW leads judged again per tick (rejudge_waiting): no AI, a few hundred rows a minute at most.
REJUDGE_BATCH = 200

_TASKS: List[asyncio.Task] = []
_running_research: Set[str] = set()
_last_retention = 0.0


def _institutes() -> Optional[List[str]]:
    """None = every institute; [] = nobody (do nothing)."""
    allowed = flags.allowed_institutes()
    if allowed == flags.ALL_INSTITUTES:
        return None
    return sorted(allowed)


def active() -> bool:
    if not flags.platform_enabled():
        return False
    ids = _institutes()
    return ids is None or bool(ids)


# ----------------------------------------------------------------------
# agent tick
# ----------------------------------------------------------------------
def _maintenance() -> None:
    with ladb.session() as db:
        stale = store.rearm_stale_tasks(db)
        cands = store.rearm_stale_candidates(db)
        moved = fetcher.finalize_fetching(db)
    if stale or cands or moved:
        logger.info("lead agent: re-armed %d task(s), %d candidate(s); %d candidate(s) READY",
                    len(stale), len(cands), moved)


def _retention() -> None:
    with ladb.session() as db:
        pages = store.delete_expired_pages(db)
        cache = store.delete_old_search_cache(db)
    logger.info("lead agent retention: deleted %d expired page(s), %d old search(es)", pages, cache)


TICK_OWNER = f"tick:{socket.gethostname()[:40]}:{uuid.uuid4().hex[:8]}"
MAX_AGENTS_PER_TICK = 50


def _claim_next(ids: Optional[List[str]], only_agent: Optional[str]) -> Optional[dict]:
    with ladb.session() as db:
        return store.claim_next_agent(db, institutes=ids, owner=TICK_OWNER, min_interval_s=TICK_S - 5,
                                      only_agent=only_agent)


def _renew_tick(agent_id: str) -> bool:
    with ladb.session() as db:
        return store.renew_tick(db, agent_id, TICK_OWNER)


def _release_tick(agent_id: str) -> None:
    with ladb.session() as db:
        store.release_tick(db, agent_id, TICK_OWNER)


class LeaseLost(Exception):
    """Another worker took the agent over (our tick lease ran out): stop this tick."""


async def _keep_lease(agent_id: str) -> None:
    if not await asyncio.to_thread(_renew_tick, agent_id):
        raise LeaseLost(agent_id)


def needs_approval(agent: dict) -> bool:
    """The agent sends no lead a person has not approved (gate_json.require_approval)."""
    return bool((agent.get("gate_json") or {}).get("require_approval"))


def _pool_state(agent: dict) -> Dict[str, int]:
    with ladb.session() as db:
        return store.pool_counts(db, agent["id"])


# A LOCAL agent's pages waiting this long with no extension online put a warning on its card (A6).
LOCAL_WARN_AFTER_S = 300


def local_stall_warning(agent: dict) -> Optional[str]:
    """The card's warning when a LOCAL agent's pages wait for an extension that is not online, else None.
    Until then such an agent showed nothing and its candidates waited for ever."""
    if agent.get("mode") != "LOCAL":
        return None
    with ladb.session() as db:
        if store.workers_online(db, agent["institute_id"]) > 0:
            return None
        waiting = store.local_tasks_waiting(db, agent["id"], LOCAL_WARN_AFTER_S)
    if not waiting:
        return None
    return (f"No browser extension is online: {waiting} page{'s' if waiting != 1 else ''} waiting to be read. "
            f"Open Chrome with the Lead Agent extension, or switch the agent to Auto. Pages that wait over "
            f"{store.LOCAL_FALLBACK_AFTER_S // 60} minutes are read by our server.")


def pool_need(agent: dict, counts: Dict[str, int]) -> Dict[str, int]:
    """How many candidates discovery should look for (rank and fill, 2026-10-30):

      pool      = APPROVED leads not delivered yet (+ REVIEW when the agent needs approval: a person
                  turns them into sendable leads)
      in_flight = DISCOVERED / FETCHING / READY / RESEARCHING
      target    = POOL_DAYS x daily_quota
      need      = target - pool - in_flight (never below 0)

    Today's deliveries do not enter it: once today's quota is sent, the pool still feeds the next days.
    The old rule (discover while the backlog was under 3 x the rest of today's quota, and stop once
    today's REVIEW count reached that rest) kept searching while leads piled up in a REVIEW queue nobody
    worked on (2026-10-30: about 820 researched leads waiting; Voomsales 14 delivered, 214 in REVIEW)."""
    quota = max(0, int(agent.get("daily_quota") or 0))
    pool = int(counts.get("approved") or 0) + (int(counts.get("review") or 0) if needs_approval(agent) else 0)
    in_flight = int(counts.get("in_flight") or 0)
    target = POOL_DAYS * quota
    return {"pool": pool, "in_flight": in_flight, "target": target, "need": max(0, target - pool - in_flight)}


def _judgeable(scored: Any, lead: Any) -> bool:
    return isinstance(scored, dict) and isinstance(lead, dict) and all(k in scored for k in store.GATE_INPUTS)


def rejudge_waiting(db, agent: dict, limit: int = REJUDGE_BATCH) -> Dict[str, int]:
    """The agent's leads waiting in REVIEW, judged again from what research stored (score_json,
    lead_json) with the agent's current gate: no AI, no search. AUTO -> APPROVED (delivered with the
    next ones, best score first), REJECT -> REJECTED with the gate's reasons; a lead the gate still
    sends to a person stays in REVIEW. Clears the queue the old two-bar gate left (2026-10-30: about
    820 researched leads in REVIEW, which nobody works on: the funnel after delivery is automated).
    A Maps-only lead or a possible duplicate below the send bar, or failing the list's min_contact /
    require_intent, is REJECTED too; otherwise it stays for a person.

    Only for an agent that needs no approval. Never a lead a person decided, nor a row missing what the
    gate reads (store.review_to_rejudge picks the rows), at most `limit` per call. A row the gate keeps
    (or cannot read) is stamped with the gate's fingerprint (store.mark_rejudged) and not read again
    until the gate changes, so kept rows never crowd new ones out of the batch. Each move and each stamp
    expects REVIEW, so a person deciding at the same moment wins, and a second run finds nothing more to
    do. Returns {"approved", "rejected"}.

    lead_agent_day counters are not rewritten: they record what research decided on that day (a lead
    that went to REVIEW on Monday stays in Monday's review count), not where the lead is now."""
    out = {"approved": 0, "rejected": 0}
    gate_cfg = agent.get("gate_json") or {}
    if needs_approval(agent):
        return out
    when = datetime.now(timezone.utc).isoformat(timespec="seconds")
    fingerprint = engine_api.gate_fingerprint(gate_cfg)
    kept: List[str] = []
    for cand in store.review_to_rejudge(db, agent["id"], limit=limit, fingerprint=fingerprint):
        decision = _rejudge_one(db, cand, gate_cfg, when)
        if decision in ("AUTO", "REJECT"):
            out["approved" if decision == "AUTO" else "rejected"] += 1
        elif decision is None:
            kept.append(cand["id"])
    store.mark_rejudged(db, kept, fingerprint)
    return out


def _flag_kind(flag: Any) -> str:
    return str(flag).split(":", 1)[0]


def resolve_unreviewed(db, agent: dict, limit: int = REJUDGE_BATCH) -> Dict[str, int]:
    """P6: leads the gate keeps for a person (maps_only, possible_duplicate) on an agent that needs no
    approval wait for ever, since nobody works its REVIEW queue. After store.REVIEW_GRACE_DAYS:

      - a possible duplicate is REJECTED: the organisation it may be is already in the funnel, and a second
        outreach to it is worse than a lost lead;
      - a Maps-only lead is judged by the gate without the hold (its score already counts what a listing
        cannot show): APPROVED when it reaches the send bar and the list's rules, REJECTED otherwise. Its
        first call or message checks what research could not.

    Never a lead a person decided, never on an agent that needs approval (a person is the point there).
    Returns {"approved", "rejected"}."""
    out = {"approved": 0, "rejected": 0}
    if needs_approval(agent):
        return out
    gate_cfg = agent.get("gate_json") or {}
    when = datetime.now(timezone.utc).isoformat(timespec="seconds")
    days = store.REVIEW_GRACE_DAYS
    for cand in store.review_past_grace(db, agent["id"], days=days, limit=limit):
        scored, lead = cand.get("score_json"), cand.get("lead_json")
        if not _judgeable(scored, lead):
            continue
        flags = list(scored.get("flags") or [])
        held = [f for f in flags if _flag_kind(f) in ("maps_only", "possible_duplicate")]
        if not held and not lead.get("maps_only"):
            continue  # kept for another reason: leave it alone
        if any(_flag_kind(f) == "possible_duplicate" for f in held):
            reasons = [engine_api.flag_words(next(f for f in held if _flag_kind(f) == "possible_duplicate")),
                       f"Nobody reviewed it in {days} days: left out, the other one goes ahead"]
            decision = "REJECT"
        else:
            try:
                decision, reasons = engine_api.gate({**scored, "flags": [f for f in flags if f not in held]},
                                                    {**lead, "maps_only": False}, gate_cfg)
            except Exception:  # noqa: BLE001 - a row the gate cannot read stays for a person
                logger.warning("lead agent: could not resolve REVIEW lead %s", cand["id"], exc_info=True)
                continue
            if decision == "REVIEW":
                continue
            reasons = [*reasons, f"Judged from its Google Maps listing; nobody reviewed it in {days} days"]
        score_json = {**scored, "gate_reasons": list(reasons), "resolved_unreviewed_at": when}
        if decision == "AUTO":
            moved = store.set_candidate(db, cand["id"], expect=["REVIEW"], status="APPROVED", decision="AUTO",
                                        score_json=score_json, not_before="now()")
        else:
            moved = store.set_candidate(db, cand["id"], expect=["REVIEW"], status="REJECTED", decision="REJECT",
                                        score_json=score_json, reject_reason="; ".join(reasons)[:300])
        if moved is not None:
            out["approved" if decision == "AUTO" else "rejected"] += 1
    return out


def _rejudge_one(db, cand: dict, gate_cfg: dict, when: str) -> Optional[str]:
    """One REVIEW row gated again: "AUTO" / "REJECT" when it moved, "" when a person decided it meanwhile
    (the move expected REVIEW), None when it stays in REVIEW (the gate keeps it, or cannot read it)."""
    scored, lead = cand.get("score_json"), cand.get("lead_json")
    if not _judgeable(scored, lead):
        return None
    try:
        decision, reasons = engine_api.gate(scored, lead, gate_cfg)
    except Exception:  # noqa: BLE001 - a row the gate cannot read stays in REVIEW for a person
        logger.warning("lead agent: could not judge REVIEW lead %s again", cand["id"], exc_info=True)
        return None
    score_json = {**scored, "gate_reasons": list(reasons), "rejudged_at": when}
    if decision == "AUTO":
        moved = store.set_candidate(db, cand["id"], expect=["REVIEW"], status="APPROVED", decision="AUTO",
                                    score_json=score_json, not_before="now()")
    elif decision == "REJECT":
        moved = store.set_candidate(db, cand["id"], expect=["REVIEW"], status="REJECTED", decision="REJECT",
                                    score_json=score_json, reject_reason="; ".join(reasons)[:300])
    else:
        return None
    return decision if moved is not None else ""


def _rejudge(agent: dict) -> Dict[str, int]:
    with ladb.session() as db:
        out = rejudge_waiting(db, agent)
        resolved = resolve_unreviewed(db, agent)
    if resolved["approved"] or resolved["rejected"]:
        out = {**out, "resolved_unreviewed": resolved}
    return out


def _set_error(agent_id: str, error: Optional[str]) -> None:
    with ladb.session() as db:
        store.set_agent_error(db, agent_id, error)


# A10: how often an institute's CRM opt-outs are copied to its do-not-contact list (per process).
OPT_OUT_SYNC_EVERY_S = 1800
_opt_out_synced: Dict[str, float] = {}


def sync_opt_outs(institute_id: str, *, now: Optional[float] = None) -> int:
    """store.sync_opt_outs for the institute, at most every OPT_OUT_SYNC_EVERY_S. Returns entries added."""
    at = time.monotonic() if now is None else now
    last = _opt_out_synced.get(institute_id)
    if last is not None and at - last < OPT_OUT_SYNC_EVERY_S:
        return 0
    _opt_out_synced[institute_id] = at
    with ladb.session() as db:
        added = store.sync_opt_outs(db, institute_id)
    if added:
        logger.info("lead agent: %s opted-out contact(s) of institute %s added to the do-not-contact list",
                    added, institute_id)
    return added


# P9: how often an agent's delivered leads are checked for a credit-back (per process).
CREDIT_BACK_EVERY_S = 1800
_credit_checked: Dict[str, float] = {}


def credit_back(agent: dict, *, now: Optional[float] = None) -> int:
    """billing.credit_back_bad_leads for the agent, at most every CREDIT_BACK_EVERY_S."""
    at = time.monotonic() if now is None else now
    last = _credit_checked.get(agent["id"])
    if last is not None and at - last < CREDIT_BACK_EVERY_S:
        return 0
    _credit_checked[agent["id"]] = at
    return billing.credit_back_bad_leads(agent)


async def tick_agent(agent: dict) -> dict:
    """Plan, re-judge the REVIEW queue, discover and deliver for one agent. Returns a summary."""
    summary: dict = {"agent_id": agent["id"]}
    day = pacing.agent_day(agent.get("window_json"))
    ctx = llm.CallContext(institute_id=agent["institute_id"], agent_id=agent["id"], day=day)
    problem: Optional[str] = None

    async def report(why: str) -> None:
        nonlocal problem
        problem = why
        await asyncio.to_thread(_set_error, agent["id"], why)

    try:
        plan = await planner.ensure_plan(agent, ctx=ctx)
    except (llm.LLMUnavailable, llm.InvalidOutput) as exc:
        await report(f"Planning failed: {exc}")
        plan = None
    if plan:
        # The search frontier: the day's supply check and revisits, outcome stats, more cities or business kinds
        # when the plan's lists run thin (frontier.py). Never in the way of discovery and delivery.
        try:
            summary["frontier"] = await frontier.maintain(agent, plan, ctx=ctx)
        except Exception as exc:  # noqa: BLE001
            logger.exception("lead agent: frontier step of %s failed", agent["id"])
            summary["frontier"] = {"error": f"{type(exc).__name__}: {str(exc)[:200]}"}
        if (summary["frontier"] or {}).get("warning"):
            await report(summary["frontier"]["warning"])
    await asyncio.to_thread(discovery.schedule_discovered, agent)
    try:
        added = await asyncio.to_thread(sync_opt_outs, agent["institute_id"])
        if added:
            summary["opted_out"] = added
    except Exception:  # noqa: BLE001 - never in the way of discovery and delivery
        logger.exception("lead agent: opt-out sync for institute %s failed", agent["institute_id"])
    try:
        refunded = await asyncio.to_thread(credit_back, agent)
        if refunded:
            summary["credited_back"] = refunded
    except Exception:  # noqa: BLE001
        logger.exception("lead agent: credit-back for agent %s failed", agent["id"])
    stall = await asyncio.to_thread(local_stall_warning, agent)
    if stall:
        await report(stall)
    await _keep_lease(agent["id"])
    if not needs_approval(agent):
        # Before pacing and delivery: what the gate passes now counts toward the pool and goes out today.
        try:
            summary["rejudged"] = await asyncio.to_thread(_rejudge, agent)
        except Exception as exc:  # noqa: BLE001 - never in the way of discovery and delivery
            logger.exception("lead agent: re-judging the REVIEW queue of %s failed", agent["id"])
            summary["rejudged"] = {"error": f"{type(exc).__name__}: {str(exc)[:200]}"}
    if plan:
        pace = pool_need(agent, await asyncio.to_thread(_pool_state, agent))
        summary.update(pace)
        if pace["need"] <= 0:
            summary["discovery"] = {"skipped": "pool full"}
        else:
            want = min(pace["need"], discovery.MAX_CANDIDATES_PER_ROUND)
            # The wallet must pay for the leads this round looks for (each may be delivered and charged),
            # but never for more than one day's quota: a wallet that pays for today is enough to search.
            leads = min(want, max(1, int(agent.get("daily_quota") or 0)))
            ok, why = await asyncio.to_thread(billing.affordable, agent, leads)
            if ok:
                try:  # run_round keeps the daily round limit (discovery.round_limit)
                    summary["discovery"] = await discovery.run_round(agent, plan, want)
                except (llm.LLMUnavailable,) as exc:
                    await report(f"Discovery paused: {exc}")
                else:
                    # A4: a search provider out of credit or refusing its key looked like "no new
                    # organisations" and nobody was told. A round that found nothing because its searches
                    # failed goes on the agent card (and keeps last_error set until a round works).
                    found = summary["discovery"] or {}
                    if found.get("search_failed") and not found.get("created"):
                        await report("Searches failed, so no new organisations were found: "
                                     + (found.get("search_error") or "search provider error"))
            else:
                summary["discovery"] = {"skipped": why}
                await report(why)
    await _keep_lease(agent["id"])
    summary["delivery"] = await delivery.deliver(agent)
    held = (summary["delivery"] or {}).get("held")
    if held:
        await report(held)
    # A tick with a plan and no problem clears the last one (planner clears it on a new plan too):
    # "Not enough credits" stayed on the card after a top-up, though the agent was running again.
    if plan and problem is None and agent.get("last_error"):
        await asyncio.to_thread(_set_error, agent["id"], None)
    return summary


async def tick_once(only_agent: Optional[str] = None) -> List[dict]:
    global _last_retention
    if not active():
        return []
    ids = _institutes()
    await asyncio.to_thread(_maintenance)
    now = time.monotonic()
    if not _last_retention or now - _last_retention >= RETENTION_EVERY_S:
        _last_retention = now
        try:
            await asyncio.to_thread(_retention)
        except Exception:  # noqa: BLE001
            logger.exception("lead agent: retention failed")
    out = []
    # One agent at a time, each under its own tick lease (tick_owner / tick_until): an agent
    # whose tick runs long is never picked up by another worker or a run-now meanwhile.
    for _ in range(MAX_AGENTS_PER_TICK):
        agent = await asyncio.to_thread(_claim_next, ids, only_agent)
        if agent is None:
            break
        try:
            out.append(await tick_agent(agent))
        except asyncio.CancelledError:
            raise
        except LeaseLost:
            logger.warning("lead agent: lost the tick lease of agent %s; stopped", agent["id"])
            continue
        except Exception as exc:  # noqa: BLE001 - one agent's failure never stops the others
            logger.exception("lead agent: tick failed for agent %s", agent["id"])
            try:
                await asyncio.to_thread(_set_error, agent["id"], f"{type(exc).__name__}: {str(exc)[:500]}")
            except Exception:  # noqa: BLE001
                pass
        finally:
            try:
                await asyncio.to_thread(_release_tick, agent["id"])
            except Exception:  # noqa: BLE001 - the lease runs out by itself
                logger.warning("lead agent: could not release the tick of %s", agent["id"], exc_info=True)
        if only_agent:
            break
    return out


async def _tick_loop() -> None:
    logger.info("lead agent scheduler started")
    while True:
        try:
            if not active():
                await asyncio.sleep(DISABLED_SLEEP_S)
                continue
            await tick_once()
            await asyncio.sleep(TICK_S)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.exception("lead agent scheduler: tick failed")
            await asyncio.sleep(TICK_S)


def run_now(agent_id: str) -> None:
    """A tick for one agent now, on this replica (run-now endpoint)."""
    try:
        asyncio.get_running_loop().create_task(tick_once(only_agent=agent_id), name=f"lead-agent-run-{agent_id}")
    except RuntimeError:
        pass


# ----------------------------------------------------------------------
# research pool
# ----------------------------------------------------------------------
def _claim(n: int, ids: Optional[List[str]]) -> list:
    with ladb.session() as db:
        return store.claim_ready(db, n, ids)


async def _research_one(cid: str) -> None:
    try:
        status = await research.research_candidate(cid)
        logger.info("lead agent: researched %s -> %s", cid, status)
    except asyncio.CancelledError:
        raise
    except Exception as exc:  # noqa: BLE001
        logger.exception("lead agent: research failed for %s", cid)
        try:
            await asyncio.to_thread(_release, cid, f"{type(exc).__name__}: {str(exc)[:500]}")
        except Exception:  # noqa: BLE001 - the lease runs out and it is re-armed
            pass
    finally:
        _running_research.discard(cid)


def _release(cid: str, error: str) -> None:
    with ladb.session() as db:
        store.release_candidate(db, cid, error, 900)


async def drain_research_once() -> int:
    """Claim as many READY candidates as there are free research slots; start them."""
    free = flags.max_concurrency() - len(_running_research)
    if free <= 0:
        return 0
    claimed = await asyncio.to_thread(_claim, free, _institutes())
    for row in claimed:
        _running_research.add(row["id"])
        asyncio.get_running_loop().create_task(_research_one(row["id"]), name=f"lead-research-{row['id']}")
    return len(claimed)


async def _research_loop() -> None:
    while True:
        try:
            if not active():
                await asyncio.sleep(DISABLED_SLEEP_S)
                continue
            n = await drain_research_once()
            await asyncio.sleep(2 if n else RESEARCH_IDLE_S)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.exception("lead agent research loop failed")
            await asyncio.sleep(RESEARCH_IDLE_S)


async def _fetch_loop() -> None:
    while True:
        try:
            if not active():
                await asyncio.sleep(DISABLED_SLEEP_S)
                continue
            n = await fetcher.run_server_batch(FETCH_BATCH, _institutes())
            await asyncio.sleep(FETCH_BUSY_S if n else FETCH_IDLE_S)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.exception("lead agent fetch loop failed")
            await asyncio.sleep(FETCH_IDLE_S)


# ----------------------------------------------------------------------
# lifecycle
# ----------------------------------------------------------------------
def start_lead_agent_workers() -> None:
    """Start the loops (idempotent). Call from the app lifespan."""
    global _TASKS
    if _TASKS and all(not t.done() for t in _TASKS):
        return
    loop = asyncio.get_running_loop()
    _TASKS = [
        loop.create_task(_tick_loop(), name="lead-agent-scheduler"),
        loop.create_task(_research_loop(), name="lead-agent-research"),
        loop.create_task(_fetch_loop(), name="lead-agent-fetcher"),
    ]


async def stop_lead_agent_workers() -> None:
    """Cancel the loops (lifespan shutdown); safe when they never started."""
    global _TASKS
    tasks, _TASKS = _TASKS, []
    for t in tasks:
        t.cancel()
    for t in tasks:
        try:
            await t
        except (asyncio.CancelledError, Exception):  # noqa: BLE001
            pass


__all__ = ["start_lead_agent_workers", "stop_lead_agent_workers", "tick_once", "tick_agent", "run_now",
           "drain_research_once", "pool_need", "rejudge_waiting", "needs_approval"]
