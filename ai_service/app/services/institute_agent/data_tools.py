"""
Read-only access to ONE institute's own data, for the institute agent.

Three tools, all bound to the institute the staff member picked:
- institute_setting(key)   a saved setting, secrets hidden
- db_tables(like)          table and column names, to plan a query
- query_data(sql)          one SELECT; every table in it holds only this institute's rows (scope.py)

Guard rails (this is a staff-only tool, and these keep it honest rather than replace permissions):
- every query runs in a transaction that is read-only and has a statement timeout, both set
  transaction-locally (set_config(..., true)). Nothing is SET on the session: prod pgbouncer pools
  per transaction and a session-level SET leaks to other services.
- the query is never trusted to filter by institute: scope.py replaces each table with this institute's
  rows before it runs, and closes tables that cannot be limited
- one statement, SELECT / WITH only, row cap, cell cap
- secrets (passwords, tokens, keys, OTPs) are refused in the SQL and hidden in results
- contact details (phone, email, address, ids) are hidden in results, by column name and wherever an
  email or phone sits inside a value, because results are sent to the model gateway
"""
from __future__ import annotations

import json
import re
from typing import Any, Callable, Dict, List, Optional

from sqlalchemy import text
from sqlalchemy.orm import Session, sessionmaker

from . import scope

STATEMENT_TIMEOUT_MS = 8000
ROW_CAP = 100
CELL_CAP = 300
RESULT_CAP = 20000

_SECRET = re.compile(r"pass(word|wd)?|secret|token|api[_-]?key|private[_-]?key|credential|otp|signature|access[_-]?key|client[_-]?id|salt|hash", re.I)
_CONTACT = re.compile(r"e?mail|mobile|phone|whatsapp|address|pincode|pin_code|dob|date_of_birth|aadhaa?r|\bpan\b|pan_number|passport|guardian_contact", re.I)
_FORBIDDEN = re.compile(
    r"\b(insert|update|delete|drop|alter|truncate|create|grant|revoke|copy|call|do|vacuum|analyze|set|reset|lock|"
    r"listen|notify|refresh|comment|execute|prepare|deallocate|discard|begin|commit|rollback|savepoint|into)\b"
    r"|pg_sleep|pg_read|pg_ls_|pg_stat_file|lo_import|lo_export|dblink|nextval|setval|pg_terminate|pg_cancel|set_config",
    re.I,
)
_SYSTEM_SCHEMA = re.compile(r"\b(pg_catalog|information_schema|pg_authid|pg_shadow|pg_user|pg_roles)\b", re.I)


def _hidden_at_source(column: str) -> bool:
    return column == "setting_json" or bool(_SECRET.search(column))


def redact(value: Any, depth: int = 0) -> Any:
    """Hide secret-looking keys anywhere inside a JSON value."""
    if depth > 12:
        return "[too deep]"
    if isinstance(value, dict):
        return {k: ("[hidden]" if _SECRET.search(str(k)) and v not in (None, "", False, True) and not isinstance(v, (dict, list))
                    else redact(v, depth + 1)) for k, v in value.items()}
    if isinstance(value, list):
        return [redact(v, depth + 1) for v in value[:200]]
    return value


def _settings(db: Session, institute_id: str) -> Dict[str, Any]:
    row = db.execute(text("SELECT setting_json FROM institutes WHERE id = :id"), {"id": institute_id}).first()
    raw = row[0] if row else None
    if not raw:
        return {}
    try:
        data = json.loads(raw) if isinstance(raw, str) else raw
    except Exception:
        return {}
    setting = data.get("setting") if isinstance(data, dict) else None
    return setting if isinstance(setting, dict) else {}


def snapshot(db: Session, institute_id: str) -> Dict[str, Any]:
    """What the agent is told up front about the institute: who they are, which modules they have,
    and which settings they have saved (values are fetched on demand with institute_setting)."""
    out: Dict[str, Any] = {"institute_id": institute_id}
    row = db.execute(text("SELECT to_jsonb(i) FROM institutes i WHERE i.id = :id"), {"id": institute_id}).first()
    if not row:
        raise ValueError("institute not found")
    info = row[0] if isinstance(row[0], dict) else json.loads(row[0])
    keep = {}
    for k, v in info.items():
        if k == "setting_json" or v in (None, "") or _SECRET.search(k) or _CONTACT.search(k):
            continue
        s = v if isinstance(v, (int, float, bool)) else str(v)
        if isinstance(s, str) and len(s) > 160:
            continue
        keep[k] = s
    out["institute"] = keep
    try:
        mode = db.execute(text("SELECT mode FROM institute_module_policy WHERE institute_id = :id"), {"id": institute_id}).scalar()
        rows = db.execute(text(
            "SELECT key, enabled, expires_at FROM institute_module_entitlement WHERE institute_id = :id ORDER BY key"),
            {"id": institute_id}).all()
        out["modules"] = {
            "mode": mode or "LEGACY",
            "meaning": "LEGACY = nothing is restricted, every module and feature is available. "
                       "MANAGED = only the keys listed as on are available; the Vacademy team switches them.",
            "on": [r[0] for r in rows if r[1]],
            "off": [r[0] for r in rows if not r[1]],
        }
    except Exception:
        db.rollback()
        out["modules"] = {"mode": "unknown"}
    setting = _settings(db, institute_id)
    out["saved_setting_keys"] = sorted(setting.keys())
    return out


def build(session_factory: sessionmaker, institute_id: str) -> Dict[str, Callable[..., str]]:
    def institute_setting(key: str) -> str:
        with session_factory() as db:
            try:
                setting = _settings(db, institute_id)
            finally:
                db.rollback()
        if key not in setting:
            near = [k for k in setting if key.lower().replace("_setting", "") in k.lower()]
            return f"No saved setting '{key}' for this institute (so the platform default applies). Saved keys like it: {near or 'none'}"
        return json.dumps(redact(setting[key]), ensure_ascii=False, default=str)[:RESULT_CAP]

    def db_tables(like: str = "") -> str:
        like = re.sub(r"[^a-zA-Z0-9_%]", "", like or "")
        with session_factory() as db:
            try:
                if "%" not in like:
                    like = f"%{like}%"
                rows = db.execute(text(
                    "SELECT table_name, string_agg(column_name || ' ' || data_type, ', ' ORDER BY ordinal_position) "
                    "FROM information_schema.columns WHERE table_schema = current_schema() AND table_name LIKE :l "
                    "GROUP BY table_name ORDER BY table_name LIMIT 40"), {"l": like.lower()}).all()
                rel = scope.relations(db) if rows else {}
            finally:
                db.rollback()
        if not rows:
            return "no tables match"
        return "\n".join(f"{t}: {cols[:1500]}" if scope.predicate(t, rel) else f"{t}: closed (cannot be limited to one institute)"
                         for t, cols in rows)

    def query_data(sql: str) -> str:
        q = (sql or "").strip().rstrip(";").strip()
        if not re.match(r"^(select|with)\b", q, re.I):
            return "Refused: only one SELECT (or WITH ... SELECT) is allowed."
        if ";" in q:
            return "Refused: one statement only."
        if _FORBIDDEN.search(q) or _SYSTEM_SCHEMA.search(q):
            return "Refused: this is a read-only data tool. Use db_tables to look at table and column names."
        if _SECRET.search(q):
            return "Refused: the query names a secret-looking column (password, token, key, OTP...). Leave it out."
        if re.search(r"setting_json", q, re.I):
            return "Refused: read settings with institute_setting(key), which hides secrets."
        try:
            scope.check(q)
        except scope.ScopeError as e:
            return f"Refused: {e}"
        with session_factory() as db:
            try:
                db.execute(text(
                    "SELECT set_config('transaction_read_only', 'on', true), "
                    f"set_config('statement_timeout', '{STATEMENT_TIMEOUT_MS}', true)"))
                sql_ = f"{scope.limit_to_institute(q, scope.relations(db), _hidden_at_source)}SELECT * FROM ({q}) _q LIMIT {ROW_CAP + 1}"
                res = db.execute(text(sql_), {"institute_id": institute_id} if ":institute_id" in sql_ else {})
                cols = list(res.keys())
                rows = res.fetchall()
            except scope.ScopeError as e:
                return f"Refused: {e}"
            except Exception as e:
                return f"Query failed: {str(getattr(e, 'orig', e))[:500]}"
            finally:
                db.rollback()
        hidden = [c for c in cols if _SECRET.search(c) or _CONTACT.search(c)]
        lines: List[str] = []
        for r in rows[:ROW_CAP]:
            rec = {}
            for c, v in zip(cols, r):
                if c in hidden:
                    rec[c] = "[hidden]" if v not in (None, "") else v
                elif isinstance(v, (dict, list)):
                    rec[c] = scope.mask_contacts(json.dumps(redact(v), ensure_ascii=False, default=str))[:CELL_CAP]
                else:
                    plain = v is None or isinstance(v, (int, float, bool))
                    rec[c] = v if plain and scope.mask_contacts(str(v)) == str(v) else scope.mask_contacts(str(v))[:CELL_CAP]
            lines.append(json.dumps(rec, ensure_ascii=False, default=str))
        note = f"\n... more than {ROW_CAP} rows; aggregate or narrow the query" if len(rows) > ROW_CAP else ""
        hid = f"\n(hidden columns: {', '.join(hidden)})" if hidden else ""
        return (("\n".join(lines))[:RESULT_CAP] or "0 rows") + note + hid

    return {"institute_setting": institute_setting, "db_tables": db_tables, "query_data": query_data}


TOOL_DEFS = [
    {"type": "function", "function": {
        "name": "institute_setting",
        "description": "Read one saved setting of THIS institute by its key (e.g. JOURNEY_STATUS_SETTING). Secrets are hidden. A key that is not saved means the platform default applies.",
        "parameters": {"type": "object", "required": ["key"], "properties": {"key": {"type": "string"}}}}},
    {"type": "function", "function": {
        "name": "db_tables",
        "description": "List tables (and their columns) whose name contains the given text, e.g. 'enrolment_break'. Use before query_data.",
        "parameters": {"type": "object", "properties": {"like": {"type": "string"}}}}},
    {"type": "function", "function": {
        "name": "query_data",
        "description": "Run ONE read-only SELECT on this institute's data in the main platform database. Every table already holds only this institute's rows, so no institute filter is needed (:institute_id is bound if you want it). Use plain table names, no schema prefix, no comments. Max 100 rows, 8 seconds; prefer counts and aggregates. Contact details and secrets come back hidden.",
        "parameters": {"type": "object", "required": ["sql"], "properties": {"sql": {"type": "string"}}}}},
]
