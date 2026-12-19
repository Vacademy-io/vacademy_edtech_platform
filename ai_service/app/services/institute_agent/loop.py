"""
The institute agent's model loop, on an Isoquant model (GLM by default).

Plain tool-calling loop: the model gets read-only tools, calls them until it has what it needs, and
ends by calling `submit` with a result that matches the schema. Returns the result, a trace of the
tool calls (for staff to see what it looked at), and the exact token cost.
"""
from __future__ import annotations

import json
import os
import threading
import time
from typing import Any, Callable, Dict, List, Optional

import httpx

from ...config import get_settings

# USD per million tokens (input, cached input, output) — api.isoquant.ai/v1/models, 2026-12-06.
PRICES = {
    "glm-5.3-flash": (0.07, 0.025, 0.15),
    "deepseek-v4.1-flash-1017-fast": (0.04, 0.005, 0.37),
}
DEFAULT_MODEL = os.getenv("INSTITUTE_AGENT_MODEL", "glm-5.3-flash")
DEFAULT_EFFORT = os.getenv("INSTITUTE_AGENT_EFFORT", "high")
MAX_TURNS = int(os.getenv("INSTITUTE_AGENT_MAX_TURNS", "60"))
RETRY_STATUS = {408, 409, 429, 500, 502, 503, 504}


def _chat_url() -> str:
    return os.getenv("ISOQUANT_BASE_URL", "https://api.isoquant.ai/v1").rstrip("/") + "/chat/completions"


def _post(client: httpx.Client, body: Dict[str, Any], key: str, until: Optional[float] = None) -> Dict[str, Any]:
    last = ""
    for attempt in range(5):
        left = None if until is None else until - time.time()
        if left is not None and left < 5:
            last = last or "out of time"
            break
        try:
            r = client.post(_chat_url(), json=body, headers={
                "Authorization": f"Bearer {key}", "Isoquant-ZDR": "required"},
                **({} if left is None else {"timeout": httpx.Timeout(min(300.0, left), connect=15.0)}))
            if r.status_code == 200:
                return r.json()
            last = f"HTTP {r.status_code}: {r.text[:300]}"
            if r.status_code not in RETRY_STATUS:
                break
        except (httpx.HTTPError, RuntimeError) as e:  # RuntimeError: the watchdog closed the client
            last = f"{type(e).__name__}: {e}"
        time.sleep(3 * (attempt + 1))
    raise RuntimeError(f"model gateway failed: {last}")


def run(
    system: str,
    prompt: str,
    schema: Dict[str, Any],
    tools: Dict[str, Callable[..., str]],
    tool_defs: List[Dict[str, Any]],
    model: Optional[str] = None,
    effort: Optional[str] = None,
    max_turns: int = MAX_TURNS,
    on_step: Optional[Callable[[str, Dict[str, Any]], None]] = None,
    deadline_seconds: Optional[float] = None,
) -> Dict[str, Any]:
    """deadline_seconds: past 70% of it the model must submit; at the end the run stops."""
    key = get_settings().isoquant_api_key
    if not key:
        return {"result": None, "error": "ISOQUANT_API_KEY is not set on this service", "cost_usd": 0, "seconds": 0, "turns": 0, "trace": []}
    model = model or DEFAULT_MODEL
    submit = {"type": "function", "function": {
        "name": "submit", "description": "Give your final result. Call this exactly once, when you are done.", "parameters": schema}}
    msgs: List[Dict[str, Any]] = [
        {"role": "system", "content": system + "\n\nCall several tools in one turn when the lookups are independent. When done, call `submit`."},
        {"role": "user", "content": prompt},
    ]
    tok = {"in": 0, "cached": 0, "out": 0}
    trace: List[Dict[str, Any]] = []
    t0, result, err, turn = time.time(), None, None, 0
    with httpx.Client(timeout=httpx.Timeout(300.0, connect=15.0)) as client:
        # A gateway that keeps the connection open without answering never trips a read timeout:
        # at the deadline the client is closed, which ends the call in flight.
        watchdog = None
        if deadline_seconds is not None:
            watchdog = threading.Timer(deadline_seconds + 5, client.close)
            watchdog.daemon = True
            watchdog.start()
        for turn in range(1, max_turns + 1):
            body: Dict[str, Any] = {"model": model, "messages": msgs, "tools": tool_defs + [submit],
                                    "reasoning_effort": effort or DEFAULT_EFFORT, "parallel_tool_calls": True}
            late = deadline_seconds is not None and time.time() - t0 > 0.7 * deadline_seconds
            if turn >= max_turns - 1 or late:
                body["tool_choice"] = {"type": "function", "function": {"name": "submit"}}
            try:
                o = _post(client, body, key, None if deadline_seconds is None else t0 + deadline_seconds)
            except RuntimeError as e:
                err = str(e)
                break
            u = o.get("usage") or {}
            cached = (u.get("prompt_tokens_details") or {}).get("cached_tokens") or 0
            tok["in"] += (u.get("prompt_tokens") or 0) - cached
            tok["cached"] += cached
            tok["out"] += u.get("completion_tokens") or 0
            m = (o.get("choices") or [{}])[0].get("message") or {}
            calls = m.get("tool_calls") or []
            msgs.append({"role": "assistant", "content": m.get("content") or "", **({"tool_calls": calls} if calls else {})})
            if not calls:
                msgs.append({"role": "user", "content": "Continue. Use the tools, and call `submit` with the final result when done."})
                continue
            for tc in calls:
                fn = tc.get("function") or {}
                name = fn.get("name") or ""
                try:
                    args = json.loads(fn.get("arguments") or "{}")
                    if not isinstance(args, dict):
                        raise ValueError("arguments must be an object")
                except Exception:
                    msgs.append({"role": "tool", "tool_call_id": tc.get("id"), "content": "bad tool call: arguments were not valid JSON"})
                    continue
                if name == "submit":
                    result = args
                    continue
                if on_step is not None:
                    try:
                        on_step(name, args)
                    except Exception:  # noqa: BLE001 — progress is best-effort
                        pass
                try:
                    out = tools[name](**args) if name in tools else f"unknown tool {name}"
                except Exception as e:
                    out = f"error: {str(e)[:300]}"
                trace.append({"tool": name, "args": {k: str(v)[:300] for k, v in args.items()}, "chars": len(out)})
                msgs.append({"role": "tool", "tool_call_id": tc.get("id"), "content": out})
            if result is not None:
                break
        if watchdog is not None:
            watchdog.cancel()
    pi, pc, po = PRICES.get(model, (0.0, 0.0, 0.0))
    cost = (tok["in"] * pi + tok["cached"] * pc + tok["out"] * po) / 1e6
    if result is None and not err:
        err = "the model did not give a result"
    return {"result": result, "error": err, "cost_usd": round(cost, 5), "seconds": round(time.time() - t0),
            "turns": turn, "tokens": tok, "trace": trace, "model": model}
