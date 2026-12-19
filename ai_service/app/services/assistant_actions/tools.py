"""
The assistant tools that let it do jobs in the admin portal (see the package docstring):

  search_capabilities  what the platform can do and where (the capability map generated from the code)
  read_attachment      the CSV the admin attached in this chat
  platform_action      check (dry_run) or propose (card) an action from the catalogue
  open_page            move the admin portal to a page, with the chat staying open

All four are in-product only: they work on the dashboard's chat (its attachments, its cards, its
page). platform_action's card is confirmed by the admin; Confirm runs the action with their JWT.
"""
from __future__ import annotations

import json
import re
from functools import lru_cache
from pathlib import Path
from typing import Any, Dict, List

from ..assistant_tool_registry import (
    ASSISTANT_TOOLS,
    GROUP_LABELS,
    WRITE_PERFORMERS,
    ToolContext,
    ToolSpec,
    _effective_enabled_tools,
    _propose_action,
    context_entitlements,
)
from . import attachments, catalogue

catalogue.load_all()

ACTION_GROUPS = sorted({a.group for a in catalogue.ACTIONS.values()})
MAP_FILE = Path(__file__).resolve().parents[2] / "data" / "capability_map" / "capabilities.jsonl"

GROUP_LABELS.setdefault("live_class_edits", "Live class scheduling (confirmed changes)")


# ── search_capabilities ───────────────────────────────────────────────────

@lru_cache(maxsize=1)
def _capabilities() -> List[Dict[str, Any]]:
    out = []
    if not MAP_FILE.exists():
        return out
    with open(MAP_FILE, encoding="utf-8") as f:
        for line in f:
            try:
                c = json.loads(line)
            except ValueError:
                continue
            c["_text"] = " ".join([str(c.get("name") or "")] * 3 + [str(c.get("what") or "")]
                                  + [" ".join(c.get("aka") or [])] * 2).lower()
            out.append(c)
    return out


def _words(s: str) -> List[str]:
    return [w for w in re.findall(r"[a-z0-9]+", s.lower()) if len(w) > 2 and w not in {
        "the", "and", "how", "can", "for", "with", "what", "where", "our", "students", "learners"}]


async def _search_capabilities(args: Dict[str, Any], ctx: ToolContext) -> str:
    q = str(args.get("query") or "")[:300]
    words = _words(q)
    if not words:
        return json.dumps({"error": "empty_query"})
    scored = []
    for c in _capabilities():
        t = c["_text"]
        score = sum(t.count(w) for w in words) + 3 * sum(1 for w in words if w in t)
        if score:
            scored.append((score, c))
    scored.sort(key=lambda x: -x[0])
    keep = ("name", "what", "where", "actions", "settings", "limits", "module")
    results = [{k: c.get(k) for k in keep if c.get(k)} for _, c in scored[:6]]
    return json.dumps({
        "results": results,
        "note": ("Generated from the platform's code. Use it to tell the user where something is and which setting "
                 "controls it; do things only with platform_action. Nothing found means: say you are not sure it "
                 "exists, never that it does not."),
    }, ensure_ascii=False, default=str)[:12000]


# ── read_attachment ───────────────────────────────────────────────────────

async def _read_attachment(args: Dict[str, Any], ctx: ToolContext) -> str:
    att = attachments.load(ctx.db, str(args.get("attachment_id") or ""), session_id=ctx.session_id,
                           institute_id=ctx.principal.institute_id)
    if att is None:
        return json.dumps({"error": "not_found", "message": "No file with that id is attached in this chat."})
    return json.dumps(attachments.describe(att), ensure_ascii=False)


# ── open_page ─────────────────────────────────────────────────────────────

_ROUTE = re.compile(r"^/[A-Za-z0-9\-_/]*(\?[A-Za-z0-9\-_=&%.]*)?$")
#: First part of every admin portal page (frontend-admin-dashboard/src/routes; test_open_page_knows_every_route
#: keeps it in step). A path outside these would open a "not found" page beside the chat.
_PAGE_ROOTS = frozenset({
    "access-passes", "admin-activity-logs", "admin-package-management", "admissions", "agent-chat",
    "ai-center", "announcement", "assessment", "audience-manager", "automation", "calling",
    "center-management", "certificate-generation", "challenge-analytics", "chat", "commerce",
    "communication", "community", "connector-center-details", "content", "counsellors", "dashboard",
    "engagement", "engagement-engines", "erp", "evalezy", "evaluation", "explore-ai", "financial-management",
    "homework-creation", "institute-pulse", "instructor-copilot", "knowledge-base", "learner-home",
    "learner-insights", "live-activity", "lms-dashboard", "manage-bookings", "manage-contacts",
    "manage-custom-teams", "manage-institute", "manage-inventory", "manage-pages", "manage-payments",
    "manage-students", "manage-suborg-teams", "mcp", "meetings", "membership-expiry", "membership-stats",
    "mentorship", "payment-dashboard", "plan-week", "planning", "sales-dashboard", "settings",
    "study-library", "syllabus-progress", "telleo", "templates", "training", "user-tags", "video-api-studio",
    "vim", "website-forms-performance", "workflow",
})


async def _open_page(args: Dict[str, Any], ctx: ToolContext) -> str:
    route = str(args.get("route") or "").strip()
    if not _ROUTE.match(route) or "//" in route or len(route) > 300:
        return json.dumps({"error": "bad_route", "message": "Give an admin portal path such as /audience-manager/list."})
    path, _, query = route.partition("?")
    if path.strip("/").split("/")[0] not in _PAGE_ROOTS:
        return json.dumps({"error": "unknown_page", "message": (
            f"{path} is not an admin portal page. Use the page platform_action returned, or one you know exists "
            "(e.g. /study-library/live-session, /audience-manager/list, /manage-students/students-list).")})
    ctx.ui_events.append({"type": "navigate", "to": path, "search": dict(
        p.split("=", 1) for p in query.split("&") if "=" in p) if query else {}})
    return json.dumps({"opened": route, "note": "The admin portal now shows this page; the chat stays open beside it."})


# ── platform_action ───────────────────────────────────────────────────────

def _gate(action: catalogue.Action, ctx: ToolContext) -> str:
    """'' when the caller may use the action, else why not (for the model)."""
    enabled = _effective_enabled_tools(ctx.gate_setting, ctx.principal.roles)
    if action.group not in enabled:
        label = GROUP_LABELS.get(action.group, action.group)
        return (f"'{label}' is not enabled for this user's role. Do not retry. Tell the user an admin can enable it "
                "in [AI access settings](/settings?selectedTab=aiAccess).")
    if action.module_feature and ctx.db is not None:
        try:
            if not context_entitlements(ctx).on(action.module_feature):
                return f"This institute's plan does not include '{action.module_feature}'."
        except Exception:  # noqa: BLE001
            return "Could not check the institute's plan; try again."
    return ""


def _catalogue_text() -> str:
    return json.dumps([a.catalogue_entry() for a in catalogue.ACTIONS.values()], ensure_ascii=False)


async def _platform_action(args: Dict[str, Any], ctx: ToolContext) -> str:
    action = catalogue.ACTIONS.get(str(args.get("action") or ""))
    if action is None:
        return json.dumps({"error": "unknown_action", "actions": list(catalogue.ACTIONS)})
    refusal = _gate(action, ctx)
    if refusal:
        return json.dumps({"error": "not_permitted", "message": refusal})
    params = args.get("params") if isinstance(args.get("params"), dict) else {}
    res = await action.check(params, ctx)
    out = res.for_model()
    if args.get("dry_run", True) or not res.ready():
        if not res.ready():
            out["next"] = "Ask the user for what is missing (problems/questions), then check again."
        else:
            out["next"] = ("Everything checks out. Open the page with open_page, then call platform_action again with "
                           "dry_run=false to show the confirmation card.")
        return json.dumps(out, ensure_ascii=False, default=str)[:14000]
    warnings = list(res.warnings)
    if action.background:
        res.details.append("Runs in the background after Confirm; progress shows on this card.")
    return await _propose_action(ctx, "platform_action", {"action": action.id, "prepared": res.prepared},
                                 res.summary, card={"details": res.details, "warnings": warnings, "page": res.page})


async def _perform_platform_action(args: Dict[str, Any], ctx: ToolContext) -> Dict[str, Any]:
    action = catalogue.ACTIONS.get(str((args or {}).get("action") or ""))
    if action is None:
        return {"ok": False, "message": "This action is no longer available."}
    refusal = _gate(action, ctx)
    if refusal:
        return {"ok": False, "message": refusal.split(" Do not retry.")[0]}
    prep = (args or {}).get("prepared") or {}
    if action.background:
        from . import jobs

        if not ctx.card_action_id or not ctx.session_id:
            return {"ok": False, "message": "This change can only be confirmed from its card."}
        jobs.start(action, prep, principal=ctx.principal, bearer_token=ctx.bearer_token,
                   session_id=ctx.session_id, nonce=ctx.card_action_id)
        return {"ok": True, "running": True, "message": f"Started: {action.title.lower()}. Progress shows on the card."}
    result = await action.perform(prep, ctx, catalogue.Progress())
    return {"ok": bool(result.get("ok")), "done_message": result.get("message"),
            "message": result.get("message"), "detail": result.get("detail")}


WRITE_PERFORMERS["platform_action"] = _perform_platform_action


def _fn(name: str, description: str, properties: Dict[str, Any], required: List[str]) -> Dict[str, Any]:
    return {"type": "function", "function": {"name": name, "description": description, "parameters": {
        "type": "object", "properties": properties, "required": required}}}


ASSISTANT_TOOLS["search_capabilities"] = ToolSpec(
    name="search_capabilities",
    schema=_fn("search_capabilities",
               "Search what the platform can do: features, where they are in the admin portal, the settings that "
               "control them and their limits (generated from the code, so it covers features help articles miss). "
               "Use it to find how something is done before doing or explaining it.",
               {"query": {"type": "string", "description": "The need in plain words, e.g. 'pause a student's fees'."}},
               ["query"]),
    executor=_search_capabilities,
    setting_key="search_help_knowledge",
    default_enabled=True,
    phase=1,
)

async def _find_in_code(args: Dict[str, Any], ctx: ToolContext) -> str:
    from .code_answer import find_in_code

    return await find_in_code(args, ctx)


ASSISTANT_TOOLS["find_in_code"] = ToolSpec(
    name="find_in_code",
    schema=_fn("find_in_code",
               "Answer a how-to, where-is or why-does-it question by reading the portal's own code (latest version), "
               "when the help articles have nothing that matches the exact task. Returns the steps with the real "
               "page, tab and button names, the page to open, and whether it is possible at all. Takes up to a "
               "minute; call it once per question, before ever saying something is not documented or not possible.",
               {"question": {"type": "string", "description": "The admin's question, complete and in plain words, "
                                                              "e.g. 'how do I attach a payment plan to a course'."},
                "page": {"type": "string", "description": "The admin page they are on, when known."}},
               ["question"]),
    executor=_find_in_code,
    setting_key="search_help_knowledge",
    default_enabled=True,
    phase=1,
)

ASSISTANT_TOOLS["read_attachment"] = ToolSpec(
    name="read_attachment",
    schema=_fn("read_attachment",
               "Read a file the user attached in this chat (its id is in the page context's attachments): columns, "
               "how many rows fill each, and sample rows.",
               {"attachment_id": {"type": "string"}}, ["attachment_id"]),
    executor=_read_attachment,
    # Files are read for the lead import today, so the tool follows the lead groups and the CRM plan.
    setting_key="crm_lead_intake",
    setting_keys_any=["crm_lead_intake", "audience_forms_edits"],
    module_feature="crm.leads",
    phase=2,
)

ASSISTANT_TOOLS["open_page"] = ToolSpec(
    name="open_page",
    schema=_fn("open_page",
               "Show the user a page of the admin portal while the chat stays open, e.g. the lead lists before "
               "importing into one, or the live sessions page before scheduling a class. Only admin portal paths "
               "you know (from search_capabilities, help articles or an action's 'page').",
               {"route": {"type": "string", "description": "Path such as /audience-manager/list"},
                "reason": {"type": "string", "description": "One short line shown to the user."}}, ["route"]),
    executor=_open_page,
    setting_key="search_help_knowledge",
    default_enabled=True,
    phase=1,
)

ASSISTANT_TOOLS["platform_action"] = ToolSpec(
    name="platform_action",
    schema=_fn("platform_action",
               "Do a job in the admin portal for the user, through the same steps their screen uses. ALWAYS call it "
               "first with dry_run=true: it resolves names, reads the institute's settings and records and returns "
               "problems/questions. Ask the user about every one of them (one short message, with the choices it "
               "found), then check again. When ready_to_propose is true, call open_page with its 'page', then call "
               "again with dry_run=false: that shows a confirmation card and changes nothing until the user presses "
               "Confirm. Never say it is done before the card reports it. Actions: " + _catalogue_text(),
               {"action": {"type": "string", "enum": sorted(catalogue.ACTIONS)},
                "params": {"type": "object", "description": "The action's params (see its schema above)."},
                "dry_run": {"type": "boolean", "description": "true = check only (default); false = show the card."}},
               ["action", "params"]),
    executor=_platform_action,
    # Offered when any action's group is on; each action checks its own group and plan feature again
    # (_gate) at proposal and at Confirm. Its own group is the live-class one. Every group starts off and
    # is switched on in AI access, like the other confirmed changes.
    setting_key="live_class_edits",
    setting_keys_any=ACTION_GROUPS,
    module_features_any=tuple(sorted({a.module_feature for a in catalogue.ACTIONS.values() if a.module_feature})),
    phase=3,
    mode="WRITE",
    opt_in=True,
)


# ── general changes: plan from the code, one card, check by reading back (api_plans) ──

GROUP_LABELS.setdefault("platform_api", "Changes worked out from the code (pilot: live classes, batches and enrolments)")


async def _plan_platform_change(args: Dict[str, Any], ctx: ToolContext) -> str:
    from . import api_plans

    task = str(args.get("task") or "").strip()
    if not task:
        return json.dumps({"error": "no_task", "message": "Say what should change, with names and dates."})
    if not ctx.session_id:
        return json.dumps({"error": "no_session"})
    answers = str(args.get("answers") or "").strip()
    key = ctx.session_id
    api_plans.live_start(key)
    try:
        return await _plan_with_progress(ctx, task, answers, key)
    finally:
        api_plans.live_end(key)


async def _plan_with_progress(ctx: ToolContext, task: str, answers: str, key: str) -> str:
    from ..assistant_service import _today_line
    from . import api_plans

    def step(name: str, args: Dict[str, Any]) -> None:
        api_plans.live_add(key, api_plans.describe_step(name, args))

    api_plans.live_add(key, "Understanding what you asked")
    run = api_plans.plan(ctx, task, answers, _today_line(), on_step=step)
    p = run.get("result") or {}
    def problems_of(plan_: Dict[str, Any]) -> List[str]:
        found = api_plans.validate_plan(plan_)
        return found or api_plans.probe_checks(plan_, api_plans._sync_get(ctx), ctx.principal.institute_id)

    if p.get("status") == "ready":
        api_plans.live_add(key, "Checking the plan against your data")
        problems = problems_of(p)
        if problems:  # one more go, told exactly what was wrong
            api_plans.live_add(key, "Fixing a detail in the plan")
            run = api_plans.plan(ctx, task, (answers + "\n\n" if answers else "") +
                                 "Your previous plan could not be used: " + "; ".join(problems), _today_line(),
                                 on_step=step)
            p = run.get("result") or {}
            problems = problems_of(p) if p.get("status") == "ready" else []
            if problems:
                return json.dumps({"status": "failed", "problems": problems,
                                   "next": "Tell the user this could not be planned safely; explain how to do it on the page."})
    if p.get("status") == "needs_input" and not p.get("questions"):
        run = api_plans.plan(ctx, task, (answers + "\n\n" if answers else "") + "You returned needs_input without "
                             "questions. Either ask the questions, or return ready.", _today_line(), on_step=step)
        p = run.get("result") or {}
    if not p:
        return json.dumps({"status": "failed", "error": run.get("error") or "no plan",
                           "next": "Tell the user it could not be worked out right now and how to do it on the page."})
    out: Dict[str, Any] = {k: p.get(k) for k in ("status", "summary", "changes", "current_state", "questions",
                                                  "not_possible_reason") if p.get(k)}
    if p.get("status") == "ready":
        ctx.db.rollback()
        out["plan_id"] = api_plans.save_plan(ctx.db, session_id=ctx.session_id, user_id=ctx.principal.user_id,
                                             institute_id=ctx.principal.institute_id, task=task, plan=p,
                                             planner={k: run.get(k) for k in ("cost_usd", "seconds", "turns", "model", "trace")})
        out["deletes"] = bool(p.get("deletes"))
        out["next"] = ("Call propose_platform_change with this plan_id now, writing nothing before it. After the "
                       "card is shown, write ONE short message: what will change, what stays, and to press Confirm.")
    elif p.get("status") == "needs_input":
        out["next"] = "Ask the user these questions in one short message, then call plan_platform_change again with the answers."
    else:
        out["next"] = ("Tell the user this cannot be done here yet and why; offer to pass it to the Vacademy team.")
    return json.dumps(out, ensure_ascii=False, default=str)[:12000]


async def _propose_platform_change(args: Dict[str, Any], ctx: ToolContext) -> str:
    from . import api_plans

    p = api_plans.load_plan(ctx.db, str(args.get("plan_id") or ""), session_id=ctx.session_id or "",
                            institute_id=ctx.principal.institute_id)
    if p is None:
        return json.dumps({"error": "no_plan", "message": "That plan is not in this chat or is over an hour old; plan again."})
    problems = api_plans.validate_plan(p)
    if problems:
        return json.dumps({"error": "invalid_plan", "problems": problems})
    details, warnings = api_plans.card_lines(p)
    return await _propose_action(ctx, "propose_platform_change", {"plan": p}, str(p.get("summary") or "Change"),
                                 card={"details": details, "warnings": warnings, "page": p.get("result_page")})


async def _perform_platform_change(args: Dict[str, Any], ctx: ToolContext) -> Dict[str, Any]:
    from . import api_plans, jobs

    p = (args or {}).get("plan") or {}
    if not ctx.card_action_id or not ctx.session_id:
        return {"ok": False, "message": "This change can only be confirmed from its card."}

    async def perform(prep: Dict[str, Any], jctx: Any, progress: Any) -> Dict[str, Any]:
        return await api_plans.execute(prep, jctx, progress)

    action = catalogue.Action(id="platform_change", title="Change in the portal", description="", params={},
                              group="platform_api", check=None, perform=perform, background=True)  # type: ignore[arg-type]
    jobs.start(action, p, principal=ctx.principal, bearer_token=ctx.bearer_token,
               session_id=ctx.session_id, nonce=ctx.card_action_id)
    return {"ok": True, "running": True, "message": "Started. Progress shows on the card."}


WRITE_PERFORMERS["propose_platform_change"] = _perform_platform_change

ASSISTANT_TOOLS["plan_platform_change"] = ToolSpec(
    name="plan_platform_change",
    schema=_fn("plan_platform_change",
               "Work out ANY change no platform_action covers in: live classes (edit a class, remove or move dates, "
               "add or remove a batch, combine classes, rename, time, link) and batches and enrolments (move a "
               "learner to another batch, add them to one more batch, extend access, make inactive, terminate, "
               "re-enrol, enrol a new learner, create or rename a batch). A planner reads the admin screen's code and "
               "the institute's current data and returns what will change and a plan_id (or questions, or why it "
               "cannot be done). Changes nothing. Takes from a few seconds to a few minutes.",
               {"task": {"type": "string", "description": "The change in full, in the user's words, with every name, "
                                                          "day, date and time they gave."},
                "answers": {"type": "string", "description": "The user's answers to the planner's earlier questions."}},
               ["task"]),
    executor=_plan_platform_change,
    setting_key="platform_api",
    phase=3,
    opt_in=True,
)

ASSISTANT_TOOLS["propose_platform_change"] = ToolSpec(
    name="propose_platform_change",
    schema=_fn("propose_platform_change",
               "Show the confirmation card for a plan from plan_platform_change. Nothing runs until the user presses "
               "Confirm; then the calls run and the result is read back and checked on the card.",
               {"plan_id": {"type": "string"}}, ["plan_id"]),
    executor=_propose_platform_change,
    setting_key="platform_api",
    phase=3,
    mode="WRITE",
    opt_in=True,
)


# ── the portal beside the chat (screen.py; run in the admin's browser by the chat stream) ──

GROUP_LABELS.setdefault("portal_agent", "Uses the portal beside the chat: opens pages, sets filters, fills forms (pilot)")


async def _screen_runs_in_the_browser(args: Dict[str, Any], ctx: ToolContext) -> str:
    return json.dumps({"error": "screen_only_in_the_portal",
                       "message": "This works only in the admin portal's chat, where the screen is beside it."})


async def _find_page(args: Dict[str, Any], ctx: ToolContext) -> str:
    from . import portal_map

    query = str(args.get("query") or "").strip()
    if not query:
        return json.dumps({"error": "no_query"})
    found = portal_map.find(ctx.db, query)
    return json.dumps({"pages": found, "note": None if found else "No page matched; try other words or the sidebar."},
                      ensure_ascii=False)[:9000]


def _register_screen_tools() -> None:
    from . import screen

    ASSISTANT_TOOLS["find_page"] = ToolSpec(
        name="find_page",
        schema=_fn("find_page",
                   "Find the admin portal page for something: its path, title, where it is in the sidebar, what it is "
                   "for and the tabs, filters and buttons seen on it. Instant; use it before screen_go instead of "
                   "guessing a path or exploring.",
                   {"query": {"type": "string", "description": "What the user wants to see or do, in a few words, "
                                                               "e.g. 'student fee dues', 'live class attendance'."}},
                   ["query"]),
        executor=_find_page,
        setting_key="portal_agent",
        phase=1,
        opt_in=True,
    )
    for name in screen.SCREEN_TOOLS:
        ASSISTANT_TOOLS[name] = ToolSpec(
            name=name,
            schema=screen.SCHEMAS[name],
            executor=_screen_runs_in_the_browser,
            setting_key="portal_agent",
            phase=1,
            opt_in=True,
        )


_register_screen_tools()

# ── setting the institute up (setup_guide.py) ──
from . import setup_guide  # noqa: E402,F401
