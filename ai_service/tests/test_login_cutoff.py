"""Logins ended by a password change or "log out everywhere": same rule as common_service LoginCutoff."""
import hashlib
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core.security import _login_was_ended  # noqa: E402

CUTOFF_MS = 1_796_900_000_500
CUTOFF_S = CUTOFF_MS // 1000


def test_no_cutoff_changes_nothing():
    assert not _login_was_ended("t", {"iat": 1}, {})
    assert not _login_was_ended("t", {"iat": 1}, {"loginsValidAfter": None, "keptLogin": None})


def test_only_older_logins_end():
    user = {"loginsValidAfter": CUTOFF_MS}
    assert _login_was_ended("t", {"iat": CUTOFF_S - 1}, user)
    assert not _login_was_ended("t", {"iat": CUTOFF_S}, user)
    assert not _login_was_ended("t", {"iat": CUTOFF_S + 60}, user)


def test_the_kept_login_stays():
    user = {"loginsValidAfter": CUTOFF_MS, "keptLogin": hashlib.sha256(b"mine").hexdigest()}
    assert not _login_was_ended("mine", {"iat": CUTOFF_S - 9}, user)
    assert _login_was_ended("other", {"iat": CUTOFF_S - 9}, user)


def test_one_logged_out_login_ends_and_the_others_stay():
    # Integer.toHexString("header.payload.signature".hashCode()) in Java
    key = "fe108f37"
    assert _login_was_ended("header.payload.signature", {"iat": CUTOFF_S}, {"endedLogins": [key]})
    assert not _login_was_ended("header.payload.other", {"iat": CUTOFF_S}, {"endedLogins": [key]})
