"""The class's doubt queue. Pure: no I/O.

Anyone can type or speak a doubt at any time; classmates upvote; at the end
of each topic the teacher answers the top few once, for everyone.

What a learner types is never shown to the room as it arrives. A doubt
waits (`checked` is None) until it has been looked at; only one found fit
(`checked` True) is listed for the room, can be voted for, and can be
answered aloud. One found unfit (`checked` False) stays in the class record
for the human teacher and is shown to nobody else.
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Set

from . import typed

MAX_DOUBT_CHARS = 240
MAX_OPEN_PER_LEARNER = 3
MAX_QUEUE = 200
# A doubt that could not be looked at this many times is left waiting (the
# model is down): it is not asked about again, and never shown to the room.
MAX_CHECK_TRIES = 3

# What is never put on every screen, or read out, whatever else it says: a
# link, an e-mail address, a phone number.
_PRIVATE = re.compile(r"https?://|www\.|\S+@\S+\.\S+|(?:\d[\s\-().]{0,2}){10,}", re.IGNORECASE)


def private_detail(text_: Any) -> bool:
    """A link, an e-mail address or a phone number is in this text."""
    return bool(_PRIVATE.search(str(text_ or "")))


def _key(text_: str) -> str:
    return re.sub(r"[^\w]+", " ", (text_ or "").lower()).strip()


@dataclass
class Doubt:
    id: str
    text: str
    by: str                          # identity
    by_name: str
    at_ms: int
    spoken: bool = False
    voters: Set[str] = field(default_factory=set)
    answered: bool = False
    topic_index: int = 0
    # Asked aloud by the learner who was given the floor: answered first.
    pinned: bool = False
    # The class teacher could not answer it (off the lesson, or not a real
    # question): it is not tried again, and stays open for the human teacher.
    passed: bool = False
    # Taken off the room's list by staff. Kept in the class record.
    removed: bool = False
    # None = not looked at yet; True = fit for the room; False = held back.
    checked: Optional[bool] = None
    tries: int = 0

    @property
    def votes(self) -> int:
        return len(self.voters)

    @property
    def state(self) -> str:
        """What its author is told: waiting | shown | held."""
        return "waiting" if self.checked is None else ("shown" if self.checked else "held")

    def public(self) -> Dict[str, Any]:
        return {"id": self.id, "text": self.text, "by": self.by_name, "votes": self.votes,
                "spoken": self.spoken, "answered": self.answered}


class DoubtBoard:
    def __init__(self) -> None:
        self._items: List[Doubt] = []
        self._n = 0

    def add(self, identity: str, name: str, text_: str, *, now_ms: int, spoken: bool = False,
            topic_index: int = 0, pinned: bool = False) -> Optional[Doubt]:
        """Add a doubt, or count it as a vote for the same doubt already
        asked. Returns the doubt it landed on, or None when refused (empty,
        too many open from this learner, queue full)."""
        if not isinstance(text_, str):
            return None
        text_ = typed.one_line(text_)[:MAX_DOUBT_CHARS].strip()
        if len(_key(text_)) < 3:
            return None
        k = _key(text_)
        for d in self._items:
            if d.removed and _key(d.text) == k:
                return None          # staff took it off the list: not back in by retyping
            if not d.answered and _key(d.text) == k:
                if d.by != identity:
                    d.voters.add(identity)
                d.pinned = d.pinned or pinned
                return d
        mine = sum(1 for d in self._items if d.by == identity and not d.answered)
        if not pinned and (mine >= MAX_OPEN_PER_LEARNER or len(self._items) >= MAX_QUEUE):
            return None
        self._n += 1
        d = Doubt(id=f"d{self._n}", text=text_, by=identity, by_name=name, at_ms=now_ms, spoken=spoken,
                  topic_index=topic_index, pinned=pinned)
        if private_detail(text_):
            d.checked = False        # nobody needs to be asked about this one
        self._items.append(d)
        return d

    def upvote(self, identity: str, doubt_id: str) -> Optional[Doubt]:
        for d in self._items:
            if d.id == doubt_id and d.checked and not d.answered and not d.removed:
                if d.by == identity or identity in d.voters:
                    return None      # one vote each, none for your own
                d.voters.add(identity)
                return d
        return None

    def top(self, n: int = 3, *, with_floor: bool = False) -> List[Doubt]:
        """Open doubts fit for the room, most wanted first; ties go to the
        earlier one. `with_floor`: also the question just asked aloud by the
        learner who had the floor, which is looked at as it is answered."""
        open_ = [d for d in self._items if not d.answered and not d.passed and not d.removed
                 and (d.checked or (with_floor and d.pinned and d.checked is None))]
        return sorted(open_, key=lambda d: (not d.pinned, -d.votes, d.at_ms))[:max(n, 0)]

    def waiting(self, n: int = 25) -> List[Doubt]:
        """Doubts still to be looked at, oldest first. Not the one asked
        aloud from the floor: that is looked at when it is answered."""
        return [d for d in self._items if d.checked is None and not d.pinned and not d.answered and not d.removed
                and d.tries < MAX_CHECK_TRIES][:max(n, 0)]

    def waiting_count(self) -> int:
        """Doubts nobody could look at (so far): the room never saw them."""
        return sum(1 for d in self._items if d.checked is None and not d.answered and not d.removed)

    def mark_passed(self, ids: List[str]) -> None:
        for d in self._items:
            if d.id in ids:
                d.passed = True

    def remove(self, doubt_id: str) -> Optional[Doubt]:
        for d in self._items:
            if d.id == doubt_id and not d.removed:
                d.removed = True
                return d
        return None

    def mark_answered(self, ids: List[str]) -> None:
        for d in self._items:
            if d.id in ids:
                d.answered = True

    def open_count(self) -> int:
        """Doubts the class teacher can still take."""
        return sum(1 for d in self._items if d.checked and not d.answered and not d.passed and not d.removed)

    def public(self, n: int = 8) -> List[Dict[str, Any]]:
        return [d.public() for d in self.top(n)]

    def all(self) -> List[Doubt]:
        return list(self._items)

    def dump(self) -> Dict[str, Any]:
        """Plain data, for the class checkpoint."""
        return {"n": self._n, "items": [
            {"id": d.id, "text": d.text, "by": d.by, "by_name": d.by_name, "at_ms": d.at_ms, "spoken": d.spoken,
             "voters": sorted(d.voters), "answered": d.answered, "topic_index": d.topic_index, "pinned": d.pinned,
             "passed": d.passed, "removed": d.removed, "checked": d.checked, "tries": d.tries}
            for d in self._items]}

    @classmethod
    def restore(cls, state: Any) -> "DoubtBoard":
        board = cls()
        if not isinstance(state, dict):
            return board
        for row in state.get("items") or []:
            if not isinstance(row, dict) or not row.get("id") or not isinstance(row.get("text"), str):
                continue
            board._items.append(Doubt(
                id=str(row["id"]), text=row["text"], by=str(row.get("by") or ""), by_name=str(row.get("by_name") or ""),
                at_ms=row["at_ms"] if isinstance(row.get("at_ms"), int) else 0, spoken=bool(row.get("spoken")),
                voters={str(v) for v in (row.get("voters") or [])}, answered=bool(row.get("answered")),
                topic_index=row["topic_index"] if isinstance(row.get("topic_index"), int) else 0,
                pinned=bool(row.get("pinned")), passed=bool(row.get("passed")), removed=bool(row.get("removed")),
                checked=row["checked"] if isinstance(row.get("checked"), bool) else None,
                tries=row["tries"] if isinstance(row.get("tries"), int) and not isinstance(row.get("tries"), bool) else 0))
        n = state.get("n")
        # never hand out an id that is already in use
        board._n = max(n if isinstance(n, int) else 0, len(board._items),
                       *[int(d.id[1:]) for d in board._items if d.id[1:].isdigit()], 0)
        return board
