"""Failed vendor calls are kept for admin-core: outside hosts only, no secrets, unique ids."""
import asyncio

import aiohttp
import httpx
import pytest
from aiohttp import web

from app import vendor_failures as vf


@pytest.fixture(autouse=True)
def fresh(monkeypatch):
    monkeypatch.setattr(vf, "_kept", vf.collections.deque(maxlen=vf.MAX_KEPT))
    monkeypatch.setattr(vf, "_http_events", vf.collections.deque(maxlen=vf.MAX_KEPT))
    monkeypatch.setattr(vf, "_last_http", {})
    vf.install()
    yield


def test_only_outside_hosts_count():
    assert vf._external("api.sarvam.ai")
    for own in ("backend-stage.vacademy.io", "admin-core-service", "localhost", "10.0.0.5", "127.0.0.1", "x.svc.cluster.local"):
        assert not vf._external(own), own


def test_record_keeps_no_query_or_body_and_ids_are_unique():
    vf._record_url("POST", "https://api.sarvam.ai/text-to-speech/v2/extra?key=sk_secret", 402, None)
    vf._record_url("GET", "https://api.sarvam.ai/x", None, TimeoutError("sk_secret in message"))
    a, b = vf.recent()
    assert a["vendor"] == "api.sarvam.ai" and a["operation"] == "POST /text-to-speech/v2" and a["httpStatus"] == 402
    assert b["reason"] == "TimeoutError" and b["httpStatus"] is None
    assert "sk_secret" not in repr(vf.recent())
    assert a["id"] != b["id"]


def test_the_list_is_bounded():
    for _ in range(vf.MAX_KEPT + 50):
        vf.record("api.sarvam.ai", "STT stream")
    assert len(vf.recent(limit=10_000)) == vf.MAX_KEPT


def test_httpx_failures_are_caught_and_successes_are_not():
    def handler(request):
        return httpx.Response(429 if request.url.path == "/busy" else 200,
                              json={"error": {"message": "Rate limit reached", "api_key": "sk_x"}})
    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        client.post("https://openrouter.ai/busy?key=sk_q", json={"model": "m", "messages": [{"content": "hi"}]})
        client.get("https://openrouter.ai/fine")
        client.get("https://sayajihotels.com/busy")      # not an integration: never kept
    kept = vf.recent()
    assert [(k["vendor"], k["httpStatus"]) for k in kept] == [("openrouter.ai", 429)]
    sent, got = kept[0]["request"], kept[0]["response"]
    assert sent["method"] == "POST" and sent["query_params"] == ["key"] and sent["body"]["model"] == "m"
    assert got["status"] == 429 and got["body"]["error"]["message"] == "Rate limit reached"
    assert "sk_x" not in repr(kept) and "sk_q" not in repr(kept)


def test_aiohttp_sessions_are_traced(monkeypatch):
    # The trace hook is added to every ClientSession; an own host would be skipped,
    # so the check treats 127.0.0.1 as outside for this test only.
    monkeypatch.setattr(vf, "_external", lambda host: True)
    monkeypatch.setattr(vf, "integrated", lambda host: True)

    async def run():
        app = web.Application()
        app.router.add_get("/nope", lambda r: web.json_response({"detail": "Invalid key"}, status=401))
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        async with aiohttp.ClientSession() as s:
            async with s.get(f"http://127.0.0.1:{port}/nope") as r:
                await r.read()
        await runner.cleanup()

    asyncio.run(run())
    kept = vf.recent()
    assert [k["httpStatus"] for k in kept] == [401]
    assert kept[0]["response"]["body"] == {"detail": "Invalid key"}


def test_sarvam_refusals_are_recorded(monkeypatch):
    from app import providers as pv
    monkeypatch.setenv("SARVAM_API_KEY", "sk_a")
    pv.get_settings.cache_clear()
    pool = pv.SarvamKeyPool()
    pool.refused(0, "credits")
    pv.get_settings.cache_clear()
    last = vf.recent()[-1]
    assert last["vendor"] == "api.sarvam.ai" and last["reason"].startswith("Out of credits")


# ── errors raised inside a live call, whatever the transport ───────────────────

def _service(name):
    from pipecat.services.ai_service import AIService
    cls = type(name, (AIService,), {})
    return object.__new__(cls)  # no pipeline needed: the hook records before passing the frame on


def _push(processor, frame):
    from pipecat.processors.frame_processor import FrameProcessor
    try:
        asyncio.run(FrameProcessor.push_frame(processor, frame))
    except Exception:  # the bare object has no pipeline to push into; only the record matters
        pass


@pytest.mark.parametrize("cls, vendor, kind", [
    ("SarvamSTTService", "api.sarvam.ai", "in-call STT"),
    ("BodhiTTSService", "tts.navana.ai", "in-call TTS"),
    ("RumikTTSService", "silk-api.rumik.ai", "in-call TTS"),
    ("SmallestTTSService", "waves-api.smallest.ai", "in-call TTS"),
    ("DeepgramTTSService", "api.deepgram.com", "in-call TTS"),
    ("GoogleSTTService", "speech.googleapis.com", "in-call STT"),
    ("AWSBedrockLLMService", "bedrock (AWS)", "in-call LLM"),
    ("OpenRouterLLMService", "openrouter.ai", "in-call LLM"),
])
def test_every_vendor_service_error_is_recorded(cls, vendor, kind, monkeypatch):
    from pipecat.frames.frames import ErrorFrame
    monkeypatch.setattr(vf, "_last_http", {})
    _push(_service(cls), ErrorFrame(error="received 1003 Credits exhausted; key=sk_live_secret"))
    last = vf.recent()[-1]
    assert (last["vendor"], last["operation"]) == (vendor, kind)
    assert "Credits exhausted" in last["reason"] and "sk_live_secret" not in last["reason"]


def test_an_error_frame_is_recorded_once_and_only_from_a_vendor_service(monkeypatch):
    from pipecat.frames.frames import ErrorFrame
    from pipecat.processors.frame_processor import FrameProcessor
    monkeypatch.setattr(vf, "_last_http", {})
    frame = ErrorFrame(error="socket closed")
    svc = _service("NavanaTTSService")
    _push(svc, frame)
    other = object.__new__(type("SomeProcessor", (FrameProcessor,), {}))
    _push(other, frame)                                   # the same frame passing upstream
    _push(other, ErrorFrame(error="our own processor failed"))  # not a vendor
    assert len(vf.recent()) == 1


def test_a_pipeline_error_right_after_the_http_failure_is_not_counted_twice(monkeypatch):
    from pipecat.frames.frames import ErrorFrame
    monkeypatch.setattr(vf, "_last_http", {})
    vf._record_url("POST", "https://openrouter.ai/api/v1/chat/completions", 429, None)
    _push(_service("OpenRouterLLMService"), ErrorFrame(error="429 Too Many Requests"))
    assert [k["operation"] for k in vf.recent()] == ["POST /api/v1"]


def test_navana_rumik_and_smallest_failures_outside_a_call(monkeypatch):
    from app import providers as pv
    monkeypatch.setattr(vf, "_last_http", {})
    monkeypatch.setenv("NAVANA_API_KEY", "nk_one,nk_two")
    pv.get_settings.cache_clear()
    pool = pv.NavanaKeyPool()
    pool.refused("nk_two", pool.BAD_KEY_SECS)
    pv.get_settings.cache_clear()
    last = vf.recent()[-1]
    assert (last["vendor"], last["operation"]) == ("tts.navana.ai", "key 2")
    assert "out of credit" in last["reason"] and "nk_two" not in repr(vf.recent())


def test_credentials_never_survive_in_a_reason():
    cleaned = vf.clean_reason("api-subscription-key: sk_abc Authorization: Bearer xyz ws://h?token=t0k&x=1 "
                              "and a long blob abcdefghijklmnopqrstuvwxyz0123456789")
    for secret in ("sk_abc", "xyz", "t0k", "abcdefghijklmnopqrstuvwxyz0123456789"):
        assert secret not in cleaned


@pytest.mark.parametrize("code", [
    "insufficient_quota_error",          # 24 characters: the speech vendor's out-of-credit code
    "seat_budget_exhausted_error",       # needs money, not a retry
    "rate_limit_exceeded_for_this_model",
])
def test_an_error_code_is_not_hidden(code):
    """The code is what says WHY the vendor refused: hidden, the failure log (and the alert
    read from it) said "<hidden>" when the account was empty."""
    assert vf.clean_reason(f"No credits available. ({code})") == f"No credits available. ({code})"
    # ... and through the body, as the vendor really sends it.
    kept = vf.body_summary('{"error": {"message": "No credits available.", "code": "%s"}}' % code)
    assert kept == {"error": {"message": "No credits available.", "code": code}}


@pytest.mark.parametrize("token", [
    # the two key-shaped ones are written in two parts: this repository is public
    "sk_" + "live_abcdefghijklmnopqrstuvwx1",     # a digit
    "sk_" + "live_abcdefghijklmnopqrstuvwxyZ",    # a capital
    "abcdefghijklmnopqrstuvwxyzabcd",             # no underscore: could be a base32 secret
    "abcdefgh-ijklmnop-qrstuvwx-yzab",            # hyphens
    "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9",       # a token header
    "insufficient_quota_error_9f8e7d6c5b4a",      # a code with an id glued on
    "_abcdefghijklmnopqrstuvwxyz_",               # not words joined by underscores
])
def test_anything_else_that_long_is_still_hidden(token):
    cleaned = vf.clean_reason(f"refused: {token} was sent")
    assert token not in cleaned and cleaned in ("refused: … was sent", "refused: _…_ was sent")


# ── what we SENT: settings and sizes only (the list is served without a sign-in) ──

SAID = "मुझे BCA में admission लेना है, fees कितनी है"          # made-up caller words
SCRIPT = "You are Asha from Test Institute. Ask whether they want admission."


def _refused_model_request(body):
    def handler(request):
        return httpx.Response(402, json={"error": {"message": "No credits available.",
                                                   "code": "insufficient_quota_error"}})
    with httpx.Client(transport=httpx.MockTransport(handler)) as client:
        client.post("https://api.sarvam.ai/v1/chat/completions", json=body)
    return vf.recent()[-1]


def test_a_refused_model_request_keeps_its_settings_and_nothing_that_was_said():
    kept = _refused_model_request({
        "model": "gemma4", "temperature": 0.35, "max_tokens": 300, "stream": True,
        "reasoning_effort": None, "google": {"thinking_config": {"thinking_budget": 0}},
        "messages": [{"role": "system", "content": SCRIPT},
                     {"role": "user", "content": SAID},
                     {"role": "assistant", "content": [{"type": "text", "text": "जी, बताती हूँ।"}]}],
    })
    assert kept["request"]["body"] == {
        "model": "gemma4", "temperature": 0.35, "max_tokens": 300, "stream": True,
        "reasoning_effort": None, "google": {"thinking_config": {"thinking_budget": 0}},
        "messages": {"count": 3, "roles": {"system": 1, "user": 1, "assistant": 1},
                     "chars": len(SCRIPT) + len(SAID) + len("जी, बताती हूँ।")},
    }
    everything = vf.json.dumps(vf.recent(), ensure_ascii=False)
    for said in (SAID, "admission", "Asha", "बताती"):
        assert said not in everything, said
    # The vendor's own answer is what explains the failure: it stays.
    assert kept["response"]["body"]["error"]["code"] == "insufficient_quota_error"


def test_any_other_request_field_is_kept_by_its_size_only():
    kept = _refused_model_request({
        "text": SAID, "inputs": [SAID, SAID], "prompt": SCRIPT, "metadata": {"lead": "Asha Devi"},
        "target_language_code": "hi-IN", "speaker": "meera", "pace": 1.05, "api_key": "sk_x",
        "tools": [{"name": "book"}], "user": 7,
    })["request"]["body"]
    assert kept == {
        "text": {"chars": len(SAID)}, "inputs": {"items": 2}, "prompt": {"chars": len(SCRIPT)},
        "metadata": {"fields": 1}, "target_language_code": "hi-IN", "speaker": "meera", "pace": 1.05,
        "api_key": "<hidden>", "tools": {"items": 1}, "user": {"type": "int"},
    }


@pytest.mark.parametrize("field, value", [
    ("model", SAID),                                  # a sentence in a settings field
    ("voice", "x" * 81),                              # too long to be a name
    ("response_format", {"type": "json_schema", "json_schema": {"name": "n", "schema": {"a": {"b": SAID}}}}),
    ("thinking", {"note": SAID}),
    ("google", {"a": {"b": {"c": {"d": {"e": "Ashadevi"}}}}}),  # a one-word value, but five levels down
])
def test_a_setting_shows_only_numbers_flags_and_short_names(field, value):
    _refused_model_request({field: value})
    served = vf.json.dumps(vf.recent(), ensure_ascii=False)
    assert SAID not in served and "Ashadevi" not in served
    assert "x" * 81 not in repr(vf.recent())


def test_a_request_body_that_is_not_a_json_object_is_kept_by_size():
    assert vf.request_summary(SAID) == {"text_chars": len(SAID)}
    assert vf.request_summary(b"\xff\xfe\x00") == {"binary_bytes": 3}
    assert vf.request_summary('["a", "b", "c"]') == {"items": 3}
    assert vf.request_summary(b"") is None and vf.request_summary(None) is None and vf.request_summary("  ") is None


def test_ids_in_a_path_are_not_kept():
    vf._record_url("POST", "https://api.plivo.com/v1/Account/MAABCDEFGHIJ1234567890/TTS/", 500, None)
    vf._record_url("GET", "https://aiplatform.googleapis.com/v1/projects/test-project-123456/locations/"
                          "asia-south1/endpoints/openapi/chat/completions", 500, None)
    vf._record_url("GET", "https://api.sarvam.ai/calls/0b1c2d3e-4f50-6172-8394-a5b6c7d8e9f0/audio", 404, None)
    a, b, c = vf.recent()
    assert a["request"]["path"] == "/v1/Account/<id>/TTS/" and a["operation"] == "POST /v1/Account"
    assert b["request"]["path"] == "/v1/projects/<id>/locations/asia-south1/endpoints/openapi/chat/completions"
    assert c["request"]["path"] == "/calls/<id>/audio"
    # An operation's own name is never an id, however long.
    assert vf._path_without_ids("/speech-to-text-translate/v2/gemini-2.5-flash:generateContent") == \
        "/speech-to-text-translate/v2/gemini-2.5-flash:generateContent"


@pytest.mark.parametrize("number", ["919876543210", "+919876543210", "+91 98765 43210", "98765 43210", "98765-43210"])
def test_a_phone_number_in_a_vendor_answer_is_hidden(number):
    kept = vf.body_summary('{"error": "the number %s is not valid"}' % number)
    assert kept in ({"error": "the number … is not valid"}, {"error": "the number +… is not valid"})
    assert vf.clean_reason(f"HTTP 400: to={number} rejected") in ("HTTP 400: to=… rejected", "HTTP 400: to=+… rejected")


@pytest.mark.parametrize("text", [
    "HTTP 402: limit 10000, used 12000 of 50000",
    "max_tokens is 128000",
    "retry in 12 seconds",
    "resets at 05:30",
])
def test_counts_and_codes_stay_readable(text):
    assert vf.clean_reason(text) == text


@pytest.mark.parametrize("text, kept", [
    # Seven digits or more go, a date too: a rule that knew dates would also have to know which
    # phone numbers look like one.
    ("since 2026-12-25T10:35:06Z", "since …"),
    ("resets on 25-12-2026 at 05:30", "resets on … at 05:30"),
    ("retry in 12 seconds (request 7f3a)", "retry in 12 seconds (request …)"),
])
def test_dates_and_ids_are_not_kept(text, kept):
    assert vf.clean_reason(text) == kept


def test_a_long_vendor_answer_is_cleaned_too():
    # Written in two parts: in one piece it has the shape of a real key, and this repository is public.
    long = "Bearer sk_" + "live_abcdefghijklmnopqrstuvwx1 " + "x " * 1200
    kept = vf.body_summary(vf.json.dumps({"detail": long}))
    assert "sk_live" not in vf.json.dumps(kept) and len(kept["detail"]) <= vf.REASON_CHARS


def test_the_health_list_holds_no_conversation_after_a_refused_call(monkeypatch):
    """End to end: an async model client, a 402, and the list /health serves."""
    async def run():
        def handler(request):
            return httpx.Response(402, json={"error": {"message": "No credits available."}})
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            await client.post("https://api.sarvam.ai/v1/chat/completions",
                              json={"model": "sarvam-105b", "messages": [{"role": "user", "content": SCRIPT + SAID}]})
    asyncio.run(run())
    served = vf.json.dumps(vf.recent(), ensure_ascii=False)
    assert SAID not in served and SCRIPT not in served and '"sarvam-105b"' in served


def test_an_openai_compatible_llm_is_named_by_where_it_goes(monkeypatch):
    from pipecat.frames.frames import ErrorFrame
    monkeypatch.setattr(vf, "_last_http", {})
    svc = _service("OpenAILLMService")
    svc._client = type("C", (), {"base_url": "https://api.sarvam.ai/v1/"})()
    _push(svc, ErrorFrame(error="402 insufficient_quota_error"))
    assert vf.recent()[-1]["vendor"] == "api.sarvam.ai"


def test_only_integrated_vendors_count():
    for host in ("api.sarvam.ai", "tts.navana.ai", "silk-api.rumik.ai", "waves-api.smallest.ai", "queue.fal.run"):
        assert vf.integrated(host), host
    for host in ("sayajihotels.com", "www.linkedin.com", "harilalventures.in", "cloudflare-dns.com"):
        assert not vf.integrated(host), host
