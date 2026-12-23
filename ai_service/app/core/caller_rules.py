"""
Who may call the AI tools that the dashboard uses.

One table of (method, path) -> rule, checked before routing, for routes whose own code does
not ask for a sign-in. Two rules:

- STAFF: a signed-in person with a role other than a learner role, in the institute the
  request names (query `institute_id` / `instituteId`, else the `clientId` header); when the
  request names none, in any institute.
- SELF: the person in the path, or a platform admin.

Platform admins (SUPER_ADMIN_USER_IDS) always pass. Each rule is either always applied or
"staged": staged ones follow AI_CALLER_RULES_MODE: `enforce` (default) answers 401 / 403,
`log` writes AI_CALLER_WOULD_REFUSE and lets the request through, `off` skips the staged
rules. INTERNAL_ROUTES lie under a pattern of the table and are not in it: they are for our
own services, whose requests carry the internal service token and nobody's sign-in.

A STAFF rule looks at the first institute it finds in that order, a route at the one it reads
itself. AI_CALLER_INSTITUTE_NAMES_MODE says what happens to a request that also names, in its
path, in the query or in a header, an institute the caller is not staff of: `log` (the
default, and any other value) serves it and writes AI_CALLER_WOULD_REFUSE
reason=institute_names_differ, `enforce` answers 403 where the rule itself is applied.

The rule is read from the token (signature, expiry, roles). A caller it lets pass must also
hold a login that has not been ended (logout, password change, "log out everywhere"): under
AI_ENDED_LOGIN_CHECK_MODE=enforce an ended one is "not signed in", under log (the default) it
is served and AI_ENDED_LOGIN_TOKEN is written (security.ended_login_refused). auth-service is
asked that by whoever has to ask it something anyway (`_own_sign_in`):

- a route that depends on get_current_user or get_pinned_principal asks there, and no ended
  login gets past those: the table asks nothing;
- a route that depends on get_optional_user asks there, and an ended login is nobody to it:
  the table leaves the question in the request, and get_optional_user finishes it
  (`refuse_ended_login`);
- for every other route the table asks. So it does for a route it cannot place, and for one
  that is added without a sign-in of its own.

That is one lookup per request. A route of the second kind makes a second one when its own gave
no user and no answer about the login: the request has no clientId header, the member is switched
off in that institute, or the account found is not the token's or there is none. With a clientId
header, an auth-service that could not answer is not asked again; one that could not be reached
never is.

An unexpected error is logged and answered 503: this table is where these routes ask for the
sign-in.

The table sees the address and the headers. A route whose institute is in the request body
or on a stored row also uses `staff_of_body_institute` or `is_staff_of` below, and one that
picks one institute out of several in its body `staff_of_every_institute`.
"""
from __future__ import annotations

import json
import logging
import os
from typing import Any, Iterable, Iterator, List, NamedTuple, Optional, Tuple
from urllib.parse import parse_qs

from fastapi import HTTPException, Request
from starlette.routing import Match

from .demo_read_only import _authorization_values, _base_path, _matches, _relative, _segments

logger = logging.getLogger(__name__)

STAFF = "STAFF"
SELF = "SELF"
LEARNER_ROLES = {"STUDENT", "PARENT", "GUARDIAN"}


class Rule(NamedTuple):
    method: str  # "*" is any
    pattern: str
    kind: str
    staged: bool


RULES: List[Rule] = [
    # The dashboard sends its sign-in on these, or nothing calls them.
    Rule("POST", "/institute/ai-settings/v1/update", STAFF, False),
    Rule("POST", "/institute/video-branding/v1/update", STAFF, False),
    Rule("POST", "/institute/video-style/v1/update", STAFF, False),
    Rule("GET", "/analytics/*/**", SELF, False),
    Rule("*", "/video/resume/**", STAFF, False),
    Rule("*", "/video/generate/**", STAFF, False),
    Rule("*", "/video/status/*", STAFF, False),
    Rule("*", "/video/route-preview", STAFF, False),
    Rule("*", "/validation/**", STAFF, False),
    Rule("*", "/auth-test/debug-settings", STAFF, False),
    Rule("*", "/content/embed", STAFF, False),
    Rule("*", "/content/embed-batch", STAFF, False),
    Rule("*", "/mathpix/**", STAFF, False),
    Rule("*", "/course/outline/v1/generate", STAFF, False),
    Rule("*", "/ai/chat-with-pdf/get/chat-list", STAFF, False),
    # Dashboard tools that spend the institute's credits.
    Rule("*", "/page-builder/v1/**", STAFF, False),
    Rule("*", "/html-doc/v1/**", STAFF, False),
    Rule("*", "/engagement/plan/draft/**", STAFF, False),
    Rule("*", "/engagement/plan/jobs/**", STAFF, False),
    Rule("*", "/engagement/plan/illustrate", STAFF, False),
    Rule("*", "/coding-question/generate", STAFF, False),
    Rule("*", "/transcript/generate-notes", STAFF, False),
    Rule("*", "/course/assist/v1/**", STAFF, False),
    Rule("*", "/utils/scrape-url", STAFF, False),
    Rule("*", "/admin/vimotion/v1/brand-kits/scrape", STAFF, False),
    # Staged, see AI_CALLER_RULES_MODE above.
    Rule("GET", "/institute/ai-settings/v1/get", STAFF, True),
    Rule("GET", "/institute/video-branding/v1/get", STAFF, True),
    Rule("GET", "/institute/video-style/v1/get", STAFF, True),
    Rule("*", "/course/ai/v1/generate", STAFF, True),
    Rule("*", "/course/content/v1/generate", STAFF, True),
    Rule("*", "/task-status/**", STAFF, True),
    Rule("*", "/ai/chat-with-pdf/**", STAFF, True),
    Rule("*", "/ai/get-question-pdf/**", STAFF, True),
    Rule("*", "/ai/get-question-audio/**", STAFF, True),
    Rule("*", "/ai/lecture/**", STAFF, True),
    Rule("*", "/ai/ll/**", STAFF, True),
    Rule("*", "/ai/presentation/**", STAFF, True),
    Rule("*", "/ai/question-metadata/**", STAFF, True),
    Rule("*", "/ai/retry/**", STAFF, True),
]


# (method, pattern) of the routes that ask for the internal service token
# (dependencies.require_internal_service_token) before their handler runs and refuse every other caller.
INTERNAL_ROUTES: List[Tuple[str, str]] = [
    ("POST", "/ai/presentation/ppt-anim-backfill"),
    ("GET", "/ai/presentation/ppt-anim-backfill/*"),
]


# The routes of the table with an institute in their path: the pattern, and which segment it is.
INSTITUTE_IN_PATH: List[Tuple[str, int]] = [("/validation/v1/institute/*/**", 3)]


def rule_for(method: str, path: str, base_path: str) -> Optional[Tuple[Rule, List[str]]]:
    segments = _segments(_relative(path, base_path))
    if any(method == internal and _matches(pattern, segments) for internal, pattern in INTERNAL_ROUTES):
        return None
    for rule in RULES:
        if rule.method in ("*", method) and _matches(rule.pattern, segments):
            return rule, segments
    return None


def _token_of(authorization: Optional[str]) -> Optional[str]:
    value = (authorization or "").strip()
    return value[7:].strip() if value[:7].lower() == "bearer " else None


def _token(scope: dict) -> Optional[str]:
    """The token this table reads: the one of the first Authorization header that carries a bearer token."""
    return next((token for token in map(_token_of, _authorization_values(scope)) if token is not None), None)


def _verified(token: Optional[str]) -> Optional[dict]:
    from ..config import get_settings
    from .security import _decode_jwt_token
    return _decode_jwt_token(token, get_settings()) if token is not None else None


def _claims_of(authorization: Optional[str]) -> Optional[dict]:
    return _verified(_token_of(authorization))


def _claims(scope: dict) -> Optional[dict]:
    return _verified(_token(scope))


def holds_staff_role(roles: Optional[Iterable[str]]) -> bool:
    """Any role but a learner's or a parent's; custom roles count as staff."""
    return any(r and str(r).strip().upper() not in LEARNER_ROLES for r in (roles or []))


def _staff_institutes(claims: dict) -> set:
    found = set()
    authorities = claims.get("authorities")
    for institute, entry in (authorities.items() if isinstance(authorities, dict) else []):
        roles = entry.get("roles") if isinstance(entry, dict) else None
        if holds_staff_role(roles):
            found.add(str(institute))
    return found


def _named_institute(scope: dict) -> Optional[str]:
    query = parse_qs((scope.get("query_string") or b"").decode("latin-1"))
    for key in ("institute_id", "instituteId"):
        if query.get(key) and query[key][0].strip():
            # Every value must be allowed, so a repeated parameter counts as a mismatch.
            return query[key][0].strip() if len(set(query[key])) == 1 else "\0"
    for name, value in scope.get("headers") or []:
        if name.lower() == b"clientid" and value.strip():
            return value.decode("latin-1").strip()
    return None


def _named_institutes(scope: dict, segments: List[str]) -> set:
    """
    Every institute the path, the query and the headers name, in each spelling a route may
    read: `institute_id` and `instituteId`, the `clientId` header and its other spelling
    `client_id` (security._client_id_from_request takes both).
    """
    query = parse_qs((scope.get("query_string") or b"").decode("latin-1"))
    named = [segments[at] for pattern, at in INSTITUTE_IN_PATH if _matches(pattern, segments)]
    named += [value for key in ("institute_id", "instituteId") for value in query.get(key) or []]
    named += [value.decode("latin-1") for name, value in scope.get("headers") or []
              if name.lower() in (b"clientid", b"client_id")]
    return {name.strip() for name in named} - {""}


def refusal(rule: Rule, segments: List[str], claims: Optional[dict], institute: Optional[str]) -> Optional[Tuple[int, str]]:
    """None when the caller may go on, else (status, reason)."""
    from .security import is_platform_staff
    if not claims:
        return 401, "not_signed_in"
    user_id = str(claims.get("user") or "")
    if is_platform_staff({"user_id": user_id}):
        return None
    if rule.kind == SELF:
        return None if user_id and user_id == segments[1] else (403, "another_person")
    staff_of = _staff_institutes(claims)
    if not staff_of:
        return 403, "not_staff"
    if institute and institute not in staff_of:
        return 403, "another_institute"
    return None


def _mode() -> str:
    return (os.getenv("AI_CALLER_RULES_MODE") or "enforce").strip().lower()


def _mode_of(rule: Rule) -> str:
    return _mode() if rule.staged else "enforce"


# ── more than one institute in a request ─────────────────────────────────────

# Set in a request's scope once the line about the institutes it names is written.
_NAMES_WRITTEN = "app.caller_rules.institute_names_written"


def _staff_of_all(claims: dict, institutes: set) -> bool:
    """Whether the caller is staff of each of the institutes, or a platform admin."""
    from .security import is_platform_staff
    return is_platform_staff({"user_id": str(claims.get("user") or "")}) or institutes <= _staff_institutes(claims)


def _names_refused(scope: dict, rule: Rule) -> bool:
    """
    For a request that names an institute the caller is not staff of, next to one they are:
    writes the line, once per request, and says whether it is refused
    (AI_CALLER_INSTITUTE_NAMES_MODE). A rule that only logs is not applied to these names either.
    """
    wanted = (os.getenv("AI_CALLER_INSTITUTE_NAMES_MODE") or "").strip().lower()
    mode = "enforce" if wanted == "enforce" and _mode_of(rule) == "enforce" else "log"
    if _NAMES_WRITTEN not in scope:
        scope[_NAMES_WRITTEN] = True
        _write_refusal(mode, "institute_names_differ", scope.get("method"), rule)
    return mode == "enforce"


# ── a login that was ended ───────────────────────────────────────────────────

SIGN_IN_AGAIN = "Please sign in again."
NOT_STAFF_HERE = "Only staff of this institute can do this."
NO_STORE = {"Cache-Control": "no-store"}

# What the route of a request does about its caller, see `_own_sign_in`.
REQUIRED = "required"
OPTIONAL = "optional"

# Under this key of a request's scope the table leaves (rule, mode, token, claims) for get_optional_user.
_LOGIN_LEFT = "app.caller_rules.login_left_to_the_route"


def _calls(dependant: Any) -> Iterator[Any]:
    """Everything a route depends on, its dependencies' dependencies included."""
    for dependency in dependant.dependencies:
        yield dependency.call
        yield from _calls(dependency)


def _own_sign_in(scope: dict) -> Optional[str]:
    """
    REQUIRED when the route this request goes to depends on get_current_user or
    get_pinned_principal, OPTIONAL when it depends on get_optional_user. None for every other
    route, and when the route cannot be told. The route is the first one that takes the
    request, as Starlette's router chooses it.
    """
    from .security import get_current_user, get_optional_user, get_pinned_principal
    try:
        route = next(r for r in scope["app"].router.routes if r.matches(scope)[0] is Match.FULL)
        calls = set(_calls(route.dependant))
    except Exception:  # noqa: BLE001 - no such route, or one of another kind: the table asks
        return None
    if get_current_user in calls or get_pinned_principal in calls:
        return REQUIRED
    return OPTIONAL if get_optional_user in calls else None


async def _login_is_refused(scope: dict, rule: Rule, mode: str, claims: dict) -> bool:
    """Whether a caller the rule lets pass is to be answered as not signed in, because the login was ended."""
    from .security import ended_login_refused
    own = _own_sign_in(scope)
    if own == REQUIRED:
        return False
    token = _token(scope) or ""
    if own == OPTIONAL:
        scope[_LOGIN_LEFT] = (rule, mode, token, claims)
        return False
    return await ended_login_refused(token, claims, rule.pattern)


def login_left_to_the_route(request: Any) -> bool:
    """Whether the table left it to this request's own sign-in to learn that the login was ended."""
    scope = getattr(request, "scope", None)
    return isinstance(scope, dict) and _LOGIN_LEFT in scope


async def refuse_ended_login(request: Any) -> None:
    """
    For get_optional_user, on a request for which `login_left_to_the_route`, when its lookup
    gave no user: the table's 401 when the login was ended and the rule is applied. That
    lookup may already have shown the login to be ended, and then auth-service is not asked
    again. It has no answer about the login for a request without a clientId header, or for a
    member who is switched off in that institute.
    """
    from .security import ended_login_refused
    rule, mode, token, claims = request.scope[_LOGIN_LEFT]
    if not await ended_login_refused(token, claims, rule.pattern):
        return
    _write_refusal(mode, "not_signed_in", request.scope.get("method"), rule)
    if mode == "enforce":
        raise HTTPException(status_code=401, detail=SIGN_IN_AGAIN, headers=dict(NO_STORE))


def _write_refusal(mode: str, reason: str, method: Optional[str], rule: Rule) -> None:
    logger.warning("%s reason=%s %s %s", "AI_CALLER_REFUSED" if mode == "enforce" else "AI_CALLER_WOULD_REFUSE",
                   reason, method, rule.pattern)


# ── an institute in the body, or on a stored row ─────────────────────────────

def is_staff_of(authorization: Optional[str], institute_id: Optional[str]) -> bool:
    """
    Whether the signed-in caller may use something that belongs to `institute_id` (a stored
    row, or an institute named in a request body): staff there, or a platform admin.

    True when there is nothing to compare: no institute, or no valid token. Asking for the
    sign-in itself, and whether its login was ended, is the table's job: a route that uses
    this must have a rule in RULES.
    """
    from .security import is_platform_staff
    wanted = str(institute_id or "").strip()
    claims = _claims_of(authorization) if wanted else None
    if not claims:
        return True
    return is_platform_staff({"user_id": claims.get("user")}) or wanted in _staff_institutes(claims)


def _institutes_in(body: Any) -> List[str]:
    """`institute_id` / `instituteId` of a JSON body, and of each entry of its `items`."""
    if not isinstance(body, dict):
        return []
    items = body.get("items")
    parts = [body] + [i for i in (items if isinstance(items, list) else []) if isinstance(i, dict)]
    return [str(p[k]) for p in parts for k in ("institute_id", "instituteId") if p.get(k)]


def require_staff_of(authorization: Optional[str], institute_id: Optional[str]) -> None:
    """403 unless `is_staff_of`."""
    if not is_staff_of(authorization, institute_id):
        logger.warning("AI_CALLER_REFUSED reason=another_institute_named")
        raise HTTPException(status_code=403, detail=NOT_STAFF_HERE)


async def staff_of_body_institute(request: Request) -> None:
    """Route dependency: 403 when the request body names an institute the caller is not staff of."""
    try:
        body = await request.json()
    except Exception:  # noqa: BLE001 - not JSON: the route's own validation answers
        return
    for institute in set(_institutes_in(body)):
        require_staff_of(request.headers.get("authorization"), institute)


def staff_of_every_institute(request: Request, *parts: Any) -> None:
    """
    For a route that acts on one of the institutes its body may name, and has checked that one
    with `require_staff_of`: 403 when any of the given parts of the body names an institute the
    caller is not staff of, under AI_CALLER_INSTITUTE_NAMES_MODE like the query and the headers.
    """
    authorization = request.headers.get("authorization")
    if all(is_staff_of(authorization, institute) for part in parts for institute in _institutes_in(part)):
        return
    found = rule_for(request.method, request.scope.get("path") or "", _base_path())
    if found is not None and _mode_of(found[0]) != "off" and _names_refused(request.scope, found[0]):
        raise HTTPException(status_code=403, detail=NOT_STAFF_HERE)


class CallerRulesMiddleware:
    """Applies RULES to every HTTP request before routing. Other paths pass straight through."""

    def __init__(self, app, base_path: Optional[str] = None):
        self.app = app
        self._base = base_path

    async def __call__(self, scope: dict, receive: Any, send: Any):
        if scope.get("type") == "http" and scope.get("method") != "OPTIONS":
            answer = await self._check(scope)
            if answer is not None:
                await answer(scope, receive, send)
                return
        await self.app(scope, receive, send)

    async def _check(self, scope: dict):
        rule = None
        try:
            found = rule_for(scope.get("method") or "", scope.get("path") or "",
                             self._base if self._base is not None else _base_path())
            if found is None:
                return None
            rule, segments = found
            mode = _mode_of(rule)
            if mode == "off":
                return None
            claims = _claims(scope)
            refused = refusal(rule, segments, claims, _named_institute(scope))
            if refused is None and rule.kind == STAFF \
                    and not _staff_of_all(claims, _named_institutes(scope, segments)) and _names_refused(scope, rule):
                return self._answer(403, NOT_STAFF_HERE)
            if refused is None and await _login_is_refused(scope, rule, mode, claims):
                refused = 401, "not_signed_in"
            if refused is None:
                return None
            status, reason = refused
            _write_refusal(mode, reason, scope.get("method"), rule)
            if mode != "enforce":
                return None
            return self._answer(status, SIGN_IN_AGAIN if status == 401 else NOT_STAFF_HERE)
        except Exception:  # noqa: BLE001
            logger.exception("AI_CALLER_CHECK_FAILED")
            if rule is None or (rule.staged and _mode() != "enforce"):
                return None
            return self._answer(503, "This is not available right now. Please try again.")

    @staticmethod
    def _answer(status: int, message: str):
        from starlette.responses import Response
        return Response(content=json.dumps({"detail": message}), status_code=status, media_type="application/json",
                        headers=dict(NO_STORE))


__all__ = ["RULES", "INTERNAL_ROUTES", "INSTITUTE_IN_PATH", "Rule", "STAFF", "SELF", "rule_for", "refusal",
           "login_left_to_the_route", "refuse_ended_login", "is_staff_of", "require_staff_of", "staff_of_body_institute",
           "staff_of_every_institute", "CallerRulesMiddleware"]
