import base64
import hashlib
import json
import logging
import re
import ssl
import threading
import time
from contextvars import ContextVar
from functools import lru_cache
from typing import Optional, Annotated

from fastapi import Depends, HTTPException, status, Request, Header
from fastapi.concurrency import run_in_threadpool
import jwt
from jwt import DecodeError, ExpiredSignatureError, PyJWTError as JWTError
import httpx

from ..config import (
    get_settings, Settings, ended_login_check_mode, is_legacy_jwt_key, legacy_key_mode, token_kind_mode,
    token_text_mode,
)
from ..schemas.auth import CustomUserDetails, AuthError, PinnedPrincipal
from . import account_match
from . import caller_rules
from . import demo_read_only
from . import institute_pin
from .recent_keys import RecentKeys

logger = logging.getLogger(__name__)


class AuthServiceUnavailable(Exception):
    """auth-service could not answer, which says nothing about the token."""


class AuthServiceUnreachable(AuthServiceUnavailable):
    """No answer came at all (no connection, or none in time): asking again would only wait again."""


def _is_unknown_username(response: httpx.Response) -> bool:
    """auth-service's answer for a username no account has. It comes out of its catch-all as 511."""
    return response.status_code == 511 and "could not found user" in response.text


def _auth_service_could_not_answer(response: httpx.Response) -> bool:
    """
    True for a 5xx, except auth-service's answer for an unknown username. That
    one is a real rejection, which a refresh can still recover from when the
    username has changed.
    """
    return response.status_code >= 500 and not _is_unknown_username(response)


def _extract_bearer(auth_header: Optional[str]) -> Optional[str]:
    """Return the raw token from an 'Authorization: Bearer <token>' header."""
    if not auth_header or not auth_header.startswith("Bearer "):
        return None
    return auth_header[len("Bearer "):]


def _key_bytes(secret: str) -> bytes:
    """
    Mirrors the Java side (common_service JwtService.keyFor): the secret STRING
    is BASE64-decoded to bytes before use. We pad to a valid base64 length first.
    """
    missing_padding = len(secret) % 4
    if missing_padding:
        secret = secret + "=" * (4 - missing_padding)
    return base64.b64decode(secret)


# A token as it is issued: three parts in the URL-safe alphabet joined by dots, with no
# padding, whitespace or other character anywhere.
_ISSUED_TEXT = re.compile(r"[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+")


def token_text_is_exact(token) -> bool:
    """
    True when token is written the one way a token is issued: three parts in the
    URL-safe alphabet joined by dots and nothing else, with a last part that is the
    canonical spelling of the bytes it decodes to (the same bytes can otherwise be
    written with another last character).

    Meant for a token whose signature has verified. Only the last part needs the
    second test: the signature is taken over the first two parts as they are written
    (PyJWT splits the text at its last dot and verifies the signature over everything
    before it, byte for byte: jwt/api_jws.py, _load and _verify_signature), so a change
    there does not verify. tests/test_token_text.py checks both.
    """
    if not isinstance(token, str) or _ISSUED_TEXT.fullmatch(token) is None:
        return False
    last = token.rsplit(".", 1)[1]
    try:
        decoded = base64.urlsafe_b64decode(last + "=" * (-len(last) % 4))
    except ValueError:
        return False
    return base64.urlsafe_b64encode(decoded).rstrip(b"=").decode("ascii") == last


# The declared path of the route whose dependency is checking a token, for the
# TOKEN_TEXT_NOT_EXACT line only. "-" where no dependency has said (web sockets, the
# middleware, the MCP server).
_route_being_served: ContextVar[str] = ContextVar("token_text_route", default="-")


def _note_route(request) -> None:
    """Keep the route's declared path (never the address as it was sent) for that line."""
    scope = getattr(request, "scope", None)
    path = getattr(scope.get("route") if isinstance(scope, dict) else None, "path", None)
    _route_being_served.set(path if isinstance(path, str) and path else "-")


# The lines about a token that verified are written once in an hour for the same user, the one
# about a login that could not be checked once in a minute for the same route. What each was
# written for, at most this many at a time; while a record is full its line is written for
# nothing else.
_LINE_INTERVAL_S = 3600.0
_UNCHECKED_INTERVAL_S = 60.0
_LINE_USERS = 10_000
_text_lines = RecentKeys(_LINE_INTERVAL_S, _LINE_USERS)             # the kind of the line and the user id
_kind_lines = RecentKeys(_LINE_INTERVAL_S, _LINE_USERS)             # the user id
_ended_lines = RecentKeys(_LINE_INTERVAL_S, _LINE_USERS)            # the user id and the route
_no_account_lines = RecentKeys(_LINE_INTERVAL_S, _LINE_USERS)       # the user id
_unchecked_lines = RecentKeys(_UNCHECKED_INTERVAL_S, _LINE_USERS)   # the route


def _refuse_inexact_text(kind: str, claims: dict, settings: Settings) -> bool:
    """
    For a token that verified but did not arrive written as it was issued. kind is
    "token" (its own text, see token_text_is_exact) or "authorization" (the header
    around it). Writes TOKEN_TEXT_NOT_EXACT, with nothing of the token in it, at most once
    per user, kind and hour (the user only spaces the lines and is not written), and returns
    whether AI_TOKEN_TEXT_MODE says to treat the token as not valid (enforce). In log mode,
    the default, the token counts like the text it was issued as.
    """
    mode = token_text_mode(settings)
    if _text_lines.put((kind, account_match.loggable_id(claims.get("user")))):
        logger.warning("TOKEN_TEXT_NOT_EXACT service=ai_service mode=%s kind=%s route=%s",
                       mode, kind, _route_being_served.get())
    return mode == "enforce"


def is_access_token(claims: dict) -> bool:
    """
    Whether a verified token is one a person signs in with: it carries the `authorities`
    claim as a JSON object. An empty object counts, its account has no institute.

    The tokens on the platform's key, and what they are:
    - what a sign-in is given for the dashboard, the learner portal or an embedded panel
      (auth_service), and the token of a guest lesson (services/tutor/demo.py): access tokens;
    - what a sign-in is given to renew itself with, at auth_service: "refresh";
    - what the sign-up forms of auth_service pass from step to step, which names an e-mail
      address or a phone number and no account: "other".

    Everything else is read elsewhere: the visitor tokens of app/site_assistant and
    app/demo_guide have keys of their own, and API keys, the internal service token and the
    MCP server's own tokens are not signed tokens. The MCP server replays an access token.
    """
    return isinstance(claims.get("authorities"), dict)


def _refuse_other_kind(claims: dict, settings: Settings) -> bool:
    """
    For a token that verified and is not an access token. Writes AI_TOKEN_KIND_NOT_ACCESS, at
    most once per user and hour, and returns whether AI_TOKEN_KIND_MODE says to treat the
    token as not valid (enforce). In log mode, the default, it signs its user in.
    """
    mode = token_kind_mode(settings)
    user_id = account_match.loggable_id(claims.get("user"))
    if _kind_lines.put(user_id):
        # A refresh token names its user and nothing the user may do.
        refresh = claims.get("user") and not any(name in claims for name in ("authorities", "permissions", "purpose"))
        logger.warning("AI_TOKEN_KIND_NOT_ACCESS kind=%s user=%s mode=%s",
                       "refresh" if refresh else "other", user_id, mode)
    return mode == "enforce"


class _NotAccepted(DecodeError):
    """The token verified and is still not taken; the line that says why has been written."""


def _require_accepted(token: str, claims: dict, settings: Settings) -> None:
    """
    What a token that verified with an accepted key has to be besides: written as it was
    issued (AI_TOKEN_TEXT_MODE) and an access token (AI_TOKEN_KIND_MODE). Raises _NotAccepted
    when it is not and that switch says enforce. Every token anybody signs in with comes
    through here.
    """
    if not token_text_is_exact(token) and _refuse_inexact_text("token", claims, settings):
        raise _NotAccepted("Token text is not exact")
    if not is_access_token(claims) and _refuse_other_kind(claims, settings):
        raise _NotAccepted("Token is not an access token")


def _verify(token: str, secret: str, settings: Settings) -> dict:
    """The claims when token verifies with secret and has not run out. Raises otherwise."""
    return jwt.decode(
        token,
        _key_bytes(secret),
        algorithms=[settings.jwt_algorithm],
        # verify_iat off: a token whose iat is ahead of this clock is valid too, so that a
        # second of skew against auth-service does not log people out. exp and nbf are checked.
        options={"verify_aud": False, "verify_iss": False, "verify_iat": False},
    )


def _decode_with(token: str, secret: str, settings: Settings) -> dict:
    claims = _verify(token, secret, settings)
    _require_accepted(token, claims, settings)
    return claims


# One INFO line per user per hour when a token verifies only with the previous key,
# so the sessions still on it can be counted before that key is removed.
_PREVIOUS_KEY_LOG_INTERVAL_S = 3600
_PREVIOUS_KEY_LOG_MAX_ENTRIES = 50_000
_previous_key_logged_at: dict = {}
_previous_key_log_lock = threading.Lock()


def _note_previous_key_use(claims: dict) -> None:
    user_id = str(claims.get("user") or "-")
    now = time.monotonic()
    with _previous_key_log_lock:
        last = _previous_key_logged_at.get(user_id)
        if last is not None and now - last < _PREVIOUS_KEY_LOG_INTERVAL_S:
            return
        if len(_previous_key_logged_at) >= _PREVIOUS_KEY_LOG_MAX_ENTRIES:
            _previous_key_logged_at.clear()
        _previous_key_logged_at[user_id] = now
    logger.info("Token verified with JWT_SECRET_KEY_PREVIOUS (user=%s)", user_id)


def _accepted_extra_keys(settings: Settings) -> list:
    """JWT_SECRET_KEY_ACCEPT as a list, without blanks or the keys already tried."""
    raw = getattr(settings, "jwt_secret_key_accept", "") or ""
    tried = {settings.jwt_secret_key, (getattr(settings, "jwt_secret_key_previous", "") or "").strip()}
    return [key for key in (part.strip() for part in raw.split(",")) if key and key not in tried]


# JWT_LEGACY_KEY_ACCEPTED is logged on use, at most once per user per five minutes,
# so a single open browser tab does not write a line for every request.
_LEGACY_KEY_LOG_INTERVAL_S = 300
_legacy_key_logged_at: dict = {}


def _note_legacy_key_use(claims: dict) -> None:
    user_id = str(claims.get("user") or "-")
    now = time.monotonic()
    with _previous_key_log_lock:
        last = _legacy_key_logged_at.get(user_id)
        if last is not None and now - last < _LEGACY_KEY_LOG_INTERVAL_S:
            return
        if len(_legacy_key_logged_at) >= _PREVIOUS_KEY_LOG_MAX_ENTRIES:
            _legacy_key_logged_at.clear()
        _legacy_key_logged_at[user_id] = now
    logger.info("JWT_LEGACY_KEY_ACCEPTED user=%s service=ai_service kind=%s exp=%s",
                user_id, _token_kind(claims), _expiry_day(claims))


def _token_kind(claims: dict) -> str:
    """'refresh' for a refresh-token-shaped token (no authorities/permissions), else 'access'."""
    return "refresh" if claims.get("authorities") is None and claims.get("permissions") is None else "access"


def _expiry_day(claims: dict) -> str:
    exp = claims.get("exp")
    try:
        return time.strftime("%Y-%m-%d", time.gmtime(int(exp)))
    except (TypeError, ValueError):
        return "-"


def _accept_legacy(settings: Settings) -> bool:
    return legacy_key_mode(settings) != "refuse"


def _decode_with_other_key(token: str, key: str, settings: Settings) -> Optional[dict]:
    """
    Claims when token verifies with key (a verification-only key), else None. When
    key is the old public key, SECURITY_JWT_LEGACY_KEY_MODE (else SECURITY_JWT_ACCEPT_LEGACY_KEY) decides: accepted and
    logged (JWT_LEGACY_KEY_ACCEPTED), or refused and logged (JWT_LEGACY_KEY_REFUSED).
    Raises _NotAccepted like _decode_with.
    """
    try:
        claims = _verify(token, key, settings)
    except Exception:
        return None
    legacy = is_legacy_jwt_key(key)
    if legacy and not _accept_legacy(settings):
        logger.info("JWT_LEGACY_KEY_REFUSED user=%s service=ai_service kind=%s exp=%s",
                    str(claims.get("user") or "-"), _token_kind(claims), _expiry_day(claims))
        return None
    # The key is accepted, so the rest counts, as in _decode_with. A token on a refused key
    # was answered above whatever it is, with none of the lines about its text or its kind.
    _require_accepted(token, claims, settings)
    if legacy and legacy_key_mode(settings) == "log":
        _note_legacy_key_use(claims)
    return claims


def _decode_jwt_token(token: str, settings: Settings) -> Optional[dict]:
    """
    Verify the HS256 signature and return the JWT claims, or None if invalid.

    Accepts JWT_SECRET_KEY and, when set, JWT_SECRET_KEY_PREVIOUS (verification
    only), like common_service JwtService, then any key in JWT_SECRET_KEY_ACCEPT.
    A verification-only key that is the old public key is accepted only while
    SECURITY_JWT_ACCEPT_LEGACY_KEY is true (the default).
    A token that verifies but is not written exactly as it was issued
    (TOKEN_TEXT_NOT_EXACT), or is not an access token (AI_TOKEN_KIND_NOT_ACCESS), is
    logged and, when AI_TOKEN_TEXT_MODE or AI_TOKEN_KIND_MODE is enforce, is invalid too.
    This does not mutate the cached settings object.
    """
    try:
        return _decode_with(token, settings.jwt_secret_key, settings)
    except _NotAccepted:
        return None
    except Exception as e:
        # Only a signature mismatch can be fixed by another key; an expired or
        # malformed token stays rejected.
        if isinstance(e, JWTError) and not isinstance(e, ExpiredSignatureError):
            try:
                claims = _decode_with_any_other_key(token, settings)
            except _NotAccepted:
                return None
            if claims is not None:
                return claims
        logger.error(f"JWT Validation failed: {e}")
        return None


def _decode_with_any_other_key(token: str, settings: Settings) -> Optional[dict]:
    """Claims when token verifies with JWT_SECRET_KEY_PREVIOUS or a key of JWT_SECRET_KEY_ACCEPT, else None."""
    previous = (getattr(settings, "jwt_secret_key_previous", "") or "").strip()
    if previous and previous != settings.jwt_secret_key:
        claims = _decode_with_other_key(token, previous, settings)
        if claims is not None:
            if not is_legacy_jwt_key(previous):
                _note_previous_key_use(claims)
            return claims
    for extra in _accepted_extra_keys(settings):
        claims = _decode_with_other_key(token, extra, settings)
        if claims is not None:
            return claims
    return None


# The bytes of an HS256, HS384 and HS512 signature.
_SIGNATURE_BYTES = (32, 48, 64)


def _as_issued(token: str) -> str:
    """
    The text a signed token was issued as, when token is another spelling of it that verifies;
    any other text as it is. Spellings of one token differ in the last part only (see
    token_text_is_exact), and that part is compared by the bytes it decodes to: the library's
    own decoder reads them here, and they are written the one way a token is issued.
    """
    if token.count(".") != 2:
        return token
    signed, last = token.rsplit(".", 1)
    try:
        signature = jwt.utils.base64url_decode(last)
    except ValueError:
        return token
    if len(signature) not in _SIGNATURE_BYTES:
        return token
    return signed + "." + base64.urlsafe_b64encode(signature).rstrip(b"=").decode("ascii")


def _login_key(token: str) -> str:
    """
    LoginCutoff.key in common_service: the login claim, else Java's String.hashCode as unsigned
    hex of the text the token was issued as. So a token has one key in every spelling of it that
    verifies, and a login that was logged out is found in each of them.
    """
    token = _as_issued(token)
    try:
        payload = token.split(".")[1]
        claim = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4))).get("sid")
        if isinstance(claim, str) and re.fullmatch(r"s[0-9a-f]{15}", claim):
            return claim
    except (IndexError, ValueError, AttributeError):
        pass
    value = 0
    for char in token:
        value = (31 * value + ord(char)) & 0xFFFFFFFF
    return format(value, "x")


def _fingerprint(token: str) -> str:
    """A login's token as one line of hex: what auth-service keeps of a login, and the key of _ended_logins."""
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


# Logins auth-service's answer has shown to be ended, by the fingerprint of the token, for a
# minute: a screen that reconnects every second is answered from here. A login that is live,
# or that could not be checked, is never on it.
ENDED_LOGIN_KEPT_S = 60.0
ENDED_LOGINS_KEPT = 10_000
_ended_logins = RecentKeys(ENDED_LOGIN_KEPT_S, ENDED_LOGINS_KEPT)


def _login_was_ended(token: str, claims: dict, user: dict) -> bool:
    """
    Same rule as common_service LoginCutoff: auth-service's answer for the user carries the
    moment their older logins were ended (password change, "log out everywhere"), and the
    fingerprint of the one login that was kept, and the single logins that were logged out.
    Whole seconds, as tokens carry them.
    """
    if _login_key(token) in (user.get("endedLogins") or ()):
        return True
    valid_after = user.get("loginsValidAfter")
    issued_at = claims.get("iat")
    if not isinstance(valid_after, (int, float)) or not isinstance(issued_at, (int, float)):
        return False
    if int(issued_at) >= int(valid_after) // 1000:
        return False
    return user.get("keptLogin") != _fingerprint(token)


def decode_access_token(token: str) -> Optional[dict]:
    """
    Verify an access token outside the HTTP dependency chain and return its
    claims, or None if it is missing/invalid (_decode_jwt_token).

    WebSockets cannot carry an Authorization header from a browser, so the voice
    socket verifies the token it is handed as its first message with this.
    """
    if not token:
        return None
    # No HTTP request to judge here (sockets spend on speech and models), so the
    # read-only demo user is refused outright.
    if demo_read_only.token_holds_role(token):
        return None
    return _decode_jwt_token(token, get_settings())


def _lookup_name(claims: dict) -> Optional[str]:
    """
    What auth-service finds the token's account by, whatever the token says about institutes:
    "null", '@', the username. A lookup as "null@<name>" is one without an institute, the one
    common_service JwtAuthFilter makes for a request without a clientId header. auth-service
    answers it for every account, a member switched off in one institute included, with no
    roles, and keeps the visit under no institute. (The username on its own, without the '@',
    is another lookup, and auth-service does not answer that one.) None when the token names
    nobody.
    """
    subject = claims.get("sub")
    username = account_match.clean_identifier(subject) if isinstance(subject, str) else None
    return f"null@{username}" if username else None


async def ended_login_refused(token: str, claims: dict, route: str) -> bool:
    """
    For the places that read a verified token without asking auth-service who the caller is
    (decode_access_token and the table of core/caller_rules.py): True when the token is to be
    answered like one that is not valid, because its login was ended (logout, password change,
    "log out everywhere"). auth-service's answer for the token's account and _login_was_ended
    decide, as they do for get_current_user. `route` names the place in the lines.

    AI_ENDED_LOGIN_CHECK_MODE=enforce gives True for an ended login. log (the default) writes
    AI_ENDED_LOGIN_TOKEN, at most once per user, route and hour, and gives False, so the request
    is served. A login that could not be checked counts as live: no answer in time, an answer
    about another account (core/account_match.py) or an answer without a user id. Its line is
    written at most once per route and minute. The token of a guest lesson
    (services/tutor/demo.py) has no login to ask about.

    When no account has the token's username any more, both modes give False, and
    LOGIN_ACCOUNT_NOT_FOUND is written, at most once per user and hour.

    auth-service is asked on every call, except about a login it has shown to be ended within
    the last minute (_ended_logins).
    """
    settings = get_settings()
    lookup_name = _lookup_name(claims)
    if lookup_name is None or claims.get("demo") or not getattr(settings, "client_secret", None):
        return False
    mode = ended_login_check_mode(settings)
    user_id = account_match.loggable_id(claims.get("user"))
    login = _fingerprint(token)
    remembered = login in _ended_logins
    if not remembered:
        ended, unchecked = False, None
        try:
            response = await _fetch_auth_user(lookup_name, settings)
            if _is_unknown_username(response):
                if _no_account_lines.put(user_id):
                    logger.warning("LOGIN_ACCOUNT_NOT_FOUND user=%s route=%s mode=%s", user_id, route, mode)
            elif response.status_code != 200:
                unchecked = f"auth-service answered {response.status_code}"
            else:
                found = response.json()
                if not account_match.is_own_account(claims, found):
                    unchecked = "auth-service answered for another account"
                elif not isinstance(found.get("userId"), str):
                    unchecked = "auth-service answered without a user id"
                else:
                    ended = _login_was_ended(token, claims, found)
        except Exception as e:  # noqa: BLE001 - not being able to check never refuses anyone
            unchecked = type(e).__name__
        if unchecked and _unchecked_lines.put(route):
            logger.warning("Login of user %s could not be checked on %s (%s); counted as live",
                           user_id, route, unchecked)
        if not ended:
            return False
        _ended_logins.put(login)
    if mode != "enforce":
        if _ended_lines.put((user_id, route)):
            logger.warning("AI_ENDED_LOGIN_TOKEN route=%s user=%s", route, user_id)
        return False
    if not remembered:
        logger.info("Login was ended before its token ran out (route=%s user=%s)", route, user_id)
    return True


def is_platform_staff(user) -> bool:
    """
    True only for a caller whose auth user id is on SUPER_ADMIN_USER_IDS: the
    gate for global writes (super-admin endpoints, credit rate, credit grants,
    model registry). Exact id match: ids are immutable, unlike usernames, which
    their owner can rename or case-vary. is_root_user and the ADMIN / ROOT_ADMIN
    roles are deliberately NOT staff signals (ordinary admins and learners carry
    them). Unset = nobody passes.
    """
    if not user:
        return False
    raw = get_settings().super_admin_user_ids or ""
    allowed = {uid.strip() for uid in raw.split(",") if uid.strip()}
    user_id = user.get("user_id") if isinstance(user, dict) else getattr(user, "user_id", None)
    return bool(user_id) and str(user_id).strip() in allowed


def jwt_institute_roles(authorization: Optional[str], institute_id: Optional[str]) -> Optional[set]:
    """
    The caller's roles in ONE institute, read from the verified JWT's
    per-institute authorities map, or None when the token is missing/invalid or
    names no such institute. Roles are uppercased with spaces/hyphens as '_'.

    is_root_user is not read: it is set for ordinary admins and learners, so it
    says nothing about membership of a particular institute.

    On a route that acts on an institute (core/institute_pin.py) the roles are compared
    with those auth-service gave for the caller; under AI_INSTITUTE_PIN_MODE=enforce only
    the ones held there now are returned.
    """
    token = _extract_bearer(authorization)
    if not token or not institute_id:
        return None
    payload = _decode_jwt_token(token, get_settings())
    if payload is None:
        return None
    authorities = payload.get("authorities")
    entry = authorities.get(str(institute_id)) if isinstance(authorities, dict) else None
    if not isinstance(entry, dict):
        return None
    return institute_pin.roles_held(str(institute_id), institute_pin.role_names(entry.get("roles")))


def require_institute_member(
    authorization: Optional[str],
    institute_id: Optional[str],
    *,
    admin: bool = False,
) -> None:
    """
    403 unless the bearer token is a member of `institute_id` (and, with
    admin=True, holds the ADMIN role there). Call it after get_current_user /
    get_optional_user has authenticated the caller; it adds the tenant check
    those do not make (they trust the clientId header verbatim).
    """
    roles = jwt_institute_roles(authorization, institute_id)
    if roles is None:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="You are not a member of this institute.",
        )
    if admin and "ADMIN" not in roles:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Only institute admins can do this.",
        )


async def get_optional_user(
    request: Request,
    authorization: Optional[str] = Header(None),
    settings: Settings = Depends(get_settings)
) -> Optional[CustomUserDetails]:
    """
    Extract and verify user from JWT token if present.
    Returns None if token is missing or invalid (no exception raised).
    This allows the endpoint to work for both authenticated and unauthenticated users.

    On a route of the table in core/caller_rules.py, which has taken the token for a sign-in
    and leaves the login to this lookup, a caller without a user here is asked about once
    more (caller_rules.refuse_ended_login): a login that was ended is then refused. Nobody is
    asked about again when auth-service could not answer the lookup for the clientId.
    """
    left_to_us = caller_rules.login_left_to_the_route(request)
    institute_pin.begin(request)
    user = None
    if authorization:
        _note_route(request)
        demo_read_only.enforce_request(request, authorization)
        verify_options = {"raise_on_unavailable": True} if left_to_us else {}
        try:
            with account_match.lookup_for(request):
                user = await _verify_and_fetch_user(authorization, _client_id_from_request(request), settings,
                                                    **verify_options)
        except AuthServiceUnreachable:
            return None
        except AuthServiceUnavailable:
            # Without a clientId the lookup named no institute, and auth-service answers none of
            # those: the login can still be asked about.
            if _client_id_from_request(request):
                return None
        except Exception as e:
            logger.warning(f"Optional auth failed: {e}")
    if user is None and left_to_us:
        await caller_rules.refuse_ended_login(request)
    return user


async def get_current_user(
    request: Request,
    authorization: Optional[str] = Header(None),
    settings: Settings = Depends(get_settings)
) -> CustomUserDetails:
    """
    Enforce authentication. Raises HTTPException if token is invalid or missing.
    """
    if not authorization:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing Authorization header"
        )

    _note_route(request)
    institute_pin.begin(request)
    demo_read_only.enforce_request(request, authorization)

    try:
        with account_match.lookup_for(request):
            user = await _verify_and_fetch_user(authorization, _client_id_from_request(request), settings)
        if not user:
             raise HTTPException(
                status_code=status.HTTP_401_UNAUTHORIZED,
                detail="User verification failed"
            )
        return user
    except AuthError as ae:
        raise HTTPException(status_code=ae.status_code, detail=ae.message)
    except Exception as e:
        logger.error(f"Authentication error: {e}")
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Could not validate credentials"
        )


def _client_id_from_request(request: Request) -> Optional[str]:
    """The institute this request declares, via the `clientId` header."""
    return request.headers.get("clientId") or request.headers.get("client_id")


@lru_cache(maxsize=1)
def _tls_settings() -> ssl.SSLContext:
    """
    httpx's own TLS settings, made once. Reading the trusted certificates takes many times
    longer than the rest of a client, and it would hold up the event loop on every lookup.
    """
    return httpx.create_ssl_context()


# Where auth-service answers for one user, below its base address.
_USER_LOOKUP_PATH = "/auth-service/v1/internal/user"


class _LookupLineWithoutQuery(logging.Filter):
    """
    httpx writes one line with the address of every request it sends. The query of a user
    lookup holds the username: that address is written without its query. Every other line
    stays as it is.
    """

    def filter(self, record: logging.LogRecord) -> bool:
        if isinstance(record.args, tuple):
            record.args = tuple(
                arg.copy_with(query=None) if isinstance(arg, httpx.URL) and arg.path.endswith(_USER_LOOKUP_PATH) else arg
                for arg in record.args)
        return True


logging.getLogger("httpx").addFilter(_LookupLineWithoutQuery())


async def _fetch_auth_user(full_username: str, settings: Settings) -> httpx.Response:
    """auth-service's answer for one user: the lookup every token check is made with."""
    headers = {
        "clientName": settings.client_name,
        "Signature": settings.client_secret, # Pass secret directly as Signature
        "Content-Type": "application/json"
    }

    # Auth Service internal route
    url = f"{settings.auth_service_base_url}{_USER_LOOKUP_PATH}"
    params = {
        "userName": full_username,
        "serviceName": settings.client_name
    }

    async with httpx.AsyncClient(verify=_tls_settings()) as client:
        return await client.get(url, headers=headers, params=params, timeout=5.0)


async def _verify_and_fetch_user(
    auth_header: str,
    client_id: Optional[str],
    settings: Settings,
    raise_on_unavailable: bool = False,
) -> Optional[CustomUserDetails]:
    """
    Internal logic to decode JWT and call Auth Service.

    Takes the institute id explicitly rather than a Request, so callers without
    an HTTP request in hand (the MCP server, which replays a stored token) reuse
    exactly this verification path. A route that acts on an institute may have
    auth-service asked about that one instead (institute_pin.institute_to_ask_about).

    With raise_on_unavailable, a failing auth-service raises AuthServiceUnavailable, and an
    unreachable one AuthServiceUnreachable, instead of returning None like a rejected token.

    The account auth-service returns becomes the caller only when it is the token's own
    (core/account_match.py). When it is not, and AI_ACCOUNT_MATCH_MODE is enforce, the
    result is None, as for a rejected token. So it is for an answer without a user id.
    """
    token = demo_read_only.sign_in_text(auth_header)
    if token is None:
        return None # Do not raise immediately to allow optional auth to fail gracefully if header is just wrong

    # 1. Decode and Validate JWT locally first (shared helper; does not mutate settings)
    payload = _decode_jwt_token(token, settings)
    if payload is None:
        return None
    # The token is what follows the scheme word. A header that holds the word again is
    # the same token written another way, so AI_TOKEN_TEXT_MODE decides here as well.
    if auth_header != "Bearer " + token and _refuse_inexact_text("authorization", payload, settings):
        return None
    username = payload.get("sub")
    if not username:
        logger.warning("JWT decoded but missing 'sub' claim")
        return None
    token_user = account_match.loggable_id(payload.get("user"))
        
    # 2. Call Auth Service (Internal API)
    if not settings.client_secret:
        logger.warning("CLIENT_SECRET not configured. Skipping Auth Service call. Returning JWT claims.")
        return _create_user_from_jwt_payload(payload)
        
    # 'clientId' (Institute ID) is required by Auth Service:
    # Java: final String instituteId = request.getHeader("clientId");
    # Java: final String usernameWithInstituteId = instituteId + "@" + jwtService.extractUsername(jwt);
    account_match.note_client_id(client_id)
    asked_about = institute_pin.institute_to_ask_about(client_id, payload, settings)
    if not asked_about:
         # Fallback: if no institute ID header, we can't construct the full username expected by Auth Service
         # But maybe Auth Service accepts just username if institute is implicit? 
         # Based on Java code, it strictly concatenates.
         # We'll try with just username if client_id is missing, or return JWT user.
         logger.warning("Missing 'clientId' header. Auth Service might reject user lookup.")
         full_username = username
    else:
         full_username = f"{asked_about}@{username}"

    try:
        response = await _fetch_auth_user(full_username, settings)

        if response.status_code == 200:
            try:
                data = response.json()
            except ValueError:
                # Not what auth-service answers, so it says nothing about the token.
                logger.warning("Auth Service answered without JSON for user %s", token_user)
                if raise_on_unavailable:
                    raise AuthServiceUnavailable("auth-service answered without JSON")
                return None
            # Before anything of the answer is used: it must be the token's own account.
            if not account_match.accepts(payload, data):
                return None
            if not isinstance(data, dict) or not isinstance(data.get("userId"), str):
                logger.warning("Auth Service answered without a user id for user %s", token_user)
                return None
            if _login_was_ended(token, payload, data):
                logger.info("Login was ended before its token ran out (user=%s)", data.get("userId"))
                if account_match.is_own_account(payload, data):
                    _ended_logins.put(_fingerprint(token))
                return None
            institute_pin.note_answer(payload, data)
            # Java serializes isRootUser as "rootUser" (Jackson boolean convention)
            is_root = data.get("rootUser", False) or data.get("isRootUser", False) or data.get("is_root_user", False)
            return CustomUserDetails(
                username=data.get("username", username),
                user_id=data.get("userId"),
                institute_id=asked_about,
                enabled=data.get("enabled", True),
                is_root_user=bool(is_root),
                roles=data.get("roles") or [],
                authorities=data.get("authorities") or []
            )
        else:
             logger.warning("Auth Service returned %s for user %s: %s", response.status_code, token_user, response.text)
             # Fallback to JWT if Auth Service fails? 
             # User said "verify via auth service". If verification fails, we should fail.
             if raise_on_unavailable and _auth_service_could_not_answer(response):
                 raise AuthServiceUnavailable(f"auth-service answered {response.status_code}")
             return None

    except httpx.RequestError as e:
        logger.error(f"Failed to connect to Auth Service: {e}")
        if raise_on_unavailable:
            raise AuthServiceUnreachable(type(e).__name__) from e
        return None

def _create_user_from_jwt_payload(payload: dict) -> CustomUserDetails:
    # Use 'user' claim for ID if present (from Java generateToken)
    user_id = payload.get("user")
    if not user_id:
        user_id = "unknown"

    # Extract is_root_user from JWT claims (Java puts "is_root_user": true/false)
    is_root = payload.get("is_root_user", False)

    return CustomUserDetails(
        username=payload.get("sub"),
        user_id=str(user_id),
        is_root_user=bool(is_root),
        roles=[],
        authorities=list(payload.get("authorities", {}).keys()) if isinstance(payload.get("authorities"), dict) else []
    )


async def get_pinned_principal(
    request: Request,
    authorization: Optional[str] = Header(None),
    settings: Settings = Depends(get_settings),
) -> PinnedPrincipal:
    """
    Trust boundary for the Vacademy Assistant.

    Produces a PinnedPrincipal locked to exactly ONE institute — the one named
    by the `clientId` header — and reads the caller's roles/permissions from the
    JWT's per-institute authorities map UNDER THAT INSTITUTE KEY ONLY.

    This is deliberately stricter than get_current_user, which flattens the
    authorities map to a list of institute ids and so cannot tell which roles
    belong to which institute. The backend does no per-institute RBAC and every
    ai_service->Java internal call runs with full service trust, so this pin is
    the authoritative scope for everything the Assistant is allowed to do.

    Raises:
        401 — missing/invalid token (via get_current_user).
        403 — no `clientId` header, or the user is not a member of that institute.
    """
    _note_route(request)
    institute_pin.begin(request)
    demo_read_only.enforce_request(request, authorization)
    with account_match.lookup_for(request):
        return await resolve_pinned_principal(
            token=_extract_bearer(authorization),
            client_id=_client_id_from_request(request),
            settings=settings,
        )


def _is_enrolled_in(user_id: str, institute_id: str) -> bool:
    """Whether the person has a running enrolment in the institute. False when that cannot be read."""
    from sqlalchemy import text
    from ..db import db_session
    try:
        with db_session() as db:
            return db.execute(text(
                "SELECT 1 FROM student_session_institute_group_mapping "
                "WHERE user_id = :u AND institute_id = :i AND status = 'ACTIVE' LIMIT 1"),
                {"u": user_id, "i": institute_id}).first() is not None
    except Exception:  # noqa: BLE001
        logger.warning("enrolment of user %s could not be read", user_id, exc_info=True)
        return False


async def resolve_pinned_principal(
    token: Optional[str],
    client_id: Optional[str],
    settings: Settings,
    raise_on_unavailable: bool = False,
) -> PinnedPrincipal:
    """
    The body of the Assistant trust boundary, without an HTTP request.

    Callers that hold a platform token and an institute id directly — the MCP
    server replays a stored token on every tool call — go through this so the
    verification, pinning and authorities-map rules stay in exactly one place.

    Raises the same HTTPExceptions as get_pinned_principal (401/403). With
    raise_on_unavailable, also AuthServiceUnavailable.
    """
    # 1. Enforce authentication (and liveness/enabled checks when CLIENT_SECRET
    #    is configured), with the verification every other sign-in goes through.
    if not token:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Missing Authorization header",
        )

    verify_options = {"raise_on_unavailable": True} if raise_on_unavailable else {}
    try:
        current_user = await _verify_and_fetch_user(f"Bearer {token}", client_id, settings, **verify_options)
    except AuthError as ae:
        raise HTTPException(status_code=ae.status_code, detail=ae.message)

    if not current_user:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Could not validate credentials",
        )

    # 2. Pin the institute. There is no implicit institute — the caller must
    #    declare which one this session is for.
    if not client_id:
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="Missing 'clientId' header: the institute for this session is not specified.",
        )

    # 3. Decode the JWT to read the per-institute authorities map. The map shape
    #    is {instituteId: {"roles": [...], "permissions": [...]}} — built by Java
    #    common_service UserRoleService.createInstituteRoleMap.
    payload = _decode_jwt_token(token, settings)
    if payload is None:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Could not validate credentials",
        )

    user_id = current_user.user_id or str(payload.get("user") or "")
    if not user_id:
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Token is missing a user id",
        )

    authorities = payload.get("authorities")
    entry = authorities.get(client_id) if isinstance(authorities, dict) else None

    if entry is None:
        # Two kinds of people work in an institute their sign-in does not list: the
        # platform's own staff (SUPER_ADMIN_USER_IDS), and a learner enrolled after
        # signing in. They pass the pin but carry NO per-institute roles/permissions,
        # so deny-by-default tool gating still applies.
        # is_root_user is not such a signal: ordinary learners carry it.
        if (is_platform_staff({"user_id": user_id})
                or await run_in_threadpool(_is_enrolled_in, user_id, client_id)):
            return PinnedPrincipal(
                user_id=user_id,
                institute_id=client_id,
                username=current_user.username,
                full_name=str(payload.get("fullname") or "") or None,
                roles=[],
                permissions=[],
                is_root_user=current_user.is_root_user,
            )
        logger.warning("PINNED_INSTITUTE_REFUSED reason=not_a_member user=%s", user_id)
        raise HTTPException(
            status_code=status.HTTP_403_FORBIDDEN,
            detail="User is not a member of the requested institute.",
        )

    roles = entry.get("roles") if isinstance(entry, dict) else None
    permissions = entry.get("permissions") if isinstance(entry, dict) else None

    return PinnedPrincipal(
        user_id=user_id,
        institute_id=client_id,
        username=current_user.username,
        full_name=str(payload.get("fullname") or "") or None,
        roles=list(roles or []),
        permissions=list(permissions or []),
        is_root_user=current_user.is_root_user,
    )
