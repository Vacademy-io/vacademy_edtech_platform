"""Which browser origins may call ai_service with credentials (staged).

The app-wide CORSMiddleware (app_factory) echoes any origin with credentials.
This middleware sits outside it and checks the Origin of cross-origin requests:

  * https on a platform or brand domain, or any subdomain of one
    (CORS_PLATFORM_DOMAINS overrides the built-in list);
  * https on an institute custom domain: a host in institute_domain_routing,
    looked up through admin-core's public resolve endpoint and cached, the same
    lookup auth-service uses for login return URLs (OAuthReturnUrlPolicy);
  * the installed apps' own origins, exactly (CORS_APP_ORIGINS);
  * a browser extension (chrome-extension://...) on the lead-agent extension
    paths only (EXTENSION_PATH_MARK): the extension sends its own token header
    and no cookies (credentials: 'omit');
  * any origin on the visitor side of the site assistant (SITE_ASSISTANT_PATH),
    a chat widget institutes put on their own websites. It sends no cookies, so
    an origin not covered above is answered WITHOUT
    Access-Control-Allow-Credentials. Its admin routes are not included;
  * any other loopback origin (a local dev server): with CORS_ALLOW_LOCALHOST
    true, as any allowed origin; otherwise answered WITHOUT
    Access-Control-Allow-Credentials, so a page on localhost can call with a
    bearer header but never with the browser's cookies.

CORS_STRICT_MODE:
  * ``log``: nothing changes. An origin enforce mode would refuse is
    logged as ``CORS_WOULD_REFUSE origin=<origin> path=<path>``, at most once
    per origin per hour. Hosts that still need the lookup are looked up in the
    background, so no request waits on it.
  * ``enforce`` (default): such a request is answered 403 without CORS headers.

Requests without an Origin, same-origin requests, and the demo guide's paths
(DemoGuideCorsMiddleware has its own rule) pass through untouched.
"""
from __future__ import annotations

import asyncio
import logging
import os
import re
import time
from typing import Any, Callable, Dict, Optional, Set
from urllib.parse import urlsplit

import httpx

logger = logging.getLogger(__name__)

Scope = Dict[str, Any]

DEFAULT_PLATFORM_DOMAINS = (
    "vacademy.io,vacademy.ai,vimotion.ai,vidyayatan.com,voomsales.com,"
    "examezy.com,evalezy.com,tutezy.ai,telleo.ai,letstalkvet.com"
)
# Capacitor on iOS and Android (http://localhost on builds before Capacitor 6), and Electron.
DEFAULT_APP_ORIGINS = (
    "capacitor://localhost,ionic://localhost,https://localhost,http://localhost,capacitor-electron://-"
)
RESOLVE_PATH = "/admin-core-service/public/domain-routing/v1/resolve"
DEMO_GUIDE_PATH_MARK = "/demo-guide/v1"
EXTENSION_PATH_MARK = "/lead-agent/v1/ext/"
EXTENSION_SCHEMES = ("chrome-extension://", "moz-extension://")
# /sessions and what is below it, and /look; /site-assistant/v1/admin is for our own portals only.
SITE_ASSISTANT_PATH = re.compile(r"^/(?:[^/]+/)?site-assistant/v1/(?:sessions(?:/|$)|look$)")
LOOPBACK_HOSTS = ("localhost", "127.0.0.1", "::1")
KNOWN_TTL_S = 600
UNKNOWN_TTL_S = 60
MAX_CACHE_ENTRIES = 5000
LOG_INTERVAL_S = 3600
LOG_MAX_ENTRIES = 10000
MAX_LOGGED_LENGTH = 200


def _flag(name: str, default: bool = False) -> bool:
    raw = (os.getenv(name) or "").strip().lower()
    return default if not raw else raw in ("1", "true", "yes", "on")


def _normalize_host(host: Optional[str]) -> str:
    return (host or "").strip().lower().rstrip(".")


def _split_list(raw: Optional[str], default: str) -> list:
    value = raw if raw and raw.strip() else default
    return [part.strip().lower().rstrip(".") for part in value.split(",") if part.strip()]


def clean(value: Optional[str]) -> str:
    """One line, bounded, no control characters: the values come from the request."""
    if value is None:
        return "-"
    one_line = re.sub(r"[\x00-\x20\x7f]+", "_", value)
    return one_line[:MAX_LOGGED_LENGTH]


class OriginPolicy:
    def __init__(self, admin_core_base_url: str, platform_domains: Optional[str] = None,
                 app_origins: Optional[str] = None, allow_localhost: bool = False):
        self.admin_core_base_url = (admin_core_base_url or "").rstrip("/")
        self.platform_domains = _split_list(platform_domains, DEFAULT_PLATFORM_DOMAINS)
        self.app_origins = set(_split_list(app_origins, DEFAULT_APP_ORIGINS))
        self.allow_localhost = allow_localhost
        self._cache: Dict[str, tuple] = {}
        self._in_flight: Set[str] = set()
        self._tasks: Set[asyncio.Task] = set()

    @staticmethod
    def _parse(origin: Optional[str]):
        if not origin:
            return None
        try:
            parts = urlsplit(origin.strip())
            host = parts.hostname
        except ValueError:
            return None
        if parts.scheme.lower() not in ("http", "https") or not host or "@" in (parts.netloc or ""):
            return None
        return parts.scheme.lower(), _normalize_host(host)

    def is_platform_host(self, host: str) -> bool:
        return any(host == d or host.endswith("." + d) for d in self.platform_domains)

    def is_loopback_dev_origin(self, origin: Optional[str]) -> bool:
        """A loopback origin that is not an installed app's exact origin (a local dev server)."""
        if not origin or origin.strip().lower() in self.app_origins:
            return False
        parsed = self._parse(origin)
        return parsed is not None and parsed[1] in LOOPBACK_HOSTS

    def quick_decision(self, origin: Optional[str]) -> Optional[bool]:
        """True/False when known without a network call; None when the host needs the lookup."""
        if origin and origin.strip().lower() in self.app_origins:
            return True
        parsed = self._parse(origin)
        if parsed is None:
            return False
        scheme, host = parsed
        if host in LOOPBACK_HOSTS:
            return self.allow_localhost
        if scheme != "https":
            return False
        if self.is_platform_host(host):
            return True
        cached = self._cache.get(host)
        if cached and cached[1] > time.monotonic():
            return cached[0]
        return None

    async def is_allowed(self, origin: Optional[str]) -> bool:
        quick = self.quick_decision(origin)
        if quick is not None:
            return quick
        return await self._is_routed_host(self._parse(origin)[1])

    def look_up_later(self, origin: Optional[str]) -> None:
        parsed = self._parse(origin)
        if parsed is None or parsed[1] in self._in_flight:
            return
        host = parsed[1]
        self._in_flight.add(host)

        async def run() -> None:
            try:
                await self._is_routed_host(host)
            finally:
                self._in_flight.discard(host)

        try:
            task = asyncio.get_running_loop().create_task(run())
        except RuntimeError:
            self._in_flight.discard(host)
            return
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def _is_routed_host(self, host: str) -> bool:
        now = time.monotonic()
        cached = self._cache.get(host)
        if cached and cached[1] > now:
            return cached[0]
        try:
            known = await self._lookup(host)
        except Exception as exc:  # noqa: BLE001 - no clear answer is never "unknown host"
            logger.warning("Could not check the origin host %s: %s", clean(host), type(exc).__name__)
            return bool(cached and cached[0])
        if len(self._cache) >= MAX_CACHE_ENTRIES:
            self._cache.clear()
        self._cache[host] = (known, now + (KNOWN_TTL_S if known else UNKNOWN_TTL_S))
        return known

    async def _lookup(self, host: str) -> bool:
        """First label as the subdomain, and for a bare domain its wildcard row, as the portals resolve it."""
        first_dot = host.find(".")
        if first_dot < 0:
            return False
        rest = host[first_dot + 1:]
        if "." in rest and await self.row_exists(rest, host[:first_dot]):
            return True
        return await self.row_exists(host, "*")

    async def row_exists(self, domain: str, subdomain: str) -> bool:
        """Raises when admin-core gives no clear answer."""
        if not self.admin_core_base_url:
            raise RuntimeError("admin-core base URL is not set")
        async with httpx.AsyncClient(timeout=2.0) as client:
            response = await client.get(self.admin_core_base_url + RESOLVE_PATH,
                                        params={"domain": domain, "subdomain": subdomain})
        if response.status_code == 404:
            return False
        if 200 <= response.status_code < 300:
            return True
        raise RuntimeError(f"resolve answered {response.status_code}")


def _header(scope: Scope, name: bytes) -> Optional[str]:
    for key, value in scope.get("headers") or []:
        if key == name:
            return value.decode("latin-1")
    return None


def _is_extension_call(origin: str, path: str) -> bool:
    return EXTENSION_PATH_MARK in path and origin.strip().lower().startswith(EXTENSION_SCHEMES)


def _without_credentials(send: Callable) -> Callable:
    """Drops Access-Control-Allow-Credentials, so the browser keeps cookie-carrying responses from the page."""
    async def wrapped(message: Dict[str, Any]) -> None:
        if message.get("type") == "http.response.start":
            message = dict(message)
            message["headers"] = [(k, v) for k, v in message.get("headers") or []
                                  if k.lower() != b"access-control-allow-credentials"]
        await send(message)
    return wrapped


def _same_origin(origin: str, scope: Scope) -> bool:
    host = _header(scope, b"host")
    if not host:
        return False
    try:
        return urlsplit(origin.strip()).netloc.lower() == host.strip().lower()
    except ValueError:
        return False


class StagedCorsMiddleware:
    def __init__(self, app: Callable, policy: Optional[OriginPolicy] = None, mode: Optional[str] = None):
        self.app = app
        if policy is None:
            policy = OriginPolicy(
                os.getenv("ADMIN_CORE_SERVICE_BASE_URL", "http://admin-core-service:8072"),
                os.getenv("CORS_PLATFORM_DOMAINS"),
                os.getenv("CORS_APP_ORIGINS"),
                _flag("CORS_ALLOW_LOCALHOST"),
            )
        self.policy = policy
        raw_mode = (mode if mode is not None else os.getenv("CORS_STRICT_MODE", "enforce")) or "log"
        self.enforce = raw_mode.strip().lower() == "enforce"
        self._logged_at: Dict[str, float] = {}
        logger.info("CORS origin check in %s mode", "enforce" if self.enforce else "log")

    def _log_once(self, event: str, origin: str, path: str) -> None:
        key = origin.strip().lower()
        now = time.monotonic()
        last = self._logged_at.get(key)
        if last is not None and now - last < LOG_INTERVAL_S:
            return
        if len(self._logged_at) >= LOG_MAX_ENTRIES:
            self._logged_at.clear()
        self._logged_at[key] = now
        logger.info("%s origin=%s path=%s", event, clean(origin), clean(path))

    async def __call__(self, scope: Scope, receive: Callable, send: Callable) -> None:
        if scope.get("type") != "http":
            await self.app(scope, receive, send)
            return
        path = scope.get("path") or ""
        origin = _header(scope, b"origin")
        if origin is None or DEMO_GUIDE_PATH_MARK in path or _same_origin(origin, scope) \
                or _is_extension_call(origin, path):
            await self.app(scope, receive, send)
            return
        if not self.policy.allow_localhost and self.policy.is_loopback_dev_origin(origin):
            # Local dev server: allowed, but never with credentials (cookies) when enforcing.
            await self.app(scope, receive, _without_credentials(send) if self.enforce else send)
            return
        if SITE_ASSISTANT_PATH.match(path):
            if self.enforce and not await self.policy.is_allowed(origin):
                send = _without_credentials(send)
            await self.app(scope, receive, send)
            return
        if not self.enforce:
            decision = self.policy.quick_decision(origin)
            if decision is None:
                self.policy.look_up_later(origin)
            elif not decision:
                self._log_once("CORS_WOULD_REFUSE", origin, path)
            await self.app(scope, receive, send)
            return
        if await self.policy.is_allowed(origin):
            await self.app(scope, receive, send)
            return
        self._log_once("CORS_REFUSED", origin, path)
        body = b"Invalid CORS request"
        await send({"type": "http.response.start", "status": 403,
                    "headers": [(b"content-type", b"text/plain; charset=utf-8"),
                                (b"content-length", str(len(body)).encode()), (b"vary", b"Origin")]})
        await send({"type": "http.response.body", "body": body})
