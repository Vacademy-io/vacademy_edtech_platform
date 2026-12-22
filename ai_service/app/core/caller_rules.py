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
rules.

Only the token is read here (signature and expiry). An unexpected error is logged and
answered 503: this table is where these routes ask for the sign-in.

The table sees the address and the headers. A route whose institute is in the request body
or on a stored row also uses `staff_of_body_institute` or `is_staff_of` below.
"""
from __future__ import annotations

import json
import logging
import os
from typing import Any, Iterable, List, NamedTuple, Optional, Tuple
from urllib.parse import parse_qs

from fastapi import HTTPException, Request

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
    # The dashboard has always sent its sign-in on these, or nothing calls them.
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
    # Staged: some screens called these without the sign-in, or are yet to be confirmed.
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


def rule_for(method: str, path: str, base_path: str) -> Optional[Tuple[Rule, List[str]]]:
    segments = _segments(_relative(path, base_path))
    for rule in RULES:
        if rule.method in ("*", method) and _matches(rule.pattern, segments):
            return rule, segments
    return None


def _claims_of(authorization: Optional[str]) -> Optional[dict]:
    from ..config import get_settings
    from .security import _decode_jwt_token
    value = (authorization or "").strip()
    if value[:7].lower() != "bearer ":
        return None
    return _decode_jwt_token(value[7:].strip(), get_settings())


def _claims(scope: dict) -> Optional[dict]:
    for value in _authorization_values(scope):
        if value.strip()[:7].lower() == "bearer ":
            return _claims_of(value)
    return None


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


def is_staff_of(authorization: Optional[str], institute_id: Optional[str]) -> bool:
    """
    Whether the signed-in caller may use something that belongs to `institute_id` (a stored
    row, or an institute named in a request body): staff there, or a platform admin.

    True when there is nothing to compare: no institute, or no valid token. Asking for the
    sign-in itself is the table's job.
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
        raise HTTPException(status_code=403, detail="Only staff of this institute can do this.")


async def staff_of_body_institute(request: Request) -> None:
    """Route dependency: 403 when the request body names an institute the caller is not staff of."""
    try:
        body = await request.json()
    except Exception:  # noqa: BLE001 - not JSON: the route's own validation answers
        return
    for institute in set(_institutes_in(body)):
        require_staff_of(request.headers.get("authorization"), institute)


class CallerRulesMiddleware:
    """Applies RULES to every HTTP request before routing. Other paths pass straight through."""

    def __init__(self, app, base_path: Optional[str] = None):
        self.app = app
        self._base = base_path

    async def __call__(self, scope: dict, receive: Any, send: Any):
        if scope.get("type") == "http" and scope.get("method") != "OPTIONS":
            answer = self._check(scope)
            if answer is not None:
                await answer(scope, receive, send)
                return
        await self.app(scope, receive, send)

    def _check(self, scope: dict):
        rule = None
        try:
            found = rule_for(scope.get("method") or "", scope.get("path") or "",
                             self._base if self._base is not None else _base_path())
            if found is None:
                return None
            rule, segments = found
            mode = _mode() if rule.staged else "enforce"
            if mode == "off":
                return None
            refused = refusal(rule, segments, _claims(scope), _named_institute(scope))
            if refused is None:
                return None
            status, reason = refused
            logger.warning("%s reason=%s %s %s", "AI_CALLER_REFUSED" if mode == "enforce" else "AI_CALLER_WOULD_REFUSE",
                           reason, scope.get("method"), rule.pattern)
            if mode != "enforce":
                return None
            return self._answer(status, "Please sign in again." if status == 401 else "Only staff of this institute can do this.")
        except Exception:  # noqa: BLE001
            logger.exception("AI_CALLER_CHECK_FAILED")
            if rule is None or (rule.staged and _mode() != "enforce"):
                return None
            return self._answer(503, "This is not available right now. Please try again.")

    @staticmethod
    def _answer(status: int, message: str):
        from starlette.responses import Response
        return Response(content=json.dumps({"detail": message}), status_code=status, media_type="application/json",
                        headers={"Cache-Control": "no-store"})


__all__ = ["RULES", "Rule", "STAFF", "SELF", "rule_for", "refusal", "is_staff_of", "require_staff_of",
           "staff_of_body_institute", "CallerRulesMiddleware"]
