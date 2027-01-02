"""The list of failed calls can never break the health page, the reader in admin_core, or a call."""
import asyncio
import itertools
import json
import sys
import time

import aiohttp
import httpx
import pytest
from aiohttp import web

from app import vendor_failures as vf

URL = "https://api.sarvam.ai/v1/chat/completions"
HEALTH = "/voice-bot-service/health"


@pytest.fixture(autouse=True)
def fresh():
    vf._kept.clear()
    vf._http_events.clear()
    vf._last_http.clear()
    vf.install()
    yield
    vf._kept.clear()
    vf._http_events.clear()
    vf._last_http.clear()


@pytest.fixture(scope="module")
def client():
    from fastapi.testclient import TestClient

    from app import main
    return TestClient(main.app, raise_server_exceptions=False)


class Rude:
    """An object nothing can be learnt from."""
    def __str__(self):
        raise RuntimeError("no")
    __repr__ = __bool__ = __len__ = __iter__ = __eq__ = __str__
    __hash__ = None


def _readable_by_java(entries):
    """What the reader (Jackson, then a jsonb column) needs: no NUL, no number beyond 15 digits, and
    the shape it was written for."""
    text = json.dumps(entries, ensure_ascii=False, allow_nan=False)
    text.encode("utf-8")
    assert "\0" not in text and "\\u0000" not in text

    def walk(value):
        if isinstance(value, dict):
            assert all(isinstance(k, str) for k in value)
            [walk(v) for v in value.values()]
        elif isinstance(value, list):
            [walk(v) for v in value]
        elif isinstance(value, (int, float)) and not isinstance(value, bool):
            assert abs(value) < 10 ** 15
    walk(entries)
    for e in entries:
        assert list(e) == ["id", "at", "vendor", "operation", "httpStatus", "reason", "request", "response"]
        assert isinstance(e["id"], str) and time.strptime(e["at"], "%Y-%m-%dT%H:%M:%SZ")
        assert isinstance(e["vendor"], str) and e["vendor"] and len(e["vendor"]) <= 255
        assert isinstance(e["operation"], str) and e["operation"] and len(e["operation"]) <= 64
        assert e["httpStatus"] is None or (type(e["httpStatus"]) is int and 100 <= e["httpStatus"] <= 599)
        assert e["reason"] is None or (isinstance(e["reason"], str) and 0 < len(e["reason"]) <= 300)
        for part in ("request", "response"):
            assert e[part] is None or type(e[part]) is dict
        assert len(json.dumps(e, ensure_ascii=False).encode()) <= vf.MAX_ENTRY_BYTES


ODD_JSON = {
    "NaN": '{"message": "no credits", "limit": NaN}',
    "Infinity": '{"message": "no credits", "limit": Infinity}',
    "-Infinity": '{"message": "no credits", "limit": [-Infinity]}',
    "1e999": '{"message": "no credits", "limit": 1e999}',
    "1e300": '{"message": "no credits", "limit": 1e300}',
    "high surrogate": '{"message": "no credits \\ud83d"}',
    "low surrogate": '{"message": "no credits \\udc4d"}',
    "surrogate in a key": '{"message": "no credits", "a\\ud83d": 1, "\\ud83d": 2}',
    "NUL": '{"message": "no credits\\u0000", "a\\u0000b": "\\u0000"}',
    "2,000 digits": '{"message": "no credits", "limit": ' + "9" * 2000 + "}",
    "-2,000 digits": '{"message": "no credits", "limit": -' + "9" * 2000 + "}",
    "20 digits": '{"message": "no credits", "created": ' + "1" * 20 + "}",
}


@pytest.mark.parametrize("odd", list(ODD_JSON))
def test_an_odd_answer_or_request_leaves_the_page_and_the_reader_working(client, odd):
    vf._record_url("POST", URL, 500, None, None, ODD_JSON[odd].encode())
    vf._record_url("POST", URL, 500, None, ODD_JSON[odd].replace("limit", "temperature").replace("a\\u", "model\\u"))
    vf._record_url("POST", URL, None, ValueError(ODD_JSON[odd]))
    vf.record("api.sarvam.ai", "TTS", reason="no credits " + json.loads(ODD_JSON[odd], parse_int=str)["message"])
    answer = client.get(HEALTH)
    assert answer.status_code == 200
    entries = answer.json()["vendorFailures"]
    assert len(entries) == 4
    assert entries[0]["reason"].startswith("no credits") and "no credits" in entries[3]["reason"]
    _readable_by_java(entries)


@pytest.mark.parametrize("body", ["[" * 200_000, "[" * 90_000 + "]" * 90_000, '{"a":' * 30_000, "[" * 200_000 + "]" * 200_000])
def test_a_deeply_nested_body_keeps_its_entry(client, body):
    vf._record_url("POST", URL, 500, None, body, body)
    entry, = client.get(HEALTH).json()["vendorFailures"]
    assert entry["httpStatus"] == 500 and entry["response"]["body"]["chars"] == len(body)
    assert entry["request"]["body"] == {"text_chars": len(body)}


LOOP: dict = {"error": "no"}
LOOP["error"] = LOOP
DEEP: list = []
for _ in range(5000):
    DEEP = [DEEP]
ODD_ARGUMENTS = [
    None, 7, -7, 7.5, float("nan"), float("inf"), 10 ** 5000, True, b"\xff\x00", "", " ", "\0", "\ud83d", "x" * 100_000,
    Rude(), Rude, {"input": "Asha Devi"}, {1: 2, None: 3, ("a",): 4}, {"error": Rude()}, [], ["no"], {"no"}, LOOP, DEEP,
    {"error": float("nan"), "limit": 10 ** 40, "message": "\ud83d\0"}, object(), memoryview(b"no"), (x for x in "ab"),
]


@pytest.mark.parametrize("position", ["vendor", "operation", "http_status", "reason", "request", "response", "http_seen",
                                      "from_pipeline"])
def test_record_never_raises_and_never_poisons_the_page(client, position):
    for odd in ODD_ARGUMENTS:
        vf._kept.clear()
        arguments = {"vendor": "api.sarvam.ai", "operation": "TTS", "reason": "no credits", position: odd}
        vf.record(arguments.pop("vendor"), arguments.pop("operation"), **arguments)
        answer = client.get(HEALTH)
        assert answer.status_code == 200
        entries = answer.json()["vendorFailures"]
        if position != "from_pipeline":
            assert len(entries) == 1, "the failure itself is never lost"
            _readable_by_java(entries)
        assert "Asha" not in answer.text


def test_the_http_recorder_never_raises():
    for odd in [*ODD_ARGUMENTS, "http://[bad", "https://api.sarvam.ai:99999/x", "://", "https://"]:
        vf._record_url(odd, URL, 400, None)
        vf._record_url("POST", odd, 400, None)
        vf._record_url("POST", URL, odd, None)
        vf._record_url("POST", URL, None, odd)
        vf._record_url("POST", URL, 400, None, odd, odd)
        vf._add_answer(odd, odd)
        vf._add_answer("vb-x", b'{"message": "no"}')
        vf.clean_reason(odd), vf.body_summary("[1]"), vf.vendor_of(odd)
    _readable_by_java(vf.recent(200))
    # A code outside the standard list has no phrase, and keeps its entry.
    vf._kept.clear()
    vf._record_url("POST", URL, 520, None)
    assert vf.recent()[0]["response"] == {"status": 520, "reason": ""}


def test_record_itself_never_raises(monkeypatch):
    """Without a safety net around it: whatever breaks inside, the caller goes on."""
    def broken(*args, **kwargs):
        raise RuntimeError("broken")
    for name in ("_storable", "_family", "_is_repeat"):
        with monkeypatch.context() as m:
            m.setattr(vf, name, broken)
            vf.record("api.sarvam.ai", "TTS", reason="no", http_seen=400)
            vf._record_url("POST", URL, 400, None)
    with monkeypatch.context() as m:
        m.setattr(vf, "_path_without_ids", broken)
        vf._record_url("POST", URL, 400, None)
    # One argument that cannot be cleaned costs that argument, not the entry.
    for name in ("_vendor_name", "clean_reason", "_structure"):
        with monkeypatch.context() as m:
            m.setattr(vf, name, broken)
            vf._kept.clear()
            vf.record("api.sarvam.ai", "TTS", http_status=400, reason="no", request={"a": 1})
            assert len(vf.recent()) == 1 and vf.recent()[0]["httpStatus"] == 400, name


def test_an_entry_that_cannot_be_kept_whole_loses_its_details_first():
    entry = {"id": "vb-1", "at": "2026-12-25T00:00:00Z", "vendor": "api.sarvam.ai", "operation": "TTS",
             "httpStatus": 500, "reason": "no credits", "request": {"a": 1}, "response": {"b": 2}}
    assert vf._storable(entry) == entry
    assert vf._storable({**entry, "response": {"b": "x" * 9000}}) == {**entry, "request": None, "response": None}
    # 8,000 BYTES, not characters.
    assert vf._storable({**entry, "response": {"b": "…" * 4000}})["response"] is None
    assert vf._storable({**entry, "reason": "x" * 9000}) == {**entry, "request": None, "response": None, "reason": None}
    assert vf._storable({**entry, "operation": "x" * 9000})["id"] == "vb-1"
    assert vf._storable({**entry, "request": {"a": Rude(), "b": {1, 2}}})["request"] == {"a": None, "b": None}
    kept = vf._storable({**entry, "reason": "a\0b\ud83d", "request": {"a\0\ud83d": [10 ** 16, float("nan"), 10 ** 14, 1e16, True]}})
    assert kept["reason"] == "ab?" and kept["request"] == {"a?": [{"digits": 17}, None, 10 ** 14, {"digits": 17}, True]}


@pytest.mark.parametrize("broken", [
    lambda limit=100: 1 / 0,
    lambda limit=100: [{"limit": float("nan")}],
    lambda limit=100: [{"reason": "\ud83d"}],
    lambda limit=100: [LOOP],
    lambda limit=100: [{"reason": object()}],
])
def test_the_page_answers_whatever_happens_to_the_list(client, monkeypatch, broken):
    """/health is the liveness probe: this diagnostic must never get a process restarted."""
    monkeypatch.setattr(vf, "recent", broken)
    answer = client.get(HEALTH)
    assert answer.status_code == 200 and answer.json()["vendorFailures"] == [] and answer.json()["status"] == "ok"


def test_the_page_serves_the_newest_hundred_and_all_of_them_fit(client):
    body = json.dumps({w: {k: f"no {k} credits " * 9 for k in ("message", "code", "type")} for w in sorted(vf._WORDS)[:40]})
    for _ in range(130):
        vf._record_url("POST", URL + "?" + "&".join(f"name{chr(97 + i)}=1" for i in range(26)), 500, None, body, body)
    entries = client.get(HEALTH).json()["vendorFailures"]
    assert len(entries) == 100 and entries[-1]["id"] == vf.recent()[-1]["id"]
    assert all(e["request"] and e["response"]["body"] for e in entries)
    _readable_by_java(entries)


# ── bounded work: this runs on the event loop that carries the calls ───────────────────────────

def _best_ms(call):
    best = 1e9
    for _ in range(5):
        start = time.perf_counter()
        call()
        best = min(best, (time.perf_counter() - start) * 1000)
    return best


WORDS = sorted(vf._WORDS)


def _tree(levels, wide):
    return {w: _tree(levels - 1, wide) for w in WORDS[:wide]} if levels else "no credits"


BIG = {
    "5 MB answer": lambda: ("POST", URL, 500, None, None, json.dumps({f"k{i}": "x" * 200 for i in range(25_000)})),
    "5 MB answer, bytes": lambda: ("POST", URL, 500, None, None, ("न" * 1_700_000).encode()),
    "largest parsed answer": lambda: ("POST", URL, 500, None, None, json.dumps(_tree(3, 16))),
    "many long texts": lambda: ("POST", URL, 500, None, None, json.dumps(
        {w: {k: f"{w} {i} '{k}' credits \"x\" " * 20 for i, k in enumerate(WORDS[:20])} for w in WORDS[:14]})),
    "many numbers": lambda: ("POST", URL, 500, None, None, json.dumps(list(range(28_000)))),
    "long path": lambda: ("POST", "https://api.sarvam.ai/" + "a" * 100_000, 500, None),
    "long path, many segments": lambda: ("POST", "https://api.sarvam.ai/" + "a-1/" * 25_000, 500, None),
    "20,000 query names": lambda: ("POST", URL + "?" + "&".join(f"n{i}=1" for i in range(20_000)), 500, None),
    "wide settings": lambda: ("POST", URL, 500, None, json.dumps(
        {s: {f"k{i}": {f"j{q}": "m" * 80 for q in range(20)} for i in range(20)} for s in vf._REQUEST_SETTINGS})),
    "long conversation": lambda: ("POST", URL, 500, None, json.dumps({"messages": [{"role": "user", "content": "x" * 1000}] * 5000})),
}


@pytest.mark.parametrize("big", list(BIG))
def test_a_huge_answer_url_or_request_costs_little(big):
    arguments = BIG[big]()
    assert _best_ms(lambda: vf._record_url(*arguments)) < 50
    assert len(vf.recent()) == 5
    _readable_by_java(vf.recent())


@pytest.mark.parametrize("unit", ["a", "9", "9 ", "9-", "'", "' ", '"{', "\\", "\\n", "\\u0939", "@", "न", "a'", "a_", "a-", "…", "headers: {",
                                  "headers=<", "x9", "/", "9:", " ", "a.", "sk_", "Aa", "`", "['", "a@", "\0"])
def test_no_text_makes_the_cleaner_slow(unit):
    text = (unit * 100_000)[:100_000]
    assert _best_ms(lambda: vf.clean_reason(text)) < 10
    # ... nor a text just within what is looked at.
    assert _best_ms(lambda: vf.clean_reason(text[:vf._LOOKED_AT])) < 25
    assert _best_ms(lambda: vf._record_url("POST", URL, 400, None, json.dumps({"model": text, text: 1}),
                                           json.dumps({"message": text, text: 1}))) < 50


# ── a caller sees exactly what it would see without the hooks ──────────────────────────────────

class _Unhooked:
    """The clients as they were before install()."""
    def __enter__(self):
        self.saved = httpx.Client.send, httpx.AsyncClient.send, aiohttp.ClientSession.__init__
        cells = [dict(zip(f.__code__.co_freevars, (c.cell_contents for c in f.__closure__))) for f in self.saved]
        httpx.Client.send, httpx.AsyncClient.send = cells[0]["sync_send"], cells[1]["async_send"]
        aiohttp.ClientSession.__init__ = cells[2]["original"]

    def __exit__(self, *exc):
        httpx.Client.send, httpx.AsyncClient.send, aiohttp.ClientSession.__init__ = self.saved


BODY = b'{"error": {"message": "No credits available."}}'


class _Slowly(httpx.AsyncByteStream, httpx.SyncByteStream):
    def __init__(self):
        self.read = 0

    def __iter__(self):
        for i in range(0, len(BODY), 10):
            self.read += 1
            yield BODY[i:i + 10]

    async def __aiter__(self):
        for part in self:
            await asyncio.sleep(0)
            yield part


def _through_httpx(kind, stream, failure):
    """(what the caller got, how much of a streamed body was read before the caller asked)"""
    source = _Slowly()

    def handler(request):
        if failure:
            raise failure
        return httpx.Response(402, stream=source)

    def outcome(response, body):
        return response.status_code, body, response.is_closed

    if kind == "sync":
        with httpx.Client(transport=httpx.MockTransport(handler)) as client:
            try:
                response = client.send(client.build_request("POST", URL, json={"model": "m"}), stream=stream)
                before = source.read, response.is_stream_consumed
                return outcome(response, response.read()), before
            except Exception as exc:
                return (type(exc), str(exc), exc is failure), None

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            try:
                response = await client.send(client.build_request("POST", URL, json={"model": "m"}), stream=stream)
                before = source.read, response.is_stream_consumed
                return outcome(response, await response.aread()), before
            except Exception as exc:
                return (type(exc), str(exc), exc is failure), None
    return asyncio.run(run())


@pytest.mark.parametrize("failure", [None, httpx.ReadTimeout("t"), httpx.ConnectError("c"), RuntimeError("r")])
@pytest.mark.parametrize("stream", [True, False])
@pytest.mark.parametrize("kind", ["sync", "async"])
def test_an_httpx_caller_sees_the_same_with_and_without_the_hooks(kind, stream, failure):
    with _Unhooked():
        without = _through_httpx(kind, stream, failure)
    assert not vf.recent()
    assert _through_httpx(kind, stream, failure) == without
    assert len(vf.recent()) == 1
    if stream and not failure:
        assert without[1] == (0, False), "a streamed error body is still unread when the hook returns"
        assert "body" not in vf.recent()[0]["response"]


async def _serve(run):
    async def whole(request):
        return web.Response(body=BODY, status=402, content_type="application/json")

    async def parts(request):
        response = web.StreamResponse(status=402)
        await response.prepare(request)
        for i in range(0, len(BODY), 20):
            await response.write(BODY[i:i + 20])
            await asyncio.sleep(0.03)
        return response

    async def slow(request):
        response = web.StreamResponse(status=500, headers={"Content-Length": "1000"})
        await response.prepare(request)
        await response.write(b"x" * 10)
        await asyncio.sleep(0.6)
        return response

    async def cut(request):
        response = web.StreamResponse(status=500, headers={"Content-Length": "1000"})
        await response.prepare(request)
        await response.write(b"x" * 10)
        request.transport.close()
        return response
    app = web.Application()
    for handler in (whole, parts, slow, cut):
        app.router.add_get(f"/{handler.__name__}", handler)
    runner = web.AppRunner(app)
    await runner.setup()
    site = web.TCPSite(runner, "127.0.0.1", 0)
    await site.start()
    try:
        return await run(site._server.sockets[0].getsockname()[1])
    finally:
        await runner.cleanup()


async def _iterated(response):
    return b"".join([part async for part in response.content.iter_chunked(7)])


READERS = {
    "read": lambda r: r.read(), "text": lambda r: r.text(), "json": lambda r: r.json(content_type=None),
    "streamed": _iterated, "first bytes": lambda r: r.content.readexactly(4),
}


def _through_aiohttp(path, reader):
    async def run(port):
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=0.3)) as session:
            try:
                async with session.get(f"http://127.0.0.1:{port}/{path}") as response:
                    started = time.monotonic()
                    try:
                        return response.status, await READERS[reader](response)
                    except Exception as exc:
                        return response.status, type(exc)
                    finally:
                        assert time.monotonic() - started < 5
            except Exception as exc:
                return type(exc)
    return asyncio.run(_serve(run))


@pytest.mark.parametrize("reader", list(READERS))
@pytest.mark.parametrize("path", ["whole", "parts", "slow", "cut"])
def test_an_aiohttp_caller_sees_the_same_with_and_without_the_hook(monkeypatch, path, reader):
    """Before, the hook awaited the whole error body: a caller that streams it got nothing, and a
    timeout while reading came out as another error."""
    monkeypatch.setattr(vf, "_external", lambda host: True)
    monkeypatch.setattr(vf, "integrated", lambda host: host == "127.0.0.1")
    with _Unhooked():
        without = _through_aiohttp(path, reader)
    assert not vf.recent()
    assert _through_aiohttp(path, reader) == without
    entry, = vf.recent()
    if path == "whole" or (path == "parts" and reader in ("read", "text", "json")):
        assert entry["reason"] == "No credits available."
        assert entry["response"]["body"] == {"error": {"message": "No credits available."}}
    if path in ("slow", "cut"):
        assert "body" not in entry["response"] and entry["httpStatus"] == 500


def test_the_aiohttp_hook_does_not_wait_for_a_slow_error_body(monkeypatch):
    monkeypatch.setattr(vf, "_external", lambda host: True)
    monkeypatch.setattr(vf, "integrated", lambda host: host == "127.0.0.1")

    async def run(port):
        async with aiohttp.ClientSession() as session:
            started = time.monotonic()
            async with session.get(f"http://127.0.0.1:{port}/slow"):
                return time.monotonic() - started
    assert asyncio.run(_serve(run)) < 0.4


def test_an_aiohttp_connection_failure_reaches_the_caller_unchanged(monkeypatch):
    monkeypatch.setattr(vf, "_external", lambda host: True)
    monkeypatch.setattr(vf, "integrated", lambda host: host == "127.0.0.1")

    async def run():
        async with aiohttp.ClientSession() as session:
            await session.get("http://127.0.0.1:1/x")
    with pytest.raises(aiohttp.ClientConnectorError):
        asyncio.run(run())
    entry, = vf.recent()
    assert entry["reason"] == "ClientConnectorError" and entry["httpStatus"] is None


def test_the_hooks_pass_everything_on_when_the_recorder_is_broken(monkeypatch):
    def broken(*args, **kwargs):
        raise RuntimeError("broken")
    for name in ("_answer", "_storable", "request_summary"):
        monkeypatch.setattr(vf, name, broken)
    assert _through_httpx("async", False, None)[0][0] == 402
    failure = httpx.ConnectError("c")
    assert _through_httpx("async", True, failure)[0][2] is True
    monkeypatch.setattr(vf, "_external", lambda host: True)
    monkeypatch.setattr(vf, "integrated", lambda host: host == "127.0.0.1")
    assert _through_aiohttp("parts", "read") == (402, BODY)


def test_the_pipeline_hook_always_passes_the_error_on(monkeypatch):
    from pipecat.frames.frames import ErrorFrame
    from pipecat.processors.frame_processor import FrameProcessor
    from pipecat.services.ai_service import AIService

    hook = FrameProcessor.push_frame
    cells = dict(zip(hook.__code__.co_freevars, hook.__closure__))
    passed = []

    async def original(self, frame, *args, **kwargs):
        passed.append(frame)
        return "passed on"
    before = cells["original"].cell_contents
    cells["original"].cell_contents = original
    try:
        service = object.__new__(type("SarvamTTSService", (AIService,), {}))
        frames = [ErrorFrame(error="no credits"), ErrorFrame(error=Rude())]
        for frame in frames:
            assert asyncio.run(hook(service, frame)) == "passed on"
        monkeypatch.setattr(vf, "record", lambda *a, **k: 1 / 0)
        frames.append(ErrorFrame(error="x"))
        assert asyncio.run(hook(service, frames[-1])) == "passed on"
    finally:
        cells["original"].cell_contents = before
    assert all(a is b for a, b in itertools.zip_longest(passed, frames))
    assert [e["reason"] for e in vf.recent()] == ["no credits", "SarvamTTSService"]


def test_recording_from_many_threads_keeps_every_entry():
    import threading
    interval = sys.getswitchinterval()
    sys.setswitchinterval(1e-5)
    try:
        threads = [threading.Thread(target=lambda: [(vf._record_url("POST", URL, 429, None), vf.record(
            "api.sarvam.ai", "in-call LLM", reason="no credits", from_pipeline=True)) for _ in range(20)]) for _ in range(8)]
        [t.start() for t in threads]
        while any(t.is_alive() for t in threads):
            assert isinstance(vf.for_health(), list)
        [t.join() for t in threads]
    finally:
        sys.setswitchinterval(interval)
    kept = vf.recent(500)
    assert len(kept) == 160 and len({e["id"] for e in kept}) == 160
    assert all(e["reason"] == "no credits" for e in kept)
