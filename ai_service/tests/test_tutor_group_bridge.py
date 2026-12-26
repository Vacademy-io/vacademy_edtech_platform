"""Group AI class: the teacher's seat itself (`classroom_bridge/bridge.py`) and
the pipe the service talks to it through (`group/bridge_proc.py`).

The room and avatar kits are not needed here: what is tested is the bridge's
own rules (who may send how much, what a pong reports) and what happens when
the pipe backs up. The pipe tests start a small stand-in child process."""
import asyncio
import importlib.util
import json
import sys
import textwrap
import time
from pathlib import Path
from types import SimpleNamespace

import pytest

from app.services.tutor.group import bridge_proc

BRIDGE_PATH = Path(__file__).resolve().parents[1] / "classroom_bridge" / "bridge.py"


def _load_bridge():
    spec = importlib.util.spec_from_file_location("classroom_bridge_under_test", BRIDGE_PATH)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


bridge_mod = _load_bridge()


class FakeOut:
    def __init__(self):
        self.events = []

    def emit(self, ev, **fields):
        self.events.append({"ev": ev, **fields})

    def of(self, kind):
        return [e for e in self.events if e["ev"] == kind]


def _packet(identity, body, *, topic="class", raw=None):
    data = raw if raw is not None else json.dumps(body).encode("utf-8")
    who = None if identity is None else SimpleNamespace(identity=identity)
    return SimpleNamespace(participant=who, topic=topic, data=data)


def _bridge():
    out = FakeOut()
    return bridge_mod.Bridge(out), out


# ── what a learner's device may send ─────────────────────────────────────────

def test_the_bridge_file_is_the_one_the_service_starts():
    assert bridge_proc.bridge_script() == BRIDGE_PATH


def test_a_learners_message_is_passed_on_with_who_sent_it_and_when_it_arrived():
    b, out = _bridge()
    before = int(time.time() * 1000)
    b._on_data(_packet("u_aaaa", {"type": "answer", "choice": 2}))
    (ev,) = out.of("data")
    assert ev["from"] == "u_aaaa" and json.loads(ev["text"]) == {"type": "answer", "choice": 2}
    assert isinstance(ev["at"], int) and before <= ev["at"] <= before + 2000
    # nothing from the avatar, from a sender the room has not announced, on another topic, too long, or unreadable
    b._on_data(_packet(b.avatar_identity, {"type": "hello"}))
    b._on_data(_packet(None, {"type": "hello"}))
    b._on_data(_packet("u_aaaa", {"type": "hello"}, topic="chat"))
    b._on_data(_packet("u_aaaa", None, raw=b"x" * (bridge_mod.INBOUND_MAX_BYTES + 1)))
    b._on_data(_packet("u_aaaa", None, raw=b"\xff\xfe\xfd"))
    assert len(out.of("data")) == 1
    b._on_data(_packet("u_aaaa", None, raw=b"y" * bridge_mod.INBOUND_MAX_BYTES))      # exactly at the limit: passed
    assert len(out.of("data")) == 2


def test_one_seat_sending_too_fast_is_cut_off_at_the_door_and_nobody_else_is(monkeypatch):
    clock = [1000.0]
    monkeypatch.setattr(bridge_mod.time, "monotonic", lambda: clock[0])
    b, out = _bridge()
    most = bridge_mod.INBOUND_MAX_PER_WINDOW
    for i in range(most + 25):                                   # a flood from one device
        b._on_data(_packet("u_flood", {"n": i}))
    b._on_data(_packet("u_calm", {"type": "answer"}))
    got = out.of("data")
    assert [json.loads(e["text"])["n"] for e in got if e["from"] == "u_flood"] == list(range(most))
    assert [e["from"] for e in got].count("u_calm") == 1 and b._inbound_dropped == 25
    # still inside the same few seconds: still cut off
    clock[0] += bridge_mod.INBOUND_WINDOW_SECONDS - 0.1
    b._on_data(_packet("u_flood", {"n": "late"}))
    assert b._inbound_dropped == 26
    # a new window: let through again
    clock[0] += 0.2
    b._on_data(_packet("u_flood", {"n": "next"}))
    assert json.loads(out.of("data")[-1]["text"]) == {"n": "next"} and b._inbound_dropped == 26
    # leaving the room forgets the count (the seat list does not grow for ever)
    b._on_leave(SimpleNamespace(identity="u_flood"))
    b._on_leave(SimpleNamespace(identity="u_calm"))
    assert b._inbound == {} and out.of("leave") == [{"ev": "leave", "identity": "u_flood"},
                                                    {"ev": "leave", "identity": "u_calm"}]


@pytest.mark.asyncio
async def test_a_pong_says_how_the_seat_is_doing():
    b, out = _bridge()
    sent = []

    class Local:
        async def publish_data(self, payload, *, reliable, destination_identities, topic):
            sent.append(("small", topic, list(destination_identities), len(payload)))
            await asyncio.sleep(0.03)

        async def send_text(self, text, *, destination_identities, topic, compress):
            sent.append(("big", topic, destination_identities, len(text)))

    b.room = SimpleNamespace(local_participant=Local())
    assert await b.handle({"op": "ping", "n": 1})
    assert out.of("pong")[-1] == {"ev": "pong", "n": 1, "dropped": 0, "sends": 0, "send_ms_max": 0}
    small = json.dumps({"type": "say", "text": "hello"})
    await b.handle({"op": "data", "text": small, "to": []})
    await b.handle({"op": "data", "text": "x" * (bridge_mod.DATA_MAX_BYTES + 1), "to": ["u_aaaa"]})
    await b.handle({"op": "data", "text": "", "to": []})                       # nothing to send
    for _ in range(bridge_mod.INBOUND_MAX_PER_WINDOW + 3):
        b._on_data(_packet("u_flood", {"n": 1}))
    await b.handle({"op": "ping", "n": 2})
    pong = out.of("pong")[-1]
    assert pong["dropped"] == 3 and pong["sends"] == 2 and 25 <= pong["send_ms_max"] <= 400
    assert sent == [("small", "class", [], len(small)), ("big", "class.big", ["u_aaaa"], bridge_mod.DATA_MAX_BYTES + 1)]
    # the slowest send is counted from ping to ping; what was dropped is counted in all
    await b.handle({"op": "ping", "n": 3})
    assert out.of("pong")[-1] == {"ev": "pong", "n": 3, "dropped": 3, "sends": 0, "send_ms_max": 0}
    assert not out.of("error")


@pytest.mark.asyncio
async def test_stopping_a_face_that_is_not_up_says_nothing_and_one_that_is_up_says_it_has_gone():
    b, out = _bridge()
    await b.avatar_stop()
    assert out.events == []
    closed = []

    class Session:
        async def close(self):
            closed.append(True)

    b.avatar = Session()
    b._pending.append("r7")                                       # a line it was still to say
    await b.avatar_stop()
    assert closed == [True] and b.avatar is None
    assert out.events == [{"ev": "played", "id": "r7", "ok": False, "message": "avatar stopped"},
                          {"ev": "avatar_closed"}]


# ── the pipe to the bridge ───────────────────────────────────────────────────

ECHO_CHILD = textwrap.dedent("""
    import json, sys
    for line in sys.stdin:
        cmd = json.loads(line)
        if cmd["op"] == "close":
            print(json.dumps({"ev": "closed"}), flush=True)
            sys.exit(0)
        if cmd["op"] == "ping":
            print(json.dumps({"ev": "pong", "n": cmd.get("n")}), flush=True)
        elif cmd["op"] == "data":
            print(json.dumps({"ev": "got", "text": cmd["text"], "to": cmd["to"]}), flush=True)
        elif cmd["op"] == "junk":
            print("this is not an event", flush=True)
            print(json.dumps(["nor", "is", "this"]), flush=True)
        elif cmd["op"] == "die":
            sys.exit(7)
""")

DEAF_CHILD = textwrap.dedent("""
    import time
    time.sleep(600)            # never reads what it is sent
""")


def _child(tmp_path, source):
    path = tmp_path / "child.py"
    path.write_text(source)
    return str(path)


@pytest.mark.asyncio
async def test_commands_go_down_the_pipe_and_events_come_back_in_order(tmp_path):
    events = []
    proc = bridge_proc.BridgeProcess(events.append, label="t", python=sys.executable, script=_child(tmp_path, ECHO_CHILD))
    assert not proc.running and proc.send("ping", n=0) is False               # not started: nothing is queued
    await proc.start()
    assert proc.running
    assert proc.send("ping", n=1) and proc.send("data", text="héllo", to=["u_aaaa"]) and proc.send("junk")
    assert proc.send("ping", n=2)
    for _ in range(100):
        if len(events) >= 3:
            break
        await asyncio.sleep(0.02)
    assert events == [{"ev": "pong", "n": 1}, {"ev": "got", "text": "héllo", "to": ["u_aaaa"]}, {"ev": "pong", "n": 2}]
    await proc.stop()
    assert not proc.running and events[-2:] == [{"ev": "closed"}, {"ev": "exit", "code": 0}]
    assert proc.send("ping", n=3) is False and proc._waiting_bytes == 0


@pytest.mark.asyncio
async def test_a_bridge_that_dies_is_reported_with_its_exit_code(tmp_path):
    events = []
    proc = bridge_proc.BridgeProcess(events.append, label="t", python=sys.executable, script=_child(tmp_path, ECHO_CHILD))
    await proc.start()
    proc.send("die")
    for _ in range(100):
        if events:
            break
        await asyncio.sleep(0.02)
    assert events == [{"ev": "exit", "code": 7}] and not proc.running
    await proc.stop()


@pytest.mark.asyncio
async def test_a_bridge_that_stops_reading_cannot_make_the_service_hold_messages_without_end(tmp_path, monkeypatch):
    monkeypatch.setattr(bridge_proc, "OUT_MAX_BYTES", 256 * 1024)
    proc = bridge_proc.BridgeProcess(lambda ev: None, label="t", python=sys.executable, script=_child(tmp_path, DEAF_CHILD))
    await proc.start()
    body = "x" * 2000
    accepted = 0
    for i in range(2000):                                          # 4 MB for a child that reads nothing
        if proc.send("data", text=body, to=[]):
            accepted += 1
        if i % 50 == 0:
            await asyncio.sleep(0)                                 # let the writer run, as it does in a class
    await asyncio.sleep(0.05)
    assert proc.refused == 2000 - accepted and proc.refused > 1500
    assert proc._waiting_bytes <= 256 * 1024 + 2100               # what waits is bounded: the limit plus one message
    # what keeps the seat and the teacher's voice is never refused
    assert proc.send("ping", n=1) and proc.send("audio", id="r1", via="voice", pcm="AAAA") and proc.send("interrupt")
    assert proc.send("data", text=body, to=[]) is False
    t0 = time.monotonic()
    await proc.stop(timeout=0.3)                                   # it does not answer "close" either: it is ended
    assert not proc.running and time.monotonic() - t0 < 5
