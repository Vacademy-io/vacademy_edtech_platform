"""
find_in_code: answer a how-to or "why does it do that" question from the product's own code.

The help articles cover a fraction of the portal and fall behind every day. When they have nothing,
the assistant calls this tool: a short read-only pass over the latest code on main (the same copy and
the same grep/read/list tools the institute agent uses, no data access) that returns the steps in
product language and the page to open. Answers are kept for a few hours per copy of the code, so a
question asked again comes back at once.
"""
from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import threading
import time
from typing import Any, Dict, Optional, Tuple

logger = logging.getLogger(__name__)

MAX_TURNS = int(os.getenv("CODE_ANSWER_MAX_TURNS", "24"))
EFFORT = os.getenv("CODE_ANSWER_EFFORT", "high")
#: The admin is waiting in the chat: the reading stops by then, with or without an answer.
DEADLINE_SECONDS = int(os.getenv("CODE_ANSWER_DEADLINE_SECONDS", "120"))
CACHE_SECONDS = int(os.getenv("CODE_ANSWER_CACHE_SECONDS", str(6 * 3600)))

RESULT_SCHEMA: Dict[str, Any] = {
    "type": "object",
    "required": ["found", "answer", "evidence"],
    "properties": {
        "found": {"enum": ["yes", "partly", "no"],
                  "description": "yes: the portal does it and you found how. partly: some of it. no: it does not exist."},
        "answer": {"type": "string", "description": (
            "For the institute's admin. Numbered steps with the exact page, tab and button names as they show "
            "on screen, or a short plain explanation for a 'why' question. Say plainly what is not possible.")},
        "page": {"type": "string", "description": "The admin page to open, e.g. /study-library/courses. Only a real route you found."},
        "setting": {"type": "string", "description": "A setting or module that must be on first: its name as shown on screen, where it is, and who can switch it. No setting keys or code names."},
        "evidence": {"type": "array", "items": {"type": "string"}, "description": "Files you read that back the answer."},
    },
}

SYSTEM = """You answer one question from an institute's admin about the Vacademy admin portal, by reading \
the portal's real source code (latest main). Everything is read-only. You do not see the institute's data.

How to work, fast:
- First grep the capability map (map/capabilities.jsonl: name, what, aka, where, actions, settings, limits) with
  two or three words for the need, including the admin's own words and synonyms.
- Then open the admin screens that matter: frontend-admin-dashboard/src/routes/... (pages, tabs, dialogs, buttons)
  and, when a label is an i18n key, its English text in frontend-admin-dashboard/public/locales/en/*.json.
- For "why does it do that" questions, read the code that decides it (frontend first, then the backend feature).
- Before answering "no", grep the code itself for the need under other names. A wrong "not possible" is the worst mistake.
- Never state a page, tab, button, field or option you did not see in the code. No file names, code or setting
  keys in `answer`; put files in `evidence`.
- Be quick: a handful of searches and reads, then submit."""


_cache: Dict[Tuple[str, str], Tuple[float, Dict[str, Any]]] = {}
_lock = threading.Lock()


def _key(question: str) -> str:
    return re.sub(r"[^a-z0-9 ]+", "", " ".join(question.lower().split()))[:300]


_QUOTED = re.compile(r'["“]([^"“”\n]{3,60})["”]')
_SCREEN_TEXT = ("frontend-admin-dashboard/src", "frontend-admin-dashboard/public/locales/en")


def missing_names(code: Any, answer: str, question: str = "") -> list:
    """Quoted names in the answer that appear nowhere in the admin screens or their English text
    (the admin's own words, quoted back from the question, are not names)."""
    import subprocess

    names = []
    for n in _QUOTED.findall(answer or ""):
        n = n.strip()
        if (n and not n.startswith("/") and n.lower() not in question.lower()
                and n.lower() not in {x.lower() for x in names}):
            names.append(n)
    if not names:
        return []
    roots = [str(code / r) for r in _SCREEN_TEXT if (code / r).exists()]
    if not roots:
        return []
    cmd = ["grep", "-rhoiIF", "--exclude-dir=node_modules"]
    for n in names:
        cmd += ["-e", n]
    try:
        out = subprocess.run(cmd + roots, capture_output=True, text=True, timeout=30, errors="replace").stdout
    except subprocess.TimeoutExpired:
        return []
    seen = {line.strip().lower() for line in out.splitlines()}
    return [n for n in names if n.lower() not in seen]


def _run(question: str, page: Optional[str]) -> Dict[str, Any]:
    from ..institute_agent import code_store, code_tools, loop

    code = code_store.ensure_code()
    ck = (str(code), _key(question) + "|" + (page or ""))
    with _lock:
        hit = _cache.get(ck)
        if hit and time.time() - hit[0] < CACHE_SECONDS:
            return {**hit[1], "cached": True}
    tools = code_tools.build(code, code_store.MAP_DIR)
    prompt = f"Admin page they are on: {page or 'not given'}\n\nQuestion: {question}"
    t0 = time.time()
    out = loop.run(SYSTEM, prompt, RESULT_SCHEMA, tools, code_tools.TOOL_DEFS,
                   effort=EFFORT, max_turns=MAX_TURNS, deadline_seconds=DEADLINE_SECONDS)
    logger.info("find_in_code: %ss, %s turns, $%s, error=%s", out.get("seconds"), out.get("turns"),
                out.get("cost_usd"), out.get("error"))
    res = out.get("result")
    if not isinstance(res, dict) or not str(res.get("answer") or "").strip():
        return {"error": "no_answer", "message": "Reading the code did not give an answer this time."}
    # A name the admin will look for on screen must be on the screen: names that are not in the code
    # send the answer back once to be corrected; any still missing are flagged to the chat model.
    wrong = missing_names(code, str(res.get("answer")) + " " + str(res.get("setting") or ""), question)
    left = DEADLINE_SECONDS - (time.time() - t0)
    if wrong and left > 30:
        fix = loop.run(SYSTEM, prompt + "\n\nYour previous answer:\n" + json.dumps(res, ensure_ascii=False)
                       + "\n\nThese quoted names appear nowhere in the admin portal's screens or their English text: "
                       + "; ".join(wrong) + ". Grep the code for the real on-screen names, correct the answer and "
                       "submit it again (drop a name you cannot find).",
                       RESULT_SCHEMA, tools, code_tools.TOOL_DEFS, effort=EFFORT, max_turns=10,
                       deadline_seconds=left)
        better = fix.get("result")
        if isinstance(better, dict) and str(better.get("answer") or "").strip():
            res = better
            wrong = missing_names(code, str(res.get("answer")) + " " + str(res.get("setting") or ""), question)
        logger.info("find_in_code: corrected names, still missing %s", wrong)
    page_out = str(res.get("page") or "").strip()
    if page_out and not _real_route(page_out):
        page_out = ""
    clean = {"found": res.get("found") or "partly", "answer": str(res["answer"])[:4000],
             "page": page_out or None, "setting": (str(res.get("setting") or "")[:800] or None)}
    if wrong:
        clean["names_not_on_screen"] = wrong
    with _lock:
        _cache[ck] = (time.time(), clean)
        if len(_cache) > 500:
            for k, _ in sorted(_cache.items(), key=lambda kv: kv[1][0])[:100]:
                _cache.pop(k, None)
    return clean


def _real_route(path: str) -> bool:
    """Only a route the portal really has (the portal map's list); a guess is dropped."""
    try:
        from . import portal_map

        base = path.split("?")[0].rstrip("/") or "/"
        return any(p.get("path") == base for p in portal_map.pages())
    except Exception:  # noqa: BLE001 — no map: keep the page out rather than risk a 404
        return False


async def find_in_code(args: Dict[str, Any], ctx: Any) -> str:
    question = str((args or {}).get("question") or "").strip()
    if not question:
        return json.dumps({"error": "no_question"})
    page = str((args or {}).get("page") or "").strip() or None
    try:
        res = await asyncio.wait_for(asyncio.to_thread(_run, question[:1500], page), DEADLINE_SECONDS + 30)
    except asyncio.TimeoutError:
        logger.warning("find_in_code: no answer within %ss", DEADLINE_SECONDS + 30)
        res = {"error": "too_slow", "message": "Reading the code took too long this time."}
    except Exception as e:  # noqa: BLE001 — the reason is logged, the model gets a plain note
        logger.warning("find_in_code failed: %s", e)
        res = {"error": "unavailable", "message": "Reading the code is not available right now."}
    if "error" in res:
        res["how_to_use"] = ("Tell the admin you could not check this just now and they can ask again in a minute. "
                             "Do not say it is impossible or undocumented.")
    else:
        res["how_to_use"] = (
            "This comes from the portal's own code, so it is current. Give the admin these steps briefly, keeping "
            "page, tab, button and option names exactly as written here (never rename them), end with the page as "
            "a link when there is one, and do not mention code. Never use a name listed in names_not_on_screen. "
            "If found is 'no', say plainly it is not possible today.")
    return json.dumps(res, ensure_ascii=False)
