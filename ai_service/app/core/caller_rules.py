"""
Who may call the AI tools that the dashboard uses.

One table of (method, path) -> rule, checked before routing, for routes whose own code does
not ask for a sign-in. Two rules:

- STAFF: a signed-in person with a role other than a learner role, in the institute the
  request names (query `institute_id` / `instituteId`, else the `clientId` header); when the
  request names none, in any institute.
- SELF: the person in the path, or a platform admin.

Platform admins (SUPER_ADMIN_USER_IDS) always pass. Each rule is either always applied or
"staged": staged ones follow AI_CALLER_RULES_MODE: `log` (default) writes
AI_CALLER_WOULD_REFUSE and lets the request through, `enforce` answers 401 / 403, `off`
skips the staged rules.

Only the token is read here (signature and expiry). An unexpected error lets the request
through and is logged: the route's own checks still run.
"""
from __future__ import annotations

import json
import logging
import os
from typing import Any, List, NamedTuple, Optional, Tuple
from urllib.parse import parse_qs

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


def _claims(scope: dict) -> Optional[dict]:
    from ..config import get_settings
    from .security import _decode_jwt_token
    for value in _authorization_values(scope):
        value = value.strip()
        if value[:7].lower() == "bearer ":
            return _decode_jwt_token(value[7:].strip(), get_settings())
    return None


def _staff_institutes(claims: dict) -> set:
    found = set()
    authorities = claims.get("authorities")
    for institute, entry in (authorities.items() if isinstance(authorities, dict) else []):
        roles = entry.get("roles") if isinstance(entry, dict) else None
        if any(r and str(r).strip().upper() not in LEARNER_ROLES for r in (roles or [])):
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
    return (os.getenv("AI_CALLER_RULES_MODE") or "log").strip().lower()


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
        from starlette.responses import Response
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
            message = "Please sign in again." if status == 401 else "Only staff of this institute can do this."
            return Response(content=json.dumps({"detail": message}), status_code=status, media_type="application/json",
                            headers={"Cache-Control": "no-store"})
        except Exception:  # noqa: BLE001
            logger.exception("AI_CALLER_CHECK_FAILED")
            return None


__all__ = ["RULES", "Rule", "STAFF", "SELF", "rule_for", "refusal", "CallerRulesMiddleware"]
