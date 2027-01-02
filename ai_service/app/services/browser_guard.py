"""
Keeps a headless browser on public websites.

The browser runs inside our network and opens addresses that people type, so a
page must never be able to show it one of our own services. Two checks:

  1. every request the page starts is let through only when its host resolves to
     public addresses alone (the rules of services/safe_http);
  2. a redirect is followed by the browser itself and never reaches check 1, so
     the address each answer really came from is looked at as well.

Usage: attach() to the context before the first page opens, and check() after
the last thing was read from the page and before any of it is used:

    guard = await PublicPagesOnly().attach(context)
    ...
    png = await page.screenshot()
    await guard.check()
"""
from __future__ import annotations

import asyncio
import logging
from typing import Any, Dict, List, Optional
from urllib.parse import urlsplit

from . import safe_http

logger = logging.getLogger(__name__)

#: Content the page already holds: nothing is fetched for these.
_INLINE_SCHEMES = ("data", "blob", "about")
_LOOKUP_TIMEOUT_S = 5.0


class NotPublicError(Exception):
    """An answer came from an address that is not a public website."""


class PublicPagesOnly:
    """The guard of one capture (one browser context)."""

    def __init__(self) -> None:
        self._hosts: Dict[str, bool] = {}
        self._lookups: List["asyncio.Future[None]"] = []
        self._refused: Optional[str] = None

    async def attach(self, context: Any) -> "PublicPagesOnly":
        await context.route("**/*", self._on_request)
        context.on("response", self._on_response)
        return self

    async def allows(self, url: str) -> bool:
        """True for a public http(s) address. One lookup per host per capture."""
        try:
            parts = urlsplit(url)
            host = (parts.hostname or "").lower().rstrip(".")
            if parts.scheme in _INLINE_SCHEMES:
                return True
            if parts.scheme not in ("http", "https") or safe_http.host_is_blocked_name(host):
                return False
            if host not in self._hosts:
                port = parts.port or (443 if parts.scheme == "https" else 80)
                addresses = await safe_http._resolve_host(host, port)
                self._hosts[host] = bool(addresses) and all(safe_http.is_public_address(a) for a in addresses)
            return self._hosts[host]
        except (OSError, UnicodeError, ValueError):
            return False

    async def check(self) -> None:
        """Raises NotPublicError when any answer so far came from elsewhere."""
        pending, self._lookups = self._lookups, []
        if pending:
            await asyncio.wait(pending, timeout=_LOOKUP_TIMEOUT_S)
        if self._refused is not None:
            raise NotPublicError("That address is not a public website.")

    async def _on_request(self, route: Any, request: Any = None) -> None:
        try:
            allowed = await self.allows((request or route.request).url)
        except Exception:  # noqa: BLE001 — a check that fails is a refusal
            allowed = False
        try:
            if allowed:
                await route.continue_()
            else:
                await route.abort("blockedbyclient")
        except Exception as exc:  # noqa: BLE001 — the page was closed meanwhile
            logger.debug("[browser-guard] route already gone: %s", type(exc).__name__)

    def _on_response(self, response: Any) -> None:
        self._lookups.append(asyncio.ensure_future(self._note_address(response)))

    async def _note_address(self, response: Any) -> None:
        try:
            address = await response.server_addr()
        except Exception:  # noqa: BLE001 — the page was closed meanwhile
            return
        ip = str((address or {}).get("ipAddress") or "").strip("[]")
        if ip and not safe_http.is_public_address(ip):
            logger.warning("[browser-guard] an answer came from a non-public address; the capture is dropped")
            self._refused = self._refused or ip


__all__ = ["NotPublicError", "PublicPagesOnly"]
