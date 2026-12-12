"""
The action catalogue: every job the assistant can do in the admin portal, each described once.

An action has a `check` (resolve names, read the institute's settings and records, validate, work
out what will happen; changes nothing) and a `perform` (the platform API calls the admin's screen
would make, with the admin's JWT). The model sees the catalogue's descriptions and parameters; the
card shows what `check` worked out; Confirm runs `perform` on what `check` prepared.

Entries are hand-written and verified against the screens' own requests for now. The plan is to
generate them from the code like the capability map, with the same check/perform shape.
"""
from __future__ import annotations

import json
import logging
from dataclasses import dataclass, field
from typing import Any, Awaitable, Callable, Dict, List, Optional

from sqlalchemy import text

logger = logging.getLogger(__name__)


@dataclass
class CheckResult:
    """What a check found. `problems` must be fixed (or asked about) before a card can be shown."""
    problems: List[str] = field(default_factory=list)
    # Things the model should ask the admin, with the choices it found (e.g. extra CSV columns).
    questions: List[Dict[str, Any]] = field(default_factory=list)
    facts: Dict[str, Any] = field(default_factory=dict)  # shown to the model
    summary: str = ""                                     # the card's title line
    details: List[str] = field(default_factory=list)      # the card's lines
    warnings: List[str] = field(default_factory=list)     # highlighted on the card
    prepared: Dict[str, Any] = field(default_factory=dict)  # what perform runs on (stored on the card)
    page: Optional[str] = None                            # where the admin sees the result

    def ready(self) -> bool:
        return not self.problems and bool(self.summary)

    def for_model(self) -> Dict[str, Any]:
        out: Dict[str, Any] = {"ready_to_propose": self.ready()}
        for k in ("problems", "questions", "facts", "details", "warnings"):
            v = getattr(self, k)
            if v:
                out[k] = v
        if self.summary:
            out["would_do"] = self.summary
        if self.page:
            out["page"] = self.page
        return out


class Progress:
    """Reports a background action's progress on its card (no-op when the action runs inline)."""

    def __init__(self, report: Optional[Callable[[Dict[str, Any]], None]] = None):
        self._report = report

    def update(self, step: str, done: Optional[int] = None, total: Optional[int] = None) -> None:
        if self._report is None:
            return
        try:
            self._report({"step": step, "done": done, "total": total})
        except Exception:  # noqa: BLE001 — progress is best-effort, never stops the work
            logger.exception("assistant action progress update failed")


Check = Callable[[Dict[str, Any], Any], Awaitable[CheckResult]]
Perform = Callable[[Dict[str, Any], Any, Progress], Awaitable[Dict[str, Any]]]


@dataclass
class Action:
    id: str
    title: str
    description: str                 # what the model is told: when to use it, what to ask first
    params: Dict[str, Any]           # JSON schema of the action's parameters
    group: str                       # the assistant settings group that allows it (AI access)
    check: Check
    perform: Perform
    module_feature: Optional[str] = None
    background: bool = False         # runs after Confirm as a job with progress on the card
    contacts_people: bool = False    # sends messages; the card says so

    def catalogue_entry(self) -> Dict[str, Any]:
        return {"action": self.id, "title": self.title, "description": self.description, "params": self.params}


ACTIONS: Dict[str, Action] = {}


def register(action: Action) -> Action:
    ACTIONS[action.id] = action
    return action


# ── helpers shared by actions ──────────────────────────────────────────────

def institute_setting(ctx: Any, key: str) -> Optional[Dict[str, Any]]:
    """The `data` of one saved institute setting (None when never saved)."""
    try:
        raw = ctx.db.execute(text("SELECT setting_json FROM institutes WHERE id = :id"),
                             {"id": ctx.principal.institute_id}).scalar()
    except Exception:  # noqa: BLE001
        ctx.db.rollback()
        return None
    if not raw:
        return None
    try:
        data = json.loads(raw) if isinstance(raw, str) else raw
        entry = (data.get("setting") or {}).get(key)
        value = entry.get("data") if isinstance(entry, dict) else None
        return value if isinstance(value, dict) else None
    except Exception:  # noqa: BLE001
        return None


async def api(ctx: Any, method: str, path: str, **kw: Any) -> Any:
    """One admin-core call with the admin's own JWT (the same request their screen makes)."""
    from ..assistant_tool_registry import _admin_core_json

    kw.setdefault("error_detail", True)
    return await _admin_core_json(ctx, method, path, **kw)


def api_failed(data: Any) -> Optional[str]:
    """A short reason when an api() answer is an error, else None."""
    if isinstance(data, dict) and data.get("error"):
        detail = str(data.get("detail") or "")
        try:
            body = json.loads(detail)
            detail = body.get("message") or body.get("ex") or detail
        except Exception:  # noqa: BLE001
            pass
        status = data.get("status")
        return f"{status}: {detail[:300]}" if status else (detail[:300] or str(data.get("error")))
    return None


def load_all() -> None:
    """Import every action module so it registers itself."""
    from . import lead_list, live_class  # noqa: F401
