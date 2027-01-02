"""Every failed call the voice bot makes to an outside vendor, kept briefly for admin-core.

The voice bot has no database. admin-core polls /voice-bot-service/health every 30 s; the
health body carries `vendorFailures`, the most recent failures here, and admin-core copies
each one (once, by its id) into external_api_call_log, where the platform portal lists every
failed vendor call. Without this, Sarvam's "Credits exhausted", a Smallest 401 or an LLM 429
on a live call left no record outside the pod log.

What is caught:
- every aiohttp request (Sarvam/Smallest/Navana REST, and the sessions pipecat services open,
  including websocket handshakes) that answers >= 400 or fails to connect: a trace hook added
  to every ClientSession. It never waits for an answer's body: see _install_aiohttp;
- every httpx request (the OpenAI-compatible LLM clients) that answers >= 400 or raises;
- every error a pipecat vendor service raises during a call (Sarvam, Smallest, Navana, Rumik,
  Deepgram, Google, Bedrock, the OpenAI-compatible LLMs, Edge): a websocket refused or closed
  mid-call, a gRPC or SDK error, a vendor error message. Whatever the transport, these reach
  the pipeline as an ErrorFrame, and the hook on FrameProcessor.push_frame sees each one once;
- failures outside a call or outside HTTP (Sarvam/Navana key refusals, Rumik and Smallest
  previews over websockets), recorded by the code that sees them through `record()`.

What is kept of each failure. /health answers without a sign-in, admin-core stores the entry for
good, and the alert mails quote its reason. So nothing is kept because it "looks harmless": only
what is KNOWN to be harmless is.
- vendor, operation and HTTP status; the path with every segment that is not plainly the name of an
  operation, a version, a region or a model replaced by "<id>"; the names of the query parameters;
- of the request, its SETTINGS (model, temperature, voice, language ...) and the SIZE of everything
  else. The body of a model request is the call's whole prompt and conversation;
- of the vendor's answer, its structure, flags and small numbers, and of its texts (and of every
  exception message, pipeline error and reason) only the ordinary words of error messages, vendor
  codes and small numbers: see clean_reason. Everything else in them becomes "…".
What can still show: when a vendor echoes an English sentence, those of its words that are also
error-message words ("the", "not", "call"), and a sentence made of nothing else; numbers of up to six
digits (a price, a short code), also when an answer spreads a longer number over several fields; one
word in letters as a path segment, a query name or a setting's value ("asha"), which are things we
sent and our own requests never put there. No header, credential or address is kept, and no longer
number except a time in a field named like one.

Our own hosts are skipped. Nothing here can fail a call, change what its caller sees, or stop the
health page from answering.
"""
from __future__ import annotations

import collections
import html
import http.client
import ipaddress
import itertools
import json
import logging
import math
import re
import threading
import time
import uuid
from typing import Any, Deque, Dict, List, Optional, Tuple
from urllib.parse import urlsplit

logger = logging.getLogger(__name__)

MAX_KEPT = 200
OWN_SUFFIXES = (".vacademy.io", ".svc", ".svc.cluster.local", ".internal", ".local")

_lock = threading.Lock()
_kept: Deque[Dict[str, Any]] = collections.deque(maxlen=MAX_KEPT)
_seq = itertools.count(1)
_boot = uuid.uuid4().hex[:8]
_installed = False


def _external(host: str) -> bool:
    host = (host or "").strip().lower().rstrip(".")
    if not host or host == "localhost" or "." not in host:
        return False  # a bare name is a cluster service
    if host == "vacademy.io" or host.endswith(OWN_SUFFIXES):
        return False
    try:
        ip = ipaddress.ip_address(host)
        return not (ip.is_private or ip.is_loopback or ip.is_link_local)
    except ValueError:
        return True


# The integrated vendors' domains. Only these are recorded: anything else is not a third-party
# API we integrated. Same list as ai_service/app/services/integrated_vendors.py, admin_core's
# IntegratedVendors.java and the portal's src/lib/integrated-vendors.ts.
INTEGRATED_DOMAINS = (
    "openrouter.ai", "api.isoquant.ai", "api.anthropic.com", "api.openai.com",
    "generativelanguage.googleapis.com", "aiplatform.googleapis.com", "api.parallel.ai",
    "api.sarvam.ai", "smallest.ai", "navana.ai", "rumik.ai", "deepgram.com", "api.plivo.com",
    "texttospeech.googleapis.com", "speech.googleapis.com", "speech.platform.bing.com",
    "fal.run", "fal.ai", "fal.media", "runpod.ai", "runpod.io", "spatius.ai", "api.mathpix.com",
    "api.docconverter.pro", "cloudconvert.com", "google.serper.dev", "api.pexels.com", "pixabay.com",
    "www.googleapis.com", "oauth2.googleapis.com", "meet.googleapis.com", "workspaceevents.googleapis.com",
    "api.plivo.com", "exotel.com", "exotel.in", "api.vonage.com", "api.nexmo.com", "aavtaar.ai",
    "api.razorpay.com", "api.cashfree.com", "sandbox.cashfree.com", "easebuzz.in", "api.stripe.com",
    "api.phonepe.com",
    "api-preprod.phonepe.com", "api.paypal.com", "api-m.paypal.com", "api.sandbox.paypal.com",
    "api-m.sandbox.paypal.com", "ewaypayments.com", "wati.io", "graph.facebook.com", "api.zoom.us",
    "zoom.us", "zohoapis.in", "zohoapis.com", "zoho.in", "api.cloudflare.com", "open.er-api.com",
)


# Vertex answers on one host per region. All of them are one vendor, kept under the plain name: the
# lists in admin_core and ai_service accept only that name or "<something>.<that name>".
_VERTEX_HOST = "aiplatform.googleapis.com"
_VERTEX_REGIONAL = re.compile(r"([a-z0-9-]+)-aiplatform\.googleapis\.com")


def integrated(host: str) -> bool:
    h = (host or "").strip().lower().rstrip(".")
    return bool(h) and (any(h == d or h.endswith("." + d) for d in INTEGRATED_DOMAINS)
                        or _VERTEX_REGIONAL.fullmatch(h) is not None)


# ── text that did not come from this module ─────────────────────────────────────────────────

# The words error messages are made of. A word that is not here is not shown, so a vendor's new
# word appears as "…" until it is added. Do NOT add: names of people or places, Hindi or Hinglish
# words, what the calls are about (courses, fees, admission, "application", "accepted"), number words
# ("nine eight ..." is how a phone number is said), "I", "me", "my", or a single letter but "a" (names
# are spelt: "A S H A").
_WORDS = frozenset("""
a abnormal abort aborted about accept acceptable accepts access according account accounts action active
activity add added additional address addresses afford after again against algorithm alive all allocated allow
allowed allows already also alternative an and another answer answered any app are argument arguments array as
assertion assigned async at attached attempt attempted attempts attribute audio auth authenticate
authenticated authentication authoritative authorization authorized auto automatic automatically availability
available away back backend backoff bad balance base basic be bearer because become been before begin being
between big billed billing binary bit bitrate block blocked body both bound broken browser budget buffer build
burst busy but by byte bytes cache cached call callback called caller calls can cancel canceled cancelled
cannot capacity captcha caused certificate certificates chain change changed channel channels char character
characters charge charged chars chat check choices chunk chunked chunks client clients clock close closed
closing closure cloud cluster code codec codes column command compatible complete completed completion
completions compression concurrency concurrent condition config configuration configure configured conflict
connect connected connecting connection connections connector consumed contain contains content context
continue correct corrected corrupted cost costs could count counts create created creating credential
credentials credit credited credits current currently custom daily dashboard data database day days
deactivated deadline debug decode decoding decommissioned decompression dedicated deducted default defined
delay delayed delete deleted delivered demand denied dependency depleted deployment deprecated deserialize
destination detail details detected dict dictionary did different digit directory disabled disconnect
disconnected disconnecting do docs does domain done down download dropped due duplicate duration during each
early either elapsed empty enable enabled encode encoded encoding encountered end ended endpoint endpoints
engine enough ensure entity eof equal error errors establish establishing estimated event events every exceed
exceeded exceeding exceeds except exception exceptions execute executed execution executor exhausted exist
existing exists exit expect expectation expected experiencing expiration expire expired expires expiry
extended fail failed failing fails failure failures fallback false family fast fatal few fewer field fields
file files filter first fix flagged flash flush flushed folder follow following for forbidden forced format
formats found frame frames free from full function fund funds gateway generate generated generating generation
generative get going gone got granted greater handle handling handshake hard has have having header headers
healthy high hints host hostname hour hourly hours how however hr hrs html https id identifier idle ids if
ignored illegal implement implemented import in inactive inactivity include included including incoming
incompatible incomplete incorrect index inference info information initialization initialize initialized input
insecure instance instead insufficient int integer internal interval into invalid is issuer it items iterator
json kb keep keepalive key keys kib known large last late latency later latest layer least left legal length
less limit limited limits line lines list lite live load loaded loc local localhost location locked login long
longer longest loop loudness low maintenance malformed many max maximum mb media memory message messages
metadata method methods metric metrics mid millisecond milliseconds min minute minutes misdirected mismatch
missing mode model models moderation modified module monitor month more most moved msg multi multimodal
multiple must name negative negotiates negotiation network never new no nodename nonce none nonzero nor not
null number object occurred of off ok on once online only open opened opening operand operation or
organization other our out output over overflow overload overloaded own pace page parallel param parameter
parameters params parse parsed parser parsing part partial pass passed password path pattern payload payment
peer pending per percent period permanent permanently permission permissions permitted persist persistent
phonemes ping pipe pipeline pitch plan please plus policy pong pool port post precondition prefix premature
prepaid prepayment preprocessing present preview previous process processing project projects prompt
properties property protocol protocols provide provided provider proxy public query queue queued quota quotas
raise raised raising range rate rates reach reached read reading realtime reason reasons receive received
receiving recent recharge recognition recognize recognized reconnect reconnecting reconnection record redirect
redirects reduce refer refresh refused regain region rejected related remaining remote remove removed render
renew replied report reported request requested requests require required requires reserved reset resets
resolution resolve resolved resolving resource resources respond responded response responses rest restart
restarted restarting restricted result resulted results retired retried retries retry retrying return returned
returns revoked role route rows rpd rule run runner running runtime safety said same sample samples sampling
satisfiable satisfy scheduled schema scheme script seat second seconds secret section secure security see
selected self send sender sending sent sentence sentences sequence serialization serialize server servers
service services servname session sessions set setting settings short should shutdown signature signed silence
simultaneous since single size skew slow so socket sockets something speaker specific specified specify speed
split standard start started starting starts state status still stop stopped storage store str stream streamed
streaming streams string structure stuck submitted subscription succeed succeeded success such supplied
support supported supports suspended switch switched switching sync synthesis synthesize synthesized system
task tcp temperature temporarily temporary terminated terminating termination test text than that the then
this those throttle throttled throttling through tier time timed timeout timeouts times timestamp timestamps
to token tokens too tool tools top total trace traceback transcribe transcript transcription transfer
transferred transport true truncated try trying turn type unable unauthenticated unauthorised unauthorized
unavailable under unexpected unexpectedly unhandled unhealthy unimplemented unknown unless unprocessable
unreachable unread unrecognized unreserved unsuccessful unsupported until unverified up update updated upgrade
upload upstream usage use used user users uses using valid validate validation value values variant vendor
verification verified verify version versions via violated violation voice voices wait waited waiting wallet
warm warning was web website went were what when while will with within without word words workspace write
wrong you your zero

http httpx aiohttp urllib httpcore anyio asyncio uvicorn starlette fastapi pydantic websocket websockets ws
wss ssl tls ip ipv dns rpc grpc sdk api apis url urls uri xml yaml utf ascii unicode hex uuid oauth cors cert
certs ca io os errno econnrefused econnreset etimedout epipe enotfound ehostunreach einval eai gaierror py
python java tmp nginx cloudflare haproxy gunicorn aws gcp azure bedrock google googleapis googlevertex vertex
gemini generativelanguage aiplatform texttospeech openai openaillm aillm openrouter anthropic groq deepgram
elevenlabs sarvam sarvamai smallest smallestai navana bodhi rumik silk plivo exotel pipecat triton zipvoice
lightning waves bing edge speech stt tts asr llm ai gpt synthesizer pcm wav mp khz hz mb ms sec secs mins rpm
tpm rps tps utc www com head title br style lang agent gzip deflate sse hindi english devanagari latin tamil
telugu marathi gujarati kannada bengali malayalam punjabi odia urdu hi en ta te mr gu kn pa od us language
languages xx vs re non amp ack fin ratelimit retryable aio alaw bulbul chirp cuda gemma gpu listen mulaw oom
opus pronunciation dictionaries saaras ssml translate wavenet cpu device mib
""".split())
# Words written with digits in them, and shortened words. Everything else that mixes letters and
# digits must be made of known parts.
_MIXED = frozenset("h1 h2 h3 mp3 mp4 s16le s16be f32le i16 base64 utf8 oauth2 ipv4 ipv6 x509 hs256 rs256 b64 "
                   "http2 http1 h2".split())
_CONTRACTIONS = frozenset("""isn't aren't wasn't weren't don't doesn't didn't can't couldn't won't wouldn't shouldn't
hasn't haven't hadn't mustn't you've you're you'll it's that's there's they're""".split())

# Error words that are first names too: "max 5 sockets" stays, "Max will call" does not.
_NAMES_TOO = frozenset("max will long gemma".split())
# Words shown only before the word they belong to: "Seat budget exhausted", never "your seat".
_ONLY_BEFORE = {"seat": "budget", "max": "retries"}

REASON_CHARS = 300
_LOOKED_AT = 2000
_GONE = "…"

_PLAIN = str.maketrans({**{chr(c): " " for c in (*range(1, 32), 127)}, "\0": "",
                        "“": '"', "”": '"', "„": '"', "«": '"', "»": '"', "‘": "'", "’": "'",
                        "–": "-", "—": "-", "\u00a0": " "})
# JSON or repr() text inside a text: "\n" is a space, "\"" a quote, "\u0967" a letter or a DIGIT of
# some script. It is read as that digit: hidden as it stands, it would leave the other half of its
# phone number behind.
_ESCAPED_SPACE = re.compile(r"\\{1,8}[nrt]")
_ESCAPED_LETTER = re.compile(r"\\{1,8}u([0-9a-fA-F]{4})")
_ESCAPED_BYTES = re.compile(r"(?:\\{1,8}x[0-9a-fA-F]{2})+")
_ESCAPED_OTHER = re.compile(r"\\+")
# The speech vendor's own library prints the REQUEST headers, the key among them, into its error
# text. "Pipecat" or "json" would pass as words; a header's value is never kept.
_HEADERS = re.compile(r"(?i)(headers['\"]?\s{0,4}[:=]\s{0,4})(?:<?\w{0,40}\(?\{|<?\w{0,40}\(|\[)[^})\]]*[})\]>]{0,4}")
_CHUNK = re.compile(r"[^\s\"'`<>()\[\]{},;=…]+")
# Digits with nothing but spaces and punctuation between them: "98765 43210", "(987) 654-3210",
# "9 8 7 ...". A colon and a space after a short number end the group ("HTTP 402: 50000 used"). "…" does not:
# two halves of a number stay together when the word between them is hidden.
_DIGIT_GROUP = re.compile(r"\d(?:(?:[^\w:;]|_|[:;](?:(?!\s)|(?<=\d{5}[:;])))*\d)*")
# The two halves of a phone number with a word or two between them: "98127 and 03465". Words that say
# what the next number is do not join: "limit 20000, used 19999, requested 10500". Tags ("98127<br>03465")
# and the status in "HTTP 400: 98127 and 03465" are blanked first.
_MEASURES = ("used|requested|exceeds|limit|max|maximum|remaining|available|got|received|sent|tokens?|bytes|chars"
             "|characters|ms|seconds|port|line|code|status|error|hz|total|of|per|than")
_JOINING = rf"(?<![A-Za-z])(?!(?:{_MEASURES})(?![A-Za-z]))[A-Za-z]{{1,12}}(?![A-Za-z])"
_HALVES = re.compile(rf"\d(?:[\W_]*(?:{_JOINING}[\W_]*){{0,2}}\d)*", re.IGNORECASE)
_BLANKED = re.compile(r"</?[A-Za-z]{1,10}\s?/?>|\bHTTP [1-5]\d\d(?!\d)")
# A name spelt out: "A S H A", "S-H-A-H".
_SPELT = re.compile(r"(?<![A-Za-z0-9])[A-Za-z](?:[^A-Za-z0-9…]{1,3}[A-Za-z](?![A-Za-z0-9])){2,}")
_QUOTE = re.compile(r"[\"'`]")
_TOKEN = re.compile(r"[A-Za-z0-9](?:[A-Za-z0-9_.:/+%*~$-]|'(?=[A-Za-z]))*")
_GLUE = "_.:/+%*~$-"
_SPLIT = re.compile(r"[_.:/+%*~$-]+")
_PARTS = re.compile(r"[0-9]+|[A-Za-z]+")
_HUMPS = re.compile(r"[A-Z]+(?=[A-Z][a-z])|[A-Z]?[a-z]+|[A-Z]+")
_VERSION = re.compile(r"v\d{1,2}(?:(?:alpha|beta)\d{0,2})?")     # "beta" alone is Hindi for "son"
# "34s", "1h2m3s", "5/s"; not "12d34d5d", which is a socket's id. "105b" is the size of a model.
_DURATION = re.compile(r"(?=\d)(?:\d+d)?(?:\d+h)?(?:\d+m)?(?:\d+s)?(?:\d+ms)?|\d{1,3}b")
_PER = re.compile(r"\d+/[smhd]")
_HOST_TOKEN = re.compile(r"((?:https?://|wss?://)?)([A-Za-z0-9.-]+)((?::\d{1,5})?)((?:/.*)?)")
_CODE = re.compile(r"[a-z]+(?:_[a-z]+)+|[A-Z]+(?:_[A-Z]+)+")
# "sk_live_" and what follows it is written like a code and is a key.
_KEY_PREFIXES = frozenset("sk pk rk nk ak ghp gho whsec".split())
_KEY_WORDS = frozenset("key token secret password live test bearer".split())
_LAST_NUMBER = re.compile(r"\d[\d\W_]*(?:[^\W\d_]+[\W_]*){1,2}$")
_REPEATED = re.compile(r"…(?:[\s,.;:!?*_-]*…)+")


def _run_ok(run: str) -> bool:
    """Letters and digits with nothing between them: "BodhiTTSService", "300RPM", "5xx"."""
    low = run.lower()
    if low in _WORDS or low in _MIXED or _VERSION.fullmatch(low):
        return True
    if _DURATION.fullmatch(low):
        return True
    words: List[str] = []
    for part in _PARTS.findall(run):
        if part.isdigit():
            words.append("")
        elif len(part) == 1 and part != run:
            return False                                # "x939", "9s8s": a code or a number in pieces
        elif part.lower() in _WORDS:
            words.append(part)
        else:
            humps = _HUMPS.findall(part)
            if not all(h.lower() in _WORDS for h in humps):
                return False
            words.extend(humps)
    # Many tiny pieces are an id that happens to be made of "is", "5", "v" ...
    return len(words) < 4 or any(len(w) > 2 for w in words)


def _plain_name(token: str) -> bool:
    """Rule 1: every word in it is a known word and it holds at most six digits."""
    if sum(c.isdigit() for c in token) > 6:
        return False
    if "'" in token:
        low = token.lower()
        return low in _CONTRACTIONS or (low.endswith("'s") and "'" not in low[:-2] and _plain_name(token[:-2]))
    if _PER.fullmatch(token):
        return True
    runs = [run for run in _SPLIT.split(token) if run]
    letters = [run for run in runs if len(run) == 1 and run.isalpha()]
    if letters and len(runs) > 1:
        # One letter beside a real word is part of a name ("x-api-key", "sarvam-m"); more are a spelling.
        if len(letters) > 1 or not any(len(run) > 2 and run.isalpha() for run in runs):
            return False
        runs.remove(letters[0])
    return all(_run_ok(run) for run in runs)


def _is_code(token: str) -> bool:
    """Rule 2: a vendor's error code, "insufficient_quota_error". It says WHY a call was refused,
    and nobody says an underscore. Letters only, not the beginning of a key, and most of it known
    words: "seat_frobnicated_error" is a code, "asha_devi" and "hf_abcdefghij" are not."""
    if len(token) > 60 or not _CODE.fullmatch(token):
        return False
    parts = token.lower().split("_")
    if parts[0] in _KEY_PREFIXES or any(len(p) > 16 for p in parts):
        return False
    unknown = sum(p not in _WORDS for p in parts)
    if sum(p in _WORDS and len(p) > 2 for p in parts) <= unknown:
        return False
    return not unknown or not _KEY_WORDS.intersection(parts)


def _known(token: str) -> bool:
    if token.lower() in _NAMES_TOO and not token.islower():
        return False
    if _plain_name(token) or _is_code(token):
        return True
    pieces = [p for p in re.split(r"[:/]", token) if p]
    return len(pieces) > 1 and sum(c.isdigit() for c in token) <= 6 and all(
        _plain_name(p) or _is_code(p) or p.lower() == "application" for p in pieces)   # "application/json"


def _host_shown(host: str) -> str:
    """An integrated host. What stands before the vendor's domain can be anyone's words
    ("asha-devi.sitapur.smallest.ai"), so unless all of it is known only the domain is shown."""
    region = _VERTEX_REGIONAL.fullmatch(host.lower())
    if _known(host) or (region and _REGION.fullmatch(region.group(1))):
        return host
    low = host.lower().rstrip(".")
    return next((d for d in INTEGRATED_DOMAINS if low == d or low.endswith("." + d)), _VERTEX_HOST)


def _token(token: str) -> str:
    """A token as it may be shown: itself, a vendor's host without its path, or "…"."""
    if _known(token):
        return token
    m = _HOST_TOKEN.fullmatch(token)
    if m and "." in m.group(2) and sum(c.isdigit() for c in m.group(2) + m.group(3)) <= 6 and integrated(m.group(2)):
        return m.group(1) + _host_shown(m.group(2)) + m.group(3) + ("/" + _GONE if len(m.group(4)) > 1 else m.group(4))
    return _GONE


def _tokens(text: str) -> str:
    def shown(m: "re.Match[str]") -> str:
        token = m.group(0).rstrip(_GLUE)
        rest = m.group(0)[len(token):]
        low = token.lower()
        if len(token) > 1 and low not in _ONLY_BEFORE:
            return _token(token) + rest
        before, after = text[max(m.start() - 2, 0):m.start()], text[m.end():m.end() + 9].lower()
        if low in _ONLY_BEFORE and (low not in _NAMES_TOO or token != low):
            wanted = " " + _ONLY_BEFORE[low]
            return (token if not rest and re.match(wanted + r"\b", after) else _GONE) + rest
        if token.isalpha() and not rest and (
                (before[-1:] == "(" and after[:1] == ")") or (before[-1:] in "</" and before and after[:1] == ">")
                or (low in "sh" and re.fullmatch(r"\d ", before))):
            return token                                # "request(s)", "<p>", "10 s"
        return _token(token) + rest
    return _TOKEN.sub(shown, text)


def _opens(text: str, i: int) -> bool:
    """Whether the quote at i can begin a quoted span: not the apostrophe of "doesn't"."""
    if text[i] != "'" or i == 0 or not text[i - 1].isalnum():
        return True
    return text[i - 1] in "bBrRuU" and (i == 1 or not text[i - 2].isalnum())   # Python's b'...'


def _closes(text: str, i: int) -> bool:
    return text[i] != "'" or not (text[i - 1].isalnum() and i + 1 < len(text) and text[i + 1].isalnum())


def _spans(text: str, depth: int = 0) -> str:
    """A vendor that echoes what it was sent usually quotes it. So a quoted text is shown only when
    all of it may be: '"The caller wants the first call"' with one unknown word goes as a whole.
    A quoted OBJECT (an answer printed inside a message) is looked into instead."""
    out: List[str] = []
    unclosed = set()
    done = i = 0
    while True:
        m = _QUOTE.search(text, i)
        if not m:
            break
        i, quote = m.start(), m.group(0)
        if quote in unclosed or not _opens(text, i):
            i += 1
            continue
        end = text.find(quote, i + 1)
        while end > 0 and not _closes(text, end):
            end = text.find(quote, end + 1)
        if end < 0:
            unclosed.add(quote)
            i += 1
            continue
        inside = text[i + 1:end]
        if inside.lstrip()[:1] in ("{", "["):
            shown = quote + _spans(inside, depth + 1) + quote if depth < 4 else _GONE
        else:
            shown = _tokens(inside)
            shown = _GONE if _GONE in shown else quote + shown + quote
        out.append(_tokens(text[done:i]))
        out.append(shown)
        done = i = end + 1
    out.append(_tokens(text[done:]))
    return "".join(out)


_EDGE = re.compile(r"[\"`()\[\]{}<>=]|:(?=\s|$)|(?<!\w)'|'(?!\w)")
_RUN = re.compile(r"[^\s…\"`()\[\]{}<>=]+(?: [^\s…\"`()\[\]{}<>=]+){2,}")


# Words of a machine's message that callers and the bot do not use. A run that holds one stays.
_MACHINE_WORDS = frozenset("""attribute auth cuda decode decoded deprecated encoding endpoint exceeded exceeds
exception field gpu http https invalid json memory null parameter payload quota recognized schema server
socket ssl supported timeout token tokens triton unavailable unexpected unsupported upstream url
websocket""".split())


def _thinned(text: str) -> str:
    """Three or more known words in a row are a piece of a sentence. Between the unknown words of a
    vendor's message that is what helps; where most of a text is unknown it is something that was
    SAID: "… this is … from …, … will reach you at …". So where two words in five are hidden (or a
    third of a longer text), such runs go too, except the codes in them and a run with a word that
    only machines use ("is not supported for this model"). Judged from the first hidden word's
    clause to the end, and for each clause alone."""
    first = text.find(_GONE)
    if first < 0:
        return text
    edges = [0] + [m.end() for m in _EDGE.finditer(text)] + [len(text)]
    spans = [(max(e for e in edges if e <= first), len(text)), *zip(edges, edges[1:])]
    gone: List[Tuple[int, int]] = []
    for start, end in spans:
        words = [w for w in text[start:end].split() if _GONE in w or any(c.isalnum() for c in w)]
        hidden = sum(_GONE in w for w in words)
        if (hidden >= 2 and hidden * 5 >= len(words) * 2) or (hidden >= 3 and hidden * 3 >= len(words)):
            gone += [(start + m.start(), start + m.end()) for m in _RUN.finditer(text[start:end])
                     if not _MACHINE_WORDS.intersection(re.split(r"[^a-z]+", m.group(0).lower()))]
    out, done = [], 0
    for start, end in sorted(gone):
        if start < done:
            continue
        out += [text[done:start], " ".join(w if _is_code(w) else _GONE for w in text[start:end].split())]
        done = end
    return "".join(out) + text[done:]


def _safe(text: str) -> str:
    """One pass of the cleaner over a text of bounded length. clean_reason repeats it until nothing
    changes: a word hidden in this pass can bring two halves of a number together."""
    text = _ESCAPED_LETTER.sub(lambda m: chr(int(m.group(1), 16)), _ESCAPED_SPACE.sub(" ", text))
    text = _ESCAPED_BYTES.sub(
        lambda m: bytes.fromhex(re.sub(r"[\\x]", "", m.group(0))).decode("utf-8", "replace"), text)
    text = _ESCAPED_OTHER.sub("", text)
    # A web page's way to write the same: "&#x939;", "&#57;", "&amp;#57;". A mail would show the letter.
    for _ in range(3):
        text = html.unescape(text)
    text = text.translate(_PLAIN)
    text = _HEADERS.sub(lambda m: m.group(1) + _GONE, text)
    # Addresses and anything with a letter of another script go first, as whole chunks, but the
    # digits are judged on the text as it came: hiding one half of a number must not save the other.
    gone = bytearray(len(text))
    for m in _DIGIT_GROUP.finditer(text):
        if sum(c.isdigit() for c in m.group(0)) > 6:
            gone[m.start():m.end()] = b"\1" * (m.end() - m.start())
    # Without the numbers found just now: "HTTP 400: to=919876543210" must keep its status.
    rest = _BLANKED.sub(lambda m: " " * len(m.group(0)), "".join(_GONE if g else c for c, g in zip(text, gone)))
    halves = [m for m in _HALVES.finditer(rest)
              if sum(c.isdigit() for c in m.group(0)) > 9]
    for m in (*halves, *_SPELT.finditer(text)):
        gone[m.start():m.end()] = b"\1" * (m.end() - m.start())
    for m in _CHUNK.finditer(text):
        if "@" in m.group(0) or not m.group(0).isascii():
            gone[m.start():m.end()] = b"\1" * (m.end() - m.start())
    text = "".join(_GONE if g else c for c, g in zip(text, gone))
    text = _thinned(" ".join(_spans(re.sub("…+", _GONE, text)).split()))
    return " ".join(_REPEATED.sub(_GONE, text).split())


def _cut(text: str, limit: int) -> str:
    """At most `limit` characters, without a half token at the end."""
    if len(text) <= limit:
        return text
    kept = text[:limit]
    if not text[limit].isspace() and not kept[-1].isspace():
        kept = kept[:max(kept.rfind(" "), 0)]
    return kept.rstrip()


def _as_text(value: Any, limit: int = _LOOKED_AT + 1) -> str:
    """The start of a value as text; never raises."""
    try:
        if isinstance(value, (bytes, bytearray)):
            return bytes(value[:limit]).decode("utf-8", "replace")
        return (value if isinstance(value, str) else "" if value is None else str(value))[:limit]
    except Exception:  # noqa: BLE001
        return ""


def clean_reason(text: Any, limit: int = REASON_CHARS) -> str:
    """The part of an outside text that is safe to publish: the ONLY way such a text gets into an
    entry. Not a search for what looks dangerous (that list is never complete) but a list of what
    is known to be harmless. Word by word it keeps
    - the words of _WORDS, also joined ("rate-limit", "ClientConnectorError", "HTTP/1.1");
    - error codes in letters and underscores ("seat_budget_exhausted_error");
    - the host names of the vendors we use, without unknown words before them;
    - numbers of at most six digits: a status, a count, a limit. Neighbouring numbers that hold
      seven digits or more together all go, a phone number in any grouping and a date alike, and
      so do numbers of ten digits together with only a word or two between them;
    - punctuation.
    Everything else becomes "…": other words, other scripts, addresses, ids, keys, header values,
    any quoted text that is not made of kept words entirely, and where most of a text is unknown
    also the runs of known words in it (_thinned).
    'text not supported: "Asha from Rampur"' becomes 'text not supported: …'.

    Accepted: when a vendor echoes an English sentence, those of its words that happen to be
    error-message words can survive, and so can a number of up to six digits. A sentence made of such
    words only survives whole ("The payment failed, please try again after 5 days."). No name, place,
    phone number, address, id or key is meant to; a name that is also an error word shows only when
    it is written small ("max", "will").
    Only the first 2,000 characters are looked at. Cleaning a cleaned text changes nothing."""
    t = _as_text(text)
    if len(t) > _LOOKED_AT:
        # Whatever the limit cuts in two is dropped: half a word, and any number before it.
        t = t[:_LOOKED_AT]
        while t and not t[-1].isspace():
            t = t[:-1]
        while t and not t[-1].isalpha():
            t = t[:-1]
        # "98127 and" may have been cut from "98127 and 03465".
        while _LAST_NUMBER.search(t[-80:]):
            t = t[:-80] + _LAST_NUMBER.sub("", t[-80:])
    t = _cut(_safe(t), limit)
    for _ in range(6):
        again = _cut(_safe(t), limit)
        if again == t:
            return t
        t = again
    return _GONE


def _says_something(text: str) -> bool:
    return any(c.isalnum() for c in text)


# ── numbers, sizes and structures ───────────────────────────────────────────────────────────

class _Summary(dict):
    """A structure this module built out of cleaned parts. record() cleans any other structure."""


class _BigInt:
    """An integer in a JSON text too long to be a count. Its value is not even computed."""
    def __init__(self, digits: int) -> None:
        self.digits = digits


def _digits(value: int) -> int:
    value = abs(value)
    return len(str(value)) if value.bit_length() < 64 else int(value.bit_length() * math.log10(2)) + 1


# The time word ends the name: "created_at", "X-RateLimit-Reset", not "last_updated_phone".
_TIME_KEY = re.compile(r"(?i)(?:resets?|retry|expir(?:es|ed|y|ation)|created|updated|timestamp)"
                       r"(?:[_-]?(?:at|on|time|after|ms|date|timestamp))*$|(?:^|_)(?:at|until|since)$")
_YEAR_2017, _YEAR_2050 = 1_483_228_800, 2_524_608_000


def _number(value: Any, key: str = "") -> Any:
    """A number small enough to be a count, a limit or a status; a longer one as its digit count
    (919876543210 may be a phone number). A field named like a time may hold one."""
    if isinstance(value, _BigInt):
        return {"digits": value.digits}
    if isinstance(value, float):
        if not math.isfinite(value):
            return None
        if abs(value) >= 1e6:
            return {"digits": _digits(int(value))}
        written = sum(c.isdigit() for c in repr(value).split("e")[0])
        if written <= 6:
            return value
        # 98765.4321 and 0.9876543210 hold a phone number's digits: keep the size, not the rest.
        return {"digits": written} if abs(value) >= 1e4 else float(f"{value:.4g}")
    if abs(value) < 1_000_000:
        return value
    if _TIME_KEY.search(key) and (_YEAR_2017 <= value < _YEAR_2050 or _YEAR_2017 * 1000 <= value < _YEAR_2050 * 1000):
        return value
    return {"digits": _digits(value)}


def _size(value: Any) -> Dict[str, Any]:
    """How big a value is, never what it says."""
    if isinstance(value, str):
        return _Summary(chars=len(value))
    if isinstance(value, (list, tuple)):
        return _Summary(items=len(value))
    if isinstance(value, dict):
        return _Summary(fields=len(value))
    return _Summary(type="int" if isinstance(value, _BigInt) else type(value).__name__)


def _dumped_bytes(value: Any) -> int:
    return len(json.dumps(value, ensure_ascii=False, default=str).encode("utf-8", "replace"))


def _parsed(text: str) -> Any:
    """json.loads that keeps no non-finite and no giant number. ValueError when it is not JSON,
    also when it is nested too deep to read."""
    try:
        return json.loads(text, parse_constant=lambda name: None,
                          parse_int=lambda s: int(s) if len(s) <= 18 else _BigInt(len(s.lstrip("-"))))
    except RecursionError as exc:
        raise ValueError("nested too deep") from exc


def _body_text(raw: Any) -> Any:
    """A body as text, None when empty, {"binary_bytes": n} when it is not text."""
    if raw is None:
        return None
    if isinstance(raw, (bytes, bytearray)):
        try:
            raw = bytes(raw).decode("utf-8")
        except UnicodeDecodeError:
            return _Summary(binary_bytes=len(raw))
    return str(raw).strip() or None


# ── what a vendor answered ──────────────────────────────────────────────────────────────────

MAX_BODY_CHARS = 4000            # of a kept answer, dumped
MAX_PARSED_CHARS = 200_000       # a longer answer is not parsed: this runs where the calls run
_ANSWER_LEVELS, _ANSWER_KEYS, _ANSWER_ITEMS = 6, 40, 20
OTHER_FIELDS, OTHER_ITEMS = "<other fields>", "<other items>"


class _Budget:
    """An answer of 40 x 40 x 40 short fields is small to receive and slow to clean. What is
    beyond the budget would not fit in an entry anyway, and is kept by its size."""
    def __init__(self, seen: Dict[str, Any]) -> None:
        self.values, self.chars, self.seen = 300, 4_000, seen

    def clean(self, text: str) -> Any:
        if text not in self.seen:
            if self.chars <= 0:
                return _size(text)
            self.chars -= min(len(text), _LOOKED_AT) + 20
            self.seen[text] = clean_reason(text)
        return self.seen[text]


def _key_ok(key: Any) -> bool:
    """A field's name can be a caller's words or a phone number too ({"9876543210": "busy"})."""
    return (isinstance(key, str) and 0 < len(key) <= 60 and _TOKEN.fullmatch(key) is not None
            and _known(key))


def _walk(value: Any, levels: int, budget: _Budget, key: str = "") -> Any:
    budget.values -= 1
    if value is None or isinstance(value, bool) or isinstance(value, _Summary):
        return value
    if isinstance(value, (int, float, _BigInt)):
        return _number(value, key)
    if isinstance(value, str):
        return budget.clean(value)
    if not isinstance(value, (dict, list, tuple)) or (value and (levels <= 0 or budget.values <= 0)):
        return _size(value)
    if isinstance(value, dict):
        fields = _Summary()
        for name, inner in itertools.islice(value.items(), _ANSWER_KEYS):
            if budget.values > 0 and _key_ok(name):
                fields[name] = _walk(inner, levels - 1, budget, name)
        if len(fields) < len(value):
            fields[OTHER_FIELDS] = len(value) - len(fields)
        return fields
    items = [_walk(inner, levels - 1, budget, key) for inner in value[:_ANSWER_ITEMS]]
    # ["98127", "03465"] and [9, 8, 7, ...] are one phone number in pieces.
    pieces = {i: sum(c.isdigit() for c in str(v)) for i, v in enumerate(items)
              if isinstance(v, (int, float, str)) and not isinstance(v, bool)
              and not any(c.isalpha() for c in str(v)) and any(c.isdigit() for c in str(v))}
    if len(pieces) > 1 and sum(pieces.values()) > 6:
        items = [_Summary(digits=pieces[i]) if i in pieces else v for i, v in enumerate(items)]
    if len(value) > _ANSWER_ITEMS:
        items.append(_Summary({OTHER_ITEMS: len(value) - _ANSWER_ITEMS}))
    return items


def _bounded_walk(value: Any) -> Any:
    seen: Dict[str, Any] = {}
    for levels in range(_ANSWER_LEVELS, 0, -1):
        kept = _walk(value, levels, _Budget(seen))
        if _dumped_bytes(kept) <= MAX_BODY_CHARS:
            return kept
    return _size(value)


_CODE_FIELDS = ("code", "type", "status")
_MESSAGE_FIELDS = ("message", "detail", "msg")


def _said_why(answer: Any) -> Optional[str]:
    """The vendor's own code and message out of its answer, cleaned: "insufficient_quota_error: No
    credits available.". The alerts quote this, not the whole answer."""
    outer = answer[0] if isinstance(answer, list) and answer else answer
    if not isinstance(outer, dict):
        return None
    places: List[Any] = []
    for name in ("error", "detail"):
        inner = outer.get(name)
        places.append(inner[0] if isinstance(inner, list) and inner else inner)
    places = [p for p in places if isinstance(p, dict)] + [outer]

    def first(fields: Tuple[str, ...]) -> str:
        for place in places:
            for field in fields:
                text = place.get(field)
                if isinstance(text, str) and text.strip():
                    cleaned = clean_reason(text)
                    if _says_something(cleaned):
                        return cleaned
        return ""

    code, message = first(_CODE_FIELDS), first(_MESSAGE_FIELDS)
    if isinstance(outer.get("error"), str):          # {"error": "quota_exceeded", "message": "..."}
        said = clean_reason(outer["error"])
        if _says_something(said):
            code, message = (code or said, message) if message else (code, said)
    if code.isdigit() or _GONE in code or code.lower() in ("error", "false", "failed"):
        code = ""                                     # the HTTP status says as much
    why = f"{code}: {message}" if code and message and code != message else code or message
    return clean_reason(why) or None


def _answer(raw: Any) -> Tuple[Any, Optional[str]]:
    """What may be kept of an answer, and why the vendor says it refused."""
    text = _body_text(raw)
    if text is None or isinstance(text, dict):
        return text, None
    if len(text) <= MAX_PARSED_CHARS:
        try:
            parsed = _parsed(text)
            return _bounded_walk(parsed), _said_why(parsed)
        except ValueError:
            pass
    return _Summary(chars=len(text), text=clean_reason(text)), None


def body_summary(raw: Any) -> Optional[Any]:
    """What may be kept of a vendor's ANSWER. An answer often quotes the request (a validation error
    with an "input" field, "text not supported: <the sentence>"), so it is never kept as it came:
    its flags and small numbers stay, its texts go through clean_reason, a field whose name is not
    a known word is only counted, and an answer that is not JSON is its length and its cleaned
    start. None when empty. Not for what we sent: see request_summary."""
    return _answer(raw)[0]


# ── what we sent ────────────────────────────────────────────────────────────────────────────

# The request fields that say HOW a vendor was called and can hold nothing that was said.
_REQUEST_SETTINGS = frozenset({
    "model", "model_id", "temperature", "top_p", "top_k", "max_tokens", "max_completion_tokens",
    "stream", "n", "seed", "presence_penalty", "frequency_penalty", "reasoning_effort",
    "response_format", "stream_options", "thinking", "thinking_config", "google", "extra_body",
    "language", "language_code", "source_language_code", "target_language_code",
    "voice", "voice_id", "speaker", "pace", "speed", "pitch", "loudness", "sample_rate",
    "speech_sample_rate", "enable_preprocessing", "output_audio_codec", "output_format", "encoding", "format",
    "mode", "with_timestamps",
})
# A setting with one of these names is a credential or a person's, whatever it holds.
_SECRET_KEY = re.compile(r"(?i)(api[_-]?key|key|token|secret|password|passwd|authorization|auth|signature|"
                         r"otp|phone|mobile|msisdn|email|card|cvv)")
_SETTING_VALUE = re.compile(r"[A-Za-z0-9][A-Za-z0-9._:/-]{0,79}")
_SETTING_KEY = re.compile(r"[A-Za-z_][A-Za-z0-9_-]{0,39}")
_SETTING_LEVELS = 4
MAX_REQUEST_BYTES = 2500
_ROLES = ("system", "developer", "user", "assistant", "tool", "function", "model")


def _longest_number(text: str) -> int:
    return max((sum(c.isdigit() for c in m.group(0)) for m in _DIGIT_GROUP.finditer(text)), default=0)


def _setting_key_ok(key: Any) -> bool:
    return isinstance(key, str) and _SETTING_KEY.fullmatch(key) is not None and _longest_number(key) <= 6


def _setting(value: Any, levels: int, left: List[int]) -> Any:
    """A setting's value: a number, a flag, or a short name ("gemini-2.5-flash", "hi-IN",
    "json_object"). A sentence is never a setting, nor is a phone number (ten digits, also as
    98765-43210), an address or a word of another script: those are kept by size. Settings inside
    settings: four levels, for extra_body.google.thinking_config.thinking_budget. `left` is how many
    values may still be looked at in this request."""
    left[0] -= 1
    if value is None or isinstance(value, bool):
        return value
    if isinstance(value, (int, float, _BigInt)):
        return _number(value)
    if isinstance(value, str):
        return value if _SETTING_VALUE.fullmatch(value) and _longest_number(value) < 10 else _size(value)
    if isinstance(value, dict) and levels > 0 and left[0] > 0:
        return _settings(value, 20, lambda name, v: _setting(v, levels - 1, left))
    return _size(value)


def _settings(fields: Dict[Any, Any], most: int, kept: Any) -> _Summary:
    """The fields with a name that can be shown; the others are counted, so that two of them do not
    overwrite each other."""
    out = _Summary()
    for name, value in itertools.islice(fields.items(), most):
        if _setting_key_ok(name):
            is_setting = most > 20 and (name in _REQUEST_SETTINGS or name == "messages")
            out[name] = "<hidden>" if not is_setting and _SECRET_KEY.search(name) else kept(name, value)
    if len(out) < len(fields):
        out[OTHER_FIELDS] = len(fields) - len(out)
    return out


def _text_chars(content: Any) -> int:
    """The characters of text in a message: a string, or parts that each carry "text"."""
    if isinstance(content, str):
        return len(content)
    if isinstance(content, list):
        return sum(len(text) for text in (part.get("text") if isinstance(part, dict) else part for part in content)
                   if isinstance(text, str))
    return 0


def _messages_size(messages: list) -> Dict[str, Any]:
    roles: Dict[str, int] = {}
    chars = 0
    for message in messages:
        role = message.get("role") if isinstance(message, dict) else None
        role = role if role in _ROLES else "other"
        roles[role] = roles.get(role, 0) + 1
        chars += _text_chars(message.get("content")) if isinstance(message, dict) else 0
    return _Summary(count=len(messages), roles=roles, chars=chars)


def request_summary(raw: Any) -> Optional[Any]:
    """What may be kept of a request body: its settings by value, everything else by size.

    The body of a model request is the call's system prompt and every turn of the conversation,
    and of a speech request the sentence to be said. The list this goes into is served on
    /health, which answers without a sign-in, and is copied into the failed-call log. So: the
    fields that say how the vendor was called are kept, a conversation is kept as a count of its
    messages and characters, and any other field as its size. None when the body is empty."""
    text = _body_text(raw)
    if text is None or isinstance(text, dict):
        return text
    if len(text) > 10 * MAX_PARSED_CHARS:
        return _Summary(text_chars=len(text))
    try:
        parsed = _parsed(text)
    except ValueError:
        return _Summary(text_chars=len(text))
    if not isinstance(parsed, dict):
        return _size(parsed)

    for levels in range(_SETTING_LEVELS, -1, -1):
        left = [300]

        def kept(name: str, value: Any) -> Any:
            if name == "messages" and isinstance(value, list):
                return _messages_size(value)
            return _setting(value, levels, left) if name in _REQUEST_SETTINGS else _size(value)

        summary = _settings(parsed, 60, kept)
        if _dumped_bytes(summary) <= MAX_REQUEST_BYTES:
            return summary
    return _size(parsed)


# ── where it went ───────────────────────────────────────────────────────────────────────────

_METHODS = frozenset("GET POST PUT PATCH DELETE HEAD OPTIONS CONNECT TRACE".split())
_PATH_WORDS = re.compile(r"[A-Za-z]{1,28}(?:[-_][A-Za-z]{1,28})*")
_COMPASS = r"(?:north|south|east|west|central|northeast|northwest|southeast|southwest)"
_REGION = re.compile(rf"(?:asia|us|europe|australia|africa|me|northamerica|southamerica)-{_COMPASS}\d{{1,2}}")
_PATH_MODEL = re.compile(r"[A-Za-z]{1,24}(?:-(?:[A-Za-z]{1,24}|v?\d{1,2}(?:\.\d{1,2})?|\d{1,3}[A-Za-z]?))*")
# What follows these words in a path names an account or a person, however wordy it looks.
_ID_FOLLOWS = frozenset("project projects account accounts organization organizations user users customer "
                        "customers contact contacts lead leads".split())


def _segment_ok(segment: str) -> bool:
    """Plainly the name of an operation ("text-to-speech", "get_speech", "TTS"), a version
    ("v1beta1"), a region ("asia-south1") or a model ("gemini-2.5-flash:generateContent")."""
    if len(segment) > 80 or sum(c.isdigit() for c in segment) > 6 or not segment.isascii():
        return False
    # An account's id can be capital letters only: "MAKQZJWXYB...".
    if any(word.isupper() and len(word) > 10 for word in re.split(r"[^A-Za-z]+", segment)):
        return False
    if _PATH_WORDS.fullmatch(segment) or _VERSION.fullmatch(segment) or _REGION.fullmatch(segment):
        return True
    name, colon, method = segment.partition(":")
    return _PATH_MODEL.fullmatch(name) is not None and (
        not colon or (0 < len(method) <= 30 and method.isalpha() and _run_ok(method)))


def _path_without_ids(path: str) -> str:
    """The path with every segment that is not plainly an operation, a version, a region or a model
    replaced: an account's id, a phone number, an address, a call's id. Bounded."""
    kept: List[str] = []
    length, previous, names = 0, "", 0
    for segment in (path or "")[:4000].split("/", 30)[:30]:
        if segment:
            names += 1
            shown = segment if _segment_ok(segment) and previous.lower() not in _ID_FOLLOWS else "<id>"
            previous = segment
        else:
            shown = ""
        length += len(shown) + 1
        if names > 12 or length > 300:
            break
        kept.append(shown)
    return "/".join(kept)


_QUERY_NAME = re.compile(r"[A-Za-z_][A-Za-z0-9_-]{0,30}")


def _query_names(query: str) -> List[str]:
    """The names of the parameters, never a value. "?9876543210" has no name."""
    names = set()
    for item in (query or "")[:4000].split("&"):
        name, equals, _ = item.partition("=")
        if equals and len(names) < 30 and _QUERY_NAME.fullmatch(name) and _longest_number(name) <= 6:
            names.add(name)
    return sorted(names)


def _operation(method: str, path: str) -> str:
    segments = [s for s in (path or "").split("/") if s][:2]
    return f"{(method or 'GET').upper()} /{'/'.join(segments)}"[:64]


# ── the one gate ────────────────────────────────────────────────────────────────────────────

MAX_ENTRY_BYTES = 8000


def _vendor_name(vendor: Any) -> str:
    """The host of an integrated vendor, or a label made of known words; else "unknown"."""
    name = " ".join(_as_text(vendor, 256).split())
    host = name.lower().rstrip(".")
    if re.fullmatch(r"[a-z0-9-]+(?:\.[a-z0-9-]+)+", host) and integrated(host):
        if _VERTEX_REGIONAL.fullmatch(host):
            return _VERTEX_HOST
        return _host_shown(host)
    return name if name and len(name) <= 64 and clean_reason(name) == name and _GONE not in name else "unknown"


def _status(status: Any) -> Optional[int]:
    return int(status) if isinstance(status, int) and 100 <= status <= 599 else None


def _structure(value: Any) -> Optional[Dict[str, Any]]:
    """request/response as an object: our own summaries as they are, anything else like an answer."""
    if value is None:
        return None
    if isinstance(value, _Summary):
        return value
    kept = _bounded_walk(value)
    return kept if isinstance(kept, dict) else _Summary(value=kept)


def _jsonable(value: Any, levels: int = 12) -> Any:
    """The value with everything removed that JSON, Java or PostgreSQL would refuse."""
    if value is None or isinstance(value, bool):
        return value
    if isinstance(value, str):
        return value.replace("\0", "").encode("utf-8", "replace").decode("utf-8")
    if isinstance(value, float) and not math.isfinite(value):
        return None
    if isinstance(value, (int, float)):
        return value if abs(value) < 10 ** 15 else {"digits": _digits(int(value))}
    if levels <= 0:
        return None
    if isinstance(value, dict):
        return {_jsonable(str(k)): _jsonable(v, levels - 1) for k, v in value.items()}
    if isinstance(value, (list, tuple)):
        return [_jsonable(v, levels - 1) for v in value]
    return None


def _storable(entry: Dict[str, Any]) -> Dict[str, Any]:
    """The entry as it is kept: proven to be servable and small. One answer with a cut emoji or a
    NaN once made /health, the liveness probe, answer 500; one 2,000-digit number costs admin-core
    the whole read. What cannot be proven loses its details, never the failure itself."""
    for dropped in ((), ("request", "response"), ("request", "response", "reason")):
        try:
            safe = _jsonable({**entry, **dict.fromkeys(dropped)})
            # ensure_ascii=False: the default hides a lone surrogate, and the page then fails on it.
            if len(json.dumps(safe, ensure_ascii=False, allow_nan=False).encode("utf-8")) <= MAX_ENTRY_BYTES:
                return safe
        except Exception:  # noqa: BLE001
            continue
    return {**dict.fromkeys(entry), "id": entry["id"], "at": entry["at"], "vendor": "unknown", "operation": "call"}


def _or_none(clean: Any, value: Any) -> Any:
    try:
        return clean(value)
    except Exception:  # noqa: BLE001
        return None


def record(vendor: str, operation: str, *, http_status: Optional[int] = None,
           reason: Optional[str] = None, from_pipeline: bool = False,
           request: Optional[Dict[str, Any]] = None, response: Optional[Dict[str, Any]] = None,
           http_seen: Any = ...) -> Optional[str]:
    """Keep one failure. The ONLY way into the list: every argument is cleaned here, whatever the
    caller did, and nothing raises. `vendor` is the host ("api.sarvam.ai").

    One failure is one entry. A pipeline error right after an HTTP failure of the same vendor is
    that failure seen twice (the service reports the HTTP error it got): it is not kept again, but
    if the HTTP entry does not say why (a streamed answer is not read), this text becomes its
    reason. admin-core copies an entry once, 30 s apart, so that nearly always lands first.
    `http_seen`: for a caller that reports an HTTP failure the hooks saw too: the status it got, or
    None when there was no answer. Handled like a pipeline error if such an entry is there.
    Returns the id of the entry that was added, if one was."""
    try:
        vendor = _or_none(_vendor_name, vendor) or "unknown"
        operation = _or_none(lambda o: clean_reason(o, 64), operation) or "call"
        reason = _or_none(clean_reason, reason) or None
        http_status = _status(http_status)
        family = _family(vendor)
        now = time.monotonic()
        if from_pipeline:
            if now - _last_http.get(family, -1e9) < _DEDUPE_SECONDS:
                _is_repeat(family, now, reason, model="LLM" in operation)
                return None
        elif http_seen is not ... and _is_repeat(family, now, reason, _status(http_seen)):
            return None
        elif http_status is not None or reason:
            _last_http[family] = now
        from_hook = http_status is not None or isinstance(request, _Summary)
        sent, got = _or_none(_structure, request), _or_none(_structure, response)
        if reason and (got is None or "body" not in got):
            got = {**(got or {}), "error": reason}
        entry = _storable({
            # Unique across restarts: admin-core keys its insert on this id.
            "id": f"vb-{_boot}-{next(_seq)}",
            "at": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
            "vendor": vendor,
            "operation": operation,
            "httpStatus": http_status,
            "reason": reason,
            # What we sent and what came back, cleaned, for whoever debugs the failure.
            "request": sent,
            "response": got,
        })
        with _lock:
            _kept.append(entry)
            if from_hook:
                _http_events.append((family, now, entry["id"], http_status))
        return entry["id"]
    except Exception:  # noqa: BLE001
        return None


# Service class name fragment -> the vendor's host (or name), most specific first.
_SERVICE_HOSTS = (
    ("sarvam", "api.sarvam.ai"),
    ("smallest", "waves-api.smallest.ai"),
    ("navana", "tts.navana.ai"), ("bodhi", "tts.navana.ai"),
    ("plivo", "api.plivo.com"),
    ("rumik", "silk-api.rumik.ai"),
    ("deepgram", "api.deepgram.com"),
    ("vertex", "aiplatform.googleapis.com"),
    ("google", "googleapis.com"),
    ("bedrock", "bedrock (AWS)"), ("aws", "bedrock (AWS)"),
    ("openrouter", "openrouter.ai"),
    ("openai", "api.openai.com"),
    ("edge", "speech.platform.bing.com"),
)

# A vendor's "family", so an HTTP failure and the pipeline error it causes count once. Google's
# products are separate vendors here: a refused voice preview must not swallow a refused model
# request that happens to follow it.
_FAMILIES = (
    ("texttospeech.", "google-tts"), ("speech.googleapis", "google-stt"),
    ("generativelanguage", "google-gemini"), ("aiplatform", "google-vertex"), ("vertex", "google-vertex"),
    *((name, name) for name in ("sarvam", "smallest", "navana", "plivo", "rumik", "deepgram", "bedrock",
                                "openrouter", "openai", "bing", "edge")),
)
_DEDUPE_SECONDS = 3.0
_last_http: Dict[str, float] = {}
# The failures an HTTP hook kept lately: (family, when, entry id, status). A later report of the
# SAME failure finds its entry here.
_http_events: Deque[Tuple[str, float, str, Optional[int]]] = collections.deque(maxlen=MAX_KEPT)


def _family(vendor: str) -> str:
    v = (vendor or "").lower()
    return next((family for part, family in _FAMILIES if part in v), v)


_MODEL_PATH = re.compile(r"(?i)chat|completions|generateContent")


def _is_repeat(family: str, now: float, reason: Optional[str], status: Any = ..., model: Any = ...) -> bool:
    """Whether an HTTP hook kept this failure in the last seconds. If its entry does not say why
    yet, `reason` is put there. The entry is replaced, never changed: /health may be reading it.
    `status`: only an event with this HTTP status counts (None: one that got no answer).
    `model`: whether the report is about a model request. One vendor does speech and models: a dropped
    speech socket must not become the stated reason of a refused model request, or the reverse."""
    with _lock:
        events = [e for e in _http_events
                  if e[0] == family and now - e[1] < _DEDUPE_SECONDS and (status is ... or e[3] == status)]
        if not events:
            return False
        at = {entry["id"]: i for i, entry in enumerate(_kept)}
        for _, _, entry_id, _ in reversed(events):
            i = at.get(entry_id)
            if i is None or _kept[i]["reason"]:
                continue
            path = (_kept[i]["request"] or {}).get("path") or ""
            if model is not ... and model != bool(_MODEL_PATH.search(path)):
                continue
            if reason and _says_something(reason):
                response = _kept[i]["response"] or {}
                _kept[i] = _storable({**_kept[i], "reason": reason, "response": {**response, "error": reason}})
            break
        return True


def vendor_of(service: Any) -> str:
    """A pipecat service object as the vendor's host where known, else its class name.
    An OpenAI-compatible client says where it really goes (Sarvam's or Google's LLM run
    through OpenAILLMService), so its base URL wins over the class name."""
    try:
        base = getattr(getattr(service, "_client", None), "base_url", None)
        host = urlsplit(str(base)).hostname if base else None
        if host and _external(host):
            return host
    except Exception:  # noqa: BLE001
        pass
    name = type(service).__name__.lower()
    if "google" in name and "vertex" not in name:
        # One company, three products on three hosts.
        return ("speech.googleapis.com" if "stt" in name and "tts" not in name.replace("stt", "")
                else "texttospeech.googleapis.com" if name.startswith("googletts") or "ttsservice" in name
                else "generativelanguage.googleapis.com")
    for key, host in _SERVICE_HOSTS:
        if key in name:
            return host
    return type(service).__name__


def recent(limit: int = 100) -> List[Dict[str, Any]]:
    """The newest failures, oldest first."""
    with _lock:
        items = list(_kept)
    return items[-limit:]


def for_health() -> List[Dict[str, Any]]:
    """recent() for the health page, or an empty list if it cannot be served for ANY reason. That
    page is also the liveness probe: a diagnostic must never decide whether a process is alive."""
    try:
        items = recent()
        json.dumps(items, ensure_ascii=False, allow_nan=False).encode("utf-8")
        return items
    except Exception:  # noqa: BLE001
        return []


def _record_url(method: str, url: Any, status: Optional[int], error: Optional[BaseException],
                request_body: Any = None, response_body: Any = None) -> Optional[str]:
    """Keep a failed HTTP call, if it went to a vendor we use. The entry's id, or None."""
    try:
        parts = urlsplit(str(url))
        host = (parts.hostname or "").rstrip(".")
        if not _external(host) or not integrated(host):
            return None
        reason = None if error is None else type(error).__name__
        path = _path_without_ids(parts.path)
        method = method.upper() if isinstance(method, str) and method.upper() in _METHODS else "OTHER"
        sent = _Summary(method=method, path=path)
        region = _VERTEX_REGIONAL.fullmatch(host)
        if region and _REGION.fullmatch(region.group(1)):
            sent["region"] = region.group(1)
        names = _query_names(parts.query)
        if names:
            sent["query_params"] = names
        body = request_summary(request_body)
        if body is not None:
            sent["body"] = body
        got: Optional[_Summary] = None
        if status is not None:
            # The standard phrase for the code, never the vendor's own: that is free text too.
            # (http.HTTPStatus(520) would raise.)
            got = _Summary(status=_status(status), reason=http.client.responses.get(_status(status), ""))
            answer, said = _answer(response_body)
            if answer is not None:
                got["body"] = answer
            reason = reason or said
        return record(host, _operation(method, path), http_status=status, reason=reason, request=sent,
                      response=got)
    except Exception:  # noqa: BLE001
        return None


def _add_answer(entry_id: str, body: Any) -> None:
    """Put an answer that was read later into its entry (replaced, never changed in place)."""
    try:
        answer, said = _answer(body)
        if answer is None:
            return
        with _lock:
            for i in range(len(_kept) - 1, -1, -1):
                entry = _kept[i]
                if entry["id"] == entry_id:
                    _kept[i] = _storable({**entry, "reason": entry["reason"] or said,
                                          "response": {**(entry["response"] or {}), "body": answer}})
                    break
    except Exception:  # noqa: BLE001
        pass


def _arrived(response: Any) -> Tuple[bytes, bool]:
    """The part of an aiohttp answer that is here already, left where it is; and whether it is all."""
    try:
        content = response.content
        return b"".join(content._buffer), content.is_eof() and content.exception() is None
    except Exception:  # noqa: BLE001
        return b"", False


def _watch_read(response: Any, entry_id: str) -> None:
    """When the caller reads the answer (read, text and json all go through read), its entry gets
    the answer too. The caller gets what read() gives it, result or exception."""
    try:
        read = response.read

        async def watched() -> bytes:
            body = await read()
            _add_answer(entry_id, body)
            return body

        response.read = watched
    except Exception:  # noqa: BLE001
        pass


def _install_aiohttp() -> None:
    import aiohttp

    async def on_end(session, ctx, params):  # noqa: ANN001
        # The body is not read here. Awaiting it made the call wait for a slow error answer, took it
        # away from a caller that streams it, and turned its TimeoutError into another error. What
        # has arrived already is looked at; the rest is seen when the caller reads it.
        response = params.response
        if response.status >= 400:
            body, complete = _arrived(response)
            entry_id = _record_url(params.method, params.url, response.status, None,
                                   response_body=body if complete else None)
            if entry_id and not complete:
                _watch_read(response, entry_id)

    async def on_exception(session, ctx, params):  # noqa: ANN001
        _record_url(params.method, params.url, None, params.exception)

    trace = aiohttp.TraceConfig()
    trace.on_request_end.append(on_end)
    trace.on_request_exception.append(on_exception)
    trace.freeze()
    original = aiohttp.ClientSession.__init__

    def init(self, *args, **kwargs):  # noqa: ANN001
        configs = list(kwargs.get("trace_configs") or [])
        if trace not in configs:
            configs.append(trace)
        kwargs["trace_configs"] = configs
        original(self, *args, **kwargs)

    aiohttp.ClientSession.__init__ = init


def _content(message: Any) -> Any:
    """An httpx request/response body if it was already read, else None (never forces a read)."""
    try:
        return message.content
    except Exception:  # noqa: BLE001
        return None


def _install_httpx() -> None:
    """A STREAMED answer (the talking model) is never read here. Reading it with a time limit was
    tried: the live call then saw StreamConsumed in place of its RateLimitError. Its reason comes
    from the pipeline error that follows (see record)."""
    import httpx

    sync_send, async_send = httpx.Client.send, httpx.AsyncClient.send

    def send(self, request, *args, **kwargs):  # noqa: ANN001
        try:
            response = sync_send(self, request, *args, **kwargs)
        except Exception as exc:
            # What was asked (model, settings, sizes) is the first question about a timeout.
            _record_url(request.method, request.url, None, exc, _content(request))
            raise
        if response.status_code >= 400:
            _record_url(request.method, request.url, response.status_code, None,
                        _content(request), None if kwargs.get("stream") else _content(response))
        return response

    async def asend(self, request, *args, **kwargs):  # noqa: ANN001
        try:
            response = await async_send(self, request, *args, **kwargs)
        except Exception as exc:
            # What was asked (model, settings, sizes) is the first question about a timeout.
            _record_url(request.method, request.url, None, exc, _content(request))
            raise
        if response.status_code >= 400:
            _record_url(request.method, request.url, response.status_code, None,
                        _content(request), None if kwargs.get("stream") else _content(response))
        return response

    httpx.Client.send, httpx.AsyncClient.send = send, asend


def _install_pipeline() -> None:
    from pipecat.frames.frames import ErrorFrame
    from pipecat.processors.frame_processor import FrameProcessor
    from pipecat.services.ai_service import AIService

    original = FrameProcessor.push_frame

    async def push_frame(self, frame, *args, **kwargs):  # noqa: ANN001
        if isinstance(frame, ErrorFrame) and not getattr(frame, "_vendor_failure_seen", False):
            source = getattr(frame, "processor", None) or self
            if isinstance(source, AIService):
                try:
                    setattr(frame, "_vendor_failure_seen", True)
                    # The capitalised kind in the class name, leftmost first: "SmallestTTSService"
                    # is TTS, "SarvamSTTService" STT (lowercase, both contain "stt" and "tts").
                    m = re.search(r"STT|TTS|LLM", type(source).__name__)
                    kind = m.group(0) if m else "call"
                    record(vendor_of(source), f"in-call {kind}",
                           reason=clean_reason(getattr(frame, "error", "")) or type(source).__name__,
                           from_pipeline=True)
                except Exception:  # noqa: BLE001
                    pass
        return await original(self, frame, *args, **kwargs)

    FrameProcessor.push_frame = push_frame


def install() -> None:
    """Hook aiohttp, httpx and the pipecat pipeline once per process. A missing one is skipped."""
    global _installed
    if _installed:
        return
    _installed = True
    for hook in (_install_aiohttp, _install_httpx, _install_pipeline):
        try:
            hook()
        except Exception:  # noqa: BLE001
            logger.warning("vendor-failures: %s not installed", hook.__name__, exc_info=True)
