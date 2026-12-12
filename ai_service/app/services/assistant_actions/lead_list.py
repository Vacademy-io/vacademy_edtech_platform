"""
Lead list actions: add custom fields to a list, and import a CSV the admin attached into a list.

Both use the same APIs as the lead list screens:
- fields:  GET/POST /admin-core-service/common/custom-fields/feature-fields (type AUDIENCE_FORM). The
           POST takes the list's COMPLETE field set (a field left out is removed), so we send what the
           GET returned plus the new fields, and read it back to prove nothing was lost.
- leads:   POST /admin-core-service/v1/audience/lead/bulk-submit, the request the CSV import dialog
           (LeadBulkImportDialog) sends, in batches; same row shape and the same column matching.
"""
from __future__ import annotations

import json
import re
from typing import Any, Dict, List, Optional, Tuple

from sqlalchemy import text

from . import attachments
from .catalogue import Action, CheckResult, Progress, api, api_failed, register

FIELDS_PATH = "/admin-core-service/common/custom-fields/feature-fields"
BULK_PATH = "/admin-core-service/v1/audience/lead/bulk-submit"
BATCH_SIZE = 500
FIELD_TYPES = ("TEXT", "NUMBER", "DROPDOWN", "DATE", "EMAIL", "PHONE")
LIST_PAGE = "/audience-manager/list"

_LIST_SQL = """
SELECT id, campaign_name, status FROM audience
WHERE institute_id = :inst AND COALESCE(status, 'ACTIVE') <> 'DELETED'
  AND (id = :ref OR lower(campaign_name) = lower(:ref))
ORDER BY (id = :ref) DESC LIMIT 2
"""

_FIELDS_SQL = """
SELECT cf.id, cf.field_key, cf.field_name, cf.field_type, cf.config,
       COALESCE(icf.is_mandatory, cf.is_mandatory, FALSE) AS mandatory
FROM institute_custom_fields icf
JOIN custom_fields cf ON cf.id = icf.custom_field_id
WHERE icf.institute_id = :inst AND icf.type = 'AUDIENCE_FORM' AND icf.type_id = :aid
  AND COALESCE(icf.status, 'ACTIVE') = 'ACTIVE' AND COALESCE(cf.status, 'ACTIVE') = 'ACTIVE'
ORDER BY COALESCE(icf.individual_order, cf.form_order), cf.form_order
"""


def _norm(s: Any) -> str:
    """The import dialog's header matching: lower case, spaces / _ / - removed."""
    return re.sub(r"[\s_\-]+", "", str(s or "").strip().lower())


def _kind(field: Dict[str, Any]) -> Optional[str]:
    """email / phone / name for the contact fields (the dialog's rule), else None."""
    key, name = str(field.get("key") or "").lower(), str(field.get("label") or "").lower()
    if "email" in key or "email" in name:
        return "email"
    if any(w in key or w in name for w in ("phone", "mobile")):
        return "phone"
    if "full_name" in key or "fullname" in key or "full name" in name or "name" in name:
        return "name"
    return None


def _mobile(v: str) -> str:
    """The dialog's normalizeMobile: drop a trailing '.0' (a number column from Excel) and separators."""
    return re.sub(r"[\s\-()]", "", re.sub(r"\.0+$", "", v.strip()))


def _valid_email(v: str) -> bool:
    return bool(re.fullmatch(r"[^\s@]+@[^\s@]+\.[^\s@]+", v))


def _valid_mobile(v: str) -> bool:
    return bool(re.fullmatch(r"\+?[0-9]{7,15}", v.replace(" ", "").replace("-", "")))


def resolve_list(ctx: Any, ref: Any) -> Tuple[Optional[Dict[str, Any]], Optional[str]]:
    ref = str(ref or "").strip()
    if not ref:
        return None, "Say which lead list (its name)."
    rows = ctx.db.execute(text(_LIST_SQL), {"inst": ctx.principal.institute_id, "ref": ref}).mappings().all()
    if not rows:
        return None, f"There is no lead list called '{ref[:80]}' in this institute. Ask the admin which list they mean."
    return dict(rows[0]), None


def list_fields(ctx: Any, list_id: str) -> List[Dict[str, Any]]:
    out = []
    for r in ctx.db.execute(text(_FIELDS_SQL), {"inst": ctx.principal.institute_id, "aid": list_id}).mappings():
        out.append({"field_id": r["id"], "key": r["field_key"] or "", "label": r["field_name"] or r["field_key"] or "",
                    "type": str(r["field_type"] or "TEXT").upper(), "mandatory": bool(r["mandatory"])})
    return out


def list_page(lst: Dict[str, Any]) -> str:
    return LIST_PAGE


# ── add custom fields ─────────────────────────────────────────────────────

def _new_fields(params: Dict[str, Any]) -> Tuple[List[Dict[str, Any]], List[str]]:
    out, problems = [], []
    raw = params.get("fields")
    if not isinstance(raw, list) or not raw:
        return [], ["Give the fields to add: fields = [{name, type}]."]
    for f in raw[:20]:
        if not isinstance(f, dict):
            problems.append("Each field is {name, type, options?}.")
            continue
        name = " ".join(str(f.get("name") or "").split())[:80]
        ftype = str(f.get("type") or "TEXT").upper()
        if ftype == "TEXTFIELD":
            ftype = "TEXT"
        if not name:
            problems.append("A field has no name.")
            continue
        if ftype not in FIELD_TYPES:
            problems.append(f"'{name}': type must be one of {', '.join(FIELD_TYPES)}.")
            continue
        options = [" ".join(str(o).split())[:80] for o in (f.get("options") or []) if str(o).strip()]
        if ftype == "DROPDOWN" and not options:
            problems.append(f"'{name}' is a dropdown: give its options.")
            continue
        out.append({"name": name, "type": ftype, "options": list(dict.fromkeys(options))[:100]})
    return out, problems


async def check_add_fields(params: Dict[str, Any], ctx: Any) -> CheckResult:
    res = CheckResult(page=LIST_PAGE)
    lst, problem = resolve_list(ctx, params.get("list") or params.get("list_id"))
    if problem:
        res.problems.append(problem)
        return res
    existing = list_fields(ctx, lst["id"])
    new, problems = _new_fields(params)
    res.problems += problems
    taken = {_norm(f["label"]) for f in existing} | {_norm(f["key"]) for f in existing}
    for f in list(new):
        if _norm(f["name"]) in taken:
            res.problems.append(f"The list already has a field called '{f['name']}'.")
            new.remove(f)
    if len({_norm(f["name"]) for f in new}) != len(new):
        res.problems.append("Two of the new fields have the same name.")
    res.facts = {"list": lst["campaign_name"], "existing_fields": [f["label"] for f in existing]}
    if res.problems or not new:
        return res
    res.summary = f"Add {len(new)} field{'s' if len(new) > 1 else ''} to the lead list '{lst['campaign_name']}'"
    res.details = [f"{f['name']} ({f['type'].lower()}" + (f": {', '.join(f['options'][:8])}" if f["options"] else "") + ")"
                   for f in new]
    res.details.append(f"The list's {len(existing)} existing fields stay as they are.")
    res.prepared = {"list_id": lst["id"], "list_name": lst["campaign_name"], "fields": new}
    return res


async def perform_add_fields(prep: Dict[str, Any], ctx: Any, progress: Progress) -> Dict[str, Any]:
    inst, list_id = ctx.principal.institute_id, prep["list_id"]
    q = {"instituteId": inst, "type": "AUDIENCE_FORM", "typeId": list_id}
    current = await api(ctx, "GET", FIELDS_PATH, params=q)
    if api_failed(current) or not isinstance(current, list):
        return {"ok": False, "message": "Could not read the list's current fields, so nothing was changed. "
                                        f"({api_failed(current) or 'unexpected answer'})"}
    before = {str((d.get("custom_field") or {}).get("id") or d.get("field_id")) for d in current}
    names_before = {_norm((d.get("custom_field") or {}).get("fieldName")) for d in current}
    if any(_norm(f["name"]) in names_before for f in prep["fields"]):
        return {"ok": False, "message": "One of these fields was added to the list meanwhile. Nothing was changed; "
                                        "ask me again to see the list as it is now."}
    order = max([int(d.get("individual_order") or 0) for d in current] + [len(current)])
    body = list(current)
    for i, f in enumerate(prep["fields"], start=1):
        cf: Dict[str, Any] = {"fieldName": f["name"], "fieldType": f["type"], "isMandatory": False,
                              "formOrder": order + i}
        if f["options"]:
            cf["config"] = json.dumps([{"id": n, "value": o, "label": o} for n, o in enumerate(f["options"], start=1)])
        body.append({"custom_field": cf, "is_mandatory": False, "individual_order": order + i, "status": "ACTIVE"})
    saved = await api(ctx, "POST", FIELDS_PATH, params=q, body=body)
    if api_failed(saved):
        return {"ok": False, "message": f"The platform refused the change: {api_failed(saved)}. Nothing was changed."}
    after = await api(ctx, "GET", FIELDS_PATH, params=q)
    if api_failed(after) or not isinstance(after, list):
        return {"ok": True, "message": "Fields added, but I could not read the list back to double-check it. "
                                       f"Please look at it on [Lead lists]({LIST_PAGE})."}
    after_ids = {str((d.get("custom_field") or {}).get("id") or d.get("field_id")) for d in after}
    after_names = {_norm((d.get("custom_field") or {}).get("fieldName")) for d in after}
    lost = before - after_ids
    missing = [f["name"] for f in prep["fields"] if _norm(f["name"]) not in after_names]
    if lost or missing:
        return {"ok": False, "message": (
            "The fields were sent but the list does not look right afterwards"
            + (f": {len(lost)} existing field(s) are no longer on it" if lost else "")
            + (f"; not added: {', '.join(missing)}" if missing else "")
            + f". Please check the list's form on [Lead lists]({LIST_PAGE}) and tell the Vacademy team.")}
    return {"ok": True, "message": (f"Added {', '.join(f['name'] for f in prep['fields'])} to '{prep['list_name']}'. "
                                    f"It now has {len(after)} fields; none of the old ones changed.")}


register(Action(
    id="lead_list.add_fields",
    title="Add custom fields to a lead list",
    description=("Adds new questions (custom fields) to a lead list's form, e.g. before importing a CSV whose extra "
                 "columns the admin wants to keep. Ask the admin which columns to keep as fields and confirm each "
                 "field's type; for a dropdown, offer the distinct values seen in the file as options."),
    params={"type": "object", "required": ["list", "fields"], "properties": {
        "list": {"type": "string", "description": "The lead list's name (or id)."},
        "fields": {"type": "array", "items": {"type": "object", "required": ["name", "type"], "properties": {
            "name": {"type": "string"}, "type": {"enum": list(FIELD_TYPES)},
            "options": {"type": "array", "items": {"type": "string"}}}}}}},
    group="audience_forms_edits",
    module_feature="crm.leads",
    check=check_add_fields,
    perform=perform_add_fields,
))


# ── import a CSV into a list ──────────────────────────────────────────────

def _mapping(columns: List[str], fields: List[Dict[str, Any]], overrides: Any) -> Tuple[Dict[str, str], List[str], List[str]]:
    """({column: field_id}, problems, columns left unmatched). Overrides: {column: field label | 'skip'}."""
    by_norm: Dict[str, Dict[str, Any]] = {}
    for f in fields:
        by_norm.setdefault(_norm(f["label"]), f)
        if f["key"]:
            by_norm.setdefault(_norm(f["key"]), f)
    mapping, problems, unmatched = {}, [], []
    over = overrides if isinstance(overrides, dict) else {}
    for col in columns:
        choice = over.get(col)
        if isinstance(choice, str) and choice.strip().lower() == "skip":
            continue
        if isinstance(choice, str) and choice.strip():
            f = by_norm.get(_norm(choice))
            if f is None:
                problems.append(f"Column '{col}' was mapped to '{choice}', which is not a field of this list.")
            else:
                mapping[col] = f["field_id"]
            continue
        f = by_norm.get(_norm(col))
        if f is not None:
            mapping[col] = f["field_id"]
        else:
            unmatched.append(col)
    # Contact columns by meaning: "Phone" or "Mobile no" fills the list's only phone field even when it is
    # called "Phone Number" (the import screen needs the exact name; found in the live test 2026-12-07).
    for col in list(unmatched):
        kind = _kind({"key": col, "label": col})
        if kind is None:
            continue
        free = [f for f in fields if _kind(f) == kind and f["field_id"] not in mapping.values()]
        if len(free) == 1:
            mapping[col] = free[0]["field_id"]
            unmatched.remove(col)
    if len(set(mapping.values())) != len(mapping):
        problems.append("Two columns are matched to the same field; map one of them to 'skip'.")
    return mapping, problems, unmatched


def _rows(att: Dict[str, Any], mapping: Dict[str, str], fields: List[Dict[str, Any]]) -> Tuple[List[Dict[str, Any]], Dict[str, Any]]:
    """Rows ready to send, plus the counts and examples of what was left out and why."""
    by_id = {f["field_id"]: f for f in fields}
    kinds = {col: _kind(by_id[fid]) for col, fid in mapping.items()}
    mandatory_cols = [col for col, fid in mapping.items() if by_id[fid]["mandatory"]]
    seen_phone, seen_email = set(), set()
    good: List[Dict[str, Any]] = []
    skipped = {"invalid": 0, "duplicate_in_file": 0, "no_contact": 0, "examples": []}
    for idx, raw in enumerate(att["rows"]):
        line = idx + 2  # the header is line 1
        values = {col: str(raw.get(col) or "").strip() for col in mapping}
        email = next((values[c] for c in mapping if kinds[c] == "email" and values[c]), "")
        phone = next((_mobile(values[c]) for c in mapping if kinds[c] == "phone" and values[c]), "")
        name = next((values[c] for c in mapping if kinds[c] == "name" and values[c]), "")
        errors = [f"{c} is empty" for c in mandatory_cols if not values[c]]
        if email and not _valid_email(email):
            errors.append(f"email '{email[:40]}' is not valid")
        if phone and not _valid_mobile(phone):
            errors.append(f"phone '{phone[:20]}' is not valid")
        if errors:
            skipped["invalid"] += 1
            if len(skipped["examples"]) < 8:
                skipped["examples"].append(f"line {line}: {'; '.join(errors)}")
            continue
        if not email and not phone:
            skipped["no_contact"] += 1
            if len(skipped["examples"]) < 8:
                skipped["examples"].append(f"line {line}: no phone and no email")
            continue
        p10 = re.sub(r"\D", "", phone)[-10:] if phone else ""
        if (p10 and p10 in seen_phone) or (email and email.lower() in seen_email):
            skipped["duplicate_in_file"] += 1
            continue
        if p10:
            seen_phone.add(p10)
        if email:
            seen_email.add(email.lower())
        cfv = {}
        for c, fid in mapping.items():
            if values[c]:
                cfv[fid] = phone if kinds[c] == "phone" else values[c]
        good.append({"line": line, "custom_field_values": cfv, "email": email, "phone": phone, "name": name})
    return good, skipped


async def check_import(params: Dict[str, Any], ctx: Any) -> CheckResult:
    from . import catalogue  # noqa: F401

    res = CheckResult(page=LIST_PAGE)
    att = attachments.load(ctx.db, str(params.get("attachment_id") or ""), session_id=ctx.session_id,
                           institute_id=ctx.principal.institute_id)
    if att is None:
        res.problems.append("No attached file with that attachment_id in this chat. Ask the admin to attach the CSV.")
        return res
    lst, problem = resolve_list(ctx, params.get("list") or params.get("list_id"))
    if problem:
        res.problems.append(problem)
        return res
    if str(lst.get("status") or "ACTIVE").upper() != "ACTIVE":
        res.problems.append(f"The list '{lst['campaign_name']}' is {str(lst['status']).lower()}; leads can only be added "
                            "to an active list.")
        return res
    fields = list_fields(ctx, lst["id"])
    mapping, problems, unmatched = _mapping(att["columns"], fields, params.get("column_map"))
    res.problems += problems
    by_id = {f["field_id"]: f for f in fields}
    mapped_ids = set(mapping.values())
    missing_mandatory = [f["label"] for f in fields if f["mandatory"] and f["field_id"] not in mapped_ids]
    if missing_mandatory:
        res.problems.append("The file has no column for the list's required field(s): " + ", ".join(missing_mandatory)
                            + ". Ask the admin which column holds it (column_map), or to add the column.")
    if not any(_kind(by_id[fid]) in ("phone", "email") for fid in mapped_ids):
        res.problems.append("No column is matched to the list's phone or email field, so no lead could be identified.")
    good, skipped = _rows(att, mapping, fields)
    res.facts = {
        "file": att["filename"], "rows_in_file": att["row_count"], "list": lst["campaign_name"],
        "matched_columns": {c: by_id[f]["label"] for c, f in mapping.items()},
        "list_fields": [f["label"] + (" (required)" if f["mandatory"] else "") for f in fields],
        "rows_ready": len(good), "rows_left_out": {k: v for k, v in skipped.items() if v},
    }
    if unmatched:
        q = []
        for col in unmatched:
            values = [str(r.get(col) or "").strip() for r in att["rows"]]
            distinct = list(dict.fromkeys(v for v in values if v))
            q.append({"column": col, "filled_rows": sum(1 for v in values if v), "distinct_values": len(distinct),
                      "examples": distinct[:8]})
        res.questions.append({
            "ask": ("These columns match no field of the list. For each, ask the admin: create it as a new field "
                    "(lead_list.add_fields, then check again), map it to an existing field (column_map), or skip it."),
            "columns": q})
    if res.problems:
        return res
    if not good:
        res.problems.append("No row of the file can be imported (see rows_left_out).")
        return res
    from ..crm_data import EVENT_LEAD_SUBMISSION
    from ..assistant_tools_crm_lead_edit import _automations_by_list
    try:
        autos = await _automations_by_list(ctx, EVENT_LEAD_SUBMISSION, [lst["id"]])
    except Exception:  # noqa: BLE001
        autos = []
    res.summary = f"Add {len(good):,} lead{'s' if len(good) != 1 else ''} from {att['filename']} to '{lst['campaign_name']}'"
    res.details = [f"Columns used: " + ", ".join(f"{c} → {by_id[f]['label']}" for c, f in list(mapping.items())[:12])]
    left = {k: v for k, v in skipped.items() if k != "examples" and v}
    if left:
        res.details.append("Left out: " + ", ".join(f"{v} {k.replace('_', ' ')}" for k, v in left.items()))
    if unmatched and isinstance(params.get("column_map"), dict):
        pass
    elif unmatched:
        res.details.append("Not imported (no matching field): " + ", ".join(unmatched[:10]))
    res.details.append(f"Sent in {-(-len(good) // BATCH_SIZE)} batch(es); the list's duplicate rules decide what is skipped.")
    for a in autos[:5]:
        if a.get("contacts_people"):
            res.warnings.append(f"The automation '{a.get('name')}' runs for every new lead and contacts them"
                                + (f" ({', '.join(a.get('channels') or [])})" if a.get("channels") else "") + ".")
    if len(good) > 1000:
        res.warnings.append(f"This adds {len(good):,} leads in one go.")
    res.prepared = {"list_id": lst["id"], "list_name": lst["campaign_name"], "attachment_id": att["id"],
                    "mapping": mapping, "expected": len(good)}
    return res


async def perform_import(prep: Dict[str, Any], ctx: Any, progress: Progress) -> Dict[str, Any]:
    att = attachments.load(ctx.db, prep["attachment_id"], session_id=ctx.session_id, institute_id=ctx.principal.institute_id)
    if att is None:
        return {"ok": False, "message": "The attached file is no longer available, so nothing was imported."}
    lst, problem = resolve_list(ctx, prep["list_id"])
    if problem or str(lst.get("status") or "ACTIVE").upper() != "ACTIVE":
        return {"ok": False, "message": "The lead list is no longer active, so nothing was imported."}
    fields = list_fields(ctx, prep["list_id"])
    known = {f["field_id"] for f in fields}
    mapping = {c: fid for c, fid in prep["mapping"].items() if fid in known}
    if len(mapping) != len(prep["mapping"]):
        return {"ok": False, "message": "The list's fields changed since the check, so nothing was imported. Ask me again."}
    good, _ = _rows(att, mapping, fields)
    total = len(good)
    summary = {"successful": 0, "failed": 0, "skipped": 0}
    problems: List[str] = []
    batches = [good[i:i + BATCH_SIZE] for i in range(0, total, BATCH_SIZE)]
    for n, batch in enumerate(batches, start=1):
        progress.update(f"Adding leads (batch {n} of {len(batches)})", done=summary["successful"] + summary["failed"]
                        + summary["skipped"], total=total)
        rows = [{
            "audience_id": prep["list_id"], "source_type": "AUDIENCE_CAMPAIGN", "source_id": prep["list_id"],
            "custom_field_values": r["custom_field_values"],
            "user_dto": {"id": "", "username": r["email"], "email": r["email"], "full_name": r["name"],
                         "mobile_number": r["phone"], "date_of_birth": None, "gender": "", "password": "",
                         "roles": [], "last_login_time": None, "root_user": False},
        } for r in batch]
        resp = await api(ctx, "POST", BULK_PATH, body={"audience_id": prep["list_id"], "rows": rows}, timeout=180.0)
        if api_failed(resp):
            done = summary["successful"] + summary["failed"] + summary["skipped"]
            return {"ok": done > 0, "message": (
                f"Stopped at batch {n} of {len(batches)}: the platform answered {api_failed(resp)}. "
                f"Before that: {summary['successful']} added, {summary['skipped']} skipped, {summary['failed']} failed. "
                f"Rows after line {batch[0]['line'] - 1} were not sent.")}
        s = (resp or {}).get("summary") or {}
        for k in summary:
            summary[k] += int(s.get(k) or 0)
        for item in ((resp or {}).get("results") or []):
            if str(item.get("status") or "").upper() in ("FAILED", "SKIPPED") and len(problems) < 6:
                i = item.get("index")
                line = batch[i]["line"] if isinstance(i, int) and 0 <= i < len(batch) else "?"
                problems.append(f"line {line}: {str(item.get('message') or item.get('status'))[:120]}")
    progress.update("Done", done=total, total=total)
    msg = (f"Imported into '{prep['list_name']}': {summary['successful']:,} added"
           + (f", {summary['skipped']:,} skipped (already leads)" if summary["skipped"] else "")
           + (f", {summary['failed']:,} failed" if summary["failed"] else "") + ".")
    if problems:
        msg += " Examples: " + "; ".join(problems) + "."
    msg += f" See them on [Lead lists]({LIST_PAGE})."
    return {"ok": summary["successful"] > 0 or summary["skipped"] > 0, "message": msg, "detail": summary}


register(Action(
    id="lead_list.import_file",
    title="Import an attached CSV into a lead list",
    description=("Adds the rows of a CSV the admin attached to a lead list. First call it with dry_run=true: it matches "
                 "columns to the list's fields the way the import screen does, checks every row (required fields, "
                 "email and phone format, duplicates inside the file) and lists columns that match no field. Ask the "
                 "admin about those columns (create a field with lead_list.add_fields, map with column_map, or skip) "
                 "before proposing. Runs in the background after Confirm, with progress on the card."),
    params={"type": "object", "required": ["list", "attachment_id"], "properties": {
        "list": {"type": "string", "description": "The lead list's name (or id)."},
        "attachment_id": {"type": "string", "description": "From the page context's attachments."},
        "column_map": {"type": "object", "description": "Optional {CSV column: list field label | 'skip'}.",
                       "additionalProperties": {"type": "string"}}}},
    group="crm_lead_intake",
    module_feature="crm.leads",
    check=check_import,
    perform=perform_import,
    background=True,
    contacts_people=False,
))
