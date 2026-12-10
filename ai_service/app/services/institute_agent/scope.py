"""
Keeps the institute agent's queries inside ONE institute, whatever SQL the model writes.

The query is not trusted to filter. Before it runs, every table it names is shadowed by a CTE of the
same name that holds only this institute's rows:

    WITH student AS (SELECT * FROM public.student WHERE <belongs to :institute_id>), ...
    SELECT * FROM (<the model's query>) _q

In Postgres a CTE wins over a table of the same name everywhere below it, so a missing, wrong or
always-true filter in the query cannot reach another institute's rows. Two things could step around a
CTE and are refused: schema-qualified names (public.student) and functions that run SQL from a string.

How a table is limited:
- it has an institute_id column: that column
- otherwise PARENTS says which column ties it to a table that is itself limited
- otherwise it is closed: refused in FROM / JOIN, and empty if its name appears anywhere else
Relations are read from the catalog for every query, so a new table is limited or closed from its first day.
"""
from __future__ import annotations

import re
from typing import Any, Dict, List, Optional, Set, Tuple

from sqlalchemy import text

SCHEMA = "public"

#: table -> [(its column, parent table, parent's column)]; any one match is enough. A rule whose table or
#: column does not exist is ignored, which closes the table rather than opening it.
PARENTS: Dict[str, List[Tuple[str, str, str]]] = {
    # people
    "student": [("user_id", "student_session_institute_group_mapping", "user_id"),
                ("user_id", "user_lead_profile", "user_id")],
    # courses and batches
    "package": [("id", "package_institute", "package_id")],
    "package_session": [("package_id", "package", "id")],
    "level": [("id", "package_session", "level_id")],
    "session": [("id", "package_session", "session_id")],
    "faculty_subject_package_session_mapping": [("package_session_id", "package_session", "id")],
    "subject_session": [("session_id", "package_session", "id")],
    "subject": [("id", "subject_session", "subject_id")],
    "subject_module_mapping": [("subject_id", "subject", "id")],
    "modules": [("id", "subject_module_mapping", "module_id")],
    "chapter_package_session_mapping": [("package_session_id", "package_session", "id")],
    "chapter": [("id", "chapter_package_session_mapping", "chapter_id")],
    "module_chapter_mapping": [("chapter_id", "chapter", "id")],
    "chapter_to_slides": [("chapter_id", "chapter", "id")],
    "slide": [("id", "chapter_to_slides", "slide_id")],
    "coding_submissions": [("package_session_id", "package_session", "id")],
    # enrolment and money
    "package_session_learner_invitation_to_payment_option": [("enroll_invite_id", "enroll_invite", "id")],
    "payment_option": [("id", "package_session_learner_invitation_to_payment_option", "payment_option_id")],
    "payment_plan": [("payment_option_id", "payment_option", "id")],
    "payment_plan_regional_price": [("payment_plan_id", "payment_plan", "id")],
    "user_plan": [("enroll_invite_id", "enroll_invite", "id"),
                  ("id", "student_session_institute_group_mapping", "user_plan_id")],
    "payment_log": [("user_plan_id", "user_plan", "id")],
    "payment_log_line_item": [("payment_log_id", "payment_log", "id")],
    "student_fee_allocation_ledger": [("payment_log_id", "payment_log", "id")],
    "invoice_line_item": [("invoice_id", "invoice", "id")],
    "invoice_payment_log_mapping": [("invoice_id", "invoice", "id")],
    "admission_package_course": [("user_plan_id", "user_plan", "id")],
    "referral_mapping": [("user_plan_id", "user_plan", "id")],
    "coupon_enroll_invite": [("enroll_invite_id", "enroll_invite", "id")],
    "coupon_package_session": [("package_session_id", "package_session", "id")],
    "product_page_invite_mapping": [("product_page_id", "product_page", "id")],
    "fee_type": [("cpo_id", "complex_payment_option", "id")],
    "assigned_fee_value": [("fee_type_id", "fee_type", "id")],
    "aft_installments": [("assigned_fee_value_id", "assigned_fee_value", "id")],
    # leads
    "audience_response": [("audience_id", "audience", "id")],
    "enquiry": [("id", "audience_response", "enquiry_id")],
    "applicant": [("id", "audience_response", "applicant_id")],
    "custom_fields": [("id", "institute_custom_fields", "custom_field_id")],
    "custom_field_values": [("source_id", "audience_response", "id"),
                            ("source_id", "student_session_institute_group_mapping", "id")],
    "counselor_pool_audience": [("audience_id", "audience", "id")],
    "counselor_pool_member": [("pool_id", "counselor_pool", "id")],
    "counselor_pool_shift": [("pool_id", "counselor_pool", "id")],
    "counselor_pool_shift_member": [("shift_id", "counselor_pool_shift", "id")],
    # live classes
    "session_schedules": [("session_id", "live_session", "id")],
    "live_session_participants": [("session_id", "live_session", "id")],
    "live_session_instructors": [("session_id", "live_session", "id")],
    "live_session_logs": [("session_id", "live_session", "id")],
    "live_session_notification_config": [("session_id", "live_session", "id")],
    "live_session_content_links": [("session_id", "live_session", "id")],
    "session_guest_registrations": [("session_id", "live_session", "id")],
    "schedule_notifications": [("session_id", "live_session", "id")],
    # automations, doubts, staff
    "workflow_schedule": [("workflow_id", "workflow", "id")],
    "workflow_node_mapping": [("workflow_id", "workflow", "id")],
    "workflow_execution": [("workflow_id", "workflow", "id")],
    "workflow_execution_log": [("workflow_execution_id", "workflow_execution", "id")],
    "workflow_execution_state": [("execution_id", "workflow_execution", "id")],
    "doubt_assignee": [("doubt_id", "doubts", "id")],
    "doubt_activity": [("doubt_id", "doubts", "id")],
    "onboarding_step": [("flow_id", "onboarding_flow", "id")],
    "onboarding_step_instance": [("onboarding_instance_id", "onboarding_instance", "id")],
    "hr_leave_balance": [("employee_id", "hr_employee_profile", "id")],
    "hr_payroll_entry": [("payroll_run_id", "hr_payroll_run", "id")],
}

#: Ways around a CTE: a schema-qualified name, system tables and functions, functions that run SQL given as a
#: string, escaped identifiers, and comments (which could split a name these checks look for).
_AROUND = re.compile(
    rf"\b{SCHEMA}\b\"?\s*\.|\b(pg_\w+|information_schema|current_setting|lo_\w+|\w*_to_xml\w*|ts_stat|ts_rewrite|"
    r"crosstab\w*|connectby|dblink\w*)\b|\bu&[\"']|--|/\*",
    re.I,
)
_WORD = re.compile(r"[A-Za-z_][A-Za-z0-9_$]*")
_USED_AS_TABLE = r"\b(?:from|join|table|only)\s+\(*\s*\"?{name}\b|,\s*(?:lateral\s+)?\"?{name}\"?\s+(?:as\s+)?[a-z_]\w*\s*(?:,|where\b|join\b|left\b|inner\b|on\b|group\b|order\b|limit\b|\)|$)"


class ScopeError(ValueError):
    """The query cannot be kept inside the institute; the message is for the model."""


def relations(db: Any) -> Dict[str, Dict[str, str]]:
    """Every relation of the schema with its linking columns and their types, read fresh from the catalog."""
    rows = db.execute(text(
        "SELECT c.relname, a.attname, format_type(a.atttypid, a.atttypmod) FROM pg_class c "
        "JOIN pg_namespace n ON n.oid = c.relnamespace AND n.nspname = 'public' "
        "JOIN pg_attribute a ON a.attrelid = c.oid AND a.attnum > 0 AND NOT a.attisdropped "
        "WHERE c.relkind IN ('r', 'v', 'm', 'p', 'f')")).fetchall()
    out: Dict[str, Dict[str, str]] = {}
    for table, column, kind in rows:
        out.setdefault(table, {})[column] = kind
    return out


def _is_text(kind: str) -> bool:
    return kind.startswith(("character varying", "text", "character("))


def _col(column: str, kind: str) -> str:
    return f'"{column}"' if _is_text(kind) else f'"{column}"::text'


def predicate(table: str, rel: Dict[str, Dict[str, str]], seen: Tuple[str, ...] = ()) -> Optional[str]:
    """The WHERE that limits a table to the institute, or None when it cannot be limited."""
    cols = rel.get(table)
    if cols is None or table in seen:
        return None
    if table == "institutes":
        return f"{_col('id', cols['id'])} = :institute_id" if "id" in cols else None
    if "institute_id" in cols:
        return f"{_col('institute_id', cols['institute_id'])} = :institute_id"
    ways: List[str] = []
    for column, parent, parent_column in PARENTS.get(table, []):
        if column not in cols or parent_column not in rel.get(parent, {}):
            continue
        inner = predicate(parent, rel, seen + (table,))
        if inner is None:
            continue
        ways.append(f"{_col(column, cols[column])} IN (SELECT {_col(parent_column, rel[parent][parent_column])} "
                    f'FROM {SCHEMA}."{parent}" WHERE {inner})')
    return "(" + " OR ".join(ways) + ")" if ways else None


def check(query: str) -> None:
    """Refuse what could step around the shadowing (needs no database)."""
    hit = _AROUND.search(query)
    if hit:
        raise ScopeError(f"'{hit.group(0).strip()}' is not allowed. Use plain table names without a schema, no comments "
                         "and no system tables or functions; db_tables lists tables and columns.")


def _columns(cols: Dict[str, str], hide: Any) -> str:
    """The shadow's select list: secret columns stay as names but hold NULL, so whole-row forms
    (t::text, to_jsonb(t)) cannot carry them."""
    return ", ".join(f'NULL::{kind} AS "{c}"' if hide(c) else f'"{c}"' for c, kind in cols.items())


def limit_to_institute(query: str, rel: Dict[str, Dict[str, str]], hide: Any = lambda column: False) -> str:
    """The CTEs to put before the query: one per relation whose name appears anywhere in it."""
    check(query)
    if not rel:
        raise ScopeError("the table list could not be read; try again")
    named: Set[str] = {w.lower() for w in _WORD.findall(query)} & set(rel)
    ctes: List[str] = []
    for table in sorted(named):
        where = predicate(table, rel)
        if where is None:
            if re.search(_USED_AS_TABLE.format(name=re.escape(table)), query, re.I):
                raise ScopeError(f"table '{table}' cannot be limited to one institute, so it is closed. Use a related "
                                 "table, or say in staff_note what you could not check.")
            where = "false"
        ctes.append(f'"{table}" AS NOT MATERIALIZED (SELECT {_columns(rel[table], hide)} '
                    f'FROM {SCHEMA}."{table}" WHERE {where})')
    return "WITH " + ", ".join(ctes) + " " if ctes else ""


# ── contact details inside values ─────────────────────────────────────────

_EMAIL = re.compile(r"([A-Za-z0-9])[A-Za-z0-9._%+\-]*@([A-Za-z0-9\-]+(?:\.[A-Za-z0-9\-]+)+)")
_PHONE = re.compile(r"(?<![\w-])(?:\+\d[\d\s-]{7,16}\d|(?:91|0)?[6-9]\d{9})(?![\w-])")


def mask_contacts(value: str) -> str:
    """Hide emails and phone numbers wherever they sit in a value, so renaming a column does not show them.
    The email's domain stays: a misspelt one (gmil.com) explains many 'cannot find my purchase' questions."""
    return _PHONE.sub("[phone hidden]", _EMAIL.sub(r"\1***@\2", value))
