"""The class room server's own API (LiveKit RoomService, over HTTP).

Used for one thing: shutting a class's room once the class is over, so that
whoever is still connected is put out and nobody lingers there. A pass for
this API opens no room and is good for a minute.

The API (https://docs.livekit.io/reference/server/server-apis/): POST
`/twirp/livekit.RoomService/<Method>` on the room server, a JSON body, and
`Authorization: Bearer <token>`. DeleteRoom takes {"room": name}, needs the
`roomCreate` permission, and disconnects everyone in the room.

Not handled here: with the room server's default setting a room is made again
by the first person who comes in with a pass that is still good. A learner's
pass therefore runs out soon after the class must be over (see
`runner.pass_seconds`), and coming in again goes through `/join`, which
refuses a class that is over.
"""
from __future__ import annotations

import logging
import time
from typing import Optional

import httpx
import jwt

from .tokens import NOT_BEFORE_SLACK_SECONDS, RoomServer

logger = logging.getLogger(__name__)

API_TOKEN_TTL_SECONDS = 60
API_TIMEOUT_SECONDS = 8.0


def api_base(url: str) -> str:
    """Where the room server answers HTTP: wss://host -> https://host."""
    u = (url or "").strip().rstrip("/")
    if u.startswith("wss://"):
        return "https://" + u[len("wss://"):]
    if u.startswith("ws://"):
        return "http://" + u[len("ws://"):]
    return u


def api_token(server: RoomServer, *permissions: str) -> str:
    """A pass for the room server's API with these permissions and nothing
    else: no seat, no room."""
    now = int(time.time())
    claims = {"iss": server.api_key, "nbf": now - NOT_BEFORE_SLACK_SECONDS, "exp": now + API_TOKEN_TTL_SECONDS,
              "video": {p: True for p in permissions}}
    return jwt.encode(claims, server.api_secret, algorithm="HS256")


async def delete_room(server: RoomServer, room: str, *, client: Optional[httpx.AsyncClient] = None) -> bool:
    """Shut a room; everyone in it is disconnected. True = it is gone (or
    was gone already). Never raises: a room nobody is in closes by itself."""
    url = api_base(server.url) + "/twirp/livekit.RoomService/DeleteRoom"
    headers = {"Authorization": "Bearer " + api_token(server, "roomCreate")}
    async def ask(c: httpx.AsyncClient) -> httpx.Response:
        return await c.post(url, json={"room": room}, headers=headers, timeout=API_TIMEOUT_SECONDS)
    try:
        if client is not None:
            r = await ask(client)
        else:
            async with httpx.AsyncClient() as own:
                r = await ask(own)
    except Exception as exc:  # noqa: BLE001
        logger.warning("class room %s: could not be closed (%s)", room, type(exc).__name__)
        return False
    if r.status_code == 200:
        return True
    code = ""
    try:
        body = r.json()
        code = str(body.get("code") or "") if isinstance(body, dict) else ""
    except Exception:  # noqa: BLE001
        pass
    if r.status_code == 404 and code == "not_found":
        return True                        # nobody was left in it: the room server had closed it already
    logger.warning("class room %s: could not be closed (HTTP %s %s)", room, r.status_code, code)
    return False


__all__ = ["api_base", "api_token", "delete_room"]
