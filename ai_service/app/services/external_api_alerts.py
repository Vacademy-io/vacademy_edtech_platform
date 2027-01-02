"""Email and WhatsApp the team when a third-party API runs out of credits or keeps failing.

Every few minutes one replica reads the newest external_api_call_log rows of each API and key:
  * CREDITS: the current run of failures includes a 402 or the vendor saying the balance is gone.
    One call is enough, because nothing will succeed until someone tops up.
  * FAILING: the last `alert_consecutive_failures` calls all failed, with no success between.

An alert emails once, again every `alert_repeat_hours` while it lasts, and once more when a call
succeeds. One that goes from failing to out of credits is announced again at once. A key can be
muted from the portal. Messages carry the last four characters of a key at most, and quote a vendor
with keys, phone numbers and addresses hidden. Every problem in a pass shares one email, so an
outage does not send one per API.

WhatsApp goes to the numbers set on the portal, one message per pass, straight to Meta from the
Vidyayatan account exactly as community_service's server health check pages (same env vars, same
already-approved UTILITY template: status, host, ip, details, time), so it needs no new approval.

Covers what reaches external_api_call_log: calls with a key through httpx (httpx_capture) and
Serper, and the failures of admin_core and the voice bot. Those two log no key and no successes, so
their out-of-credits alert is over after `alert_credit_quiet_minutes` without another refusal.
"""
from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import re
import unicodedata
from dataclasses import dataclass, replace
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, Iterable, List, Mapping, Optional, Sequence, Tuple

from sqlalchemy import text

logger = logging.getLogger(__name__)

EMAILS_SETTING = "external_apis.alert_emails"
PHONES_SETTING = "external_apis.alert_whatsapp_phones"
THRESHOLD_SETTING = "external_apis.alert_consecutive_failures"
REPEAT_SETTING = "external_apis.alert_repeat_hours"
CREDIT_QUIET_SETTING = "external_apis.alert_credit_quiet_minutes"

SWEEP_SECONDS = 300
# No calls for this long and a run of failures is no longer news. An empty balance on a known key
# stays open for the whole lookback: it is still empty at 8am though nobody called overnight.
FAILING_WINDOW = timedelta(hours=1)
# An account running low refuses big requests (402 "can only afford N tokens") while small ones
# still go through. A refusal this recent keeps an out-of-credits alert open whatever succeeded
# since, so it does not flap between "out of credits" and "working again".
CREDITS_SETTLE = timedelta(minutes=30)
# Without a key there is never a success to say the account was topped up, so no refusal for this
# long is taken as over. The next refusal is announced as new. CREDIT_QUIET_SETTING overrides it.
# So an empty account called less often than this is announced at every refusal. Accepted: a few
# extra true messages cost less than a missed second outage.
CREDITS_QUIET = timedelta(minutes=120)
# Must match httpx_capture.FREE_MODEL_MARK. Free models answer with no credits on the account.
FREE_MODEL_MARK = " (free model)"
LOOKBACK_HOURS = 24
# Enough to report a long run. The highest threshold the setting allows is 50.
MAX_ROWS_PER_KEY = 100
MAX_RECIPIENTS = 20
MAX_ERROR_LENGTH = 300
# How much of the vendor's answer is read. Its message can sit behind a list of details, and a cut
# between "quota exceeded" and "per minute" would turn a rate limit into an empty account.
MAX_ANSWER_LENGTH = 2000
MAX_PHONES = 10
# Meta caps a template body at 1024 characters; the template's own words take some of it.
WHATSAPP_FIELD_LIMIT = 250
WHATSAPP_DETAILS_LIMIT = 600
# India when a number is written without its country code, as people here usually do.
DEFAULT_COUNTRY_CODE = "91"
IST = timezone(timedelta(hours=5, minutes=30))

CREDITS = "CREDITS"
FAILING = "FAILING"

_EMAIL = re.compile(r"^[^@\s,]+@[^@\s,]+\.[^@\s,]+$")
# After "0 credits": the price of a call, not a balance.
_CHARGED = r"(?![ _](?:(?:have|has|had)[ _]been[ _]|(?:will|would)[ _]be[ _])?(?:charged|deducted|used|consumed|billed|were|was)\b)"
# The same, said before "0 credits".
_COST = "".join(f"(?<!{word} )" for word in (
    "used", "used:", "charged", "cost", "cost:", "costs", "consumed", "deducted", "billed"))
# After "402": a size or a count, not a status.
_NOT_A_COUNT = (
    r"(?!\.\d)(?![ _-]*(?:bytes?|[kmg]i?b|ms|(?:milli)?sec(?:ond)?s?|s|min(?:ute)?s?|hours?|rows?|tokens?|chars?"
    r"|characters?|items?|records?|requests?|lines?|words?)\b)"
)
# A new wording here must also match credit_like in _RECENT_CALLS; a test holds the two together.
_OUT_OF_CREDITS = re.compile(
    r"insufficient[ _](?:(?:account|wallet|prepaid|available)[ _])?(?:credit|fund|balance|quota)"
    r"|(?:not|n't)(?: have)? enough credit|credit balance"
    r"|payment[ _]required(?![\"' :=]*(?:(?:false|null|none|0)\b|no\s*(?:[\"',;}\])]|$)))"
    # Not "Key refused: invalid, revoked or out of credit": the voice bot says that of any bad key.
    r"|(?<!revoked or )out of credit|requires more credits"
    r"|credits? (?:is |are |has been |have been )?(?:exhausted|depleted)|credits? (?:has |have )?run out"
    r"|used (?:up )?all (?:of )?your credits|credits? limit (?:is |was |has been )?(?:reached|exceeded)"
    r"|no (?:remaining )?credits? (?:available|left|remaining)"
    rf"|no remaining credits?|{_COST}(?:(?<![\d.,])0|(?<!non)(?<!non-)zero) credits{_CHARGED}"
    r"|exhausted balance|\bbalance (?:is |has been )?(?:exhausted|depleted|insufficient|too low)"
    r"|due to (?:an? )?negative balance|account is not active, please check your billing|seat[ _]budget[ _]exhausted"
    r"|billing[ _]hard[ _]limit"
    # ElevenLabs refuses one big request while a few credits are left.
    r"|exceeds your quota[\s\S]{0,200}?credits? remaining"
    rf"|\b(?:HTTP(?:/[\d.]+)?|(?:error|status)[ _]?code|status|response)[\"' :=]*402\b{_NOT_A_COUNT}",
    re.IGNORECASE,
)
# "Quota" and "usage limit" are also what some vendors call a rate limit. Those clear by themselves.
_QUOTA_GONE = re.compile(
    r"exceeded your current quota|quota exceeded|reached your (?:specified )?(?:API )?usage limit", re.IGNORECASE)
_RATE_QUOTA = re.compile(
    r"per[ _-]?(?:\d+[ _-]?)?(?:second|minute|hour|day)|per[ _-]?(?:\d+[ _-]?)?(?:secs?|mins?|hrs?)\b"
    r"|per \d+ ?[smh]\b|/ ?min(?:ute)?\b|\b\d+ ?[a-z]* ?/ ?(?:s|sec|second|h|hr|hour|d|day)\b"
    r"|(?<![a-z])[rt]p[smhd]\b|for this (?:second|minute|hour)"
    r"|concurren(?:t|cy)|simultaneous|slow down|rate[ _-]?limit|retry[ _-](?:in|after)[\"' :=]*\d"
    r"|(?:try again|retry) later|throttl|\bburst|\bparallel|daily (?:[a-z]+ )?(?:limit|quota)"
    r"|\b(?:an?|each|every) (?:second|minute|hour|day)\b"
    r"|(?:try again|resets?) (?:in|after) (?:\d[\d.]*|an?|a few) ?(?:ms|s|m|h|(?:milli)?sec(?:ond)?s?|min(?:ute)?s?|hrs?|hours?)(?![a-z])"
    # Not the HTTP phrase: every 429 carries it, also the ones that say the money is gone.
    r"|(?<!\"reason\": \")(?<!429: )(?<!429 )too many requests"
    # Google names the metric or service that hit its limit; its limits are all rates.
    r"|quota exceeded for [^\n]{0,200}?googleapis\.com",
    re.IGNORECASE,
)
# A payment gateway's "insufficient balance" and 402 are about the customer who was paying, whose
# card or account was declined. We hold no prepaid balance with a gateway, so it can never be out of
# credits; it can still be failing. Every writer names an HTTP vendor by its host, so these are
# domains, matched with their subdomains (api., sandbox., api-m., pay.).
PAYMENT_GATEWAY_DOMAINS = (
    "razorpay.com", "cashfree.com", "easebuzz.in", "stripe.com", "phonepe.com", "paypal.com",
    "ewaypayments.com", "payu.in", "payu.com",
)

HIDDEN = "<hidden>"
_UNREADABLE = "The error text could not be shown safely"
_PERSONAL = re.compile(
    r"eyJ[\w-]+(?:\.[\w-]+)+"  # a JWT, whose parts can each be short
    # An email address or a UPI id.
    r"|(?<![^\s@<>\"'(),;:=\[\]])[^\s@<>\"'(),;:=\[\]]+(?:@|%40)(?:[\w-]+(?:\.[\w-]+)+|[a-z][\w-]+)",
    re.IGNORECASE,
)
_CREDENTIAL = re.compile(
    r"((?P<word>keys?|tokens?|secrets?|passwords?|passwd|pwd|passphrase|bearer|authorization|auth|credentials?"
    r"|signatures?)(?![a-z])[\s:=\"'`(\[]+"
    # "key provided: X", "Authorization: Basic X", and "key=<hidden> X" where the writer's own
    # redaction hid the word before the key instead of the key.
    r"(?:[a-z]+\s*[:=][\s\"'`]*|(?:basic|bearer|is|was)\s+|<hidden>\s+(?=\S*\d))?)"
    r"(?![a-z]+\s*[:=]\s*<hidden>)(?P<value>[^\s,;\"'`&<>()\[\]]{7,}[^\s,;\"'`&<>()\[\]:=.])",
    re.IGNORECASE,
)
# After these, a lower-case word is what is wrong with the key: "API key disabled",
# "Signature verification failed", "Invalid credentials provided".
_SAYS_WHAT_IS_WRONG = re.compile(r"keys?|tokens?|bearer|authorization|auth|credentials?|signatures?", re.IGNORECASE)
_LONG_RUN = re.compile(r"[A-Za-z0-9_-]{20,}")
# Long runs that are names: insufficient_quota_error, RESOURCE_EXHAUSTED, SocketTimeoutException.
# For a call that got no answer the exception's name is the only diagnosis there is.
_NAME = re.compile(
    r"[a-z]+(?:_+[a-z]+)+|[A-Z]+(?:_[A-Z]+)+"
    r"|(?=.{1,60}$)(?=.*(?:Exception|Error|Timeout|Failure|Fault|Refused)$)(?:[A-Z]+[a-z]+){2,}")
# With an upper-case letter, a lower-case letter and a digit, this is a key: words have no such mix.
_MIXED_RUN = re.compile(r"[A-Za-z0-9_+/=-]{12,}")
# Text cut short: what is left of a key, number or address is too short for the rules above.
_CUT_NUMBER = re.compile(r"(?<!\d)\+?\(?(?:\d[\s().\u2010-\u2015/_|*-]{0,4}){1,7}(?=…)")
_CUT_WORD = re.compile(r"(?<![\w@.+%-])(?:[\w@.+%-]|<hidden>)+(?=…)")
# The voice bot cuts its texts at these lengths and leaves no mark.
CUT_LENGTHS = (300, 500)
_INVISIBLE = re.compile("[\u00ad\u200b-\u200f\u202a-\u202e\u2060-\u2064\ufeff]")
_DATE = re.compile(
    r"((?<![\d.+-])(?:(?:19|20)\d\d[-/](?:0[1-9]|1[0-2])[-/](?:0[1-9]|[12]\d|3[01])"
    r"|(?:0[1-9]|[12]\d|3[01])[-./](?:0[1-9]|1[0-2])[-./](?:19|20)\d\d)"
    r"(?:[T ]\d\d:\d\d(?::\d\d(?:\.\d{1,6})?)?)?(?![-.]?\d))"
)
# Digit groups up to four separators apart. "10000. 500" is two sentences, not a number.
_PHONE = re.compile(r"\+?\d(?:(?!\.\s)[\s().\u2010-\u2015/_|*-]{0,4}\d){7,}")
# Where vendors put their own words, in the order worth quoting. `reason` is the HTTP phrase.
_ANSWER_FIELDS = ("message", "error_description", "detail", "description", "error", "text", "reason")
# last_notified_at of an open alert whose people know it was failing but not yet that it is out of
# credits. The portal's list shows it as not notified.
NEVER_TOLD_KIND = datetime.fromtimestamp(0, timezone.utc)
_LOCK_KEY = "external_api_alerts"
_TRY_LOCK = text("SELECT pg_try_advisory_xact_lock(hashtext(:key))")

# admin_core, the other Java services and the voice bot log integrated vendors without the key they
# used (Plivo's 402s, for one). Their rows count, grouped per vendor under NO_KEY. ai-service rows
# with no key stay out: those are sites fetched without credentials, not API accounts.
NO_KEY = "none"

# The newest rows of each key, plus the newest of each outcome however old in the lookback: a refusal
# for credits must not drop out of sight behind a hundred newer failures of another kind, nor the
# success that came after it. For an HTTP error the vendor's words are only in response_summary.
# credit_like groups the rows by wording, so that a key adds a handful of them at most. It must match
# every wording looks_out_of_credits() accepts, and as little else as possible: an ordinary failure
# that matches takes the place of an older refusal. classify() decides. "Quota exceeded" is
# apart because rate limits say it too, and must not hide an older refusal in plainer words.
_RECENT_CALLS = text(r"""
    SELECT vendor, key_hint, operation, status, http_status, error_message, response_text, occurred_at
    FROM (
        SELECT vendor, COALESCE(key_hint, :no_key) AS key_hint, operation, status, http_status,
               error_message, response_text, occurred_at,
               row_number() OVER (PARTITION BY vendor, COALESCE(key_hint, :no_key)
                                  ORDER BY occurred_at DESC) AS newest_first,
               row_number() OVER (PARTITION BY vendor, COALESCE(key_hint, :no_key), status, credit_like,
                                               operation LIKE :free_calls
                                  ORDER BY occurred_at DESC) AS newest_of_outcome
        FROM external_api_call_log
        CROSS JOIN LATERAL (
            SELECT CASE WHEN status = 'FAILED' THEN left(CAST(response_summary AS text), :max_answer) END
                   AS response_text
        ) answer
        CROSS JOIN LATERAL (
            -- The voice bot's words for any bad key. Taken out here: a lookbehind in the pattern
            -- made the whole query ten times slower.
            SELECT replace(concat_ws(' ', error_message, response_text), 'revoked or out of credit', 'credit') AS words
        ) said
        CROSS JOIN LATERAL (
            SELECT CASE WHEN http_status = 402 THEN 3
                        -- Every pattern below holds one of these. One quick look settles most failures.
                        WHEN words !~* 'credit|quota|balance|fund|payment|402|budget|billing|usage limit' THEN 0
                        WHEN words ~* 'insufficient[ _]((account|wallet|prepaid|available)[ _])?(credit|fund|balance|quota)|(not|n''t)( have)? enough credit|credit balance|out of credit|requires more credits|credits? ((is|are|has been|have been) )?(exhausted|depleted)|credits? ((has|have) )?run out|used (up )?all (of )?your credits|credits? limit ((is|was|has been) )?(reached|exceeded)|no (remaining )?credits? (available|left|remaining)|no remaining credit|exhausted balance|\mbalance ((is|has been) )?(exhausted|depleted|insufficient|too low)|due to (an? )?negative balance|account is not active, please check your billing|seat[ _]budget[ _]exhausted|billing[ _]hard[ _]limit|exceeds your quota.*credits? remaining'
                             THEN 2
                        WHEN words ~* 'payment[ _]required'
                             AND words ~* 'payment[ _]required(?!["'' :=]*((false|null|none|0)\M|no\s*(["'',;}\]\)]|$)))'
                             THEN 2
                        WHEN words ~ '402'
                             AND words ~* '\m(http(/[0-9.]+)?|(error|status)[ _]?code|status|response)["'' :=]*402\M(?!\.[0-9])(?![ _-]*(bytes?|[kmg]i?b|ms|(milli)?sec(ond)?s?|s|min(ute)?s?|hours?|rows?|tokens?|chars?|characters?|items?|records?|requests?|lines?|words?)\M)'
                             THEN 2
                        WHEN words ~* '(0|zero) credits'
                             AND regexp_replace(words, '(used:?|charged|cost[s:]?|consumed|deducted|billed) (0|zero) credits', '', 'gi')
                                 ~* '((^|[^0-9.,])0|zero) credits(?![ _](((have|has|had)[ _]been|(will|would)[ _]be)[ _])?(charged|deducted|used|consumed|billed|were|was)\M)'
                             THEN 2
                        WHEN words ~* 'exceeded your current quota|quota exceeded|reached your (specified )?(api )?usage limit' THEN 1
                        ELSE 0 END AS credit_like
        ) wording
        WHERE (key_hint IS NOT NULL OR COALESCE(source_service, 'ai') <> 'ai')
          AND occurred_at > now() - make_interval(hours => CAST(:lookback AS int))
    ) ranked
    WHERE newest_first <= :max_rows OR newest_of_outcome = 1
    ORDER BY vendor, key_hint, occurred_at DESC
""")

_UPSERT = text("""
    INSERT INTO external_api_alert (vendor, key_hint, kind, is_open, opened_at, last_failed_at,
                                    consecutive_failures, last_http_status, last_error)
    VALUES (:vendor, :key_hint, :kind, TRUE, :now, :last_failed_at, :consecutive, :http_status, :error)
    ON CONFLICT (vendor, key_hint) DO UPDATE SET
        kind = EXCLUDED.kind,
        last_failed_at = EXCLUDED.last_failed_at,
        consecutive_failures = EXCLUDED.consecutive_failures,
        last_http_status = EXCLUDED.last_http_status,
        last_error = EXCLUDED.last_error,
        opened_at = CASE WHEN external_api_alert.is_open THEN external_api_alert.opened_at ELSE EXCLUDED.opened_at END,
        -- Failing that turns out to be out of credits is announced again: NEVER_TOLD_KIND when people
        -- heard it was failing, so that they still hear when it recovers.
        last_notified_at = CASE WHEN external_api_alert.is_open AND external_api_alert.last_notified_at IS NOT NULL
                                THEN CASE WHEN external_api_alert.kind = 'FAILING' AND EXCLUDED.kind = 'CREDITS'
                                          THEN to_timestamp(0) ELSE external_api_alert.last_notified_at END END,
        is_open = TRUE,
        resolved_at = NULL
""")


@dataclass(frozen=True)
class Problem:
    kind: str
    consecutive: int
    last_failed_at: datetime
    http_status: Optional[int]
    error: Optional[str]


@dataclass(frozen=True)
class Notice:
    event: str  # opened | reminder | recovered
    vendor: str
    key_hint: str
    kind: str
    consecutive: int = 0
    http_status: Optional[int] = None
    error: Optional[str] = None
    previous_notified_at: Optional[datetime] = None
    claimed_at: Optional[datetime] = None  # the last_notified_at this claim wrote
    account: Optional[str] = None


def parse_emails(raw: Any) -> List[str]:
    """The valid, distinct addresses in the setting. Anything else is left out, not fatal."""
    found = [part.strip() for part in str(raw or "").split(",")]
    return list(dict.fromkeys(e for e in found if _EMAIL.match(e)))[:MAX_RECIPIENTS]


def invalid_emails(raw: str) -> List[str]:
    return [e for e in (part.strip() for part in raw.split(",")) if e and not _EMAIL.match(e)]


def _phone(part: str) -> Optional[str]:
    """A WhatsApp number as Meta wants it: digits with the country code. None when it is not one."""
    digits = re.sub(r"[\s\-().]", "", part.strip())
    if digits.startswith("+"):
        digits = digits[1:]
    elif digits.startswith("00"):
        digits = digits[2:]
    elif len(digits) == 11 and digits.startswith("0"):
        digits = DEFAULT_COUNTRY_CODE + digits[1:]
    elif len(digits) == 10:
        digits = DEFAULT_COUNTRY_CODE + digits
    return digits if digits.isdigit() and 11 <= len(digits) <= 15 else None


def parse_phones(raw: Any) -> List[str]:
    """The valid, distinct numbers in the setting, with their country code. Anything else is left out."""
    found = (_phone(part) for part in str(raw or "").split(","))
    return list(dict.fromkeys(p for p in found if p))[:MAX_PHONES]


def invalid_phones(raw: str) -> List[str]:
    return [p for p in (part.strip() for part in raw.split(",")) if p and not _phone(p)]


def looks_out_of_credits(http_status: Optional[int], error: Optional[str]) -> bool:
    if http_status == 402:
        return True
    if not error:
        return False
    return bool(_OUT_OF_CREDITS.search(error)
                or (_QUOTA_GONE.search(error) and not _RATE_QUOTA.search(error)))


def is_payment_gateway(vendor: Optional[str]) -> bool:
    host = "." + str(vendor or "").strip().lower().rstrip(".")
    return host.endswith(tuple("." + domain for domain in PAYMENT_GATEWAY_DOMAINS))


def _refused_for_credits(row: Mapping[str, Any]) -> bool:
    if is_payment_gateway(row.get("vendor")):
        return False
    said = "\n".join(filter(None, (row["error_message"], row.get("response_text"))))
    return row["status"] == "FAILED" and looks_out_of_credits(row["http_status"], said)


def _hide_credential(match: "re.Match[str]") -> str:
    before, value = match[1], match["value"]
    if (_SAYS_WHAT_IS_WRONG.fullmatch(match["word"]) and not re.search("[:=]", before)
            and re.fullmatch("[a-z]+", value)):
        return match[0]
    return before + HIDDEN


def _hide_mixed(match: "re.Match[str]") -> str:
    return HIDDEN if all(re.search(kind, match[0]) for kind in ("[A-Z]", "[a-z]", r"\d")) else match[0]


def _plain(words: str) -> str:
    """The same text with nothing dressed up: no HTML entities, full-width or invisible characters."""
    # NFKC would turn the mark of a cut into three dots.
    parts = _INVISIBLE.sub("", html.unescape(words)).split("…")
    return "…".join(unicodedata.normalize("NFKC", part) for part in parts)


def mask_private(words: str) -> str:
    """`words` with keys, phone numbers and email addresses hidden, for text that leaves by email
    and WhatsApp. Error codes and names, short numbers and dates stay readable. Never raises."""
    try:
        cut = len(words) in CUT_LENGTHS
        words = _plain(words) + ("…" if cut else "")
        words = _PERSONAL.sub(HIDDEN, words)
        words = _CREDENTIAL.sub(_hide_credential, words)
        words = _LONG_RUN.sub(lambda m: m[0] if _NAME.fullmatch(m[0]) else HIDDEN, words)
        words = _MIXED_RUN.sub(_hide_mixed, words)
        # split() with a group returns the dates at the odd places.
        words = "".join(part if i % 2 else _PHONE.sub(HIDDEN, part) for i, part in enumerate(_DATE.split(words)))
        words = _CUT_NUMBER.sub(HIDDEN, words)
        words = _CUT_WORD.sub(lambda m: HIDDEN if re.search(r"[A-Z\d@]|<hidden>", m[0]) else m[0], words)
        return words.removesuffix("…") if cut else words
    except Exception:  # noqa: BLE001 - never the raw text instead
        return _UNREADABLE


def _vendor_words(answer: Optional[str]) -> Optional[str]:
    """The vendor's message out of a response_summary, which may be cut short and so not parse."""
    if not answer:
        return None
    if '"truncated_json"' in answer:
        answer = answer.replace('\\"', '"')
    for name in _ANSWER_FIELDS:
        for raw, closed in re.findall(rf'"{name}": ?"((?:[^"\\]|\\.)*)("?)', answer):
            try:
                words = json.loads(f'"{raw}"')
            except ValueError:  # cut inside an escape
                words = raw
            whole = closed and len(words) not in CUT_LENGTHS
            words = " ".join(words.split())
            # Not a hidden value, an HTML page or JSON inside the JSON.
            if words and words[0] not in "<{[":
                return words if whole else mask_private(words + "…").removesuffix("…")
    return None


def _last_error(row: Mapping[str, Any]) -> Optional[str]:
    """The short text people are shown for a failure. The only way a vendor's words get into
    last_error and the messages, so they are masked here, before the cut can split a key."""
    words = row["error_message"] or _vendor_words(row.get("response_text"))
    return mask_private(words)[:MAX_ERROR_LENGTH] if words else None


def is_free_call(row: Mapping[str, Any]) -> bool:
    """A call to a free model: it proves nothing about the key's credits either way."""
    return str(row.get("operation") or "").endswith(FREE_MODEL_MARK)


def paid_calls(rows: Sequence[Mapping[str, Any]]) -> List[Mapping[str, Any]]:
    return [r for r in rows if not is_free_call(r)]


def classify(rows: Sequence[Mapping[str, Any]], threshold: int, now: datetime,
             credits_quiet: timedelta = CREDITS_QUIET) -> Optional[Problem]:
    """What is wrong with one API and key, from its calls, newest first. None when nothing is.

    Free-model calls are left out. Out of credits holds while the newest refusal for credits has
    no paid success after it, or is under CREDITS_SETTLE old: a small paid call getting through
    on a nearly empty account is not a recovery. Without a key no success is ever logged, so there
    it holds until `credits_quiet` has passed since that refusal."""
    paid = paid_calls(rows)
    keyless = bool(paid) and paid[0].get("key_hint") == NO_KEY
    streak = []
    for row in paid:
        if row["status"] != "FAILED":
            break
        streak.append(row)

    refusal = next((r for r in paid if _refused_for_credits(r)), None)
    if refusal is not None and not (keyless and now - refusal["occurred_at"] > credits_quiet):
        success_since = any(r["status"] == "SUCCESS" and r["occurred_at"] > refusal["occurred_at"] for r in paid)
        if not success_since or now - refusal["occurred_at"] <= CREDITS_SETTLE:
            return Problem(
                kind=CREDITS,
                consecutive=len(streak),
                last_failed_at=refusal["occurred_at"],
                http_status=refusal["http_status"],
                error=_last_error(refusal),
            )

    if not streak:
        return None
    latest = streak[0]
    if keyless:
        # admin_core and the voice bot log failures only, so every row is a failure and a run means
        # nothing. Failing is this many failures within the last FAILING_WINDOW.
        recent = [r for r in streak if now - r["occurred_at"] <= FAILING_WINDOW]
        if len(recent) < threshold:
            return None
        streak = recent
    if len(streak) >= threshold and now - latest["occurred_at"] <= FAILING_WINDOW:
        return Problem(
            kind=FAILING,
            consecutive=len(streak),
            last_failed_at=latest["occurred_at"],
            http_status=latest["http_status"],
            error=_last_error(latest),
        )
    return None


def is_due(previous_notified_at: Optional[datetime], repeat_hours: float, now: datetime) -> bool:
    return previous_notified_at is None or now - previous_notified_at >= timedelta(hours=repeat_hours)


def account_for(details: Mapping[str, Mapping[str, Any]], hint: str) -> Optional[str]:
    """The account staff entered for the key with this hint on the Keys & accounts tab."""
    for name, entry in details.items():
        if name.endswith(f":{hint}") and entry.get("account"):
            return str(entry["account"])
    return None


@dataclass(frozen=True)
class Recipients:
    emails: List[str]
    phones: List[str]

    def __bool__(self) -> bool:
        return bool(self.emails or self.phones)


def _recipients(db: Any) -> Recipients:
    from .platform_settings_service import get_platform_setting

    return Recipients(
        emails=parse_emails(get_platform_setting(EMAILS_SETTING, db=db)),
        phones=parse_phones(get_platform_setting(PHONES_SETTING, default="", db=db)),
    )


def _number_setting(db: Any, key: str) -> float:
    """A numeric setting, or its default when what is stored is not a number it allows. One bad
    value must not stop every alert."""
    from .platform_settings_service import SETTING_SPECS, get_platform_setting

    spec = SETTING_SPECS[key]
    stored = get_platform_setting(key, db=db)
    try:
        number = float(stored)
        if spec.min_value <= number <= spec.max_value:
            return number
    except (TypeError, ValueError, OverflowError):
        pass
    default = float(spec.default())
    logger.warning("external API alerts: %s is %.40r, not a number from %g to %g; using %g",
                   key, stored, spec.min_value, spec.max_value, default)
    return default


def _settings(db: Any) -> Tuple[Recipients, int, float, timedelta]:
    return (
        _recipients(db),
        int(_number_setting(db, THRESHOLD_SETTING)),
        _number_setting(db, REPEAT_SETTING),
        timedelta(minutes=_number_setting(db, CREDIT_QUIET_SETTING)),
    )


def _key_details(db: Any) -> Dict[str, Dict[str, Any]]:
    from .external_api_keys import DETAILS_SETTING, parse_details
    from .platform_settings_service import get_platform_setting

    return parse_details(get_platform_setting(DETAILS_SETTING, default="{}", db=db))


def evaluate(db: Any, now: Optional[datetime] = None) -> Optional[List[Notice]]:
    """One pass: bring external_api_alert up to date and claim what is due to be sent.

    Returns the notices, or None when another replica holds the lock. Claiming here, inside the
    lock, is what stops a second replica sending the same email; release() undoes a failed send.
    """
    now = now or datetime.now(timezone.utc)
    if not db.execute(_TRY_LOCK, {"key": _LOCK_KEY}).scalar():
        return None
    # Created by admin_core's Flyway, which may deploy after this service.
    if not db.execute(text("SELECT to_regclass('external_api_alert') IS NOT NULL")).scalar():
        return []
    recipients, threshold, repeat_hours, credits_quiet = _settings(db)

    calls: Dict[Tuple[str, str], List[Mapping[str, Any]]] = {}
    for row in db.execute(_RECENT_CALLS, {
        "lookback": LOOKBACK_HOURS, "max_rows": MAX_ROWS_PER_KEY, "max_answer": MAX_ANSWER_LENGTH,
        "no_key": NO_KEY, "free_calls": f"%{FREE_MODEL_MARK}",
    }).mappings():
        calls.setdefault((row["vendor"], row["key_hint"]), []).append(row)

    problems = {pair: p for pair, rows in calls.items() if (p := classify(rows, threshold, now, credits_quiet))}
    for (vendor, hint), p in problems.items():
        db.execute(_UPSERT, {
            "vendor": vendor, "key_hint": hint, "kind": p.kind, "now": now, "last_failed_at": p.last_failed_at,
            "consecutive": p.consecutive, "http_status": p.http_status, "error": p.error,
        })

    notices = _close_finished(db, problems, calls, now, bool(recipients))
    if recipients:
        notices += _claim_due(db, repeat_hours, now)
    db.commit()
    return notices


def _close_finished(
    db: Any,
    problems: Mapping[Tuple[str, str], Problem],
    calls: Mapping[Tuple[str, str], Sequence[Mapping[str, Any]]],
    now: datetime,
    can_notify: bool,
) -> List[Notice]:
    """Close alerts that no longer hold. Only a real success counts as recovered: an alert that
    merely went quiet closes without an email, because nobody knows that it works again."""
    notices: List[Notice] = []
    rows = db.execute(text(
        "SELECT vendor, key_hint, kind, muted, last_notified_at FROM external_api_alert WHERE is_open"
    )).mappings().all()
    for row in rows:
        pair = (row["vendor"], row["key_hint"])
        if pair in problems:
            continue
        db.execute(
            text("UPDATE external_api_alert SET is_open = FALSE, resolved_at = :now "
                 "WHERE vendor = :vendor AND key_hint = :key_hint"),
            {"now": now, "vendor": pair[0], "key_hint": pair[1]},
        )
        # The newest paid call: a free model answering is not "working again".
        latest = paid_calls(calls.get(pair) or [])
        told = row["last_notified_at"] is not None and not row["muted"]
        if can_notify and told and latest and latest[0]["status"] == "SUCCESS":
            notices.append(Notice("recovered", pair[0], pair[1], row["kind"]))
    return notices


def _claim_due(db: Any, repeat_hours: float, now: datetime) -> List[Notice]:
    notices: List[Notice] = []
    rows = db.execute(text(
        "SELECT vendor, key_hint, kind, consecutive_failures, last_http_status, last_error, last_notified_at "
        "FROM external_api_alert WHERE is_open AND NOT muted"
    )).mappings().all()
    for row in rows:
        previous = row["last_notified_at"]
        if not is_due(previous, repeat_hours, now):
            continue
        db.execute(
            text("UPDATE external_api_alert SET last_notified_at = :now WHERE vendor = :vendor AND key_hint = :key_hint"),
            {"now": now, "vendor": row["vendor"], "key_hint": row["key_hint"]},
        )
        notices.append(Notice(
            event="reminder" if previous and previous != NEVER_TOLD_KIND else "opened",
            vendor=row["vendor"], key_hint=row["key_hint"], kind=row["kind"],
            consecutive=row["consecutive_failures"], http_status=row["last_http_status"],
            error=row["last_error"], previous_notified_at=previous, claimed_at=now,
        ))
    return notices


def release(db: Any, notices: Iterable[Notice]) -> None:
    """The email did not go: unclaim, so the next pass tries again. Only our own claim: another
    replica may have announced something newer about the same key while we were sending."""
    for notice in notices:
        if notice.event == "recovered":
            continue
        db.execute(
            text("UPDATE external_api_alert SET last_notified_at = :previous "
                 "WHERE vendor = :vendor AND key_hint = :key_hint AND last_notified_at = :claimed_at"),
            {"previous": notice.previous_notified_at, "claimed_at": notice.claimed_at,
             "vendor": notice.vendor, "key_hint": notice.key_hint},
        )
    db.commit()


def _headline(notice: Notice) -> str:
    who = notice.vendor
    if notice.event == "recovered":
        return f"{who} is working again"
    still = "still " if notice.event == "reminder" else ""
    if notice.kind == CREDITS:
        return f"{who} is {still}out of credits"
    return f"{who} is {still}failing"


def subject_for(notices: Sequence[Notice]) -> str:
    if len(notices) == 1:
        return f"API alert: {_headline(notices[0])}"
    return f"API alert: {len(notices)} updates, including {_headline(notices[0])}"


def _advice(notice: Notice) -> str:
    if notice.event == "recovered":
        return "A call just succeeded. Nothing to do."
    if notice.kind == CREDITS:
        return "Top up the account that owns this key. Calls using it will keep failing until then."
    return f"The last {notice.consecutive} calls failed with no success between them. Check the vendor's status and this key."


def body_for(notices: Sequence[Notice]) -> str:
    """Everything from a vendor or from staff is escaped: this is HTML going to people's inboxes."""
    parts = ['<div style="font-family:Arial,sans-serif;font-size:14px;color:#111">']
    for notice in notices:
        facts = [key_label(notice.key_hint)]
        facts.append(f"Account: {notice.account}" if notice.account
                     else "Account not entered, and it may be an institute's own key")
        if notice.http_status:
            facts.append(f"Last status: {notice.http_status}")
        if notice.error:
            facts.append(f"Last error: {notice.error}")
        parts.append(f"<p><strong>{html.escape(_headline(notice))}</strong><br>{html.escape(_advice(notice))}</p><ul>")
        parts.extend(f"<li>{html.escape(fact)}</li>" for fact in facts)
        parts.append("</ul>")
    parts.append("<p style=\"color:#555\">Details, recipients and mute are on the health dashboard: "
                 "External APIs, Alerts. Automatic alert.</p></div>")
    return "".join(parts)


async def send_email(emails: Sequence[str], subject: str, body: str, source_id: Optional[str] = None) -> bool:
    from .staff_notify import email

    return await email(
        platform_institute_id(),
        [{"email": address} for address in emails],
        subject,
        body,
        source="EXTERNAL_API_ALERT",
        source_id=source_id,
    )


def whatsapp_template() -> str:
    """The approved UTILITY template the server health check pages with (status, host, ip,
    details, time). UTILITY matters: Meta throttles MARKETING templates sent to the same number."""
    return os.getenv("EXTERNAL_API_ALERT_WHATSAPP_TEMPLATE") or "vacademy_server_health_check_utility"


def _wa_text(value: Any, limit: int = WHATSAPP_FIELD_LIMIT) -> str:
    """Meta rejects a template field that is empty, holds a newline or tab, or runs more than
    four spaces together."""
    flat = re.sub(r"\s+", " ", str(value or "")).strip() or "-"
    return flat if len(flat) <= limit else flat[: limit - 1].rstrip() + "…"


def key_label(hint: str) -> str:
    if hint == NO_KEY:
        return "Key not recorded by the service that called it"
    return "Key too short to show" if hint == "****" else f"Key ending {hint}"


def _key_line(notice: Notice) -> str:
    key = key_label(notice.key_hint).lower()
    return f"{notice.account} ({key})" if notice.account else key


def whatsapp_fields(notices: Sequence[Notice], now: Optional[datetime] = None) -> Dict[str, str]:
    """The five fields of the health-check template, for every notice of one pass together."""
    now = now or datetime.now(timezone.utc)
    vendors = list(dict.fromkeys(n.vendor for n in notices))
    details = []
    for n in notices:
        status = f" Last status {n.http_status}." if n.http_status else ""
        error = f" Last error: {n.error}" if n.error and n.event != "recovered" else ""
        details.append(f"{_headline(n)}: {_advice(n)}{status}{error}")
    details.append("Recipients and mute: health dashboard, External APIs, Alerts.")
    return {
        "1": _wa_text(subject_for(notices)),
        "2": _wa_text(", ".join(vendors)),
        "3": _wa_text("; ".join(dict.fromkeys(_key_line(n) for n in notices))),
        "4": _wa_text(" | ".join(details), WHATSAPP_DETAILS_LIMIT),
        "5": _wa_text(now.astimezone(IST).strftime("%d %b %Y %I:%M %p IST")),
    }


META_API = "https://graph.facebook.com/v21.0"


def whatsapp_payload(phone: str, template: str, fields: Mapping[str, str]) -> Dict[str, Any]:
    """The Meta Cloud API template message, exactly as community_service's health check builds it:
    the body parameters in order 1..5."""
    return {
        "messaging_product": "whatsapp",
        "to": phone,
        "type": "template",
        "template": {
            "name": template,
            "language": {"code": "en"},
            "components": [{
                "type": "body",
                "parameters": [{"type": "text", "text": fields[k]} for k in sorted(fields, key=int)],
            }],
        },
    }


def meta_error(body: Any) -> str:
    """Meta's own words for a refusal ("(#132001) Template name does not exist in the translation")."""
    error = body.get("error") if isinstance(body, dict) else None
    if isinstance(error, dict):
        code = error.get("code")
        message = (error.get("error_data") or {}).get("details") or error.get("message") or ""
        return f"(#{code}) {message}".strip() if code else str(message) or "refused"
    return "refused"


async def send_whatsapp(phones: Sequence[str], fields: Mapping[str, str]) -> List[Dict[str, Any]]:
    """One template message per number, straight to Meta from the Vidyayatan WhatsApp account, the
    way community_service pages the server health check (same token and phone number id env vars).
    Returns each number's result {"phone", "success", "error"}; one bad number never stops the rest."""
    import httpx

    token = (os.getenv("WHATSAPP_ACCESS_TOKEN_VIDYAYATAN") or "").strip()
    phone_number_id = (os.getenv("WHATSAPP_PHONE_NUMBER_ID_VIDYAYATAN") or "").strip()
    if not token or not phone_number_id:
        # Loud: an alert was due and could not go. Silence here looks like a healthy channel.
        logger.warning("external API alerts: WhatsApp not configured on ai-service "
                       "(WHATSAPP_ACCESS_TOKEN_VIDYAYATAN / WHATSAPP_PHONE_NUMBER_ID_VIDYAYATAN)")
        return [{"phone": p, "success": False,
                 "error": "WhatsApp is not set up on ai-service: WHATSAPP_ACCESS_TOKEN_VIDYAYATAN "
                          "and WHATSAPP_PHONE_NUMBER_ID_VIDYAYATAN are missing"} for p in phones]

    url = f"{META_API}/{phone_number_id}/messages"
    headers = {"Authorization": f"Bearer {token}", "Content-Type": "application/json"}
    template = whatsapp_template()
    results: List[Dict[str, Any]] = []
    async with httpx.AsyncClient(timeout=15.0) as client:
        for phone in phones:
            try:
                resp = await client.post(url, json=whatsapp_payload(phone, template, fields), headers=headers)
            except Exception as exc:  # noqa: BLE001
                results.append({"phone": phone, "success": False, "error": f"{type(exc).__name__}: {exc}"[:200]})
                continue
            if resp.is_success:
                results.append({"phone": phone, "success": True, "error": None})
                continue
            try:
                error = meta_error(resp.json())
            except ValueError:
                error = f"HTTP {resp.status_code}"
            logger.warning("external API alerts: Meta refused WhatsApp to %s: HTTP %s %s",
                           phone, resp.status_code, error)
            results.append({"phone": phone, "success": False, "error": error})
    return results


def platform_institute_id() -> str:
    """notification_service refuses a send with no institute, and team alerts belong to no
    customer. The same platform institute as community_service's team-facing mail."""
    return os.getenv("PLATFORM_INSTITUTE_ID") or "c8a5d265-858b-4a8e-9449-25be857db538"


def _with_accounts(db: Any, notices: List[Notice]) -> Tuple[List[Notice], Recipients]:
    details = _key_details(db)
    named = [replace(n, account=account_for(details, n.key_hint)) for n in notices]
    return named, _recipients(db)


def _evaluate_pass() -> Tuple[List[Notice], Recipients]:
    from ..db import db_session

    with db_session() as db:
        notices = evaluate(db)
        return _with_accounts(db, notices) if notices else ([], Recipients([], []))


def _release_pass(notices: List[Notice]) -> None:
    from ..db import db_session

    with db_session() as db:
        release(db, notices)


async def run_sweep() -> int:
    """The scheduled pass. Returns how many notices went out. Never raises."""
    try:
        notices, recipients = await asyncio.to_thread(_evaluate_pass)
        if not notices:
            return 0
        delivered = False
        if recipients.emails:
            if await send_email(recipients.emails, subject_for(notices), body_for(notices)):
                delivered = True
            else:
                logger.warning("external API alerts: email not accepted")
        if recipients.phones:
            results = await send_whatsapp(recipients.phones, whatsapp_fields(notices))
            for r in results:
                if not r.get("success"):
                    logger.warning("external API alerts: WhatsApp to %s refused: %s", r.get("phone"), r.get("error"))
            delivered = delivered or any(r.get("success") for r in results)
        if delivered:
            return len(notices)
        # Nobody was told: unclaim so the next pass tries again. One channel getting through is
        # enough, or a broken channel would resend the working one every five minutes.
        logger.warning("external API alerts: nothing delivered, retrying on the next pass")
        await asyncio.to_thread(_release_pass, notices)
    except Exception as exc:  # noqa: BLE001 - e.g. the database is unreachable
        logger.warning("external API alerts: pass skipped: %s", exc)
    return 0


def start_external_api_alerts() -> None:
    """Schedule the sweep on the running event loop, like the billing reconciliation."""

    async def _loop() -> None:
        while True:
            await asyncio.sleep(SWEEP_SECONDS)
            await run_sweep()

    asyncio.get_event_loop().create_task(_loop())


__all__ = [
    "CREDITS",
    "CREDIT_QUIET_SETTING",
    "EMAILS_SETTING",
    "FAILING",
    "REPEAT_SETTING",
    "THRESHOLD_SETTING",
    "Notice",
    "account_for",
    "body_for",
    "classify",
    "evaluate",
    "NO_KEY",
    "invalid_emails",
    "key_label",
    "invalid_phones",
    "is_due",
    "looks_out_of_credits",
    "parse_emails",
    "parse_phones",
    "PHONES_SETTING",
    "release",
    "run_sweep",
    "send_email",
    "meta_error",
    "send_whatsapp",
    "whatsapp_payload",
    "start_external_api_alerts",
    "subject_for",
    "whatsapp_fields",
    "whatsapp_template",
]
