"""Group AI class: the real room adapter (`group/room.py`) against a stand-in
for the bridge process. No network and no child process; clocks are real but
every delay is scaled down, so the whole file runs in a few seconds."""
import asyncio
import base64
import json
import time

import pytest

from app.services.tutor.group import room as room_mod
from app.services.tutor.group import tokens
from app.services.tutor.group.voice import BYTES_PER_SECOND

SERVER = tokens.RoomServer(url="wss://rtc.example", api_key="key", api_secret="s" * 40)


@pytest.fixture(autouse=True)
def _fast(monkeypatch):
    """The same rules, a tenth of the waiting."""
    monkeypatch.setattr(room_mod, "SELF_START_SECONDS", 0.40)
    monkeypatch.setattr(room_mod, "HOLD_SECONDS", 0.15)
    monkeypatch.setattr(room_mod, "JOIN_MARGIN_SECONDS", 0.05)
    monkeypatch.setattr(room_mod, "START_TIMEOUT_SECONDS", 0.40)
    monkeypatch.setattr(room_mod, "ASSUMED_LATENCY", {"avatar": 0.10, "voice": 0.03})
    monkeypatch.setattr(room_mod, "HEARD_AFTER_STARTED", {"avatar": 0.02, "voice": 0.02})
    monkeypatch.setattr(room_mod, "TAIL_SECONDS", {"avatar": 0.02, "voice": 0.02})
    monkeypatch.setattr(room_mod, "FACE_START_TIMEOUT_SECONDS", 0.5)
    monkeypatch.setattr(room_mod, "FACE_RETRY_AFTER_SECONDS", 0.2)
    monkeypatch.setattr(room_mod, "RESTART_DELAYS", (0.02, 0.02, 0.02))
    monkeypatch.setattr(room_mod, "ROOM_DOWN_GIVE_UP_SECONDS", 0.5)
    monkeypatch.setattr(room_mod, "CONNECT_TIMEOUT_SECONDS", 0.3)
    monkeypatch.setattr(room_mod, "PING_EVERY_SECONDS", 0.05)
    monkeypatch.setattr(room_mod, "PONG_TIMEOUT_SECONDS", 0.25)
    monkeypatch.setattr(room_mod, "PEOPLE_EVERY_SECONDS", 3600.0)
    monkeypatch.setattr(room_mod, "FACE_SETTLE_SECONDS", 0.02)
    monkeypatch.setattr(room_mod, "FACE_RESTART_PAUSE_SECONDS", 0.03)
    monkeypatch.setattr(room_mod, "FACE_STOP_TIMEOUT_SECONDS", 0.3)
    monkeypatch.setattr(room_mod, "FIRST_SOUND_WAIT_SECONDS", 1.5)
    monkeypatch.setattr(room_mod, "PIECE_WAIT_SECONDS", 1.5)
    monkeypatch.setattr(room_mod, "CAPTIONS_ONLY_SECONDS", 0.5)
    monkeypatch.setattr(room_mod, "PIECE_TIMEOUT_SECONDS", 4.5)
    monkeypatch.setattr(room_mod, "SEAT_LOOKUP_TIMEOUT_SECONDS", 0.5)
    monkeypatch.setattr(room_mod, "SEAT_UNKNOWN_SECONDS", 1.0)
    monkeypatch.setattr(room_mod, "SEAT_RETRY_SECONDS", 0.2)


def sound(seconds):
    return b"\x01\x00" * int(seconds * BYTES_PER_SECOND / 2)


class FakeVoice:
    """`pcm(piece)`: a piece named "x:0.3" is 0.3 s of sound; "x:0.3@0.5"
    takes half a second to make; "x:none" cannot be made. `asked` = every
    piece asked for, `made` = those whose sound came, `dropped` = those that
    were no longer waited for and stopped."""

    def __init__(self):
        self.asked, self.made, self.dropped = [], [], []
        self.delays = {}              # piece -> how long it takes now, whatever its name says

    async def pcm(self, piece):
        self.asked.append(piece)
        spec = piece.split(":")[1]
        dur, _, delay = spec.partition("@")
        delay = self.delays.get(piece, float(delay) if delay else 0.0)
        try:
            if delay:
                await asyncio.sleep(delay)
        except asyncio.CancelledError:
            self.dropped.append(piece)
            raise
        if dur == "none":
            return None
        self.made.append(piece)
        return sound(float(dur))


class FakeBridge:
    """What the bridge process does, as far as the adapter can tell."""
    made = []
    refuse_start = False
    refuse_connect = False
    people = []
    face_fails = False
    avatar_latency = 0.06
    silent_start = False              # never report "started"

    def __init__(self, on_event, label=""):
        self.on_event, self.label = on_event, label
        self.sent, self.running, self.stopped = [], False, False
        self.replies = {}             # rid -> {"seconds", "via", "started", "t0"}
        self.pongs = True
        self.pong_extra = {}          # what the next pongs say about the seat
        self.face = "none"            # none | starting | up
        self.face_start_takes = 0.02
        self.says_closed = True
        self.stderr_tail = ""
        FakeBridge.made.append(self)

    async def start(self):
        if FakeBridge.refuse_start:
            raise RuntimeError("no such python")
        self.running = True

    def _later(self, delay, ev):
        def fire():
            if self.running:
                self.on_event(ev)
        asyncio.get_running_loop().call_later(delay, fire)

    def send(self, op, **f):
        if not self.running:
            return False
        self.sent.append((op, f, time.monotonic()))
        if op == "connect":
            if not FakeBridge.refuse_connect:
                self._later(0.01, {"ev": "connected", "identity": "teacher", "room": "r",
                                   "people": [dict(p) for p in FakeBridge.people], "avatar_present": False})
        elif op == "ping":
            if self.pongs:
                self._later(0.0, {"ev": "pong", "n": f.get("n"), **self.pong_extra})
        elif op == "people":
            self._later(0.0, {"ev": "people", "people": [dict(p) for p in FakeBridge.people]})
        elif op == "avatar_start":
            # As the real bridge: a start is ignored while a session exists or
            # is being made; a stop ends only a session that is up, and says
            # so; a stop that finds one still starting does nothing.
            if self.face == "none":
                self.face = "starting"
                fails = FakeBridge.face_fails

                def started():
                    if not self.running:
                        return
                    if fails:
                        self.face = "none"
                        self.on_event({"ev": "avatar_error", "message": "quota", "starting": True})
                    else:
                        self.face = "up"
                        self.on_event({"ev": "avatar_ready", "connection_id": "c"})
                        self._later(0.01, {"ev": "avatar_joined"})
                asyncio.get_running_loop().call_later(self.face_start_takes, started)
        elif op == "avatar_stop":
            if self.face == "up":
                self.face = "none"
                if self.says_closed:
                    self._later(0.01, {"ev": "avatar_closed"})
        elif op == "audio":
            self._audio(f)
        elif op == "close":
            self._later(0.0, {"ev": "closed"})
            self._later(0.01, {"ev": "exit", "code": 0})
        return True

    def _audio(self, f):
        r = self.replies.setdefault(f["id"], {"seconds": 0.0, "via": f["via"], "started": False, "ended": False})
        if f.get("pcm"):
            r["seconds"] += len(base64.b64decode(f["pcm"])) / BYTES_PER_SECOND
        if f.get("end"):
            r["ended"] = True
        enough = r["via"] == "voice" or r["ended"] or r["seconds"] >= room_mod.SELF_START_SECONDS
        if enough and not r["started"]:
            r["started"] = True
            if not FakeBridge.silent_start:
                self._later(0.0 if r["via"] == "voice" else FakeBridge.avatar_latency, {"ev": "play_started", "id": f["id"]})

    async def stop(self, timeout=6.0):
        self.running, self.stopped = False, True

    # what a test asks of it
    def ops(self, name):
        return [f for op, f, _t in self.sent if op == name]

    def data(self):
        return [(f["to"], json.loads(f["text"])) for f in self.ops("data")]


@pytest.fixture(autouse=True)
def _fresh_bridges():
    FakeBridge.made = []
    FakeBridge.refuse_start = FakeBridge.refuse_connect = FakeBridge.face_fails = FakeBridge.silent_start = False
    FakeBridge.people = []
    FakeBridge.avatar_latency = 0.06
    yield


class FakeEngine:
    def __init__(self):
        self.calls, self.holds = [], set()
        self.stamps = []              # at_ms of every message, in order
        self.times = []               # when each message reached the conductor (monotonic clock)

    async def on_join(self, identity, name="", *, staff=False, assistant=None):
        self.calls.append(("join", identity, name, staff))

    async def on_leave(self, identity):
        self.calls.append(("leave", identity))

    async def on_message(self, identity, msg, *, at_ms=None):
        self.calls.append(("msg", identity, msg))
        self.stamps.append(at_ms)
        self.times.append(time.monotonic())

    def set_hold(self, name, on):
        self.calls.append(("hold", name, on))
        (self.holds.add if on else self.holds.discard)(name)


SEATS = {"u_aaaa": room_mod.Seat("Asha Rao"), "u_bbbb": room_mod.Seat("Bala K"), "u_staff": room_mod.Seat("Ms Devi", staff=True)}


async def _open(*, face=False, lost=None, keep=None, who=None):
    async def known(identity):
        return SEATS.get(identity)
    who = who or known
    voice, engine = FakeVoice(), FakeEngine()
    cfg = room_mod.FaceConfig(api_key="k", app_id="a", avatar_id="av") if face else None
    r = room_mod.LiveKitClassRoom(class_id="c1", room_name="cls_c1", server=SERVER, voice=voice, who=who, face=cfg,
                                  bridge_factory=lambda on_event, label: FakeBridge(on_event, label), on_room_lost=lost,
                                  keep_seat=keep)
    r.attach(engine)
    await r.open()
    await asyncio.sleep(0.03)
    return r, engine, voice, FakeBridge.made[-1]


async def _settle(seconds=0.03):
    await asyncio.sleep(seconds)


# ── seats and messages ───────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_people_already_in_the_room_and_people_who_come_and_go_reach_the_conductor_by_name():
    FakeBridge.people = [{"identity": "u_aaaa", "name": "", "metadata": ""}]
    r, engine, _v, b = await _open()
    connect = b.ops("connect")[0]
    assert connect["url"] == SERVER.url and connect["topic"] == "class" and connect["token"].count(".") == 2
    assert engine.calls == [("join", "u_aaaa", "Asha Rao", False)]
    b.on_event({"ev": "join", "identity": "u_staff", "name": "", "metadata": ""})
    b.on_event({"ev": "join", "identity": "u_zzzz", "name": "Mallory", "metadata": ""})      # a seat we never gave out
    b.on_event({"ev": "join", "identity": "someone-else", "name": "", "metadata": ""})      # not a class seat at all
    b.on_event({"ev": "leave", "identity": "u_aaaa"})
    b.on_event({"ev": "leave", "identity": "u_aaaa"})                                          # told twice
    await _settle()
    assert sorted(engine.calls[1:]) == [("join", "u_staff", "Ms Devi", True), ("leave", "u_aaaa")]
    assert r.present() == 1
    await r.close()
    assert b.stopped


@pytest.mark.asyncio
async def test_a_first_message_that_overtakes_the_join_notice_still_counts():
    r, engine, _v, b = await _open()
    b.on_event({"ev": "data", "from": "u_bbbb", "text": json.dumps({"type": "hello"})})
    b.on_event({"ev": "join", "identity": "u_bbbb", "name": "", "metadata": ""})              # the late notice
    b.on_event({"ev": "data", "from": "u_zzzz", "text": json.dumps({"type": "hello"})})      # unknown seat: dropped
    b.on_event({"ev": "data", "from": "u_bbbb", "text": "not json"})
    b.on_event({"ev": "data", "from": "u_bbbb", "text": json.dumps(["a", "list"])})
    await _settle()
    assert engine.calls == [("join", "u_bbbb", "Bala K", False), ("msg", "u_bbbb", {"type": "hello"})]
    await r.close()


@pytest.mark.asyncio
async def test_the_timeline_goes_to_everyone_and_a_private_event_only_to_a_seat_that_is_here():
    FakeBridge.people = [{"identity": "u_aaaa"}]
    r, _e, _v, b = await _open()
    await r.broadcast({"type": "phase", "phase": "lobby", "seq": 1})
    await r.send("u_aaaa", {"type": "quiz_ack", "status": "ok"})
    await r.send("u_bbbb", {"type": "quiz_ack", "status": "ok"})                               # not in the room
    assert b.data() == [([], {"type": "phase", "phase": "lobby", "seq": 1}), (["u_aaaa"], {"type": "quiz_ack", "status": "ok"})]
    assert abs(r.now_ms() - time.time() * 1000) < 2000
    await r.close()


# ── the voice ────────────────────────────────────────────────────────────────

def _replies(b):
    """[(rid, via, [seconds of each sound command], ended)] in the order they were begun."""
    out, order = {}, []
    for f in b.ops("audio"):
        if f["id"] not in out:
            out[f["id"]] = [f["via"], [], False]
            order.append(f["id"])
        if f.get("pcm"):
            out[f["id"]][1].append(round(len(base64.b64decode(f["pcm"])) / BYTES_PER_SECOND, 2))
        if f.get("end"):
            out[f["id"]][2] = True
    return [(rid, *out[rid]) for rid in order]


@pytest.mark.asyncio
async def test_a_line_is_said_in_one_breath_and_each_piece_returns_as_its_words_end():
    r, _e, voice, b = await _open(face=True)
    await r.warm_up()
    assert r.face_on and b.ops("avatar_start")[0]["avatar_id"] == "av"
    eg = b.ops("avatar_start")[0]["egress"]
    assert eg["room"] == "cls_c1" and eg["attributes"]["lk.publish_on_behalf"] == "teacher"
    pieces = ["a:0.30", "b:0.20", "c:0.25"]
    t0 = time.monotonic()
    await r.prepare(pieces, lang="en")
    t_ready = time.monotonic() - t0
    marks = []
    for p in pieces:
        await r.speak(p, lang="en")
        marks.append(time.monotonic() - t0)
    assert voice.asked == pieces                                   # made once each, all asked for at the start
    assert _replies(b) == [("r1", "avatar", [0.3, 0.2, 0.25], True)]
    assert not b.ops("interrupt")
    # ready when the first words are heard: the avatar's start-up, not the length of anything
    assert 0.05 <= t_ready <= 0.25
    # each piece returns about when its own words end (0.30, 0.50, 0.75 after the start)
    for got, want in zip(marks, (0.30, 0.50, 0.75)):
        assert want - 0.03 <= got - t_ready <= want + 0.15, (marks, t_ready)
    await r.close()


@pytest.mark.asyncio
async def test_without_a_face_the_same_line_goes_out_as_the_teachers_own_voice():
    r, _e, _v, b = await _open()
    await r.warm_up()                                             # nothing to bring up
    assert not b.ops("avatar_start")
    await r.prepare(["a:0.10", "b:0.10"], lang="en")
    await r.speak("a:0.10", lang="en")
    await r.speak("b:0.10", lang="en")
    assert _replies(b) == [("r1", "voice", [0.1, 0.1], True)]
    await r.close()


@pytest.mark.asyncio
async def test_a_piece_spoken_without_being_made_ready_first_is_still_spoken():
    r, _e, _v, b = await _open()
    await r.speak("solo:0.10", lang="en")
    assert _replies(b) == [("r1", "voice", [0.1], True)]
    await r.close()


@pytest.mark.asyncio
async def test_a_coming_lines_voice_is_made_ahead_two_pieces_at_a_time_and_nothing_is_played():
    r, _e, voice, b = await _open()
    busy = {"now": 0, "most": 0}
    real = voice.pcm

    async def pcm(piece):
        busy["now"] += 1
        busy["most"] = max(busy["most"], busy["now"])
        try:
            return await real(piece)
        finally:
            busy["now"] -= 1
    voice.pcm = pcm
    coming = ["a:0.1@0.05", "b:0.1@0.05", "c:0.1@0.05", "d:0.1@0.05", "e:0.1@0.05"]
    r.make_ahead(coming[:2] + ["", "  "] + coming[2:], lang="en")    # returns at once; empty pieces are nothing to make
    await _settle(0.01)
    assert voice.asked == coming[:2]
    await _settle(0.3)
    assert voice.asked == coming and busy["most"] == 2 and not r._ahead
    assert not b.ops("audio") and not b.ops("interrupt")              # made, not said

    # the line being said never waits behind the ones after it
    r.make_ahead([f"x{i}:0.1@0.2" for i in range(4)], lang="en")
    t0 = time.monotonic()
    await r.prepare(["now:0.10"], lang="en")
    assert time.monotonic() - t0 < 0.15
    await r.speak("now:0.10", lang="en")
    assert _replies(b) == [("r1", "voice", [0.1], True)]

    # a room that is closing makes nothing more and leaves nothing running
    await r.close()
    asked = list(voice.asked)
    r.make_ahead(["late:0.1"], lang="en")
    await _settle(0.3)
    assert voice.asked == asked and not r._ahead and "x3:0.1@0.2" not in asked


@pytest.mark.asyncio
async def test_a_line_whose_voice_was_made_ahead_is_not_made_again_when_it_is_said(monkeypatch):
    import io
    import wave
    from app.services.tutor.group import voice as voice_mod

    monkeypatch.setattr(voice_mod.billing, "record_voice", lambda **kw: None)
    made = []

    async def engine(**kw):
        made.append(kw["text"])
        await asyncio.sleep(0.05)
        buf = io.BytesIO()
        with wave.open(buf, "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(voice_mod.SAMPLE_RATE)
            w.writeframes(b"\x01\x00" * int(0.1 * voice_mod.SAMPLE_RATE))
        return buf.getvalue(), "audio/wav", kw["provider"]

    async def who(identity):
        return SEATS.get(identity)
    voice = voice_mod.ClassVoice(class_id="c1", institute_id="inst", lang="en", provider="sarvam", voice=None,
                                 synth=engine, use_store=False)
    r = room_mod.LiveKitClassRoom(class_id="c1", room_name="cls_c1", server=SERVER, voice=voice, who=who,
                                  bridge_factory=lambda on_event, label: FakeBridge(on_event, label))
    r.attach(FakeEngine())
    await r.open()
    b = FakeBridge.made[-1]
    line = ["Plants make their own food.", "They need light for it."]
    r.make_ahead(line, lang="en")
    await _settle(0.02)                      # still being made when the line's turn comes
    assert len(made) == 2
    t0 = time.monotonic()
    await r.prepare(line, lang="en")
    for piece in line:
        await r.speak(piece, lang="en")
    assert len(made) == 2                    # the sound already on its way was waited for, not asked for again
    assert _replies(b) == [("r1", "voice", [0.1, 0.1], True)] and time.monotonic() - t0 < 0.5
    # and said again later (a recap), it comes from the class's own memory
    await r.prepare(line[:1], lang="en")
    await r.speak(line[0], lang="en")
    assert len(made) == 2 and voice.stats["memory"] >= 1
    await r.close()


@pytest.mark.asyncio
async def test_a_piece_whose_sound_is_late_does_not_hold_the_line_up_and_never_cuts_it_off():
    r, _e, _v, b = await _open(face=True)
    await r.warm_up()
    pieces = ["a:0.20", "b:0.20@0.9"]                             # the second takes far longer than the first lasts
    t0 = time.monotonic()
    await r.prepare(pieces, lang="en")
    assert time.monotonic() - t0 < 0.6                             # the first piece was not kept waiting for the second
    await r.speak(pieces[0], lang="en")
    t_first_done = time.monotonic()
    await r.speak(pieces[1], lang="en")
    reps = _replies(b)
    assert [(via, secs, ended) for _rid, via, secs, ended in reps] == [("avatar", [0.2], True), ("avatar", [0.2], True)]
    # the second reply was begun only after the first had been heard, and after the engine reached that piece
    first_sound_of_second = next(t for op, f, t in b.sent if op == "audio" and f["id"] == reps[1][0])
    assert first_sound_of_second >= t_first_done - 0.01
    assert not b.ops("interrupt")
    await r.close()


@pytest.mark.asyncio
async def test_a_piece_that_cannot_be_voiced_is_left_to_its_caption_and_the_rest_is_still_said():
    r, _e, _v, b = await _open()
    pieces = ["a:0.10", "b:none", "c:0.10"]
    await r.prepare(pieces, lang="en")
    await r.speak(pieces[0], lang="en")
    with pytest.raises(room_mod.VoiceDown):
        await r.speak(pieces[1], lang="en")
    assert len(_replies(b)) == 1                                   # nothing of "c" yet: the engine is still on "b"
    await r.speak(pieces[2], lang="en")
    assert [(secs, ended) for _rid, _via, secs, ended in _replies(b)] == [([0.1], True), ([0.1], True)]
    # a line that cannot be voiced at all
    await r.prepare(["x:none"], lang="en")
    with pytest.raises(room_mod.VoiceDown):
        await r.speak("x:none", lang="en")
    await r.close()


@pytest.mark.asyncio
async def test_a_hush_stops_the_voice_at_once_and_the_waiting_piece_returns():
    r, _e, _v, b = await _open()
    pieces = ["a:3.0", "b:3.0"]
    await r.prepare(pieces, lang="en")
    t0 = time.monotonic()
    speaking = asyncio.ensure_future(r.speak(pieces[0], lang="en"))
    await asyncio.sleep(0.1)
    await r.hush()
    await asyncio.wait_for(speaking, timeout=0.3)
    assert time.monotonic() - t0 < 0.5 and len(b.ops("interrupt")) == 1
    # the class is stopping, but if it did say another line, that line works: and at once, without waiting out
    # the six seconds of the line that was cut off
    t1 = time.monotonic()
    await r.speak("after:0.05", lang="en")
    assert _replies(b)[-1][1:] == ("voice", [0.05], True) and time.monotonic() - t1 < 0.5
    await r.close()


@pytest.mark.asyncio
async def test_if_the_room_never_says_a_line_started_the_class_still_moves_on():
    FakeBridge.silent_start = True
    r, _e, _v, b = await _open()
    t0 = time.monotonic()
    await r.prepare(["a:0.10"], lang="en")
    await r.speak("a:0.10", lang="en")
    assert 0.3 <= time.monotonic() - t0 <= 1.2
    await r.close()


# ── the face ─────────────────────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_a_face_that_does_not_come_up_leaves_a_voice_and_is_tried_again_later(monkeypatch):
    monkeypatch.setattr(room_mod, "FACE_START_TIMEOUT_SECONDS", 0.08)      # the class does not wait for it
    FakeBridge.face_fails = True
    r, _e, _v, b = await _open(face=True)
    t0 = time.monotonic()
    await r.warm_up()
    assert not r.face_on and time.monotonic() - t0 < 0.2
    FakeBridge.face_fails = False
    await r.speak("a:0.05", lang="en")
    assert _replies(b)[0][1] == "voice"
    await asyncio.sleep(0.4)                                       # the retry
    assert len(b.ops("avatar_start")) == 2 and r.face_on
    await r.speak("b:0.05", lang="en")
    assert _replies(b)[-1][1] == "avatar"
    await r.close()


@pytest.mark.asyncio
async def test_a_face_lost_mid_line_leaves_the_rest_of_the_line_to_captions_and_the_next_line_to_the_voice():
    r, _e, _v, b = await _open(face=True)
    await r.warm_up()
    pieces = ["a:0.20", "b:0.20", "c:0.20"]
    await r.prepare(pieces, lang="en")
    await r.speak(pieces[0], lang="en")
    b.on_event({"ev": "avatar_error", "message": "stream closed", "starting": False})
    with pytest.raises(room_mod.VoiceDown):
        await r.speak(pieces[1], lang="en")
    with pytest.raises(room_mod.VoiceDown):
        await r.speak(pieces[2], lang="en")
    assert not r.face_on
    await r.prepare(["d:0.05"], lang="en")
    await r.speak("d:0.05", lang="en")
    assert _replies(b)[-1][1] == "voice"
    await r.close()


# ── losing the teacher's seat ────────────────────────────────────────────────

@pytest.mark.asyncio
async def test_when_the_bridge_dies_the_lesson_is_held_the_seat_is_taken_again_and_everyone_gets_the_class_afresh():
    FakeBridge.people = [{"identity": "u_aaaa"}, {"identity": "u_bbbb"}]
    r, engine, _v, b1 = await _open(face=True)
    await r.warm_up()
    engine.calls.clear()
    FakeBridge.people = [{"identity": "u_bbbb"}, {"identity": "u_staff"}]      # while it was away: one left, one came
    b1.running = False
    b1.on_event({"ev": "exit", "code": -11})
    await asyncio.sleep(0.02)
    assert engine.holds == {"room"} and r.is_down
    await r.broadcast({"type": "say", "text": "lost"})                         # nothing to send it through: dropped
    await asyncio.sleep(0.25)
    b2 = FakeBridge.made[-1]
    assert b2 is not b1 and b1.stopped and b2.ops("connect") and not r.is_down
    assert engine.holds == set()
    assert ("leave", "u_aaaa") in engine.calls
    assert ("join", "u_bbbb", "Bala K", False) in engine.calls and ("join", "u_staff", "Ms Devi", True) in engine.calls
    assert engine.calls.index(("hold", "room", False)) > engine.calls.index(("join", "u_bbbb", "Bala K", False))
    assert b2.ops("avatar_start")                                              # the face is brought back too
    # a late word from the dead bridge changes nothing
    n = len(FakeBridge.made)
    b1.on_event({"ev": "exit", "code": 0})
    await asyncio.sleep(0.1)
    assert len(FakeBridge.made) == n
    await r.close()


@pytest.mark.asyncio
async def test_a_teacher_put_out_of_its_seat_sits_down_again_only_while_the_class_is_still_ours():
    asked, ours = [], [True]

    async def keep():
        asked.append(time.monotonic())
        return ours[0]
    r, engine, _v, b1 = await _open(keep=keep)
    b1.running = False
    b1.on_event({"ev": "disconnected", "reason": "DUPLICATE_IDENTITY"})
    await asyncio.sleep(0.25)
    b2 = FakeBridge.made[-1]
    assert len(asked) == 1 and b2 is not b1 and not r.is_down and engine.holds == set()    # still ours: back in the seat
    # another server has the class now (and has just sat down): this one stays out, lesson held
    ours[0] = False
    b2.running = False
    b2.on_event({"ev": "disconnected", "reason": "DUPLICATE_IDENTITY"})
    b2.on_event({"ev": "exit", "code": 0})
    await asyncio.sleep(0.25)
    assert len(asked) == 3 and FakeBridge.made[-1] is b2 and r.is_down and engine.holds == {"room"}
    await r.close()


@pytest.mark.asyncio
async def test_a_bridge_that_stops_answering_is_replaced():
    r, engine, _v, b1 = await _open()
    b1.pongs = False
    await asyncio.sleep(0.6)
    assert FakeBridge.made[-1] is not b1 and b1.stopped and not r.is_down
    await r.close()


@pytest.mark.asyncio
async def test_a_room_that_stays_unreachable_ends_the_class():
    lost = []

    async def on_lost():
        lost.append(time.monotonic())
    r, engine, _v, b1 = await _open(lost=on_lost)
    FakeBridge.refuse_connect = True
    b1.running = False
    b1.on_event({"ev": "disconnected", "reason": "server gone"})
    await asyncio.sleep(1.6)
    assert lost and engine.holds == {"room"}
    await r.close()


@pytest.mark.asyncio
async def test_a_room_that_cannot_be_reached_at_all_says_so():
    FakeBridge.refuse_connect = True
    with pytest.raises(RuntimeError, match="could not be reached"):
        await _open()


# ── nobody holds the class up: seats ─────────────────────────────────────────

def _msg(identity, body, **more):
    return {"ev": "data", "from": identity, "text": json.dumps(body), **more}


@pytest.mark.asyncio
async def test_a_slow_seat_lookup_keeps_only_that_person_waiting_and_what_they_sent_meanwhile_is_kept():
    slow, asked = asyncio.Event(), []

    async def who(identity):
        asked.append(identity)
        if identity == "u_bbbb":
            await slow.wait()                              # the database is slow to say who this is
        return SEATS.get(identity)
    FakeBridge.people = [{"identity": "u_aaaa"}]
    r, engine, _v, b = await _open(who=who)
    assert engine.calls == [("join", "u_aaaa", "Asha Rao", False)]
    b.on_event({"ev": "join", "identity": "u_bbbb", "name": "", "metadata": ""})
    first_at = r.now_ms() - 40
    b.on_event(_msg("u_bbbb", {"type": "hello"}, at=first_at))
    b.on_event(_msg("u_aaaa", {"type": "answer", "round_id": "q1", "choice": 2}))
    await _settle()
    # Asha's answer reached the conductor while Bala's seat was still being looked up
    assert engine.calls[1:] == [("msg", "u_aaaa", {"type": "answer", "round_id": "q1", "choice": 2})]
    assert r.present() == 1
    # he keeps sending; a few are kept, however many there are it is one lookup
    for i in range(12):
        b.on_event(_msg("u_bbbb", {"type": "answer", "round_id": "q1", "choice": i}))
    b.on_event(_msg("u_aaaa", {"type": "reaction", "kind": "clap"}))
    await _settle()
    assert asked == ["u_aaaa", "u_bbbb"] and engine.calls[-1] == ("msg", "u_aaaa", {"type": "reaction", "kind": "clap"})
    engine.calls.clear()
    engine.stamps.clear()
    slow.set()
    await _settle()
    # he is let in, and then what he sent is handed over in the order it came, each with the time it came
    assert engine.calls[0] == ("join", "u_bbbb", "Bala K", False)
    kept = [c[2] for c in engine.calls[1:]]
    assert kept == [{"type": "hello"}] + [{"type": "answer", "round_id": "q1", "choice": i} for i in range(7)]
    assert len(kept) == room_mod.HELD_PER_SEAT and engine.stamps[0] == first_at
    assert engine.stamps == sorted(engine.stamps) and not r._held and not r._coming and r.present() == 2
    # from now on his messages go straight through, with no lookup
    b.on_event(_msg("u_bbbb", {"type": "hand", "up": True}))
    await _settle()
    assert engine.calls[-1] == ("msg", "u_bbbb", {"type": "hand", "up": True}) and asked == ["u_aaaa", "u_bbbb"]
    await r.close()


@pytest.mark.asyncio
async def test_a_seat_lookup_that_hangs_is_given_up_and_asked_again_a_little_later(monkeypatch):
    monkeypatch.setattr(room_mod, "SEAT_LOOKUP_TIMEOUT_SECONDS", 0.1)
    hang, asked = [True], []

    async def who(identity):
        asked.append(identity)
        if hang[0]:
            await asyncio.sleep(30)
        return SEATS.get(identity)
    r, engine, _v, b = await _open(who=who)
    b.on_event(_msg("u_aaaa", {"type": "hello"}))
    await asyncio.sleep(0.2)                               # hung, and given up after 0.1 s
    assert asked == ["u_aaaa"] and engine.calls == [] and r.present() == 0 and not r._coming and not r._held
    b.on_event(_msg("u_aaaa", {"type": "hello"}))          # the device says hello again at once: too soon to ask again
    await _settle()
    assert asked == ["u_aaaa"]
    hang[0] = False
    await asyncio.sleep(0.2)
    b.on_event(_msg("u_aaaa", {"type": "hello"}))          # ... and again a moment later: asked, found, let in
    await _settle()
    assert asked == ["u_aaaa", "u_aaaa"]
    assert engine.calls == [("join", "u_aaaa", "Asha Rao", False), ("msg", "u_aaaa", {"type": "hello"})]
    await r.close()


@pytest.mark.asyncio
async def test_a_seat_this_class_never_gave_out_is_asked_about_once_not_for_every_message():
    asked = []

    async def who(identity):
        asked.append(identity)
        return SEATS.get(identity)
    r, engine, _v, b = await _open(who=who)
    for _ in range(3):
        for _i in range(20):
            b.on_event(_msg("u_zzzz", {"type": "hello"}))
            b.on_event(_msg("someone-else", {"type": "hello"}))       # not a class seat at all: never asked about
        await _settle()
    assert asked == ["u_zzzz"] and engine.calls == [] and not r._held and not r._coming and r.present() == 0
    await asyncio.sleep(1.0)                               # much later it may be asked about once more
    b.on_event(_msg("u_zzzz", {"type": "hello"}))
    await _settle()
    assert asked == ["u_zzzz", "u_zzzz"] and engine.calls == []
    await r.close()


@pytest.mark.asyncio
async def test_someone_who_leaves_while_their_seat_is_looked_up_is_not_counted_in():
    gates = {"u_aaaa": asyncio.Event(), "u_bbbb": asyncio.Event()}

    async def who(identity):
        await gates[identity].wait()
        return SEATS.get(identity)
    r, engine, _v, b = await _open(who=who)
    b.on_event({"ev": "join", "identity": "u_aaaa", "name": "", "metadata": ""})
    b.on_event(_msg("u_aaaa", {"type": "hello"}))
    b.on_event({"ev": "leave", "identity": "u_aaaa"})                 # gone before we knew who it was
    b.on_event({"ev": "join", "identity": "u_bbbb", "name": "", "metadata": ""})
    b.on_event({"ev": "people", "people": []})                         # the room's own list: nobody is here
    await _settle()
    gates["u_aaaa"].set()
    gates["u_bbbb"].set()
    await _settle()
    assert engine.calls == [] and r.present() == 0 and not r._held and not r._coming
    # coming back, they are let in at once (who they are is known now) and nothing of the earlier visit is replayed
    gates["u_aaaa"].clear()
    b.on_event({"ev": "join", "identity": "u_aaaa", "name": "", "metadata": ""})
    await _settle()
    assert engine.calls == [("join", "u_aaaa", "Asha Rao", False)]
    await r.close()


@pytest.mark.asyncio
async def test_someone_who_drops_and_is_back_before_their_seat_was_found_keeps_what_they_sent():
    gate = asyncio.Event()

    async def who(identity):
        await gate.wait()
        return SEATS.get(identity)
    r, engine, _v, b = await _open(who=who)
    b.on_event({"ev": "join", "identity": "u_aaaa", "name": "", "metadata": ""})
    b.on_event(_msg("u_aaaa", {"type": "answer", "round_id": "q1", "choice": 3}))
    b.on_event({"ev": "leave", "identity": "u_aaaa"})                 # a blip on their network
    b.on_event({"ev": "join", "identity": "u_aaaa", "name": "", "metadata": ""})
    await _settle()
    gate.set()
    await _settle()
    assert engine.calls == [("join", "u_aaaa", "Asha Rao", False),
                            ("msg", "u_aaaa", {"type": "answer", "round_id": "q1", "choice": 3})]
    await r.close()


@pytest.mark.asyncio
async def test_someone_who_comes_back_is_who_they_are_now_or_who_they_were_when_it_cannot_be_asked():
    seats, away = dict(SEATS), [False]

    async def who(identity):
        if away[0]:
            raise RuntimeError("the database is away")
        return seats.get(identity)
    r, engine, _v, b = await _open(who=who)

    async def come_and_go(*what):
        for ev in what:
            b.on_event({"ev": ev, "identity": "u_aaaa", "name": "", "metadata": ""})
        await _settle()
    await come_and_go("join")
    # They came as a learner, and come back to run the class: told so by the room at once, not only by the next server.
    seats["u_aaaa"] = room_mod.Seat("Asha Rao", staff=True)
    await come_and_go("leave", "join")
    assert engine.calls == [("join", "u_aaaa", "Asha Rao", False), ("leave", "u_aaaa"), ("join", "u_aaaa", "Asha Rao", True)]
    away[0] = True
    await come_and_go("leave", "join")
    assert engine.calls[3:] == [("leave", "u_aaaa"), ("join", "u_aaaa", "Asha Rao", True)] and r.present() == 1
    b.on_event(_msg("u_aaaa", {"type": "hello"}))
    await _settle()
    assert engine.calls[-1] == ("msg", "u_aaaa", {"type": "hello"})
    await r.close()


@pytest.mark.asyncio
async def test_a_whole_batch_walking_in_at_the_bell_is_looked_up_a_few_at_a_time_and_everyone_gets_in():
    busy = {"now": 0, "most": 0}

    async def who(identity):
        busy["now"] += 1
        busy["most"] = max(busy["most"], busy["now"])
        await asyncio.sleep(0.01)
        busy["now"] -= 1
        return room_mod.Seat("Learner " + identity[-3:])
    r, engine, _v, b = await _open(who=who)
    ids = [f"u_{i:016x}" for i in range(150)]
    for identity in ids:
        b.on_event({"ev": "join", "identity": identity, "name": "", "metadata": ""})
    b.on_event(_msg(ids[-1], {"type": "hello"}))
    await asyncio.sleep(0.8)
    assert busy["most"] == room_mod.SEAT_LOOKUPS_AT_ONCE
    assert r.present() == 150 and sorted(c[1] for c in engine.calls if c[0] == "join") == sorted(ids)
    assert engine.calls[-1] == ("msg", ids[-1], {"type": "hello"}) and not r._lookups and not r._coming
    await r.close()


# ── nobody holds the class up: messages ──────────────────────────────────────

@pytest.mark.asyncio
async def test_a_message_carries_the_time_it_reached_the_teachers_seat():
    FakeBridge.people = [{"identity": "u_aaaa"}]
    r, engine, _v, b = await _open()
    at = r.now_ms() - 400                                   # it waited 0.4 s in the pipe on its way to us
    b.on_event(_msg("u_aaaa", {"type": "answer", "choice": 1}, at=at))
    await _settle()
    assert engine.stamps == [at]
    # a time that cannot be right is replaced by now
    for silly in (r.now_ms() + 5_000, r.now_ms() - 120_000, "soon", True, None, 3.5):
        engine.stamps.clear()
        before = r.now_ms()
        b.on_event(_msg("u_aaaa", {"type": "answer", "choice": 1}, at=silly))
        await _settle()
        assert len(engine.stamps) == 1 and before <= engine.stamps[0] <= before + 60, silly
    engine.stamps.clear()
    before = r.now_ms()
    b.on_event(_msg("u_aaaa", {"type": "answer", "choice": 1}))        # an older bridge that sends no time
    await _settle()
    assert before <= engine.stamps[0] <= before + 60
    await r.close()


@pytest.mark.asyncio
async def test_a_flood_of_messages_is_cut_off_while_people_still_come_and_go(monkeypatch):
    monkeypatch.setattr(room_mod, "EVENTS_MAX_WAITING", 50)
    FakeBridge.people = [{"identity": "u_aaaa"}]
    r, engine, _v, b = await _open()
    engine.calls.clear()
    for i in range(80):                                     # faster than the class can take them
        b.on_event(_msg("u_aaaa", {"type": "reaction", "n": i}))
    b.on_event({"ev": "join", "identity": "u_bbbb", "name": "", "metadata": ""})     # the room's own news is never dropped
    b.on_event({"ev": "leave", "identity": "u_aaaa"})
    await _settle()
    assert [c[2]["n"] for c in engine.calls if c[0] == "msg"] == list(range(50)) and r._flooded == 30
    assert ("join", "u_bbbb", "Bala K", False) in engine.calls and ("leave", "u_aaaa") in engine.calls
    # once the queue has emptied, messages are taken again
    b.on_event(_msg("u_bbbb", {"type": "hello"}))
    await _settle()
    assert engine.calls[-1] == ("msg", "u_bbbb", {"type": "hello"}) and r._flooded == 30
    await r.close()


@pytest.mark.asyncio
async def test_trouble_in_the_room_gets_a_line_in_the_log_now_and_then_not_one_per_message(monkeypatch, caplog):
    monkeypatch.setattr(room_mod, "EVENTS_MAX_WAITING", 5)
    monkeypatch.setattr(room_mod, "TROUBLE_LOG_EVERY_SECONDS", 0.4)
    caplog.set_level("WARNING", logger=room_mod.logger.name)

    def lines():
        return [rec.getMessage() for rec in caplog.records if "under strain" in rec.getMessage()]
    FakeBridge.people = [{"identity": "u_aaaa"}]
    r, engine, _v, b = await _open()
    await asyncio.sleep(0.15)
    assert lines() == []                                    # a quiet room says nothing
    b.pong_extra = {"dropped": 7, "sends": 12, "send_ms_max": 2100}   # what the bridge reports with its pong
    await asyncio.sleep(0.15)
    b.pong_extra = {"dropped": 7, "sends": 3, "send_ms_max": 40}
    assert len(lines()) == 1 and "7 dropped at the door for coming too fast (+7)" in lines()[0]
    assert "slowest send 2100 ms" in lines()[0]
    for i in range(40):
        b.on_event(_msg("u_aaaa", {"type": "reaction", "n": i}))
    await asyncio.sleep(0.1)
    assert len(lines()) == 1                                # not again so soon
    await asyncio.sleep(0.45)
    assert len(lines()) == 2 and "35 learner messages dropped in the queue (+35)" in lines()[1]
    assert "(+0), 0 refused" in lines()[1]                  # the bridge's count had not moved
    await asyncio.sleep(0.5)
    assert len(lines()) == 2                                # nothing new: nothing more
    await r.close()


# ── the face is put down for an empty room ───────────────────────────────────

@pytest.mark.asyncio
async def test_an_empty_room_puts_the_face_down_and_it_comes_back_when_someone_returns():
    r, _e, _v, b = await _open(face=True)
    await r.rest()                                          # before the bell there is no face to put down
    assert not b.ops("avatar_stop")
    await r.warm_up()
    assert r.face_on and b.face == "up"
    await asyncio.sleep(0.1)
    t0 = time.monotonic()
    await r.rest()
    assert not r.face_on and b.face == "none" and len(b.ops("avatar_stop")) == 1
    assert time.monotonic() - t0 < 0.2                      # it waited for the avatar to go, and no longer
    on_for = r.face_seconds
    assert 0.08 <= on_for <= 0.4
    await r.rest()                                          # asked twice: nothing more to do
    assert len(b.ops("avatar_stop")) == 1
    await asyncio.sleep(0.5)                                # longer than the wait before a failed face is retried
    assert len(b.ops("avatar_start")) == 1 and not r.face_on and r.face_seconds == on_for
    await r.speak("a:0.05", lang="en")                      # a line said meanwhile uses the plain voice
    assert _replies(b)[-1][1] == "voice"
    await r.warm_up()                                       # someone is back
    assert r.face_on and len(b.ops("avatar_start")) == 2
    await r.speak("b:0.05", lang="en")
    assert _replies(b)[-1][1] == "avatar"
    await asyncio.sleep(0.1)
    await r.close()
    assert r.face_seconds > on_for + 0.08


@pytest.mark.asyncio
async def test_a_face_that_does_not_say_it_has_gone_does_not_keep_the_class_waiting():
    r, _e, _v, b = await _open(face=True)
    await r.warm_up()
    b.says_closed = False
    t0 = time.monotonic()
    await r.rest()
    assert 0.25 <= time.monotonic() - t0 <= 0.7 and not r.face_on
    await r.close()


@pytest.mark.asyncio
async def test_a_face_still_coming_up_when_the_room_empties_is_put_down_as_it_arrives(monkeypatch):
    monkeypatch.setattr(room_mod, "FACE_START_TIMEOUT_SECONDS", 0.05)
    r, _e, _v, b = await _open(face=True)
    b.face_start_takes = 0.2
    await r.warm_up()                                       # the class did not wait for it; it is still on its way
    assert not r.face_on and b.face == "starting"
    t0 = time.monotonic()
    await r.rest()                                          # the bridge cannot stop what is not up yet
    assert b.face == "starting" and time.monotonic() - t0 < 0.05
    await asyncio.sleep(0.35)
    assert b.face == "none" and not r.face_on and len(b.ops("avatar_stop")) == 2 and r.face_seconds == 0.0
    assert len(b.ops("avatar_start")) == 1                  # and nothing tried to bring it back
    await r.close()


# ── a voice that does not come ───────────────────────────────────────────────

READING_PAUSE = 0.03          # what the conductor leaves after a caption that had no voice (seconds, scaled down)


async def _say(r, pieces):
    """As the conductor says a line. -> (seconds spent waiting for sound that
    did not come, the pieces that were spoken)."""
    t0, spoken = time.monotonic(), []
    await r.prepare(pieces, lang="en")
    waited = time.monotonic() - t0
    for p in pieces:
        t1 = time.monotonic()
        try:
            await r.speak(p, lang="en")
            spoken.append(p)
        except room_mod.VoiceDown:
            waited += time.monotonic() - t1
            await asyncio.sleep(READING_PAUSE)
    return (waited if not spoken else 0.0), spoken


@pytest.mark.asyncio
async def test_a_voice_that_does_not_come_leaves_the_caption_and_does_not_keep_the_class_waiting(monkeypatch):
    monkeypatch.setattr(room_mod, "FIRST_SOUND_WAIT_SECONDS", 0.15)
    r, _e, voice, b = await _open()
    line = ["a:0.10@9", "b:0.10"]                           # the sound of the first piece hangs
    t0 = time.monotonic()
    await r.prepare(line, lang="en")
    assert 0.12 <= time.monotonic() - t0 <= 0.4             # the caption goes up after a short wait, not after 45 s
    t1 = time.monotonic()
    with pytest.raises(room_mod.VoiceDown):
        await r.speak(line[0], lang="en")
    assert time.monotonic() - t1 < 0.05                     # ... and the piece is not waited for a second time
    await r.speak(line[1], lang="en")                       # the rest of the line is still said
    assert _replies(b) == [("r1", "voice", [0.1], True)]
    await r.close()
    await _settle()
    assert voice.dropped == ["a:0.10@9"]                    # a room that closes leaves no sound on order


@pytest.mark.asyncio
async def test_a_sound_that_comes_after_its_piece_was_given_up_is_kept_but_never_played_late(monkeypatch):
    monkeypatch.setattr(room_mod, "PIECE_WAIT_SECONDS", 0.15)
    r, _e, voice, b = await _open(face=True)
    await r.warm_up()
    pieces = ["a:0.20", "b:0.20@1.0", "c:0.20"]
    await r.prepare(pieces, lang="en")
    await r.speak(pieces[0], lang="en")
    t0 = time.monotonic()
    with pytest.raises(room_mod.VoiceDown):
        await r.speak(pieces[1], lang="en")
    assert 0.1 <= time.monotonic() - t0 <= 0.35             # given up a moment after the class reached it
    await r.speak(pieces[2], lang="en")
    await asyncio.sleep(0.6)                                # by now the late sound has arrived
    assert pieces[1] in voice.made and voice.dropped == []  # it was let finish (the voice keeps it for the next time)
    assert [(via, secs, ended) for _rid, via, secs, ended in _replies(b)] == [("avatar", [0.2], True), ("avatar", [0.2], True)]
    assert not b.ops("interrupt")
    await r.close()


@pytest.mark.asyncio
async def test_a_sound_nobody_waits_for_is_not_left_on_order_for_ever(monkeypatch):
    monkeypatch.setattr(room_mod, "FIRST_SOUND_WAIT_SECONDS", 0.1)
    monkeypatch.setattr(room_mod, "PIECE_TIMEOUT_SECONDS", 0.3)
    r, _e, voice, b = await _open()
    assert await _say(r, ["a:0.1@9"]) == (pytest.approx(0.1, abs=0.08), [])
    await _settle(0.01)
    assert voice.dropped == [] and len(r._late) == 1
    await asyncio.sleep(0.45)
    assert voice.dropped == ["a:0.1@9"] and not r._late
    await r.close()


@pytest.mark.asyncio
async def test_after_two_pieces_in_a_row_without_a_voice_the_class_goes_on_in_captions_and_tries_again_later(monkeypatch):
    monkeypatch.setattr(room_mod, "FIRST_SOUND_WAIT_SECONDS", 0.1)
    monkeypatch.setattr(room_mod, "PIECE_WAIT_SECONDS", 0.1)
    monkeypatch.setattr(room_mod, "CAPTIONS_ONLY_SECONDS", 0.6)
    r, _e, voice, b = await _open()
    # the voice hangs: the first line waits a moment for each of its two pieces
    waited, spoken = await _say(r, ["a1:0.1@9", "a2:0.1@9"])
    assert spoken == [] and 0.15 <= waited <= 0.5
    # from here the class goes on in captions: nothing is asked of the voice and nothing is waited for
    asked = len(voice.asked)
    for n in range(3):
        waited, spoken = await _say(r, [f"b{n}:0.1@9", f"c{n}:0.1"])
        assert spoken == [] and waited < 0.03
    r.make_ahead(["d:0.1"], lang="en")
    await _settle()
    assert len(voice.asked) == asked and not b.ops("audio")
    # a minute later (0.6 s here) one line tries the voice; it is still away: that one piece is enough to
    # go back to captions, at once
    await asyncio.sleep(0.6)
    waited, spoken = await _say(r, ["e:0.1@9"])
    assert spoken == [] and 0.08 <= waited <= 0.3 and len(voice.asked) == asked + 1
    waited, spoken = await _say(r, ["g:0.1"])
    assert spoken == [] and waited < 0.03 and len(voice.asked) == asked + 1
    # the next time it is tried the voice is back
    await asyncio.sleep(0.6)
    assert (await _say(r, ["h:0.1", "i:0.1"]))[1] == ["h:0.1", "i:0.1"]
    # ... and one slow piece after that is one slow piece, not the voice gone again
    assert (await _say(r, ["j:0.1@9"]))[1] == []
    assert (await _say(r, ["k:0.1"]))[1] == ["k:0.1"]
    await r.close()


@pytest.mark.asyncio
async def test_a_piece_that_is_said_starts_the_count_again(monkeypatch):
    monkeypatch.setattr(room_mod, "FIRST_SOUND_WAIT_SECONDS", 0.1)
    monkeypatch.setattr(room_mod, "PIECE_WAIT_SECONDS", 0.1)
    r, _e, voice, b = await _open()
    assert (await _say(r, ["x:0.1@9"]))[1] == []            # one piece without a voice
    line = ["a:0.10", "b:0.10@9", "c:0.10", "d:0.10@9"]
    spoken = []
    await r.prepare(line, lang="en")
    for p in line:
        try:
            await r.speak(p, lang="en")
            spoken.append(p)
        except room_mod.VoiceDown:
            pass
    # "x", "b" and "d" had no voice, but never two in a row: "a" and "c" were said in between
    assert spoken == ["a:0.10", "c:0.10"] and not r._captions_only()
    await r.close()


@pytest.mark.asyncio
async def test_when_the_voice_goes_away_in_the_middle_of_a_line_the_rest_is_left_to_its_captions(monkeypatch):
    monkeypatch.setattr(room_mod, "FIRST_SOUND_WAIT_SECONDS", 0.1)
    monkeypatch.setattr(room_mod, "PIECE_WAIT_SECONDS", 0.1)
    r, _e, voice, b = await _open()
    line = ["a:0.10", "b:0.10@9", "c:0.10@9", "d:0.10"]     # the sound of "d" is ready the whole time
    await r.prepare(line, lang="en")
    await r.speak(line[0], lang="en")
    for p in line[1:3]:
        with pytest.raises(room_mod.VoiceDown):
            await r.speak(p, lang="en")
        await asyncio.sleep(READING_PAUSE)                  # the caption is left up to be read
    assert r._captions_only()                               # two in a row: captions from here
    t0 = time.monotonic()
    with pytest.raises(room_mod.VoiceDown):
        await r.speak(line[3], lang="en")
    assert time.monotonic() - t0 < 0.03                     # shown at once, not waited for
    await asyncio.sleep(0.3)
    # ... and its sound does not trail in behind its caption
    assert _replies(b) == [("r1", "voice", [0.1], True)] and not b.ops("interrupt")
    await r.close()
