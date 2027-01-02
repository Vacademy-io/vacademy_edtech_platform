"""The relay for learners whose network blocks live sound and video.

Some office and college networks let nothing but ordinary web traffic
through. A device there reaches the class room by way of a relay (Cloudflare
Realtime TURN), which passes the already encrypted sound and picture on. The
device decides: it goes straight to the room whenever it can, and through the
relay only when nothing else works. The relay is paid by the gigabyte.

A device needs short-lived credentials for it. They are asked for once and
shared by whoever joins in the next minutes (a whole class comes in together),
and they outlive the longest class. They are asked for when somebody reaches the
door, so that nobody waits for them on the way in.

Env: TURN_KEY_ID, TURN_KEY_SECRET (k8s secret `ai-classroom`). Without them,
or when Cloudflare does not answer, a class is joined exactly as before.
https://developers.cloudflare.com/realtime/turn/generate-credentials/
"""
from __future__ import annotations

import asyncio
import logging
import os
import time
from typing import Any, Dict, List, Optional

import httpx

logger = logging.getLogger(__name__)

API = "https://rtc.live.cloudflare.com/v1/turn/keys/{key}/credentials/generate-ice-servers"
GOOD_FOR_SECONDS = 6 * 60 * 60
SHARED_FOR_SECONDS = 10 * 60
ANSWER_SECONDS = 15.0                   # Cloudflare is slow now and then
WAIT_SECONDS = 2.0                      # somebody is waiting at the door
# Credentials are given to nobody once less than this is left of them.
LEFT_AT_LEAST_SECONDS = 5 * 60 * 60
QUIET_AFTER_FAILURE_SECONDS = 30.0

_servers: List[Dict[str, Any]] = []
_good_until = 0.0
_ask_again_at = 0.0
_asking: Optional["asyncio.Task[List[Dict[str, Any]]]"] = None


def _key() -> Optional[tuple[str, str]]:
    key, secret = (os.environ.get(n, "").strip() for n in ("TURN_KEY_ID", "TURN_KEY_SECRET"))
    return (key, secret) if key and secret else None


def read_servers(body: Any) -> List[Dict[str, Any]]:
    """What Cloudflare answered, as a browser takes it; anything else is left out."""
    found = body.get("iceServers") if isinstance(body, dict) else None
    out: List[Dict[str, Any]] = []
    for s in found if isinstance(found, list) else [found]:
        if not isinstance(s, dict):
            continue
        urls = s.get("urls")
        urls = [u for u in (urls if isinstance(urls, list) else [urls])
                if isinstance(u, str) and u.startswith(("stun:", "turn:", "turns:")) and ":53" not in u.replace(":5349", "")]
        if not urls:
            continue
        entry: Dict[str, Any] = {"urls": urls}
        if any(u.startswith("turn") for u in urls):
            if not (isinstance(s.get("username"), str) and isinstance(s.get("credential"), str)):
                continue
            entry.update(username=s["username"], credential=s["credential"])
        out.append(entry)
    # Without a relay among them there is nothing to gain.
    return out if any("credential" in e for e in out) else []


async def _ask(key: str, secret: str) -> List[Dict[str, Any]]:
    global _servers, _good_until, _ask_again_at
    asked_at = time.monotonic()
    got: List[Dict[str, Any]] = []
    try:
        async with httpx.AsyncClient(timeout=ANSWER_SECONDS) as client:
            r = await client.post(API.format(key=key), json={"ttl": GOOD_FOR_SECONDS}, headers={"Authorization": f"Bearer {secret}"})
        if r.status_code in (200, 201):
            got = read_servers(r.json())
        if not got:
            logger.warning("class relay: no credentials (status %s)", r.status_code)
    except Exception as exc:  # noqa: BLE001
        logger.warning("class relay: no credentials (%s)", type(exc).__name__)
    if got:                             # a failure leaves the ones there are
        _servers, _good_until = got, asked_at + GOOD_FOR_SECONDS - LEFT_AT_LEAST_SECONDS
    _ask_again_at = time.monotonic() + (SHARED_FOR_SECONDS if got else QUIET_AFTER_FAILURE_SECONDS)
    return got


def _fresh(key: tuple[str, str]) -> Optional["asyncio.Task[List[Dict[str, Any]]]"]:
    """The question to Cloudflare that is under way, asked now if it is time to; None = nothing to ask."""
    global _asking
    if _asking is not None and not _asking.done():
        return _asking
    if time.monotonic() < _ask_again_at:
        return None
    _asking = asyncio.create_task(_ask(*key))
    return _asking


def _usable() -> List[Dict[str, Any]]:
    return _servers if time.monotonic() < _good_until else []


def warm() -> None:
    """Somebody is at the door of a class: have the credentials ready for when they come in. Does not wait."""
    key = _key()
    if key is not None:
        _fresh(key)


async def ice_servers() -> List[Dict[str, Any]]:
    """For a device that is coming in; empty = no relay. Never raises. Waits only when there is nothing to
    give yet, and not for long: an answer that comes later is there for the next one (a device that could
    not connect asks to come in again by itself)."""
    key = _key()
    if key is None:
        return []
    asking = _fresh(key)
    if asking is not None and not _usable():
        # `wait` leaves the question running, for the others who wait for it too.
        await asyncio.wait({asking}, timeout=WAIT_SECONDS)
    return _usable()
