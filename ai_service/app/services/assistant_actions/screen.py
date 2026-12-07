"""
The assistant sees and uses the admin portal beside the chat.

The screen tools (screen_look, screen_go, screen_click, screen_type, screen_choose, screen_point) do not
run here. The chat stream hands each call to the admin's browser as a `ui_action` event; the portal
runs it on the live page (frontend: vacademy-assistant/agent-bridge) and posts back what the screen
shows now, a list of named elements with refs. The stream waits for that answer and gives it to the
model as the tool result. Answers go through the database (assistant_ui_results), so the browser's
POST may reach any instance of this service.

Nothing here changes data. Clicking a button that saves, sends or deletes is paused in the portal until
the admin allows it; in "show me" mode the assistant only points. Every page is covered the same way:
the screen is read from the live page, not from anything written per page.
"""
from __future__ import annotations

import json
import re
import threading
from typing import Any, Dict, List, Optional

from sqlalchemy import text

SCREEN_TOOLS = ("screen_look", "screen_go", "screen_click", "screen_type", "screen_choose", "screen_point")
#: Seconds to wait for the browser: a click may wait for the admin to press Allow.
WAIT_SECONDS = {"screen_click": 300, "screen_choose": 60}
DEFAULT_WAIT = 45
#: Full screens kept in the model's context; older ones are shortened.
KEEP_SCREENS = 2
SHORTENED = "(an earlier screen; a newer one follows)"

_ready = False
_lock = threading.Lock()


def ensure_schema(db: Any) -> None:
    global _ready
    if _ready:
        return
    with _lock:
        if _ready:
            return
        db.execute(text(
            "CREATE TABLE IF NOT EXISTS assistant_ui_results ("
            " action_id VARCHAR(36) PRIMARY KEY, session_id VARCHAR(255) NOT NULL,"
            " user_id VARCHAR(255) NOT NULL, result TEXT NOT NULL,"
            " created_at TIMESTAMPTZ NOT NULL DEFAULT now())"))
        db.commit()
        _ready = True


def save_result(db: Any, *, session_id: str, user_id: str, action_id: str, result: str) -> None:
    ensure_schema(db)
    db.execute(text(
        "INSERT INTO assistant_ui_results (action_id, session_id, user_id, result) VALUES (:a, :s, :u, :r) "
        "ON CONFLICT (action_id) DO NOTHING"),
        {"a": action_id[:36], "s": session_id, "u": user_id, "r": result[:60000]})
    db.execute(text("DELETE FROM assistant_ui_results WHERE created_at < now() - interval '1 day'"))
    db.commit()


def take_result(db: Any, *, session_id: str, action_id: str) -> Optional[str]:
    ensure_schema(db)
    row = db.execute(text(
        "DELETE FROM assistant_ui_results WHERE action_id = :a AND session_id = :s RETURNING result"),
        {"a": action_id, "s": session_id}).first()
    db.commit()
    return row[0] if row else None


def wait_seconds(tool: str) -> int:
    return WAIT_SECONDS.get(tool, DEFAULT_WAIT)


def no_answer(tool: str) -> str:
    return json.dumps({"ok": False, "error": "The portal did not answer (the chat panel may have been closed or the "
                                             "page reloaded). Tell the user and stop using the screen for now."})


def shorten_old_screens(messages: List[Dict[str, Any]]) -> None:
    """Keep the newest KEEP_SCREENS screen results in full; earlier ones become a short note."""
    idx = [i for i, m in enumerate(messages) if m.get("role") == "tool" and m.get("name") in SCREEN_TOOLS
           and m.get("content") != SHORTENED]
    for i in idx[:-KEEP_SCREENS]:
        messages[i]["content"] = SHORTENED


def _fn(name: str, description: str, properties: Dict[str, Any], required: List[str]) -> Dict[str, Any]:
    props = {**properties, "why": {"type": "string", "description": "A few words shown to the user while this "
                                                                    "step runs, e.g. 'Opening the student list'."}}
    return {"type": "function", "function": {"name": name, "description": description, "parameters": {
        "type": "object", "properties": props, "required": required + ["why"]}}}


SCHEMAS: Dict[str, Dict[str, Any]] = {
    "screen_look": _fn("screen_look", "Read the admin portal screen the user has open beside the chat: the page, "
                       "headings, buttons, links, fields, tabs and table rows, each with a [ref].", {}, []),
    "screen_go": _fn("screen_go", "Open a page of the admin portal beside the chat (the user sees it). Use it for "
                     "every 'where is / show me / open / take me to' request. Returns the new screen.", {"route": {"type": "string", "description": "Path such as /manage-students/students-list"},
                                     "search": {"type": "object", "description": "Optional URL query parameters."}},
                     ["route"]),
    "screen_click": _fn("screen_click", "Click an element on the screen by its [ref] (from the latest screen). "
                        "Buttons that save, send, create or delete wait for the user to press Allow. Returns the "
                        "new screen.", {"ref": {"type": "integer"}}, ["ref"]),
    "screen_type": _fn("screen_type", "Type into a field (search box, text input) by its [ref]; replaces what is "
                       "there. enter=true presses Enter afterwards. Returns the new screen.",
                       {"ref": {"type": "integer"}, "text": {"type": "string"}, "enter": {"type": "boolean"}},
                       ["ref", "text"]),
    "screen_choose": _fn("screen_choose", "Pick an option in a dropdown, select or picker by its [ref] and the "
                         "option's visible text. Returns the new screen.",
                         {"ref": {"type": "integer"}, "option": {"type": "string"}}, ["ref", "option"]),
    "screen_point": _fn("screen_point", "Spotlight an element for the user with a short note (where something is, "
                        "what to click next). Does not click.",
                        {"ref": {"type": "integer"}, "note": {"type": "string"}}, ["ref", "note"]),
}


def prompt_section() -> str:
    return (
        "YOU WORK INSIDE THE PORTAL (screen_* tools) — this comes first:\n"
        "- The admin portal is open next to this chat and the user watches it. You can see it (screen_look) and "
        "use it like a person: open pages, search, set filters, open records, switch tabs, fill forms.\n"
        "- DEFAULT FOR 'where…', 'show me…', 'open…', 'take me to…', 'which/list learners…', 'how do I…': do it ON "
        "THE SCREEN. find_page first (instant: the page, its tabs, filters and buttons), then screen_go there, set "
        "its search/filters/tabs to exactly what was asked (e.g. the batch), open the record, and screen_point at "
        "the answer with a short note. Then reply in one to three lines. The page is the answer; do not repeat it "
        "as a long list. Never guess a path.\n"
        "- Every action returns the new screen: do not call screen_look right after one. Call several tools in one "
        "turn when they do not depend on each other (e.g. find_page and a data check).\n"
        "- A find_page result with source_of_truth is the page the institute decided answers that topic: use it "
        "and follow its note.\n"
        "- Data tools (learners, reports, ...) are for facts the page cannot show, or to check something quickly; "
        "when you used one, still take the user to where they can see it.\n"
        "- Each screen tool returns the screen: '[ref] role \"name\"' lines. Use refs from the latest screen only; "
        "if an element is missing, screen_look again or scroll by choosing another view.\n"
        "- Finding the page: search_capabilities names admin pages; the sidebar links on the screen also work.\n"
        "- Doing a job: use the page's own buttons and forms step by step. A button that saves, sends, creates or "
        "deletes waits for the user's Allow; if they stop it, stop and ask what to change.\n"
        "- [Current page context] mode: 'do' (default) you click; 'show' you point at each thing the user should "
        "click (screen_point) and wait for them, never clicking buttons that change data; 'tell' answer in words "
        "only and do not move the screen.\n"
        "- Answering from a page: only after the screen shows your filter applied (a chip, a selected value, the "
        "count changing). If a search shows 'No result', try shorter words (a course's own name, without the "
        "centre). List only rows whose text on the screen matches what was asked (e.g. the batch name in the row); "
        "if you could not filter, say so plainly and do not guess.\n"
        "- After every action, check the new screen shows what you meant (the drawer opened, the filter is set, the "
        "tab is selected) before saying so; if it did not, try another element. A button repeated on every table "
        "row is told apart by its 'in row \"…\"'.\n"
        "- Give every step a short 'why' (the user reads it). Never invent refs or pages, and never mention refs, "
        "element numbers or tool names to the user.\n\n"
    )


#: Requests to see or reach something: done on the screen first.
_SEE = re.compile(
    r"\b(where|show|open|take me|go to|navigate|find|which|list|see|view|display|look up|check|how do i|how can i)\b",
    re.I)


def nudge_for(text: Any, page_context: Any, usable: Any) -> Optional[str]:
    """A reminder for this turn when the user wants to see something and the screen tools are on."""
    if "screen_look" not in set(usable or ()):
        return None
    mode = (page_context or {}).get("mode") if isinstance(page_context, dict) else None
    if mode == "tell" or not _SEE.search(str(text or "")):
        return None
    pointing = ("point at each thing the user should click (screen_point) and let them click" if mode == "show"
                else "open the page, set its filters or search, open the record")
    return ("For this request, use the portal beside the chat: find_page, then screen_go to that page and "
            f"{pointing}; finish with screen_point at the answer and a one-to-three line reply. Data tools only to "
            "double-check facts.")
