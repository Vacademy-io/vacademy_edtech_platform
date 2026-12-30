"""Seats in a class room: who may come in, and what they may do there.

The room server (LiveKit, self-hosted) lets a person in on a signed pass. A
pass is a plain HS256 token, so this needs no room kit in the main service.

Four kinds of seat:
  * the teacher   (the conductor's own seat: speaks, sends the timeline)
  * the face      (the avatar's stream, published on the teacher's behalf)
  * a learner     (watches and listens, sends taps and short text; can never
                   publish sound or video, so classmates never see or hear
                   each other)
  * an assistant  (a member of staff who runs the class with the AI teacher:
                   may speak to the room and show their camera, when they
                   choose to)

A learner's pass carries no name: everyone in a room is told the seat list,
so a seat is a random id and the name stays on the server.

Env: LIVEKIT_URL (wss://...), LIVEKIT_API_KEY, LIVEKIT_API_SECRET. With any
of them missing the whole feature stays dark.
"""
from __future__ import annotations

import hashlib
import hmac
import os
import secrets
import time
from dataclasses import dataclass
from typing import Any, Dict, Iterable, List, Optional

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
# A ticket lets one member of staff run one class from the class screen (it
# is opened from the admin app, which is signed in; the class screen is not).
ASSIST_TICKET_TTL_SECONDS = 6 * 60 * 60
# To come into the room of one look (see `watch.py`). Whoever is in it is kept in by the room server.
LOOK_TTL_SECONDS = 10 * 60
_ASSIST_AUDIENCE = "ai-class-assist"
# A class given inside a Vacademy Meet (BigBlueButton) meeting: whoever joins the meeting is handed a ticket
# for the class screen that opens inside it. The meeting's own service signs it (`BbbAiClassTokenService`).
_HOSTED_AUDIENCE = "ai-class-hosted"
HOSTED_TICKET_TTL_SECONDS = 12 * 60 * 60
HOSTED_ROLES = ("staff", "learner")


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


def assistant_token(server: RoomServer, room: str, identity: str, *, ttl_seconds: int = LEARNER_TTL_SECONDS) -> str:
    """The seat of a member of staff who runs the class with the AI teacher:
    it may send a microphone, a camera and their screen (the picture only,
    no computer sound), which learners' devices play only while the class
    says this person is speaking to the room."""
    if not is_learner_identity(identity):
        raise ValueError("not a seat id")
    return _sign(server, identity=identity, room=room, ttl_seconds=ttl_seconds,
                 grant={"canPublish": True, "canSubscribe": True, "canPublishData": True,
                        "canPublishSources": ["camera", "microphone", "screen_share"]})


def look_room(room: str, look_id: str) -> str:
    return f"{room}_look_{look_id}"


def look_token(server: RoomServer, room: str, identity: str, *, sends: bool, ttl_seconds: int = LOOK_TTL_SECONDS) -> str:
    """A seat in the room where an assistant sees one learner. The learner
    (`sends`) may send a camera, no sound, and receives nothing; the
    assistant only watches."""
    if not is_learner_identity(identity):
        raise ValueError("not a seat id")
    return _sign(server, identity=identity, room=room, ttl_seconds=ttl_seconds,
                 grant={"canPublish": True, "canPublishSources": ["camera"], "canSubscribe": False, "canPublishData": False}
                 if sends else {"canPublish": False, "canSubscribe": True, "canPublishData": False})


def _assist_key(platform_secret: bytes) -> bytes:
    # Its own key, made from the platform's: a ticket can never pass for a sign-in.
    return hmac.new(platform_secret, _ASSIST_AUDIENCE.encode(), hashlib.sha256).digest()


def assist_ticket(platform_secret: bytes, *, schedule_id: str, institute_id: str, user_id: str, name: str,
                  ttl_seconds: int = ASSIST_TICKET_TTL_SECONDS) -> str:
    """A ticket for one member of staff to run one scheduled class."""
    now = int(time.time())
    return jwt.encode({"aud": _ASSIST_AUDIENCE, "sub": user_id, "cls": schedule_id, "ins": institute_id,
                       "name": (name or "")[:120], "iat": now, "exp": now + int(ttl_seconds)},
                      _assist_key(platform_secret), algorithm="HS256")


def read_assist_ticket(platform_secret: bytes, ticket: Any) -> Optional[Dict[str, str]]:
    """Who a ticket is for and which class, or None when it is not a good one."""
    if not isinstance(ticket, str) or not ticket or len(ticket) > 2000:
        return None
    try:
        got = jwt.decode(ticket, _assist_key(platform_secret), algorithms=["HS256"], audience=_ASSIST_AUDIENCE,
                         options={"require": ["exp", "sub", "aud"]})
    except Exception:  # noqa: BLE001 - expired, changed, or not a ticket at all
        return None
    user_id, schedule_id, institute_id = got.get("sub"), got.get("cls"), got.get("ins")
    if not all(isinstance(v, str) and v for v in (user_id, schedule_id, institute_id)):
        return None
    return {"user_id": user_id, "schedule_id": schedule_id, "institute_id": institute_id,
            "name": str(got.get("name") or "")}


def _hosted_key(service_token: str) -> bytes:
    # Its own key, made from the token the two services share: a ticket says nothing of the token, and is no token.
    return hmac.new(service_token.encode("utf-8"), _HOSTED_AUDIENCE.encode(), hashlib.sha256).digest()


def hosted_ticket(service_token: str, *, schedule_id: str, institute_id: str, user_id: str, name: str, role: str,
                  guest: bool = False, hide: Iterable[str] = (), ttl_seconds: int = HOSTED_TICKET_TTL_SECONDS) -> str:
    """A ticket for one person in a meeting to be in the AI class of that
    meeting. (In production the meeting's service makes them, in the same
    form; this one is for tests and trials.)"""
    now = int(time.time())
    return jwt.encode({"aud": _HOSTED_AUDIENCE, "sub": user_id, "cls": schedule_id, "ins": institute_id, "role": role,
                       "name": (name or "")[:120], "iat": now, "exp": now + int(ttl_seconds),
                       **({"guest": True} if guest else {}), **({"hide": list(hide)} if hide else {})},
                      _hosted_key(service_token), algorithm="HS256")


def read_hosted_ticket(service_tokens: Iterable[Optional[str]], ticket: Any) -> Optional[Dict[str, Any]]:
    """Who a meeting's ticket is for, which class, and whether they are its
    staff; None when it is not a good one. `guest` = nobody checked that they
    are who they say (an open meeting, entered with an email or a phone
    number); `hide` = from whom the meeting keeps learners' names (class,
    staff). `service_tokens`: every value accepted now (more than one while
    the token is being changed)."""
    if not isinstance(ticket, str) or not ticket or len(ticket) > 2000:
        return None
    for token in service_tokens:
        if not token:
            continue
        try:
            got = jwt.decode(ticket, _hosted_key(token), algorithms=["HS256"], audience=_HOSTED_AUDIENCE,
                             # Two servers' clocks differ: one made "a second from now" is a good one.
                             options={"require": ["exp", "sub", "aud"], "verify_iat": False})
        except Exception:  # noqa: BLE001 - expired, changed, signed with another value, or not a ticket at all
            continue
        out = {"user_id": got.get("sub"), "schedule_id": got.get("cls"), "institute_id": got.get("ins"), "role": got.get("role")}
        if not all(isinstance(v, str) and v for v in out.values()) or out["role"] not in HOSTED_ROLES:
            return None
        hide = got.get("hide") if isinstance(got.get("hide"), list) else []
        return {**out, "name": str(got.get("name") or ""), "guest": got.get("guest") is True,
                "hide": [who for who in ("class", "staff") if who in hide]}
    return None


def room_name(class_id: str) -> str:
    return f"cls_{class_id}"


__all__: List[str] = [
    "ASSIST_TICKET_TTL_SECONDS", "AVATAR_IDENTITY", "CLASS_TOPIC", "LEARNER_PREFIX", "RoomServer",
    "TEACHER_IDENTITY", "assist_ticket", "assistant_token", "available", "avatar_token", "hosted_ticket", "read_assist_ticket",
    "read_hosted_ticket", "is_learner_identity", "learner_token", "look_room", "look_token", "new_identity", "room_name", "room_server",
    "teacher_token",
]
