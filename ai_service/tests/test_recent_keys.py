"""core/recent_keys.py: keys seen a short while ago, for a fixed time and in bounded memory."""
import sys
import threading
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from app.core import recent_keys  # noqa: E402
from app.core.recent_keys import RecentKeys  # noqa: E402


@pytest.fixture
def clock(monkeypatch):
    now = SimpleNamespace(value=100.0)
    monkeypatch.setattr(recent_keys, "_now", lambda: now.value)
    return now


def test_a_key_is_on_record_for_its_time_and_not_longer(clock):
    keys = RecentKeys(60, 10)
    assert "a" not in keys
    assert keys.put("a") is True and "a" in keys
    clock.value += 59.9
    assert "a" in keys and keys.put("a") is False
    # Looking it up and putting it again have not made that longer.
    clock.value += 0.1
    assert "a" not in keys and keys.put("a") is True


def test_every_key_has_its_own_time(clock):
    keys = RecentKeys(60, 10)
    keys.put("a")
    clock.value += 30
    keys.put(("b", 1))
    clock.value += 30
    assert "a" not in keys and ("b", 1) in keys and len(keys) == 1


def test_no_more_than_the_limit_is_kept(clock):
    keys = RecentKeys(60, 2)
    assert [keys.put(k) for k in "abc"] == [True, True, False]
    assert ["a" in keys, "b" in keys, "c" in keys] == [True, True, False]
    clock.value += 60
    assert [keys.put(k) for k in "cde"] == [True, True, False]
    assert len(keys) == 2 and "a" not in keys


def test_many_keys_never_grow_it_past_the_limit(clock):
    keys = RecentKeys(60, 50)
    taken = 0
    for number in range(5_000):
        clock.value += 0.1
        taken += keys.put(number)
        assert len(keys) <= 50
    # 500 seconds: 50 keys in each minute that has begun.
    assert taken == 50 * 9


def test_one_of_several_threads_puts_a_key_first():
    keys = RecentKeys(60, 1_000)
    first = []

    def put_all():
        first.extend(number for number in range(300) if keys.put(number))

    threads = [threading.Thread(target=put_all) for _ in range(8)]
    [t.start() for t in threads]
    [t.join() for t in threads]
    assert sorted(first) == list(range(300)) and len(keys) == 300
