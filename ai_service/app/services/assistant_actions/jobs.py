"""
Background runs of confirmed actions, with progress on the confirmation card.

Confirm claims the card (PENDING → EXECUTING) and, for a background action, starts a job here and
returns at once. The job writes its progress into the card's metadata while it stays EXECUTING, then
settles the card (EXECUTED / FAILED) and adds the outcome to the chat, exactly as a Confirm that ran
inline does. The panel polls GET .../action/{id} for the progress.

A job that dies with its pod leaves the card EXECUTING; the status endpoint reports it as stopped
once its progress is older than STALE_SECONDS.
"""
from __future__ import annotations

import asyncio
import json
import logging
import threading
from datetime import datetime, timezone
from typing import Any, Dict, Optional

from sqlalchemy import text

logger = logging.getLogger(__name__)

STALE_SECONDS = 10 * 60

_CARD_SQL = ("SELECT id, metadata FROM chat_messages WHERE session_id = :sid AND message_type = 'pending_action' "
             "AND metadata->>'nonce' = :nonce LIMIT 1")


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


def report_progress(db: Any, session_id: str, nonce: str, progress: Dict[str, Any]) -> None:
    db.execute(text(
        "UPDATE chat_messages SET metadata = jsonb_set(metadata, '{progress}', CAST(:p AS jsonb)) "
        "WHERE session_id = :sid AND message_type = 'pending_action' AND metadata->>'nonce' = :nonce "
        "AND metadata->>'status' = 'EXECUTING'"),
        {"p": json.dumps({**progress, "updated_at": _now()}), "sid": session_id, "nonce": nonce})
    db.commit()


def settle(db: Any, session_id: str, nonce: str, ok: bool, message: str, decided_by: str,
           detail: Any = None) -> bool:
    """Move the card EXECUTING → EXECUTED/FAILED and add the outcome to the chat. False when already settled."""
    from ...repositories.chat_message_repository import ChatMessageRepository

    row = db.execute(text(_CARD_SQL), {"sid": session_id, "nonce": nonce}).first()
    if row is None:
        return False
    meta = dict(row[1] or {})
    if meta.get("status") != "EXECUTING":
        return False
    meta.update(status="EXECUTED" if ok else "FAILED", decided_by=decided_by, finished_at=_now(),
                outcome_message=message, backend_result=str(detail)[:400] if detail is not None else None)
    prog = dict(meta.get("progress") or {})
    prog.update(step="Done" if ok else "Stopped", updated_at=_now())
    meta["progress"] = prog
    moved = db.execute(text(
        "UPDATE chat_messages SET metadata = CAST(:m AS jsonb) WHERE id = :id AND metadata->>'status' = 'EXECUTING' "
        "RETURNING id"), {"m": json.dumps(meta, default=str), "id": row[0]}).first()
    db.commit()
    if moved is None:
        return False
    ChatMessageRepository(db).create_message(
        session_id=session_id, message_type="assistant",
        content=("✅ " if ok else "❌ ") + message,
        metadata={"action_id": nonce, "action_status": meta["status"]},
    )
    return True


def card_status(db: Any, session_id: str, nonce: str) -> Optional[Dict[str, Any]]:
    """What the panel shows while polling: status, progress and, once settled, the outcome."""
    row = db.execute(text(_CARD_SQL), {"sid": session_id, "nonce": nonce}).first()
    if row is None:
        return None
    meta = dict(row[1] or {})
    status = str(meta.get("status") or "").lower()
    progress = meta.get("progress") or None
    if status == "executing" and isinstance(progress, dict):
        try:
            age = (datetime.now(timezone.utc) - datetime.fromisoformat(progress.get("updated_at"))).total_seconds()
            if age > STALE_SECONDS:
                status = "stalled"
        except (TypeError, ValueError):
            pass
    out: Dict[str, Any] = {"status": status, "progress": progress}
    if meta.get("outcome_message"):
        out["message"] = ("✅ " if status == "executed" else "❌ ") + str(meta["outcome_message"])
    if status == "executed" and meta.get("page"):
        out["page"] = meta["page"]
    return out


def start(action: Any, prep: Dict[str, Any], *, principal: Any, bearer_token: Optional[str], session_id: str,
          nonce: str) -> None:
    """Run `action.perform` on its own thread, DB session and event loop."""
    from ...db import get_sessionmaker
    from ..assistant_tool_registry import ToolContext
    from .catalogue import Progress

    def run() -> None:
        factory = get_sessionmaker()

        async def go() -> Dict[str, Any]:
            with factory() as db:
                ctx = ToolContext(db=db, principal=principal, keys=(), bearer_token=bearer_token, session_id=session_id)

                def report(p: Dict[str, Any]) -> None:
                    with factory() as pdb:
                        report_progress(pdb, session_id, nonce, p)

                return await action.perform(prep, ctx, Progress(report))

        try:
            with factory() as db:
                report_progress(db, session_id, nonce, {"step": "Starting", "done": None, "total": None})
            result = asyncio.run(go())
            ok, message = bool(result.get("ok")), str(result.get("message") or "Done.")
            detail = result.get("detail")
        except Exception as e:  # noqa: BLE001
            logger.exception("assistant action %s failed in the background", action.id)
            ok, message, detail = False, ("Something went wrong while doing this, so it may be partly done. Check the "
                                          "page before asking again."), str(e)[:300]
        try:
            with factory() as db:
                settle(db, session_id, nonce, ok, message, principal.user_id, detail)
        except Exception:  # noqa: BLE001
            logger.exception("assistant action %s: could not settle card %s", action.id, nonce)

    threading.Thread(target=run, name=f"assistant-action-{nonce[:8]}", daemon=True).start()
