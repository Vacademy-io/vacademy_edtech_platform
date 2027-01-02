"""The demo user's sign-in for the framed app.

ai_service signs the read-only demo user in ONCE per process (per demo
institute) with DEMO_GUIDE_APP_USER / DEMO_GUIDE_APP_PASSWORD and hands the
same tokens to every visitor for 6 hours. It never signs in per visitor:
each sign-in revokes that user's earlier refresh tokens, so a second sign-in
would log out everyone already in the demo.

When the sign-in asks for a second step, it is answered with a code from the
demo user's authenticator (key: DEMO_GUIDE_APP_TOTP_SECRET, base32).

A failed sign-in is not retried for a minute, and the session opens without
the app (``app: null``).
"""
from __future__ import annotations

import asyncio
import base64
import binascii
import hashlib
import hmac
import logging
import os
import struct
import time
from typing import Any, Dict, Optional, Tuple

import httpx

from ..config import get_settings
from .settings import APP_SIGN_IN_TTL_SECONDS

logger = logging.getLogger(__name__)

LOGIN_PATH = "/auth-service/v1/login-root"
VERIFY_PATH = "/auth-service/v1/sign-in-step/verify"
CLIENT_NAME = "ADMIN_PORTAL"
# Tells the auth service that this client can answer the second step.
STEP_HEADERS = {"X-Client-Sign-In-Step": "1"}
TOTP_PERIOD_SECONDS = 30
TIMEOUT = 15.0
RETRY_AFTER_FAILURE_SECONDS = 60.0

# institute id -> (signed in at, tokens)
_tokens: Dict[str, Tuple[float, Dict[str, str]]] = {}
_failed_at: Dict[str, float] = {}
_lock = asyncio.Lock()


def reset() -> None:
    _tokens.clear()
    _failed_at.clear()


def credentials() -> Optional[Tuple[str, str]]:
    user = (os.getenv("DEMO_GUIDE_APP_USER") or "").strip()
    password = os.getenv("DEMO_GUIDE_APP_PASSWORD") or ""
    return (user, password) if user and password else None


def authenticator_key() -> Optional[bytes]:
    """The demo user's authenticator key, or None when it is not set or not base32."""
    text = "".join((os.getenv("DEMO_GUIDE_APP_TOTP_SECRET") or "").split()).rstrip("=").upper()
    if not text:
        return None
    try:
        return base64.b32decode(text + "=" * (-len(text) % 8)) or None
    except (binascii.Error, ValueError):
        logger.warning("demo-guide: DEMO_GUIDE_APP_TOTP_SECRET is not base32")
        return None


def totp_code(key: bytes, step: int) -> str:
    """The six-digit authenticator code of a 30-second step (RFC 6238, SHA-1)."""
    digest = hmac.new(key, struct.pack(">Q", step), hashlib.sha1).digest()
    at = digest[-1] & 0x0F
    return f"{(struct.unpack('>I', digest[at:at + 4])[0] & 0x7FFFFFFF) % 1_000_000:06d}"


def _json(resp: httpx.Response) -> Dict[str, Any]:
    try:
        data = resp.json()
    except ValueError:
        return {}
    return data if isinstance(data, dict) else {}


async def _answer_step(client: httpx.AsyncClient, base: str, asked: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """Answers the second step with the authenticator. None on any failure; never logs the code."""
    key, challenge, methods = authenticator_key(), asked.get("challenge"), asked.get("methods") or []
    if key is None or "TOTP" not in methods or not isinstance(challenge, str) or not challenge:
        logger.warning("demo-guide: demo user sign-in asks for a code and no authenticator can answer (key set: %s)",
                       key is not None)
        return None
    step = int(time.time()) // TOTP_PERIOD_SECONDS
    # Each code is accepted once. When another process has just used this one, the next one counts too.
    for offset in (0, 1):
        resp = await client.post(base + VERIFY_PATH, headers=STEP_HEADERS,
                                 json={"challenge": challenge, "method": "TOTP", "code": totp_code(key, step + offset),
                                       "remember_device": False})
        if resp.status_code == 200:
            return _json(resp)
        if _json(resp).get("code") != "SIGN_IN_STEP_WRONG_CODE":
            break
    logger.warning("demo-guide: demo user sign-in code answered HTTP %s", resp.status_code)
    return None


async def _sign_in(user: str, password: str, institute_id: str) -> Optional[Dict[str, str]]:
    """POST login-root (replaceable in tests). None on any failure; never logs the credentials."""
    base = get_settings().auth_service_base_url.rstrip("/")
    body = {"user_name": user, "password": password, "client_name": CLIENT_NAME, "institute_id": institute_id}
    try:
        async with httpx.AsyncClient(timeout=TIMEOUT) as client:
            resp = await client.post(base + LOGIN_PATH, json=body, headers=STEP_HEADERS)
            if resp.status_code != 200:
                logger.warning("demo-guide: demo user sign-in answered HTTP %s", resp.status_code)
                return None
            data: Optional[Dict[str, Any]] = _json(resp)
            if data.get("second_step_required"):
                data = await _answer_step(client, base, data)
                if data is None:
                    return None
    except httpx.HTTPError as exc:
        logger.warning("demo-guide: demo user sign-in failed (%s)", type(exc).__name__)
        return None
    access, refresh = data.get("accessToken"), data.get("refreshToken")
    if not isinstance(access, str) or not isinstance(refresh, str) or not access or not refresh:
        logger.warning("demo-guide: demo user sign-in returned no tokens")
        return None
    return {"accessToken": access, "refreshToken": refresh}


async def app_tokens(institute_id: Optional[str]) -> Optional[Dict[str, str]]:
    """{accessToken, refreshToken, instituteId} for the framed app, or None."""
    creds = credentials()
    if not institute_id or creds is None:
        return None
    now = time.monotonic()
    hit = _tokens.get(institute_id)
    if hit and now - hit[0] < APP_SIGN_IN_TTL_SECONDS:
        return {**hit[1], "instituteId": institute_id}
    async with _lock:
        now = time.monotonic()
        hit = _tokens.get(institute_id)
        if hit and now - hit[0] < APP_SIGN_IN_TTL_SECONDS:
            return {**hit[1], "instituteId": institute_id}
        if now - _failed_at.get(institute_id, -1e9) < RETRY_AFTER_FAILURE_SECONDS:
            return None
        tokens = await _sign_in(creds[0], creds[1], institute_id)
        if tokens is None:
            _failed_at[institute_id] = time.monotonic()
            return None
        _tokens[institute_id] = (time.monotonic(), tokens)
        _failed_at.pop(institute_id, None)
        return {**tokens, "instituteId": institute_id}
