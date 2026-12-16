"""
Rebuild a PinnedPrincipal from the platform token stored against an MCP grant.

The MCP access token is NOT a platform credential — it is an opaque handle into
``mcp_oauth_token``. Each request resolves that handle to the approving user's
platform JWT and re-derives their identity through the SAME trust boundary the
Assistant uses (``resolve_pinned_principal``), so roles/permissions are read live
from the JWT's per-institute authorities map and the user is re-verified against
auth_service. Nothing about the caller's authority is cached on the grant.

Platform JWTs outlive a 1h MCP access token (30 days), but not a 30-day refresh
token — so ``refresh_platform_token`` exchanges the stored platform refresh token
for a fresh JWT when the old one stops verifying.
"""
from __future__ import annotations

import base64
import json
import logging
from typing import Optional, Tuple

import httpx

from ..config import Settings
from fastapi import HTTPException, status

from ..core import demo_read_only
from ..core.security import AuthServiceUnavailable, resolve_pinned_principal
from ..schemas.auth import PinnedPrincipal

logger = logging.getLogger(__name__)


async def build_pinned_principal(
    platform_token: Optional[str],
    institute_id: str,
    settings: Settings,
) -> PinnedPrincipal:
    """Verify a stored platform token and pin it to ``institute_id``.

    Raises the same HTTPException (401/403) the HTTP dependency raises; MCP
    handlers translate that into a protocol error. Raises AuthServiceUnavailable
    when auth-service could not answer.
    """
    # The read-only demo user gets no MCP access at all: a grant replays the stored
    # token on tool calls that can write, with no HTTP request of its own to judge.
    if demo_read_only.token_holds_role(platform_token):
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN,
                            detail="This is a demo. Changes are not saved.")
    return await resolve_pinned_principal(
        token=platform_token,
        client_id=institute_id,
        settings=settings,
        raise_on_unavailable=True,
    )


def shares_a_login(platform_refresh_token: Optional[str]) -> bool:
    """
    True when this refresh token is the browser's own, not one made for the connection.
    auth_service replaces a refresh token on use, so a shared one would soon be used up by
    the browser. Read without checking the signature: it only decides what to ask for.
    """
    try:
        payload = (platform_refresh_token or "").split(".")[1]
        claims = json.loads(base64.urlsafe_b64decode(payload + "=" * (-len(payload) % 4)))
        return isinstance(claims, dict) and "exp" in claims and claims.get("own") is not True
    except (IndexError, ValueError):
        return False


async def own_platform_login(
    platform_refresh_token: Optional[str],
    settings: Settings,
) -> Optional[Tuple[str, str]]:
    """
    A login of the connection's own, as (access, refresh), from the one the admin approved it
    with. The two then renew and end separately. Same failures as refresh_platform_token; when
    auth_service makes no separate login, the refresh token that was given is returned.
    """
    data = await _refresh_call({"token": platform_refresh_token, "separate": True}, settings)
    if not data or not data[0]:
        return None
    return data[0], data[1] or str(platform_refresh_token)


async def refresh_platform_token(
    platform_refresh_token: Optional[str],
    settings: Settings,
) -> Optional[str]:
    """
    Mint a fresh platform access token from a stored refresh token.

    auth_service: POST /auth-service/v1/refresh-token  {"token": "<refresh>"}
                  -> {"accessToken": "...", ...}   (camelCase)
    The answer may hold the next refresh token. It is not stored: auth_service keeps taking
    the one before, and nobody else uses this login.

    Returns None when the token is refused or the answer is unusable — the caller
    then fails the MCP request so the client re-runs the OAuth flow rather than
    retrying forever. Raises AuthServiceUnavailable when auth-service is unreachable
    or answers 5xx, because that says nothing about the token.
    """
    if not platform_refresh_token:
        return None
    data = await _refresh_call({"token": platform_refresh_token}, settings)
    return data[0] if data else None


async def _refresh_call(body: dict, settings: Settings) -> Optional[Tuple[Optional[str], Optional[str]]]:
    """(access, refresh) from auth_service, or None when it refuses or the answer is unusable."""
    url = f"{settings.auth_service_base_url}/auth-service/v1/refresh-token"
    try:
        async with httpx.AsyncClient(timeout=10.0) as client:
            response = await client.post(url, json=body)
    except httpx.RequestError as exc:
        logger.warning("MCP platform-token refresh could not reach auth-service: %s", exc)
        raise AuthServiceUnavailable(type(exc).__name__) from exc

    if response.status_code >= 500:
        logger.warning("MCP platform-token refresh got %s from auth-service", response.status_code)
        raise AuthServiceUnavailable(f"auth-service answered {response.status_code}")

    if response.status_code != 200:
        # Never log the response body — it carries tokens on success.
        logger.info("MCP platform-token refresh rejected with %s", response.status_code)
        return None

    try:
        data = response.json()
    except ValueError:
        logger.warning("MCP platform-token refresh returned a non-JSON body.")
        return None

    if not isinstance(data, dict):
        return None

    token = data.get("accessToken") or data.get("access_token")
    refresh = data.get("refreshToken") or data.get("refresh_token")
    return (
        token if isinstance(token, str) and token else None,
        refresh if isinstance(refresh, str) and refresh else None,
    )


__all__ = ["build_pinned_principal", "own_platform_login", "refresh_platform_token", "shares_a_login"]
