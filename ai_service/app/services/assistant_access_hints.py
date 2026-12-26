"""
Plain directions for "why can't the assistant do that?": the exact place on the AI access screen that turns a
capability on, and who can change it (the person asking, when they are an admin, or else their admin).

The words match the screen (frontend settingsAiAccess.json): Settings → AI access → "What AI can do" → one row
per area → the "In-product assistant" level (Off / View / Edit); opt-in groups are switched on inside the row.
"""
from __future__ import annotations

from typing import Any, Iterable, List, Optional

SETTINGS_LINK = "[Settings → AI access](/settings?selectedTab=aiAccess)"
CREDITS_PLACE = "**AI Credits** at the top of the page"


def is_admin(principal: Any) -> bool:
    return any(str(r).upper() == "ADMIN" for r in (getattr(principal, "roles", None) or []))


def _roles(principal: Any) -> List[str]:
    return [str(r) for r in (getattr(principal, "roles", None) or []) if str(r).upper() != "ADMIN"]


def _place(group_key: str) -> tuple:
    """(row label, level word, the group's own label when it is switched on inside the row, else None)."""
    from ..mcp.adapter import assistant_group_opt_in
    from ..mcp.constants import ASSISTANT_GROUP_PLACEMENT, MCP_TOOL_AREAS
    from .assistant_tool_registry import ASSISTANT_TOOLS, GROUP_LABELS

    place = ASSISTANT_GROUP_PLACEMENT.get(group_key) or {}
    area = (MCP_TOOL_AREAS.get(place.get("area") or "") or {}).get("label") or GROUP_LABELS.get(group_key, group_key)
    level = "Edit" if place.get("level") == "edit" else "View"
    specs = [s for s in ASSISTANT_TOOLS.values() if not s.mcp_only and s.key() == group_key]
    one_by_one = GROUP_LABELS.get(group_key, group_key) if specs and assistant_group_opt_in(group_key, specs) else None
    return area, level, one_by_one


def where_to_turn_on(group_key: str) -> str:
    area, level, one_by_one = _place(group_key)
    path = f"{SETTINGS_LINK} → What AI can do → the “{area}” row → set **In-product assistant** to **{level}**"
    if one_by_one:
        path += f", then open the row and switch on “{one_by_one}”"
    return path


def turn_on_hint(group_key: str, principal: Any) -> str:
    """One sentence for the user: what to switch, where, and who can switch it."""
    path = where_to_turn_on(group_key)
    if is_admin(principal):
        return f"You can switch this on yourself: {path}."
    roles = _roles(principal)
    for_role = f" for the {roles[0]} role" if roles else ""
    return f"An admin of your institute can switch this on: {path}{for_role}."


def plan_hint(group_key: str) -> str:
    area, _, _ = _place(group_key)
    return (f"“{area}” is not part of your institute's plan, so no setting turns it on. Your account manager can "
            "add it to the plan.")


def disclosure(not_enabled: Iterable[str], not_in_plan: Iterable[str], principal: Any) -> str:
    """Prompt text: what this user cannot use, and the exact direction to give for each (kept short)."""
    rows: List[str] = []
    for key in not_enabled:
        area, level, one_by_one = _place(key)
        item = f"“{area}” → {level}" + (f", then switch on “{one_by_one}”" if one_by_one else "")
        if item not in rows:
            rows.append(item)
    plan = []
    for key in not_in_plan:
        area = _place(key)[0]
        if area not in plan:
            plan.append(area)
    out = ""
    if rows:
        who = ("this user is an admin and can switch it on themselves" if is_admin(principal) else
               "an admin of the institute can switch it on" + (f" for the {_roles(principal)[0]} role"
                                                                if _roles(principal) else ""))
        out += ("Switched off for this user (row on the AI access screen → level to set): " + "; ".join(rows) + ". "
                f"When a request needs one, say you can't do that here yet and that {who}: {SETTINGS_LINK} → "
                "What AI can do → that row → set **In-product assistant** to the level (and switch on the named "
                "capability inside the row when one is given). Name the row exactly. Never just say 'I don't have "
                "access', never pretend it doesn't exist, never claim you did it.\n")
    if plan:
        out += ("Not in this institute's plan: " + ", ".join(f"“{a}”" for a in plan) + ". When a request needs "
                "one, say it isn't part of their plan, so no setting turns it on, and their account manager can add "
                "it.\n")
    return out


def credits_message(principal: Any) -> str:
    if is_admin(principal):
        return ("Your institute's AI credits have run out, so I can't answer this one yet. You can add credits now: "
                f"open {CREDITS_PLACE} and choose **Top up**. Your question stays here; ask again once the credits "
                "are in.")
    return ("Your institute's AI credits have run out, so I can't answer this one yet. An admin of your institute "
            f"can add credits from {CREDITS_PLACE}. Your question stays here; ask again once they have.")


def usage_limit_message(base: Optional[str], principal: Any) -> str:
    text = (base or "You have reached the AI usage limit set for you.").rstrip(". ") + "."
    if is_admin(principal):
        return text + (" You can change the limits under [Settings → AI Settings](/settings?selectedTab=aiSettings) "
                       "→ **AI usage limits**.")
    return text + " An admin of your institute can raise it in the AI settings."
