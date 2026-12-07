"""
The portal map: every admin portal page, what it is called, where it sits in the sidebar, what it is
for, and what the assistant has seen on it. Lets the assistant pick the right page at once instead of
exploring (find_page).

Built from the code on main, which the service already keeps (institute_agent.code_store, refreshed every
few hours), so new pages appear without anyone writing anything:
  - pages:      frontend-admin-dashboard/src/routeTree.gen.ts (every route the router knows)
  - names:      the sidebar (layout-container/sidebar/utils.ts) with its English labels (sidebar.json)
  - what for:   the capability map entries that name a page ("Admin: … (/path)")
  - seen there: notes the assistant keeps from screens it read on a page (assistant_page_notes): the
                headings, tabs, filters and main buttons, refreshed on every visit.
"""
from __future__ import annotations

import json
import logging
import re
import threading
import time
from pathlib import Path
from typing import Any, Dict, List, Optional

from sqlalchemy import text

logger = logging.getLogger(__name__)

FRONTEND = "frontend-admin-dashboard"
ROUTE_TREE = f"{FRONTEND}/src/routeTree.gen.ts"
SIDEBAR = f"{FRONTEND}/src/components/common/layout-container/sidebar/utils.ts"
SIDEBAR_LABELS = f"{FRONTEND}/public/locales/en/sidebar.json"
MAP_FILE = Path(__file__).resolve().parents[2] / "data" / "capability_map" / "capabilities.jsonl"

_lock = threading.Lock()
_cache: Dict[str, Any] = {"built_from": None, "pages": [], "at": 0.0}


def _humanize(path: str) -> str:
    last = [p for p in path.strip("/").split("/") if p and not p.startswith("$")]
    return " ".join(w.capitalize() for w in re.split(r"[-_]", last[-1])) if last else "Home"


def _words(name: str) -> str:
    """liveSessions → Live Sessions."""
    return " ".join(w.capitalize() for w in re.sub(r"(?<=[a-z])(?=[A-Z])", " ", name).split())


def _routes(code: Path) -> List[str]:
    f = code / ROUTE_TREE
    if not f.exists():
        return []
    paths = set(re.findall(r"""fullPath:\s*['"](/[^'"]*)['"]""", f.read_text(errors="replace")))
    paths |= set(re.findall(r"""^\s*['"](/[A-Za-z0-9\-_/$]*)['"]\s*:\s*typeof""", f.read_text(errors="replace"), re.M))
    out = sorted({(p.rstrip("/") or "/") for p in paths if "$" not in p and not p.startswith("/_")})
    return out


def _labels(code: Path) -> Dict[str, Any]:
    f = code / SIDEBAR_LABELS
    try:
        data = json.loads(f.read_text())
    except Exception:  # noqa: BLE001
        return {}
    return data.get("sidebar", data) if isinstance(data, dict) else {}


def _label(expr: str, labels: Dict[str, Any]) -> Optional[str]:
    m = re.search(r"sidebarT\(\s*['\"]sidebar:([A-Za-z0-9_.]+)['\"]", expr)
    if m:
        value = labels.get(m.group(1))
        if isinstance(value, str):
            # "Linked {{term}} Contacts": the code passes the institute's term (ContentTerms.Course → "Course").
            terms = re.findall(r"(?:ContentTerms|SystemTerms)\.([A-Za-z]+)", expr)
            def fill(x: "re.Match[str]") -> str:
                return _words(terms[0]) if terms else _words(x.group(1))
            return re.sub(r"\{\{\s*([A-Za-z]+)\s*\}\}", fill, value).strip()
        return re.sub(r"(?<=[a-z])(?=[A-Z])", " ", m.group(1)).capitalize()
    m = re.search(r"getTerminology(Plural)?\(\s*ContentTerms\.([A-Za-z]+)", expr)
    if m:
        word = _words(m.group(2))
        return word + ("es" if m.group(1) and word.endswith("ch") else "s" if m.group(1) else "")
    m = re.search(r"['\"]([^'\"]{2,60})['\"]", expr)
    return m.group(1) if m else None


def _sidebar(code: Path) -> Dict[str, Dict[str, str]]:
    """path -> {title, section} from the sidebar definition."""
    f = code / SIDEBAR
    if not f.exists():
        return {}
    labels = _labels(code)
    out: Dict[str, Dict[str, str]] = {}
    section: Optional[str] = None
    pending: Optional[str] = None
    lines = f.read_text(errors="replace").splitlines()
    for i, line in enumerate(lines):
        s = line.strip()
        ahead = " ".join(x.strip() for x in lines[i:i + 4])  # a label's parameters may follow on the next lines
        if re.match(r"title\s*:", s):
            section = _label(ahead if "{" in s or s.endswith("(") else s, labels) or section
            pending = None
        elif re.match(r"subItem\s*:", s):
            pending = _label(ahead if "{" in s or s.endswith("(") or s.endswith(",") else s, labels)
        elif re.match(r"subItemLink\s*:", s):
            m = re.search(r"['\"](/[^'\"]*)['\"]", s)
            if m:
                out.setdefault(m.group(1).rstrip("/") or "/", {"title": pending or _humanize(m.group(1)),
                                                               "section": section or ""})
            pending = None
        elif re.match(r"to\s*:", s):
            m = re.search(r"['\"](/[^'\"]*)['\"]", s)
            if m:
                out.setdefault(m.group(1).rstrip("/") or "/", {"title": section or _humanize(m.group(1)),
                                                               "section": ""})
    return out


def _capabilities() -> Dict[str, List[str]]:
    """path -> short 'what it is for' lines from the capability map."""
    out: Dict[str, List[str]] = {}
    if not MAP_FILE.exists():
        return out
    for raw in MAP_FILE.read_text(errors="replace").splitlines():
        try:
            entry = json.loads(raw)
        except ValueError:
            continue
        where = " ".join(str(w) for w in entry.get("where") or [])
        for path in re.findall(r"\((/[A-Za-z0-9\-_/]+)", where):
            line = f"{entry.get('name')}: {str(entry.get('what') or '')[:140]}"
            bucket = out.setdefault(path.rstrip("/") or "/", [])
            if len(bucket) < 4 and line not in bucket:
                bucket.append(line)
    return out


def build(code: Path) -> List[Dict[str, Any]]:
    side, caps = _sidebar(code), _capabilities()
    pages = []
    for path in sorted(set(_routes(code)) | set(side)):
        info = side.get(path, {})
        pages.append({
            "path": path,
            "title": info.get("title") or _humanize(path),
            "sidebar": " > ".join(x for x in (info.get("section"), info.get("title")) if x) if info else "",
            "about": caps.get(path, []),
        })
    return pages


def pages() -> List[Dict[str, Any]]:
    """The map for the current copy of the code (built once per copy)."""
    from ..institute_agent import code_store

    code = code_store.ensure_code()
    key = str(code)
    with _lock:
        if _cache["built_from"] != key:
            t0 = time.time()
            _cache.update(built_from=key, pages=build(code), at=time.time())
            logger.info("portal map: %d pages from %s in %.1fs", len(_cache["pages"]), key, time.time() - t0)
        return _cache["pages"]


# ── what the assistant saw on a page ───────────────────────────────────────

_ready = False
_SKIP_LINE = re.compile(r"(TanStack|Running normally|Service status|Open .* Chatbot|Toggle Sidebar|AI Credits)", re.I)


def _ensure(db: Any) -> None:
    global _ready
    if _ready:
        return
    db.execute(text("CREATE TABLE IF NOT EXISTS assistant_page_notes (path VARCHAR(300) PRIMARY KEY, "
                    "notes TEXT NOT NULL, visits INTEGER NOT NULL DEFAULT 1, updated_at TIMESTAMPTZ NOT NULL DEFAULT now())"))
    db.commit()
    _ready = True


def notes_from_screen(screen: str) -> Optional[tuple]:
    """(path, notes) from a screen reading: its headings, tabs, filters and main buttons."""
    m = re.search(r"^Page: (/[^\s?]*)", screen or "", re.M)
    if not m or "A dialog is open" in screen:
        return None
    path = m.group(1).rstrip("/") or "/"
    keep: Dict[str, List[str]] = {"headings": [], "tabs": [], "fields": [], "buttons": []}
    for line in screen.splitlines():
        if _SKIP_LINE.search(line) or " in row " in line or line.startswith("row") or "] row:" in line:
            continue
        mm = re.match(r'\[\d+\] (heading|tab|textbox|searchbox|combobox|select|button|link) "([^"]{1,60})"', line)
        if not mm:
            continue
        role, name = mm.groups()
        bucket = {"heading": "headings", "tab": "tabs", "textbox": "fields", "searchbox": "fields",
                  "combobox": "fields", "select": "fields", "button": "buttons"}.get(role)
        if bucket and name not in keep[bucket] and len(keep[bucket]) < 25:
            keep[bucket].append(re.sub(r"\s*\(\d+\)$", "", name))
    parts = [f"{k}: {', '.join(v)}" for k, v in keep.items() if v]
    return (path, "; ".join(parts)[:900]) if parts else None


def remember_screen(db: Any, screen_result: str) -> None:
    """Keep what a screen showed for its page (best effort; never fails the turn)."""
    try:
        data = json.loads(screen_result)
        screen = data.get("screen") if isinstance(data, dict) else None
        got = notes_from_screen(screen or "")
        if not got:
            return
        _ensure(db)
        db.execute(text(
            "INSERT INTO assistant_page_notes (path, notes) VALUES (:p, :n) ON CONFLICT (path) DO UPDATE "
            "SET notes = EXCLUDED.notes, visits = assistant_page_notes.visits + 1, updated_at = now()"),
            {"p": got[0], "n": got[1]})
        db.commit()
    except Exception:  # noqa: BLE001
        logger.debug("portal map: could not keep page notes", exc_info=True)
        try:
            db.rollback()
        except Exception:  # noqa: BLE001
            pass


def _notes(db: Any) -> Dict[str, str]:
    try:
        _ensure(db)
        return {r[0]: r[1] for r in db.execute(text("SELECT path, notes FROM assistant_page_notes")).fetchall()}
    except Exception:  # noqa: BLE001
        db.rollback()
        return {}


#: Pages the institute team named as the source of truth for a topic (decided by the owner, not generated).
#: find_page puts them first, with their note, whenever the request is about that topic.
SOURCE_OF_TRUTH: List[Dict[str, Any]] = [
    {
        "match": re.compile(r"\b(due|dues|unpaid|not paid|haven'?t paid|hasn'?t paid|owe|owes|owing|outstanding|"
                            r"pending (fee|fees|payment|payments)|fee defaulters?|balance)\b", re.I),
        "path": "/manage-payments",
        "note": ("Source of truth for fee dues (owner's rule): Manage Payments. Open the exact list in one step with "
                 "screen_go route /manage-payments and search {scope, batches}: scope 'outstanding' = everyone who "
                 "has not paid in full (whatever the date: 'haven't paid', 'owe', 'pending fees'); scope 'due' = "
                 "only what is already due or overdue ('overdue', 'due now', 'late'); batches = batch ids "
                 "(find_batch), comma-separated. The page shows that list filtered; answer from it. Do not answer "
                 "dues from Manage Finances or other fee pages; to double-check, use get_fee_dues (the same data), "
                 "not search_fee_records."),
    },
]

_STOP = {"the", "a", "an", "of", "for", "in", "on", "to", "and", "or", "my", "me", "show", "where", "which", "is",
         "are", "see", "can", "i", "do", "how", "page", "list", "all", "with", "who", "what", "this", "that"}


def find(db: Any, query: str, limit: int = 6) -> List[Dict[str, Any]]:
    words = [w for w in re.findall(r"[a-z0-9]+", str(query).lower()) if w not in _STOP and len(w) > 1]
    if not words:
        return []
    notes = _notes(db)
    by_path = {p["path"]: p for p in pages()}
    pinned = []
    for rule in SOURCE_OF_TRUTH:
        page = by_path.get(rule["path"])
        if page and rule["match"].search(str(query)):
            pinned.append({**page, "seen_on_page": notes.get(page["path"]) or None, "source_of_truth": rule["note"]})
    scored = []
    for page in pages():
        seen = notes.get(page["path"], "")
        title = f"{page['title']} {page['sidebar']}".lower()
        hay = f"{page['path']} {' '.join(page['about'])} {seen}".lower()
        score = sum(3 if w in title else (1 if w in hay else 0) for w in words)
        if page["sidebar"]:
            score += 0.5  # pages on the sidebar are the main ones
        if score > 0.5:
            scored.append((score, page, seen))
    scored.sort(key=lambda x: (-x[0], len(x[1]["path"])))
    taken = {p["path"] for p in pinned}
    rest = [{**p, "seen_on_page": s or None} for _, p, s in scored if p["path"] not in taken]
    return (pinned + rest)[:limit]
