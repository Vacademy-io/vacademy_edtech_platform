"""Class room bridge: the teacher's seat in one LiveKit room.

Runs as a child process of ai_service, in its own Python environment (the
LiveKit and Spatius kits need a newer protobuf than the main service can
carry, and a crash in their native code must not take the service down).

It knows nothing about lessons. It joins one room as the teacher, passes
messages both ways, and plays the teacher's voice either through the avatar
(Spatius: one session per class, drawn on every learner's device) or as a
plain audio track when there is no face.

Wire format: one JSON object per line.
    parent -> bridge (stdin):   {"op": ...}
    bridge -> parent (stdout):  {"ev": ...}
Logs go to stderr. When stdin closes (the parent is gone) the bridge leaves
the room and ends the avatar session, so nothing keeps running unattended.

    ops:  connect, data, people, avatar_start, avatar_stop, audio, forget,
          interrupt, ping, close
    evs:  connected, join, leave, data, people, avatar_ready, avatar_error,
          avatar_closed, avatar_joined, avatar_left, avatar_track,
          play_started, played, reconnecting, reconnected, disconnected,
          pong, error, closed

A pong also says how the seat is doing: `dropped` (messages from learners
refused at the door for coming too fast, in all), and since the ping before
it `sends` (messages sent out) and `send_ms_max` (the slowest of them).
"""
from __future__ import annotations

import asyncio
import base64
import json
import logging
import os
import queue
import signal
import sys
import threading
import time
from collections import deque
from datetime import datetime, timedelta, timezone
from typing import Any, Deque, Dict, List, Optional

log = logging.getLogger("classroom.bridge")

# One reliable data message carries at most this much; anything larger (a
# whiteboard with drawings, a late joiner's snapshot) goes as a text stream,
# which the room cuts into pieces and puts back together.
DATA_MAX_BYTES = 14_000
BIG_TOPIC_SUFFIX = ".big"
# A learner's message is a tap or a short sentence.
INBOUND_MAX_BYTES = 8_000
# ... and a device sends a handful of them in a few seconds, never a stream.
# More than this from one seat is dropped here, before it costs the class
# anything (the class itself allows far fewer: this only stops a flood).
INBOUND_WINDOW_SECONDS = 5.0
INBOUND_MAX_PER_WINDOW = 40
STDIN_LINE_LIMIT = 8 * 1024 * 1024
# The parent pings every few seconds; this long without a word from it means
# it is stuck or gone.
PARENT_SILENCE_SECONDS = 90.0
FRAME_MS = 20
# Leaving the room drops what is still queued for sending. The last message
# before a class steps down ("one moment, another server is taking over") is
# sent a few milliseconds before the leave: measured, it was lost in one run
# of two. So the leave waits this long after the last message sent.
LEAVE_AFTER_DATA_SECONDS = 0.4
AVATAR_CHUNK_MS = 200
RPC_STARTED, RPC_FINISHED = "lk.playback_started", "lk.playback_finished"
DEFAULT_AVATAR_IDENTITY = "spatius-avatar-agent"


class Out:
    """Writes events on a thread of its own: a slow reader never holds up the room."""

    def __init__(self) -> None:
        self._q: "queue.Queue[Optional[Dict[str, Any]]]" = queue.Queue()
        self._thread = threading.Thread(target=self._run, name="bridge-out", daemon=True)
        self._thread.start()

    def emit(self, ev: str, **fields: Any) -> None:
        self._q.put({"ev": ev, **fields})

    def _run(self) -> None:
        out = sys.stdout.buffer
        while True:
            item = self._q.get()
            if item is None:
                return
            try:
                out.write(json.dumps(item, ensure_ascii=False, separators=(",", ":")).encode("utf-8") + b"\n")
                out.flush()
            except Exception:  # noqa: BLE001 - the parent has gone
                os._exit(0)

    def close(self) -> None:
        self._q.put(None)
        self._thread.join(timeout=2)


class Bridge:
    def __init__(self, out: Out) -> None:
        self.out = out
        self.rtc: Any = None
        self.room: Any = None
        self.topic = "class"
        self.avatar_identity = DEFAULT_AVATAR_IDENTITY
        self.sample_rate = 24000
        self.avatar: Any = None
        self._avatar_starting = False
        # Utterances handed to the avatar, oldest first: the avatar reports
        # "finished" once per utterance, in order.
        self._pending: Deque[str] = deque()
        self._open: set = set()
        self._started: set = set()
        self._audio: "asyncio.Queue[Dict[str, Any]]" = asyncio.Queue()
        self._source: Any = None
        self._track: Any = None
        self._voice_tail = b""
        self._voice_open: set = set()
        # Raised by every "interrupt": audio from before it is dropped, even
        # the part of a line that was already on its way out.
        self._gen = 0
        self._dead: set = set()
        self._tasks: set = set()
        self._closing = False
        self._last_data = 0.0
        self.last_parent = time.monotonic()
        # per seat: [when its current window began, messages in it]
        self._inbound: Dict[str, List[float]] = {}
        self._inbound_dropped = 0
        # since the last ping: how many messages went out, and the slowest
        self._sends = 0
        self._send_ms_max = 0.0

    # ── plumbing ─────────────────────────────────────────────────────────────

    def spawn(self, coro: Any) -> None:
        task = asyncio.ensure_future(coro)
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def handle(self, cmd: Dict[str, Any]) -> bool:
        """One command. False = the bridge should end."""
        op = cmd.get("op")
        self.last_parent = time.monotonic()
        try:
            if op == "ping":
                self.out.emit("pong", n=cmd.get("n"), dropped=self._inbound_dropped, sends=self._sends,
                              send_ms_max=int(self._send_ms_max))
                self._sends, self._send_ms_max = 0, 0.0
            elif op == "data":
                await self.send_data(cmd)
            elif op == "audio":
                self._audio.put_nowait(cmd)
            elif op == "forget":
                self._forget(str(cmd.get("id") or ""))
            elif op == "people":
                self.out.emit("people", people=self._people(), avatar_present=self._avatar_present())
            elif op == "interrupt":
                await self.interrupt()
            elif op == "connect":
                await self.connect(cmd)
            elif op == "avatar_start":
                self.spawn(self.avatar_start(cmd))
            elif op == "avatar_stop":
                self.spawn(self.avatar_stop())
            elif op == "close":
                return False
            else:
                self.out.emit("error", op=str(op), message="unknown op")
        except Exception as e:  # noqa: BLE001 - one bad command must not end the class
            log.exception("op %s failed", op)
            self.out.emit("error", op=str(op), message=str(e)[:300])
        return True

    # ── the room ─────────────────────────────────────────────────────────────

    async def connect(self, cmd: Dict[str, Any]) -> None:
        from livekit import rtc

        self.rtc = rtc
        self.topic = str(cmd.get("topic") or self.topic)
        self.avatar_identity = str(cmd.get("avatar_identity") or self.avatar_identity)
        room = rtc.Room()
        room.on("participant_connected", self._on_join)
        room.on("participant_disconnected", self._on_leave)
        room.on("data_received", self._on_data)
        room.on("track_published", self._on_track_published)
        room.on("reconnecting", lambda *a: self.out.emit("reconnecting"))
        room.on("reconnected", lambda *a: self.out.emit("reconnected"))
        room.on("disconnected", self._on_disconnected)
        # The teacher listens to no one: learners publish nothing, and the
        # avatar's own stream is for the learners' devices.
        await room.connect(str(cmd["url"]), str(cmd["token"]), rtc.RoomOptions(auto_subscribe=False))
        self.room = room
        lp = room.local_participant
        lp.register_rpc_method(RPC_STARTED, self._rpc_started)
        lp.register_rpc_method(RPC_FINISHED, self._rpc_finished)
        self.out.emit("connected", identity=lp.identity, room=room.name, people=self._people(),
                      avatar_present=self._avatar_present())

    def _person(self, p: Any) -> Dict[str, Any]:
        return {"identity": p.identity, "name": p.name or "", "metadata": p.metadata or ""}

    def _people(self) -> List[Dict[str, Any]]:
        if self.room is None:
            return []
        return [self._person(p) for p in self.room.remote_participants.values() if p.identity != self.avatar_identity]

    def _avatar_present(self) -> bool:
        return self.room is not None and self.avatar_identity in self.room.remote_participants

    def _on_join(self, p: Any) -> None:
        if p.identity == self.avatar_identity:
            self.out.emit("avatar_joined")
        else:
            self.out.emit("join", **self._person(p))

    def _on_leave(self, p: Any) -> None:
        self._inbound.pop(p.identity, None)
        if p.identity == self.avatar_identity:
            self.out.emit("avatar_left")
        else:
            self.out.emit("leave", identity=p.identity)

    def _within_limit(self, identity: str) -> bool:
        """At most INBOUND_MAX_PER_WINDOW messages per seat in any window."""
        now = time.monotonic()
        seen = self._inbound.get(identity)
        if seen is None or now - seen[0] >= INBOUND_WINDOW_SECONDS:
            self._inbound[identity] = [now, 1]
            return True
        seen[1] += 1
        if seen[1] > INBOUND_MAX_PER_WINDOW:
            self._inbound_dropped += 1
            return False
        return True

    def _on_track_published(self, publication: Any, participant: Any) -> None:
        if participant is not None and participant.identity == self.avatar_identity:
            self.out.emit("avatar_track", name=str(getattr(publication, "name", "") or ""),
                          kind=int(getattr(publication, "kind", 0) or 0))

    def _on_disconnected(self, *args: Any) -> None:
        if not self._closing:
            self.out.emit("disconnected", reason=str(args[0]) if args else "")

    def _on_data(self, packet: Any) -> None:
        # Only a person the room has announced. The room tells the teacher
        # about someone who only watches up to three seconds after they are in
        # (it batches those notices), and until then their messages reach us
        # with no sender at all: those are dropped here, and the learner's
        # device repeats its "hello" until the class answers it. Nothing from
        # a server key (no sender either), nothing from the avatar.
        p = packet.participant
        if p is None or p.identity == self.avatar_identity:
            return
        if (packet.topic or "") != self.topic or len(packet.data) > INBOUND_MAX_BYTES:
            return
        if not self._within_limit(p.identity):
            return
        try:
            text = bytes(packet.data).decode("utf-8")
        except UnicodeDecodeError:
            return
        # `at`: when it reached this seat (an answer is timed from here, not
        # from when the class got round to it).
        self.out.emit("data", **{"from": p.identity}, text=text, at=int(time.time() * 1000))

    async def send_data(self, cmd: Dict[str, Any]) -> None:
        if self.room is None:
            return
        text = cmd.get("text")
        if not isinstance(text, str) or not text:
            return
        to = [str(x) for x in (cmd.get("to") or []) if x]
        payload = text.encode("utf-8")
        lp = self.room.local_participant
        began = self._last_data = time.monotonic()
        try:
            if len(payload) <= DATA_MAX_BYTES:
                await lp.publish_data(payload, reliable=True, destination_identities=to, topic=self.topic)
            else:
                await lp.send_text(text, destination_identities=to or None, topic=self.topic + BIG_TOPIC_SUFFIX,
                                   compress=False)
        finally:
            self._sends += 1
            self._send_ms_max = max(self._send_ms_max, (time.monotonic() - began) * 1000.0)

    # ── the avatar ───────────────────────────────────────────────────────────

    async def avatar_start(self, cmd: Dict[str, Any]) -> None:
        if self.avatar is not None or self._avatar_starting:
            return
        self._avatar_starting = True
        try:
            import spatius
            from spatius import AudioFormat, LiveKitEgressConfig

            try:
                spatius.configure_telemetry("")      # nothing about our classes goes to the vendor's telemetry
            except Exception:  # noqa: BLE001
                pass
            eg = cmd["egress"]
            self.sample_rate = int(cmd.get("sample_rate") or self.sample_rate)
            session = spatius.new_prism_session(
                avatar_id=str(cmd["avatar_id"]), api_key=str(cmd["api_key"]), app_id=str(cmd["app_id"]),
                region=str(cmd.get("region") or "auto"),
                console_endpoint_url=str(cmd.get("console_endpoint_url") or ""),
                ingress_endpoint_url=str(cmd.get("ingress_endpoint_url") or ""),
                expire_at=datetime.now(timezone.utc) + timedelta(seconds=int(cmd.get("ttl_seconds") or 3600)),
                sample_rate=self.sample_rate, bitrate=0, audio_format=AudioFormat.PCM_S16LE,
                livekit_egress=LiveKitEgressConfig(
                    url=str(eg["url"]), api_token=str(eg["token"]), room_name=str(eg["room"]),
                    publisher_id=self.avatar_identity, extra_attributes=dict(eg.get("attributes") or {}),
                    idle_timeout=0),
                on_error=self._avatar_error, on_close=self._avatar_closed,
            )
            await session.init()
            connection_id = await session.start()
            self.avatar = session
            self.out.emit("avatar_ready", connection_id=str(connection_id or ""))
        except Exception as e:  # noqa: BLE001
            log.exception("avatar start failed")
            self.avatar = None
            self.out.emit("avatar_error", message=str(e)[:300], starting=True)
        finally:
            self._avatar_starting = False

    def _avatar_error(self, error: Exception) -> None:
        self.out.emit("avatar_error", message=str(error)[:300], starting=False)

    def _avatar_closed(self) -> None:
        if self.avatar is None:
            return
        self.avatar = None
        self._fail_pending("avatar closed")
        self.out.emit("avatar_closed")

    def _fail_pending(self, why: str) -> None:
        while self._pending:
            uid = self._pending.popleft()
            self.out.emit("played", id=uid, ok=False, message=why)
        self._open.clear()
        self._started.clear()

    async def avatar_stop(self) -> None:
        session, self.avatar = self.avatar, None
        if session is None:
            return
        self._fail_pending("avatar stopped")
        try:
            await session.close()
        except Exception:  # noqa: BLE001
            log.warning("avatar close failed", exc_info=True)
        self.out.emit("avatar_closed")

    def _from_avatar(self, data: Any) -> bool:
        return getattr(data, "caller_identity", None) == self.avatar_identity

    async def _rpc_started(self, data: Any) -> str:
        if self._from_avatar(data):
            uid = next((u for u in self._pending if u not in self._started), None)
            if uid is not None:
                self._started.add(uid)
                self.out.emit("play_started", id=uid)
        return "ok"

    async def _rpc_finished(self, data: Any) -> str:
        if self._from_avatar(data) and self._pending:
            uid = self._pending.popleft()
            self._started.discard(uid)
            try:
                info = json.loads(data.payload or "{}")
            except Exception:  # noqa: BLE001
                info = {}
            self.out.emit("played", id=uid, ok=True, position=info.get("playback_position"),
                          interrupted=bool(info.get("interrupted")))
        return "ok"

    def _forget(self, uid: str) -> None:
        """The parent stopped waiting for this one."""
        try:
            self._pending.remove(uid)
        except ValueError:
            pass
        self._open.discard(uid)
        self._started.discard(uid)

    # ── the voice ────────────────────────────────────────────────────────────

    async def audio_pump(self) -> None:
        """Audio in the order it was sent; the commands behind it (messages
        to the room) never wait for a line to finish playing."""
        while True:
            cmd = await self._audio.get()
            uid = str(cmd.get("id") or "")
            if uid in self._dead:
                continue                   # interrupted: the rest of it is not wanted
            gen = self._gen
            try:
                pcm = base64.b64decode(cmd["pcm"]) if cmd.get("pcm") else b""
                end = bool(cmd.get("end"))
                if cmd.get("via") == "voice":
                    await self._voice_out(uid, pcm, end, gen)
                else:
                    await self._avatar_out(uid, pcm, end, gen)
            except asyncio.CancelledError:
                raise
            except Exception as e:  # noqa: BLE001
                log.warning("audio for %s failed: %s", uid, e)
                self._forget(uid)
                self._voice_open.discard(uid)
                self.out.emit("played", id=uid, ok=False, message=str(e)[:200])

    async def _avatar_out(self, uid: str, pcm: bytes, end: bool, gen: int) -> None:
        session = self.avatar
        if session is None:
            raise RuntimeError("no avatar session")
        if uid not in self._open:
            self._open.add(uid)
            self._pending.append(uid)
        step = max(self.sample_rate * AVATAR_CHUNK_MS // 1000 * 2, 2)
        for i in range(0, len(pcm), step):
            if gen != self._gen:
                return
            await session.send_audio(pcm[i:i + step], end=False)
        if end and gen == self._gen:
            await session.send_audio(b"", end=True)
            self._open.discard(uid)

    async def _ensure_voice_track(self) -> None:
        if self._source is not None or self.room is None:
            return
        rtc = self.rtc
        self._source = rtc.AudioSource(self.sample_rate, 1, queue_size_ms=1000)
        self._track = rtc.LocalAudioTrack.create_audio_track("teacher-voice", self._source)
        opts = rtc.TrackPublishOptions(source=rtc.TrackSource.SOURCE_MICROPHONE)
        await self.room.local_participant.publish_track(self._track, opts)

    async def _voice_out(self, uid: str, pcm: bytes, end: bool, gen: int) -> None:
        await self._ensure_voice_track()
        if self._source is None:
            raise RuntimeError("not in a room")
        rtc = self.rtc
        step = self.sample_rate * FRAME_MS // 1000 * 2
        if uid not in self._voice_open:
            self._voice_open.add(uid)
            self._voice_tail = b""
            self.out.emit("play_started", id=uid)
        buf = self._voice_tail + pcm
        usable = len(buf) - (len(buf) % step)
        for i in range(0, usable, step):
            if gen != self._gen:
                return
            await self._source.capture_frame(rtc.AudioFrame(buf[i:i + step], self.sample_rate, 1, step // 2))
        self._voice_tail = buf[usable:]
        if end and gen == self._gen:
            if self._voice_tail:
                last = self._voice_tail + b"\x00" * (step - len(self._voice_tail))
                await self._source.capture_frame(rtc.AudioFrame(last, self.sample_rate, 1, step // 2))
                self._voice_tail = b""
            await self._source.wait_for_playout()
            if gen == self._gen:
                self._voice_open.discard(uid)
                self.out.emit("played", id=uid, ok=True, interrupted=False)

    async def interrupt(self) -> None:
        """Stop what is being said and drop what is queued."""
        self._gen += 1
        gone: List[str] = []
        while not self._audio.empty():
            uid = str(self._audio.get_nowait().get("id") or "")
            if uid and uid not in gone:
                gone.append(uid)
        for uid in list(self._voice_open) + list(self._open):
            if uid not in gone:
                gone.append(uid)
        if len(self._dead) > 2000:
            self._dead.clear()
        self._dead.update(gone)
        self._voice_open.clear()
        self._open.clear()
        if self._source is not None:
            self._source.clear_queue()
            self._voice_tail = b""
        if self.avatar is not None:
            try:
                await self.avatar.interrupt()
            except Exception:  # noqa: BLE001
                log.warning("avatar interrupt failed", exc_info=True)
        for uid in gone:
            if uid in self._started:
                continue                   # the avatar reports the one it was saying itself
            try:
                self._pending.remove(uid)
            except ValueError:
                pass
            self.out.emit("played", id=uid, ok=False, interrupted=True, message="interrupted")

    # ── leaving ──────────────────────────────────────────────────────────────

    async def close(self) -> None:
        if self._closing:
            return
        self._closing = True
        session, self.avatar = self.avatar, None
        if session is not None:
            try:
                await asyncio.wait_for(session.close(), timeout=5)
            except Exception:  # noqa: BLE001
                log.warning("avatar close failed", exc_info=True)
        if self.room is not None:
            wait = LEAVE_AFTER_DATA_SECONDS - (time.monotonic() - self._last_data)
            if wait > 0:
                await asyncio.sleep(wait)
            try:
                await asyncio.wait_for(self.room.disconnect(), timeout=5)
            except Exception:  # noqa: BLE001
                log.warning("room disconnect failed", exc_info=True)
        for task in list(self._tasks):
            task.cancel()
        self.out.emit("closed")


async def _stdin_lines(limit: int = STDIN_LINE_LIMIT) -> asyncio.StreamReader:
    loop = asyncio.get_running_loop()
    reader = asyncio.StreamReader(limit=limit)
    await loop.connect_read_pipe(lambda: asyncio.StreamReaderProtocol(reader), sys.stdin)
    return reader


async def main() -> int:
    out = Out()
    bridge = Bridge(out)
    loop = asyncio.get_running_loop()
    stop = asyncio.Event()
    for sig in (signal.SIGTERM, signal.SIGINT):
        try:
            loop.add_signal_handler(sig, stop.set)
        except (NotImplementedError, RuntimeError):
            pass
    reader = await _stdin_lines()
    pump = asyncio.ensure_future(bridge.audio_pump())

    async def commands() -> None:
        while True:
            line = await reader.readline()
            if not line:
                return                     # stdin closed: the parent is gone
            line = line.strip()
            if not line:
                continue
            try:
                cmd = json.loads(line)
            except Exception:  # noqa: BLE001
                out.emit("error", op="?", message="unreadable command")
                continue
            if not isinstance(cmd, dict) or not await bridge.handle(cmd):
                return

    async def watchdog() -> None:
        while True:
            await asyncio.sleep(5)
            if time.monotonic() - bridge.last_parent > PARENT_SILENCE_SECONDS:
                log.warning("no word from the parent for %ss; leaving", int(PARENT_SILENCE_SECONDS))
                return

    waits = [asyncio.ensure_future(commands()), asyncio.ensure_future(watchdog()), asyncio.ensure_future(stop.wait())]
    try:
        await asyncio.wait(waits, return_when=asyncio.FIRST_COMPLETED)
    finally:
        for w in waits:
            w.cancel()
        pump.cancel()
        await bridge.close()
        out.close()
    return 0


if __name__ == "__main__":
    logging.basicConfig(stream=sys.stderr, level=os.environ.get("CLASSROOM_BRIDGE_LOG", "INFO"),
                        format="%(asctime)s bridge %(levelname)s %(name)s %(message)s")
    try:
        code = asyncio.run(main())
    except KeyboardInterrupt:
        code = 0
    # The room kit keeps native threads; do not wait on them.
    sys.stdout.flush()
    os._exit(code)
