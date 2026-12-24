"""Credits for the Lead Agent: one fixed-price charge per lead DELIVERED into a
lead list (rejected / skipped leads are free).

Tool keys (ai_tool_pricing, seeded by admin_core V612, mirrored in
tool_cost_estimator.DEFAULT_TOOL_PRICING): `lead_agent_lead_local` when any page
used for the lead was read by the institute's Chrome extension, else
`lead_agent_lead_remote`. Both are unit_field 'flat', fixed_price, request_type
'agent': one call = one lead.

Idempotency: key `lead_agent:{candidate_id}`. credit_transactions.external_reference_id
is unique across the whole ledger (V243), which is why course_knowledge puts the
institute id in its keys (its slide ids can repeat across institutes); a
candidate id is a random UUID that exists once in lead_candidate, so this key
cannot collide with another institute's and the spec's form is kept. A key
already in the ledger makes no second billing call; the charged credits are read
back from the ledger into lead_candidate.credits_charged.

Before a discovery round the agent is skipped when the wallet cannot cover the
leads that round is looking for (at most a day's quota) at the agent's price, or
when its monthly credit cap is reached. Delivery stops at the cap too, and when
the wallet cannot pay for the next lead (wallet_room): researched leads wait as
APPROVED instead of being charged into a negative balance.
"""
from __future__ import annotations

import logging
from decimal import Decimal
from typing import Any, Dict, Optional, Tuple

from . import db as ladb
from . import pacing, store

logger = logging.getLogger(__name__)

TOOL_LOCAL = "lead_agent_lead_local"
TOOL_REMOTE = "lead_agent_lead_remote"
USE_CASE = "lead_agent"


def idempotency_key(candidate_id: str) -> str:
    return f"lead_agent:{candidate_id}"


def tool_key_for(lead_json: Optional[dict], agent_mode: Optional[str] = None) -> str:
    """Local price when the agent reads only through the extension (LOCAL), or when
    the extension read any page for THIS candidate; else remote. Pages reused from
    the shared server cache do not make a lead local or remote by themselves."""
    fetch = (lead_json or {}).get("fetch") or {}
    if (agent_mode or fetch.get("agent_mode")) == "LOCAL" or int(fetch.get("extension_pages") or 0) > 0:
        return TOOL_LOCAL
    return TOOL_REMOTE


def tool_key_for_mode(mode: str) -> str:
    """The price to plan with: LOCAL agents pay the local price; REMOTE and AUTO the
    remote one (the upper bound)."""
    return TOOL_LOCAL if mode == "LOCAL" else TOOL_REMOTE


def price(db, institute_id: str, tool_key: str) -> Decimal:
    """Credits one delivered lead costs this institute (its override, else the global row)."""
    from ..tool_cost_estimator import ToolCostEstimator

    est = ToolCostEstimator(db).estimate(tool_key, {}, institute_id=institute_id)
    return Decimal(str(est.get("estimated_credits") or 0))


def _read_back(key: str) -> Tuple[bool, Decimal]:
    from ..course_knowledge.billing import ledger_charge

    try:
        with ladb.session() as db:
            return ledger_charge(db, key)
    except Exception:  # noqa: BLE001
        logger.warning("lead agent: could not read the ledger for %s", key, exc_info=True)
        return False, Decimal("0")


def charge(cand: Dict[str, Any], agent: Dict[str, Any]) -> Optional[Decimal]:
    """Charge one delivered lead (once per candidate) and store the credits on
    the candidate and the day. None when the charge is not in the ledger yet
    (the next delivery tick retries with the same key). Blocking."""
    from ...models.ai_token_usage import RequestType
    from ..ai_billing import metering_system, record_tool_billing

    if cand.get("charged_at") is not None:  # settled already (maybe free): never again
        return Decimal(str(cand.get("credits_charged") or 0))
    key = idempotency_key(cand["id"])
    recorded, credits = _read_back(key)
    if not recorded:
        tool_key = tool_key_for(cand.get("lead_json"), agent.get("mode"))
        record_tool_billing(
            tool_key=tool_key, tool_params={}, request_type=RequestType.AGENT, model="lead-agent",
            institute_id=cand["institute_id"], user_id=None, user_role=None, request_id=cand["id"],
            idempotency_key=key, provider_cost_usd=float(cand.get("cost_usd") or 0) or None,
            use_case=USE_CASE, metering=metering_system(surface="SCHEDULED"),
            usage_context={"feature": "lead_agent", "agent_id": agent["id"], "candidate_id": cand["id"],
                           "audience_id": agent["audience_id"], "tool_key": tool_key},
        )
        recorded, credits = _read_back(key)
        if not recorded:
            try:
                with ladb.session() as db:
                    if price(db, cand["institute_id"], tool_key) <= 0:
                        recorded, credits = True, Decimal("0")  # a zero price writes no ledger row
            except Exception:  # noqa: BLE001
                pass
        if not recorded:
            logger.warning("lead agent: charge for %s is not in the ledger yet", key)
            return None
    day = pacing.agent_day(agent.get("window_json"))
    with ladb.session() as db:
        if store.set_credits(db, cand["id"], credits):
            store.bump_day(db, agent["id"], day, credits=credits)
    return credits


REFUND_WORDS = {
    store.REFUND_WRONG_NUMBER: "the number we delivered was a wrong number",
    store.REFUND_BOUNCED: "its email bounced and it had no phone",
}


def credit_back_bad_leads(agent: Dict[str, Any]) -> int:
    """P9: credit back delivered leads that proved unreachable within store.REFUND_DAYS (a wrong number with
    no other phone left, or a bounced email on a lead without a phone). The refund goes through the ledger's
    refund_usage_charge on the lead's own charge key, which never gives back more than that charge took
    (net of earlier refunds), so a repeat refunds nothing; then the lead records it. Returns how many leads
    were credited back. Blocking."""
    from ..credit_service import CreditService

    with ladb.session() as db:
        due = store.refundable_leads(db, agent["id"])
    done = 0
    day = pacing.agent_day(agent.get("window_json"))
    for lead in due:
        credits = Decimal(str(lead.get("credits_charged") or 0))
        if credits <= 0:
            continue
        key = idempotency_key(lead["id"])
        why = REFUND_WORDS.get(lead["reason"], lead["reason"])
        try:
            with ladb.session() as db:
                result = CreditService(db).refund_usage_charge(
                    lead["institute_id"], key, credits, f"Lead Agent: credited back, {why}")
            given = Decimal(str(getattr(result, "credits_deducted", 0) or 0))
        except Exception:  # noqa: BLE001 - the next run tries again: the refund is idempotent
            logger.warning("lead agent: credit-back of %s failed", lead["id"], exc_info=True)
            continue
        with ladb.session() as db:
            if store.mark_refunded(db, lead["id"], lead["reason"], given):
                if given > 0:
                    store.bump_day(db, agent["id"], day, credits=-given)
                done += 1
        logger.info("lead agent: lead %s credited back %s credits (%s)", lead["id"], given, lead["reason"])
    return done


def affordable(agent: Dict[str, Any], leads: int) -> Tuple[bool, str]:
    """Can the institute pay for `leads` more leads today (wallet, AI plan,
    monthly cap)? (ok, reason)."""
    if leads <= 0:
        return True, ""
    from ..ai_billing import metering_system, preflight_tool_credits

    tool_key = tool_key_for_mode(agent.get("mode") or "AUTO")
    try:
        with ladb.session() as db:
            each = price(db, agent["institute_id"], tool_key)
            cap = agent.get("monthly_credit_cap")
            if cap is not None:
                spent = store.month_credits(db, agent["id"], pacing.month_start_utc(agent.get("window_json")))
                if spent + each > Decimal(str(cap)):
                    return False, f"Monthly credit cap reached ({spent} of {cap})"
            if each <= 0:
                return True, ""
            pre = preflight_tool_credits(db, tool_key=tool_key, tool_params={}, institute_id=agent["institute_id"],
                                         metering=metering_system(surface="SCHEDULED"), use_case=USE_CASE,
                                         enforce_limits=False)
    except Exception as exc:  # noqa: BLE001 - cannot tell: do not spend
        logger.warning("lead agent: credit check failed for agent %s: %s", agent.get("id"), exc)
        return False, "Credit check failed"
    if pre.get("plan_covered"):
        return True, ""
    balance = pre.get("current_balance")
    if balance is None:
        return True, ""  # no wallet row: the house rule is "unknown balance = allow" (post-paid charge)
    need = each * leads
    if Decimal(str(balance)) < need:
        return False, f"Not enough credits for the next {leads} lead(s) ({balance} < {need})"
    return True, ""


def wallet_room(agent: Dict[str, Any]) -> Tuple[Optional[int], str]:
    """How many more leads the wallet pays for at the agent's price, for delivery
    (each delivered lead is charged). (None, "") = no wallet limit: free price, an AI
    plan covers it, or no wallet row ("unknown balance = allow", as affordable).
    (0, reason) when the balance cannot pay for one lead or cannot be read: the
    leads stay APPROVED and go out on a later tick, once the wallet is topped up."""
    from ..ai_billing import metering_system, preflight_tool_credits

    tool_key = tool_key_for_mode(agent.get("mode") or "AUTO")
    try:
        with ladb.session() as db:
            each = price(db, agent["institute_id"], tool_key)
            if each <= 0:
                return None, ""
            pre = preflight_tool_credits(db, tool_key=tool_key, tool_params={}, institute_id=agent["institute_id"],
                                         metering=metering_system(surface="SCHEDULED"), use_case=USE_CASE,
                                         enforce_limits=False)
    except Exception as exc:  # noqa: BLE001 - cannot tell: do not spend
        logger.warning("lead agent: credit check before delivery failed for agent %s: %s", agent.get("id"), exc)
        return 0, "Credit check failed"
    if pre.get("plan_covered"):
        return None, ""
    balance = pre.get("current_balance")
    if balance is None:
        return None, ""
    room = int(Decimal(str(balance)) // each) if Decimal(str(balance)) > 0 else 0
    if room <= 0:
        return 0, f"Not enough credits to deliver a lead ({balance} < {each})"
    return room, ""


def cap_room(agent: Dict[str, Any]) -> Optional[int]:
    """How many more leads the monthly credit cap allows at the agent's price
    (None = no cap). floor((cap - spent this month) / price)."""
    cap = agent.get("monthly_credit_cap")
    if cap is None:
        return None
    with ladb.session() as db:
        spent = store.month_credits(db, agent["id"], pacing.month_start_utc(agent.get("window_json")))
        each = price(db, agent["institute_id"], tool_key_for_mode(agent.get("mode") or "AUTO"))
    left = Decimal(str(cap)) - spent
    if left <= 0:
        return 0
    if each <= 0:
        return None
    return int(left // each)


def cap_reached(agent: Dict[str, Any]) -> bool:
    cap = agent.get("monthly_credit_cap")
    if cap is None:
        return False
    with ladb.session() as db:
        spent = store.month_credits(db, agent["id"], pacing.month_start_utc(agent.get("window_json")))
    return spent >= Decimal(str(cap))


__all__ = ["TOOL_LOCAL", "TOOL_REMOTE", "idempotency_key", "tool_key_for", "charge", "affordable", "cap_reached",
           "cap_room", "wallet_room",
           "price"]
