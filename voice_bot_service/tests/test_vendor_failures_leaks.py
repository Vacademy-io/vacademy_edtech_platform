"""Nothing that was said, and no number, address, name or key, gets into a failed-call entry.

The list is public (GET /health needs no sign-in), stored for good and quoted in alert mails. Eighty-
four made-up sentences, each holding a name, a town, a phone number, an address and a key, go
through every way a text can reach an entry; what is served afterwards must hold no part of them.
All names, numbers, addresses and keys here are invented."""
import asyncio
import collections
import json
import re
from urllib.parse import quote

import aiohttp
import httpx
import pytest

from app import vendor_failures as vf

URL = "https://api.sarvam.ai/v1/chat/completions"


@pytest.fixture(autouse=True)
def fresh(monkeypatch):
    _reset()
    vf.install()
    yield
    _reset()


def _reset():
    vf._kept.clear()
    vf._http_events.clear()
    vf._last_http.clear()


# ── made-up sentences ──────────────────────────────────────────────────────────────────────────

NAMES = ["Asha Devi", "Ravi Kumar", "Meena Joshi", "Imran Qureshi", "Lakshmi Iyer", "Gurpreet Gill",
         "Zoya Sheikh", "Tarun Bhatt"]
TOWNS = ["Sitapur", "Rampur", "Hoshangabad", "Bhilwara", "Karimnagar", "Dhanbad"]
NUMBERS = ["9876543210", "8123456709", "7098123456", "6351827409"]
DEVANAGARI = str.maketrans("0123456789", "०१२३४५६७८९")
FORMS = [
    lambda n: n,
    lambda n: f"+91{n}.",
    lambda n: f"{n[:5]} {n[5:]}",
    lambda n: f"{n[:5]}-{n[5:]}",
    lambda n: f"{n[:3]}-{n[3:6]}-{n[6:]}",
    lambda n: f"({n[:3]}) {n[3:6]}-{n[6:]}",
    lambda n: f"{n[:3]}.{n[3:6]}.{n[6:]}",
    lambda n: " ".join(n),
    lambda n: ", ".join(n),
    lambda n: f"+91 ({n[:5]}) {n[5:]}",
    lambda n: f"0-{n[:5]}-{n[5:]}",
    lambda n: n.translate(DEVANAGARI),
    lambda n: f"{n[:5].translate(DEVANAGARI)} {n[5:]}",
    lambda n: f"ph{n}ko",
    lambda n: f"to:{n}:",
    lambda n: " ".join(n[i:i + 2] for i in range(0, 10, 2)),
    lambda n: f"{n[:5]}/{n[5:]}",
    lambda n: f"{n[:5]} aur {n[5:]}",
    lambda n: f"sip:91{n}@voip.invalid",
    lambda n: f"{n[:4]} {n[4:7]} {n[7:]}",
    lambda n: f"{n[:5]} and {n[5:]}",
    lambda n: f"{n[:3]} then the {n[3:6]} then the {n[6:]}",
    lambda n: f"{n[:5]}<br>{n[5:]}",
    lambda n: f"{n[:4]}: {n[4:]}",
    lambda n: " ".join(f"{c}s" for c in n),
    lambda n: "".join(f"&#{ord(c)};" for c in n),
    lambda n: "".join(f"&#x{ord(c):x};" for c in n),
    lambda n: "".join(f"&amp;#x{ord(c.translate(DEVANAGARI)):X};" for c in n[:5]) + f" {n[5:]}",
]
SENTENCES = [
    "मेरा नाम {name} है, मैं {town} से हूँ, नंबर {number} है, मेल {mail} है, कोड {key} है",
    "मुझे BCA में admission लेना है, {name}, {town}, {number}, {mail}, {key}",
    "Mera naam {name} hai, {town} se bol raha hoon, number {number} likh lijiye, mail {mail} aur code {key}",
    "Haan ji {name} bol rahi hoon {town} wali, fees kitni hai batao, {number} pe bhej do ya {mail} par, {key}",
    "Hello, this is {name} calling from {town}, reach my brother on {number} or {mail}, passcode {key} thanks",
    "Namaste {name} ji, {town} campus mein aapka swagat hai, {number} note kijiye, {mail}, {key}",
    "Sir, {name} wants hostel fees for {town}, WhatsApp {number}, write {mail}, ref {key}, नमस्ते",
    "You are {name} from {town} Institute. Persuade parents about admission; phone {number}, inbox {mail}, {key}",
    "Yes this is {name} from {town}, my cousin will reach you at {number} regarding hostel, {mail}, {key}",
    "{name} here, please call my father again, {number}, {town}, {mail}, uncle said it is not open, {key}",
    "Tell {name} of {town} that the last bus was late, {number} or {mail}, grandmother has to be there, {key}",
    "{name} wants to go home. Do not call us again after today, {town}, {number}, {mail}, thanks brother, {key}",
]


def _said(i):
    name, town = NAMES[i % len(NAMES)], TOWNS[i % len(TOWNS)]
    number = NUMBERS[i % len(NUMBERS)]
    mail = f"{name.lower().replace(' ', '.')}{10 + i}@mail{town.lower()}.qzx"
    key = ["sk_" + "fakeQ7w8E9r0T1y2", "nk-" + "Zx9Cv8Bn7Mm6Lk5J", "AI" + "zaFake0Pq1Rs2Tu3Vw", "fakeabcd" + "EFGHijklMNOP"][i % 4]
    text = SENTENCES[i % len(SENTENCES)].format(name=name, town=town, number=FORMS[i % len(FORMS)](number),
                                                mail=mail, key=key)
    return {"text": text, "name": name, "town": town, "number": number, "mail": mail, "key": key}


SAID = [_said(i) for i in range(84)]


def _words(text):
    return [w.strip(".,;:!?()'\"") for w in text.split() if w.strip(".,;:!?()'\"")]


def _served():
    entries = [{k: v for k, v in e.items() if k not in ("id", "at")} for e in vf.recent()]
    return json.dumps(entries, ensure_ascii=False)


def _nothing_of(said, served):
    low = served.lower()
    for word in (*said["name"].split(), said["town"]):
        assert word.lower() not in low, (word, served)
    digits = served.translate({ord(c): str(i) for i, c in enumerate("०१२३४५६७८९")})
    for i in range(6):
        assert said["number"][i:i + 5] not in digits, served
    assert re.search(r"(?:\d\W{0,3}){7}", re.sub(r'"(?:chars|digits|items|fields|text_chars)": \d+', "", digits)) is None, served
    assert "@" not in served
    for piece in re.split(r"[@.]", said["mail"]):
        assert piece.lower() not in low, (piece, served)
    for i in range(len(said["key"]) - 7):
        assert said["key"][i:i + 8] not in served, served
    words = _words(said["text"])
    unknown = sum(1 for w in words if vf.clean_reason(w) != w)
    if unknown >= 0.4 * len(words):
        shown = " ".join(_words(served)).lower()
        for i in range(len(words) - 2):
            three = " ".join(words[i:i + 3]).lower()
            assert f" {three} " not in f" {shown} ", (three, served)


# ── every door a text can come in by ───────────────────────────────────────────────────────────

def _answer(body):
    vf._record_url("POST", URL, 422, None, None, body if isinstance(body, (str, bytes)) else json.dumps(body))


def _nested(value, depth):
    for key in ("error", "details", "data", "message", "input")[:depth]:
        value = {key: value}
    return value


def _httpx_raises(said):
    def handler(request):
        raise httpx.ConnectError(said)
    with httpx.Client(transport=httpx.MockTransport(handler)) as client, pytest.raises(httpx.ConnectError):
        client.post(URL, json={"model": "m", "messages": [{"role": said, "content": said}]})


def _httpx_answers(said, stream=False, **answer):
    def handler(request):
        return httpx.Response(400, **answer)

    async def run():
        async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
            request = client.build_request("POST", URL, json={"model": "m", "text": said, "messages": [{"content": said}]})
            await (await client.send(request, stream=stream)).aread()
    asyncio.run(run())


def _aiohttp_raises(said):
    class Broken(aiohttp.TCPConnector):
        async def connect(self, *args, **kwargs):
            raise aiohttp.ClientConnectionError(said)

    async def run():
        async with aiohttp.ClientSession(connector=Broken()) as session:
            with pytest.raises(aiohttp.ClientConnectionError):
                await session.post(URL, data=said)
    asyncio.run(run())


def _pipeline(said, name="PlivoTTSService", prefix="Plivo TTS error: invalid_request: text not supported: "):
    from pipecat.frames.frames import ErrorFrame
    from pipecat.processors.frame_processor import FrameProcessor
    from pipecat.services.ai_service import AIService
    service = object.__new__(type(name, (AIService,), {}))
    try:
        asyncio.run(FrameProcessor.push_frame(service, ErrorFrame(error=prefix + said)))
    except Exception:  # the bare object has no pipeline; only the record matters
        pass


def _pipeline_fills_the_http_entry(said):
    vf._record_url("POST", URL, 429, None)
    _pipeline(said, "SarvamLLMService", "Error during completion: ")


DOORS = {
    **{f"answer field, depth {d}": (lambda t, d=d: _answer(_nested(t, d))) for d in range(1, 6)},
    "answer key": lambda t: _answer({"error": {t: "invalid", "message": "no"}}),
    "answer list item": lambda t: _answer({"errors": ["bad", t, [t]]}),
    "validation error": lambda t: _answer({"detail": [{"type": "value_error", "loc": ["body", t], "msg": t,
                                                       "input": [{"role": "user", "content": t}]}]}),
    "flagged input": lambda t: _answer({"error": {"code": 403, "message": "Input was flagged",
                                                  "metadata": {"flagged_input": t}}}),
    "error string": lambda t: _answer({"error": f"text not supported: {t}"}),
    "error code": lambda t: _answer({"error": {"code": t, "type": t, "status": t, "message": t}}),
    "quoted in a message": lambda t: _answer({"error": {"message": f'Sentence starting with: "{t}" is too long.'}}),
    "answer inside an answer": lambda t: _answer({"error": {"message": json.dumps({"error": {"input": t}})}}),
    "answer inside an answer, printed": lambda t: _answer({"message": repr({"error": repr({"input": t})})}),
    "plain text answer": lambda t: _answer(f"cannot synthesize: {t}"),
    "html answer": lambda t: _answer(f"<html><body><h1>400 Bad Request</h1><pre>text={t}</pre></body></html>"),
    "cut answer": lambda t: _answer(json.dumps({"error": {"input": t}}, ensure_ascii=False)[:-4]),
    "cut answer, escaped": lambda t: _answer(json.dumps({"error": {"input": t}})[:-4]),
    "bare JSON string": lambda t: _answer(json.dumps(t)),
    "answer in bytes": lambda t: _answer(json.dumps({"message": t}, ensure_ascii=False).encode()),
    "very long answer": lambda t: _answer(json.dumps({"message": (t + " ") * 4000})),
    "long string in an answer": lambda t: _answer({"message": "x " * 940 + t + " y" * 900}),
    "request sent": lambda t: vf._record_url("POST", URL, 400, None, json.dumps(
        {"model": "m", "text": t, "inputs": [t], "messages": [{"role": t, "content": t}]})),
    "setting value": lambda t: vf._record_url("POST", URL, 400, None, json.dumps(
        {"model": t, "voice": t, "extra_body": {"google": {"thinking_config": {"note": t}}}})),
    "setting key": lambda t: vf._record_url("POST", URL, 400, None, json.dumps({t: 1, "response_format": {t: 1}})),
    "request not JSON": lambda t: vf._record_url("POST", URL, 400, None, t),
    "path segment": lambda t: vf._record_url("POST", f"https://api.sarvam.ai/lead/{t}/audio", 400, None),
    "path segment, encoded": lambda t: vf._record_url("POST", f"https://api.sarvam.ai/{quote(t)}", 400, None),
    "query name and value": lambda t: vf._record_url("GET", f"{URL}?{t}=1&q={t}&{t}", 400, None),
    "query, encoded": lambda t: vf._record_url("GET", f"{URL}?{quote(t)}=1&q={quote(t)}", 400, None),
    "exception": lambda t: vf._record_url("POST", URL, None, ValueError(t), json.dumps({"text": t})),
    "exception class": lambda t: vf._record_url("POST", URL, None, type(t, (Exception,), {})()),
    "method": lambda t: vf._record_url(t, URL, 400, None),
    "httpx exception": _httpx_raises,
    "httpx answer": lambda t: _httpx_answers(t, json={"message": t}),
    "httpx streamed answer": lambda t: _httpx_answers(t, stream=True, json={"message": t}),
    "httpx status phrase": lambda t: _httpx_answers(t, extensions={"reason_phrase": t.encode()}),
    "aiohttp exception": _aiohttp_raises,
    "pipeline error": _pipeline,
    "pipeline error, whole vendor message": lambda t: _pipeline(
        str({"status": "error", "errors": [{"path": ["text"], "received": t}]}), "SmallestTTSService", "Smallest TTS error: "),
    "pipeline error after a streamed refusal": _pipeline_fills_the_http_entry,
    "reason": lambda t: vf.record("api.sarvam.ai", "TTS", reason=t),
    "reason, cleaned by the caller": lambda t: vf.record("api.sarvam.ai", "TTS", reason=vf.clean_reason(f"ValueError: {t}")),
    "reason, a dict": lambda t: vf.record("api.sarvam.ai", "TTS", reason={"input": t}),
    "operation": lambda t: vf.record("api.sarvam.ai", t, reason="no"),
    "vendor": lambda t: vf.record(t, "TTS", reason="no"),
    "status argument": lambda t: vf.record("api.sarvam.ai", "TTS", http_status=t),
    "request argument": lambda t: vf.record("api.sarvam.ai", "TTS", request={"body": {"text": t, t: 1}}),
    "response argument": lambda t: vf.record("api.sarvam.ai", "TTS", response={"error": t, "body": [t]}),
}


@pytest.mark.parametrize("door", list(DOORS))
def test_nothing_that_was_said_gets_through(door):
    for said in SAID:
        _reset()
        DOORS[door](said["text"])
        assert len(vf.recent()) == 1, "the failure itself must be kept"
        _nothing_of(said, _served())


@pytest.mark.parametrize("form", range(len(FORMS)))
@pytest.mark.parametrize("number", NUMBERS)
def test_no_way_to_write_a_phone_number_gets_through(form, number):
    written = FORMS[form](number)
    for text in (written, f"call to {written}", f"({written})", f"'{written}'", f"number {written}: invalid"):
        _reset()
        for door in ("answer field, depth 2", "answer key", "plain text answer", "setting value", "path segment",
                     "query name and value", "reason", "operation", "vendor"):
            DOORS[door](text)
        shown = _served().translate({ord(c): str(i) for i, c in enumerate("०१२३४५६७८९")})
        for i in range(6):
            assert number[i:i + 5] not in shown, (text, shown)


def test_the_real_page_shows_nothing_that_was_said_and_asks_for_no_sign_in():
    from fastapi.testclient import TestClient

    from app import main
    client = TestClient(main.app)
    for said in SAID:
        _reset()
        for door in DOORS.values():
            door(said["text"])
        answer = client.get("/voice-bot-service/health")
        assert answer.status_code == 200
        entries = answer.json()["vendorFailures"]
        assert len(entries) >= len(DOORS) - 3              # some doors are one failure seen twice
        assert '"model": "m"' in json.dumps(entries)       # ... and what helps is still there
        for entry in entries:
            entry.pop("id"), entry.pop("at")
        _nothing_of(said, json.dumps(entries, ensure_ascii=False))


# ── the reviewers' probes, one by one ──────────────────────────────────────────────────────────

FAKE_KEY = "sk-" + "fake12"
BASIC = "TUFGQUtFOm" + "Zha2V0b2tlbg=="


@pytest.mark.parametrize("text, kept", [
    ("text not supported: caller: mera naam Asha Devi hai, Rampur se, number 98765 43210.",
     "text not supported: caller: …, number …."),
    ('InvalidArgument: 400 Sentence starting with: "caller: mera naam Asha Devi hai, Rampur " is too long.',
     "InvalidArgument: 400 Sentence starting with: … is too long."),
    ("call to 9876543210.", "call to …."),
    ("number 9876543210: invalid", "number …: invalid"),
    ("to:9876543210", "to:…"),
    ("9876543210ko call", "… call"),
    ("987-654-3210", "…"),
    ("(987) 654-3210", "(…"),
    ("98765.43210", "…"),
    ("098765 43210", "…"),
    ("0-98765-43210", "…"),
    ("+91.98765.43210", "+…"),
    ("9 8 7 6 5 4 3 2 1 0", "…"),
    ("98 12 34 56 78", "…"),
    ("98765: 43210", "…"),
    ("HTTP 402: 50000 used", "HTTP 402: 50000 used"),
    ("98765 aur 43210", "…"),
    ("number is 98123-45678.", "number is …."),
    ("sip:919876543210@x", "…"),
    ("09876543210-1", "…"),
    ("write to asha.devi@example.com", "write to …"),
    ("voice-bot@some-project.iam.gserviceaccount.com is denied", "… is denied"),
    ("Project owner ravi_k+x@college.example.in must enable billing", "Project … must enable billing"),
    (f"Authorization: Basic {BASIC}", "Authorization: Basic …=="),
    (f"Incorrect API key provided: {FAKE_KEY}*****9xyz.", "Incorrect API key provided: …."),
    ("subscription key is sk_fake_1234", "subscription key is …"),
    ("unauthorised sk_fake_1234567", "unauthorised …"),
    ("account MAFAKE1234567890ABCD is suspended", "account … is suspended"),
    ("key is ab12cd34ef56gh78", "key is …"),
    ("Token shortfakekey12", "Token …"),
    ("limit resets at 1735123456", "limit resets at …"),
    ("used 12000 50000", "used …"),
    ("request req_ab12cd34 failed", "request … failed"),
    ("KeyError: 'मेरा नाम आशा है'", "KeyError: …"),
    ("मुझे failed", "… failed"),
    ("\\u092e\\u0941\\u091d\\u0947 failed", "… failed"),
    ("ph\\u0039\\u0038 call", "… call"),
    # Half of a number in Hindi digits, as JSON and as Python bytes write them.
    ("on \\u096f\\u096e\\u096d\\u096c\\u096b 43210 or", "on … or"),
    ("on \\\\u096f\\\\u096e\\\\u096d\\\\u096c\\\\u096b 43210 or", "on … or"),
    (repr("on ९८७६५ 43210 or".encode())[2:-1], "on … or"),
    ("sk_" + "live_abcdefgh is written as a code", "… is … as a code"),
    ("the api_key_abcdefgh failed", "the … failed"),
    ("bad path ASHA/devi/sitapur", "bad path …"),
    # An id made of tiny pieces that all happen to be words.
    ("job hi5en4to failed", "… failed"),
    ("code seat_frobnicated_error", "code seat_frobnicated_error"),
    ("code abcdefghijklmnopqrstu_error", "code …"),
    ("code " + "_".join(["frobnicated"] * 6), "code …"),
    ("url https://api.sarvam.ai/calls/asha failed", "url https://api.sarvam.ai/… failed"),
    ("host 98765.smallest.ai:43210 failed", "host … failed"),
    ("asha " * 300 + "timeout", "… timeout"),
    # A quoted object is looked into; a quoted sentence is all or nothing.
    ("""{'message': '{"code": 429, "message": "Resource exhausted", "input": "Asha failed"}'}""",
     """{'message': '{"code": 429, "message": "Resource exhausted", "input": …}'}"""),
    ("b'Asha failed'", "…"),
])
def test_a_text_is_kept_only_as_far_as_it_is_known(text, kept):
    assert vf.clean_reason(text) == kept
    assert vf.clean_reason(kept) == kept


def test_no_request_header_of_a_vendor_library_survives():
    """The speech vendor's library prints the headers of the REQUEST into its error."""
    text = ("Sarvam API error: headers: {'User-Agent': 'Pipecat/1.4.0 Python/3.11', 'api-subscription-key': '"
            + "sk_" + "fake_7788', 'Content-Type': 'application/json'}, status_code: 403, "
            "body: {'error': {'message': 'Invalid key', 'code': 'invalid_api_key_error'}}")
    assert vf.clean_reason(text) == ("Sarvam API error: headers: …, status_code: 403, "
                                     "body: {'error': {'message': 'Invalid key', 'code': 'invalid_api_key_error'}}")
    for text in ("429, headers=<CIMultiDictProxy('Server': 'nginx', 'Set-Cookie': 'json')> failed",
                 "Headers({'authorization': 'basic key'}) failed", 'headers = {"x-request": "json"} failed'):
        cleaned = vf.clean_reason(text)
        assert "nginx" not in cleaned and "json" not in cleaned and cleaned.endswith("failed"), cleaned


@pytest.mark.parametrize("answer, kept", [
    ({"to": 919876543210}, {"to": {"digits": 12}}),
    ({"to": 9876543210.5}, {"to": {"digits": 10}}),
    ({"to": 98765.4321}, {"to": {"digits": 9}}),
    ({"score": 0.9876543210}, {"<other fields>": 1}),
    ({"rate": 0.987654321}, {"rate": 0.9877}),
    ({"919876543210": "invalid", "code": 7}, {"code": 7, "<other fields>": 1}),
    ({"request_id": "req_ab12cd34", "name": "Ravi Kumar", "city": "Sitapur", "Asha Devi": 1},
     {"request_id": "…", "name": "…", "<other fields>": 2}),
    ({"detail": [{"type": "missing", "loc": ["body", "text"], "msg": "Field required", "input": "Asha Devi"}]},
     {"detail": [{"type": "missing", "loc": ["body", "text"], "msg": "Field required", "input": "…"}]}),
    ({"usage": {"prompt_tokens": 812}, "max_tokens": 300}, {"usage": {"prompt_tokens": 812}, "max_tokens": 300}),
    ({"limit": int("9" * 4000)}, {"limit": {"digits": 4000}}),
    ({"api_key": "sk_" + "fake_1", "token": "Zq9"}, {"api_key": "…", "token": "…"}),
    ({"X-RateLimit-Reset": 1741305600000, "created": 1735123456, "count": 1735123456},
     {"X-RateLimit-Reset": 1741305600000, "created": 1735123456, "count": {"digits": 10}}),
    # A phone number is not a time, whatever the field is called.
    ({"reset": 9876543210, "expires": 919876543210}, {"reset": {"digits": 10}, "expires": {"digits": 12}}),
    ({"ok": True, "error": False, "data": None, "limit": 60}, {"ok": True, "error": False, "data": None, "limit": 60}),
])
def test_an_answer_is_cleaned_by_what_its_values_are(answer, kept):
    assert vf.body_summary(json.dumps(answer)) == kept


def test_long_strings_are_cleaned_before_they_are_cut():
    """A key or a number that the limit cuts in two must not leave its first half behind."""
    for tail in ("sk_" + "fakeA1b2C3d4A1b2C3d4", "9812345678 ", "98123 45678 ", "asha.devi@example.com",
                 "support@example.com", "x 98123-45678"):
        for n in range(vf._LOOKED_AT // 2 - 14, vf._LOOKED_AT // 2 + 2):
            kept = vf.clean_reason("q " * n + tail + " y" * 900) + vf.clean_reason("a " * 140 + tail + " y" * n)
            assert not re.search(r"\d|fake|asha|exam|support", kept), kept
    # 300 characters of known words, cut between two of them.
    cleaned = vf.clean_reason("request " * 100)
    assert 290 < len(cleaned) <= 300 and set(cleaned.split()) == {"request"}


def test_a_cleaned_text_cleaned_again_is_the_same():
    pieces = ["'", '"', "`", "{", "}", "headers: {", "…", " ", " ", "402", "98765", "43210", ": ", "-", "_", "the",
              "key", "Asha", "नाम", "isn't", "\\n", '\\"', "\\u0939", "a@b.c", "api.sarvam.ai/x", "sk_", "b'", "“", "’",
              "3.0s", "=", "(", "hi", "\\", ",", ".", "insufficient_quota"]
    import random
    rnd = random.Random(7)
    for _ in range(4000):
        text = "".join(rnd.choice(pieces) for _ in range(rnd.randint(1, 60)))
        once = vf.clean_reason(text)
        assert vf.clean_reason(once) == once, text


# ── paths, query names, settings, vendor and operation ─────────────────────────────────────────

@pytest.mark.parametrize("path, kept", [
    ("/v1/chat/completions", "/v1/chat/completions"),
    ("/v1beta/models/gemini-2.5-flash-lite:generateContent", "/v1beta/models/gemini-2.5-flash-lite:generateContent"),
    ("/waves/v1/lightning-v3.1/get_speech", "/waves/v1/lightning-v3.1/get_speech"),
    ("/models/sarvam-105b", "/models/sarvam-105b"),
    ("/v1/text:synthesize", "/v1/text:synthesize"),
    ("/v1/Account/MAFAKE1234567890ABCD/TTS/", "/v1/Account/<id>/TTS/"),
    ("/v1/Account/MAFAKEQWERTYUIOPASDF/TTS/PronunciationDictionaries/", "/v1/Account/<id>/TTS/PronunciationDictionaries/"),
    ("/x/MAFAKEQWERTYUIOPASDF", "/x/<id>"),
    ("/v1beta1/projects/some-project/locations/asia-south1/endpoints/openapi", "/v1beta1/projects/<id>/locations/asia-south1/endpoints/openapi"),
    ("/v1/Call/919876543210/", "/v1/Call/<id>/"),
    ("/users/asha.devi@example.com/a", "/users/<id>/a"),
    ("/users/asha/a", "/users/<id>/a"),
    ("/calls/abc12345/audio", "/calls/<id>/audio"),
    ("/c/wamid:HBgMOTE5ODc2NTQz", "/c/<id>"),
    ("/c/asha:devi", "/c/<id>"),
    ("/lead/Ravi%20Kumar/x", "/lead/<id>/x"),
    ("/calls/0b1c2d3e-4f50-6172-8394-a5b6c7d8e9f0", "/calls/<id>"),
    ("/calls/deadbeef-abcd-4abc-8abc-abcdefabcdef", "/calls/<id>"),
    ("/n/987-654-321-0", "/n/<id>"),
    ("/n/ph-987-654-321-0", "/n/<id>"),
    ("/n/a-98-76-54-32-10", "/n/<id>"),
    ("/n/1234", "/n/<id>"),
    ("/n/asha-devi1", "/n/<id>"),
    ("/नमस्ते/x", "/<id>/x"),
])
def test_only_plain_operation_names_stay_in_a_path(path, kept):
    assert vf._path_without_ids(path) == kept


def test_a_path_and_its_query_are_bounded():
    kept = vf._path_without_ids("/" + "/".join(["speech"] * 40))
    assert kept.count("speech") == 12
    assert len(vf._path_without_ids("/".join(["a" * 28 + "-" + "b" * 28] * 12))) <= 300
    names = vf._query_names("&".join(f"n{'x' * (i % 20)}{chr(97 + i % 26)}=1" for i in range(500)))
    assert len(names) == 30


def test_a_query_name_is_a_name_and_not_a_value():
    assert vf._query_names("9876543210&asha=1&ph9876543210=1&model=m&bare&a b=2&n98765-43210=1&=5") == ["asha", "model"]
    assert vf._query_names("x" * 31 + "=1&" + "y" * 32 + "=1") == ["x" * 31]


@pytest.mark.parametrize("sent, kept", [
    ({"voice": "AshaDevi", "speaker": "9876543210", "language": "asha@example.com", "model": "नमस्ते।मैंआशाहूँ"},
     {"voice": "AshaDevi", "speaker": {"chars": 10}, "language": {"chars": 16}, "model": {"chars": 16}}),
    ({"speaker": "987-654-3210", "voice": "98765.43210", "model": "google/gemini-2.5-flash", "voice_id": "gpt-4o-2024-08-06"},
     {"speaker": {"chars": 12}, "voice": {"chars": 11}, "model": "google/gemini-2.5-flash", "voice_id": "gpt-4o-2024-08-06"}),
    ({"9876543210": 1, "मुझे admission": "x", "ph9876543210": 2}, {"<other fields>": 3}),
    ({"response_format": {"Asha Devi said yes": 1, "a b": 2, "type": "json_object"}},
     {"response_format": {"type": "json_object", "<other fields>": 2}}),
    ({"n": 9812345678, "seed": 7, "temperature": 0.35}, {"n": {"digits": 10}, "seed": 7, "temperature": 0.35}),
    ({"extra_body": {"google": {"thinking_config": {"thinking_budget": 512, "api_key": "x"}}}},
     {"extra_body": {"google": {"thinking_config": {"thinking_budget": 512, "api_key": "<hidden>"}}}}),
    ({"google": {"a": {"b": {"c": {"d": "flag"}}}}}, {"google": {"a": {"b": {"c": {"d": "flag"}}}}}),
    ({"thinking": {"api_key": "x"}, "password": "y"}, {"thinking": {"api_key": "<hidden>"}, "password": "<hidden>"}),
    ({"output_format": {"container": "wav", "encoding": "pcm_s16le", "sample_rate": 8000}},
     {"output_format": {"container": "wav", "encoding": "pcm_s16le", "sample_rate": 8000}}),
    ({"messages": [{"role": "Asha said yes", "content": "ab"}, {"role": ["x"], "content": None}, "z"]},
     {"messages": {"count": 3, "roles": {"other": 3}, "chars": 2}}),
    ({"messages": "Asha Devi", "k" * 41: 1}, {"messages": {"chars": 9}, "<other fields>": 1}),
    ({"model": "-asha"}, {"model": {"chars": 5}}),
])
def test_request_settings_are_names_numbers_and_flags(sent, kept):
    assert vf.request_summary(json.dumps(sent)) == kept


def test_a_request_with_very_many_fields_is_counted():
    kept = vf.request_summary(json.dumps({**{f"f{chr(97 + i // 26)}{chr(97 + i % 26)}": 1 for i in range(100)}}))
    assert len(kept) == 61 and kept["<other fields>"] == 40
    kept = vf.request_summary(json.dumps({"thinking": {f"f{chr(97 + i)}": 1 for i in range(26)}}))
    assert len(kept["thinking"]) == 21 and kept["thinking"]["<other fields>"] == 6
    everything = {s: {f"k{chr(97 + i)}": {f"j{chr(97 + q)}": "m" * 80 for q in range(20)} for i in range(20)}
                  for s in vf._REQUEST_SETTINGS}
    assert vf._dumped_bytes(vf.request_summary(json.dumps(everything))) <= vf.MAX_REQUEST_BYTES


@pytest.mark.parametrize("vendor, kept", [
    ("api.sarvam.ai", "api.sarvam.ai"), ("API.Sarvam.ai.", "api.sarvam.ai"), ("bedrock (AWS)", "bedrock (AWS)"),
    ("googleapis.com", "googleapis.com"), ("OpenAILLMService", "OpenAILLMService"), ("rumik", "rumik"),
    ("asia-south1-aiplatform.googleapis.com", "aiplatform.googleapis.com"),
    ("9876543210.smallest.ai", "smallest.ai"), ("asha.smallest.ai", "smallest.ai"),
    ("Asha Devi", "unknown"), ("asha.example.com", "unknown"), ("", "unknown"), (None, "unknown"), (7.5, "7.5"),
])
def test_a_vendor_is_a_known_host_or_a_known_label(vendor, kept):
    vf.record(vendor, "TTS", reason="no")
    assert vf.recent()[-1]["vendor"] == kept


def test_an_answer_is_bounded_in_every_direction():
    words = sorted(vf._WORDS)
    wide = {w: {k: [{"message": "no credits"} for _ in range(25)] for k in words[:5]} for w in words[:50]}
    kept = vf.body_summary(json.dumps(wide))
    assert len(json.dumps(kept, ensure_ascii=False).encode()) <= vf.MAX_BODY_CHARS
    assert kept["<other fields>"] == 10
    kept = vf.body_summary(json.dumps({"errors": ["no"] * 30}))
    assert kept["errors"] == ["no"] * 20 + [{"<other items>": 10}]
    deep = kept = vf.body_summary(json.dumps(_nested({"error": {"data": {"message": "no"}}}, 5)))
    for key in ("input", "message", "data", "details", "error"):
        deep = deep[key]
    assert deep == {"error": {"fields": 1}}
    text = json.dumps({"message": "no credits " * 30_000})
    assert vf.body_summary(text) == {"chars": len(text), "text": vf.clean_reason(text)}
    # More digits than Python turns into a number.
    assert vf.body_summary('{"limit": ' + "9" * 5000 + "}") == {"limit": {"digits": 5000}}
    text = json.dumps({"messages": ["x" * 2_100_000]})
    assert vf.request_summary(text) == {"text_chars": len(text)}
    assert vf.body_summary(b"\xff\xfe") == {"binary_bytes": 2}
    assert vf.body_summary("") is None and vf.body_summary(b"") is None and vf.body_summary("  ") is None
    assert vf.body_summary("k" * 61) == {"chars": 61, "text": "…"}


def test_the_vocabulary_holds_no_names_places_or_words_of_the_calls():
    assert all(re.fullmatch(r"[a-z]+", w) for w in vf._WORDS)
    for word in ("i me my mine we us-only asha devi kumar ravi ram dev delhi india mumbai asia south "
                 "admission course courses college school campus fee fees student students parent parents hostel exam "
                 "batch class degree hai nahi haan ji naam mera main aap kya ko ka ki se ne ja beta aur bol "
                 "one two three four five six seven eight nine ten double triple").split():
        assert word not in vf._WORDS, word
