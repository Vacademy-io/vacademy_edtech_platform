"""Learner chatbot stops at zero credits (2026-12-21).

Before this, the learner chat had no pre-flight: the reply ran on the
platform's key and the after-the-fact deduction was dropped on a short balance,
so a zero-credit institute's learners chatted for free."""
from __future__ import annotations

import asyncio
import sys
from contextlib import nullcontext
from decimal import Decimal
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.services import ai_chat_agent_service as svc_mod  # noqa: E402
from app.services import credit_service as credit_mod  # noqa: E402


def _service():
    svc = svc_mod.AiChatAgentService.__new__(svc_mod.AiChatAgentService)
    svc._get_db = lambda: nullcontext(None)
    svc._resolve_keys = lambda db, inst, user: (None, None, "anthropic/claude-haiku-5.5")
    return svc


def _check(monkeypatch, sufficient=None, raises=None):
    seen = {}

    class FakeCredits:
        def __init__(self, db):
            pass

        def check_credits(self, req):
            seen["req"] = req
            if raises:
                raise raises
            return SimpleNamespace(has_sufficient_credits=sufficient, message="m",
                                   current_balance=Decimal("0.05"))

    monkeypatch.setattr(credit_mod, "CreditService", FakeCredits)
    return seen


def test_zero_balance_refuses_the_turn(monkeypatch):
    seen = _check(monkeypatch, sufficient=False)
    assert _service()._credit_refusal("i1", "u1") == (402, svc_mod.CREDITS_EXHAUSTED_REPLY)
    req = seen["req"]
    assert req.institute_id == "i1" and req.use_case == "learner_assistant"
    assert req.estimated_tokens == svc_mod._PREFLIGHT_ESTIMATED_TOKENS >= 6000
    # Priced with the chatbot's own model, not the 0.05 flat minimum.
    assert req.model == "anthropic/claude-haiku-5.5"


def test_a_realistic_turn_is_not_priced_at_the_minimum():
    # Real-cost path: 6000 prompt tokens on a $1/M-input model at 150 credits/$ = 0.95 credits,
    # so a 0.05 balance is refused (it passed the first gate and the turn cost 1.05).
    svc = credit_mod.CreditService.__new__(credit_mod.CreditService)
    svc._get_pricing = lambda rt: {"unit": "tokens", "base_cost": Decimal("0.05"),
                                   "min_charge": Decimal("0.05"), "token_rate": Decimal("0.00001")}
    svc._get_model_usd_pricing = lambda m: (Decimal("1"), Decimal("5"))
    svc._effective_usd_to_credit_ratio = lambda: Decimal("150")
    cost = svc.calculate_credits("agent", model="anthropic/claude-haiku-5.5",
                                 prompt_tokens=svc_mod._PREFLIGHT_ESTIMATED_TOKENS)
    assert cost > Decimal("0.05") * 10


def test_enough_credits_allows_the_turn(monkeypatch):
    _check(monkeypatch, sufficient=True)
    assert _service()._credit_refusal("i1", "u1") is None


def test_a_broken_check_fails_open(monkeypatch):
    _check(monkeypatch, raises=RuntimeError("db down"))
    assert _service()._credit_refusal("i1", "u1") is None


def test_refused_turn_never_reaches_the_model(monkeypatch):
    saved = []
    monkeypatch.setattr(svc_mod, "ChatMessageRepository", lambda db: SimpleNamespace(
        create_message=lambda **kw: saved.append(kw) or SimpleNamespace(id=9, **kw)))
    monkeypatch.setattr(svc_mod, "_msg_event", lambda m: {"id": m.id, "content": m.content})
    # Anything past the gate would touch the session repository: make that fail loudly.
    monkeypatch.setattr(svc_mod, "ChatSessionRepository",
                        lambda db: (_ for _ in ()).throw(AssertionError("turn ran")))
    svc = _service()
    svc._credit_refusal = lambda inst, user: (402, svc_mod.CREDITS_EXHAUSTED_REPLY)

    async def run():
        return [e async for e in svc._stream_agentic_processing("s1", "u1", "i1", message_id=5)]

    events = asyncio.run(run())
    assert events[0]["event"] == "error" and events[0]["data"]["code"] == 402
    assert events[1] == {"event": "message", "data": {"id": 9, "content": svc_mod.CREDITS_EXHAUSTED_REPLY}}
    assert saved[0]["metadata"] == {"refused": "credits"}


def test_charge_after_a_passed_turn_may_go_below_zero(monkeypatch):
    calls = []

    class FakeTus:
        def __init__(self, db):
            pass

        def record_usage_and_deduct_credits(self, **kw):
            calls.append(kw)

    monkeypatch.setattr(svc_mod, "TokenUsageService", FakeTus)
    _service()._record_token_usage(
        {"usage": {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15},
         "provider": "openrouter", "model": "z-ai/glm-5.3-flash"}, "i1", "u1")
    assert calls and calls[0]["allow_negative"] is True
