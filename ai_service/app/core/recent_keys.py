"""
Keys seen a short while ago, in this process and in bounded memory: an answer worth keeping for
a minute, or a log line that is written once in a while.
"""
from __future__ import annotations

import threading
import time
from collections import OrderedDict
from typing import Hashable


def _now() -> float:
    return time.monotonic()


class RecentKeys:
    """
    The keys put on record in the last `seconds`, at most `limit` of them.

    A key stays on record for `seconds` from the moment it was put there. Looking it up, or
    putting it again, does not make that longer. While `limit` keys are on record no other key
    is taken; the oldest one makes room when its time is over.
    """

    def __init__(self, seconds: float, limit: int) -> None:
        self.seconds = seconds
        self.limit = limit
        self._since: "OrderedDict[Hashable, float]" = OrderedDict()  # oldest first
        self._lock = threading.Lock()

    def put(self, key: Hashable) -> bool:
        """True when key is now on record and was not before; False when it was, or there is no room."""
        with self._lock:
            now = self._drop_old()
            if key in self._since or len(self._since) >= self.limit:
                return False
            self._since[key] = now
            return True

    def __contains__(self, key: Hashable) -> bool:
        with self._lock:
            self._drop_old()
            return key in self._since

    def __len__(self) -> int:
        with self._lock:
            return len(self._since)

    def _drop_old(self) -> float:
        """Every key stays equally long, so those whose time is over are the first ones."""
        now = _now()
        while self._since:
            key, since = next(iter(self._since.items()))
            if now - since < self.seconds:
                break
            del self._since[key]
        return now


__all__ = ["RecentKeys"]
