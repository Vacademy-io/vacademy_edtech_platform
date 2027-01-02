"""Per-step token ledger for one copy check (diagnostics, never billing).

The grader already totals every model call a copy makes, for billing. This
module records WHERE those tokens went - vision read, locate, grading,
escalations, repairs, deduction re-checks ... - plus how much of the input the
gateway served from its prompt cache, so the cost per page can be broken down
and every cost change measured against the same numbers.

Where it lands:
- one log line per copy, "copy-check token ledger <job_id> {...}", for every
  outcome (billed, free, failed);
- for a billed copy, the `metadata` column of that copy's ai_token_usage row
  (request_type 'evaluation', request_id = job_id), as
  {"copy_check_ledger": {...}}. Best effort: written after the charge, only
  into an empty metadata, and a failure here never touches the evaluation or
  the charge.

Query (admin_core_service):
    SELECT request_id, metadata::jsonb -> 'copy_check_ledger'
    FROM ai_token_usage
    WHERE request_type = 'evaluation' AND metadata LIKE '{"copy_check_ledger"%';
"""

from __future__ import annotations

import json
import logging
from typing import Any, Optional

logger = logging.getLogger(__name__)

LEDGER_VERSION = 1

_SAVE_SQL = (
    "UPDATE ai_token_usage SET metadata = :meta "
    "WHERE request_id = :request_id AND request_type = 'evaluation' "
    "AND (metadata IS NULL OR metadata = '')"
)


def sink(grader: Any, stage: str) -> Any:
    """`grader.sink(stage)`, or the grader itself for a grader without a
    ledger (test doubles) - the call is then counted, just not labelled."""
    make = getattr(grader, "sink", None)
    return make(stage) if callable(make) else grader


def build(
    grader: Any,
    *,
    lane: str,
    outcome: str,
    pages: Optional[int] = None,
    questions: Optional[int] = None,
    model: Optional[str] = None,
) -> dict[str, Any]:
    """The ledger for one copy: per-step counts plus totals."""
    try:
        stages = grader.stage_ledger()
    except Exception:  # noqa: BLE001 - a grader without a ledger (tests, fakes)
        stages = {}
    totals = {"calls": 0, "prompt": 0, "cached": 0, "completion": 0, "reasoning": 0}
    for row in stages.values():
        for key in totals:
            totals[key] += int(row.get(key) or 0)
    return {
        "v": LEDGER_VERSION,
        "lane": lane,
        "outcome": outcome,
        "pages": pages,
        "questions": questions,
        "model": model,
        "totals": totals,
        "stages": stages,
    }


def record(job_id: str, ledger: dict[str, Any], *, save: bool) -> None:
    """Log the ledger; when `save`, also put it on the copy's usage row.
    Never raises."""
    try:
        logger.info("copy-check token ledger %s %s", job_id, json.dumps(ledger, sort_keys=True))
    except Exception:  # noqa: BLE001
        return
    if not save or not job_id:
        return
    try:
        from sqlalchemy import text

        from ...db import db_session

        with db_session() as db:
            db.execute(text(_SAVE_SQL), {
                "meta": json.dumps({"copy_check_ledger": ledger}),
                "request_id": job_id,
            })
    except Exception as exc:  # noqa: BLE001
        logger.warning("copy-check %s: token ledger not saved: %s", job_id, exc)
