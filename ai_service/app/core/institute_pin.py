"""
The institute a route acts on is the one auth-service is asked about, and a role counts there
for as long as auth-service says it is held (AI_INSTITUTE_PIN_MODE).

A sign-in (security.get_current_user, get_optional_user) asks auth-service about the caller in
one institute, the one of the clientId header, and the answer lists what the account holds
there now. The routes for institute API keys, model keys, credits, limits and plans act on the
institute in their path, query or body, and read the caller's roles in it from the token
(security.jwt_institute_roles), which lists the roles of the day it was issued. Each of them
depends on `acts_on_institute`. Then these lines are written, each at most once per user, route
and hour:

- AI_INSTITUTE_HEADER_DIFFERS route=<route> user=<id>: the header names another institute than
  the one the route acts on, or none (header=missing at the end of the line);
- AI_ROLE_NOT_LIVE route=<route> user=<id>: the token carries a role in that institute that
  auth-service's answer for it does not.

`log` (the default, and any other value) does nothing else. With `enforce`:

- auth-service is asked about the institute the route acts on, whatever the header names. That
  is the one lookup of the sign-in, not a second one;
- of the roles in the token only those in the answer count, and an account that holds nothing
  in the institute any more is not a member of it.

What stays as it is in both modes: the internal service token, which these routes look at
before they look at the caller; platform staff (SUPER_ADMIN_USER_IDS); a caller whose token does
not list the institute, who is not a member of it; and a caller about whom there is no answer to
go by (no lookup is configured, the answer has no list of authorities or is about another
account): their token decides.
"""
from __future__ import annotations

import logging
from contextvars import ContextVar
from typing import Any, Iterable, Optional

from fastapi import Request

from ..config import institute_pin_mode
from . import account_match
from .recent_keys import RecentKeys

logger = logging.getLogger(__name__)

LINE_INTERVAL_S = 3600.0
LINES_KEPT = 10_000
# (user id, route) of the lines written within the hour. While a record is full its line is
# written for nobody else.
_header_lines = RecentKeys(LINE_INTERVAL_S, LINES_KEPT)
_role_lines = RecentKeys(LINE_INTERVAL_S, LINES_KEPT)

# Under this key of a request's scope `acts_on_institute` leaves (route, institute).
_ACTS_ON = "app.institute_pin.acts_on"


class _Acting:
    """What is known about the institute of the request that is being served."""

    __slots__ = ("route", "institute", "user", "enforce", "header_missing", "is_staff", "answered", "asked_about", "held")

    def __init__(self, route: str, institute: str) -> None:
        self.route = route
        self.institute = institute
        self.user = "-"
        self.enforce = False
        self.header_missing = False
        self.is_staff = False
        self.answered = False                       # auth-service has answered for this caller
        self.asked_about: Optional[str] = None      # the institute it was asked about
        self.held: Optional[set] = None             # what the account holds there, None when that is not known


# Set by each sign-in for its own request: to None on a route that does not act on an institute.
_acting: ContextVar[Optional[_Acting]] = ContextVar("acting_institute", default=None)


async def acts_on_institute(request: Request) -> None:
    """
    Route dependency, next to a sign-in: the route acts on the institute named by `institute_id`
    in its path, else in the query of a GET, else in the JSON body. A request that names none is
    signed in under its clientId header.
    """
    institute: Any = request.path_params.get("institute_id")
    if institute is None:
        institute = request.query_params.get("institute_id") if request.method == "GET" else await _in_body(request)
    if isinstance(institute, str) and institute:
        request.scope[_ACTS_ON] = (getattr(request.scope.get("route"), "path", None) or "-", institute)


async def _in_body(request: Request) -> Any:
    try:
        body = await request.json()
    except Exception:  # noqa: BLE001 - not JSON: the route's own validation answers
        return None
    return body.get("institute_id") if isinstance(body, dict) else None


def begin(request: Any) -> None:
    """For a sign-in, before its lookup: from here on the institute is the one of this request."""
    scope = getattr(request, "scope", None)
    acts_on = scope.get(_ACTS_ON) if isinstance(scope, dict) else None
    _acting.set(_Acting(*acts_on) if acts_on else None)


def institute_to_ask_about(client_id: Optional[str], claims: dict, settings: Any) -> Optional[str]:
    """
    The institute auth-service is asked about for the token with these verified claims: the one
    of the clientId header, or under enforce the one the route acts on.
    """
    acting = _acting.get()
    if acting is None:
        return client_id
    from .security import is_platform_staff
    acting.user = account_match.loggable_id(claims.get("user"))
    acting.enforce = institute_pin_mode(settings) == "enforce"
    acting.header_missing = not client_id
    acting.is_staff = is_platform_staff({"user_id": claims.get("user")})
    acting.asked_about = client_id
    authorities = claims.get("authorities")
    listed = isinstance(authorities, dict) and acting.institute in authorities
    if listed and not acting.is_staff and client_id != acting.institute:
        _write_header_differs(acting)
        if acting.enforce:
            acting.asked_about = acting.institute
    return acting.asked_about


def note_answer(claims: dict, found: dict) -> None:
    """Keeps what auth-service's answer says about the caller's roles, for `roles_held`."""
    acting = _acting.get()
    if acting is None:
        return
    from .security import is_platform_staff
    acting.is_staff = acting.is_staff or is_platform_staff({"user_id": found.get("userId")})
    acting.answered = True
    authorities = found.get("authorities")
    if isinstance(authorities, list) and account_match.is_own_account(claims, found):
        acting.held = role_names(authorities)


def roles_held(institute: str, roles: set) -> Optional[set]:
    """
    For security.jwt_institute_roles: which of `roles`, the ones the token carries in the
    institute, count for this request. None when the caller is not a member of it any more.
    """
    acting = _acting.get()
    if acting is None or not acting.answered or acting.is_staff:
        return roles
    if acting.asked_about != institute:
        _write_header_differs(acting)
        return None if acting.enforce else roles
    held = acting.held
    if held is None or (held and roles <= held):
        return roles
    if _role_lines.put((acting.user, acting.route)):
        logger.warning("AI_ROLE_NOT_LIVE route=%s user=%s", acting.route, acting.user)
    if not acting.enforce:
        return roles
    return roles & held if held else None


def role_names(values: Optional[Iterable[Any]]) -> set:
    """Role names in the one form they are compared in: upper case, with spaces and hyphens as '_'."""
    return {str(v).strip().upper().replace("-", "_").replace(" ", "_") for v in (values or []) if v}


def _write_header_differs(acting: _Acting) -> None:
    if _header_lines.put((acting.user, acting.route)):
        logger.warning("AI_INSTITUTE_HEADER_DIFFERS route=%s user=%s%s", acting.route, acting.user,
                       " header=missing" if acting.header_missing else "")


__all__ = ["acts_on_institute", "begin", "institute_to_ask_about", "note_answer", "roles_held", "role_names"]
