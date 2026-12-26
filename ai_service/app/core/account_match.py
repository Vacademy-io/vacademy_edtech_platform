"""
The account auth-service returns for a token must be the token's own.

A signed-in caller is looked up by username (core/security.py asks auth-service's internal
user route). Before the answer becomes the caller (user id, roles, authorities), it is
compared with the token by the rule of common_service JwtAuthFilter.issuedTo:

- the answer's `username` equals the token's `sub`. Both are cleaned as common_service
  TextSanitizer.cleanIdentifier cleans them, then compared exactly (letter case counts);
- the answer's `userId` equals the token's `user` claim, exactly. A token without that claim
  (absent, blank or not a string) is matched by the username alone, and so is an answer
  without a `userId`.

A field of the answer that is present but is not a JSON string is not the token's value. A
`userId` of null counts as absent; nobody is signed in from an answer without one
(security._verify_and_fetch_user).

The environment variable AI_ACCOUNT_MATCH_MODE says what a failed comparison means. It is
read each time one fails:

- `enforce` (the default, and any value other than `log`): the caller is treated as a caller
  whose token was rejected;
- `log`: the caller is built from the answer.

The check for an ended login (security.ended_login_refused) uses the token's own account only,
whatever this variable says: about another account it cannot tell. It has a line of its own for
that, not the next one.

Both modes write, at most once per token user in a minute:

    ACCOUNT_MATCH_FAILED mode=<log|enforce> path=<request path or -> token_user=<id> found_user=<id>

One more line refuses nothing. It is written, at most once in a minute for each of its two
kinds, when the lookup has no `clientId`, or one that is not written as the platform writes an
institute id (a UUID in lower case):

    LOOKUP_CLIENT_ID_UNUSUAL kind=<missing|shape> path=<request path or ->

The lines carry ids and the request path, never a username, a token or a header value. Both
limits are per process. The first keeps one time per token user (one for all tokens without
a user id) for at most MAX_TRACKED_USERS users: when that many have had a line within the
minute, further users get none until one of them is a minute old.
"""
from __future__ import annotations

import logging
import os
import re
import threading
import time
from contextlib import contextmanager
from contextvars import ContextVar
from typing import Any, Dict, Iterator, Optional

logger = logging.getLogger(__name__)

MODE_ENV = "AI_ACCOUNT_MATCH_MODE"
LOG = "log"
ENFORCE = "enforce"

LINE_INTERVAL_S = 60.0
MAX_TRACKED_USERS = 1000
MAX_LOGGED_PATH = 150
MAX_LOGGED_ID = 64

# common_service TextSanitizer: characters removed, and space look-alikes read as a space.
_INVISIBLE = re.compile("[\u200b-\u200f\u202a-\u202e\u2060-\u2064\u2066-\u2069\ufeff\u00ad]")
_SPACE_LOOKALIKES = re.compile("[\u00a0\u2000-\u200a\u2007\u2028\u2029\u202f\u205f\u3000]")
# White space as Java's String.strip() and isBlank() count it (Character.isWhitespace).
_JAVA_WHITESPACE = (
    "\t\n\x0b\x0c\r\x1c\x1d\x1e\x1f \u1680\u2000\u2001\u2002\u2003\u2004\u2005\u2006"
    "\u2008\u2009\u200a\u2028\u2029\u205f\u3000"
)
# What \s matches in a Java regular expression.
_JAVA_REGEX_SPACE = re.compile("[ \t\n\x0b\x0c\r]+")

# An institute id as the platform writes it: java.util.UUID.toString().
_INSTITUTE_ID = re.compile(r"[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
# What a line shows of an id: letters, digits and . _ : -
_NOT_IN_AN_ID = re.compile(r"[^0-9A-Za-z._:-]")

# The path of the request whose caller is being looked up; "-" when the lookup has no request.
_lookup_path: ContextVar[str] = ContextVar("account_match_lookup_path", default="-")

_lock = threading.Lock()
# token user id -> when its last ACCOUNT_MATCH_FAILED line was written
_failed_line_at: Dict[str, float] = {}
# kind -> when its last LOOKUP_CLIENT_ID_UNUSUAL line was written
_client_id_line_at: Dict[str, float] = {}


def _now() -> float:
    return time.monotonic()


def mode() -> str:
    """`log` when AI_ACCOUNT_MATCH_MODE says so (any letter case); unset, blank or anything else is `enforce`."""
    return LOG if (os.getenv(MODE_ENV) or "").strip().lower() == LOG else ENFORCE


def clean_identifier(value: Optional[str]) -> Optional[str]:
    """TextSanitizer.cleanIdentifier: no invisible characters and no white space."""
    if value is None:
        return None
    cleaned = _SPACE_LOOKALIKES.sub(" ", _INVISIBLE.sub("", value)).strip(_JAVA_WHITESPACE)
    return _JAVA_REGEX_SPACE.sub("", cleaned)


def claimed_user_id(claim: Any) -> Optional[str]:
    """JwtAuthFilter.claimedUserId: the token's `user` claim when it is a string that is not blank, else None."""
    return claim if isinstance(claim, str) and claim.strip(_JAVA_WHITESPACE) else None


def issued_to(username: Optional[str], token_user_id: Optional[str], found: Any) -> bool:
    """
    JwtAuthFilter.issuedTo, on auth-service's JSON answer. `username` is the token's cleaned
    `sub`, `token_user_id` its claimed user id or None.
    """
    if username is None or not isinstance(found, dict):
        return False
    found_username = found.get("username")
    if not isinstance(found_username, str) or username != clean_identifier(found_username):
        return False
    found_user_id = found.get("userId")
    return token_user_id is None or found_user_id is None or token_user_id == found_user_id


def is_own_account(claims: Any, found: Any) -> bool:
    """`issued_to` for the claims of a token as they are. Writes nothing."""
    claims = claims if isinstance(claims, dict) else {}
    subject = claims.get("sub")
    return issued_to(clean_identifier(subject) if isinstance(subject, str) else None,
                     claimed_user_id(claims.get("user")), found)


def matches(claims: Any, found: Any) -> bool:
    """
    Whether `found`, auth-service's answer for the token with these claims, is the token's own
    account, in both modes. A failed comparison writes ACCOUNT_MATCH_FAILED.
    """
    if is_own_account(claims, found):
        return True
    token_user = loggable_id(claimed_user_id(claims.get("user")) if isinstance(claims, dict) else None)
    if _due_for(token_user):
        logger.warning(
            "ACCOUNT_MATCH_FAILED mode=%s path=%s token_user=%s found_user=%s",
            mode(), _lookup_path.get(), token_user,
            loggable_id(found.get("userId") if isinstance(found, dict) else None),
        )
    return False


def accepts(claims: Any, found: Any) -> bool:
    """
    Whether the caller may be built from `found`: True when it `matches`, and in log mode.
    False means the caller is not signed in.
    """
    return matches(claims, found) or mode() == LOG


def note_client_id(client_id: Optional[str]) -> None:
    """Writes LOOKUP_CLIENT_ID_UNUSUAL for a lookup whose clientId is missing or not written as an institute id."""
    if not client_id:
        kind = "missing"
    elif isinstance(client_id, str) and _INSTITUTE_ID.fullmatch(client_id):
        return
    else:
        kind = "shape"
    now = _now()
    with _lock:
        last = _client_id_line_at.get(kind)
        if last is not None and now - last < LINE_INTERVAL_S:
            return
        _client_id_line_at[kind] = now
    logger.warning("LOOKUP_CLIENT_ID_UNUSUAL kind=%s path=%s", kind, _lookup_path.get())


@contextmanager
def lookup_for(request: Any) -> Iterator[None]:
    """The two lines, when written for a lookup made inside this block, name this request's path."""
    # The path the router matched, as demo_read_only.enforce_request reads it.
    scope = getattr(request, "scope", None)
    if isinstance(scope, dict):
        path = scope.get("path")
    else:
        path = getattr(getattr(request, "url", None), "path", None)
    token = _lookup_path.set(_loggable(path, MAX_LOGGED_PATH))
    try:
        yield
    finally:
        _lookup_path.reset(token)


def _due_for(token_user: str) -> bool:
    """True when a line may be written for this token user; the time is then on record."""
    now = _now()
    with _lock:
        last = _failed_line_at.get(token_user)
        if last is not None and now - last < LINE_INTERVAL_S:
            return False
        if last is None and len(_failed_line_at) >= MAX_TRACKED_USERS:
            for user in [u for u, at in _failed_line_at.items() if now - at >= LINE_INTERVAL_S]:
                del _failed_line_at[user]
            if len(_failed_line_at) >= MAX_TRACKED_USERS:
                return False
        _failed_line_at[token_user] = now
        return True


def loggable_id(value: Any) -> str:
    """An id as one bounded word of the characters ids are made of; "-" when there is none."""
    if isinstance(value, bool) or not isinstance(value, (str, int)):
        return "-"
    return _NOT_IN_AN_ID.sub("_", _loggable(str(value), MAX_LOGGED_ID))


def _loggable(text: Any, limit: int) -> str:
    """One bounded word of visible ASCII: the value comes from a request, a token or an answer."""
    if not isinstance(text, str) or not text:
        return "-"
    return "".join(c if " " < c < "\x7f" else "_" for c in text[:limit])


__all__ = ["MODE_ENV", "mode", "clean_identifier", "claimed_user_id", "issued_to", "is_own_account", "matches",
           "accepts", "note_client_id", "lookup_for", "loggable_id"]
