"""The recording of a class: what it was made of, not a film of it.

A class is given on every device from events (the board, the captions, the
questions), a voice, and sometimes a person's voice, camera and screen. The
recording keeps exactly those, and the class screen plays them back:

  * the events go to the database in parts, while the class goes on;
  * the AI teacher's lines are kept already, one sound file each (the
    prepared voice store): the recording only notes which one a line is;
  * the people who speak to the class (an assistant who is live, a learner
    given a turn) are written down by the teacher's own seat, which listens
    to them only while the class hears them;
  * their camera and shared screen are written by a recording server (LiveKit
    Egress), when there is one: CLASSROOM_EGRESS=1. Without it everything
    else is still recorded.

Nothing here may hold up or stop a class: `note` only puts an event in a
list, and everything that can be slow or fail happens beside the class.
"""
from __future__ import annotations

import asyncio
import json
import logging
import os
import shutil
import tempfile
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple
from uuid import uuid4

from sqlalchemy import text

from .. import voice_cache
from . import room_admin, store, tokens

logger = logging.getLogger(__name__)

FLUSH_SECONDS = 10.0
FLUSH_BYTES = 512 * 1024
# The database is away: this much is kept waiting for it, then no more is recorded.
WAITING_MAX_BYTES = 24 * 1024 * 1024
CLOSE_SECONDS = 25.0
UPLOAD_TRIES = 3
KEY_PREFIX = "ai-class/recordings"
VOICE_MIME = "audio/mp4"
CAMERA, SCREEN = "camera", "screen"
SPEAKER_VOICE, GUEST_VOICE = "speaker_voice", "guest_voice"
_MIME_OF = {".mp4": "video/mp4", ".webm": "video/webm", ".ogg": "audio/ogg", ".m4a": VOICE_MIME}
SIGNED_SECONDS = 6 * 60 * 60


def wanted(config: Dict[str, Any]) -> bool:
    """Is this class recorded? Decided when it was made, so that everyone
    who came in was told so."""
    return config.get("record") is True


def egress_on() -> bool:
    return (os.environ.get("CLASSROOM_EGRESS") or "").strip().lower() in ("1", "true", "yes")


# ── the files ────────────────────────────────────────────────────────────────

def _storage() -> Tuple[Any, Optional[str]]:
    """(client, bucket). They are people's voices and faces: a private bucket
    (CLASSROOM_RECORDING_BUCKET), handed out only as signed links. Never the
    bucket the teacher's own lines are in: anybody can read that one."""
    client, _public = voice_cache._s3()
    own = (os.environ.get("CLASSROOM_RECORDING_BUCKET") or "").strip()
    return (client, own) if client is not None and own else (None, None)


def _put(path: Path, key: str, mime: str) -> int:
    client, bucket = _storage()
    if client is None:
        raise RuntimeError("no storage for recordings")
    size = path.stat().st_size
    client.upload_file(str(path), bucket, key, ExtraArgs={"ContentType": mime})
    return size


def signed_url(key: str) -> Optional[str]:
    client, bucket = _storage()
    if client is None:
        return None
    return client.generate_presigned_url("get_object", Params={"Bucket": bucket, "Key": key}, ExpiresIn=SIGNED_SECONDS)


def folder_of(institute_id: str, class_id: str) -> str:
    return f"{KEY_PREFIX}/{institute_id or 'none'}/{class_id}"


# ── the recording server (LiveKit Egress) ────────────────────────────────────

async def _egress(server: tokens.RoomServer, method: str, body: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    import httpx

    headers = {"Authorization": "Bearer " + room_admin.api_token(server, "roomRecord")}
    url = room_admin.api_base(server.url) + "/twirp/livekit.Egress/" + method
    try:
        async with httpx.AsyncClient() as client:
            r = await client.post(url, json=body, headers=headers, timeout=room_admin.API_TIMEOUT_SECONDS)
        if r.status_code == 200:
            got = r.json()
            return got if isinstance(got, dict) else None
        if method == "StopEgress" and r.status_code == 412:
            return None                                             # it had stopped by itself, with its track
        logger.warning("class recording: %s was refused (HTTP %s %s)", method, r.status_code, r.text[:200])
    except Exception as exc:  # noqa: BLE001
        logger.warning("class recording: %s failed (%s)", method, type(exc).__name__)
    return None


def _ms_of(ns: Any) -> Optional[int]:
    try:
        return int(ns) // 1_000_000 or None
    except (TypeError, ValueError):
        return None


async def settle_pictures(rows: List[Dict[str, Any]], server: tokens.RoomServer) -> bool:
    """Ask the recording server how the files it was making turned out.
    True when none is still being made."""
    waiting = False
    for row in rows:
        if row["status"] != "RECORDING":
            continue
        got = await _egress(server, "ListEgress", {"egress_id": row["source_id"]})
        if got is None:
            waiting = True
            continue
        info = next(iter(got.get("items") or []), None)
        status = str((info or {}).get("status") or "EGRESS_STARTING")     # the first value of an enum is left out
        if info is None or status in ("EGRESS_FAILED", "EGRESS_ABORTED"):
            await asyncio.to_thread(store.finish_recording, row["id"], status="FAILED")
            continue
        if status not in ("EGRESS_COMPLETE", "EGRESS_LIMIT_REACHED"):
            waiting = True
            continue
        made = next(iter(info.get("file_results") or info.get("fileResults") or []), None) or info.get("file") or {}
        key = str(made.get("filename") or "")
        begun = _ms_of(made.get("started_at") or made.get("startedAt"))
        ended = _ms_of(made.get("ended_at") or made.get("endedAt"))
        # The server adds the ending that suits what is in the file.
        good = bool(key and begun and ended and ended > begun and int(made.get("size") or 0) > 0)
        await asyncio.to_thread(store.finish_recording, row["id"], status="READY" if good else "FAILED", from_ms=begun,
                                to_ms=ended, file_key=key or None, mime=_MIME_OF.get(Path(key).suffix),
                                size=int(made.get("size") or 0))
    return not waiting


# ── one class being recorded ─────────────────────────────────────────────────

class ClassRecorder:
    """Set as the room's `recorder`. `note` sees every event the class sends
    to everyone, `clip` every finished sound file, `picture` every camera and
    screen that comes on or goes off."""

    def __init__(self, *, class_id: str, institute_id: str, engine: Any, room: Any, voice: Any,
                 server: tokens.RoomServer) -> None:
        self.class_id, self.institute_id = class_id, institute_id
        self.engine, self.room, self.voice, self.server = engine, room, voice, server
        self.folder: Optional[Path] = Path(tempfile.mkdtemp(prefix="class-rec-"))
        self._parts: List[Tuple[int, str]] = []                     # (time, event as JSON), not saved yet
        self._bytes = 0
        self._begun = False
        self._stopped = False                                       # gave up on the events: nothing more is kept
        self._full = asyncio.Event()
        self._saving = asyncio.Lock()
        self._task: Optional["asyncio.Future"] = asyncio.ensure_future(self._keep_saving())
        self._jobs: Set["asyncio.Future"] = set()
        self._taken: Set[str] = set()                               # sound files already looked after
        self._heard: Dict[str, str] = {}                            # seat -> speaker_voice | guest_voice
        self.keeps_people = _storage()[0] is not None               # nowhere private to put them: only the events are kept
        if not self.keeps_people:
            logger.warning("class %s: no private storage (CLASSROOM_RECORDING_BUCKET); the people who speak are not recorded", class_id)
        self._live: Optional[str] = None                            # the assistant who is speaking to the class
        self._pictures: Dict[str, Tuple[str, str]] = {}             # track -> (seat, camera | screen)
        self._filming: Dict[str, Optional[str]] = {}                # track -> the recording server's job

    # what the class sends -----------------------------------------------------

    def note(self, event: Dict[str, Any]) -> None:
        try:
            self._note(event)
        except Exception:  # noqa: BLE001
            logger.warning("class %s: an event could not be recorded", self.class_id, exc_info=True)

    def _note(self, event: Dict[str, Any]) -> None:
        kind = event.get("type")
        if kind == "control":
            self._people(event)
        # Who was there, and which of the staff was looking at them, is not kept.
        if self._stopped or self.engine.started_ms is None or kind in ("names", "watched"):
            return                                                  # the waiting before the class is not part of it
        now = int(event.get("t") or self.room.now_ms())
        if not self._begun:
            # The class as it stands: from here a screen can follow the events. After a
            # restart there is one more, from the server that carries the class on.
            self._begun = True
            self._add(now, {**self.engine.snapshot(""), "names": [], "watched": None, "t": now})
        if kind == "say":
            event = {**event, "voice": self.voice.kept_as(str(event.get("text") or ""))}
        self._add(now, event)

    def _add(self, at: int, event: Dict[str, Any]) -> None:
        text_ = json.dumps(event, ensure_ascii=False, separators=(",", ":"))
        if self._bytes + len(text_) > WAITING_MAX_BYTES:
            self._stopped = True
            logger.error("class %s: its events could not be saved for too long; not recorded any further", self.class_id)
            return
        self._parts.append((at, text_))
        self._bytes += len(text_)
        if self._bytes >= FLUSH_BYTES:
            self._full.set()

    async def _keep_saving(self) -> None:
        while True:
            try:
                await asyncio.wait_for(self._full.wait(), timeout=FLUSH_SECONDS)
            except asyncio.TimeoutError:
                pass
            if not await self._save():
                await asyncio.sleep(FLUSH_SECONDS)

    async def _save(self) -> bool:
        async with self._saving:
            self._full.clear()
            parts = list(self._parts)
            if not parts:
                return True
            try:
                # \\u0000 cannot be kept in a JSONB column.
                body = "[" + ",".join(p for _, p in parts).replace("\\u0000", "") + "]"
                # Shielded: a save that is with the database when the class closes is let finish, so its part is never saved twice.
                await asyncio.shield(asyncio.to_thread(store.save_timeline, self.class_id, parts[0][0], parts[-1][0], body))
            except asyncio.CancelledError:
                raise
            except Exception:  # noqa: BLE001
                logger.warning("class %s: a part of its recording was not saved yet", self.class_id, exc_info=True)
                return False
            del self._parts[:len(parts)]
            self._bytes -= sum(len(p) for _, p in parts)
            return True

    # the people who speak -----------------------------------------------------

    def _people(self, control: Dict[str, Any]) -> None:
        """Listen to exactly who the class hears now."""
        if not self.keeps_people:
            return
        speaker, guest = control.get("speaker"), control.get("guest")
        live = speaker.get("identity") if isinstance(speaker, dict) else None
        hear: Dict[str, str] = {live: SPEAKER_VOICE} if live else {}
        if live and isinstance(guest, dict) and guest.get("on") and guest.get("identity"):
            hear[guest["identity"]] = GUEST_VOICE
        if set(hear) != set(self._heard):
            self.room.listen(list(hear), str(self.folder))
        self._heard = hear
        if live != self._live:
            self._live = live
            self._film()

    def clip(self, ev: Dict[str, Any]) -> None:
        """A sound file is finished."""
        self._take(Path(str(ev.get("path") or "")))

    def _take(self, path: Path) -> None:
        if self.folder is None or path.parent != self.folder or path.suffix != ".m4a" or path.name in self._taken:
            return
        self._taken.add(path.name)
        self._later(self._keep_clip(path))

    async def _keep_clip(self, path: Path) -> None:
        # <first moment>-<length in ms>-<seat>.m4a, as the teacher's seat named it
        try:
            begun, length, seat = path.stem.split("-", 2)
            from_ms, to_ms = int(begun), int(begun) + int(length)
        except ValueError:
            return
        member = self.engine.members.get(seat)
        kind = SPEAKER_VOICE if member is not None and member.staff else GUEST_VOICE
        key = f"{folder_of(self.institute_id, self.class_id)}/{uuid4().hex}.m4a"
        for wait in (0.0, 2.0, 5.0)[:UPLOAD_TRIES]:
            await asyncio.sleep(wait)
            try:
                size = await asyncio.to_thread(_put, path, key, VOICE_MIME)
                await asyncio.to_thread(lambda: store.save_recording(
                    self.class_id, kind=kind, from_ms=from_ms, to_ms=to_ms, file_key=key, mime=VOICE_MIME, size=size))
                path.unlink(missing_ok=True)
                return
            except Exception:  # noqa: BLE001
                logger.warning("class %s: a voice in its recording was not kept yet", self.class_id, exc_info=True)
        logger.error("class %s: %s ms of a person's voice is missing from its recording", self.class_id, to_ms - from_ms)

    # their camera and screen --------------------------------------------------

    def picture(self, ev: Dict[str, Any]) -> None:
        track, seat, what = str(ev.get("track") or ""), str(ev.get("identity") or ""), ev.get("source")
        if not track or what not in (CAMERA, SCREEN):
            return
        if ev.get("on"):
            self._pictures[track] = (seat, what)
        else:
            self._pictures.pop(track, None)
        self._film()

    def _film(self) -> None:
        """Film the camera and screen of whoever is live, and nobody else."""
        if not egress_on():
            return
        on = {t: what for t, (seat, what) in self._pictures.items() if seat == self._live}
        for track, what in on.items():
            if track not in self._filming:
                self._filming[track] = None
                self._later(self._start_filming(track, what))
        for track in [t for t in self._filming if t not in on]:
            job = self._filming.pop(track)
            if job:                                                 # one still starting is stopped as it starts
                self._later(_egress(self.server, "StopEgress", {"egress_id": job}))

    async def _start_filming(self, track: str, what: str) -> None:
        key = f"{folder_of(self.institute_id, self.class_id)}/{uuid4().hex}"
        got = await _egress(self.server, "StartTrackEgress", {
            "room_name": self.room.room_name, "track_id": track, "file": {"filepath": key, "disable_manifest": True}})
        job = str((got or {}).get("egress_id") or (got or {}).get("egressId") or "")
        if not job:
            return
        await asyncio.to_thread(lambda: store.save_recording(
            self.class_id, kind=what, status="RECORDING", from_ms=self.room.now_ms(), file_key=key, mime="video/mp4",
            source_id=job))
        if track in self._filming:
            self._filming[track] = job
        else:
            await _egress(self.server, "StopEgress", {"egress_id": job})

    # the end ------------------------------------------------------------------

    def _later(self, coro: Any) -> None:
        task = asyncio.ensure_future(coro)
        self._jobs.add(task)
        task.add_done_callback(self._jobs.discard)

    async def close(self) -> None:
        """After the teacher's seat was left. Saves what is left; never raises."""
        try:
            self._live = None
            self._film()
            if self._task is not None:
                self._task.cancel()
                await asyncio.gather(self._task, return_exceptions=True)
            for wait in (0.0, 1.0, 3.0):
                await asyncio.sleep(wait)
                if await self._save():
                    break
            else:
                logger.error("class %s: the last part of its recording was not saved", self.class_id)
            # Files the seat finished without being able to say so.
            if self.folder is not None:
                for path in sorted(self.folder.glob("*.m4a")):
                    self._take(path)
            if self._jobs:
                await asyncio.wait(set(self._jobs), timeout=CLOSE_SECONDS)
        except Exception:  # noqa: BLE001
            logger.warning("class %s: closing its recording failed", self.class_id, exc_info=True)
        finally:
            for job in list(self._jobs):
                job.cancel()
            if self.folder is not None:
                shutil.rmtree(self.folder, ignore_errors=True)
                self.folder = None


# ── playing it back ──────────────────────────────────────────────────────────

CHAPTER_MIN_MS = 20_000


def chapters(events: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Where each topic begins, and where a person takes over from the AI
    teacher: {"at_ms", "title", "who": "teacher" | the person's name}."""
    out: List[Dict[str, Any]] = []
    topic, who = "", None

    def begin(at: int) -> None:
        entry = {"at_ms": at, "title": topic, "who": who}
        if out and at - out[-1]["at_ms"] < CHAPTER_MIN_MS:
            entry["at_ms"] = out[-1]["at_ms"]
            out.pop()                                               # too short to be a chapter: it becomes this one
        if not out or (out[-1]["title"], out[-1]["who"]) != (topic, who):
            out.append(entry)

    for e in events:
        at = int(e.get("t") or 0)
        before = (topic, who)
        if e.get("type") in ("snapshot", "control"):
            speaker = e.get("speaker")
            who = (str(speaker.get("name") or "") or "") if isinstance(speaker, dict) else None
        if isinstance(e.get("progress"), dict):
            topic = str(e["progress"].get("topic_title") or "") or topic
        if (topic, who) != before or not out:
            begin(at)
    return out


def _links(db: Any, keys: List[str]) -> Dict[str, str]:
    if not keys:
        return {}
    rows = db.execute(text("SELECT cache_key, url FROM tutor_tts_cache WHERE cache_key = ANY(:k)"), {"k": keys}).fetchall()
    return {r[0]: r[1] for r in rows}


def playback(db: Any, row: Dict[str, Any]) -> Dict[str, Any]:
    """Everything a screen needs to give this class again."""
    events = store.timeline(db, row["id"])
    if not events:
        return {"state": "none"}
    files = store.recordings(db, row["id"])
    voices = _links(db, sorted({e["voice"] for e in events if e.get("type") == "say" and e.get("voice")}))
    clips = []
    for f in files:
        url = signed_url(f["file_key"]) if f["status"] == "READY" and f["to_ms"] else None
        if url:
            clips.append({"kind": f["kind"], "from_ms": f["from_ms"], "to_ms": f["to_ms"], "url": url, "mime": f["mime"]})
    return {"state": "ready", "from_ms": events[0].get("t"), "to_ms": events[-1].get("t"), "events": events,
            "voices": voices, "clips": clips, "chapters": chapters(events),
            "making": sum(1 for f in files if f["status"] == "RECORDING"), "links_good_for": SIGNED_SECONDS}


__all__ = ["ClassRecorder", "chapters", "egress_on", "playback", "settle_pictures", "signed_url", "wanted"]
