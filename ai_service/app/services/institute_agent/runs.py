"""
Runs of the institute agent: the log table, and the worker thread that answers a question.

A question takes one to three minutes, longer than a request may stay open, so asking returns a run
id at once and the page polls it. State lives in the database, so either pod can answer the poll.
A run whose pod went away (deploy) shows as interrupted after STALE_SECONDS.
"""
from __future__ import annotations

import json
import logging
import threading
import uuid
from typing import Any, Dict, List, Optional

from sqlalchemy import text
from sqlalchemy.orm import Session

from ...db import get_sessionmaker
from . import code_store, code_tools, data_tools, loop, prompts

logger = logging.getLogger(__name__)

STALE_SECONDS = 15 * 60
MAX_PARALLEL = 2  # per pod
_slots = threading.Semaphore(MAX_PARALLEL)
_schema_ready = False
_schema_lock = threading.Lock()

_ENSURE = [
    """
    CREATE TABLE IF NOT EXISTS institute_agent_runs (
        id             VARCHAR(36) PRIMARY KEY,
        institute_id   VARCHAR(255) NOT NULL,
        institute_name VARCHAR(255),
        question       TEXT NOT NULL,
        route          VARCHAR(500),
        status         VARCHAR(16) NOT NULL DEFAULT 'queued',
        outcome        VARCHAR(32),
        result         JSONB,
        trace          JSONB,
        error          TEXT,
        model          VARCHAR(80),
        cost_usd       NUMERIC(12, 5),
        seconds        INTEGER,
        turns          INTEGER,
        asked_by       VARCHAR(255),
        asked_by_name  VARCHAR(255),
        feedback       VARCHAR(16),
        feedback_note  TEXT,
        feedback_by    VARCHAR(255),
        created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
        started_at     TIMESTAMPTZ,
        finished_at    TIMESTAMPTZ
    )
    """,
    "CREATE INDEX IF NOT EXISTS idx_institute_agent_runs_created ON institute_agent_runs (created_at DESC)",
    "CREATE INDEX IF NOT EXISTS idx_institute_agent_runs_institute ON institute_agent_runs (institute_id, created_at DESC)",
    """
    CREATE TABLE IF NOT EXISTS institute_agent_profiles (
        institute_id VARCHAR(255) PRIMARY KEY,
        business     TEXT,
        commercial   TEXT,
        notes        TEXT,
        updated_by   VARCHAR(255),
        updated_at   TIMESTAMPTZ NOT NULL DEFAULT now()
    )
    """,
]

_COLS = (
    "id, institute_id, institute_name, question, route, status, outcome, result, trace, error, model, cost_usd, "
    "seconds, turns, asked_by, asked_by_name, feedback, feedback_note, feedback_by, created_at, started_at, finished_at"
)


def ensure_schema(db: Session) -> None:
    global _schema_ready
    if _schema_ready:
        return
    with _schema_lock:
        if _schema_ready:
            return
        for stmt in _ENSURE:
            db.execute(text(stmt))
        db.commit()
        _schema_ready = True


def _row(r: Any, full: bool = True) -> Dict[str, Any]:
    d = dict(r._mapping)
    for k in ("result", "trace"):
        if isinstance(d.get(k), str):
            try:
                d[k] = json.loads(d[k])
            except Exception:
                pass
    if d.get("cost_usd") is not None:
        d["cost_usd"] = float(d["cost_usd"])
    if not full:
        d.pop("trace", None)
        res = d.pop("result", None) or {}
        d["answer_preview"] = (res.get("answer") or "")[:240] if isinstance(res, dict) else ""
        d["gap_title"] = ((res.get("gap_ticket") or {}).get("title") if isinstance(res, dict) else None)
    return d


_STALE_SQL = (
    "UPDATE institute_agent_runs SET status = 'error', error = 'Interrupted (the service restarted). Ask again.', "
    "finished_at = now() WHERE status IN ('queued', 'running') "
    f"AND created_at < now() - interval '{STALE_SECONDS} seconds'"
)


def get_run(db: Session, run_id: str) -> Optional[Dict[str, Any]]:
    ensure_schema(db)
    db.execute(text(_STALE_SQL))
    db.commit()
    r = db.execute(text(f"SELECT {_COLS} FROM institute_agent_runs WHERE id = :id"), {"id": run_id}).first()
    return _row(r) if r else None


def list_runs(db: Session, institute_id: Optional[str], outcome: Optional[str], feedback: Optional[str],
              limit: int, offset: int) -> Dict[str, Any]:
    ensure_schema(db)
    db.execute(text(_STALE_SQL))
    db.commit()
    where, params = ["1 = 1"], {"limit": limit, "offset": offset}
    if institute_id:
        where.append("institute_id = :iid")
        params["iid"] = institute_id
    scope = " AND ".join(where)
    counts = {r[0] or "none": r[1] for r in db.execute(text(
        f"SELECT COALESCE(outcome, status), count(*) FROM institute_agent_runs WHERE {scope} GROUP BY 1"), params).all()}
    fb = {r[0] or "unmarked": r[1] for r in db.execute(text(
        f"SELECT feedback, count(*) FROM institute_agent_runs WHERE {scope} AND status = 'done' GROUP BY 1"), params).all()}
    if outcome:
        where.append("COALESCE(outcome, status) = :outcome")
        params["outcome"] = outcome
    if feedback:
        where.append("feedback IS NULL" if feedback == "unmarked" else "feedback = :fb")
        if feedback != "unmarked":
            params["fb"] = feedback
    rows = db.execute(text(
        f"SELECT {_COLS} FROM institute_agent_runs WHERE {' AND '.join(where)} "
        "ORDER BY created_at DESC LIMIT :limit OFFSET :offset"), params).all()
    return {"runs": [_row(r, full=False) for r in rows], "by_outcome": counts, "by_feedback": fb}


def set_feedback(db: Session, run_id: str, verdict: Optional[str], note: Optional[str], by: str) -> bool:
    ensure_schema(db)
    n = db.execute(text(
        "UPDATE institute_agent_runs SET feedback = :v, feedback_note = :n, feedback_by = :by WHERE id = :id"),
        {"v": verdict, "n": (note or None), "by": by, "id": run_id}).rowcount
    db.commit()
    return bool(n)


def get_profile(db: Session, institute_id: str) -> Dict[str, Any]:
    ensure_schema(db)
    r = db.execute(text(
        "SELECT business, commercial, notes, updated_by, updated_at FROM institute_agent_profiles WHERE institute_id = :id"),
        {"id": institute_id}).first()
    return dict(r._mapping) if r else {"business": None, "commercial": None, "notes": None, "updated_by": None, "updated_at": None}


def save_profile(db: Session, institute_id: str, business: Optional[str], commercial: Optional[str],
                 notes: Optional[str], by: str) -> None:
    ensure_schema(db)
    db.execute(text(
        "INSERT INTO institute_agent_profiles (institute_id, business, commercial, notes, updated_by, updated_at) "
        "VALUES (:id, :b, :c, :n, :by, now()) ON CONFLICT (institute_id) DO UPDATE SET "
        "business = EXCLUDED.business, commercial = EXCLUDED.commercial, notes = EXCLUDED.notes, "
        "updated_by = EXCLUDED.updated_by, updated_at = now()"),
        {"id": institute_id, "b": business or None, "c": commercial or None, "n": notes or None, "by": by})
    db.commit()


def start_run(db: Session, institute_id: str, question: str, route: Optional[str], by_id: str, by_name: Optional[str]) -> str:
    ensure_schema(db)
    name = db.execute(text("SELECT name FROM institutes WHERE id = :id"), {"id": institute_id}).scalar()
    if name is None:
        raise ValueError("institute not found")
    run_id = str(uuid.uuid4())
    db.execute(text(
        "INSERT INTO institute_agent_runs (id, institute_id, institute_name, question, route, status, asked_by, asked_by_name) "
        "VALUES (:id, :iid, :iname, :q, :route, 'queued', :by, :byname)"),
        {"id": run_id, "iid": institute_id, "iname": name, "q": question, "route": route or None, "by": by_id, "byname": by_name})
    db.commit()
    threading.Thread(target=_work, args=(run_id, institute_id, question, route), name=f"institute-agent-{run_id[:8]}", daemon=True).start()
    return run_id


def _finish(run_id: str, fields: Dict[str, Any]) -> None:
    with get_sessionmaker()() as db:
        sets = ", ".join(f"{k} = :{k}" for k in fields)
        db.execute(text(f"UPDATE institute_agent_runs SET {sets}, finished_at = now() WHERE id = :id"), {**fields, "id": run_id})
        db.commit()


def _work(run_id: str, institute_id: str, question: str, route: Optional[str]) -> None:
    factory = get_sessionmaker()
    with _slots:
        try:
            with factory() as db:
                db.execute(text("UPDATE institute_agent_runs SET status = 'running', started_at = now() WHERE id = :id"), {"id": run_id})
                db.commit()
                snap = data_tools.snapshot(db, institute_id)
                profile = get_profile(db, institute_id)
                db.rollback()
            code = code_store.ensure_code()
            tools = {**code_tools.build(code, code_store.MAP_DIR), **data_tools.build(factory, institute_id)}
            out = loop.run(
                prompts.SYSTEM,
                prompts.build_prompt(snap, {k: profile.get(k) for k in ("business", "commercial", "notes")}, question, route),
                prompts.RESULT_SCHEMA, tools, code_tools.TOOL_DEFS + data_tools.TOOL_DEFS,
            )
            res = out.get("result")
            ok = isinstance(res, dict) and res.get("outcome") in prompts.OUTCOMES and res.get("answer")
            _finish(run_id, {
                "status": "done" if ok else "error",
                "outcome": res.get("outcome") if ok else None,
                "result": json.dumps(res, ensure_ascii=False) if isinstance(res, dict) else None,
                "trace": json.dumps(out.get("trace") or [], ensure_ascii=False),
                "error": None if ok else (out.get("error") or "the model's result was incomplete"),
                "model": out.get("model"), "cost_usd": out.get("cost_usd"), "seconds": out.get("seconds"), "turns": out.get("turns"),
            })
        except Exception as e:
            logger.exception("institute agent run %s failed", run_id)
            try:
                _finish(run_id, {"status": "error", "error": str(e)[:1000]})
            except Exception:
                logger.exception("institute agent run %s: could not record the failure", run_id)
