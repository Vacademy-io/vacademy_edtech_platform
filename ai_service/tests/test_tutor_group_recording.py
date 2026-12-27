"""The recording of a class: every event kept in order, only the people the
class hears written down, and nothing that goes wrong with it ever reaching
the class. The database parts run on a REAL Postgres (AI_LIMITS_PG_URL)."""
import asyncio
import json
from types import SimpleNamespace

import pytest
from sqlalchemy import text

from app.routers import tutor_class as api
from app.services.tutor.group import recording, runner, store, tokens
from test_tutor_group_api import Session, scheduled, world  # noqa: F401 (fixtures)

SERVER = tokens.RoomServer("wss://rtc.example", "key", "s" * 40)


class Room:
    room_name = "cls_1"

    def __init__(self):
        self.heard, self.t = [], 1_000

    def now_ms(self):
        self.t += 10
        return self.t

    def listen(self, people, folder):
        self.heard.append(sorted(people))


STORAGE = recording._storage


@pytest.fixture
def kept(monkeypatch):
    k = SimpleNamespace(parts=[], files=[], done=[], away=False, uploads=[], asked=[], answers={})

    def save_timeline(class_id, a, b, body):
        if k.away:
            raise RuntimeError("the database is away")
        k.parts.append((a, b, json.loads(body)))
    monkeypatch.setattr(store, "save_timeline", save_timeline)
    monkeypatch.setattr(store, "save_recording", lambda class_id, **kw: k.files.append(kw) or "rec-1")
    monkeypatch.setattr(store, "finish_recording", lambda rid, **kw: k.done.append((rid, kw)))
    monkeypatch.setattr(recording, "_put", lambda path, key, mime: k.uploads.append((path.read_bytes(), key)) or 5)

    async def egress(server, method, body):
        k.asked.append((method, body))
        return k.answers.get(method)
    monkeypatch.setattr(recording, "_egress", egress)
    monkeypatch.setattr(recording, "_storage", lambda: (object(), "private"))
    return k


def make(started=500):
    people = {"u_staff": SimpleNamespace(staff=True), "u_kid": SimpleNamespace(staff=False)}
    engine = SimpleNamespace(started_ms=started, members=people, snapshot=lambda who: {"type": "snapshot", "phase": "teaching", "you": None})
    room = Room()
    voice = SimpleNamespace(kept_as=lambda piece: "key:" + piece)
    return recording.ClassRecorder(class_id="c1", institute_id="i1", engine=engine, room=room, voice=voice, server=SERVER), engine, room


def control(speaker=None, guest=None, on=True):
    return {"type": "control", "speaker": {"identity": speaker, "name": "Meera"} if speaker else None,
            "guest": {"identity": guest, "name": "Kid", "on": on} if guest else None}


@pytest.mark.asyncio
async def test_a_class_is_kept_from_its_first_word_as_it_was_sent(kept):
    rec, engine, _ = make(started=None)
    rec.note({"type": "people", "count": 3, "t": 100, "seq": 1})        # still the lobby
    engine.started_ms = 500
    ops = [{"id": "a"}]
    board = {"type": "board", "ops": ops, "t": 510, "seq": 2}
    rec.note(board)
    ops.append({"id": "b"})                                             # the board goes on growing: what was sent stays as sent
    said = {"type": "say", "text": "Hello\u0000 all", "t": 520, "seq": 3}
    rec.note(said)
    await rec.close()
    ((a, b, events),) = kept.parts
    assert (a, b) == (510, 520) and [e["type"] for e in events] == ["snapshot", "board", "say"]
    assert events[0]["t"] == 510 and events[1]["ops"] == [{"id": "a"}]
    assert events[2]["voice"].startswith("key:Hello") and events[2]["text"] == "Hello all"
    assert "voice" not in said                                          # nothing of this goes to the class


@pytest.mark.asyncio
async def test_a_database_that_is_away_loses_nothing_and_a_full_one_never_stops_the_class(kept, monkeypatch):
    rec, _, _ = make()
    kept.away = True
    rec.note({"type": "people", "count": 1, "t": 1, "seq": 1})
    assert await rec._save() is False
    rec.note({"type": "people", "count": 2, "t": 2, "seq": 2})
    kept.away = False
    assert await rec._save() is True and await rec._save() is True
    assert [e.get("count") for e in kept.parts[0][2]] == [None, 1, 2] and len(kept.parts) == 1
    monkeypatch.setattr(recording, "WAITING_MAX_BYTES", 10)
    rec.note({"type": "say", "text": "more than fits", "t": 3})
    rec.note({"type": "say", "t": 4})
    assert rec._stopped and rec._parts == []
    rec.engine.snapshot = None                                          # and a fault in it stays in it
    rec._begun = rec._stopped = False
    rec.note({"type": "say", "text": "x", "t": 5})
    await rec.close()


@pytest.mark.asyncio
async def test_only_whoever_the_class_hears_is_written_down(kept):
    rec, _, room = make()
    rec.note(control("u_staff"))
    rec.note(control("u_staff"))                                        # nothing changed: nothing is asked
    rec.note(control("u_staff", "u_kid", on=False))                     # given a turn, microphone not on yet
    rec.note(control("u_staff", "u_kid"))
    rec.note(control("u_staff"))
    rec.note(control())
    assert room.heard == [["u_staff"], ["u_kid", "u_staff"], ["u_staff"], []]
    voice = rec.folder / "1700000000000-1500-u_kid.m4a"
    voice.write_bytes(b"sound")
    rec.clip({"path": str(voice)})
    rec.clip({"path": str(voice)})                                      # told twice: kept once
    rec.clip({"path": "/etc/passwd"})
    left = rec.folder / "1700000005000-900-u_staff.m4a"                 # the seat died before it could say so
    left.write_bytes(b"more")
    (rec.folder / "1700000009000-u_staff.part").write_bytes(b"half")
    folder = rec.folder
    await rec.close()
    assert sorted((f["kind"], f["from_ms"], f["to_ms"]) for f in kept.files) == [
        ("guest_voice", 1700000000000, 1700000001500), ("speaker_voice", 1700000005000, 1700000005900)]
    assert len(kept.uploads) == 2 and all(k.startswith("ai-class/recordings/i1/c1/") for _, k in kept.uploads)
    assert not folder.exists()


@pytest.mark.asyncio
async def test_without_a_private_place_for_them_nobody_who_speaks_is_recorded(kept, monkeypatch):
    monkeypatch.setattr(recording, "_storage", STORAGE)
    monkeypatch.setattr(recording.voice_cache, "_s3", lambda: (object(), "a-public-bucket"))
    monkeypatch.setenv("CLASSROOM_EGRESS", "1")
    monkeypatch.delenv("CLASSROOM_RECORDING_BUCKET", raising=False)
    assert recording._storage() == (None, None) and recording.signed_url("k") is None
    rec, _, room = make()
    rec.picture({"track": "T1", "identity": "u_staff", "source": "camera", "on": True})
    rec.note(control("u_staff", "u_kid"))
    await rec.close()
    assert room.heard == [] and kept.asked == [] and len(kept.parts) == 1   # what the class was shown is kept
    monkeypatch.setenv("CLASSROOM_RECORDING_BUCKET", "private")
    assert recording._storage()[1] == "private"


@pytest.mark.asyncio
async def test_camera_and_screen_are_filmed_only_for_whoever_is_live_and_only_with_a_recording_server(kept, monkeypatch):
    monkeypatch.delenv("CLASSROOM_EGRESS", raising=False)
    rec, _, _ = make()
    rec.note(control("u_staff"))
    rec.picture({"track": "T1", "identity": "u_staff", "source": "camera", "on": True})
    await rec.close()
    assert kept.asked == []

    monkeypatch.setenv("CLASSROOM_EGRESS", "1")
    kept.answers["StartTrackEgress"] = {"egress_id": "EG1"}
    rec, _, _ = make()
    rec.picture({"track": "T1", "identity": "u_staff", "source": "camera", "on": True})
    rec.picture({"track": "T9", "identity": "u_other", "source": "camera", "on": True})
    await asyncio.sleep(0.02)
    assert kept.asked == []                                             # on, but not speaking to the class
    rec.note(control("u_staff"))
    await asyncio.sleep(0.05)
    ((method, body),) = kept.asked
    assert method == "StartTrackEgress" and body["track_id"] == "T1" and body["room_name"] == "cls_1"
    assert kept.files[0]["status"] == "RECORDING" and kept.files[0]["source_id"] == "EG1" and kept.files[0]["kind"] == "camera"
    rec.note(control())
    await asyncio.sleep(0.02)
    assert kept.asked[-1] == ("StopEgress", {"egress_id": "EG1"})
    await rec.close()


@pytest.mark.asyncio
async def test_what_the_recording_server_made_of_it(kept):
    row = {"id": "r1", "status": "RECORDING", "source_id": "EG1"}
    kept.answers["ListEgress"] = {"items": [{"status": "EGRESS_ACTIVE"}]}
    assert await recording.settle_pictures([row, {"id": "r0", "status": "READY"}], SERVER) is False and kept.done == []
    kept.answers["ListEgress"] = {"items": [{"status": "EGRESS_COMPLETE", "file_results": [
        {"filename": "ai-class/x.webm", "started_at": "1700000000123456789", "ended_at": "1700000009000000000", "size": "99"}]}]}
    assert await recording.settle_pictures([row], SERVER) is True
    assert kept.done[-1] == ("r1", {"status": "READY", "from_ms": 1700000000123, "to_ms": 1700000009000,
                                    "file_key": "ai-class/x.webm", "mime": "video/webm", "size": 99})
    kept.answers["ListEgress"] = {"items": [{"status": "EGRESS_FAILED"}]}
    assert await recording.settle_pictures([row], SERVER) is True and kept.done[-1][1] == {"status": "FAILED"}
    kept.answers["ListEgress"] = None                                   # it did not answer: asked again another time
    assert await recording.settle_pictures([row], SERVER) is False


def test_chapters_follow_the_topics_and_whoever_takes_over():
    def topic(t, title):
        return {"type": "phase", "t": t, "progress": {"topic_title": title}}
    events = [{"type": "snapshot", "t": 0, "speaker": None, "progress": {"topic_title": "Speed"}}, topic(5_000, "Speed"),
              topic(60_000, "Distance"), {**control("u"), "t": 65_000}, {**control("u"), "t": 90_000}, {**control(), "t": 200_000}]
    assert recording.chapters(events) == [
        {"at_ms": 0, "title": "Speed", "who": None}, {"at_ms": 60_000, "title": "Distance", "who": "Meera"},
        {"at_ms": 200_000, "title": "Distance", "who": None}]
    assert recording.chapters([]) == []


def _given(world, ss):
    """A class that was taught, and what was kept of it."""
    with world.scratch() as s:
        cid = store.class_by_schedule(s, ss)["id"]
        s.execute(text("INSERT INTO tutor_tts_cache VALUES ('k1', 'https://voice/1.mp3') ON CONFLICT DO NOTHING"))
        s.execute(text("UPDATE tutor_class SET started_at = now(), status = 'ENDED', ended_at = now() WHERE id = :c"), {"c": cid})
    store.save_timeline(cid, 20, 30, json.dumps([{"type": "say", "t": 20, "seq": 3, "text": "two", "voice": "k2"}]))
    store.save_timeline(cid, 10, 19, json.dumps([{"type": "snapshot", "t": 10, "progress": {"topic_title": "Speed"}},
                                                 {"type": "say", "t": 11, "seq": 2, "text": "one", "voice": "k1"}]))
    store.save_recording(cid, kind="speaker_voice", from_ms=12, to_ms=18, file_key="f1", mime="audio/mp4")
    store.save_recording(cid, kind="camera", from_ms=12, file_key="f2", mime="video/mp4", status="RECORDING", source_id="EG1")
    return cid


def test_a_class_that_is_over_can_be_watched_again_by_those_it_was_for(world, monkeypatch):  # noqa: F811
    monkeypatch.setattr(recording, "signed_url", lambda key: "https://signed/" + key)

    async def egress(server, method, body):
        return {"items": [{"status": "EGRESS_COMPLETE", "file_results": [
            {"filename": "f2.mp4", "started_at": 13_000_000, "ended_at": 17_000_000, "size": 9}]}]}
    monkeypatch.setattr(recording, "_egress", egress)
    _, ss, _ = scheduled(world)
    url = f"/tutor-class/v1/classes/{ss}"
    c = world.as_learner()
    assert c.get(url + "/status").json()["recorded"] is True             # said before anyone comes in
    assert c.post(url + "/join").json()["class"]["recorded"] is True
    assert c.get(url + "/replay").status_code == 409                     # not over
    _given(world, ss)
    assert c.get(url + "/status").json()["replay"] is True
    got = world.as_learner("bela").get(url + "/replay").json()           # of the batch, but was not there
    assert [e["t"] for e in got["events"]] == [10, 11, 20] and got["state"] == "ready"
    assert got["voices"] == {"k1": "https://voice/1.mp3"} and got["chapters"] == [{"at_ms": 10, "title": "Speed", "who": None}]
    assert got["clips"] == [
        {"kind": "speaker_voice", "from_ms": 12, "to_ms": 18, "url": "https://signed/f1", "mime": "audio/mp4"},
        {"kind": "camera", "from_ms": 13, "to_ms": 17, "url": "https://signed/f2.mp4", "mime": "video/mp4"}]
    assert world.as_learner("stranger").get(url + "/replay").status_code == 403
    monkeypatch.setattr(api, "_platform_secret", lambda: b"k" * 32)
    ticket = tokens.assist_ticket(b"k" * 32, schedule_id=ss, institute_id="inst-1", user_id="teacher-1", name="M")
    assert world.as_staff().post("/tutor-class/v1/assist/replay", json={"ticket": ticket}).json()["state"] == "ready"


def test_staff_can_have_a_class_not_recorded_and_older_classes_never_were(world):  # noqa: F811
    ls, ss, slides = scheduled(world)
    put = lambda **kw: world.as_staff().put(f"/tutor-class/v1/setup/{ls}", json={"slide_ids": slides, **kw}).json()  # noqa: E731
    assert put()["record"] is True and put(record=False)["record"] is False
    api._plan_cache.clear()
    c = world.as_learner()
    assert not c.get(f"/tutor-class/v1/classes/{ss}/status").json()["recorded"]
    assert c.post(f"/tutor-class/v1/classes/{ss}/join").json()["class"]["recorded"] is False
    assert not recording.wanted({}) and runner.records({}) is True


def test_a_service_newer_than_the_database_still_answers(world, monkeypatch):  # noqa: F811
    monkeypatch.setattr(store, "_recording_tables", False)

    class Old:
        def execute(self, *a):
            return SimpleNamespace(scalar=lambda: None)
    assert store.has_timeline(Old(), "c") is False
