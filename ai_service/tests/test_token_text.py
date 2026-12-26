"""
A platform token is accepted in the spelling it was issued in.

Pinned here: which other spellings of a correctly signed token the JWT library in this
environment accepts by itself; the test of a token's text (security.token_text_is_exact),
at each place a token is verified; and the staged switch AI_TOKEN_TEXT_MODE. In log mode
(the default) such a token is a valid token and TOKEN_TEXT_NOT_EXACT is written, at most
once per user, kind and hour, with nothing of the token in it. In enforce mode it is
answered like a token that does not verify. A token that does not verify, or has run out,
writes no such line in either mode. A login has one key in every spelling of its token.

No DB, no network.
"""
import asyncio
import base64
import contextvars
import hashlib
import json
import logging
import re
import string
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import jwt
import pytest
from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.testclient import TestClient

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app import config  # noqa: E402
from app.config import Settings, token_text_mode  # noqa: E402
from app.core import caller_rules, recent_keys, security  # noqa: E402

CURRENT = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
PREVIOUS = "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
OTHER = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"

MARKER = "TOKEN_TEXT_NOT_EXACT"
GET_SETTINGS = config.get_settings  # what the dependencies name, before any test stands in for it
RECORD_IN_USE = security._text_lines  # the one the module makes; every test has its own
INSTITUTE = "inst-1"
ALPHABET = string.ascii_letters + string.digits + "-_"

# Written before, inside and after each of the three parts.
EXTRAS = [" ", "\t", "\n", "\r", "\r\n", "\x00", "=", "!", "+", "/", "%20", ".", ",", "\u00a0", "\u200b", "\u00e9"]


def _settings(mode=None, previous="", accept=""):
    settings = SimpleNamespace(
        jwt_secret_key=CURRENT, jwt_secret_key_previous=previous, jwt_secret_key_accept=accept,
        jwt_algorithm="HS256", client_secret=None, client_name="ai_service",
        auth_service_base_url="http://auth.test",
    )
    if mode is not None:
        settings.ai_token_text_mode = mode
    return settings


def _token(key=CURRENT, expires_in=30 * 24 * 3600, **claims):
    claims = {
        "sub": "someone@example.com", "user": "u-1", "exp": int(time.time()) + expires_in,
        "authorities": {INSTITUTE: {"roles": ["ADMIN"], "permissions": []}}, **claims,
    }
    return jwt.encode(claims, base64.b64decode(key), algorithm="HS256")


def _library(text, key=CURRENT):
    """What the library alone answers, called the way security._verify calls it."""
    return jwt.decode(
        text, security._key_bytes(key), algorithms=["HS256"],
        options={"verify_aud": False, "verify_iss": False, "verify_iat": False},
    )


def _library_accepts(text, key=CURRENT):
    try:
        return _library(text, key) is not None
    except jwt.PyJWTError:
        return False


def _decoded(part):
    return base64.urlsafe_b64decode(part + "=" * (-len(part) % 4))


def _other_last_characters(part):
    """The part with another last character that decodes to the same bytes."""
    return [part[:-1] + c for c in ALPHABET if c != part[-1] and _decoded(part[:-1] + c) == _decoded(part)]


def _respellings(token):
    """
    (label, text) for the ways the same token could be written: something before, inside
    or after each part, padding, another last character of the last part, the standard
    alphabet for the URL-safe one, more dots, more parts. Each text differs from token.
    """
    parts = token.split(".")
    found = {}

    def add(label, text):
        if text != token:
            found.setdefault(text, label)

    for i, part in enumerate(parts):
        middle = len(part) // 2
        for extra in EXTRAS:
            for place, changed in (("before", extra + part), ("inside", part[:middle] + extra + part[middle:]),
                                   ("after", part + extra)):
                add(f"{extra!r} {place} part {i + 1}", ".".join(parts[:i] + [changed] + parts[i + 1:]))
        for padding in ("==", "===", "===="):
            add(f"{padding!r} after part {i + 1}", ".".join(parts[:i] + [part + padding] + parts[i + 1:]))
        if "-" in part or "_" in part:
            standard = part.replace("-", "+").replace("_", "/")
            add(f"+ and / for - and _ in part {i + 1}", ".".join(parts[:i] + [standard] + parts[i + 1:]))
    for n, text in enumerate(_other_last_characters(parts[2]), start=1):
        add(f"another last character of part 3 ({n})", ".".join(parts[:2] + [text]))
        add(f"another last character of part 3 ({n}), then '='", ".".join(parts[:2] + [text]) + "=")
    add("a fourth part", token + ".AAAA")
    add("part 3 again as a fourth part", token + "." + parts[2])
    add("part 3 in two parts", ".".join(parts[:2] + [parts[2][:20], parts[2][20:]]))
    add("quotes around it", f'"{token}"')
    add("the scheme word before it", "Bearer " + token)
    add("'=' then a space after part 3", token + "= ")
    add("a space then '=' after part 3", token + " =")
    return [(label, text) for text, label in found.items()]


def _token_for_spellings():
    """A signed token whose last part holds '-' and '_' and whose middle part has spare bits."""
    for n in range(5000):
        token = _token(n=n)
        _, body, signature = token.split(".")
        if "-" in signature and "_" in signature and _other_last_characters(body):
            return token
    raise AssertionError("no such token in 5000 tries")


TOKEN = _token_for_spellings()
CLAIMS = _library(TOKEN)
SPELLINGS = _respellings(TOKEN)
# The ones the library accepts by itself, with the claims of TOKEN.
ACCEPTED = [(label, text) for label, text in SPELLINGS if _library_accepts(text)]

NONE_ACCEPTED = ("the library accepts no other spelling of a signed token any more: the tests "
                 "below no longer reach AI_TOKEN_TEXT_MODE through it and need another look")


def _accepted_spellings_of(token):
    """token written in each of the ways the library accepted for TOKEN."""
    labels = [label for label, _ in ACCEPTED]
    by_label = {label: text for label, text in _respellings(token)}
    return [by_label[label] for label in labels]


def _marker_lines(caplog):
    records = [record for record in caplog.records if MARKER in record.getMessage()]
    assert all(record.levelno == logging.WARNING for record in records)
    return [record.getMessage() for record in records]


def _line(mode, kind="token", route="-"):
    return f"{MARKER} service=ai_service mode={mode} kind={kind} route={route}"


def _said(caplog):
    return "\n".join(record.getMessage() for record in caplog.records)


def _assert_nothing_of(text, said):
    """No six characters in a row of the token's text are in what was said, and no number that is its length."""
    assert not {text[start:start + 6] for start in range(len(text) - 5) if text[start:start + 6] in said}
    lengths = {len(text), len(text.rstrip("="))}
    assert not lengths & {int(number) for number in re.findall(r"\d+", said)}


@pytest.fixture(autouse=True)
def nothing_written_yet(monkeypatch):
    monkeypatch.setattr(security, "_text_lines", recent_keys.RecentKeys(3600, 10_000))


def _start_again(caplog):
    """As in a new process: no line was written, for anybody."""
    caplog.clear()
    security._text_lines = recent_keys.RecentKeys(3600, 10_000)     # put back by nothing_written_yet


@pytest.fixture
def clock(monkeypatch):
    now = SimpleNamespace(value=5_000.0)
    monkeypatch.setattr(recent_keys, "_now", lambda: now.value)
    return now


def test_the_helper_notices_six_characters_and_the_length():
    for text in (TOKEN, TOKEN + "="):
        _assert_nothing_of(text, _line("log"))
        for start in range(len(text) - 5):
            with pytest.raises(AssertionError):
                _assert_nothing_of(text, f"a line with {text[start:start + 6]} in it")
        for said in (f"length={len(TOKEN)}", f"a token of {len(text)} characters"):
            with pytest.raises(AssertionError):
                _assert_nothing_of(text, said)
        _assert_nothing_of(text, f"{text[20:25]} {len(text) + 7}")


# ── what the library accepts by itself ──────────────────────────────────────

def test_the_library_accepts_another_spelling_of_a_signed_token():
    assert CLAIMS["user"] == "u-1"
    assert len(SPELLINGS) > 150
    assert ACCEPTED, NONE_ACCEPTED
    for label, text in ACCEPTED:
        assert text != TOKEN and _library(text) == CLAIMS, label


def test_the_spellings_this_version_of_the_library_accepts():
    # PyJWT 2.15.1 (requirements.txt): one padding character after the last part, and
    # nothing else of what is tried here. Look at this list again when that version changes.
    assert [label for label, _ in ACCEPTED] == ["'=' after part 3"]


def test_one_character_written_removed_or_changed_anywhere_in_the_token():
    """Every place in the text. Of all these the library accepts one: '=' written after the last part."""
    written = [" ", "\t", "\n", "\r", "\x00", "=", ".", "!", "+", "/", "A", "\u00a0"]
    accepted, tried = [], 0
    for at in range(len(TOKEN) + 1):
        for extra in written:
            tried += 1
            if _library_accepts(TOKEN[:at] + extra + TOKEN[at:]):
                accepted.append(("written", at, extra))
    for at in range(len(TOKEN)):
        tried += 1
        if _library_accepts(TOKEN[:at] + TOKEN[at + 1:]):
            accepted.append(("removed", at, TOKEN[at]))
        for other in ALPHABET + "=+/. ":
            if other != TOKEN[at]:
                tried += 1
                if _library_accepts(TOKEN[:at] + other + TOKEN[at + 1:]):
                    accepted.append(("changed", at, other))
    assert tried > 10000
    assert accepted == [("written", len(TOKEN), "=")]
    assert not security.token_text_is_exact(TOKEN + "=")


def test_nothing_before_the_last_dot_has_another_spelling():
    """The signature is taken over the first two parts as written, so only the last part has spellings."""
    signed = TOKEN.rsplit(".", 1)[0]
    head, body, signature = TOKEN.split(".")
    changed_before = [(label, text) for label, text in SPELLINGS if text.rsplit(".", 1)[0] != signed]
    assert len(changed_before) > 100
    for label, text in changed_before:
        assert not _library_accepts(text), label
    for label, text in ACCEPTED:
        assert text.rsplit(".", 1)[0] == signed, label
    # Another last character in the middle part reads as the same claims and looks like
    # an issued text, so the text test passes it. It is the signature that does not.
    others = _other_last_characters(body)
    assert others
    for other in others:
        text = f"{head}.{other}.{signature}"
        assert _decoded(other) == _decoded(body)
        assert security.token_text_is_exact(text)
        assert not _library_accepts(text)


# ── the test of the text ────────────────────────────────────────────────────

def test_the_issued_text_is_exact():
    assert security.token_text_is_exact(TOKEN)
    lengths = set()
    for n in range(12):  # parts of every length
        token = _token(note="x" * n)
        lengths.add(len(token.split(".")[1]) % 4)
        assert security.token_text_is_exact(token)
    assert lengths == {0, 2, 3}
    for key, algorithm in ((b"k" * 48, "HS384"), (b"k" * 64, "HS512")):  # last parts of other lengths
        assert security.token_text_is_exact(jwt.encode({"sub": "someone@example.com"}, key, algorithm=algorithm))


def test_other_spellings_are_not_exact():
    assert len(SPELLINGS) > 150 and ACCEPTED, NONE_ACCEPTED
    for label, text in SPELLINGS:
        assert not security.token_text_is_exact(text), label


@pytest.mark.parametrize("text", [
    None, 12345, b"a.b.cQ", ["a.b.cQ"], "", ".", "..", "a", "a.b", "a.b.", ".b.cQ", "a..cQ", "a.b.cQ.d",
    "a.b.cQ\n", "\na.b.cQ", " a.b.cQ", "a.b.cQ ", "a.b.c Q", "a.b.cQ=", "a.b.cQ==", "a=.b.cQ", "a.b=.cQ",
    "a.b.c+", "a.b.c/", "a.b.c", "a.b.cR", "a.b.c\u0661", "a.b.\uff43\uff31", "a.\u212a.cQ",
])
def test_texts_that_are_not_exact(text):
    assert not security.token_text_is_exact(text)


def test_each_value_of_the_last_part_has_one_exact_spelling():
    assert security.token_text_is_exact("a.b.cQ")
    # One character cannot hold a byte.
    assert not any(security.token_text_is_exact(f"a.b.{a}") for a in ALPHABET)
    # Two characters hold one byte and four spare bits: 4096 texts, 256 values.
    two = [a + b for a in ALPHABET for b in ALPHABET if security.token_text_is_exact(f"a.b.{a + b}")]
    assert len(two) == 256 and len({_decoded(text) for text in two}) == 256
    # Three hold two bytes and two spare bits: of the 64 last characters, 16 are exact.
    three = [f"AA{c}" for c in ALPHABET if security.token_text_is_exact(f"a.b.AA{c}")]
    assert len(three) == 16 and len({_decoded(text) for text in three}) == 16
    # Four hold three bytes and no spare bit.
    assert all(security.token_text_is_exact(f"a.b.AAA{c}") for c in ALPHABET)


# ── the switch ──────────────────────────────────────────────────────────────

@pytest.mark.parametrize("value, mode", [
    ("enforce", "enforce"), ("ENFORCE", "enforce"), (" Enforce\n", "enforce"),
    ("log", "log"), ("", "log"), ("  ", "log"), ("on", "log"), ("true", "log"), ("1", "log"), ("refuse", "log"),
    ("enforced", "log"), ("enforce!", "log"), (None, "log"), (True, "log"), (1, "log"),
])
def test_only_enforce_enforces(value, mode):
    assert token_text_mode(SimpleNamespace(ai_token_text_mode=value)) == mode


def test_the_mode_is_log_by_default_and_read_from_the_environment(monkeypatch):
    assert token_text_mode(SimpleNamespace()) == "log"
    monkeypatch.delenv("AI_TOKEN_TEXT_MODE", raising=False)
    assert token_text_mode(Settings()) == "log"
    assert token_text_mode(config.get_settings.__wrapped__()) == "log"
    monkeypatch.setenv("AI_TOKEN_TEXT_MODE", " Enforce ")
    assert token_text_mode(Settings()) == "enforce"
    assert token_text_mode(config.get_settings.__wrapped__()) == "enforce"
    monkeypatch.setenv("AI_TOKEN_TEXT_MODE", "anything else")
    assert token_text_mode(Settings()) == "log"


@pytest.mark.parametrize("value, mode, known", [
    (None, "log", True), ("", "log", True), ("log", "log", True), (" LOG ", "log", True),
    ("enforce", "enforce", True), (" Enforce ", "enforce", True),
    ("enforced", "log", False), ("on", "log", False), ("refuse", "log", False),
])
def test_startup_says_which_mode_is_in_use(value, mode, known, monkeypatch, caplog):
    monkeypatch.setenv("JWT_SECRET_KEY", CURRENT)
    if value is None:
        monkeypatch.delenv("AI_TOKEN_TEXT_MODE", raising=False)
    else:
        monkeypatch.setenv("AI_TOKEN_TEXT_MODE", value)
    with caplog.at_level(logging.INFO):
        config.check_jwt_key_at_startup(Settings())
    assert f"Token text: AI_TOKEN_TEXT_MODE={mode} on service=ai_service." in caplog.text
    assert ("AI_TOKEN_TEXT_MODE is not one of log|enforce" in caplog.text) == (not known)
    assert MARKER not in caplog.text


# ── log mode ────────────────────────────────────────────────────────────────

@pytest.mark.parametrize("mode", [None, "log", "", "anything else"])
def test_log_mode_takes_another_spelling_and_writes_one_line(mode, caplog):
    assert ACCEPTED, NONE_ACCEPTED
    for label, text in ACCEPTED:
        for settings in (_settings(mode), _settings(mode, previous=PREVIOUS, accept=OTHER)):
            _start_again(caplog)
            with caplog.at_level(logging.DEBUG):
                assert security._decode_jwt_token(text, settings) == CLAIMS, label
            assert _said(caplog) == _line("log"), label
            _assert_nothing_of(text, _said(caplog))


def test_a_token_given_as_bytes_is_not_the_issued_text(caplog):
    """The library reads bytes too. Every caller passes a str, and the text test is of a str."""
    as_bytes = TOKEN.encode("ascii")
    assert _library(as_bytes) == CLAIMS
    assert not security.token_text_is_exact(as_bytes)
    with caplog.at_level(logging.DEBUG):
        assert security._decode_jwt_token(as_bytes, _settings()) == CLAIMS
    assert _marker_lines(caplog) == [_line("log")]
    assert security._decode_jwt_token(as_bytes, _settings("enforce")) is None


@pytest.mark.parametrize("mode", [None, "log", "enforce"])
def test_the_issued_text_writes_no_line(mode, caplog):
    with caplog.at_level(logging.DEBUG):
        assert security._decode_jwt_token(TOKEN, _settings(mode)) == CLAIMS
        assert security._decode_jwt_token(_token(key=PREVIOUS), _settings(mode, previous=PREVIOUS))["user"] == "u-1"
        assert security._decode_jwt_token(_token(key=OTHER), _settings(mode, accept=OTHER))["user"] == "u-1"
    assert MARKER not in caplog.text


def _unsigned(claims):
    def part(value):
        return base64.urlsafe_b64encode(json.dumps(value).encode()).rstrip(b"=").decode()
    return f"{part({'alg': 'none', 'typ': 'JWT'})}.{part(claims)}."


@pytest.mark.parametrize("mode", [None, "log", "enforce"])
def test_a_token_that_does_not_verify_writes_no_line(mode, caplog):
    """Tokens of other systems, and anything that is not a token: refused, whatever their text."""
    another_key = _token(key=OTHER)
    refused = [text for _, text in SPELLINGS if not _library_accepts(text)]
    assert len(refused) > 150
    not_valid = [
        another_key, *(text for _, text in _respellings(another_key)),
        jwt.encode({"sub": "someone@example.com", "exp": int(time.time()) + 600}, b"k" * 64, algorithm="HS512"),
        _unsigned({"sub": "someone@example.com", "user": "u-1"}),
        "", "undefined", "abc", "a.b.c", "a.b.cQ", TOKEN[:-2], TOKEN + "x", f"{TOKEN}.{TOKEN}", *refused,
    ]
    with caplog.at_level(logging.DEBUG):
        for text in not_valid:
            assert security._decode_jwt_token(text, _settings(mode)) is None
            assert security._decode_jwt_token(text, _settings(mode, previous=PREVIOUS)) is None
    assert MARKER not in caplog.text


# ── enforce mode ────────────────────────────────────────────────────────────

@pytest.mark.parametrize("mode", ["enforce", "ENFORCE", " Enforce "])
def test_enforce_mode_answers_another_spelling_like_a_token_that_does_not_verify(mode, caplog):
    assert ACCEPTED, NONE_ACCEPTED
    not_a_token = security._decode_jwt_token("not-a-token", _settings(mode))
    assert not_a_token is None
    for label, text in ACCEPTED:
        # With other keys to try as well, the answer and the one line are the same.
        for settings in (_settings(mode), _settings(mode, previous=PREVIOUS, accept=OTHER)):
            _start_again(caplog)
            with caplog.at_level(logging.DEBUG):
                assert security._decode_jwt_token(text, settings) is not_a_token, label
            assert _said(caplog) == _line("enforce"), label
            _assert_nothing_of(text, _said(caplog))
    assert security._decode_jwt_token(TOKEN, _settings(mode)) == CLAIMS
    assert security._decode_jwt_token(TOKEN, _settings(mode, previous=PREVIOUS, accept=OTHER)) == CLAIMS


def test_enforce_mode_fails_with_the_error_of_a_text_that_cannot_be_read():
    assert ACCEPTED, NONE_ACCEPTED
    with pytest.raises(jwt.DecodeError):
        security._decode_with("not-a-token", CURRENT, _settings("enforce"))
    for label, text in ACCEPTED:
        assert security._decode_with(text, CURRENT, _settings()) == CLAIMS, label
        with pytest.raises(jwt.DecodeError):
            security._decode_with(text, CURRENT, _settings("enforce"))
    assert security._decode_with(TOKEN, CURRENT, _settings("enforce")) == CLAIMS


# Where the key of a token stands among the configured ones: current, previous, or listed.
KEY_PLACES = {
    "current": (CURRENT, {}), "current, with others": (CURRENT, {"previous": PREVIOUS, "accept": OTHER}),
    "previous": (PREVIOUS, {"previous": PREVIOUS}), "listed": (OTHER, {"accept": OTHER}),
    "listed, with a previous one": (OTHER, {"previous": PREVIOUS, "accept": OTHER}),
}


@pytest.mark.parametrize("mode", [None, "log", "enforce"])
@pytest.mark.parametrize("place", KEY_PLACES)
def test_the_whole_text_counts_wherever_the_key_is_configured(monkeypatch, caplog, place, mode):
    """
    Whatever a version of the library accepts: the one stood in for here reads every spelling
    as TOKEN. The test of the text decides about each of them, at every place that verifies.
    """
    key, keys = KEY_PLACES[place]

    def verify(token, secret, settings):
        if secret != key:
            raise jwt.InvalidSignatureError("Signature verification failed")
        return dict(CLAIMS)

    monkeypatch.setattr(security, "_verify", verify)
    monkeypatch.setattr(security, "_previous_key_logged_at", {"u-1": time.monotonic()})     # that line is not the subject
    settings = _settings(mode, **keys)
    caplog.set_level(logging.INFO)
    assert security._decode_jwt_token(TOKEN, settings) == CLAIMS and _said(caplog) == ""
    assert len(SPELLINGS) > 150
    for label, text in SPELLINGS:
        _start_again(caplog)
        assert security._decode_jwt_token(text, settings) == (None if mode == "enforce" else CLAIMS), label
        assert _said(caplog) == _line(mode or "log"), label


@pytest.mark.parametrize("mode", [None, "log", "enforce"])
def test_a_token_that_has_run_out_is_refused_for_its_time(mode, caplog):
    assert ACCEPTED, NONE_ACCEPTED
    run_out = _token(expires_in=-60)
    texts = [run_out, *_accepted_spellings_of(run_out)]
    assert len(texts) == 1 + len(ACCEPTED)
    for text in texts:  # the signature verifies; only the time is over
        with pytest.raises(jwt.ExpiredSignatureError):
            _library(text)
    with caplog.at_level(logging.DEBUG):
        for text in texts:
            assert security._decode_jwt_token(text, _settings(mode)) is None
    assert MARKER not in caplog.text
    assert caplog.text.count("JWT Validation failed: Signature has expired") == len(texts)


def test_previous_and_listed_keys_follow_the_same_rule(caplog):
    assert ACCEPTED, NONE_ACCEPTED
    for key, keys in ((PREVIOUS, {"previous": PREVIOUS}), (OTHER, {"accept": OTHER})):
        token = _token(key=key, user="u-2")
        for text in _accepted_spellings_of(token):
            assert _library_accepts(text, key)
            security._previous_key_logged_at.clear()
            _start_again(caplog)
            with caplog.at_level(logging.DEBUG):
                assert security._decode_jwt_token(text, _settings(**keys))["user"] == "u-2"
            assert _marker_lines(caplog) == [_line("log")]
            assert ("JWT_SECRET_KEY_PREVIOUS" in caplog.text) == (key == PREVIOUS)

            security._previous_key_logged_at.clear()
            _start_again(caplog)
            with caplog.at_level(logging.DEBUG):
                assert security._decode_jwt_token(text, _settings("enforce", **keys)) is None
            assert _marker_lines(caplog) == [_line("enforce")]
            assert "JWT_SECRET_KEY_PREVIOUS" not in caplog.text  # not counted as a login on that key
            assert security._decode_jwt_token(token, _settings("enforce", **keys))["user"] == "u-2"


def test_a_key_that_is_refused_is_refused_whatever_the_text(monkeypatch, caplog):
    """SECURITY_JWT_LEGACY_KEY_MODE decides first: the text counts only for a token that is accepted."""
    assert ACCEPTED, NONE_ACCEPTED
    monkeypatch.setattr(config, "LEGACY_JWT_KEY_SHA256", hashlib.sha256(PREVIOUS.encode()).hexdigest())
    token = _token(key=PREVIOUS, user="u-3")
    spellings = _accepted_spellings_of(token)
    assert all(_library_accepts(text, PREVIOUS) for text in [token, *spellings])

    def answer(text, mode, old_key_mode, where, key=PREVIOUS):
        settings = _settings(mode, **{where: key})
        settings.jwt_legacy_key_mode = old_key_mode
        security._legacy_key_logged_at.clear()
        security._previous_key_logged_at.clear()
        _start_again(caplog)
        with caplog.at_level(logging.DEBUG):
            claims = security._decode_jwt_token(text, settings)
        return claims, _marker_lines(caplog), caplog.text

    for where in ("previous", "accept"):
        for mode in (None, "log", "enforce"):
            for text in [token, *spellings]:  # refused for the key, with the line of the key
                claims, lines, logged = answer(text, mode, "refuse", where)
                assert claims is None and lines == []
                assert logged.count("JWT_LEGACY_KEY_REFUSED user=u-3") == 1
        for text in spellings:  # accepted: the text counts
            for old_key_mode in ("log", "accept"):
                claims, lines, logged = answer(text, None, old_key_mode, where)
                assert claims["user"] == "u-3" and lines == [_line("log")]
                assert logged.count("JWT_LEGACY_KEY_ACCEPTED user=u-3") == (1 if old_key_mode == "log" else 0)
                claims, lines, logged = answer(text, "enforce", old_key_mode, where)
                assert claims is None and lines == [_line("enforce")]
                assert "JWT_LEGACY_KEY" not in logged  # neither accepted on that key nor refused for it

        # That mode is about one key. A token on any other key follows the text whatever it says.
        another = _token(key=OTHER, user="u-4")
        for text in _accepted_spellings_of(another):
            for old_key_mode in ("refuse", "log", "accept"):
                claims, lines, logged = answer(text, None, old_key_mode, where, key=OTHER)
                assert claims["user"] == "u-4" and lines == [_line("log")]
                claims, lines, logged = answer(text, "enforce", old_key_mode, where, key=OTHER)
                assert claims is None and lines == [_line("enforce")]
                assert "JWT_LEGACY_KEY" not in logged and "JWT_SECRET_KEY_PREVIOUS" not in logged


# ── the callers ─────────────────────────────────────────────────────────────

def _request(path="/ai-service/things"):
    return SimpleNamespace(method="GET", url=SimpleNamespace(path=path), headers={"clientId": INSTITUTE})


def _status_of(call):
    with pytest.raises(HTTPException) as refused:
        call()
    return refused.value.status_code, refused.value.detail


def _answers(text, settings, monkeypatch):
    """What each caller answers for a token text: a value, or (status, detail) when it refuses."""
    monkeypatch.setattr(security, "get_settings", lambda: settings)
    monkeypatch.setattr(config, "get_settings", lambda: settings)
    header = f"Bearer {text}"

    def run(call):
        try:
            result = call()
        except HTTPException as refused:
            return refused.status_code, refused.detail
        return getattr(result, "user_id", result)

    return {
        "decode_access_token": run(lambda: (security.decode_access_token(text) or {}).get("user")),
        "jwt_institute_roles": run(lambda: security.jwt_institute_roles(header, INSTITUTE)),
        "require_institute_member": run(lambda: security.require_institute_member(header, INSTITUTE, admin=True)),
        "caller_rules": run(lambda: (caller_rules._claims({"headers": [
            (b"authorization", header.encode("latin-1"))]}) or {}).get("user")),
        "verify_and_fetch_user": run(lambda: asyncio.run(security._verify_and_fetch_user(header, INSTITUTE, settings))),
        "get_current_user": run(lambda: asyncio.run(security.get_current_user(_request(), header, settings))),
        "get_optional_user": run(lambda: asyncio.run(security.get_optional_user(_request(), header, settings))),
        "get_pinned_principal": run(lambda: asyncio.run(security.get_pinned_principal(_request(), header, settings))),
        "resolve_pinned_principal": run(lambda: asyncio.run(
            security.resolve_pinned_principal(text, INSTITUTE, settings))),
    }


SIGNED_IN = {
    "decode_access_token": "u-1", "jwt_institute_roles": {"ADMIN"}, "require_institute_member": None,
    "caller_rules": "u-1", "verify_and_fetch_user": "u-1", "get_current_user": "u-1", "get_optional_user": "u-1",
    "get_pinned_principal": "u-1", "resolve_pinned_principal": "u-1",
}


def test_callers_answer_every_spelling_like_the_issued_text_in_log_mode(monkeypatch):
    assert ACCEPTED, NONE_ACCEPTED
    assert _answers(TOKEN, _settings(), monkeypatch) == SIGNED_IN
    for label, text in ACCEPTED:
        assert _answers(text, _settings(), monkeypatch) == SIGNED_IN, label
        assert _answers(text, _settings("log"), monkeypatch) == SIGNED_IN, label


def test_callers_answer_another_spelling_like_a_token_that_does_not_verify_in_enforce_mode(monkeypatch):
    assert ACCEPTED, NONE_ACCEPTED
    enforce = _settings("enforce")
    assert _answers(TOKEN, enforce, monkeypatch) == SIGNED_IN
    not_verified = _answers(_token(key=OTHER), enforce, monkeypatch)
    assert not_verified == {
        "decode_access_token": None, "jwt_institute_roles": None,
        "require_institute_member": (403, "You are not a member of this institute."),
        "caller_rules": None, "verify_and_fetch_user": None,
        "get_current_user": (401, "Could not validate credentials"), "get_optional_user": None,
        "get_pinned_principal": (401, "Could not validate credentials"),
        "resolve_pinned_principal": (401, "Could not validate credentials"),
    }
    for label, text in ACCEPTED:
        assert _answers(text, enforce, monkeypatch) == not_verified, label


# ── the Authorization header ────────────────────────────────────────────────

def _headers_that_repeat_the_scheme_word():
    head, body, signature = TOKEN.split(".")
    return [
        f"Bearer Bearer {TOKEN}",
        f"Bearer {head}.Bearer {body}.{signature}",
        f"Bearer {head}.{body[:9]}Bearer {body[9:]}.{signature}",
        f"Bearer {head}.{body}.{signature[:9]}Bearer {signature[9:]}",
        f"Bearer {TOKEN}Bearer ",
    ]


def test_a_header_that_repeats_the_scheme_word_is_another_spelling(caplog):
    """The token is what follows the scheme word once; the word written again is not part of it."""
    for header in _headers_that_repeat_the_scheme_word():
        for mode in (None, "log"):
            _start_again(caplog)
            with caplog.at_level(logging.DEBUG):
                user = asyncio.run(security._verify_and_fetch_user(header, INSTITUTE, _settings(mode)))
            assert user.user_id == "u-1"
            assert _marker_lines(caplog) == [_line("log", kind="authorization")]
            _assert_nothing_of(TOKEN, _said(caplog))

        _start_again(caplog)
        with caplog.at_level(logging.DEBUG):
            assert asyncio.run(security._verify_and_fetch_user(header, INSTITUTE, _settings("enforce"))) is None
            assert _status_of(lambda: asyncio.run(security.get_current_user(_request(), header, _settings("enforce")))) \
                == (401, "Could not validate credentials")
            assert asyncio.run(security.get_optional_user(_request(), header, _settings("enforce"))) is None
        assert _marker_lines(caplog) == [_line("enforce", kind="authorization")]
        _assert_nothing_of(TOKEN, _said(caplog))


@pytest.mark.parametrize("mode", [None, "log", "enforce"])
def test_a_header_with_the_scheme_word_once_writes_no_line(mode, caplog):
    with caplog.at_level(logging.DEBUG):
        user = asyncio.run(security._verify_and_fetch_user(f"Bearer {TOKEN}", INSTITUTE, _settings(mode)))
        assert user.user_id == "u-1"
        # A token that does not verify writes none either, however the header is written.
        another_key = _token(key=OTHER)
        for header in (f"Bearer Bearer {another_key}", "Bearer Bearer ", "Bearer Bearer not-a-token", f"Basic {TOKEN}"):
            assert asyncio.run(security._verify_and_fetch_user(header, INSTITUTE, _settings(mode))) is None
    assert MARKER not in caplog.text


def test_a_header_and_a_token_that_are_both_written_another_way_write_a_line_each(caplog):
    assert ACCEPTED, NONE_ACCEPTED
    text = ACCEPTED[0][1]
    with caplog.at_level(logging.DEBUG):
        user = asyncio.run(security._verify_and_fetch_user(f"Bearer Bearer {text}", INSTITUTE, _settings()))
    assert user.user_id == "u-1"
    assert _marker_lines(caplog) == [_line("log"), _line("log", kind="authorization")]


# ── the line names the route, never the address ─────────────────────────────

def _app(settings, monkeypatch):
    """The three dependencies on a route each, and two routes that read the token themselves."""
    monkeypatch.setattr(security, "get_settings", lambda: settings)  # for what reads the settings itself
    app = FastAPI()
    app.dependency_overrides[GET_SETTINGS] = lambda: settings

    @app.get("/ai-service/things/{thing_id}")
    async def thing(thing_id: str, user=Depends(security.get_current_user)):
        return {"user": user.user_id}

    @app.get("/ai-service/open/{thing_id}")
    async def open_thing(thing_id: str, user=Depends(security.get_optional_user)):
        return {"user": user.user_id if user else None}

    @app.get("/ai-service/pinned/{thing_id}")
    async def pinned_thing(thing_id: str, principal=Depends(security.get_pinned_principal)):
        return {"user": principal.user_id}

    @app.get("/ai-service/members/{thing_id}")
    def member_thing(thing_id: str, user=Depends(security.get_current_user), authorization: str = Header(None)):
        security._text_lines = recent_keys.RecentKeys(3600, 10)      # so that the next reading writes its line too
        security.require_institute_member(authorization, INSTITUTE)  # not async: this runs on a worker thread
        return {"user": user.user_id}

    @app.get("/ai-service/own/{thing_id}")
    async def own_thing(thing_id: str, authorization: str = Header(None)):
        claims = security.decode_access_token(authorization[len("Bearer "):])  # none of the three dependencies
        return {"user": (claims or {}).get("user")}

    return app


DECLARED = {name: f"/ai-service/{name}/{{thing_id}}" for name in ("things", "open", "pinned", "members")}


def test_the_line_names_the_declared_route(caplog, monkeypatch):
    assert ACCEPTED, NONE_ACCEPTED
    text = ACCEPTED[0][1]
    headers = {"Authorization": f"Bearer {text}", "clientId": INSTITUTE}
    exact = {"Authorization": f"Bearer {TOKEN}", "clientId": INSTITUTE}
    not_a_token = {"Authorization": "Bearer not-a-token", "clientId": INSTITUTE}
    caplog.set_level(logging.DEBUG)

    client = TestClient(_app(_settings(), monkeypatch))
    for name in ("things", "open", "pinned", "members", "own"):
        _start_again(caplog)
        assert client.get(f"/ai-service/{name}/thing-0001", headers=headers).json() == {"user": "u-1"}
        # One line, however often the route reads the token (the pinned one reads it twice). The
        # worker thread knows the route too. A route that reads the token without one of the
        # three dependencies is not named, whatever was served before it.
        assert _marker_lines(caplog) == [_line("log", route=DECLARED.get(name, "-"))] * (2 if name == "members" else 1)
        assert "thing-0001" not in "".join(_marker_lines(caplog))
        _assert_nothing_of(text, _said(caplog))

    client = TestClient(_app(_settings("enforce"), monkeypatch))
    for name in ("things", "pinned", "members", "open", "own"):
        _start_again(caplog)
        path = f"/ai-service/{name}/thing-0002"
        refused, not_valid = client.get(path, headers=headers), client.get(path, headers=not_a_token)
        assert (refused.status_code, refused.json()) == (not_valid.status_code, not_valid.json()) == (
            (200, {"user": None}) if name in ("open", "own") else (401, {"detail": "Could not validate credentials"}))
        assert client.get(path, headers=exact).json() == {"user": "u-1"}
        assert _marker_lines(caplog) == [_line("enforce", route=DECLARED.get(name, "-"))]
        _assert_nothing_of(text, _said(caplog))


# ── how often the line is written ───────────────────────────────────────────

@pytest.mark.parametrize("mode", ["log", "enforce"])
def test_one_line_for_a_user_and_a_kind_in_an_hour(mode, caplog, clock):
    text, settings = ACCEPTED[0][1], _settings(mode)
    twice = f"Bearer Bearer {TOKEN}"
    kinds = [_line(mode), _line(mode, kind="authorization")]
    for second in range(0, 3600, 45):
        clock.value = 5_000.0 + second
        assert (security._decode_jwt_token(text, settings) is None) is (mode == "enforce")
        assert (asyncio.run(security._verify_and_fetch_user(twice, INSTITUTE, settings)) is None) is (mode == "enforce")
    assert _marker_lines(caplog) == kinds
    clock.value = 5_000.0 + 3600
    security._decode_jwt_token(text, settings)
    asyncio.run(security._verify_and_fetch_user(twice, INSTITUTE, settings))
    assert _marker_lines(caplog) == kinds * 2


def test_every_user_has_a_line_of_their_own_and_tokens_without_one_share_theirs(caplog, clock):
    for user, lines in (("u-1", 1), ("u-2", 2), ("u-1", 2), (None, 3), ("", 3), (7, 4), ("u-2", 4)):
        (text, *_) = _accepted_spellings_of(_token(user=user))
        assert security._decode_jwt_token(text, _settings())["user"] == user
        assert _marker_lines(caplog) == [_line("log")] * lines      # the user is not written


def test_the_users_on_record_are_bounded(monkeypatch, caplog, clock):
    monkeypatch.setattr(security, "_text_lines", recent_keys.RecentKeys(3600, 3))
    for n in range(20):
        (text, *_) = _accepted_spellings_of(_token(user=f"u-{n}"))
        assert security._decode_jwt_token(text, _settings("enforce")) is None       # refused all the same
    assert len(_marker_lines(caplog)) == 3 and len(security._text_lines) == 3


def test_the_record_in_use_is_for_an_hour_and_bounded():
    assert (RECORD_IN_USE.seconds, RECORD_IN_USE.limit) == (3600, 10_000)


# ── the key of a login ──────────────────────────────────────────────────────

LOGIN = "s0123456789abcde"


def _java_key(text):
    """LoginCutoff.key of a text without the login claim: Integer.toHexString(text.hashCode())."""
    value = 0
    for char in text:
        value = (31 * value + ord(char)) % 2 ** 32
    return format(value, "x")


def test_a_login_has_one_key_in_every_spelling_the_library_accepts():
    assert ACCEPTED, NONE_ACCEPTED
    assert security._login_key(TOKEN) == _java_key(TOKEN)
    for label, text in ACCEPTED:
        assert security._login_key(text) == _java_key(TOKEN), label
        assert _java_key(text) != _java_key(TOKEN)
    named = _token(sid=LOGIN)
    for text in (named, *_accepted_spellings_of(named)):
        assert security._login_key(text) == LOGIN


def test_a_last_part_that_reads_as_the_same_signature_gives_the_same_key():
    """Also what a version of the library with a looser reader accepts: the reader is the library's own."""
    signed, signature = TOKEN.rsplit(".", 1)
    same = [(label, text) for label, text in SPELLINGS
            if text.count(".") == 2 and text.rsplit(".", 1)[0] == signed
            and _read_by_the_library(text.rsplit(".", 1)[1]) == _decoded(signature)]
    assert len(same) >= 5
    for label, text in same:
        assert security._login_key(text) == _java_key(TOKEN), label
    # Any other text is keyed as it stands.
    others = [(label, text) for label, text in SPELLINGS if (label, text) not in same]
    assert len(others) > 100
    for label, text in others:
        assert security._login_key(text) == _java_key(text), label


def _read_by_the_library(part):
    try:
        return jwt.utils.base64url_decode(part)
    except ValueError:
        return None


@pytest.mark.parametrize("size", [32, 48, 64])
def test_signatures_of_every_length_are_written_as_issued(size):
    for seed in range(64):
        signature = bytes((31 * i + 7 * seed + 3) % 256 for i in range(size))
        issued = "aGVhZA.Ym9keQ." + base64.urlsafe_b64encode(signature).rstrip(b"=").decode()
        assert security._as_issued(issued) == issued
        last = issued.rsplit(".", 1)[1]
        padding = "=" * (-len(last) % 4)
        for other in {last + padding, *_other_last_characters(last)}:
            assert security._as_issued(f"aGVhZA.Ym9keQ.{other}") == issued


@pytest.mark.parametrize("text", [
    "", "not-a-jwt", "a.b", "a.b.c", "a.b.cQ", "a.b.cR", "a.b.cQ==", "a..", "..", "header.payload.signature",
    "a.b.c." + "A" * 43 + "=", "A" * 43 + "=", "b." + "A" * 43 + "=", "a.b." + "A" * 42 + "=", "a.b.\ud800",
])
def test_a_text_that_is_no_signed_token_is_keyed_as_it_stands(text):
    assert security._as_issued(text) == text
    assert security._login_key(text) == _java_key(text)


@pytest.mark.parametrize("mode", [None, "log"])
@pytest.mark.parametrize("claims", [{}, {"sid": LOGIN}], ids=["by its text", "by its claim"])
def test_a_login_that_was_logged_out_is_ended_in_every_spelling(mode, claims):
    token, another = _token(iat=1_796_000_000, **claims), _token(iat=1_796_000_001)
    account = {"endedLogins": [LOGIN if claims else _java_key(token)]}
    texts = [token, *_accepted_spellings_of(token)]
    assert len(texts) == 1 + len(ACCEPTED) > 1
    for text in texts:
        read = security._decode_jwt_token(text, _settings(mode))
        assert read["user"] == "u-1"                                    # a valid token in this mode
        assert security._login_was_ended(text, read, account)
        assert not security._login_was_ended(text, read, {"endedLogins": [_java_key(another)]})
    for text in (another, *_accepted_spellings_of(another)):
        assert not security._login_was_ended(text, security._decode_jwt_token(text, _settings(mode)), account)


def test_a_request_without_a_route_is_written_as_a_dash():
    def noted(request):
        security._note_route(SimpleNamespace(scope={"route": SimpleNamespace(path="/ai-service/known")}))
        assert security._route_being_served.get() == "/ai-service/known"
        security._note_route(request)  # the route before is not kept
        return security._route_being_served.get()

    for request in (None, object(), SimpleNamespace(), SimpleNamespace(scope=None), SimpleNamespace(scope={}),
                    SimpleNamespace(scope={"route": None}), SimpleNamespace(scope={"route": SimpleNamespace(path=7)}),
                    SimpleNamespace(scope={"route": SimpleNamespace(path="")})):
        assert contextvars.copy_context().run(noted, request) == "-"
    assert security._route_being_served.get() == "-"  # nothing was kept outside those runs
