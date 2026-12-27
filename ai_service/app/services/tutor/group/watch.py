"""Keeping an eye on the class: what its assistants may see of the learners.

Only in a class that asks for cameras, which tells every learner so before
they come in. Classmates never see any of it, and none of it is kept.

  * Photos. While an assistant has the class on their screen, each learner's
    device takes a small photo every PHOTO_EVERY_SECONDS and sends it straight
    to that assistant's seat, through the room server and nowhere else. This
    module only tells the devices whose seats those are (`watched`): with
    nobody looking, no photo is taken.
  * One learner live. An assistant opens one learner's camera at a time. The
    video goes through a room of its own, made for that look: no classmate has
    a pass for it, the class's recording never hears of it, and it is shut
    when the look is over. The learner's device says "your teacher can see
    you now" before it sends anything.
  * Activeness: active, quiet or away, and why. From what a learner does (the
    questions they answer, whether the class is on their screen, whether
    anybody sits at the camera, which their own device looks at), never a
    guess about their mood or their attention.
"""
from __future__ import annotations

import asyncio
import logging
import math
import secrets
from dataclasses import dataclass
from typing import Any, Dict, List, Optional

logger = logging.getLogger(__name__)

PHOTO_EVERY_SECONDS = 20
# When an assistant starts looking, the first photos come as fast as one line can take them.
PHOTOS_A_SECOND = 12
LOOK_WAIT_MS = 15_000                  # a learner's device has this long to begin sending
SCREEN_AWAY_MS = 30_000                # the class is off their screen for this long: away
FACE_AWAY_MS = 90_000                  # no face in view, and nothing done, for this long: away
MISSED_QUIET = 2                       # this many questions in a row left unanswered: quiet


@dataclass
class Look:
    """One learner's camera, open to the assistants in `by`."""
    id: str
    learner: str
    by: List[str]
    since_ms: int
    on: bool = False                   # their device says it is sending


def activeness(m: Any, now: int) -> Dict[str, Any]:
    """{"act": "active"}, or "quiet" / "away" with `why` and how much of it.
    Times are when it began, so that nothing changes while nothing happens."""
    if m.screen is False and now - m.screen_ms >= SCREEN_AWAY_MS:
        return {"act": "away", "why": "screen", "since": m.screen_ms}
    if m.face is False:
        since = max(m.face_ms, m.acted_ms)
        if now - since >= FACE_AWAY_MS:
            return {"act": "away", "why": "face", "since": since}
    if m.missed >= MISSED_QUIET:
        return {"act": "quiet", "why": "missed", "n": m.missed}
    return {"act": "active"}


class ClassWatch:
    def __init__(self, engine: Any) -> None:
        self.engine = engine
        self._watchers: List[str] = []             # assistants with the photos on their screen
        self._looks: Dict[str, Look] = {}          # by learner
        self._closing: set = set()

    @property
    def allowed(self) -> bool:
        """Learners were told of it when they came in: not in a class that asks for no camera."""
        return self.engine.cfg.camera != "off"

    # ── the photos ───────────────────────────────────────────────────────────

    def public(self) -> Optional[Dict[str, Any]]:
        """Whose seats the learners' devices send their photos to; None = nobody is looking."""
        if not self._watchers:
            return None
        spread = math.ceil(self.engine.people() / PHOTOS_A_SECOND)
        return {"to": list(self._watchers), "every_s": PHOTO_EVERY_SECONDS,
                "spread_s": min(max(spread, 2), PHOTO_EVERY_SECONDS)}

    async def _tell(self) -> None:
        await self.engine._emit({"type": "watched", **(self.public() or {"to": []})})

    async def photos(self, by: Optional[str], on: bool) -> None:
        if by is None or (by in self._watchers) == on or (on and not self.allowed):
            return
        if on:
            self._watchers.append(by)
        else:
            self._watchers.remove(by)
        await self._tell()

    # ── one learner, live ────────────────────────────────────────────────────

    async def look(self, by: Optional[str], identity: Any) -> None:
        """Open this learner's camera to the assistant (`by`), in place of the
        one they had open; None = close it."""
        if by is None:
            return
        await self._leave(by)
        if identity is None:
            return
        room, now = self.engine.room, self.engine.room.now_ms()
        m = self.engine.members.get(identity) if isinstance(identity, str) else None
        problem = None
        if m is None or m.staff or not m.present:
            problem = "left"
        elif not self.allowed or m.camera is not True:
            problem = "camera_off"
        elif getattr(room, "look_pass", None) is None:
            problem = "failed"
        if problem is not None:
            await self._over(by, None, problem)
            return
        look = self._looks.get(identity)
        if look is not None:
            look.by.append(by)                     # another assistant has it open: the same room
        else:
            look = self._looks[identity] = Look(id=secrets.token_hex(6), learner=identity, by=[by], since_ms=now)
            await self.engine._send(identity, {"type": "look", "id": look.id, "on": True,
                                               "token": room.look_pass(look.id, identity, sends=True)})
        await self.engine._send(by, {"type": "looking", "id": look.id, "identity": identity, "name": m.name,
                                     "token": room.look_pass(look.id, by, sends=False)})

    async def _over(self, by: str, look: Optional[Look], reason: Optional[str]) -> None:
        await self.engine._send(by, {"type": "looking", "id": look.id if look else None, "identity": None,
                                     "reason": reason})

    async def _leave(self, by: str) -> None:
        """This assistant closes what they had open."""
        look = next((x for x in self._looks.values() if by in x.by), None)
        if look is None:
            return
        look.by.remove(by)
        if not look.by:
            await self._shut(look)

    async def _shut(self, look: Look, reason: Optional[str] = None) -> None:
        """The look is over: the learner is told, whoever still has it open is
        told why, and its room is shut (which puts out anyone still in it)."""
        if self._looks.get(look.learner) is not look:
            return
        del self._looks[look.learner]
        await self.engine._send(look.learner, {"type": "look", "id": look.id, "on": False})
        for by in look.by:
            await self._over(by, look, reason)
        close = getattr(self.engine.room, "close_look", None)
        if close is not None:
            task = asyncio.ensure_future(self._close_room(close, look.id))
            self._closing.add(task)
            task.add_done_callback(self._closing.discard)

    async def _close_room(self, close: Any, look_id: str) -> None:
        try:
            await close(look_id)
        except Exception:
            logger.warning("class %s: the room of a look could not be shut", self.engine.cfg.class_id, exc_info=True)

    async def said(self, identity: str, msg: Dict[str, Any]) -> None:
        """The learner's device: I am sending, or I cannot."""
        look = self._looks.get(identity)
        if look is None or msg.get("id") != look.id:
            return
        if msg.get("on") is True:
            look.on = True
        else:
            await self._shut(look, "failed")

    # ── what ends them ───────────────────────────────────────────────────────

    async def camera_shut(self, identity: str) -> None:
        look = self._looks.get(identity)
        if look is not None:
            await self._shut(look, "camera_off")

    async def gone(self, identity: str, reason: str = "left") -> None:
        """This seat left the room, or came in anew (it then asks again for what it wants)."""
        if identity in self._watchers:
            self._watchers.remove(identity)
            await self._tell()
        await self._leave(identity)
        look = self._looks.get(identity)
        if look is not None:
            await self._shut(look, reason)

    async def pulse(self) -> None:
        now = self.engine.room.now_ms()
        for look in [x for x in self._looks.values() if not x.on and now - x.since_ms >= LOOK_WAIT_MS]:
            await self._shut(look, "no_answer")

    async def end(self) -> None:
        """The class is over, or moves to another server: nobody looks any more."""
        for look in list(self._looks.values()):
            await self._shut(look)
        if self._watchers:
            self._watchers.clear()
            await self._tell()


__all__ = ["ClassWatch", "Look", "PHOTO_EVERY_SECONDS", "activeness"]
