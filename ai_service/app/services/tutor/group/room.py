"""A real class room for the conductor: the LiveKit room behind the bridge.

This is the `RoomPort` the engine talks to in production. It owns one bridge
process (the teacher's seat), turns what the room says into engine calls
(someone came in, left, sent a message), and gives the teacher a voice, with
a face when there is one.

How a line is spoken (measured in a real room, 2026-12-25):
  * the avatar takes about a second to begin a new reply, however short, so
    a line spoken piece by piece would have a second of silence after every
    piece. The whole line therefore goes out as ONE reply: all its pieces
    are made at once and fed in order, and the avatar says them in one breath;
  * a new reply sent while one is still being said cuts the earlier one off,
    so the next line is never begun before the one before it has been heard;
  * the avatar reports "started" about 0.2 s before the first sound is heard
    on a learner's device. Each piece's caption is timed from that.
When there is no face, or it fails, the same sound goes out as a plain audio
track from the teacher's seat, and the class carries on.

What must never happen is one person or one slow service holding the whole
class up, so:
  * whose seat it is, is looked up beside the queue of messages, not in it
    (a slow lookup delays that one person, nobody else);
  * a message is stamped as it arrives, so an answer is timed from then and
    not from when its turn in the queue came;
  * a voice that does not come in a few seconds is given up for that piece
    (its caption is on every screen), and after two in a row the class goes
    on in captions for a minute before the voice is tried again.
"""
from __future__ import annotations

import asyncio
import base64
import json
import logging
import time
from dataclasses import dataclass, field
from typing import Any, Awaitable, Callable, Dict, List, Optional, Tuple

from . import room_admin, tokens
from .bridge_proc import BridgeProcess
from .ports import VoiceDown
from .voice import BYTES_PER_SECOND, SAMPLE_RATE, ClassVoice, seconds_of

logger = logging.getLogger(__name__)

CONNECT_TIMEOUT_SECONDS = 25.0
PING_EVERY_SECONDS = 10.0
PONG_TIMEOUT_SECONDS = 35.0
PEOPLE_EVERY_SECONDS = 30.0
# After the bridge is lost: tries to bring it back, and how long before the
# class is given up (the room server itself is down).
RESTART_DELAYS = (1.0, 2.0, 5.0, 10.0, 15.0, 20.0, 30.0, 30.0, 30.0, 30.0, 30.0, 30.0, 30.0)
ROOM_DOWN_GIVE_UP_SECONDS = 300.0

# Learners' messages waiting their turn. The bridge lets one seat send only so
# many, so this is reached only when the class itself cannot keep up; past it
# new messages are dropped (a device repeats what was not answered).
EVENTS_MAX_WAITING = 2000
# Whose seat is this? Asked of the database, a few at a time, never for long.
SEAT_LOOKUP_TIMEOUT_SECONDS = 5.0
SEAT_LOOKUPS_AT_ONCE = 8
SEAT_UNKNOWN_SECONDS = 10.0          # "this class never gave out that seat" is not asked again for this long
SEAT_RETRY_SECONDS = 2.0             # ... and a lookup that failed, for this long
HELD_PER_SEAT = 8                    # messages kept while their sender's seat is being looked up
HELD_SEATS_MAX = 1000
TROUBLE_LOG_EVERY_SECONDS = 60.0
SLOW_SEND_MS = 1500                  # a message to the room that took this long is worth a line in the log

FACE_START_TIMEOUT_SECONDS = 25.0
FACE_STOP_TIMEOUT_SECONDS = 5.0
FACE_SETTLE_SECONDS = 1.5            # devices take a moment to pick up the new stream
FACE_RETRY_AFTER_SECONDS = 45.0
FACE_RESTART_PAUSE_SECONDS = 2.0     # between ending a broken avatar session and starting another
FACE_MAX_RETRIES = 2
FACE_TTL_SECONDS = 4 * 60 * 60

AUDIO_COMMAND_SECONDS = 4.0          # one "audio" command carries at most this much sound
PIECE_TIMEOUT_SECONDS = 45.0         # making the sound of one piece (engine + conversion)
AHEAD_AT_ONCE = 2                    # pieces of coming lines being made at the same time
# The avatar does not begin a reply until it holds a few seconds of sound or
# is told the reply is complete (measured: 2 s was not enough, 4 s was). So a
# short first piece waits at most this long for the next one before the
# reply is closed and said as it is.
SELF_START_SECONDS = 4.0
HOLD_SECONDS = 1.5
# A piece may still join the reply being said only if it arrives this long
# before the sound already handed over runs out.
JOIN_MARGIN_SECONDS = 0.6
START_TIMEOUT_SECONDS = 4.0          # no "started" from the room by then: assume it began
# How long the class waits for a sound before it shows the caption alone: for
# the first piece of a line counted from when the line is begun, for a later
# piece from when the class reaches it (its sound has been on order since the
# line began). The voice normally takes under a second.
FIRST_SOUND_WAIT_SECONDS = 4.0
PIECE_WAIT_SECONDS = 4.0
# This many pieces in a row given up: the voice is away. Captions only for a
# while, then one line tries it again.
VOICE_TIMEOUTS_IN_A_ROW = 2
CAPTIONS_ONLY_SECONDS = 60.0
ASSUMED_LATENCY = {"avatar": 1.2, "voice": 0.3}
HEARD_AFTER_STARTED = {"avatar": 0.2, "voice": 0.25}
TAIL_SECONDS = {"avatar": 0.25, "voice": 0.15}


@dataclass
class Seat:
    name: str
    staff: bool = False
    assistant: bool = False          # staff who run this class with the AI teacher


@dataclass
class FaceConfig:
    """The avatar for this class (Spatius). The keys go to the bridge over
    its command pipe and nowhere else."""
    api_key: str
    app_id: str
    avatar_id: str
    region: str = "auto"
    console_endpoint_url: str = ""
    ingress_endpoint_url: str = ""


@dataclass
class _Reply:
    rid: str
    via: str
    fed_at: float                                   # when sound (or "complete") was last handed over
    seconds: float = 0.0                            # sound handed over so far
    complete: bool = False
    kick_at: Optional[float] = None                 # when it first held enough to begin by itself
    started_at: Optional[float] = None              # when the room reported it had begun
    assumed: bool = False
    failed: bool = False
    began: asyncio.Event = field(default_factory=asyncio.Event)

    def join_limit(self) -> float:
        """The latest moment a further piece can still be added without a
        hole in the sound."""
        end = self.heard_end()
        if end is not None:
            return end - JOIN_MARGIN_SECONDS
        if self.kick_at is None:
            return self.fed_at + HOLD_SECONDS       # it is waiting for more: do not keep it waiting long
        return self.kick_at + ASSUMED_LATENCY[self.via] + self.seconds - JOIN_MARGIN_SECONDS

    def heard_start(self) -> Optional[float]:
        if self.started_at is None:
            return None
        return self.started_at + (0.0 if self.assumed else HEARD_AFTER_STARTED[self.via])

    def heard_end(self) -> Optional[float]:
        start = self.heard_start()
        return None if start is None else start + self.seconds


@dataclass
class _Line:
    pieces: List[str]
    fetches: List["asyncio.Future"]
    spans: List[Optional[Tuple[_Reply, float, float]]]          # (reply, starts at, ends at) within the reply
    failed: List[bool]
    placed: List[asyncio.Event]
    asked: List[asyncio.Event]                                  # the engine has reached this piece
    next: int = 0
    cancelled: asyncio.Event = field(default_factory=asyncio.Event)
    pusher: Optional["asyncio.Future"] = None
    first_by: float = 0.0                                       # the first piece is given up after this


class LiveKitClassRoom:
    """`RoomPort` over one bridge process. Create, `attach` the engine,
    `open`, run the engine, `close`."""

    def __init__(self, *, class_id: str, room_name: str, server: tokens.RoomServer, voice: ClassVoice,
                 who: Callable[[str], Awaitable[Optional[Seat]]], face: Optional[FaceConfig] = None,
                 bridge_factory: Optional[Callable[..., Any]] = None,
                 on_room_lost: Optional[Callable[[], Awaitable[None]]] = None,
                 keep_seat: Optional[Callable[[], Awaitable[bool]]] = None) -> None:
        """`keep_seat`: asked when the room put the teacher out of its seat,
        before the seat is taken again. False = this class is no longer ours
        (another server is giving it and has just sat down): stay out."""
        self.class_id, self.room_name, self.server, self.voice = class_id, room_name, server, voice
        self._who = who
        self._face_cfg = face
        self._bridge_factory = bridge_factory or (lambda on_event, label: BridgeProcess(on_event, label=label))
        self._on_room_lost = on_room_lost
        self._keep_seat = keep_seat
        self._engine: Any = None
        self._bridge: Any = None
        # Keeps what the class sends and who speaks to it (see recording.py); None = not recorded.
        self.recorder: Any = None
        self._listening: Tuple[List[str], str] = ([], "")
        self._events: "asyncio.Queue[Dict[str, Any]]" = asyncio.Queue()
        self._tasks: List["asyncio.Future"] = []
        # Lines whose voice is being made ahead of their turn (make_ahead).
        self._ahead: set = set()
        self._ahead_gate = asyncio.Semaphore(AHEAD_AT_ONCE)
        self._connected = asyncio.Event()
        self._closing = False
        self._restarting = False
        self._gen = 0                               # which bridge process is the current one
        self._down_since: Optional[float] = None
        self._last_pong = time.monotonic()
        self._ping_n = 0
        # trouble worth a line in the log, counted here and reported now and then
        self._dropped = 0                           # events for the room that could not be sent
        self._flooded = 0                           # learners' messages dropped because too many were waiting
        self._bridge_dropped = 0                    # ... and dropped by the bridge, one seat sending too fast
        self._slow_send_ms = 0
        self._reported = (0, 0, 0)
        self._reported_at = 0.0
        # seats
        self._seats: Dict[str, Seat] = {}
        self._ask_again: set = set()       # seats whose owner left: they may come back as something else (staff, say)
        self._present: set = set()
        self._coming: set = set()                   # in the room, their seat being looked up
        self._lookups: Dict[str, "asyncio.Future"] = {}
        self._lookup_gate = asyncio.Semaphore(SEAT_LOOKUPS_AT_ONCE)
        self._no_seat: Dict[str, float] = {}        # seat id -> not to be asked about again before
        self._held: Dict[str, List[Tuple[Dict[str, Any], Optional[int]]]] = {}
        # voice
        self._line: Optional[_Line] = None
        self._reply: Optional[_Reply] = None        # the reply most recently begun
        self._reply_n = 0
        self._late: set = set()                     # sounds still on order that nobody waits for any more
        self._voice_timeouts = 0                    # pieces in a row whose sound did not come in time
        self._captions_until = 0.0                  # captions only until then (monotonic clock)
        # face
        self._face_wanted = False
        self._face_ready = asyncio.Event()
        self._face_in_room = False
        self._face_failures = 0
        self._face_retry: Optional["asyncio.Future"] = None
        self._face_restarting = False
        self._face_closed = asyncio.Event()
        self.face_seconds = 0.0
        self._face_since: Optional[float] = None

    # ── wiring ───────────────────────────────────────────────────────────────

    def attach(self, engine: Any) -> None:
        self._engine = engine

    @property
    def face_on(self) -> bool:
        return self._face_ready.is_set()

    @property
    def is_down(self) -> bool:
        return self._down_since is not None

    def present(self) -> int:
        return len(self._present)

    async def open(self) -> None:
        """Take the teacher's seat. Raises when the room cannot be reached."""
        self._tasks.append(asyncio.ensure_future(self._pump()))
        await self._start_bridge()
        self._tasks.append(asyncio.ensure_future(self._keepalive()))

    async def _start_bridge(self) -> None:
        self._connected.clear()
        self._last_pong = time.monotonic()
        self._bridge_dropped = 0                    # a new bridge counts from nothing
        self._reported = (self._reported[0], self._reported[1], 0)
        self._gen += 1
        gen = self._gen
        bridge = self._bridge_factory(lambda ev: self._bridge_event(ev, gen), f"{self.class_id}")
        self._bridge = bridge
        await bridge.start()
        bridge.send("connect", url=self.server.url, token=tokens.teacher_token(self.server, self.room_name),
                    topic=tokens.CLASS_TOPIC, avatar_identity=tokens.AVATAR_IDENTITY)
        try:
            await asyncio.wait_for(self._connected.wait(), timeout=CONNECT_TIMEOUT_SECONDS)
        except asyncio.TimeoutError:
            tail = getattr(bridge, "stderr_tail", "")
            await bridge.stop(timeout=2)
            raise RuntimeError(f"the class room could not be reached{(': ' + tail[-300:]) if tail else ''}")
        if self._listening[0]:
            self.listen(*self._listening)

    async def close(self) -> None:
        """Leave the room: the face is ended, the bridge stops."""
        self._closing = True
        self._cancel_line()
        if self._face_retry is not None:
            self._face_retry.cancel()
        self._face_down()
        bridge = self._bridge
        if bridge is not None:
            try:
                bridge.send("avatar_stop")
                await bridge.stop()
            except Exception:  # noqa: BLE001
                logger.warning("class %s: stopping the bridge failed", self.class_id, exc_info=True)
        for t in [*self._tasks, *self._ahead, *self._lookups.values(), *self._late]:
            if not t.done():
                t.cancel()
        self._tasks = []
        self._lookups, self._held = {}, {}
        self._coming = set()

    # ── RoomPort: clock and messages ─────────────────────────────────────────

    def now_ms(self) -> int:
        return int(time.time() * 1000)

    async def sleep(self, seconds: float) -> None:
        await asyncio.sleep(max(float(seconds), 0.0))

    def _data(self, event: Dict[str, Any], to: List[str]) -> None:
        bridge = self._bridge
        text_ = json.dumps(event, ensure_ascii=False, separators=(",", ":"))
        if bridge is None or self._down_since is not None or not bridge.send("data", text=text_, to=to):
            self._dropped += 1            # everyone gets the class as it stands when the room is back

    def listen(self, identities: List[str], folder: str) -> None:
        """For the recording: write down the voices of exactly these seats,
        each into files of its own in `folder`. Nobody = stop."""
        self._listening = (identities, folder)
        if self._bridge is not None:
            self._bridge.send("listen", people=identities, folder=folder)

    async def broadcast(self, event: Dict[str, Any]) -> None:
        if self.recorder is not None:
            self.recorder.note(event)
        self._data(event, [])

    async def send(self, identity: str, event: Dict[str, Any]) -> None:
        if identity in self._present:
            self._data(event, [identity])

    async def allow_voice(self, identity: str, on: bool) -> bool:
        return await room_admin.allow_voice(self.server, self.room_name, identity, on)

    def look_pass(self, look_id: str, identity: str, *, sends: bool) -> str:
        return tokens.look_token(self.server, tokens.look_room(self.room_name, look_id), identity, sends=sends)

    async def close_look(self, look_id: str) -> None:
        await room_admin.delete_room(self.server, tokens.look_room(self.room_name, look_id))

    # ── what the bridge tells us ─────────────────────────────────────────────

    def _bridge_event(self, ev: Dict[str, Any], gen: int) -> None:
        """Called by the bridge reader for every event, in order. Anything
        about the voice is handled at once (its timing matters); people and
        their messages wait their turn in a queue."""
        if gen != self._gen:
            return                         # the last words of a bridge already replaced
        kind = ev.get("ev")
        if kind == "data":
            # A learner's message. Stamped with when it reached the teacher's
            # seat: an answer is timed from then, not from when its turn in
            # the queue comes.
            if self._events.qsize() >= EVENTS_MAX_WAITING:
                self._flooded += 1
                return
            at, now = ev.get("at"), self.now_ms()
            ev["_at"] = at if (isinstance(at, int) and not isinstance(at, bool) and 0 <= now - at <= 60_000) else now
            self._events.put_nowait(ev)
        elif kind == "pong":
            self._last_pong = time.monotonic()
            self._on_pong(ev)
        elif kind == "play_started":
            self._on_started(str(ev.get("id") or ""))
        elif kind == "played":
            self._on_played(ev)
        elif kind == "avatar_ready":
            if not self._face_wanted or self._closing:
                # It came up after the room was rested (the "stop" reached the
                # bridge while it was still starting): put it down again.
                if self._bridge is not None:
                    self._bridge.send("avatar_stop")
                return
            self._face_ready.set()
            self._face_failures = 0
            self._face_since = time.monotonic()
        elif kind in ("avatar_error", "avatar_closed"):
            if kind == "avatar_error":
                logger.warning("class %s: the face failed: %s", self.class_id, str(ev.get("message"))[:200])
            else:
                self._face_closed.set()
            if not self._face_restarting:
                self._face_lost()
        elif kind == "avatar_joined":
            self._face_in_room = True
        elif kind == "avatar_left":
            self._face_in_room = False
        elif kind == "clip":
            if self.recorder is not None:
                self.recorder.clip(ev)
        elif kind == "picture":
            if self.recorder is not None:
                self.recorder.picture(ev)
        elif kind == "error":
            logger.warning("class %s: bridge error on %s: %s", self.class_id, ev.get("op"), str(ev.get("message"))[:200])
        elif kind in ("connected", "join", "leave", "people", "disconnected", "exit", "reconnecting", "reconnected"):
            self._events.put_nowait(ev)

    def _on_pong(self, ev: Dict[str, Any]) -> None:
        """A pong also says how the seat is doing (see the bridge)."""
        dropped, slowest = ev.get("dropped"), ev.get("send_ms_max")
        if isinstance(dropped, int) and not isinstance(dropped, bool):
            self._bridge_dropped = max(self._bridge_dropped, dropped)
        if isinstance(slowest, (int, float)) and not isinstance(slowest, bool):
            self._slow_send_ms = max(self._slow_send_ms, int(slowest))

    def _report_trouble(self) -> None:
        """One line in the log, at most once a minute, when messages were
        dropped or the room was slow to take them."""
        now = time.monotonic()
        seen = (self._dropped, self._flooded, self._bridge_dropped)
        slow, bridge = self._slow_send_ms, self._bridge
        refused = int(getattr(bridge, "refused", 0) or 0) if bridge is not None else 0
        if (seen == self._reported and slow < SLOW_SEND_MS) or now - self._reported_at < TROUBLE_LOG_EVERY_SECONDS:
            return
        logger.warning(
            "class %s: room under strain: %d events not sent (+%d), %d learner messages dropped in the queue (+%d), "
            "%d dropped at the door for coming too fast (+%d), %d refused by a full pipe, slowest send %d ms",
            self.class_id, seen[0], seen[0] - self._reported[0], seen[1], seen[1] - self._reported[1],
            seen[2], seen[2] - self._reported[2], refused, slow)
        self._reported, self._reported_at, self._slow_send_ms = seen, now, 0

    async def _pump(self) -> None:
        while True:
            ev = await self._events.get()
            try:
                await self._handle(ev)
            except asyncio.CancelledError:
                raise
            except Exception:  # noqa: BLE001
                logger.exception("class %s: handling %s from the room failed", self.class_id, ev.get("ev"))

    async def _handle(self, ev: Dict[str, Any]) -> None:
        kind = ev["ev"]
        if kind == "data":
            await self._on_data(str(ev.get("from") or ""), ev.get("text"), ev.get("_at"))
        elif kind == "seat":
            await self._seat_found(str(ev.get("identity") or ""), ev.get("seat"), bool(ev.get("failed")))
        elif kind == "join":
            await self._seat_in(str(ev.get("identity") or ""))
        elif kind == "leave":
            await self._seat_out(str(ev.get("identity") or ""))
        elif kind == "connected":
            self._connected.set()
            was_down, self._down_since = self._down_since is not None, None
            await self._reconcile(ev.get("people"), everyone_again=True)
            if was_down and self._engine is not None:
                self._engine.set_hold("room", False)
        elif kind == "people":
            await self._reconcile(ev.get("people"), everyone_again=False)
        elif kind in ("disconnected", "exit"):
            if not self._closing and not self._restarting:
                logger.warning("class %s: the bridge is gone (%s %s)", self.class_id, kind,
                               ev.get("reason") if kind == "disconnected" else ev.get("code"))
                if self._engine is not None:
                    self._engine.set_hold("room", True)
                self._down_since = self._down_since or time.monotonic()
                # Two teachers in one room put each other out, over and over:
                # sit down again only while the class is still ours.
                if self._keep_seat is not None and not await self._keep_seat():
                    logger.warning("class %s: no longer ours; leaving the teacher's seat", self.class_id)
                    return
                if not self._closing and not self._restarting:
                    self._tasks.append(asyncio.ensure_future(self._restart()))
        elif kind == "reconnecting":
            logger.info("class %s: the teacher's seat is reconnecting", self.class_id)

    # ── seats ────────────────────────────────────────────────────────────────

    def _look_up(self, identity: str) -> bool:
        """Find out whose seat this is, beside the queue: the answer comes
        back through it like any other event, so nobody else waits for it.
        False = not being asked (this class never gave out that seat, or the
        last try has only just failed)."""
        if identity in self._lookups:
            return True
        if self._no_seat.get(identity, 0.0) > time.monotonic():
            return False
        self._no_seat.pop(identity, None)
        self._lookups[identity] = asyncio.ensure_future(self._find_seat(identity))
        return True

    async def _find_seat(self, identity: str) -> None:
        seat, failed = None, False
        try:
            async with self._lookup_gate:
                seat = await asyncio.wait_for(self._who(identity), timeout=SEAT_LOOKUP_TIMEOUT_SECONDS)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001 - a lookup that takes too long is one that failed
            failed = True
            logger.warning("class %s: could not look up a seat", self.class_id, exc_info=True)
        self._events.put_nowait({"ev": "seat", "identity": identity, "seat": seat, "failed": failed})

    async def _seat_found(self, identity: str, seat: Any, failed: bool) -> None:
        self._lookups.pop(identity, None)
        held = self._held.pop(identity, [])
        here = identity in self._coming
        self._coming.discard(identity)
        if failed and identity in self._seats:
            seat = self._seats[identity]   # it could not be asked again: they are who they were
        if not isinstance(seat, Seat):
            if len(self._no_seat) >= HELD_SEATS_MAX:
                self._no_seat.clear()
            self._no_seat[identity] = time.monotonic() + (SEAT_RETRY_SECONDS if failed else SEAT_UNKNOWN_SECONDS)
            return
        self._seats[identity] = seat
        self._ask_again.discard(identity)
        if not here:
            return                         # left again while we were finding out
        await self._join(identity, seat)
        if self._engine is not None:
            for msg, at_ms in held:        # what they sent meanwhile, in the order it came
                await self._engine.on_message(identity, msg, at_ms=at_ms)

    async def _join(self, identity: str, seat: Seat) -> None:
        self._present.add(identity)
        if self._engine is not None:
            await self._engine.on_join(identity, seat.name, staff=seat.staff, assistant=seat.assistant)

    async def _seat_in(self, identity: str, *, again: bool = False) -> bool:
        """Someone is in the room. True = they have their seat (the conductor
        has been told); False = it is being looked up, or they have none."""
        if identity in self._present and not again:
            return True
        if not tokens.is_learner_identity(identity):
            return False                   # nobody else has a seat in a class
        seat = self._seats.get(identity)
        if seat is None or identity in self._ask_again:
            if self._look_up(identity):
                self._coming.add(identity)
            return False
        await self._join(identity, seat)
        return True

    async def _seat_out(self, identity: str) -> None:
        self._coming.discard(identity)     # what they sent is dropped when their seat is found, unless they are back
        if identity in self._seats:
            self._ask_again.add(identity)
        if identity not in self._present:
            return
        self._present.discard(identity)
        if self._engine is not None:
            await self._engine.on_leave(identity)

    async def _reconcile(self, people: Any, *, everyone_again: bool) -> None:
        """The room's own list of who is here. After the teacher's seat was
        lost and taken again, everyone is sent the class as it stands."""
        here = {str(p.get("identity")) for p in (people or []) if isinstance(p, dict) and p.get("identity")}
        for identity in list((self._present | self._coming) - here):
            await self._seat_out(identity)
        for identity in here:
            if everyone_again or identity not in self._present:
                await self._seat_in(identity, again=everyone_again)

    async def _on_data(self, identity: str, text_: Any, at_ms: Optional[int] = None) -> None:
        if not isinstance(text_, str) or self._engine is None:
            return
        try:
            msg = json.loads(text_)
        except Exception:  # noqa: BLE001
            return
        if not isinstance(msg, dict):
            return
        # A first message can overtake the room's own notice that its sender
        # came in: the message itself shows they are here.
        if identity in self._present or await self._seat_in(identity):
            await self._engine.on_message(identity, msg, at_ms=at_ms)
        elif identity in self._coming:
            # Their seat is being looked up: keep what they send meanwhile.
            held = self._held.get(identity)
            if held is None:
                if len(self._held) >= HELD_SEATS_MAX:
                    return
                held = self._held[identity] = []
            if len(held) < HELD_PER_SEAT:
                held.append((msg, at_ms))

    # ── keeping the seat ─────────────────────────────────────────────────────

    async def _keepalive(self) -> None:
        last_people = time.monotonic()
        while not self._closing:
            await asyncio.sleep(PING_EVERY_SECONDS)
            bridge = self._bridge
            if bridge is None or self._restarting or self._down_since is not None:
                continue
            self._ping_n += 1
            bridge.send("ping", n=self._ping_n)
            now = time.monotonic()
            if now - last_people >= PEOPLE_EVERY_SECONDS:
                last_people = now
                bridge.send("people")
            if self._face_since is not None:
                self.face_seconds += now - self._face_since
                self._face_since = now
            self._report_trouble()
            if now - self._last_pong > PONG_TIMEOUT_SECONDS and not self._restarting:
                logger.warning("class %s: the bridge stopped answering", self.class_id)
                self._tasks.append(asyncio.ensure_future(self._restart()))

    async def _restart(self) -> None:
        """The teacher's seat was lost: hold the lesson, take the seat again,
        and send everyone the class as it stands. Give the class up when the
        room stays unreachable."""
        if self._restarting or self._closing:
            return
        self._restarting = True
        self._down_since = self._down_since or time.monotonic()
        try:
            if self._engine is not None:
                self._engine.set_hold("room", True)
            self._cancel_line()
            self._face_down()
            old, self._bridge = self._bridge, None
            if old is not None:
                try:
                    await old.stop(timeout=2)
                except Exception:  # noqa: BLE001
                    pass
            for delay in RESTART_DELAYS:
                if self._closing:
                    return
                await asyncio.sleep(delay)
                if self._closing:
                    return
                try:
                    await self._start_bridge()
                except Exception as exc:  # noqa: BLE001
                    logger.warning("class %s: could not take the teacher's seat again: %s", self.class_id, str(exc)[:200])
                    if time.monotonic() - (self._down_since or 0) > ROOM_DOWN_GIVE_UP_SECONDS:
                        break
                    continue
                logger.info("class %s: the teacher's seat is back", self.class_id)
                if self._face_wanted:
                    self._start_face()
                return                     # "connected" lifts the hold and re-sends the class
            logger.error("class %s: the room stayed unreachable; ending the class", self.class_id)
            if self._on_room_lost is not None:
                await self._on_room_lost()
        finally:
            self._restarting = False

    # ── the face ─────────────────────────────────────────────────────────────

    def _start_face(self) -> None:
        cfg, bridge = self._face_cfg, self._bridge
        if cfg is None or bridge is None:
            return
        bridge.send(
            "avatar_start", api_key=cfg.api_key, app_id=cfg.app_id, avatar_id=cfg.avatar_id, region=cfg.region,
            console_endpoint_url=cfg.console_endpoint_url, ingress_endpoint_url=cfg.ingress_endpoint_url,
            sample_rate=SAMPLE_RATE, ttl_seconds=FACE_TTL_SECONDS,
            egress={"url": self.server.url, "room": self.room_name,
                    "token": tokens.avatar_token(self.server, self.room_name, ttl_seconds=FACE_TTL_SECONDS),
                    "attributes": {"lk.publish_on_behalf": tokens.TEACHER_IDENTITY,
                                   "livekit_agent_identity": tokens.TEACHER_IDENTITY}})

    def _face_down(self) -> None:
        if self._face_since is not None:
            self.face_seconds += time.monotonic() - self._face_since
            self._face_since = None
        self._face_ready.clear()
        self._face_in_room = False

    def _face_lost(self) -> None:
        """The avatar failed or closed by itself: what was still to be said
        through it is shown as captions only, the next lines use the plain
        voice, and the face is tried again a little later."""
        self._face_down()
        if self._closing or not self._face_wanted:
            return
        reply = self._reply
        if reply is not None and reply.via == "avatar" and not reply.failed:
            reply.failed = True
            reply.began.set()
        self._face_failures += 1
        if self._face_failures <= FACE_MAX_RETRIES and (self._face_retry is None or self._face_retry.done()):
            self._face_retry = asyncio.ensure_future(self._retry_face())

    async def _retry_face(self) -> None:
        try:
            await asyncio.sleep(FACE_RETRY_AFTER_SECONDS)
            if self._closing or not self._face_wanted or self._face_ready.is_set() or self._bridge is None:
                return
            self._face_restarting = True   # our own "stop" is not another failure
            try:
                self._bridge.send("avatar_stop")
                await asyncio.sleep(FACE_RESTART_PAUSE_SECONDS)
            finally:
                self._face_restarting = False
            if not self._closing and self._bridge is not None:
                self._start_face()
        except asyncio.CancelledError:
            pass

    async def warm_up(self) -> None:
        """The bell: bring up the face (it costs money only while it is on).
        The class does not wait long for it; without it the teacher is a
        voice."""
        if self._face_cfg is None or self._face_wanted:
            return
        self._face_wanted = True
        self._start_face()
        try:
            await asyncio.wait_for(self._face_ready.wait(), timeout=FACE_START_TIMEOUT_SECONDS)
        except asyncio.TimeoutError:
            logger.warning("class %s: the face did not come up in time; starting with the voice only", self.class_id)
            return
        await asyncio.sleep(FACE_SETTLE_SECONDS)

    async def rest(self) -> None:
        """Nobody is in the room: put the face down (it costs money every
        minute it is on). `warm_up` brings it back when someone returns.
        Returns when the avatar has gone, so the two never overlap."""
        if self._face_cfg is None or not self._face_wanted:
            return
        self._face_wanted = False          # from here its "closed" is expected, and nothing retries it
        was_on = self._face_ready.is_set()
        self._face_down()
        bridge = self._bridge
        if bridge is None:
            return
        self._face_closed.clear()
        bridge.send("avatar_stop")
        if not was_on:
            return                         # nothing was up (one still starting is put down as it arrives)
        try:
            await asyncio.wait_for(self._face_closed.wait(), timeout=FACE_STOP_TIMEOUT_SECONDS)
        except asyncio.TimeoutError:
            logger.warning("class %s: the face did not say it had gone", self.class_id)

    # ── the voice ────────────────────────────────────────────────────────────

    def _via(self) -> str:
        return "avatar" if self._face_ready.is_set() else "voice"

    def _on_started(self, rid: str) -> None:
        # Replies are strictly one after another, so a "started" belongs to
        # the one that is waiting to begin, whatever id the bridge matched.
        reply = self._reply
        if reply is not None and reply.started_at is None:
            reply.started_at = time.monotonic()
            reply.began.set()

    def _on_played(self, ev: Dict[str, Any]) -> None:
        reply = self._reply
        if reply is not None and reply.rid == ev.get("id") and ev.get("ok") is False and not ev.get("interrupted"):
            reply.failed = True
            reply.began.set()

    def _feed(self, reply: _Reply, pcm: bytes) -> bool:
        bridge = self._bridge
        if bridge is None:
            return False
        step = int(AUDIO_COMMAND_SECONDS * BYTES_PER_SECOND)
        for i in range(0, len(pcm), step):
            if not bridge.send("audio", id=reply.rid, via=reply.via,
                               pcm=base64.b64encode(pcm[i:i + step]).decode("ascii")):
                return False
        reply.seconds += seconds_of(pcm)
        reply.fed_at = time.monotonic()
        if reply.kick_at is None and (reply.via != "avatar" or reply.seconds >= SELF_START_SECONDS):
            reply.kick_at = reply.fed_at
        return True

    def _complete(self, reply: _Reply) -> None:
        if reply.complete:
            return
        reply.complete = True
        reply.fed_at = time.monotonic()
        if reply.kick_at is None:
            reply.kick_at = reply.fed_at
        if self._bridge is not None:
            self._bridge.send("audio", id=reply.rid, via=reply.via, end=True)

    async def _began(self, reply: _Reply, line: _Line) -> Optional[float]:
        """When the reply's first sound is heard (a time on the monotonic
        clock), or None when the line was cancelled or the reply failed."""
        while reply.started_at is None and not reply.failed:
            if line.cancelled.is_set():
                return None
            left = 0.5
            if reply.kick_at is not None:
                left = reply.kick_at + START_TIMEOUT_SECONDS - time.monotonic()
                if left <= 0:
                    # The room never said "started": assume it did, a normal
                    # delay after it had enough to begin.
                    reply.started_at, reply.assumed = reply.kick_at + ASSUMED_LATENCY[reply.via], True
                    reply.began.set()
                    break
            await self._wait_any(reply.began, line.cancelled, timeout=min(left, 0.5))
        if reply.failed or line.cancelled.is_set():
            return None
        return reply.heard_start()

    @staticmethod
    async def _wait_any(a: asyncio.Event, b: asyncio.Event, *, timeout: float) -> None:
        waits = [asyncio.ensure_future(a.wait()), asyncio.ensure_future(b.wait())]
        try:
            await asyncio.wait(waits, timeout=max(timeout, 0.0), return_when=asyncio.FIRST_COMPLETED)
        finally:
            for w in waits:
                w.cancel()

    async def _until(self, when: float, line: _Line) -> None:
        """Sleep to a time on the monotonic clock, or until the line is cancelled."""
        left = when - time.monotonic()
        if left > 0 and not line.cancelled.is_set():
            try:
                await asyncio.wait_for(line.cancelled.wait(), timeout=left)
            except asyncio.TimeoutError:
                pass

    async def _heard_out(self, reply: _Reply, line: _Line) -> None:
        """Wait until everything handed to a reply has been heard."""
        start = await self._began(reply, line)
        if start is not None:
            await self._until(start + reply.seconds + TAIL_SECONDS[reply.via], line)

    def _fail_piece(self, line: _Line, i: int) -> None:
        line.failed[i] = True
        line.placed[i].set()

    def _captions_only(self) -> bool:
        return time.monotonic() < self._captions_until

    def _gave_up(self, line: _Line, i: int) -> None:
        """The sound of this piece did not come in time: its caption stands
        alone. Twice in a row and the class goes on in captions for a while,
        so that every line does not wait for a voice that is not coming."""
        self._fail_piece(line, i)
        self._voice_timeouts += 1
        if self._voice_timeouts >= VOICE_TIMEOUTS_IN_A_ROW:
            # One more after the rest, and it rests again.
            self._voice_timeouts = VOICE_TIMEOUTS_IN_A_ROW - 1
            self._captions_until = time.monotonic() + CAPTIONS_ONLY_SECONDS
            logger.warning("class %s: the voice is not coming; captions only for the next %d s", self.class_id,
                           int(CAPTIONS_ONLY_SECONDS))

    @staticmethod
    async def _placed_by(line: _Line, i: int, when: float) -> bool:
        """Has this piece's sound been handed to the room (or been found to
        have none) by then? Waits no longer than that."""
        left = when - time.monotonic()
        if left > 0 and not line.placed[i].is_set():
            try:
                await asyncio.wait_for(line.placed[i].wait(), timeout=left)
            except asyncio.TimeoutError:
                pass
        return line.placed[i].is_set()

    def _let_go(self, fetch: "asyncio.Future") -> None:
        """A sound nobody is waiting for any more. If it still arrives it is
        kept for the next time the words are said; it is not waited for for
        ever."""
        if fetch.done() or fetch in self._late:
            return
        handle = asyncio.get_running_loop().call_later(PIECE_TIMEOUT_SECONDS, fetch.cancel)
        self._late.add(fetch)

        def arrived(f: "asyncio.Future") -> None:
            handle.cancel()
            self._late.discard(f)
        fetch.add_done_callback(arrived)

    async def _push(self, line: _Line) -> None:
        """Feed the line's pieces to the room in order: as one reply where
        the sound arrives in time, as a new reply where it does not."""
        reply: Optional[_Reply] = None
        try:
            for i, fetch in enumerate(line.fetches):
                pcm: Optional[bytes] = None
                deadline = time.monotonic() + PIECE_TIMEOUT_SECONDS
                # Set before we place the piece only when the class stopped
                # waiting for its sound (speak gave it up).
                given_up = asyncio.ensure_future(line.placed[i].wait())
                try:
                    while True:
                        if reply is not None and reply.failed:
                            reply = None
                        # How long this piece may take before the reply in
                        # progress has to be told it is complete.
                        wait = deadline - time.monotonic()
                        if reply is not None and not reply.complete:
                            wait = min(wait, reply.join_limit() - time.monotonic())
                        await asyncio.wait([fetch, given_up], timeout=max(wait, 0.0),
                                           return_when=asyncio.FIRST_COMPLETED)
                        if line.cancelled.is_set():
                            return
                        if line.placed[i].is_set():
                            break                          # the class stopped waiting for this sound
                        if fetch.done():
                            try:
                                pcm = None if fetch.cancelled() else fetch.result()
                            except Exception:  # noqa: BLE001
                                pcm = None
                            break
                        if time.monotonic() >= deadline:
                            break
                        if reply is not None and not reply.complete:
                            self._complete(reply)          # say what you have; the rest follows as a new reply
                finally:
                    given_up.cancel()
                if reply is not None and reply.failed:
                    reply = None
                if not pcm:
                    # No sound for this piece (none could be made, or the
                    # class stopped waiting for it): what was said before it
                    # ends here.
                    if reply is not None:
                        self._complete(reply)
                    if not line.placed[i].is_set():
                        self._fail_piece(line, i)
                    self._let_go(fetch)
                    continue
                if reply is not None and (reply.complete or time.monotonic() > reply.join_limit()):
                    self._complete(reply)
                    await self._heard_out(reply, line)  # never cut the earlier reply off
                    reply = None
                if reply is None and i > 0:
                    # A new reply in the middle of a line begins when the
                    # engine reaches this piece (after the pause of a piece
                    # that could not be spoken, for one), not before.
                    while not line.asked[i].is_set() and not line.cancelled.is_set():
                        await self._wait_any(line.asked[i], line.cancelled, timeout=1.0)
                if line.cancelled.is_set():
                    return
                if line.placed[i].is_set():
                    continue                           # given up while what came before it was being heard out
                if reply is None:
                    self._reply_n += 1
                    reply = _Reply(rid=f"r{self._reply_n}", via=self._via(), fed_at=time.monotonic())
                    self._reply = reply
                at = reply.seconds
                if not self._feed(reply, pcm):
                    reply.failed = True
                    reply.began.set()
                    self._fail_piece(line, i)
                    reply = None
                    continue
                line.spans[i] = (reply, at, reply.seconds)
                line.placed[i].set()
            if reply is not None:
                self._complete(reply)
        except asyncio.CancelledError:
            raise
        except Exception:  # noqa: BLE001
            logger.exception("class %s: speaking a line failed", self.class_id)
        finally:
            # Whatever happened, nothing may be left waiting: a reply that was
            # begun is closed, a piece that was never placed counts as failed.
            if reply is not None and not reply.complete:
                try:
                    self._complete(reply)
                except Exception:  # noqa: BLE001
                    reply.failed = True
                    reply.began.set()
            for i, ev in enumerate(line.placed):
                if not ev.is_set():
                    self._fail_piece(line, i)
            if not line.cancelled.is_set():            # a cancelled line's sounds are cancelled with it
                for fetch in line.fetches:
                    self._let_go(fetch)

    def _cancel_line(self, *, interrupt: bool = True) -> None:
        line, self._line = self._line, None
        if line is None:
            return
        line.cancelled.set()
        if line.pusher is not None:
            line.pusher.cancel()
        for f in line.fetches:
            f.cancel()
        for ev in line.placed + line.asked:
            ev.set()
        if interrupt:
            # Cut off: nothing of what was being said is left to be heard out,
            # so a line said after this does not wait for it.
            reply = self._reply
            if reply is not None and not reply.failed:
                reply.failed = True
                reply.began.set()
            if self._bridge is not None:
                self._bridge.send("interrupt")

    def make_ahead(self, segments: List[str], *, lang: str) -> None:
        """A line that will be said soon: make its voice now, so it begins
        without a wait. Nothing is played. Only a few pieces are made at a
        time, so the line being said never queues behind the ones after it."""
        if self._closing or self._captions_only():
            return
        for piece in segments:
            if isinstance(piece, str) and piece.strip():
                task = asyncio.ensure_future(self._make_ahead(piece))
                self._ahead.add(task)
                task.add_done_callback(self._ahead.discard)

    async def _make_ahead(self, piece: str) -> None:
        async with self._ahead_gate:
            if not self._closing:
                await self.voice.pcm(piece)

    async def prepare(self, segments: List[str], *, lang: str) -> None:
        """Make the whole line ready and begin saying it; returns when its
        first words are about to be heard, at once when they cannot be, and
        in a few seconds at most when the voice is slow (the caption then
        goes up without it)."""
        self._cancel_line(interrupt=False)
        pieces = [s for s in segments if isinstance(s, str)]
        if not pieces or self._closing or self._captions_only():
            return
        last = self._reply
        line = _Line(pieces=pieces, fetches=[asyncio.ensure_future(self.voice.pcm(p)) for p in pieces],
                     spans=[None] * len(pieces), failed=[False] * len(pieces),
                     placed=[asyncio.Event() for _ in pieces], asked=[asyncio.Event() for _ in pieces])
        self._line = line
        end = last.heard_end() if (last is not None and not last.failed) else None
        if end is not None:
            # the line before must have been heard out (it normally has been)
            await self._until(end + TAIL_SECONDS[last.via], line)
        if line.cancelled.is_set():
            return
        line.pusher = asyncio.ensure_future(self._push(line))
        line.first_by = time.monotonic() + FIRST_SOUND_WAIT_SECONDS
        if not await self._placed_by(line, 0, line.first_by):
            return                         # speak() gives the piece up; the caption is not kept waiting
        if line.cancelled.is_set() or line.failed[0] or line.spans[0] is None:
            return
        start = await self._began(line.spans[0][0], line)
        if start is not None:
            await self._until(start, line)

    async def speak(self, text_: str, *, lang: str) -> None:
        """Returns when this piece has been heard. Raises VoiceDown when it
        could not be spoken (the engine then leaves time to read it)."""
        line = self._line
        if line is None or line.next >= len(line.pieces) or line.pieces[line.next] != text_:
            await self.prepare([text_], lang=lang)     # makes no line while the class is in captions only
            line = self._line
            if line is None:
                raise VoiceDown("no voice")
        i = line.next
        line.next += 1
        line.asked[i].set()
        last = i == len(line.pieces) - 1
        try:
            if not line.placed[i].is_set():
                if self._captions_only():
                    self._fail_piece(line, i)          # the rest of a line begun before the voice went away
                    raise VoiceDown("the voice is away: captions only for now")
                by = line.first_by if i == 0 else time.monotonic() + PIECE_WAIT_SECONDS
                if not await self._placed_by(line, i, by):
                    self._gave_up(line, i)
                    raise VoiceDown("the voice did not come in time")
            if line.cancelled.is_set():
                return                     # hushed: the class is stopping
            span = line.spans[i]
            if line.failed[i] or span is None:
                raise VoiceDown("no sound for this piece")
            self._voice_timeouts = 0       # the voice is here
            reply, _at, ends = span
            start = await self._began(reply, line)
            if line.cancelled.is_set():
                return
            if start is None:
                raise VoiceDown("the room did not say it")
            # The last piece of a reply waits out its tail, so the next line
            # (a new reply) cannot cut it off.
            closes_reply = last or line.spans[i + 1] is None or line.spans[i + 1][0] is not reply
            await self._until(start + ends + (TAIL_SECONDS[reply.via] if closes_reply else 0.0), line)
        finally:
            if last and self._line is line:
                self._line = None

    async def hush(self) -> None:
        self._cancel_line()


__all__ = ["FaceConfig", "LiveKitClassRoom", "Seat", "VoiceDown"]
