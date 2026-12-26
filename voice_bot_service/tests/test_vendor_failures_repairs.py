"""What two later checks of the failed-call list found, case by case. All names, numbers, addresses
and keys here are invented."""
import asyncio
import json

import pytest

from app import vendor_failures as vf
from tests.test_vendor_failures_diagnosis import _OUT_OF_CREDITS, _QUOTA_GONE, _plivo, _push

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


def _coded(text, form):
    return "".join(form.format(ord(c)) for c in text)


# ── what must go ───────────────────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("form", ["&#x{:x};", "&#x{:X}", "&#{};", "&amp;#x{:x};", "&amp;amp;#{};", "\\u0026#x{:x};"])
@pytest.mark.parametrize("said", ["हरीश", "Usha", "९८७६५४३२१०", "9876543210"])
def test_a_text_in_the_character_codes_of_a_web_page_is_read_before_it_is_judged(form, said):
    """A mail shows "&#x939;" as the letter it stands for."""
    assert vf.clean_reason("text not supported: " + _coded(said, form)) == "text not supported: …"


@pytest.mark.parametrize("text, kept", [
    # Spelt, letter by letter. One letter alone is no word either.
    ("the name is A S H A, S-H-A-H", "the name is …"), ("A_S_H_A", "…"), ("A.S.H.A", "…"), ("s/h/a/h", "…"),
    ("A for x, S for x", "A for … for …"), ("9-h-8-h-7", "…"), ("a-s", "…"),
    ("is U M A or", "is … or"), ("a939 failed", "… failed"), ("x-key-a", "…"), ("x-939", "…"),
    # First names that are error words too, as a name is written.
    ("Max will call", "… will call"), ("Will and MAX", "… and …"), ("is Long. Gemma", "is …"),
    ("max 5 sockets, will retry", "max 5 sockets, will retry"), ("Max retries exceeded", "Max retries exceeded"),
    # Words of the calls.
    ("your seat is reserved", "your … is reserved"), ("Seat budget exhausted", "Seat budget exhausted"),
    ("the application was accepted", "the … was …"), ("application/json is not supported", "application/json is not supported"),
    # Halves of a phone number.
    ("call on 98127 and 03465", "call on …"), ("HTTP 400: 98127<br>03465", "HTTP 400: …"),
    ("HTTP 402: 981270 and 3465", "HTTP 402: …"), ("aiohttp 98127 and 03465", "aiohttp …"), ("HTTP 98127 and 03465", "HTTP …"),
    ("on 98127 or then 03465 please", "on … please"), ("98127</b> <b>03465", "…"), ("9876: 543210", "…"),
    ("9876; 543210", "…"), ("98127<br><br><br>03465", "…"), ("on 98765: 432 or", "on … or"), ("http 412 and 3456 and 789", "http …"),
    ("error123error4567", "…"), ("9876 x 5432 x 10", "…"), ("9s 8s 7s 6s 5s 4s 3s 2s 1s 0s", "…"), ("x987 x654 x321 x0", "…"),
    ("x939", "…"), ("0x939", "…"),
    ("HTTP 400: to 919876543210 and 5", "HTTP 400: to … and 5"),
    # Seven digits in neighbouring numbers are too many, six are not.
    ("on 9876 543 or", "on … or"), ("on 022 1234 56 or", "on … or"), ("on 123 4567 or", "on … or"),
    ("on 98765 432 or", "on … or"), ("on 9876 54 or", "on 9876 54 or"), ("id 1234567", "id …"), ("id-1234-567", "id-…"),
    ("id_123_456_7", "id_…"),
    # A name glued to a known word.
    ("AshaError", "…"), ("RampurException", "…"), ("ErrorAsha failed", "… failed"),
    # Codes, keys and ids in letters only.
    ("asha_devi", "…"), ("ASHA_DEVI", "…"), ("mera_naam_asha_devi_hai_rampur_se", "…"), ("asha_devi_error", "…"), ("asha_error", "…"), ("pk_model_error", "…"),
    ("seat_" + "frobnicated" * 2 + "_error", "…"), ("frob_" + "error_" * 10 + "error", "…"),
    ("host asha.example.com failed", "host … failed"),
    ("key fqztlwxb_vnrypqsm", "key …"), ("gsk" + "_fqztlwxbvnrypq", "…"), ("hf" + "_abcdefghijklmnop", "…"),
    ("req_xkqjzmwp", "…"), ("[ws-12d34d5d] failed", "[…] failed"), ("hi_en_ashadevi", "…"),
    # Only the vendor's own part of a host.
    ("host asha-devi.sitapur.smallest.ai failed", "host smallest.ai failed"),
    ("https://sk-" + "madeup.api.sarvam.ai/x failed", "https://api.sarvam.ai/… failed"),
    ("wss://waves-api.smallest.ai:443 failed", "wss://waves-api.smallest.ai:443 failed"),
    ("asia-south1-aiplatform.googleapis.com", "asia-south1-aiplatform.googleapis.com"),
    ("asha-aiplatform.googleapis.com", "aiplatform.googleapis.com"),
    # Quotes.
    ("said ‘Asha failed’ again", "said … again"), ("it isn't Asha's failed", "it isn't … failed"),
])
def test_what_must_go_goes_and_the_rest_stays(text, kept):
    assert vf.clean_reason(text) == kept
    assert vf.clean_reason(kept) == kept


@pytest.mark.parametrize("text, kept", [
    ("Yes this is Usha Nair from Ottapalam, my cousin will reach you at 9812703465 regarding hostel", "… this is … from …"),
    ("text not supported: Usha Nair Kollam please call again after 5 days", "text not supported: …"),
    ("Please call again. Usha Nair Ottapalam Kollam", "…"),
    ("Usha Nair Ottapalam Kollam at the seat_budget_exhausted_error for you", "… seat_budget_exhausted_error …"),
    ("Usha Nair will reach you", "…"),
    # Counted from the first unknown word to the end, and in each clause by itself.
    ("text: Usha, Nair (will reach you) Kollam", "text: … (…) …"),
    ("frob is not a valid value for the model, the request was not sent and the connection was closed: Usha Nair will reach you",
     "… is not a valid value for the model, the request was not sent and the connection was closed: …"),
    ("Usha Nair Ottapalam is not supported for this model", "… is not supported for this model"),
    ("Speaker 'frob' is not available for this account", "Speaker … is not available for this account"),
])
def test_where_most_of_a_text_is_unknown_no_piece_of_a_sentence_stays(text, kept):
    assert vf.clean_reason(text) == kept


def test_a_number_cut_at_the_limit_leaves_no_half_behind():
    """2,000 characters are looked at. "98127 and" may be the start of "98127 and 03465"."""
    for tail in ("98127 and 03465", "98127 and 03465 please call"):
        for n in range(1960, 2001):
            assert "9812" not in vf.clean_reason(("the " * 600)[:n - n % 4] + tail + " the" * 100)
            assert "9812" not in vf.clean_reason("नाम " * (n // 4) + tail + " the" * 100)


@pytest.mark.parametrize("answer, kept", [
    ({"last_updated_phone": 1987654321}, {"last_updated_phone": {"digits": 10}}),
    ({"created_at": 1735123456, "retry_after": 1735123456}, {"created_at": 1735123456, "retry_after": 1735123456}),
    ({"text": ["98127", "03465"]}, {"text": [{"digits": 5}, {"digits": 5}]}),
    ({"text": [9, 8, 1, 2, 7, 0, 3]}, {"text": [{"digits": 1}] * 7}),
    ({"errors": [400, "402"], "text": "98127"}, {"errors": [400, "402"], "text": "98127"}),
    ({"asha_devi": 1, "k" * 61: 1, "a" * 61: 1, "error_" * 11 + "error": 1}, {"<other fields>": 4}),
])
def test_an_answer_holds_no_number_in_pieces_and_no_name_as_a_key(answer, kept):
    assert vf.body_summary(json.dumps(answer)) == kept


def test_a_very_wide_answer_is_walked_only_as_far_as_an_entry_can_hold():
    budget = vf._Budget({})
    vf._walk([[["no"] * 20] * 20] * 20, 6, budget)
    assert vf._Budget({}).values - budget.values < 500


# ── what must stay ─────────────────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("text", [
    "WebSocketDisconnect", "WebSocketException", "IndexError: list index out of range", "504 Deadline Exceeded",
    "DeadlineExceeded", "AioRpcError", "ConnectionAbortedError",
    "Error code: 404 - {'error': {'message': 'The model gemma4 is not found', 'code': 'not_found_error'}}",
    "Error code: 400 - {'error': {'message': \"This model's maximum context length is 8192 tokens. However, your messages "
    "resulted in 9120 tokens.\", 'code': 'context_length_exceeded'}}",
    "Error code: 402 - {'error': {'message': 'This request requires more credits, or fewer max_tokens. You requested up to "
    "300 tokens, but can only afford 210.'}}",
    "Error code: 429 - {'error': {'message': 'You have exceeded your rate limit of 60 requests per minute for model sarvam-m. "
    "Please slow down.'}}",
    "Response payload is not completed: <TransferEncodingError: 400, message='Not enough data to satisfy transfer length header.'>",
    "quota exceeded at 5/hr", "quota exceeded, 10 RPD", "quota exceeded per 5 hrs", "CUDA out of memory",
    "Failed to process the request(s) for model", "raise ValueError(x)", "timed out after 10 s", "sarvam-105b is not available",
    "model bulbul:v3 is not compatible", "missing x-api-key header", "limit 20000, used 19999, requested 10500",
    "limit 10000, used 12000 of 50000", "retry in 7m12s", "limit is 5/s",
    "The server doesn't accept users' requests",
])
def test_an_ordinary_failure_reads_as_the_vendor_wrote_it(text):
    assert vf.clean_reason(text) == text


@pytest.mark.parametrize("said", [
    "Your account is not active, please check your billing details on our website.",
    "You exceeded your current quota, please check your plan and billing details.", "Quota exceeded for this month",
    "You have reached your specified API usage limits", "No credits available.", "Your credit balance is too low",
])
@pytest.mark.parametrize("quote", ["'", '"'])
def test_the_alert_sees_an_empty_account_inside_the_client_librarys_text(said, quote):
    """A streamed refusal reaches the reason only as "Error code: 429 - {'error': {'message': '...'}}"."""
    reason = vf.clean_reason(f"Error code: 429 - {{'error': {{'message': {quote}{said}{quote}, 'type': None}}}}")
    assert _OUT_OF_CREDITS.search(reason) or _QUOTA_GONE.search(reason), reason


@pytest.mark.parametrize("url, operation", [
    ("https://api.sarvam.ai/text-to-speech", "POST /text-to-speech"),
    ("https://api.sarvam.ai/speech-to-text", "POST /speech-to-text"),
    ("https://api.sarvam.ai/speech-to-text-translate", "POST /speech-to-text-translate"),
    ("https://api.sarvam.ai/v1/chat/completions", "POST /v1/chat"),
    ("https://api.deepgram.com/v1/listen", "POST /v1/listen"),
    ("https://tts.navana.ai/tts/bytes", "POST /tts/bytes"),
    ("https://silk-api.rumik.ai/v1/tts/ws-connect", "POST /v1/tts"),
    ("https://api.smallest.ai/waves/v1/tts/live", "POST /waves/v1"),
    ("https://api.plivo.com/v1/Account/MAFAKE1234567890ABCD/TTS/", "POST /v1/Account"),
    ("https://openrouter.ai/api/v1/chat/completions", "POST /api/v1"),
    ("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "POST /v1beta/openai"),
    ("https://aiplatform.googleapis.com/v1/projects/some-project/x", "POST /v1/projects"),
])
def test_the_operation_says_what_was_called(url, operation):
    vf._record_url("POST", url, 400, None)
    assert vf.recent()[-1]["operation"] == operation


# ── one failure, one entry, the right reason ───────────────────────────────────────────────────

def test_a_speech_error_does_not_become_the_reason_of_a_refused_model_request():
    vf._record_url("POST", CHAT, 402, None)
    _push("SarvamSTTService", "Error sending audio to Sarvam: no close frame received or sent")
    assert [e["reason"] for e in vf.recent()] == [None]          # still one failure seen twice: not a second entry
    _push("SarvamLLMService", "Error code: 402 credits exhausted")
    assert [e["reason"] for e in vf.recent()] == ["Error code: 402 credits exhausted"]
    _reset()
    vf._record_url("POST", "https://api.sarvam.ai/text-to-speech", 500, None)
    _push("SarvamLLMService", "model overloaded")
    assert vf.recent()[-1]["reason"] is None
    _push("SarvamTTSService", "internal error")
    assert [e["reason"] for e in vf.recent()] == ["internal error"]


def test_a_plivo_refusal_whose_text_never_comes_is_one_entry(monkeypatch):
    from aiohttp import web

    async def stalls(request):
        response = web.StreamResponse(status=503, headers={"Content-Length": "100"})
        await response.prepare(request)
        await response.write(b"up")
        await asyncio.sleep(0.6)
        return response
    assert _plivo(monkeypatch, stalls, timeout=0.2) is None
    entry, = vf.recent()
    assert entry["httpStatus"] == 503 and "TimeoutError" in entry["reason"]


@pytest.mark.parametrize("pad", range(8))
def test_a_plivo_refusal_is_cleaned_before_it_is_cut(monkeypatch, pad):
    """The first 300 characters of the answer used to be cut out first: "98127" was left of a number."""
    from aiohttp import web

    async def refuse(request):
        return web.Response(text="नमस्ते " * 41 + "x" * pad + " 9812703465 ko call karo", status=400)
    assert _plivo(monkeypatch, refuse) is None
    entry, = vf.recent()
    assert entry["reason"].startswith("HTTP 400: …") and "98" not in entry["reason"]


def test_an_error_that_passes_two_services_is_one_entry():
    from pipecat.frames.frames import ErrorFrame
    from pipecat.processors.frame_processor import FrameProcessor
    from pipecat.services.ai_service import AIService
    frame = ErrorFrame(error="socket closed")
    for name in ("SarvamSTTService", "SmallestTTSService", "SmallestTTSService"):
        try:
            asyncio.run(FrameProcessor.push_frame(object.__new__(type(name, (AIService,), {})), frame))
        except Exception:  # the bare object has no pipeline; only the record matters
            pass
    assert [e["vendor"] for e in vf.recent()] == ["api.sarvam.ai"]


def test_an_answer_read_later_does_not_replace_a_reason():
    entry_id = vf._record_url("POST", CHAT, 402, None)
    vf._add_answer(entry_id, '{"message": "Invalid voice"}')
    vf._add_answer(entry_id, '{"message": "Invalid key"}')
    entry, = vf.recent()
    assert entry["reason"] == "Invalid voice" and entry["response"]["body"] == {"message": "Invalid key"}


# ── the two ends of "a time" ───────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("answer, kept", [
    ({"created": 1234567890}, {"created": {"digits": 10}}),                 # 2009: before any time this service met
    ({"created": 1483228799}, {"created": {"digits": 10}}),
    ({"created": 1483228800}, {"created": 1483228800}),                     # 1 Jan 2017
    ({"expires_at": 2524607999}, {"expires_at": 2524607999}),
    ({"expires_at": 2524608000}, {"expires_at": {"digits": 10}}),           # 1 Jan 2050
    ({"created": 1234567890123}, {"created": {"digits": 13}}),              # the same in milliseconds
    ({"created": 1735123456789}, {"created": 1735123456789}),
])
def test_a_time_is_kept_by_value_only_inside_the_years_it_can_be(answer, kept):
    assert vf.body_summary(json.dumps(answer)) == kept
