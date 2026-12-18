"""Structured AI calls for the blog topic researcher.

Same contract as the Lead Agent's llm.ask (JSON mode through use_case_chat, one repair on an invalid
reply; parsing and salvage reused from there), but the model chain is the 'blog_topics' use case
(platform setting blog_topics.model first) and cost lands on blog_topic_day. System work: written as a
record-only usage row, never charged to the institute per call.
"""
from __future__ import annotations

import asyncio
import json
import logging
import time
from dataclasses import dataclass
from datetime import date
from typing import Any, Dict, Optional, Tuple, Type, TypeVar

from pydantic import BaseModel, ValidationError

from . import db as btdb
from . import flags, store

logger = logging.getLogger(__name__)
M = TypeVar("M", bound=BaseModel)


class LLMUnavailable(Exception):
    """Every model in the chain failed (outage, keys, credit): retry next tick."""


class InvalidOutput(Exception):
    """The reply did not fit the schema even after a repair."""


# Copied from lead_agent.llm on purpose: importing that module loads the Lead Agent's store and engine.
_price_cache: Dict[str, Tuple[float, Optional[Tuple[float, float]]]] = {}


def _registry_price(model: str) -> Optional[Tuple[float, float]]:
    now = time.monotonic()
    hit = _price_cache.get(model)
    if hit and now - hit[0] < 300:
        return hit[1]
    price = None
    try:
        from sqlalchemy import text
        with btdb.session() as db:
            row = db.execute(text("SELECT input_price_per_1m, output_price_per_1m FROM ai_models WHERE model_id = :m "
                                  "ORDER BY is_active DESC LIMIT 1"), {"m": model}).first()
        if row is not None and row[0] is not None and row[1] is not None:
            price = (float(row[0]) / 1e6, float(row[1]) / 1e6)
    except Exception:  # noqa: BLE001 - unpriced, never a guess
        price = None
    _price_cache[model] = (now, price)
    return price


def call_cost_usd(model: str, usage: Dict[str, Any]) -> float:
    """The gateway's reported cost when it sent one, else tokens x registry price."""
    try:
        if usage.get("cost") is not None:
            return float(usage["cost"])
    except (TypeError, ValueError):
        pass
    price = _registry_price(model)
    if not price:
        return 0.0
    return (float(usage.get("prompt_tokens") or 0) * price[0]
            + float(usage.get("completion_tokens") or 0) * price[1])


def schema_instruction(output: Type[BaseModel]) -> str:
    schema = json.dumps(output.model_json_schema(), separators=(",", ":"))
    return ("\n\nReply with ONE JSON object only (no prose, no code fences) that matches this JSON schema:\n"
            + schema)


def _parse(output: Type[M], content: str) -> M:
    """Validate; invalid JSON goes through json_repair; a list item that breaks the schema is dropped
    (an extra key removed, a null string made empty) up to 20 times before giving up."""
    from ...utils.json_extract import extract_and_sanitize_json

    raw = extract_and_sanitize_json(content) or content
    try:
        return output.model_validate_json(raw) if isinstance(raw, str) else output.model_validate(raw)
    except ValidationError as exc:
        first = exc
    try:
        data = json.loads(raw) if isinstance(raw, str) else raw
    except ValueError:
        import json_repair

        data = json_repair.loads(raw)
        if not isinstance(data, dict):
            raise first from None
    for _ in range(20):
        try:
            return output.model_validate(data)
        except ValidationError as exc:
            if not _fix(data, exc.errors()[0]):
                raise first from None
    raise first


def _fix(data: Any, error: dict) -> bool:
    loc, kind = list(error.get("loc") or ()), error.get("type")
    if not loc:
        return False

    def at(path):
        node = data
        for part in path:
            node = node[part]
        return node

    try:
        parent = at(loc[:-1])
        if kind == "extra_forbidden" and isinstance(parent, dict):
            del parent[loc[-1]]
            return True
        if kind == "string_type" and error.get("input") is None and isinstance(parent, dict):
            parent[loc[-1]] = ""
            return True
        for i in range(len(loc) - 1, -1, -1):
            if isinstance(loc[i], int):
                holder = at(loc[:i])
                if isinstance(holder, list):
                    del holder[loc[i]]
                    return True
    except (KeyError, IndexError, TypeError):
        return False
    return False

USE_CASE = "blog_topics"
DEFAULT_MAX_TOKENS = 8000
TIMEOUT_S = 120.0


@dataclass
class CallContext:
    institute_id: Optional[str] = None
    agent_id: Optional[str] = None
    day: Optional[date] = None


def _account(ctx: Optional[CallContext], model: str, usage: dict, purpose: str) -> None:
    usd = call_cost_usd(model, usage or {})
    if ctx and ctx.agent_id and ctx.day:
        try:
            with btdb.session() as db:
                store.bump_day(db, ctx.agent_id, ctx.day, llm_calls=1, cost_usd=round(usd, 6))
        except Exception:  # noqa: BLE001
            logger.warning("blog topics: could not add LLM cost", exc_info=True)
    try:
        from ...models.ai_token_usage import RequestType
        from ..ai_billing import provider_for_model
        from ..usage_record_only import record_usage_only

        record_usage_only(
            api_provider=provider_for_model(model), request_type=RequestType.AGENT, model=model,
            prompt_tokens=int((usage or {}).get("prompt_tokens") or 0),
            completion_tokens=int((usage or {}).get("completion_tokens") or 0),
            institute_id=ctx.institute_id if ctx else None, request_id=ctx.agent_id if ctx else None,
            metadata={"feature": "blog_topics", "purpose": purpose, "cost_usd": round(usd, 6)}, use_case=USE_CASE,
        )
    except Exception:  # noqa: BLE001
        logger.debug("blog topics: record-only usage skipped", exc_info=True)


async def _chat(messages: list, max_tokens: int, purpose: str):
    from ..use_case_chat import chat_json, models_for

    models = await asyncio.to_thread(models_for, USE_CASE, explicit=flags.model())
    result = await chat_json(
        {"messages": messages, "max_tokens": max_tokens, "temperature": 0.2},
        use_case=USE_CASE, models=models, api_key=None, timeout=TIMEOUT_S, label=f"blog_topics.{purpose}",
        reasoning_effort="low",
    )
    if result is None:
        raise LLMUnavailable(f"every model failed for {purpose}")
    return result


async def ask(system: str, user: str, output: Type[M], *, purpose: str, ctx: Optional[CallContext] = None,
              max_tokens: int = DEFAULT_MAX_TOKENS) -> M:
    messages = [{"role": "system", "content": system + schema_instruction(output)},
                {"role": "user", "content": user}]
    result = await _chat(messages, max_tokens, purpose)
    await asyncio.to_thread(_account, ctx, result.model, result.usage, purpose)
    try:
        return _parse(output, result.content)
    except (ValidationError, ValueError) as exc:
        error = str(exc)[:2000]
    repair = messages + [
        {"role": "assistant", "content": result.content[:20000]},
        {"role": "user", "content": "That reply does not match the schema. Errors:\n" + error
                                    + "\nReply again with the corrected JSON object only."},
    ]
    result = await _chat(repair, max_tokens, purpose + ".repair")
    await asyncio.to_thread(_account, ctx, result.model, result.usage, purpose + ".repair")
    try:
        return _parse(output, result.content)
    except (ValidationError, ValueError) as exc:
        raise InvalidOutput(f"{purpose}: reply unusable after a repair ({str(exc)[:300]})") from None


__all__ = ["USE_CASE", "CallContext", "ask", "InvalidOutput", "LLMUnavailable"]
