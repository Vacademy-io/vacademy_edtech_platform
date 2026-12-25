"""Seats in a class room: who may come in, and what they may do there.

The room server (LiveKit, self-hosted) lets a person in on a signed pass. A
pass is a plain HS256 token, so this needs no room kit in the main service.

Three kinds of seat:
  * the teacher   (the conductor's own seat: speaks, sends the timeline)
  * the face      (the avatar's stream, published on the teacher's behalf)
  * a learner     (watches and listens, sends taps and short text; can never
                   publish sound or video, so classmates never see or hear
                   each other)

A learner's pass carries no name: everyone in a room is told the seat list,
so a seat is a random id and the name stays on the server.

Env: LIVEKIT_URL (wss://...), LIVEKIT_API_KEY, LIVEKIT_API_SECRET. With any
of them missing the whole feature stays dark.
"""
from __future__ import annotations

import os
import secrets
import time
from dataclasses import dataclass
from typing import Any, Dict, List, Optional

import jwt

TEACHER_IDENTITY = "teacher"
AVATAR_IDENTITY = "spatius-avatar-agent"
LEARNER_PREFIX = "u_"
CLASS_TOPIC = "class"
# A pass is good from a little before now (clocks differ) ...
NOT_BEFORE_SLACK_SECONDS = 10
# ... and a learner's lasts this long: long enough for the longest class, and
# a device that reconnects after it expires simply asks for a new one.
LEARNER_TTL_SECONDS = 4 * 60 * 60
TEACHER_TTL_SECONDS = 6 * 60 * 60


@dataclass(frozen=True)
class RoomServer:
    url: str
    api_key: str
    api_secret: str


def room_server() -> Optional[RoomServer]:
    url = (os.environ.get("LIVEKIT_URL") or "").strip()
    key = (os.environ.get("LIVEKIT_API_KEY") or "").strip()
    secret = (os.environ.get("LIVEKIT_API_SECRET") or "").strip()
    if not (url and key and secret):
        return None
    return RoomServer(url=url, api_key=key, api_secret=secret)


def available() -> bool:
    return room_server() is not None


def new_identity() -> str:
    """A learner's seat id: random, says nothing about who it is."""
    return LEARNER_PREFIX + secrets.token_hex(8)


def is_learner_identity(identity: str) -> bool:
    return isinstance(identity, str) and identity.startswith(LEARNER_PREFIX) and len(identity) <= 64


def _sign(server: RoomServer, *, identity: str, room: str, ttl_seconds: int, grant: Dict[str, Any],
          kind: Optional[str] = None, attributes: Optional[Dict[str, str]] = None) -> str:
    now = int(time.time())
    claims: Dict[str, Any] = {
        "iss": server.api_key, "sub": identity, "nbf": now - NOT_BEFORE_SLACK_SECONDS,
        "exp": now + int(ttl_seconds), "video": {"roomJoin": True, "room": room, **grant},
    }
    if kind:
        claims["kind"] = kind
    if attributes:
        claims["attributes"] = attributes
    return jwt.encode(claims, server.api_secret, algorithm="HS256")


def teacher_token(server: RoomServer, room: str, *, ttl_seconds: int = TEACHER_TTL_SECONDS) -> str:
    """The conductor's seat: sends the timeline, and its own voice when
    there is no face. It listens to no one."""
    return _sign(server, identity=TEACHER_IDENTITY, room=room, ttl_seconds=ttl_seconds, kind="agent",
                 grant={"canPublish": True, "canSubscribe": True, "canPublishData": True,
                        "canPublishSources": ["microphone"]})


def avatar_token(server: RoomServer, room: str, *, ttl_seconds: int = TEACHER_TTL_SECONDS) -> str:
    """The avatar's stream into the room, on the teacher's behalf."""
    return _sign(server, identity=AVATAR_IDENTITY, room=room, ttl_seconds=ttl_seconds, kind="agent",
                 attributes={"lk.publish_on_behalf": TEACHER_IDENTITY},
                 grant={"canPublish": True, "canSubscribe": False, "canPublishData": True,
                        "canPublishSources": ["camera", "microphone"]})


def learner_token(server: RoomServer, room: str, identity: str, *, ttl_seconds: int = LEARNER_TTL_SECONDS) -> str:
    """A watching seat (learners, and staff looking in): no name, nothing
    published but small data messages."""
    if not is_learner_identity(identity):
        raise ValueError("not a learner seat id")
    return _sign(server, identity=identity, room=room, ttl_seconds=ttl_seconds,
                 grant={"canPublish": False, "canSubscribe": True, "canPublishData": True})


def room_name(class_id: str) -> str:
    return f"cls_{class_id}"


__all__: List[str] = [
    "AVATAR_IDENTITY", "CLASS_TOPIC", "LEARNER_PREFIX", "RoomServer", "TEACHER_IDENTITY", "available",
    "avatar_token", "is_learner_identity", "learner_token", "new_identity", "room_name", "room_server",
    "teacher_token",
]
