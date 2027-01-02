"""What counts as an API problem, when people hear about it, and what the email says.

Offline: no database and no network. The module loads from its file, in a stand-in package with
the real platform_settings_service, so these tests do not need the service's other dependencies.

The last section runs evaluate() with its real SQL, so it needs Postgres: AI_LIMITS_PG_URL (server
URL, postgresql+psycopg://...) or AI_LIMITS_PGDATA (a pgserver data directory). Skipped otherwise.

Run from the repo root:
    AI_LIMITS_PGDATA=<scratch>/pgdata <venv>/bin/python -m pytest ai_service/tests/test_external_api_alerts.py -q
"""
from __future__ import annotations

import importlib.util
import json
import logging
import os
import random
import re
import sys
import time
import types
import uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path

import pytest

SERVICE = Path(__file__).resolve().parent.parent / "app" / "services" / "external_api_alerts.py"

PACKAGE = "alerts_under_test"
for name, attrs in {
    PACKAGE: {"__path__": []},
    f"{PACKAGE}.services": {"__path__": [str(SERVICE.parent)]},
    f"{PACKAGE}.config": {"get_settings": lambda: None},
    f"{PACKAGE}.db": {"db_session": None},
}.items():
    sys.modules[name] = types.ModuleType(name)
    vars(sys.modules[name]).update(attrs)

spec = importlib.util.spec_from_file_location(f"{PACKAGE}.services.external_api_alerts", SERVICE)
alerts = importlib.util.module_from_spec(spec)
sys.modules[spec.name] = alerts
spec.loader.exec_module(alerts)
REAL_SETTINGS = alerts._settings

NOW = datetime(2026, 11, 6, 12, 0, tzinfo=timezone.utc)


def call(status="FAILED", http_status=500, error=None, minutes_ago=1):
    return {
        "status": status,
        "http_status": http_status,
        "error_message": error,
        "occurred_at": NOW - timedelta(minutes=minutes_ago),
    }


def test_five_failures_in_a_row_is_failing():
    problem = alerts.classify([call() for _ in range(5)], 5, NOW)

    assert (problem.kind, problem.consecutive, problem.http_status) == (alerts.FAILING, 5, 500)


def test_400s_count_too():
    assert alerts.classify([call(http_status=400) for _ in range(5)], 5, NOW).kind == alerts.FAILING


def test_fewer_than_the_threshold_is_nothing():
    assert alerts.classify([call() for _ in range(4)], 5, NOW) is None


def test_one_success_breaks_the_run():
    rows = [call(), call(), call("SUCCESS", 200), call(), call(), call()]

    assert alerts.classify(rows, 5, NOW) is None


def test_the_latest_call_succeeding_is_nothing():
    rows = [call("SUCCESS", 200)] + [call() for _ in range(10)]

    assert alerts.classify(rows, 5, NOW) is None


def test_a_run_that_stopped_over_an_hour_ago_is_no_longer_failing():
    rows = [call(minutes_ago=61) for _ in range(5)] + [call("SUCCESS", 200, minutes_ago=120)]
    assert alerts.classify(rows, 5, NOW) is None


def keyless(minutes_ago, http_status=None, error="Bodhi TTS error idle_timeout"):
    """A row from admin_core or the voice bot: failures only, no key."""
    return {**call(http_status=http_status, error=error, minutes_ago=minutes_ago), "key_hint": alerts.NO_KEY}


def test_failure_only_sources_alert_on_failures_within_the_hour():
    assert alerts.classify([keyless(1), keyless(5)], 2, NOW).kind == alerts.FAILING


def test_failure_only_sources_do_not_alert_on_old_failures_spread_out():
    # Sarvam: one failure an hour and more ago, with successes the voice bot never logs.
    assert alerts.classify([keyless(30), keyless(24 * 60 - 10)], 2, NOW) is None
    assert alerts.classify([keyless(17 * 60 + i) for i in range(100)], 2, NOW) is None


def test_failure_only_sources_still_open_out_of_credits_on_a_402():
    assert alerts.classify([keyless(100, http_status=402, error=None)], 2, NOW).kind == alerts.CREDITS


def test_a_keyless_credit_refusal_is_over_after_the_quiet_gap():
    # No success is ever logged without a key, so silence is the only sign of a top-up.
    assert alerts.classify([keyless(120, http_status=402)], 2, NOW).kind == alerts.CREDITS
    assert alerts.classify([keyless(121, http_status=402)], 2, NOW) is None
    assert alerts.classify([keyless(121, http_status=402)], 2, NOW, timedelta(minutes=180)).kind == alerts.CREDITS


def test_a_keyed_credit_refusal_ignores_the_quiet_gap():
    row = {**call(http_status=402, minutes_ago=600), "key_hint": "ab12"}
    assert alerts.classify([row], 5, NOW, timedelta(minutes=60)).kind == alerts.CREDITS


def test_other_keyless_failures_after_the_quiet_gap_are_failing_not_credits():
    rows = [keyless(1), keyless(5), keyless(200, http_status=402)]
    assert alerts.classify(rows, 2, NOW).kind == alerts.FAILING


def test_one_402_is_enough_for_out_of_credits():
    problem = alerts.classify([call(http_status=402)], 5, NOW)

    assert (problem.kind, problem.consecutive) == (alerts.CREDITS, 1)


def test_out_of_credits_stays_open_when_nobody_is_calling():
    assert alerts.classify([call(http_status=402, minutes_ago=600)], 5, NOW).kind == alerts.CREDITS


def test_out_of_credits_is_found_behind_a_newer_network_error():
    rows = [call(http_status=None, error="ReadTimeout"), call(http_status=402)]

    assert alerts.classify(rows, 5, NOW).kind == alerts.CREDITS


def test_a_success_after_a_402_clears_it_once_the_402_has_settled():
    # A minute after the 402 is too soon: a low balance still lets small calls through.
    assert alerts.classify([call("SUCCESS", 200), call(http_status=402, minutes_ago=2)], 5, NOW).kind == alerts.CREDITS
    assert alerts.classify([call("SUCCESS", 200), call(http_status=402, minutes_ago=31)], 5, NOW) is None


OUT_OF_CREDITS_WORDINGS = [
    'HTTP 400: Bad Request: {"message":"Not enough credits"}',
    "Your credit balance is too low to access the API",
    "You exceeded your current quota",
    "insufficient_quota",
    "Insufficient balance",
    "WATI sendSessionFile result=false: out of credits",
    "received 1003 (unsupported data) Credits exhausted; then sent 1003 (unsupported data) Credits exhausted",
    "Your credits have been exhausted",
    '{"error": {"message": "No credits available.", "code": "insufficient_quota_error"}}',
    "No credits available.",
    "server rejected WebSocket connection: HTTP 402",
    "HTTP/1.1 402",
    'HTTP 429: Too Many Requests: {"error": {"code": "seat_budget_exhausted_error"}}',
    # A real balance refusal stays one even when it also mentions a rate.
    "insufficient_quota: limit is 60 requests per minute",
    "Quota exceeded for this billing period",
    "You exceeded your current quota, please check your plan and billing details",
    "Seat budget exhausted for this workspace",
    "status_code: 402",
    "status code 402",
    '{"status_code": 402}',
    "server answered with response 402",
    "HTTP 402",
    "This request requires more credits, or fewer max_tokens",
    "Exhausted balance. Top up at fal.ai/dashboard/billing",
    "User is locked. Reason: balance exhausted",
    "You have 0 credits",
    "You have no remaining credits",
    "no credits left",
    "Insufficient funds",
    "Payment Required",
    "payment_required",
    "Payment required: no active plan",
    '{"error": "payment_required", "retry": false}',
    "This request exceeds your quota of 10000. You have 5 credits remaining, while 300 are required.",
    "Your prepayment credits are depleted",
    "Billing hard limit has been reached",
    "billing_hard_limit_reached",
    "This account does not have enough credits",
    "You don't have enough credits",
    "Insufficient account balance",
    "Error code: 402",
    "[status: 402]",
    # The HTTP phrase of every 429 is not the vendor calling it a rate limit.
    '{"body": {"error": {"message": "You exceeded your current quota, please check your plan and billing details"}},'
    ' "reason": "Too Many Requests", "status": 429}',
    "HTTP 429: Too Many Requests: You exceeded your current quota",
    "Your account is not active, please check your billing details on our website.",
    "You have reached your specified API usage limits. You will regain access on 2026-12-01 at 00:00 UTC.",
    "You've reached your usage limit. Add credits to continue",
    "Credit limit reached",
    "Account balance is too low",
    "Balance is insufficient",
    "Your credits have run out",
    "You have used up all your credits",
    "You have zero credits remaining",
    "Account suspended due to negative balance",
    "Key refused: invalid, revoked or out of credit. Your credit balance is 0",
    "Plan used 500 of 500, 0 credits remaining",
]


@pytest.mark.parametrize("error", OUT_OF_CREDITS_WORDINGS)
def test_vendors_saying_the_balance_is_gone(error):
    assert alerts.looks_out_of_credits(400, error)


LOOK_ALIKES = [
    "HTTP 400: Bad Request",
    "ReadTimeout",
    "HTTP 429: Too Many Requests",
    "429 Too Many Requests",
    "rate limit exceeded",
    "Rate limit reached: too many requests",
    "Quota exceeded for quota metric 'Requests' and limit 'Requests per minute'",
    "Requests per minute quota exceeded",
    "You exceeded your current quota: GenerateRequestsPerMinutePerProjectPerModel",
    "Quota exceeded: 60 RPM",
    "Quota exceeded: 60 requests/min",
    # The voice bot's words for any bad telephony-voice key, most often a wrong or revoked one.
    "Key refused: invalid, revoked or out of credit",
    "Refused for capacity: too many sockets on this key",
    "HTTP 4021",
    "error 4020",
    "status_code: 4020",
    "response 14025",
    "port 4021 refused",
    "credited 402 rows",
    "10 credits charged",
    "1.0 credits charged",
    "Quota exceeded: 100 requests per 60 seconds",
    "Quota exceeded: 1 request per 1 minute",
    "Quota exceeded: too many concurrent requests",
    "Concurrency quota exceeded",
    "You exceeded your current quota. Please retry in 12s",
    "You exceeded your current quota. Please retry in 12.5 seconds",
    "Quota exceeded: rate limit",
    "quota exceeded (rate_limit)",
    "Quota exceeded for aiplatform.googleapis.com/generate_content_requests with base model: gemini",
    "Quota exceeded for aiplatform.googleapis.com/<hidden> with base model: gemini",
    "You exceeded your current quota, please check your plan and billing details. * Quota exceeded for "
    "metric: generativelanguage.googleapis.com/<hidden>, limit: 20",
    "request 402 of 500 timed out",
    "0 credits were charged for this failed request",
    "0 credits deducted",
    "0 credits have been used",
    "payment_required: false",
    '{"payment_required": false, "message": "Bad voice"}',
    '{"payment_required": 0}',
    "payment required = no",
    "payment_required: null",
    "response 402 bytes too short",
    "status 402 rows",
    "response: 402 ms",
    "Quota exceeded. Try again in 12 seconds",
    "Quota exceeded. Please try again in 7m12s",
    "Quota exceeded: too many requests",
    "Quota exceeded, please slow down",
    "Quota exceeded: 5 requests per hour",
    "Quota exceeded: 100 characters per sec",
    "Quota exceeded: 5 requests/s",
    "Quota exceeded: 300 RPS",
    "Quota exceeded: 300RPM",
    "Quota exceeded: 40000 TPM",
    "Quota exceeded: max 5 simultaneous sessions",
    "Quota exceeded for this minute",
    '{"error": "Too Many Requests", "message": "Quota exceeded"}',
    "Quota exceeded: try again later",
    "Quota exceeded, please retry later",
    "Quota exceeded: request throttled",
    "Quota exceeded: burst limit",
    "Quota exceeded: max 3 parallel sessions",
    "Quota exceeded: 60 requests a minute",
    "Quota exceeded: 10 calls every minute",
    "Quota exceeded: daily request limit, resets at midnight",
    "Quota exceeded, retry-after: 12",
    "You've reached your usage limit. Try again in 5 minutes",
    "This call used 0 credits",
    "Cost: 0 credits",
    "0 credits will be charged",
    "You were charged 0 credits for this request",
    '{"credits_used": 0, "message": "internal"}',
    '{"code": 402, "message": "Bad voice"}',
]


@pytest.mark.parametrize("error", [None, *LOOK_ALIKES])
def test_ordinary_failures_are_not_out_of_credits(error):
    assert not alerts.looks_out_of_credits(400, error)


def answer(body=None, status=429, reason="Too Many Requests"):
    """response_summary as all three writers store it for an HTTP error."""
    return {"status": status, "reason": reason, **({"body": body} if body is not None else {})}


NO_CREDITS_HIDDEN_CODE = answer({"error": {"message": "No credits available.", "code": "<hidden>"}})
SEAT_BUDGET = answer({"error": {"message": "Seat limit.", "code": "seat_budget_exhausted_error"}})


def http_error(response, **kwargs):
    """A row as _RECENT_CALLS returns it for an HTTP error: no error_message, only the answer."""
    row = call(http_status=response["status"], error=None, **kwargs)
    return {**row, "key_hint": alerts.NO_KEY, "response_text": json.dumps(response)}


@pytest.mark.parametrize("response, shown", [
    (NO_CREDITS_HIDDEN_CODE, "No credits available."),
    (SEAT_BUDGET, "Seat limit."),
], ids=["code hidden", "code present"])
def test_an_answer_saying_the_money_is_gone_is_out_of_credits(response, shown):
    problem = alerts.classify([http_error(response)], 5, NOW)

    assert (problem.kind, problem.http_status, problem.error) == (alerts.CREDITS, 429, shown)


def test_an_answer_about_a_rate_limit_is_not_out_of_credits():
    rate = http_error(answer({"error": {"message": "Quota exceeded for aiplatform.googleapis.com/<hidden>"}}))

    assert alerts.classify([rate], 5, NOW) is None
    assert alerts.classify([rate, rate], 2, NOW).kind == alerts.FAILING


@pytest.mark.parametrize("response_text, shown", [
    (None, None),
    (json.dumps(answer()), "Too Many Requests"),
    (json.dumps(answer({"text": "slow\n down"})), "slow down"),
    (json.dumps(answer({"text": "<html><body>nginx</body></html>"})), "Too Many Requests"),
    (json.dumps(answer({"error": "Bad \"voice\""})), 'Bad "voice"'),
    (json.dumps(answer({"error": {"message": "<hidden>"}, "detail": "Try later"})), "Try later"),
    (json.dumps(answer({"truncated_json": json.dumps({"error": {"message": "Too long"}})})), "Too long"),
    ('{"body": {"error": {"message": "cut in the mid', "cut in the mid"),
    ('{"body": {"error": {"code": 5', None),
])
def test_people_are_shown_the_vendors_words_not_json(response_text, shown):
    rows = [{**call(http_status=429), "response_text": response_text}] * 2

    assert alerts.classify(rows, 2, NOW).error == shown


def test_the_words_shown_are_short_and_our_own_error_message_comes_first():
    long = {**call(), "response_text": json.dumps(answer({"message": "x " * 250}))}
    named = {**call(error="ReadTimeout"), "response_text": json.dumps(answer({"message": "other"}))}

    assert alerts.classify([long] * 2, 2, NOW).error == ("x " * 250)[:alerts.MAX_ERROR_LENGTH]
    assert alerts.classify([named] * 2, 2, NOW).error == "ReadTimeout"


def shown(raw):
    """What people read for a failure whose text is `raw`."""
    return alerts.classify([call(error=raw)] * 2, 2, NOW).error


MASKED = [
    # Keys of several shapes. The credential word stays, so people know what was wrong.
    ("Incorrect API key provided: sk-live-AbCdEf0123456789AbCdEf0123456789", "Incorrect API key provided: <hidden>"),
    ("Incorrect API key=<hidden> sk-live-AbCdEf0123456789AbCdEf0123456789", "Incorrect API key=<hidden> <hidden>"),
    ("Incorrect API key=<hidden> ab12cd34ef", "Incorrect API key=<hidden> <hidden>"),
    ("bad sk-or-v1-0a1b2c3d4e5f60718293a4b5c6d7e8f9 sent", "bad <hidden> sent"),
    # Written in two parts: a made-up key in one piece has the shape code scanners report as real.
    ("AIza" + "SyA1b2C3d4E5f6G7h8I9j0K1l2M3n4O5p6Q refused", "<hidden> refused"),
    ("jwt eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl expired", "jwt <hidden> expired"),
    ("no match for 0123456789abcdef0123456789abcdef", "no match for <hidden>"),
    ("job 3f2b8c1e-9d4a-4e6f-8a7b-0c1d2e3f4a5b failed", "job <hidden> failed"),
    ("run abcdefghijklmnopqrstuvwx ended", "run <hidden> ended"),
    ("token abc12345 rejected", "token <hidden> rejected"),
    ("password: hunter2024", "password: <hidden>"),
    ("Authorization: Bearer abcd.efgh", "Authorization: Bearer <hidden>"),
    ("Authorization: Basic dXNlcjpwYXNz", "Authorization: Basic <hidden>"),
    ("api_key='k-123456789'", "api_key='<hidden>'"),
    ("api-key=ABCDEFGH1", "api-key=<hidden>"),
    # People.
    ("Message undeliverable to 919876543210", "Message undeliverable to <hidden>"),
    ("destination +919876543210 is not a valid number", "destination <hidden> is not a valid number"),
    ("call to +91 98765 43210 failed", "call to <hidden> failed"),
    ("call to 98765-43210 failed", "call to <hidden> failed"),
    ("call to 080 2345 6789 failed", "call to <hidden> failed"),
    ("call to +1 (415) 555-0132 failed", "call to <hidden> failed"),
    ("call to +44.7700.900123 failed", "call to <hidden> failed"),
    ("call to +44 7700 900\u2011123 failed", "call to <hidden> failed"),
    ("no account for riya.jain+x@mail.example.co.in.", "no account for <hidden>."),
    ("email=riya%40example.com", "email=<hidden>"),
    ("vpa riya@okbank declined", "vpa <hidden> declined"),
    ("2026-11-06 12:00:00 to 9876543210", "2026-11-06 12:00:00 to <hidden>"),
    # Names and codes that stay readable have shapes a key does not have.
    ("bad AbCd1234EfGh5678IjKlError", "bad <hidden>"),
    ("bad ABCDEFGHIJKLMNOPQRSTUVWX", "bad <hidden>"),
    ("bad JBSWY3DPEHPK3PXPJBSWY3DPEHPK3PXP", "bad <hidden>"),
    # Separators and disguises.
    ("call to 98765/43210 failed", "call to <hidden> failed"),
    ("call to 98765_43210 failed", "call to <hidden> failed"),
    ("call to 98765|43210 failed", "call to <hidden> failed"),
    ("call to 98765*43210 failed", "call to <hidden> failed"),
    ("call to 98765\u200b43210 failed", "call to <hidden> failed"),
    ("no user riya&#64;example.com", "no user <hidden>"),
    ("no user riya\uff20example.com", "no user <hidden>"),
    # Short keys.
    ("keys: Zx9Qw7Er5Ty3, Mm9Qw7Er5Ty3", "keys: <hidden>, <hidden>"),
    ("tokens zx9qw7er5", "tokens <hidden>"),
    ("signature=zx9qw7er5", "signature=<hidden>"),
    ("auth: zx9qw7er5", "auth: <hidden>"),
    ("credentials: zx9qw7er5", "credentials: <hidden>"),
    ("pwd=zx9qw7er5", "pwd=<hidden>"),
    ("passphrase zx9qw7er5", "passphrase <hidden>"),
    ("Zx9Qw7Er5Ty3Ui1 is not a valid API key", "<hidden> is not a valid API key"),
    ("cannot use wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", "cannot use <hidden>"),
    # A word after a credential word is only what is wrong when nothing says that it is the value.
    ("key: disabledsecretvalue", "key: <hidden>"),
    ("key = disabledsecretvalue", "key = <hidden>"),
    ("password changedrecently", "password <hidden>"),
    ("API key disabled: zx9qw7er5", "API key disabled: <hidden>"),
    ("API key is zx9qw7er5", "API key is <hidden>"),
    ("signature zx9qw7er5", "signature <hidden>"),
    ("credentials = verificationfailed", "credentials = <hidden>"),
] + [(same, same) for same in (
    "HTTP 429: Too Many Requests",
    "Rate limited, retry in 12 seconds",
    "This request exceeds your quota of 10000. You have 5 credits remaining",
    "limit 10000. 60000 were asked for",
    "insufficient_quota_error",
    "seat_budget_exhausted_error",
    "code rate_limit_exceeded_for_this_model",
    "since 2026-11-06T12:00:00Z",
    "since 2026-11-06 12:00:00.123456, for 3 h",
    "resets on 06-11-2026 at 05:30",
    "costs 0.42 USD, 1,000,000 characters",
    "max_tokens is 128000",
    "Key refused: invalid, revoked or out of credit",
    "received 1003 (unsupported data) Credits exhausted; then sent 1003 (unsupported data) Credits exhausted",
    "SocketTimeoutException",
    "UnknownHostException",
    "SSLHandshakeException",
    "ConnectTimeoutException",
    "ResourceAccessException",
    "NoHttpResponseException",
    "ServerDisconnectedError",
    "ClientConnectorError",
    "ConnectionTimeoutError",
    "java.net.SocketTimeoutException: Read timed out",
    "API_KEY_SERVICE_BLOCKED",
    "RESOURCE_EXHAUSTED",
    "failed at 10:15:30.123",
    "resets on 06/11/2026",
    "POST /text-to-speech/v2 with claude-sonnet-4.5",
    "API key disabled",
    "API key suspended by administrator.",
    "Authorization required",
    "Authentication required",
    "Signature verification failed",
    "Signature mismatch",
    "Invalid credentials provided",
)]


@pytest.mark.parametrize("raw, expected", MASKED)
def test_keys_numbers_and_addresses_are_hidden_from_people(raw, expected):
    assert shown(raw) == expected
    assert shown(expected) == expected


def test_no_long_code_or_number_survives_in_any_mix():
    rng = random.Random(20261225)
    words = ["error", "key", "token:", "for", "to", "=", "\n", "HTTP 429", "2026-11-06", "+", "-", ".", "\"", "\u2026", "@"]
    alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789_-"
    for _ in range(600):
        parts = []
        for _ in range(rng.randint(1, 12)):
            parts.append(rng.choice([
                rng.choice(words),
                "".join(rng.choices(alphabet, k=rng.randint(1, 60))),
                "".join(rng.choices("0123456789", k=rng.randint(1, 16))),
            ]))
        raw = rng.choice(["", " ", ", "]).join(parts)
        text = shown(raw)
        runs = re.findall(r"[A-Za-z0-9_-]{20,}", text)
        assert not [r for r in runs if re.search(r"[A-Z0-9]", r)], raw
        assert not re.search(r"\d{8,}", text), raw


def test_masking_comes_before_the_cut_and_covers_text_that_arrives_cut():
    key = "sk-live-AbCdEf0123456789AbCdEf0123456789"
    assert "sk-live" not in shown("x " * 145 + key)
    cut = json.dumps({"body": {"error": {"message": "No such key as " + key}}})
    row = {**call(http_status=401), "response_text": cut[:cut.index(key) + 15]}
    assert alerts.classify([row] * 2, 2, NOW).error == "No such key as <hidden>"
    assert shown("No such number: 9876543… (612 chars)") == "No such number: <hidden>… (612 chars)"


@pytest.mark.parametrize("length", [300, 500])
@pytest.mark.parametrize("last, left", [
    ("call to " + number, "call to <hidden>") for number in
    ("+91 98765 4321", "+91 98765 43", "+91 98765 ", "+91 987", "+9", "98765 43", "9876", "98765/43")
] + [("no user riya.jain@", "no user <hidden>"), ("bad Zx9Qw7", "bad <hidden>"),
     ("bad ab12cd9876543210", "bad <hidden>"), ("wrong voice", "wrong voice")])
def test_a_text_as_long_as_the_voice_bots_limit_is_taken_as_cut(length, last, left):
    raw = ("x " * length)[-(length - len(last)):] + last
    assert len(raw) == length
    in_answer = {**call(), "response_text": json.dumps(answer({"message": raw}))}
    # Newlines and double spaces are gone from what is shown, but count in what was cut.
    spaced = {**call(), "response_text": json.dumps(answer({"message": raw.replace("x x ", "x\n\n ", 1)}))}

    for text in (alerts.mask_private(raw), alerts._vendor_words(in_answer["response_text"]),
                 alerts._vendor_words(spaced["response_text"])):
        assert text.endswith("x " + left)


def test_masking_that_breaks_shows_neither_an_error_nor_the_raw_text(monkeypatch):
    monkeypatch.setattr(alerts, "_PHONE", None)
    assert shown("call 9876543210") == "The error text could not be shown safely"


def test_masking_a_huge_text_is_quick():
    started = time.monotonic()
    for piece in ("a", "1", "a.", "aA", "Aa", "1/", "1 1\u2026", "&#6", "a<hidden>", "key ", "1 ", "a@", "a%", "eyJ.", "key a:"):
        shown(piece * (20000 // len(piece)))
    assert time.monotonic() - started < 5


GATEWAYS = ["api.razorpay.com", "sandbox.cashfree.com", "api.cashfree.com", "pay.easebuzz.in", "easebuzz.in",
            "api.stripe.com", "api.phonepe.com", "api-preprod.phonepe.com", "api-m.paypal.com",
            "api.sandbox.paypal.com", "api.ewaypayments.com", "secure.payu.in", "API.Stripe.com."]
DECLINED = answer({"error": "Payment failed due to insufficient balance in the account"}, status=400, reason="Bad Request")


@pytest.mark.parametrize("vendor", GATEWAYS)
@pytest.mark.parametrize("response", [DECLINED, answer({"error": {"code": "card_declined"}}, status=402)],
                         ids=["wording", "402"])
def test_a_declined_customer_is_not_our_account_out_of_credits(vendor, response):
    row = {**http_error(response), "vendor": vendor}

    assert alerts.classify([row], 5, NOW) is None
    assert alerts.classify([row] * 5, 5, NOW).kind == alerts.FAILING


@pytest.mark.parametrize("vendor", ["api.sarvam.ai", "api.plivo.com", "notstripe.com", None])
def test_the_same_answer_from_any_other_vendor_is_out_of_credits(vendor):
    assert alerts.classify([{**http_error(DECLINED), "vendor": vendor}], 5, NOW).kind == alerts.CREDITS


def test_every_gateway_the_http_capture_records_is_on_the_list():
    from alerts_under_test.services.integrated_vendors import INTEGRATED_VENDORS

    names = {"Razorpay", "Cashfree", "Easebuzz", "Stripe", "PhonePe", "PayPal", "Eway"}
    found = {name: domains for name, domains in INTEGRATED_VENDORS if name in names}
    assert set(found) == names
    for name, domains in INTEGRATED_VENDORS:
        assert {alerts.is_payment_gateway(d) for d in domains} == {name in names}, name


def test_reminders_wait_for_the_repeat_interval():
    assert alerts.is_due(None, 6, NOW)
    assert not alerts.is_due(NOW - timedelta(hours=5, minutes=59), 6, NOW)
    assert alerts.is_due(NOW - timedelta(hours=6), 6, NOW)


def test_emails_keep_the_valid_distinct_addresses():
    assert alerts.parse_emails("a@b.co, not-an-email, a@b.co,,c@d.io ") == ["a@b.co", "c@d.io"]
    assert alerts.parse_emails(None) == []
    assert alerts.invalid_emails("a@b.co, not-an-email,") == ["not-an-email"]


def test_account_comes_from_the_key_details_staff_entered():
    details = {"OPENROUTER_API_KEY:ab12": {"account": "finance@example.com"}, "SERPER_API_KEYS:cd34": {"notes": "x"}}

    assert alerts.account_for(details, "ab12") == "finance@example.com"
    assert alerts.account_for(details, "cd34") is None
    assert alerts.account_for(details, "zzzz") is None


def notice(**kwargs):
    defaults = dict(event="opened", vendor="openrouter.ai", key_hint="ab12", kind=alerts.CREDITS,
                    consecutive=1, http_status=402)
    return alerts.Notice(**{**defaults, **kwargs})


@pytest.mark.parametrize(
    "kwargs, expected",
    [
        ({}, "API alert: openrouter.ai is out of credits"),
        ({"event": "reminder"}, "API alert: openrouter.ai is still out of credits"),
        ({"kind": alerts.FAILING}, "API alert: openrouter.ai is failing"),
        ({"event": "reminder", "kind": alerts.FAILING}, "API alert: openrouter.ai is still failing"),
        ({"event": "recovered"}, "API alert: openrouter.ai is working again"),
    ],
)
def test_subject_says_what_happened(kwargs, expected):
    assert alerts.subject_for([notice(**kwargs)]) == expected


def test_several_problems_share_one_email():
    subject = alerts.subject_for([notice(), notice(vendor="serper", kind=alerts.FAILING)])

    assert subject == "API alert: 2 updates, including openrouter.ai is out of credits"


def test_body_says_what_to_do_and_names_the_account():
    body = alerts.body_for([notice(account="finance@example.com")])

    assert "Top up the account" in body
    assert "Key ending ab12" in body
    assert "finance@example.com" in body


def test_body_says_when_the_account_is_unknown():
    assert "may be an institute&#x27;s own key" in alerts.body_for([notice()])


def test_body_escapes_what_a_vendor_said():
    body = alerts.body_for([notice(error="<script>alert(1)</script>")])

    assert "<script>" not in body
    assert "&lt;script&gt;" in body


class FakeDb:
    """Answers evaluate()'s lock check; anything further would fail the test."""

    def __init__(self, locked):
        self.locked = locked

    def execute(self, *_args, **_kwargs):
        locked = self.locked

        class Result:
            @staticmethod
            def scalar():
                return locked

        return Result()


def test_another_replica_holding_the_lock_means_this_one_does_nothing():
    assert alerts.evaluate(FakeDb(False), NOW) is None


def test_whatsapp_numbers_get_their_country_code_and_bad_ones_are_named():
    assert alerts.parse_phones("+91 98765 43210, 9876543210, 09876543211, 0044 7700 900123, 12345") == [
        "919876543210", "919876543211", "447700900123",
    ]
    assert alerts.parse_phones(None) == []
    assert alerts.invalid_phones("9876543210, 12345, abc,") == ["12345", "abc"]
    assert len(alerts.parse_phones(",".join(f"98765432{i:02d}" for i in range(30)))) == alerts.MAX_PHONES


def test_whatsapp_fields_fill_the_health_check_template():
    fields = alerts.whatsapp_fields([notice(account="finance@example.com", http_status=402)], now=NOW)

    assert set(fields) == {"1", "2", "3", "4", "5"}
    assert fields["1"] == "API alert: openrouter.ai is out of credits"
    assert fields["2"] == "openrouter.ai"
    assert fields["3"] == "finance@example.com (key ending ab12)"
    assert "Top up the account" in fields["4"] and "Last status 402." in fields["4"]
    assert fields["5"] == "06 Nov 2026 05:30 PM IST"


def test_whatsapp_fields_are_text_meta_accepts():
    long_error = "line one\nline two\t" + "x     " * 400
    fields = alerts.whatsapp_fields(
        [notice(error=long_error), notice(vendor="serper", kind=alerts.FAILING, key_hint="****")], now=NOW)

    for value in fields.values():
        assert value, "Meta refuses an empty field"
        assert "\n" not in value and "\t" not in value and "     " not in value
    assert len(fields["4"]) <= alerts.WHATSAPP_DETAILS_LIMIT
    assert fields["2"] == "openrouter.ai, serper"
    assert "key too short to show" in fields["3"]


def test_the_template_is_the_approved_health_check_one_unless_overridden(monkeypatch):
    monkeypatch.delenv("EXTERNAL_API_ALERT_WHATSAPP_TEMPLATE", raising=False)
    assert alerts.whatsapp_template() == "vacademy_server_health_check_utility"
    monkeypatch.setenv("EXTERNAL_API_ALERT_WHATSAPP_TEMPLATE", "other_utility")
    assert alerts.whatsapp_template() == "other_utility"


def test_recipients_count_when_either_channel_has_someone():
    assert not alerts.Recipients([], [])
    assert alerts.Recipients([], ["919876543210"])
    assert alerts.Recipients(["a@b.co"], [])


def test_whatsapp_payload_is_the_health_check_format():
    fields = {"2": "openrouter.ai", "1": "API alert: x", "10": "ten", "3": "k", "4": "d", "5": "t"}
    payload = alerts.whatsapp_payload("919876543210", "vacademy_server_health_check_utility", fields)

    assert payload["messaging_product"] == "whatsapp"
    assert payload["to"] == "919876543210"
    assert payload["type"] == "template"
    assert payload["template"]["name"] == "vacademy_server_health_check_utility"
    assert payload["template"]["language"] == {"code": "en"}
    params = payload["template"]["components"][0]["parameters"]
    assert [p["text"] for p in params] == ["API alert: x", "openrouter.ai", "k", "d", "t", "ten"]
    assert all(p["type"] == "text" for p in params)


def test_meta_refusals_are_reported_in_metas_words():
    body = {"error": {"code": 132001, "message": "(#132001) Template name does not exist in the translation",
                      "error_data": {"details": "template name (x) does not exist in en"}}}
    assert alerts.meta_error(body) == "(#132001) template name (x) does not exist in en"
    assert alerts.meta_error({"error": {"message": "Invalid OAuth access token"}}) == "Invalid OAuth access token"
    assert alerts.meta_error("not json") == "refused"


def test_without_the_token_every_number_is_reported_not_silently_skipped(monkeypatch):
    import asyncio

    monkeypatch.delenv("WHATSAPP_ACCESS_TOKEN_VIDYAYATAN", raising=False)
    monkeypatch.delenv("WHATSAPP_PHONE_NUMBER_ID_VIDYAYATAN", raising=False)
    results = asyncio.run(alerts.send_whatsapp(["919876543210", "447700900123"], {"1": "a"}))

    assert [r["success"] for r in results] == [False, False]
    assert "WHATSAPP_ACCESS_TOKEN_VIDYAYATAN" in results[0]["error"]


def free(status="SUCCESS", minutes_ago=1, http_status=200):
    return {**call(status, http_status=http_status, minutes_ago=minutes_ago), "operation": "POST /api/v1 (free model)"}


def test_a_free_model_answering_does_not_clear_out_of_credits():
    rows = [free(minutes_ago=1), free(minutes_ago=2), call(http_status=402, minutes_ago=3)]

    problem = alerts.classify(rows, threshold=5, now=NOW)

    assert problem.kind == alerts.CREDITS
    assert problem.http_status == 402


def test_free_model_calls_do_not_break_a_failing_run():
    rows = [call(minutes_ago=1), free(minutes_ago=2), call(minutes_ago=3), free(minutes_ago=4),
            call(minutes_ago=5), call(minutes_ago=6), call(minutes_ago=7)]

    assert alerts.classify(rows, threshold=5, now=NOW).kind == alerts.FAILING


def test_free_model_failures_alone_are_not_an_api_problem():
    rows = [free("FAILED", minutes_ago=i, http_status=429) for i in range(1, 10)]

    assert alerts.classify(rows, threshold=5, now=NOW) is None


def test_a_small_paid_call_getting_through_right_after_a_402_is_not_a_recovery():
    rows = [call("SUCCESS", http_status=200, minutes_ago=1),
            call(http_status=402, error="This request requires more credits, can only afford 900", minutes_ago=5),
            call("SUCCESS", http_status=200, minutes_ago=6)]

    assert alerts.classify(rows, threshold=5, now=NOW).kind == alerts.CREDITS


def test_paid_calls_succeeding_well_after_the_last_402_clear_it():
    rows = [call("SUCCESS", http_status=200, minutes_ago=1), call(http_status=402, minutes_ago=45)]

    assert alerts.classify(rows, threshold=5, now=NOW) is None


def test_recovery_needs_a_paid_call_not_a_free_one():
    paid = alerts.paid_calls([free(minutes_ago=1), call(http_status=402, minutes_ago=2)])

    assert [r["status"] for r in paid] == ["FAILED"]
    assert alerts.is_free_call(free()) and not alerts.is_free_call(call())


def test_calls_logged_without_a_key_are_named_as_such():
    assert alerts.key_label(alerts.NO_KEY) == "Key not recorded by the service that called it"
    assert alerts.key_label("ab12") == "Key ending ab12"
    assert "Key not recorded" in alerts.body_for([notice(vendor="api.plivo.com", key_hint=alerts.NO_KEY)])
    assert "key not recorded" in alerts.whatsapp_fields([notice(key_hint=alerts.NO_KEY)], now=NOW)["3"]


def test_java_services_rows_are_read_even_without_a_key():
    sql = str(alerts._RECENT_CALLS)
    assert "COALESCE(source_service, 'ai') <> 'ai'" in sql
    assert "COALESCE(key_hint, :no_key)" in sql


def test_plivo_402s_with_no_key_open_out_of_credits():
    rows = [call(http_status=402, minutes_ago=i) for i in range(1, 4)]
    assert alerts.classify(rows, threshold=2, now=NOW).kind == alerts.CREDITS


# --- evaluate() with its real SQL, on Postgres ---------------------------------------------------

MIGRATIONS = Path(__file__).resolve().parents[2] / "admin_core_service/src/main/resources/db/migration"
VENDOR = "api.speech.example"


def _server_url():
    url = os.environ.get("AI_LIMITS_PG_URL")
    if url:
        return url
    data = os.environ.get("AI_LIMITS_PGDATA")
    if not data:
        return None
    pgserver = pytest.importorskip("pgserver")
    uri = pgserver.get_server(data, cleanup_mode=None).get_uri()
    return uri.replace("postgresql://", "postgresql+psycopg://", 1)


@pytest.fixture(scope="module")
def pg():
    base = _server_url()
    if not base:
        pytest.skip("no Postgres: set AI_LIMITS_PG_URL or AI_LIMITS_PGDATA")
    from sqlalchemy import create_engine, text
    from sqlalchemy.engine import make_url

    name = f"alerts_{uuid.uuid4().hex[:10]}"
    admin = create_engine(base, isolation_level="AUTOCOMMIT")
    with admin.connect() as c:
        c.execute(text(f'CREATE DATABASE "{name}"'))
    engine = create_engine(make_url(base).set(database=name))
    with engine.begin() as c:
        for migration in ("external_api_call_log", "external_api_alert", "ai_platform_settings"):
            [path] = MIGRATIONS.glob(f"V*__{migration}.sql")
            c.exec_driver_sql(path.read_text(encoding="utf-8"))
    yield engine
    engine.dispose()
    with admin.connect() as c:
        c.execute(text(f'DROP DATABASE "{name}" WITH (FORCE)'))
    admin.dispose()


class Clock:
    """Calls and sweeps at minutes from a start time. Only the settings are stubbed."""

    def __init__(self, engine):
        from sqlalchemy.orm import Session

        self.start = datetime.now(timezone.utc)
        self.db = Session(engine)

    def run(self, sql, **params):
        from sqlalchemy import text

        return self.db.execute(text(sql), params)

    def log(self, minute, error=None, http_status=None, status="FAILED", key_hint=None, source="voice-bot",
            operation="call", response=None, vendor=VENDOR):
        self.run(
            "INSERT INTO external_api_call_log (occurred_at, vendor, source_service, operation, status, http_status,"
            " key_hint, error_message, response_summary) VALUES (:at, :vendor, :source, :operation, :status,"
            " :http_status, :key_hint, :error, CAST(:response AS jsonb))",
            at=self.start + timedelta(minutes=minute), vendor=vendor, source=source, operation=operation,
            status=status, http_status=http_status, key_hint=key_hint, error=error,
            response=None if response is None else json.dumps(response))
        self.db.commit()

    def sweep(self, minute):
        self.notices = alerts.evaluate(self.db, self.start + timedelta(minutes=minute))
        return [(n.event, n.kind) for n in self.notices]

    def rows(self):
        """What the sweep reads."""
        return self.db.execute(alerts._RECENT_CALLS, {
            "lookback": alerts.LOOKBACK_HOURS, "max_rows": alerts.MAX_ROWS_PER_KEY, "no_key": alerts.NO_KEY,
            "max_answer": alerts.MAX_ANSWER_LENGTH, "free_calls": f"%{alerts.FREE_MODEL_MARK}",
        }).mappings().all()

    def alert(self):
        return self.run("SELECT * FROM external_api_alert").mappings().one()


@pytest.fixture
def clock(pg, monkeypatch):
    monkeypatch.setattr(alerts, "_settings", lambda _db: (
        alerts.Recipients(["a@b.co"], []), 2, 6.0, timedelta(minutes=120)))
    clock = Clock(pg)
    clock.run("TRUNCATE external_api_call_log, external_api_alert, ai_platform_settings")
    clock.db.commit()
    yield clock
    clock.db.close()


OPENED_CREDITS = [("opened", alerts.CREDITS)]
OPENED_FAILING = [("opened", alerts.FAILING)]
KEYED = {"key_hint": "ab12", "source": "ai"}


@pytest.mark.parametrize("key", [{}, KEYED], ids=["keyless", "keyed"])
def test_failing_turning_into_out_of_credits_is_announced_once(clock, key):
    clock.log(0, "idle_timeout", **key)
    clock.log(1, "idle_timeout", **key)
    assert clock.sweep(2) == OPENED_FAILING

    clock.log(3, "1003 Credits exhausted", **key)
    assert clock.sweep(5) == OPENED_CREDITS
    assert clock.alert()["opened_at"] == clock.start + timedelta(minutes=2)
    clock.log(8, "1003 Credits exhausted", **key)
    assert clock.sweep(10) == []
    clock.log(360, "1003 Credits exhausted", **key)
    assert clock.sweep(364) == []
    assert clock.sweep(365) == [("reminder", alerts.CREDITS)]


def test_an_escalation_nobody_received_is_tried_again(clock):
    clock.log(0, "idle_timeout")
    clock.log(1, "idle_timeout")
    clock.sweep(2)
    clock.log(3, http_status=402)
    assert clock.sweep(5) == OPENED_CREDITS
    alerts.release(clock.db, clock.notices)

    assert clock.sweep(10) == OPENED_CREDITS
    assert clock.sweep(15) == []


def test_recovery_is_told_when_the_escalation_never_arrived(clock):
    clock.log(0, "idle_timeout", **KEYED)
    clock.log(1, "idle_timeout", **KEYED)
    assert clock.sweep(2) == OPENED_FAILING
    clock.log(3, http_status=402, **KEYED)
    assert clock.sweep(5) == OPENED_CREDITS
    alerts.release(clock.db, clock.notices)
    clock.log(36, http_status=200, status="SUCCESS", **KEYED)

    assert clock.sweep(40) == [("recovered", alerts.CREDITS)]


def test_nobody_hears_of_a_recovery_when_nothing_was_ever_delivered(clock):
    clock.log(0, "idle_timeout", **KEYED)
    clock.log(1, "idle_timeout", **KEYED)
    clock.sweep(2)
    alerts.release(clock.db, clock.notices)
    clock.log(3, http_status=402, **KEYED)
    assert clock.sweep(5) == OPENED_CREDITS
    alerts.release(clock.db, clock.notices)
    clock.log(36, http_status=200, status="SUCCESS", **KEYED)

    assert clock.sweep(40) == []


def test_a_muted_alert_stays_silent_when_it_escalates(clock):
    clock.log(0, "idle_timeout")
    clock.log(1, "idle_timeout")
    clock.sweep(2)
    clock.run("UPDATE external_api_alert SET muted = TRUE")
    clock.log(3, http_status=402)

    assert clock.sweep(5) == []


def test_a_keyless_credit_alert_ends_after_the_quiet_gap_and_the_next_one_is_new(clock):
    clock.log(0, http_status=402)
    assert clock.sweep(1) == OPENED_CREDITS
    assert clock.sweep(120) == []
    assert clock.alert()["is_open"]

    assert clock.sweep(125) == []  # closes without claiming that it works again
    assert not clock.alert()["is_open"]
    assert clock.sweep(400) == []  # and no "still out of credits" after the six-hour reminder time

    clock.log(410, http_status=402)
    assert clock.sweep(411) == OPENED_CREDITS
    assert clock.alert()["opened_at"] == clock.start + timedelta(minutes=411)


def test_refusals_still_arriving_keep_one_alert_with_normal_reminders(clock):
    told = []
    for minute in range(0, 14 * 60, 5):
        clock.log(minute, "1003 Credits exhausted")
        told += [(minute, event) for event, _kind in clock.sweep(minute)]

    assert told == [(0, "opened"), (360, "reminder"), (720, "reminder")]
    assert clock.alert()["opened_at"] == clock.start


def test_a_keyed_credit_alert_still_waits_for_a_success(clock):
    clock.log(0, http_status=402, **KEYED)
    assert clock.sweep(1) == OPENED_CREDITS
    assert clock.sweep(300) == []
    assert clock.alert()["is_open"]
    assert clock.sweep(361) == [("reminder", alerts.CREDITS)]

    clock.log(370, http_status=200, status="SUCCESS", **KEYED)
    assert clock.sweep(371) == [("recovered", alerts.CREDITS)]
    assert not clock.alert()["is_open"]


@pytest.mark.parametrize("key", [{}, KEYED], ids=["keyless", "keyed"])
def test_newer_failures_of_another_kind_do_not_hide_a_credit_refusal(clock, key):
    clock.log(0, "1003 Credits exhausted", **key)
    for i in range(alerts.MAX_ROWS_PER_KEY + 20):
        clock.log(1 + i / 60, "idle_timeout", **key)

    assert clock.sweep(5) == OPENED_CREDITS


def test_a_success_older_than_the_newest_hundred_still_clears_a_credit_refusal(clock):
    clock.log(0, http_status=402, **KEYED)
    clock.log(1, http_status=200, status="SUCCESS", **KEYED)
    clock.log(2, http_status=200, status="SUCCESS", operation="POST /v1" + alerts.FREE_MODEL_MARK, **KEYED)
    for i in range(alerts.MAX_ROWS_PER_KEY + 20):
        clock.log(40 + i / 60, "idle_timeout", **KEYED)

    assert clock.sweep(45) == OPENED_FAILING


@pytest.mark.parametrize("response", [NO_CREDITS_HIDDEN_CODE, SEAT_BUDGET], ids=["code hidden", "code present"])
def test_the_answer_of_an_http_error_is_read_from_its_row(clock, response):
    clock.log(0, http_status=429, response=response)

    [row] = clock.rows()
    assert row["error_message"] is None
    assert json.loads(row["response_text"]) == response
    assert clock.sweep(1) == OPENED_CREDITS
    assert clock.alert()["last_error"] == response["body"]["error"]["message"]


def test_the_answer_is_bounded_and_only_read_for_failures(clock):
    clock.log(0, http_status=500, response=answer({"text": "x" * 4000}, status=500))
    clock.log(1, http_status=200, status="SUCCESS", response={"credits": 1})

    assert [r["response_text"] and len(r["response_text"]) for r in clock.rows()] == [None, alerts.MAX_ANSWER_LENGTH]


def test_a_failed_send_does_not_undo_a_newer_claim_by_another_replica(clock):
    clock.log(0, "idle_timeout")
    clock.log(1, "idle_timeout")
    assert clock.sweep(2) == OPENED_FAILING
    slow_replica = clock.notices

    clock.log(3, http_status=402)
    assert clock.sweep(7) == OPENED_CREDITS  # the other replica, and its email goes out
    alerts.release(clock.db, slow_replica)

    assert clock.alert()["last_notified_at"] == clock.start + timedelta(minutes=7)
    assert clock.sweep(12) == []


def test_keyless_refusals_further_apart_than_the_quiet_gap_are_each_announced(clock):
    # Accepted: a missed second outage would be worse than a few extra true messages.
    told = []
    for minute in range(0, 12 * 60, 5):
        if minute % 180 == 0:
            clock.log(minute, http_status=402)
        told += [(minute, event) for event, _kind in clock.sweep(minute)]

    assert told == [(0, "opened"), (180, "opened"), (360, "opened"), (540, "opened")]


@pytest.mark.parametrize("older", [{"http_status": 402}, {"http_status": 429, "response": NO_CREDITS_HIDDEN_CODE}],
                         ids=["402", "wording"])
@pytest.mark.parametrize("newer", ["timeout after {} ms", "Quota exceeded: {} requests per minute"])
def test_many_different_newer_messages_neither_hide_a_refusal_nor_grow_the_result(clock, older, newer):
    clock.log(0, **older, **KEYED)
    for i in range(300):
        clock.log(1 + i / 60, newer.format(i), http_status=400 + i % 2, **KEYED)

    assert len(clock.rows()) <= alerts.MAX_ROWS_PER_KEY + 10
    assert clock.sweep(10) == OPENED_CREDITS


REFUSED = {"http_status": 429, "response": answer({"error": {"message": "No credits available."}})}


@pytest.mark.parametrize("seed", range(6))
def test_request_ids_do_not_hide_a_refusal(clock, seed):
    rng = random.Random(seed)
    clock.log(0, **REFUSED)
    for i in range(300):
        request_id = str(uuid.UUID(int=rng.getrandbits(128), version=4))
        clock.log(1 + i / 60, http_status=500, response=answer(
            {"error": {"message": "Internal error", "request_id": request_id}}, 500, "Internal Server Error"))

    assert clock.sweep(10) == OPENED_CREDITS


@pytest.mark.parametrize("count, newer", [
    (300, "load balancer: no healthy upstream"),
    (300, "load balancer: exhausted connections"),
    (600, "timeout number {}"),
    (150, "payment service unavailable"),
    (150, "refund lookup failed"),
    (150, "response 402{} bytes"),
    (150, "Key refused: invalid, revoked or out of credit"),
])
def test_ordinary_failures_that_sound_like_money_do_not_hide_a_refusal(clock, count, newer):
    clock.log(0, **REFUSED)
    for i in range(count):
        clock.log(1 + i / 120, newer.format(i))

    assert clock.sweep(10) == OPENED_CREDITS


@pytest.mark.parametrize("seed", range(4))
@pytest.mark.parametrize("newer", [
    {"http_status": 500, "body": {"credits_used": 0, "message": "internal"}},
    {"http_status": 400, "body": {"code": 402, "message": "Bad voice"}},
    {"http_status": 500, "body": {"message": "credited 402 rows"}},
], ids=["credits_used", "code 402", "credited 402 rows"])
def test_answers_that_only_mention_credit_or_402_do_not_hide_a_refusal(clock, seed, newer):
    rng = random.Random(seed)
    clock.log(0, **REFUSED)
    for i in range(300):
        body = {**newer["body"], "request_id": str(uuid.UUID(int=rng.getrandbits(128), version=4))}
        clock.log(1 + i / 60, http_status=newer["http_status"], response=answer(body, newer["http_status"], "Error"))

    assert clock.sweep(10) == OPENED_CREDITS


def test_an_announced_refusal_is_not_announced_again_after_ordinary_failures(clock):
    clock.log(0, **REFUSED)
    assert clock.sweep(1) == OPENED_CREDITS
    for i in range(150):
        clock.log(2 + i / 60, "upstream load balancer error")
    assert clock.sweep(6) == []
    clock.log(8, **REFUSED)

    assert clock.sweep(11) == []


@pytest.mark.parametrize("status, response", [(400, DECLINED), (402, answer(status=402, reason="Payment Required"))])
def test_a_payment_gateway_only_ever_fails(clock, status, response):
    clock.log(0, http_status=status, response=response, source="admin_core", vendor="api.stripe.com")
    assert clock.sweep(1) == []
    clock.log(2, http_status=status, response=response, source="admin_core", vendor="api.stripe.com")
    assert clock.sweep(3) == OPENED_FAILING


@pytest.mark.parametrize("message, private", [
    ("Incorrect API key provided: sk-live-AbCdEf0123456789AbCdEf0123456789", "sk-live"),
    ("Message undeliverable to 919876543210", "9876543210"),
    ("destination +919876543210 is not a valid number", "9876543210"),
    ("No user riya.jain@example.com", "riya"),
])
def test_what_is_emailed_and_sent_to_whatsapp_holds_nothing_private(clock, message, private):
    from alerts_under_test.services.integrated_vendors import body_summary

    stored = answer(body_summary(json.dumps({"error": {"message": message}})), 401, "Unauthorized")
    assert private in json.dumps(stored)  # the row's own redaction misses it

    def sent():
        texts = [alerts.subject_for(clock.notices), alerts.body_for(clock.notices),
                 *alerts.whatsapp_fields(clock.notices, NOW).values()]
        return "\n".join(texts)

    for minute in range(3):
        clock.log(minute, http_status=401, response=stored, **KEYED)
    assert clock.sweep(3) == OPENED_FAILING
    assert "Last error" in sent() and "hidden" in sent() and private not in sent()
    assert private not in clock.alert()["last_error"]

    # A row written before masking existed.
    clock.run("UPDATE external_api_alert SET last_error = :raw", raw=message)
    clock.log(362, http_status=401, response=stored, **KEYED)
    assert clock.sweep(364) == [("reminder", alerts.FAILING)]
    assert "hidden" in sent() and private not in sent()

    clock.run("UPDATE external_api_alert SET last_error = :raw", raw=message)
    clock.log(365, http_status=200, status="SUCCESS", **KEYED)
    assert clock.sweep(366) == [("recovered", alerts.FAILING)]
    assert private not in sent()


def log_old_and_newer(clock, pairs):
    """A vendor for each pair: one row of the first text, then 101 newer ones of the second."""
    for i, (old, newer) in enumerate(pairs):
        clock.run(
            "INSERT INTO external_api_call_log (occurred_at, vendor, operation, status, key_hint, error_message)"
            " SELECT CAST(:start AS timestamptz) + n * interval '1 second', :vendor, 'call', 'FAILED', 'ab12',"
            " CASE WHEN n = 0 THEN :old ELSE :newer END FROM generate_series(0, 101) n",
            start=clock.start, vendor=f"vendor-{i}", old=old, newer=newer)


def test_every_out_of_credit_wording_is_found_behind_newer_failures(clock):
    # The SQL's credit_like must accept whatever looks_out_of_credits() accepts.
    log_old_and_newer(clock, [(wording, "idle_timeout") for wording in OUT_OF_CREDITS_WORDINGS])
    clock.sweep(5)

    assert [n.vendor for n in clock.notices if n.kind != alerts.CREDITS] == []
    assert len(clock.notices) == len(OUT_OF_CREDITS_WORDINGS)


def test_no_look_alike_hides_an_older_refusal(clock):
    # And it must not take what looks_out_of_credits() refuses for a refusal in plain words.
    log_old_and_newer(clock, [("No credits available.", wording) for wording in LOOK_ALIKES])
    clock.sweep(5)

    assert [LOOK_ALIKES[int(n.vendor[7:])] for n in clock.notices if n.kind != alerts.CREDITS] == []


@pytest.fixture
def store(clock, monkeypatch):
    """Settings read for real, from rows in ai_platform_settings."""
    from alerts_under_test.services import platform_settings_service as platform

    monkeypatch.setattr(alerts, "_settings", REAL_SETTINGS)

    def store(**settings):
        for key, value in {"alert_emails": "a@b.co", **settings}.items():
            clock.run("INSERT INTO ai_platform_settings (setting_key, setting_value) VALUES (:key, CAST(:value AS jsonb))",
                      key=f"external_apis.{key}", value=json.dumps(value))
        clock.db.commit()
        platform.invalidate_platform_settings_cache()

    yield store
    platform._cache.values = {}
    platform.invalidate_platform_settings_cache()


BAD_NUMBERS = ["abc", "", None, {}, 0, -10, 59, 100000]


@pytest.mark.parametrize("value", BAD_NUMBERS, ids=repr)
def test_a_bad_quiet_gap_falls_back_to_the_default_and_the_sweep_still_runs(clock, store, caplog, value):
    store(alert_credit_quiet_minutes=value)
    clock.log(0, http_status=402)

    with caplog.at_level(logging.WARNING, logger=alerts.logger.name):
        assert clock.sweep(1) == OPENED_CREDITS
    assert len([r for r in caplog.records if alerts.CREDIT_QUIET_SETTING in r.getMessage()]) == 1
    assert alerts._settings(clock.db)[3] == timedelta(minutes=120)


@pytest.mark.parametrize("value", ["abc", None, 0, 1000], ids=repr)
def test_the_other_numbers_fall_back_too(clock, store, value):
    store(alert_consecutive_failures=value, alert_repeat_hours=value)

    assert alerts._settings(clock.db)[1:3] == (5, 6)


def test_good_numbers_are_used_without_a_warning(clock, store, caplog):
    store(alert_consecutive_failures=2, alert_repeat_hours="168", alert_credit_quiet_minutes=60)

    recipients, *numbers = alerts._settings(clock.db)
    assert recipients.emails == ["a@b.co"]
    assert numbers == [2, 168, timedelta(minutes=60)]
    assert not caplog.records
