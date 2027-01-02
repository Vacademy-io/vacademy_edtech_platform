"""
Files the admin attaches in the assistant chat (CSV for now).

The whole file stays on the server; the model only ever sees its columns, a few sample rows and
checks run over it. An attachment belongs to one chat: only that chat's tools can read it.
"""
from __future__ import annotations

import csv
import io
import json
import threading
import uuid
from typing import Any, Dict, List, Optional, Tuple

from sqlalchemy import text
from sqlalchemy.orm import Session

MAX_BYTES = 5 * 1024 * 1024
MAX_ROWS = 20_000
MAX_COLUMNS = 60
MAX_CELL = 1000

_ready = False
_lock = threading.Lock()

_ENSURE = [
    """
    CREATE TABLE IF NOT EXISTS assistant_attachments (
        id           VARCHAR(36) PRIMARY KEY,
        session_id   VARCHAR(255) NOT NULL,
        user_id      VARCHAR(255) NOT NULL,
        institute_id VARCHAR(255) NOT NULL,
        filename     VARCHAR(255) NOT NULL,
        row_count    INTEGER NOT NULL,
        columns      JSONB NOT NULL,
        rows         JSONB NOT NULL,
        created_at   TIMESTAMPTZ NOT NULL DEFAULT now()
    )
    """,
    "CREATE INDEX IF NOT EXISTS idx_assistant_attachments_session ON assistant_attachments (session_id)",
]


def ensure_schema(db: Session) -> None:
    global _ready
    if _ready:
        return
    with _lock:
        if _ready:
            return
        for stmt in _ENSURE:
            db.execute(text(stmt))
        db.commit()
        _ready = True


class AttachmentError(ValueError):
    pass


def parse_csv(raw: bytes) -> Tuple[List[str], List[Dict[str, str]]]:
    """Columns and rows of a CSV (UTF-8, with or without BOM; comma, semicolon or tab separated)."""
    if len(raw) > MAX_BYTES:
        raise AttachmentError(f"The file is larger than {MAX_BYTES // (1024 * 1024)} MB.")
    try:
        content = raw.decode("utf-8-sig")
    except UnicodeDecodeError:
        try:
            content = raw.decode("cp1252")
        except UnicodeDecodeError:
            raise AttachmentError("The file is not readable text. Save it as CSV (UTF-8) and attach it again.")
    if not content.strip():
        raise AttachmentError("The file is empty.")
    sample = content[:8192]
    try:
        dialect = csv.Sniffer().sniff(sample, delimiters=",;\t")
    except csv.Error:
        dialect = csv.excel
    reader = csv.reader(io.StringIO(content), dialect)
    try:
        header = next(reader)
    except StopIteration:
        raise AttachmentError("The file has no header row.")
    columns: List[str] = []
    for i, h in enumerate(header):
        name = " ".join(str(h or "").split())[:120] or f"Column {i + 1}"
        while name in columns:
            name = f"{name} ({i + 1})"
        columns.append(name)
    if len(columns) > MAX_COLUMNS:
        raise AttachmentError(f"The file has {len(columns)} columns; at most {MAX_COLUMNS} are supported.")
    rows: List[Dict[str, str]] = []
    for record in reader:
        if not any(str(c).strip() for c in record):
            continue
        if len(rows) >= MAX_ROWS:
            raise AttachmentError(f"The file has more than {MAX_ROWS:,} rows. Split it and attach the parts one by one.")
        rows.append({col: str(record[i]).strip()[:MAX_CELL] if i < len(record) else "" for i, col in enumerate(columns)})
    if not rows:
        raise AttachmentError("The file has a header but no rows.")
    return columns, rows


def save(db: Session, *, session_id: str, user_id: str, institute_id: str, filename: str, raw: bytes) -> Dict[str, Any]:
    name = (filename or "file.csv").rsplit("/", 1)[-1][:200]
    if not name.lower().endswith((".csv", ".txt", ".tsv")):
        raise AttachmentError("Only CSV files can be attached for now. In Excel or Google Sheets use 'Download as CSV'.")
    columns, rows = parse_csv(raw)
    ensure_schema(db)
    att_id = str(uuid.uuid4())
    db.execute(text(
        "INSERT INTO assistant_attachments (id, session_id, user_id, institute_id, filename, row_count, columns, rows) "
        "VALUES (:id, :sid, :uid, :iid, :fn, :n, CAST(:cols AS jsonb), CAST(:rows AS jsonb))"),
        {"id": att_id, "sid": session_id, "uid": user_id, "iid": institute_id, "fn": name, "n": len(rows),
         "cols": json.dumps(columns), "rows": json.dumps(rows, ensure_ascii=False)})
    db.commit()
    return {"id": att_id, "filename": name, "row_count": len(rows), "columns": columns}


def load(db: Session, attachment_id: str, *, session_id: Optional[str], institute_id: str) -> Optional[Dict[str, Any]]:
    """The attachment, only when it belongs to this chat and institute."""
    if not attachment_id or not session_id:
        return None
    ensure_schema(db)
    row = db.execute(text(
        "SELECT id, filename, row_count, columns, rows FROM assistant_attachments "
        "WHERE id = :id AND session_id = :sid AND institute_id = :iid"),
        {"id": str(attachment_id).strip(), "sid": session_id, "iid": institute_id}).first()
    if not row:
        return None
    cols = row[3] if isinstance(row[3], list) else json.loads(row[3])
    rows = row[4] if isinstance(row[4], list) else json.loads(row[4])
    return {"id": row[0], "filename": row[1], "row_count": row[2], "columns": cols, "rows": rows}


def describe(att: Dict[str, Any], sample: int = 5) -> Dict[str, Any]:
    """What the model may see of an attachment: columns, how full each is, and a few rows."""
    rows = att["rows"]
    filled = {c: sum(1 for r in rows if str(r.get(c) or "").strip()) for c in att["columns"]}
    return {
        "attachment_id": att["id"],
        "filename": att["filename"],
        "row_count": att["row_count"],
        "columns": [{"name": c, "filled_rows": filled[c]} for c in att["columns"]],
        "sample_rows": rows[:sample],
    }
