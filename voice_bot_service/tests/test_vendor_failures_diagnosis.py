"""What an engineer (and the alert mail) needs is still there: hiding too much is a fault too."""
import ast
import asyncio
import json
import re
from pathlib import Path

import httpx
import pytest

from app import vendor_failures as vf

APP = Path(vf.__file__).parent
CHAT = "https://api.sarvam.ai/v1/chat/completions"


@pytest.fixture(autouse=True)
def fresh():
    _reset()
    vf.install()
    yield
    _reset()


def _reset():
    vf._kept.clear()
    vf._http_events.clear()
    vf._last_http.clear()


def _push(name, error, client=None):
    from pipecat.frames.frames import ErrorFrame
    from pipecat.processors.frame_processor import FrameProcessor
    from pipecat.services.ai_service import AIService
    service = object.__new__(type(name, (AIService,), {}))
    if client is not None:
        service._client = client
    try:
        asyncio.run(FrameProcessor.push_frame(service, ErrorFrame(error=error)))
    except Exception:  # the bare object has no pipeline; only the record matters
        pass


# ── the reasons really stored in the 30 days before this change (ids and numbers made up) ──────

REAL_UNCHANGED = [
    "Refused for capacity: too many sockets on this key",
    "Smallest STT connection error: server rejected WebSocket connection: HTTP 402",
    "Error sending audio to Sarvam: no close frame received or sent",
    "Smallest TTS connection error: server rejected WebSocket connection: HTTP 402",
    "Key refused: invalid, revoked or out of credit",
    "Error sending audio to Sarvam: received 1000 (OK) Insufficient credits; then sent 1000 (OK) Insufficient credits",
    'Out of credits: Sarvam said "Credits exhausted" (socket close 1003)',
    "Smallest TTS send error: Websocket not connected",
    "InvalidStatus",
    "Error sending audio to Sarvam: received 1000 (OK) Cannot flush: no audio input has been received.; "
    "then sent 1000 (OK) Cannot flush: no audio input has been received.",
    "Error during completion: LLM did not answer within 3.0s (connect)",
    "Error sending audio to Sarvam: received 1000 (OK) ASR model call failed.; then sent 1000 (OK) ASR model call failed.",
    "Error processing frame: no close frame received or sent",
    "Rate limited: too many calls opened at once (socket close 1003)",
    "TimeoutError",
    "Plivo TTS error: backend_error: The service is unavailable. Please try again later.",
    "BodhiTTSService#83 Bodhi TTS error triton_5xx: triton unreachable: HTTPConnection(host='localhost', port=8080): "
    "Failed to establish a new connection: [Errno 111] Connection refused",
    "BodhiTTSService#4 [None] failed to reconnect after 3 attempts: no close frame received or sent",
    "BodhiTTSService#4 [None] failed to send text: received 1011 (internal error); then sent 1011 (internal error)",
    "BodhiTTSService#4 [None] failed to send text: sent 1000 (OK); then received 1000 (OK)",
    "Bodhi TTS error triton_4xx: triton 400: {\"error\":\"Request for unknown model: 'zipvoice_hi' is not found\"}",
    "Smallest STT connection error: timed out during opening handshake",
    "ClientOSError",
    "Error processing frame: received 1000 (OK) Insufficient credits; then sent 1000 (OK) Insufficient credits",
    "Speech-to-text failed mid-call; switched to SmallestSTTService",
]


@pytest.mark.parametrize("reason", REAL_UNCHANGED)
def test_a_reason_seen_in_production_comes_out_as_it_was(reason):
    vf.record("tts.navana.ai", "in-call TTS", reason=reason)
    assert vf.recent()[-1]["reason"] == reason[:300].rstrip()


REAL_PARTLY = [
    ("BodhiTTSService#83 [ws-10b24b2d] Bodhi TTS error lang_corrected: text is Devanagari script; synthesized as lang "
     "'hi' instead of 'en'", ["Bodhi TTS error lang_corrected: text is Devanagari script; synthesized as lang 'hi' instead of 'en'"]),
    ("BodhiTTSService#7 [ws-1a2b3c4d] Bodhi TTS error idle_timeout: no frames received in 30 seconds",
     ["Bodhi TTS error idle_timeout: no frames received in 30 seconds"]),
    ("BodhiTTSService#7 [ws-1a2b3c4d] unable to connect to Bodhi TTS: sent 1000 (OK); no close frame received",
     ["unable to connect to Bodhi TTS: sent 1000 (OK); no close frame received"]),
    ("BodhiTTSService#9 [ws-10b24b2d] Bodhi TTS error triton_5xx: triton 500: {\"error\":\"Failed to process the "
     "request(s) for model 'zipvoice_hi_12_3', message: TritonModelException: Model execute error: Traceback (most recent "
     "call last):\\n  File \\\"/tmp/folder7k2x/3/model.py\\\", line 88, in execute\\n    raise ValueError(x)",
     ["triton_5xx", "triton 500", "Failed to process the request(s) for model", "TritonModelException: Model execute error",
      "line 88, in execute", "raise ValueError"]),
    ("Unknown error occurred: 429 Too Many Requests. {'message': '{\\n  \"error\": {\\n    \"code\": 429,\\n    \"message\": "
     "\"Resource exhausted. Please try again later. Please refer to https://cloud.google.com/vertex-ai/generative-ai/docs/"
     "error-code-429 for more details.\",\\n    \"status\": \"RESOURCE_EXHAUSTED\"\\n  }\\n}\\n', 'status': 'Too Many Requests'}",
     ["429 Too Many Requests", "Resource exhausted. Please try again later.", "RESOURCE_EXHAUSTED"]),
    ("Unknown error occurred: 429 RESOURCE_EXHAUSTED. {'error': {'code': 429, 'message': 'Resource exhausted.', "
     "'status': 'RESOURCE_EXHAUSTED'}}", ["429 RESOURCE_EXHAUSTED", "'code': 429", "Resource exhausted."]),
    ("Sarvam API error: headers: {'User-Agent': 'Pipecat/1.4.0'}, status_code: 429, body: {'error': {'code': "
     "'rate_limit_exceeded_error'}}", ["Sarvam API error", "status_code: 429", "rate_limit_exceeded_error"]),
]

ORDINARY = [
    ("API key not valid. Please pass a valid API key.", None),
    ("Token limit exceeded", None),
    ("token count 9000 exceeds 8192", None),
    ("max_tokens must be <= 8192", None),
    ("Your token has expired", None),
    ("Invalid authorization header", None),
    ("The key was revoked", None),
    ("ClientConnectorCertificateError: cannot connect", None),
    ("received 1011 INSUFFICIENT_CREDITS_FOR_REQUEST", None),
    ("tier: rate_limit_exceeded_tier_1_requests", None),
    ("Model gemini-2.5-flash-lite-preview-06-17 not found", None),
    ("quota GenerateRequestsPerMinutePerProjectPerModel-FreeTier, limit 20", None),
    ("ServiceUnavailableException: 503", None),
    ("ConnectionClosedError: received 1011 (internal error) keepalive ping timeout; no close frame sent", None),
    ("Cannot connect to host api.sarvam.ai:443 ssl:default [Connection refused]", None),
    ("ConnectionResetError: [Errno 104] Connection reset by peer", None),
    ("[SSL: CERTIFICATE_VERIFY_FAILED] certificate verify failed: unable to get local issuer certificate", None),
    ("socket.gaierror: [Errno -3] Temporary failure in name resolution", None),
    ("[Errno -2] Name or service not known", None),
    ("peer closed connection without sending complete message body (incomplete chunked read)", None),
    ("Server disconnected without sending a response.", None),
    ("All connection attempts failed", None),
    ("Request timed out.", None),
    ("limit 20000, used 19999, requested 10500", None),
    ("The model is overloaded. Please try again later.", None),
    ("This model is currently experiencing high demand.", None),
    ("HTTP 502: Bad Gateway", None),
    ("invalid_request: unsupported language code 'hi-IN' for this voice", None),
    ("Error code: 402 - {'error': {'message': 'No credits available.', 'code': 'insufficient_quota_error'}}", None),
    ("PERMISSION_DENIED: Vertex AI API has not been used in project before or it is disabled.", None),
    ("Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 20. "
     "Please retry in 34.5s.", None),
    ("sent 1001 (going away); no close frame received", None),
    ("parameter 'pace' must be between 0.5 and 2.0", None),
    ("<html><head><title>504 Gateway Time-out</title></head><body><h1>504 Gateway Time-out</h1></body></html>",
     ["504 Gateway Time-out"]),
]


@pytest.mark.parametrize("text, words", REAL_PARTLY + ORDINARY)
def test_the_words_that_explain_a_failure_stay(text, words):
    cleaned = vf.clean_reason(text)
    if words is None:
        assert cleaned == text
    for word in words or ():
        assert word in cleaned, cleaned


# ── every sentence this service itself passes ──────────────────────────────────────────────────

def _own_sentences():
    """The fixed text in every failure this service reports: record(...) calls in the five files that
    make them, and the errors our services push into the pipeline."""
    found = []
    for name in ("main.py", "plivo_tts.py", "ttswarm.py", "providers.py", "bot.py"):
        for node in ast.walk(ast.parse((APP / name).read_text())):
            if not isinstance(node, ast.Call):
                continue
            called = getattr(node.func, "attr", getattr(node.func, "id", ""))
            if called == "record" and getattr(getattr(node.func, "value", None), "id", "") == "vendor_failures":
                parts = [node.args[1], *(k.value for k in node.keywords if k.arg == "reason")]
                parts += [d for d in [node.args[0]] if isinstance(d, (ast.Constant, ast.Dict))]
            elif called in ("push_error", "ErrorFrame", "_Error"):
                parts = [*node.args[:1], *(k.value for k in node.keywords if k.arg in ("error", "error_msg"))]
            else:
                continue
            for part in parts:
                keys = {id(k) for d in ast.walk(part) if isinstance(d, ast.Dict) for k in d.keys}
                keys |= {id(a) for c in ast.walk(part) if isinstance(c, ast.Call) for a in c.args[:1]
                         if getattr(c.func, "attr", "") == "get"}
                keys |= {id(v) for f in ast.walk(part) if isinstance(f, ast.FormattedValue) for v in ast.walk(f)}
                for text in ast.walk(part):
                    if id(text) in keys:
                        continue
                    if isinstance(text, ast.JoinedStr):
                        found.append((name, "".join(v.value if isinstance(v, ast.Constant) else "3" for v in text.values)))
                        keys |= {id(v) for v in text.values}
                    elif isinstance(text, ast.Constant) and isinstance(text.value, str) and text.value:
                        found.append((name, text.value))
    return found


def test_every_reason_this_service_writes_comes_out_unchanged():
    own = _own_sentences()
    texts = [t for _, t in own]
    # The scan really found them.
    for expected in ("Key refused: invalid, revoked or out of credit", "Refused for capacity: too many sockets on this key",
                     'Out of credits: Sarvam said "Credits exhausted" (socket close 1003)', "STT stream, key 3", "key 3",
                     "Rate limited: too many calls opened at once (socket close 1003)", "TTS (cache warm)",
                     "Key refused: revoked, invalid or over quota (socket close 1003)", "Smallest returned an error",
                     "Rumik returned an error", "Speech-to-text failed mid-call; switched to 3",
                     "speech.platform.bing.com", "silk-api.rumik.ai"):
        assert expected in texts, expected
    for name, text in own:
        text = " ".join(text.split())
        assert vf.clean_reason(text) == text, (name, text)


def test_a_vendor_label_of_ours_survives():
    for label in [host for _, host in vf._SERVICE_HOSTS] + ["SmallestSTTService", "SarvamSTTService", "DeepgramSTTService"]:
        assert vf._vendor_name(label) == label


# ── the alerts still recognise an empty account ────────────────────────────────────────────────

# A frozen copy of _OUT_OF_CREDITS from ai_service/app/services/external_api_alerts.py (2026-12-25), which
# reads our reason out of error_message.
_CHARGED = r"(?![ _](?:(?:have|has|had)[ _]been[ _]|(?:will|would)[ _]be[ _])?(?:charged|deducted|used|consumed|billed|were|was)\b)"
_COST = "".join(f"(?<!{word} )" for word in (
    "used", "used:", "charged", "cost", "cost:", "costs", "consumed", "deducted", "billed"))
_NOT_A_COUNT = (
    r"(?!\.\d)(?![ _-]*(?:bytes?|[kmg]i?b|ms|(?:milli)?sec(?:ond)?s?|s|min(?:ute)?s?|hours?|rows?|tokens?|chars?"
    r"|characters?|items?|records?|requests?|lines?|words?)\b)"
)
_OUT_OF_CREDITS = re.compile(
    r"insufficient[ _](?:(?:account|wallet|prepaid|available)[ _])?(?:credit|fund|balance|quota)"
    r"|(?:not|n't)(?: have)? enough credit|credit balance"
    r"|payment[ _]required(?![\"' :=]*(?:(?:false|null|none|0)\b|no\s*(?:[\"',;}\])]|$)))"
    r"|(?<!revoked or )out of credit|requires more credits"
    r"|credits? (?:is |are |has been |have been )?(?:exhausted|depleted)|credits? (?:has |have )?run out"
    r"|used (?:up )?all (?:of )?your credits|credits? limit (?:is |was |has been )?(?:reached|exceeded)"
    r"|no (?:remaining )?credits? (?:available|left|remaining)"
    rf"|no remaining credits?|{_COST}(?:(?<![\d.,])0|(?<!non)(?<!non-)zero) credits{_CHARGED}"
    r"|exhausted balance|\bbalance (?:is |has been )?(?:exhausted|depleted|insufficient|too low)"
    r"|due to (?:an? )?negative balance|account is not active, please check your billing|seat[ _]budget[ _]exhausted"
    r"|billing[ _]hard[ _]limit"
    r"|exceeds your quota[\s\S]{0,200}?credits? remaining"
    rf"|\b(?:HTTP(?:/[\d.]+)?|(?:error|status)[ _]?code|status|response)[\"' :=]*402\b{_NOT_A_COUNT}",
    re.IGNORECASE,
)
# From the same file: "quota" is recognised unless the text also names a rate.
_QUOTA_GONE = re.compile(
    r"exceeded your current quota|quota exceeded|reached your (?:specified )?(?:API )?usage limit", re.IGNORECASE)

EMPTY_ACCOUNT = [
    'HTTP 400: Bad Request: {"message":"Not enough credits"}', "Your credit balance is too low to access the API",
    "insufficient_quota", "Insufficient balance", "Insufficient wallet balance", "Insufficient prepaid credits",
    "insufficient_available_balance", "WATI sendSessionFile result=false: out of credits",
    "received 1003 (unsupported data) Credits exhausted; then sent 1003 (unsupported data) Credits exhausted",
    "Your credits have been exhausted", '{"error": {"message": "No credits available.", "code": "insufficient_quota_error"}}',
    "server rejected WebSocket connection: HTTP 402", "HTTP/1.1 402",
    'HTTP 429: Too Many Requests: {"error": {"code": "seat_budget_exhausted_error"}}',
    "Seat budget exhausted for this workspace", "status_code: 402", "status code 402", '{"status_code": 402}',
    "server answered with response 402", "This request requires more credits, or fewer max_tokens",
    "Exhausted balance. Top up at fal.ai/dashboard/billing", "User is locked. Reason: balance exhausted",
    "You have 0 credits", "You have no remaining credits", "no credits left", "Insufficient funds", "Payment Required",
    "payment_required", "Payment required: no active plan", '{"error": "payment_required", "retry": false}',
    "This request exceeds your quota of 10000. You have 5 credits remaining, while 300 are required.",
    "Your prepayment credits are depleted", "Billing hard limit has been reached", "billing_hard_limit_reached",
    "This account does not have enough credits", "You don't have enough credits", "You don’t have enough credits",
    "Insufficient account balance", "Error code: 402", "[status: 402]",
    "Your account is not active, please check your billing details on our website.", "Credit limit reached",
    "Credits limit has been exceeded", "Account balance is too low", "Balance is insufficient", "Balance has been depleted",
    "Your credits have run out", "Credit has run out", "You have used up all your credits", "You have used all of your credits",
    "You have zero credits remaining", "Account suspended due to negative balance", "due to a negative balance",
    "Key refused: invalid, revoked or out of credit. Your credit balance is 0", "Plan used 500 of 500, 0 credits remaining",
    "credits are exhausted", "credit is depleted",
]
EMPTY_QUOTA = ["You exceeded your current quota, please check your plan and billing details", "Quota exceeded",
               "You've reached your usage limit. Add credits to continue", "You have reached your specified API usage limits."]
# Said of a price, a size or a rate: must not BECOME an empty account because a word was hidden.
NOT_EMPTY = [
    "0 credits were charged for this failed request", "0 credits deducted", "0 credits have been used", "0 credits will be charged",
    "You were charged 0 credits for this request", "Cost: 0 credits", "This call used 0 credits", "nonzero credits",
    "payment_required: false", "payment required = no", "payment_required: null", "response 402 bytes too short",
    "status 402 rows", "response: 402 ms", "HTTP 4021", "Key refused: invalid, revoked or out of credit",
    "HTTP 429: Too Many Requests", '{"credits_used": 0, "message": "internal"}', "status 402 characters", "status 402 kb",
    "response 402 tokens", "response 402 items", "status 402 words", "status 402 milliseconds",
]
RATES = [f"Quota exceeded: {r}" for r in (
    "60 RPM", "300RPM", "40000 TPM", "60 requests/min", "rate limit", "too many concurrent requests", "5 requests/s",
    "300 RPS", "max 5 simultaneous sessions", "try again later", "request throttled", "burst limit", "max 3 parallel sessions",
    "60 requests a minute", "10 calls every minute", "daily request limit", "please slow down", "5 requests per hour",
    "100 characters per sec", "100 requests per day", "retry-after: 12", "try again in 7m12s")]


@pytest.mark.parametrize("text", EMPTY_ACCOUNT)
def test_the_alert_still_sees_an_empty_account(text):
    assert _OUT_OF_CREDITS.search(text.replace("’", "'"))
    assert _OUT_OF_CREDITS.search(vf.clean_reason(text)), vf.clean_reason(text)


@pytest.mark.parametrize("text", EMPTY_QUOTA)
def test_the_alert_still_sees_a_used_up_quota(text):
    assert _QUOTA_GONE.search(vf.clean_reason(text))


@pytest.mark.parametrize("text", NOT_EMPTY)
def test_hiding_a_word_does_not_make_an_account_look_empty(text):
    assert not _OUT_OF_CREDITS.search(vf.clean_reason(text)), vf.clean_reason(text)


@pytest.mark.parametrize("text", RATES)
def test_a_rate_limit_still_reads_as_one(text):
    assert vf.clean_reason(text) == text


# ── why an HTTP call failed ────────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("answer, reason", [
    ({"error": {"message": "No credits available.", "code": "insufficient_quota_error"}}, "insufficient_quota_error: No credits available."),
    ({"error": {"code": 429, "message": "Resource exhausted.", "status": "RESOURCE_EXHAUSTED"}}, "RESOURCE_EXHAUSTED: Resource exhausted."),
    ([{"error": {"code": 400, "message": "API key not valid.", "status": "INVALID_ARGUMENT"}}], "INVALID_ARGUMENT: API key not valid."),
    ({"error": {"type": "invalid_request_error", "message": "Unsupported voice"}}, "invalid_request_error: Unsupported voice"),
    ({"error": "quota_exceeded", "message": "Too many requests"}, "quota_exceeded: Too many requests"),
    ({"error": "Rate limit reached"}, "Rate limit reached"),
    ({"status": "error", "message": "Invalid voice"}, "Invalid voice"),
    ({"code": "concurrency_limit", "msg": "too many sockets"}, "concurrency_limit: too many sockets"),
    ({"detail": "Invalid key"}, "Invalid key"),
    ({"detail": [{"type": "value_error", "msg": "Field required", "input": "Asha Devi"}]}, "value_error: Field required"),
    ({"detail": {"code": "unauthorized", "message": "Invalid key"}}, "unauthorized: Invalid key"),
    ({"message": "text not supported: Asha Devi se 98765 43210"}, "text not supported: …"),
    ({"code": "Asha Devi", "message": "Invalid voice"}, "Invalid voice"),
    ({"code": "Asha failed", "message": "Invalid voice"}, "Invalid voice"),
    ({"code": "forbidden", "message": "forbidden"}, "forbidden"),
    ({"code": 429}, None), ({"message": "Asha"}, None), ({"message": 5}, None), ([], None), (["no"], None), ("no", None), (5, None),
])
def test_the_vendors_own_code_and_message_become_the_reason(answer, reason):
    vf._record_url("POST", CHAT, 400, None, None, json.dumps(answer))
    entry = vf.recent()[-1]
    assert entry["reason"] == reason
    assert entry["response"]["status"] == 400 and entry["response"]["reason"] == "Bad Request"


def test_the_callers_own_reason_wins_over_the_answers():
    vf._record_url("POST", CHAT, 400, TimeoutError("x"), None, '{"message": "Invalid key"}')
    assert vf.recent()[-1]["reason"] == "TimeoutError"


def _refused(status, body, stream, handler=None):
    """The talking model's own client against a refusing vendor, then the pipeline error it causes."""
    import openai

    async def run():
        transport = httpx.MockTransport(handler or (lambda r: httpx.Response(status, json=body)))
        client = openai.AsyncOpenAI(api_key="k", base_url="https://api.sarvam.ai/v1", max_retries=0,
                                    http_client=httpx.AsyncClient(transport=transport))
        try:
            await client.chat.completions.create(model="gemma4", temperature=.3, stream=stream, messages=[
                {"role": "system", "content": "You are Asha from Sitapur"}])
        except openai.APIError as exc:
            return client, exc
    return asyncio.run(run())


@pytest.mark.parametrize("stream", [True, False])
def test_a_refused_model_request_says_why_whether_streamed_or_not(stream):
    body = {"error": {"message": "No credits available.", "code": "insufficient_quota_error"}}
    client, exc = _refused(402, body, stream)
    assert type(exc).__name__ == "APIStatusError" and exc.code == "insufficient_quota_error"
    _push("OpenAILLMService", f"Error during completion: {exc}", client)
    entry, = vf.recent()
    assert "insufficient_quota_error" in entry["reason"] and "No credits available." in entry["reason"]
    assert (entry["httpStatus"], entry["operation"]) == (402, "POST /v1/chat")
    assert entry["request"]["body"]["model"] == "gemma4" and entry["response"]["status"] == 402
    if stream:
        assert entry["response"]["error"] == entry["reason"]


def test_a_timeout_says_which_model_was_called():
    def slow(request):
        raise httpx.ReadTimeout("t")
    _refused(0, None, True, slow)
    entry, = vf.recent()
    assert entry["reason"] == "ReadTimeout" and entry["httpStatus"] is None
    assert entry["request"]["body"] == {"model": "gemma4", "temperature": .3, "stream": True,
                                        "messages": {"count": 1, "roles": {"system": 1}, "chars": 25}}
    with httpx.Client(transport=httpx.MockTransport(slow)) as client, pytest.raises(httpx.ReadTimeout):
        client.post(CHAT, json={"model": "other"})
    assert vf.recent()[-1]["request"]["body"] == {"model": "other"}


def test_the_fill_in_goes_to_the_newest_entry_that_does_not_say_why(monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(vf.time, "monotonic", lambda: now[0])
    vf._record_url("POST", CHAT, 429, None)
    vf._record_url("POST", CHAT, 402, None)
    vf._record_url("POST", CHAT, 400, None, None, '{"message": "Invalid voice"}')
    before = vf.recent()
    _push("SarvamLLMService", "insufficient_quota_error Asha Devi")
    assert [e["reason"] for e in vf.recent()] == [None, "insufficient_quota_error …", "Invalid voice"]
    assert before[1]["reason"] is None, "an entry that /health may be reading is replaced, not changed"
    assert [e["id"] for e in vf.recent()] == [e["id"] for e in before]
    _push("SarvamLLMService", "अ")                      # says nothing: nothing is filled in
    assert vf.recent()[0]["reason"] is None
    _push("SarvamLLMService", "rate limit")
    _push("SarvamLLMService", "one more")                # all three say why: a repeat, and dropped
    assert [e["reason"] for e in vf.recent()] == ["rate limit", "insufficient_quota_error …", "Invalid voice"]
    now[0] += 2.9
    _push("SarvamLLMService", "still the same")
    assert len(vf.recent()) == 3
    now[0] += 0.2                                        # later than three seconds: a failure of its own
    _push("SarvamLLMService", "socket closed")
    assert len(vf.recent()) == 4 and vf.recent()[-1]["operation"] == "in-call LLM"


def test_an_old_entry_is_not_filled_in(monkeypatch):
    now = [1000.0]
    monkeypatch.setattr(vf.time, "monotonic", lambda: now[0])
    vf._record_url("POST", CHAT, 429, None)
    now[0] += 2
    vf._record_url("POST", CHAT, 400, None, None, '{"message": "Invalid voice"}')
    now[0] += 2                                          # the 429 is four seconds old
    _push("SarvamLLMService", "socket closed")
    assert [e["reason"] for e in vf.recent()] == [None, "Invalid voice"]


def test_a_regional_vertex_host_is_vertex_and_its_region_is_kept():
    url = "https://asia-south1-aiplatform.googleapis.com/v1/projects/some-project/locations/asia-south1/endpoints/openapi/chat/completions"
    assert vf.integrated("asia-south1-aiplatform.googleapis.com")
    for host in ("x.example-aiplatform.googleapis.com.evil.com", "-aiplatform.googleapis.com", "a.b-aiplatform.googleapis.com"):
        assert not vf.integrated(host), host
    vf._record_url("POST", url, 429, None, None, '{"error": {"status": "RESOURCE_EXHAUSTED"}}')
    vf._record_url("POST", url.replace("asia-south1-", "asha-devi-", 1), 429, None)
    a, b = vf.recent()
    assert (a["vendor"], a["reason"], a["request"]["region"]) == ("aiplatform.googleapis.com", "RESOURCE_EXHAUSTED", "asia-south1")
    assert b["vendor"] == "aiplatform.googleapis.com" and "region" not in b["request"]
    # The pipeline error of the same failure counts once, whichever name it comes under.
    _push("GoogleVertexLLMService", "429 RESOURCE_EXHAUSTED")
    assert len(vf.recent()) == 2


def test_a_failure_of_one_google_product_does_not_hide_another():
    hosts = ["texttospeech.googleapis.com", "generativelanguage.googleapis.com", "aiplatform.googleapis.com", "speech.googleapis.com"]
    assert len({vf._family(h) for h in hosts}) == 4
    for first in hosts:
        for second in hosts:
            _reset()
            vf._record_url("POST", f"https://{first}/v1/x", 429, None)
            vf.record(second, "in-call", reason="403 PERMISSION_DENIED", from_pipeline=True)
            assert len(vf.recent()) == (1 if first == second else 2), (first, second)


# ── one failure, one entry ─────────────────────────────────────────────────────────────────────

def _plivo(monkeypatch, handler, timeout=5.0):
    """The real batch speech request against a local server that stands in for the telephony vendor."""
    from types import SimpleNamespace

    from aiohttp import web

    from app import plivo_tts as pt
    monkeypatch.setattr(vf, "_external", lambda host: True)
    monkeypatch.setattr(vf, "integrated", lambda host: host == "127.0.0.1")
    monkeypatch.setattr(vf, "_vendor_name", lambda host: "api.plivo.com")
    monkeypatch.setattr(pt, "plivo_credentials", lambda: ("MAFAKE1234567890ABCD", "t"))

    async def run():
        app = web.Application()
        app.router.add_route("*", "/{path:.*}", handler)
        runner = web.AppRunner(app)
        await runner.setup()
        site = web.TCPSite(runner, "127.0.0.1", 0)
        await site.start()
        port = site._server.sockets[0].getsockname()[1]
        monkeypatch.setattr(pt, "get_settings", lambda: SimpleNamespace(
            plivo_tts_http_url=f"http://127.0.0.1:{port}", plivo_tts_dictionary=""))
        try:
            return await pt.plivo_tts_bytes("Namaste Asha Devi, Sitapur se?", "meera", timeout_secs=timeout)
        finally:
            await runner.cleanup()
    return asyncio.run(run())


def test_one_refused_plivo_request_is_one_entry(monkeypatch):
    from aiohttp import web

    async def refuse(request):
        said = (await request.json())["text"]
        return web.json_response({"error": {"code": "invalid_request", "message": f"cannot synthesize: {said}"}}, status=400)
    assert _plivo(monkeypatch, refuse) is None
    entry, = vf.recent()
    assert (entry["httpStatus"], entry["operation"]) == (400, "POST /v1/Account")
    assert entry["reason"] == "invalid_request: cannot synthesize: …?"
    assert "Asha" not in repr(entry) and "Sitapur" not in repr(entry) and "MAFAKE" not in repr(entry)


def test_a_plivo_refusal_without_a_code_gets_the_text_of_the_explicit_report(monkeypatch):
    from aiohttp import web

    async def refuse(request):
        return web.Response(text="upstream service unavailable", status=503)
    assert _plivo(monkeypatch, refuse) is None
    entry, = vf.recent()
    assert entry["httpStatus"] == 503 and entry["reason"] == "HTTP 503: upstream service unavailable"


def test_a_plivo_timeout_and_a_broken_answer_are_one_entry_each(monkeypatch):
    from aiohttp import web

    async def slow(request):
        await asyncio.sleep(0.6)
        return web.Response()

    async def broken(request):          # 200, and then the answer breaks off: no HTTP failure to see
        response = web.StreamResponse(headers={"Content-Length": "100"})
        await response.prepare(request)
        await response.write(b"RIFF")
        request.transport.close()
        return response
    assert _plivo(monkeypatch, slow, timeout=0.2) is None
    entry, = vf.recent()
    assert entry["httpStatus"] is None and "TimeoutError" in entry["reason"]
    # A failure without an answer is not taken for the refusal just before it, or the reverse.
    vf._record_url("POST", "http://127.0.0.1/v1/x", 503, None)
    _reset_events_only_timeouts()
    assert _plivo(monkeypatch, broken) is None
    assert len(vf.recent()) == 3 and vf.recent()[-1]["reason"].startswith("ClientPayloadError")
    assert vf.recent()[1]["reason"] is None


def _reset_events_only_timeouts():
    kept = [e for e in vf._http_events if e[3] is not None]
    vf._http_events.clear()
    vf._http_events.extend(kept)


def test_an_explicit_report_with_no_http_entry_is_kept():
    assert vf.record("api.plivo.com", "TTS", reason="HTTP 400: no", http_seen=400)
    vf._record_url("POST", CHAT, 400, None)
    assert vf.record("api.plivo.com", "TTS", reason="HTTP 400: no", http_seen=400)      # another vendor's
    assert len(vf.recent()) == 3


def test_a_key_refusal_always_gives_its_own_entry(monkeypatch):
    """The daily counts of these rows are watched: each keeps its entry and its "key 2"."""
    from app import providers as pv
    monkeypatch.setenv("NAVANA_API_KEY", "nk_one,nk_two")
    monkeypatch.setenv("SARVAM_API_KEY", "k_one")
    pv.get_settings.cache_clear()
    vf._record_url("POST", "https://tts.navana.ai/v1/tts", 402, None)
    vf._record_url("POST", CHAT, 402, None)
    navana, sarvam = pv.NavanaKeyPool(), pv.SarvamKeyPool()
    for _ in range(3):
        navana.refused("nk_two", navana.BAD_KEY_SECS)
        navana.refused("nk_two")
        sarvam.refused(0, "credits")
    pv.get_settings.cache_clear()
    kept = vf.recent()
    assert len(kept) == 11 and [e["reason"] for e in kept[:2]] == [None, None]
    assert [e["operation"] for e in kept[2:5]] == ["key 2", "key 2", "STT stream, key 1"]
    assert [e["reason"] for e in kept[2:5]] == [
        "Key refused: invalid, revoked or out of credit", "Refused for capacity: too many sockets on this key",
        'Out of credits: Sarvam said "Credits exhausted" (socket close 1003)']
