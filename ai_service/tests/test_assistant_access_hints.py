"""Clear directions when the assistant can't help: credits, usage limits, switched-off and out-of-plan capabilities."""
from __future__ import annotations

import json
import sys
from pathlib import Path
from types import SimpleNamespace as N

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent))

from app.services import assistant_access_hints as h  # noqa: E402
from app.services import assistant_service as asv  # noqa: E402

ADMIN, TEACHER = N(roles=["ADMIN"]), N(roles=["TEACHER"])


def test_an_admin_is_told_they_can_switch_it_on_and_exactly_where():
    msg = h.turn_on_hint("crm_leads", ADMIN)
    assert msg.startswith("You can switch this on yourself")
    assert "(/settings?selectedTab=aiAccess)" in msg and "“CRM: Leads” row" in msg and "**View**" in msg


def test_anyone_else_is_sent_to_their_admin_with_their_role():
    msg = h.turn_on_hint("learner_edits", TEACHER)
    assert msg.startswith("An admin of your institute") and "TEACHER role" in msg
    assert "**Edit**" in msg and "switch on “" in msg  # turned on one by one inside the row


def test_every_assistant_group_has_a_row_on_the_screen():
    from app.mcp.constants import ASSISTANT_GROUP_PLACEMENT, MCP_TOOL_AREAS
    from app.services.assistant_tool_registry import ASSISTANT_TOOLS

    for key in {s.key() for s in ASSISTANT_TOOLS.values() if not s.mcp_only}:
        place = ASSISTANT_GROUP_PLACEMENT.get(key)
        if place:
            assert place["area"] in MCP_TOOL_AREAS, key


def test_the_prompt_lists_rows_and_plan_gaps_briefly():
    text = h.disclosure(["crm_leads", "learner_data", "payments"], ["crm_calls"], TEACHER)
    assert "“CRM: Leads” → View" in text and "“Fees and payments” → View" in text
    assert "Not in this institute's plan: “CRM: Calls”" in text and "account manager" in text
    assert "Never just say 'I don't have access'" in text and len(text) < 1500
    assert h.disclosure([], [], ADMIN) == ""


def test_credit_messages_say_who_can_top_up_and_where():
    assert "You can add credits now" in h.credits_message(ADMIN) and "**Top up**" in h.credits_message(ADMIN)
    assert "An admin of your institute can add credits" in h.credits_message(TEACHER)
    assert "**AI Credits** at the top of the page" in h.credits_message(TEACHER)


def test_usage_limit_points_admins_to_the_limits():
    assert "AI usage limits" in h.usage_limit_message("You reached today's limit.", ADMIN)
    assert "An admin of your institute can raise it" in h.usage_limit_message(None, TEACHER)


def test_only_admins_get_the_top_up_button():
    assert asv._error_event(402, "x", top_up=True)["data"]["action"] == "top_up"
    assert "action" not in asv._error_event(402, "x")["data"]


pytestmark = pytest.mark.anyio


@pytest.fixture
def anyio_backend():
    return "asyncio"


async def test_out_of_credits_in_the_chat(monkeypatch):
    from test_assistant_suggestions import _Turn

    turn = _Turn(monkeypatch, script=["never reached"])
    monkeypatch.setattr(asv, "CreditService", lambda db: N(
        check_credits=lambda req: N(has_sufficient_credits=False)))
    events = await turn.ask("How many leads came in this week?")
    err = [e["data"] for e in events if e["event"] == "error"][0]
    assert err["code"] == 402 and err["action"] == "top_up"
    assert _Turn.final(events)["content"] == h.credits_message(turn.principal)
