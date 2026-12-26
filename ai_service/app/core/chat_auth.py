"""
Caller identity for the learner chatbot (/chat-agent).

The learner app sends its access token on every /chat-agent call (REST and the
fetch-based SSE stream). Installed apps of an older version send none, so a
setting decides about a request without a valid one:

* A request whose token is missing, expired, or names a different learner or
  institute is a *violation*.
* While `chatbot.text.require_auth` (env CHAT_REQUIRE_AUTH) is off, violations
  are served and counted ("shadow"): the counts show whom the setting would
  refuse.
* While it is on, the same violations are refused with 401/403.

Served or not, such a caller never gets the learner's own record: see
learner_record_open.

Tokens are verified locally (HS256, same secret as the Java services), and
who the caller is and which institutes they belong to are read from the
token. The JWT's per-institute `authorities` map is the membership check;
is_root_user is not read, because ordinary learners carry that flag.

auth-service is asked one thing, once per request that carries a valid token:
whether that login was ended (logout, password change, "log out everywhere"),
with the lookup and the rule get_current_user uses
(security.ended_login_refused). AI_ENDED_LOGIN_CHECK_MODE=log (the default)
writes AI_ENDED_LOGIN_TOKEN and serves the request; enforce treats the token
as invalid. When auth-service cannot answer, the request is served.
"""
from __future__ import annotations

import logging
import threading
import time
from collections import Counter
from dataclasses import dataclass, field
from typing import Optional

from fastapi import Depends, Header, HTTPException, Request, status

from ..config import chat_record_mode, get_settings
from .security import _extract_bearer, decode_access_token, ended_login_refused

logger = logging.getLogger(__name__)


@dataclass(frozen=True)
class ChatCaller:
    """Who is calling. `user_id` is None for a request without a valid token."""

    user_id: Optional[str] = None
    institute_ids: frozenset = field(default_factory=frozenset)
    locale: Optional[str] = None
    # Why the caller is anonymous ("missing" / "invalid"), for the shadow log.
    anonymous_reason: Optional[str] = None

    @property
    def authenticated(self) -> bool:
        return bool(self.user_id)


def require_auth_enabled() -> bool:
    from ..services.platform_settings_service import get_platform_setting

    try:
        return bool(
            get_settings().chat_require_auth
            or get_platform_setting("chatbot.text.require_auth", default=False)
        )
    except Exception:  # noqa: BLE001 — settings outage must not take chat down
        return bool(get_settings().chat_require_auth)


# ── shadow counters ──────────────────────────────────────────────────────────
# Per pod, reset on restart. Logged at most once a minute so a busy stream
# reconnect loop cannot flood the logs; also readable from the staff-only
# /chat-agent/debug endpoint.

_lock = threading.Lock()
_counts: Counter = Counter()
# "no_token GET /chat-agent/session/{session_id}/stream native": which calls and
# which clients would be cut off, so the flip can wait for old app builds.
_by_route: Counter = Counter()
_last_log = 0.0
_LOG_EVERY_S = 60.0


def _client_kind(user_agent: str, origin: str = "") -> str:
    """native = the Capacitor app (origin capacitor://localhost or http(s)://localhost,
    an Android WebView, an iOS WebView with no Safari token)."""
    ua, origin = (user_agent or "").lower(), (origin or "").lower()
    if origin.startswith("capacitor://") or origin in ("http://localhost", "https://localhost"):
        return "native"
    ios_webview = ("iphone" in ua or "ipad" in ua) and "safari" not in ua
    if ios_webview or "capacitor" in ua or "; wv)" in ua or "okhttp" in ua or "cfnetwork" in ua:
        return "native"
    if "mozilla" in ua:
        return "browser"
    return "other" if ua else "none"


def _route_key(kind: str, request: Optional[Request]) -> Optional[str]:
    if request is None:
        return None
    route = request.scope.get("route")
    path = getattr(route, "path", None) or request.url.path
    return f"{kind} {request.method} {path} {_client_kind(request.headers.get('user-agent', ''), request.headers.get('origin', ''))}"


def _count(kind: str, request: Optional[Request] = None) -> None:
    global _last_log
    with _lock:
        _counts[kind] += 1
        key = _route_key(kind, request)
        if key:
            _by_route[key] += 1
        now = time.monotonic()
        if now - _last_log < _LOG_EVERY_S:
            return
        _last_log = now
        snapshot = dict(_counts)
        routes = dict(_by_route.most_common(8))
    logger.warning(
        "[chat-auth] chat-agent request without a valid token or with a mismatched "
        "identity (served: require_auth is off) — totals since boot: %s; by route: %s",
        snapshot, routes,
    )


def shadow_counts() -> dict:
    with _lock:
        return dict(_counts)


def shadow_counts_by_route() -> dict:
    with _lock:
        return dict(_by_route.most_common(50))


def _violation(kind: str, detail: str, code: int, request: Optional[Request] = None) -> None:
    """Refuse when enforcing; otherwise count it and let the request through."""
    if require_auth_enabled():
        raise HTTPException(status_code=code, detail=detail)
    _count(kind, request)


# ── FastAPI dependency ───────────────────────────────────────────────────────


async def _live_claims(authorization: Optional[str] = Header(None)) -> Optional[dict]:
    """The claims of the request's token; None without a valid token or when its login was ended."""
    token = _extract_bearer(authorization)
    claims = decode_access_token(token) if token else None
    if claims and await ended_login_refused(token, claims, "chat_agent"):
        return None
    return claims


def get_chat_caller(request: Request, authorization: Optional[str] = Header(None),
                    claims: Optional[dict] = Depends(_live_claims)) -> ChatCaller:
    token = _extract_bearer(authorization)
    if not token:
        _violation("no_token", "Login required", status.HTTP_401_UNAUTHORIZED, request)
        return ChatCaller(anonymous_reason="missing")

    user_id = str((claims or {}).get("user") or "")
    if not user_id:
        # No valid token, or an ended login. The app refreshes before opening the
        # stream, so a steady stream of these means a client bug, not a learner problem.
        _violation("invalid_token", "Session expired — please log in again", status.HTTP_401_UNAUTHORIZED, request)
        return ChatCaller(anonymous_reason="invalid")

    authorities = claims.get("authorities")
    institute_ids = frozenset(str(k) for k in authorities) if isinstance(authorities, dict) else frozenset()
    locale = claims.get("locale") or claims.get("language")
    return ChatCaller(user_id=user_id, institute_ids=institute_ids, locale=str(locale) if locale else None)


# ── checks ───────────────────────────────────────────────────────────────────


def check_can_open(caller: ChatCaller, user_id: str, institute_id: str) -> None:
    """A learner may only open a session as themselves, in an institute they belong to."""
    if not caller.authenticated:
        return  # already counted / refused by get_chat_caller
    if str(user_id) != caller.user_id:
        _violation("user_mismatch", "You can only chat as yourself", status.HTTP_403_FORBIDDEN)
    if str(institute_id) not in caller.institute_ids:
        _violation("institute_mismatch", "You are not a member of this institute", status.HTTP_403_FORBIDDEN)


def check_owns_session(caller: ChatCaller, session_user_id: Optional[str]) -> None:
    """Only the learner who opened a session may read or write it."""
    if not caller.authenticated:
        return
    if str(session_user_id or "") != caller.user_id:
        _violation("session_mismatch", "This chat belongs to someone else", status.HTTP_403_FORBIDDEN)


def learner_record_open(caller_verified: bool, surface: str) -> bool:
    """May this turn use the learner's own record: name, courses, classes, tests, results,
    progress, points, a question to their teacher?

    Yes for a caller whose token names the session's learner in the session's institute.
    For anybody else the learner is only a name the client wrote down, so the chat goes on
    without the record (AI_CHAT_RECORD_MODE=log: with it).
    """
    if caller_verified is True:
        return True
    mode = chat_record_mode(get_settings())
    logger.info("AI_CHAT_RECORD_NOT_CONFIRMED surface=%s mode=%s", surface, mode)
    return mode == "log"


# ── rate limit ───────────────────────────────────────────────────────────────
# Each message is a billed LLM turn, also when a client sends the same one over
# and over. In-process sliding window: the limit counts per pod, so with N
# replicas a learner has N x the limit, still a cap.

_RATE_WINDOW_S = 60.0
_RATE_MAX = 12
_rate_lock = threading.Lock()
_rate_hits: dict = {}


def check_rate_limit(key: str) -> None:
    if not key:
        return
    now = time.monotonic()
    with _rate_lock:
        hits = [t for t in _rate_hits.get(key, ()) if now - t < _RATE_WINDOW_S]
        if len(hits) >= _RATE_MAX:
            _rate_hits[key] = hits
            raise HTTPException(
                status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                detail="You're sending messages very quickly — please wait a few seconds and try again.",
            )
        hits.append(now)
        _rate_hits[key] = hits
        # Opportunistic sweep so idle learners don't accumulate forever.
        if len(_rate_hits) > 5000:
            for k in [k for k, v in _rate_hits.items() if not v or now - v[-1] >= _RATE_WINDOW_S]:
                _rate_hits.pop(k, None)


__all__ = [
    "ChatCaller",
    "get_chat_caller",
    "check_can_open",
    "check_owns_session",
    "check_rate_limit",
    "learner_record_open",
    "require_auth_enabled",
    "shadow_counts",
    "shadow_counts_by_route",
]
