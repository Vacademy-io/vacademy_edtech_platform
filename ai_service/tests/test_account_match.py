"""
core/account_match.py: the comparison of auth-service's answer with the token, the
AI_ACCOUNT_MATCH_MODE switch and the two lines with their limits.

The comparison is common_service JwtAuthFilter.issuedTo; the first table follows
JwtAuthFilterIssuedToTest. The sign-in functions that use it are in
test_account_match_sign_in.py. No database, no network.
"""
import logging
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core import account_match  # noqa: E402

OWN = {"username": "asha", "userId": "u-1"}
FAILED = "ACCOUNT_MATCH_FAILED"
UNUSUAL = "LOOKUP_CLIENT_ID_UNUSUAL"
INSTITUTE = "5d2a7f6c-1b3e-4c8a-9f10-2e6b7c8d9a01"


@pytest.fixture(autouse=True)
def fresh(monkeypatch):
    """The switch unset and no line written yet."""
    monkeypatch.delenv(account_match.MODE_ENV, raising=False)
    monkeypatch.setattr(account_match, "_failed_line_at", {})
    monkeypatch.setattr(account_match, "_client_id_line_at", {})


@pytest.fixture
def clock(monkeypatch):
    """The limiters' clock, moved by the test."""
    now = SimpleNamespace(value=5_000.0)
    monkeypatch.setattr(account_match, "_now", lambda: now.value)
    return now


@pytest.fixture
def lines(caplog):
    """The lines core/account_match.py has written, by their first word."""
    caplog.set_level(logging.WARNING, logger=account_match.__name__)

    def written(word):
        return [r.getMessage() for r in caplog.records
                if r.name == account_match.__name__ and r.getMessage().startswith(word)]

    return written


# ── the comparison ───────────────────────────────────────────────────────────

@pytest.mark.parametrize("username, token_user, found, expected", [
    # JwtAuthFilterIssuedToTest
    ("asha", "u-1", OWN, True),
    ("asha", "u-2", OWN, False),
    ("ravi", "u-1", OWN, False),
    ("asha", None, OWN, True),
    ("ravi", None, OWN, False),
    ("asha", "u-1", {"username": "\u200basha\u00a0", "userId": "u-1"}, True),
    (None, "u-1", OWN, False),
    # an answer without an id is matched by the username
    ("asha", "u-1", {"username": "asha"}, True),
    ("asha", "u-1", {"username": "asha", "userId": None}, True),
    ("ravi", "u-1", {"username": "asha"}, False),
    # letter case counts, in the id and in the username
    ("asha", "U-1", OWN, False),
    ("Asha", "u-1", OWN, False),
    ("asha", "u-1", {"username": "ASHA", "userId": "u-1"}, False),
    # only a JSON string is the token's value
    ("asha", "42", {"username": "asha", "userId": "42"}, True),
    ("asha", "42", {"username": "asha", "userId": 42}, False),
    ("asha", "42", {"username": "asha", "userId": 42.0}, False),
    ("asha", "True", {"username": "asha", "userId": True}, False),
    ("asha", "u-1", {"username": "asha", "userId": ["u-1"]}, False),
    ("asha", "u-1", {"username": "asha", "userId": {"id": "u-1"}}, False),
    ("asha", "u-1", {"username": "asha", "userId": ""}, False),
    ("7", "u-1", {"username": "7", "userId": "u-1"}, True),
    ("7", "u-1", {"username": 7, "userId": "u-1"}, False),
    ("asha", "u-1", {"username": ["asha"], "userId": "u-1"}, False),
    # no username in the answer, or no answer to read
    ("asha", "u-1", {"userId": "u-1"}, False),
    ("asha", "u-1", {"username": None, "userId": "u-1"}, False),
    ("asha", "u-1", None, False),
    ("asha", "u-1", ["asha", "u-1"], False),
    ("asha", "u-1", "asha", False),
])
def test_issued_to(username, token_user, found, expected):
    assert account_match.issued_to(username, token_user, found) is expected


@pytest.mark.parametrize("claim, expected", [
    ("u-1", "u-1"), ("U-1", "U-1"), (" u-1 ", " u-1 "),
    (None, None), ("", None), ("   ", None), ("\t\n", None), ("\u2003", None),
    (42, None), (0, None), (True, None), (["u-1"], None), ({"id": "u-1"}, None),
])
def test_the_claimed_user_id_is_a_string_that_is_not_blank(claim, expected):
    assert account_match.claimed_user_id(claim) == expected


@pytest.mark.parametrize("raw, cleaned", [
    ("asha", "asha"), ("Asha", "Asha"), ("asha@example.com", "asha@example.com"),
    (" asha ", "asha"), ("a sha", "asha"), ("as\tha\n", "asha"), ("\x0basha\x0c", "asha"),
    ("\u200basha", "asha"), ("as\u200dha", "asha"), ("asha\ufeff", "asha"), ("as\u00adha", "asha"),
    ("\u202easha\u202c", "asha"), ("\u2066asha\u2069", "asha"), ("as\u2060ha", "asha"),
    ("asha\u00a0", "asha"), ("a\u2003sha", "asha"), ("a\u202fsha", "asha"), ("a\u3000sha", "asha"),
    ("a\u2028sha", "asha"), ("", ""), ("  ", ""), ("\u3000\u200b", ""),
    # white space that is not one of the look-alikes goes at the ends only
    ("\u1680asha\u1680", "asha"), ("as\u1680ha", "as\u1680ha"), ("\x1fasha\x1c", "asha"), ("as\x1fha", "as\x1fha"),
    # neither white space nor invisible for the text sanitizer: these stay
    ("as\x85ha", "as\x85ha"), ("as\u2012ha", "as\u2012ha"),
])
def test_identifiers_are_cleaned_as_the_text_sanitizer_cleans_them(raw, cleaned):
    assert account_match.clean_identifier(raw) == cleaned


def test_no_identifier_stays_none():
    assert account_match.clean_identifier(None) is None


# ── the switch ───────────────────────────────────────────────────────────────

@pytest.mark.parametrize("value, expected", [
    (None, "enforce"), ("", "enforce"), ("  ", "enforce"),
    ("enforce", "enforce"), ("ENFORCE", "enforce"), (" enforce ", "enforce"),
    ("log", "log"), ("LOG", "log"), (" Log ", "log"),
    ("off", "enforce"), ("false", "enforce"), ("0", "enforce"), ("no", "enforce"), ("warn", "enforce"),
    ("logs", "enforce"), ("log,enforce", "enforce"), ("log only", "enforce"), ("shadow", "enforce"),
])
def test_only_log_is_read_as_log(monkeypatch, value, expected):
    if value is not None:
        monkeypatch.setenv(account_match.MODE_ENV, value)
    assert account_match.mode() == expected


@pytest.mark.parametrize("value", [None, "enforce", "log", "off"])
def test_the_tokens_own_account_is_accepted_in_every_mode(monkeypatch, lines, value):
    if value is not None:
        monkeypatch.setenv(account_match.MODE_ENV, value)
    assert account_match.accepts({"sub": "asha", "user": "u-1"}, OWN) is True
    assert account_match.accepts({"sub": " asha\u200b", "user": "u-1"}, OWN) is True
    assert account_match.accepts({"sub": "asha"}, OWN) is True
    assert lines(FAILED) == []


@pytest.mark.parametrize("claims, found", [
    ({"sub": "asha", "user": "u-1"}, {"username": "asha", "userId": "u-2"}),
    ({"sub": "x@asha", "user": "u-1"}, {"username": "asha", "userId": "u-2"}),
    ({"sub": "asha", "user": "U-1"}, OWN),
    ({"sub": "asha", "user": "42"}, {"username": "asha", "userId": 42}),
    ({"sub": "ravi"}, OWN),
    ({"sub": 7, "user": "u-1"}, {"username": "7", "userId": "u-1"}),
    ({"user": "u-1"}, OWN),
    (None, OWN),
    ({"sub": "asha", "user": "u-1"}, None),
])
def test_another_account_is_accepted_only_in_log_mode(monkeypatch, lines, claims, found):
    assert account_match.accepts(claims, found) is False
    monkeypatch.setenv(account_match.MODE_ENV, "enforce")
    assert account_match.accepts(claims, found) is False
    monkeypatch.setenv(account_match.MODE_ENV, "off")
    assert account_match.accepts(claims, found) is False
    monkeypatch.setenv(account_match.MODE_ENV, "log")
    assert account_match.accepts(claims, found) is True


# ── ACCOUNT_MATCH_FAILED ─────────────────────────────────────────────────────

def test_the_line_names_the_mode_the_path_and_the_two_ids(monkeypatch, lines, clock):
    request = SimpleNamespace(scope={"type": "http", "path": "/ai-service/assistant/sessions"})
    with account_match.lookup_for(request):
        account_match.accepts({"sub": "x@asha", "user": "u-1"}, {"username": "asha", "userId": "u-2"})
    clock.value += account_match.LINE_INTERVAL_S
    monkeypatch.setenv(account_match.MODE_ENV, "log")
    account_match.accepts({"sub": "x@asha", "user": "u-1"}, {"username": "asha", "userId": "u-2"})
    assert lines(FAILED) == [
        "ACCOUNT_MATCH_FAILED mode=enforce path=/ai-service/assistant/sessions token_user=u-1 found_user=u-2",
        "ACCOUNT_MATCH_FAILED mode=log path=- token_user=u-1 found_user=u-2",
    ]


def test_the_line_is_a_warning(caplog):
    with caplog.at_level(logging.DEBUG, logger=account_match.__name__):
        account_match.accepts({"sub": "asha", "user": "u-1"}, {"username": "asha", "userId": "u-2"})
    assert [r.levelno for r in caplog.records if r.getMessage().startswith(FAILED)] == [logging.WARNING]


@pytest.mark.parametrize("claims, found, ids", [
    ({"sub": "asha"}, {"username": "ravi", "userId": "u-2"}, "token_user=- found_user=u-2"),
    ({"sub": "asha", "user": ""}, {"username": "ravi", "userId": "u-2"}, "token_user=- found_user=u-2"),
    ({"sub": "asha", "user": 42}, {"username": "ravi", "userId": "u-2"}, "token_user=- found_user=u-2"),
    ({"sub": "asha", "user": "u-1"}, {"username": "ravi"}, "token_user=u-1 found_user=-"),
    ({"sub": "asha", "user": "u-1"}, {"username": "asha", "userId": 42}, "token_user=u-1 found_user=42"),
    ({"sub": "asha", "user": "u-1"}, {"username": "asha", "userId": True}, "token_user=u-1 found_user=-"),
    ({"sub": "asha", "user": "u-1"}, {"username": "asha", "userId": ["u-2"]}, "token_user=u-1 found_user=-"),
    ({"sub": "asha", "user": "u-1"}, ["asha"], "token_user=u-1 found_user=-"),
    ({"sub": "asha", "user": "u 1\nx"}, {"username": "asha", "userId": "u\t2\u00e9"}, "token_user=u_1_x found_user=u_2_"),
    ({"sub": "asha", "user": "ravi@example.com"}, {"username": "asha", "userId": "a/b=c,d;e"},
     "token_user=ravi_example.com found_user=a_b_c_d_e"),
    ({"sub": "asha", "user": "A.b_c:d-1"}, {"username": "ravi", "userId": "A.b_c:d-1"},
     "token_user=A.b_c:d-1 found_user=A.b_c:d-1"),
    ({"sub": "asha", "user": "a" * 80}, {"username": "asha", "userId": "b" * 80},
     f"token_user={'a' * 64} found_user={'b' * 64}"),
])
def test_ids_are_written_as_one_bounded_word(lines, claims, found, ids):
    account_match.accepts(claims, found)
    assert lines(FAILED) == [f"ACCOUNT_MATCH_FAILED mode=enforce path=- {ids}"]


def test_the_line_carries_no_username(lines):
    account_match.accepts({"sub": "ravi@example.com", "user": "u-1", "username": "ravi@example.com"},
                          {"username": "asha@example.com", "userId": "u-2", "fullName": "Asha Rao"})
    (line,) = lines(FAILED)
    assert line == "ACCOUNT_MATCH_FAILED mode=enforce path=- token_user=u-1 found_user=u-2"
    for private in ("ravi", "asha", "example.com", "Rao"):
        assert private not in line


def test_one_line_for_a_token_user_in_a_minute(lines, clock):
    other = {"username": "asha", "userId": "u-2"}
    for seconds in (0, 1, 30, 59.9):
        clock.value = 5_000.0 + seconds
        assert account_match.accepts({"sub": "asha", "user": "u-1"}, other) is False
    assert len(lines(FAILED)) == 1
    clock.value = 5_000.0 + account_match.LINE_INTERVAL_S
    assert account_match.accepts({"sub": "asha", "user": "u-1"}, other) is False
    assert len(lines(FAILED)) == 2
    clock.value += 59.9
    account_match.accepts({"sub": "asha", "user": "u-1"}, other)
    assert len(lines(FAILED)) == 2


def test_each_token_user_has_its_own_minute(lines, clock):
    other = {"username": "asha", "userId": "u-9"}
    for user in ("u-1", "u-2", "u-1", "u-3", "u-2"):
        account_match.accepts({"sub": "asha", "user": user}, other)
    assert [line.split()[3] for line in lines(FAILED)] == ["token_user=u-1", "token_user=u-2", "token_user=u-3"]


def test_tokens_without_a_user_id_share_one_minute(lines, clock):
    for claims in ({"sub": "ravi"}, {"sub": "mira"}, {"sub": "ravi", "user": ""}):
        account_match.accepts(claims, OWN)
    assert lines(FAILED) == ["ACCOUNT_MATCH_FAILED mode=enforce path=- token_user=- found_user=u-1"]


def test_the_record_of_token_users_is_bounded(monkeypatch, lines, clock):
    monkeypatch.setattr(account_match, "MAX_TRACKED_USERS", 3)
    other = {"username": "asha", "userId": "u-9"}

    def refuse(user):
        assert account_match.accepts({"sub": "asha", "user": user}, other) is False
        assert len(account_match._failed_line_at) <= 3

    for user in ("u-1", "u-2", "u-3"):
        refuse(user)
    assert len(lines(FAILED)) == 3

    # A fourth token user inside the minute is refused all the same, and gets no line.
    clock.value += 10
    for user in ("u-4", "u-5", "u-4", "u-1"):
        refuse(user)
    assert len(lines(FAILED)) == 3
    assert sorted(account_match._failed_line_at) == ["u-1", "u-2", "u-3"]

    # A minute after the first three, their places are free.
    clock.value += account_match.LINE_INTERVAL_S
    for user in ("u-4", "u-5", "u-6", "u-7", "u-4"):
        refuse(user)
    assert [line.split()[3] for line in lines(FAILED)[3:]] == ["token_user=u-4", "token_user=u-5", "token_user=u-6"]
    assert sorted(account_match._failed_line_at) == ["u-4", "u-5", "u-6"]


def test_many_token_users_never_grow_the_record_past_its_limit(monkeypatch, lines, clock):
    monkeypatch.setattr(account_match, "MAX_TRACKED_USERS", 50)
    other = {"username": "asha", "userId": "u-9"}
    for number in range(5_000):
        clock.value += 0.01
        account_match.accepts({"sub": "asha", "user": f"u-{number}"}, other)
        assert len(account_match._failed_line_at) <= 50
    # 50 seconds have passed: the first 50 token users got a line, nobody after them.
    assert len(lines(FAILED)) == 50


# ── the path of the lookup ───────────────────────────────────────────────────

def _path_in_line(lines, request):
    account_match._failed_line_at.clear()
    before = len(lines(FAILED))
    with account_match.lookup_for(request):
        account_match.accepts({"sub": "asha", "user": "u-1"}, {"username": "asha", "userId": "u-2"})
    (line,) = lines(FAILED)[before:]
    return line.split()[2]


def test_the_path_is_the_one_the_router_matched(lines):
    scope_and_url = SimpleNamespace(scope={"path": "/ai-service/a"}, url=SimpleNamespace(path="/ai-service/b"))
    assert _path_in_line(lines, scope_and_url) == "path=/ai-service/a"
    assert _path_in_line(lines, SimpleNamespace(url=SimpleNamespace(path="/ai-service/b"))) == "path=/ai-service/b"


@pytest.mark.parametrize("request_like", [
    None, object(), SimpleNamespace(headers={}), SimpleNamespace(scope={}), SimpleNamespace(scope={"path": None}),
    SimpleNamespace(scope={"path": ""}), SimpleNamespace(scope={"path": 7}), SimpleNamespace(url=None),
])
def test_a_lookup_without_a_path_writes_a_dash(lines, request_like):
    assert _path_in_line(lines, request_like) == "path=-"


def test_the_path_is_written_as_one_bounded_word(lines):
    spaced = SimpleNamespace(scope={"path": "/a b\nACCOUNT_MATCH_FAILED mode=log\t\u00e9\x7f"})
    assert _path_in_line(lines, spaced) == "path=/a_b_ACCOUNT_MATCH_FAILED_mode=log___"
    long = SimpleNamespace(scope={"path": "/" + "p" * 400})
    assert _path_in_line(lines, long) == "path=/" + "p" * (account_match.MAX_LOGGED_PATH - 1)


def test_the_path_is_forgotten_after_the_lookup(lines):
    outer = SimpleNamespace(scope={"path": "/outer"})
    inner = SimpleNamespace(scope={"path": "/inner"})
    with account_match.lookup_for(outer):
        assert _path_in_line(lines, inner) == "path=/inner"
        assert account_match._lookup_path.get() == "/outer"
    assert account_match._lookup_path.get() == "-"
    with pytest.raises(RuntimeError):
        with account_match.lookup_for(outer):
            raise RuntimeError("the lookup failed")
    assert account_match._lookup_path.get() == "-"


# ── LOOKUP_CLIENT_ID_UNUSUAL ─────────────────────────────────────────────────

@pytest.mark.parametrize("client_id, kind", [
    (None, "missing"), ("", "missing"),
    ("inst-1", "shape"), ("x@asha", "shape"), ("asha@example.com", "shape"), (" ", "shape"), ("null", "shape"),
    (INSTITUTE.upper(), "shape"), (INSTITUTE.replace("-", ""), "shape"), (" " + INSTITUTE, "shape"),
    (INSTITUTE + "\n", "shape"), ("{" + INSTITUTE + "}", "shape"), (INSTITUTE + "@asha", "shape"),
    (INSTITUTE[:-1], "shape"), (INSTITUTE + "0", "shape"), (INSTITUTE[:-1] + "g", "shape"), (7, "shape"),
])
def test_an_unusual_client_id_writes_its_kind(lines, client_id, kind):
    with account_match.lookup_for(SimpleNamespace(scope={"path": "/ai-service/x"})):
        account_match.note_client_id(client_id)
    assert lines(UNUSUAL) == [f"LOOKUP_CLIENT_ID_UNUSUAL kind={kind} path=/ai-service/x"]


@pytest.mark.parametrize("client_id", [INSTITUTE, "00000000-0000-0000-0000-000000000001",
                                       "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d"])
def test_an_institute_id_writes_nothing(lines, clock, client_id):
    account_match.note_client_id(client_id)
    assert lines(UNUSUAL) == []
    # ... and does not use up the minute of an unusual one.
    account_match.note_client_id(None)
    assert lines(UNUSUAL) == ["LOOKUP_CLIENT_ID_UNUSUAL kind=missing path=-"]


def test_each_kind_of_the_client_id_line_is_written_once_in_a_minute(lines, clock):
    """A client that never sends a clientId does not hide the ones that send an unusual one."""
    missing, shape = (f"LOOKUP_CLIENT_ID_UNUSUAL kind={kind} path=-" for kind in ("missing", "shape"))
    for client_id in (None, "inst-1", None, "", "x@asha", "inst-1"):    # at 10, 20 ... 60 seconds
        clock.value += 10
        account_match.note_client_id(client_id)
    assert lines(UNUSUAL) == [missing, shape]
    clock.value += account_match.LINE_INTERVAL_S - 50       # a minute after the first of the two
    account_match.note_client_id("inst-1")
    assert lines(UNUSUAL) == [missing, shape]
    account_match.note_client_id(None)
    assert lines(UNUSUAL) == [missing, shape, missing]
    clock.value += 10                                       # and a minute after the second
    account_match.note_client_id(None)
    account_match.note_client_id("inst-1")
    assert lines(UNUSUAL) == [missing, shape, missing, shape]
    assert set(account_match._client_id_line_at) == {"missing", "shape"}


def test_the_client_id_line_carries_no_header_value(lines):
    account_match.note_client_id("asha@example.com")
    (line,) = lines(UNUSUAL)
    assert line == "LOOKUP_CLIENT_ID_UNUSUAL kind=shape path=-"
    assert "asha" not in line and "example.com" not in line
