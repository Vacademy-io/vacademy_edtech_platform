"""The class's doubt queue. Pure: no I/O.

Anyone can type or speak a doubt at any time; classmates upvote; at the end
of each topic the teacher answers the top few once, for everyone.

What a learner types is never shown to the room as it arrives. A doubt
waits (`checked` is None) until it has been looked at; only one found fit
(`checked` True) is listed for the room, can be voted for, and can be
answered aloud. One found unfit (`checked` False) stays in the class record
for the human teacher and is shown to nobody else.

In a class where the AI teacher answers in writing (see `answers.py`), a
question goes to her first (`ai`), each on its own: what one learner means by
"but why?" is not what the next one means by it. What she can settle goes
back to whoever asked, in private, and never comes on the room's list. The
rest goes the way above.

What may come from a learner in trouble (`care.py`) is never refused, never
counted as a vote for somebody else's, and never answered by her. It is
looked at alone (`worry`), never in a batch with others: two looks at one text
can differ, and the milder one must not put it on the list. So is a message
with a phone number, a link or an address: it is kept from the list whatever
else it says, but it may be a call for help. What the same learner types
meanwhile waits for that look, and goes where that message goes: "he does it
every night" says nothing by itself.
"""
from __future__ import annotations

import re
import unicodedata
from dataclasses import dataclass, field, fields
from typing import Any, Dict, List, Optional, Set

from . import care, typed

MAX_DOUBT_CHARS = 240
MAX_OPEN_PER_LEARNER = 3               # on the room's list; not where the AI teacher answers in writing
MAX_PER_LEARNER = 30                   # in one class, whatever became of them
MAX_QUEUE = 800                        # greetings and the like do not count; past it, only a learner's first few
CHAT_KEPT = 200                        # ... of which the newest are kept
# A doubt that could not be looked at this many times is left waiting (the
# model is down): it is not asked about again, and never shown to the room.
MAX_CHECK_TRIES = 3
# A server that carries the class on after a crash gives out ids past any the
# one before it can have given out since its last save.
ID_JUMP = 1000

# What is never put on every screen, or read out, whatever else it says: a
# link, an e-mail address, a phone number.
_PRIVATE = re.compile(r"https?://|www\.|\S+@\S+\.\S+|(?:\d[\s\-().]{0,2}){10,}", re.IGNORECASE)


def private_detail(text_: Any) -> bool:
    """A link, an e-mail address or a phone number is in this text."""
    return bool(_PRIVATE.search(str(text_ or "")))


def _key(text_: str) -> str:
    """The words alone, for "is this the same question". The vowel signs of
    Indian scripts are no letters to Python, but they are part of the word;
    and next to numbers the signs of a sum count (5+3 is not 5-3)."""
    text_ = (text_ or "").lower()
    signs = "+-\u2212\u00d7\u00f7*/=<>^%" if any(c.isdigit() for c in text_) else ""
    return " ".join("".join(c if c.isalnum() or unicodedata.category(c)[0] == "M" else (f" {c} " if c in signs else " ") for c in text_).split())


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
    # ── answers ──
    reply: bool = False              # its author's screen can show an answer in writing
    # "" = not one for the AI teacher to look at | due = she is to | now = with the model | done = she did
    ai: str = ""
    ai_tries: int = 0
    place: int = -1                  # how far the class was when it was asked; -1 = not known
    answer: str = ""                 # what was answered
    answer_by: str = ""              # ai, staff: in writing | aloud: as the teacher said it to the room
    answer_name: str = ""            # which member of staff
    part: str = ""                   # the part of the lesson it is from, by name
    corrected: bool = False          # staff put the AI teacher's answer right
    done_ms: int = 0                 # when it was dealt with
    again: int = 0                   # still not clear: 1 = she explains it once more, 2 = a person's from here
    # Of those who voted: whose screens can show an answer in writing, and who typed this very question themselves.
    able: Set[str] = field(default_factory=set)
    same: Set[str] = field(default_factory=set)
    draft: str = ""                  # an answer she wrote for the assistant to send
    draft_part: str = ""
    chat: bool = False               # it asks for nothing (a greeting, thanks)
    # ── a learner who may be in trouble ──
    worry: bool = False              # its words may say so, or it holds a number, a link or an address: to be looked at alone
    care: bool = False               # it is so
    unsure: bool = False             # kept back by a server from before there were private messages: it may be one
    care_by: str = ""                # who said they are taking care of it
    # Two learners may share a first name, and here it must be clear who needs help. Beside `by_name`: a server from
    # before there were private messages shows that one to every teacher, for a question that was kept back.
    full_name: str = ""
    taken_ms: int = 0                # when somebody last saw to it
    follows: bool = False            # it goes on from another private message of theirs
    closed: bool = False             # its author has put it away: no screen of theirs shows it again
    alerted_ms: int = 0              # when the school's people were told
    # "Still not clear": from there on it is between its author and whoever explains it. This is the answer the others
    # who asked it have, and keep (in the words of `ClassAnswers.record`).
    others: Dict[str, Any] = field(default_factory=dict)

    @property
    def who(self) -> str:
        """Whose it is, for those who may know."""
        return self.full_name or self.by_name

    @property
    def votes(self) -> int:
        return len(self.voters)

    @property
    def with_ai(self) -> bool:
        return self.ai in ("due", "now")

    @property
    def written(self) -> bool:
        return bool(self.answer) and self.answer_by in ("ai", "staff")

    @property
    def open(self) -> bool:
        """Somebody (the AI teacher aloud, or a person) still has to take it."""
        return not (self.answered or self.removed or self.chat or self.care_by or self.with_ai)

    @property
    def state(self) -> str:
        """Where it stands: reading (with the AI teacher, or looked at alone)
        | waiting (to be looked at) | shown (on the room's list) | held (kept
        for the people who run the class) | answered | chat | care."""
        if self.care:
            return "care"
        if self.answered:
            return "answered"
        if self.removed:
            return "held"
        if self.with_ai:
            return "reading"
        if self.chat:
            return "chat"
        if self.passed:
            return "held"                # one she could not answer is a person's
        if self.checked is None:
            # One that is looked at alone is not on its way to the list: nobody is told that the class will see it.
            return "reading" if self.worry else "waiting"
        return "shown" if self.checked else "held"

    def public(self) -> Dict[str, Any]:
        return {"id": self.id, "text": self.text, "by": self.by_name, "votes": self.votes,
                "spoken": self.spoken, "answered": self.answered}


# The plain fields a class's checkpoint keeps as they are, each with what it is when left out.
_KEPT = {f.name: f.default for f in fields(Doubt) if isinstance(f.default, (str, int))}
_KEPT_SETS = ("voters", "able", "same")
# ... and what the summary of a class that is over keeps of a private message besides what it keeps of every question.
_KEPT_PRIVATE = ("reply", "full_name", "follows", "closed", "done_ms", "taken_ms", "alerted_ms")


class DoubtBoard:
    def __init__(self) -> None:
        self._items: List[Doubt] = []
        self._n = 0
        self._became: Dict[str, str] = {}  # joined to the same question on the list: its id -> that one's

    def add(self, identity: str, name: str, text_: str, *, now_ms: int, spoken: bool = False,
            topic_index: int = 0, pinned: bool = False, reply: bool = False, ai: str = "off",
            place: int = -1) -> Optional[Doubt]:
        """Add a doubt, or count it as a vote for the same doubt already
        asked. Returns the doubt it landed on, or None when refused (see
        `why_not`). `reply` = the learner's screen can show an answer in
        writing; `ai` = what the AI teacher does with it first: off (nothing)
        | draft (an answer for the assistant to send) | auto (she answers);
        `place` = how far the class is."""
        if not isinstance(text_, str):
            return None
        text_ = typed.one_line(text_)[:MAX_DOUBT_CHARS].strip()
        k = _key(text_)
        if len(k) < 3:
            return None
        worry, off_list = care.sounds_like(text_), False
        alone = worry or private_detail(text_)
        for d in self._items:
            if _key(d.text) != k:
                continue
            if d.by == identity and (d.with_ai or (d.worry and not d.care and d.open)):
                return d                 # sent twice (a cry for help that comes again is one more)
            if worry or d.care or (alone and d.by != identity):
                continue                 # another learner in trouble is never one more vote for the first
            if d.removed:
                if ai == "off" or d.by == identity:
                    return None          # staff took it off the list: not back in by retyping
                off_list = True          # she may still answer it to this learner alone
                continue
            if d.chat and ai != "off":
                return d                 # "yes": known to ask for nothing
            if not self._joins(d, identity, auto=ai == "auto", reply=reply, place=place):
                continue
            if d.by != identity:
                self._vote(d, identity, able=reply, same=reply)
            else:
                d.reply = d.reply or reply
            d.pinned = d.pinned or pinned
            return d
        mine = [d for d in self._items if d.by == identity]
        if len(mine) >= MAX_PER_LEARNER * (3 if worry else 1):
            return None
        few, full = sum(1 for d in mine if not d.chat) < MAX_OPEN_PER_LEARNER, sum(1 for d in self._items if not d.chat) >= MAX_QUEUE
        if not (pinned or worry) and ((full and not few) or (ai != "auto" and sum(
                1 for d in mine if (d.open or d.with_ai) and d.checked is not False and not d.passed) >= MAX_OPEN_PER_LEARNER)):
            return None
        return self._put(text=text_, by=identity, by_name=name, at_ms=now_ms, spoken=spoken, topic_index=topic_index,
                         pinned=pinned and not alone, reply=reply, ai="due" if ai != "off" and not alone else "", place=place, worry=alone,
                         checked=False if off_list else None)

    def _put(self, **what: Any) -> Doubt:
        self._n += 1
        d = Doubt(id=f"d{self._n}", **what)
        self._items.append(d)
        return d

    # ── private messages ─────────────────────────────────────────────────────

    def add_private(self, identity: str, name: str, text_: Any, *, now_ms: int, spoken: bool = False, topic_index: int = 0,
                    reply: bool = False, place: int = -1) -> Optional[Doubt]:
        """What a learner goes on to write after a private message, taken as
        it is: "no" is an answer too, and so is the same word twice. None
        when there is nothing in it, or far too many came."""
        text_ = typed.one_line(text_)[:MAX_DOUBT_CHARS].strip() if isinstance(text_, str) else ""
        if not text_ or sum(1 for d in self._items if d.by == identity) >= MAX_PER_LEARNER * 3:
            return None
        return self._put(text=text_, by=identity, by_name=name, at_ms=now_ms, spoken=spoken, topic_index=topic_index, reply=reply,
                         place=place)

    def private(self, d: Doubt, *, now_ms: int, follows: bool = False) -> List[Doubt]:
        """From here it is for the people who run the class, and for nobody
        else; and so is what the same learner typed after it, while it was
        being looked at ("please" asks for nothing by itself). Returns all
        that became private."""
        after = self._items[self._items.index(d) + 1:]
        took = [d, *(x for x in after if x.by == d.by and not x.pinned and (x.chat or (x.checked is None and (x.open or x.with_ai))))]
        for x in took:
            x.follows = (follows or x is not d) and not care.sounds_like(x.text)
            x.care, x.checked, x.ai, x.pinned, x.chat, x.done_ms = True, False, "done", False, False, now_ms
        return took

    def unsettled(self) -> List[Doubt]:
        """Words that sound like trouble, and nobody has looked at them (yet)."""
        return [d for d in self._items if d.worry and d.checked is None and d.open and care.sounds_like(d.text)]

    def close(self) -> None:
        """The class was closed before all of it could be looked at: what sounds like trouble counts as that."""
        for d in self.unsettled():
            if not d.care:
                self.private(d, now_ms=0)

    def _alone(self) -> Set[str]:
        """The learners one of whose messages is being looked at alone: what else they typed waits for that."""
        return {d.by for d in self._items if d.worry and d.checked is None and d.open}

    # ── joining, and voting ──────────────────────────────────────────────────

    @staticmethod
    def _joins(d: Doubt, identity: str, *, auto: bool, reply: bool, place: int) -> bool:
        """The same words as `d`: is it one more vote for that one? A learner
        who can be answered in private joins only what stands on the room's
        list (what is kept from it may be about them alone). Where the AI
        teacher answers, only one she passed on at this very place of the
        class: later on, the same words may ask for what she can answer."""
        if not d.open or d.again or (reply and d.by != identity and d.checked is not True):
            return False
        return not auto or (d.ai == "done" and place >= 0 and d.place == place)

    @staticmethod
    def _vote(d: Doubt, identity: str, *, able: bool, same: bool = False) -> None:
        d.voters.add(identity)
        if able:
            d.able.add(identity)
        if same:
            d.same.add(identity)

    def why_not(self, text_: Any) -> str:
        """Why `add` refused a text, for whoever typed it: short | held (staff
        took it off the list) | full."""
        k = _key(typed.one_line(text_)[:MAX_DOUBT_CHARS])
        if len(k) < 3:
            return "short"
        return "held" if any(d.removed and _key(d.text) == k for d in self._items) else "full"

    def fold(self, d: Doubt) -> Doubt:
        """This one was found fit for the room. When the same question stands
        on the list already, it counts as a vote there. Returns the one that
        stands. (An app that cannot show answers knows its question by its
        number: that one stays.) What was "still not clear" to one learner is
        never that one: whoever joined it would read what was written to them."""
        k = _key(d.text)
        for x in self._items:
            if x is not d and d.reply and not d.pinned and x.open and x.checked and not x.again and _key(x.text) == k:
                if x.by != d.by:
                    self._vote(x, d.by, able=True, same=True)
                x.voters |= d.voters - {x.by}
                x.able |= d.able - {x.by}
                x.same |= d.same - {x.by}
                if d.draft and not x.draft:
                    x.draft, x.draft_part = d.draft, d.draft_part
                self._items.remove(d)
                self._became[d.id] = x.id
                return x
        return d

    def upvote(self, identity: str, doubt_id: str, *, able: bool = False) -> Optional[Doubt]:
        for d in self._items:
            if d.id == doubt_id and d.checked and not d.answered and not d.removed and not d.again:
                if d.by == identity or identity in d.voters:
                    return None      # one vote each, none for your own
                self._vote(d, identity, able=able)
                return d
        return None

    def top(self, n: int = 3, *, with_floor: bool = False) -> List[Doubt]:
        """Open doubts fit for the room, most wanted first; ties go to the
        earlier one. `with_floor`: also the question just asked aloud by the
        learner who had the floor, which is looked at as it is answered."""
        open_ = [d for d in self._items if d.open and not d.passed
                 and (d.checked or (with_floor and d.pinned and d.checked is None))]
        return sorted(open_, key=lambda d: (not d.pinned, -d.votes, d.at_ms))[:max(n, 0)]

    def waiting(self, n: int = 25) -> List[Doubt]:
        """Doubts still to be looked at, oldest first. Not one that is looked
        at alone (`worry`), nor what the same learner typed besides; and not
        the one asked aloud from the floor: that is looked at when it is
        answered."""
        alone = self._alone()
        return [d for d in self._items if d.checked is None and not d.pinned and d.open and d.by not in alone and d.tries < MAX_CHECK_TRIES][:max(n, 0)]

    def waiting_count(self) -> int:
        """Doubts nobody could look at (so far): the room never saw them."""
        return sum(1 for d in self._items if d.checked is None and d.open and not d.worry)

    def due(self, n: int) -> List[Doubt]:
        """The ones the AI teacher is to look at, oldest first, one of each
        learner at a time: their next one may be about her answer to it."""
        busy, out = {d.by for d in self._items if d.ai == "now"} | self._alone(), []
        for d in self._items:
            if len(out) >= n:
                break
            if d.ai == "due" and not d.removed and d.by not in busy:
                busy.add(d.by)
                out.append(d)
        return out

    def before(self, d: Doubt) -> Optional[Doubt]:
        """The same learner's last question that was answered in writing: what "but why?" is about."""
        return next((x for x in reversed(self._items) if x is not d and x.by == d.by and x.answered and x.written and not x.care), None)

    def find(self, doubt_id: Any) -> Optional[Doubt]:
        """By its id, also the one it had before it was joined to another."""
        if not isinstance(doubt_id, str):
            return None
        doubt_id = self._became.get(doubt_id, doubt_id)
        return next((d for d in self._items if d.id == doubt_id), None)

    def was(self, d: Doubt) -> List[str]:
        """The ids of the questions that were joined to this one."""
        return [old for old, now in self._became.items() if now == d.id]

    def mark_chat(self, d: Doubt) -> None:
        """It asks for nothing: kept with the class, and out of everyone's
        way (`checked`: also for a report that does not know of `chat`)."""
        d.chat, d.checked = True, False
        for old in [x for x in self._items if x.chat][:-CHAT_KEPT]:
            self._items.remove(old)

    def mark_passed(self, ids: List[str]) -> None:
        for d in self._items:
            if d.id in ids:
                d.passed = True

    def remove(self, doubt_id: Any) -> Optional[Doubt]:
        d = self.find(doubt_id)
        if d is None or d.removed:
            return None
        d.removed = True
        if d.with_ai:
            d.ai = "done"                  # what the model says of it now no longer matters
        return d

    def mark_answered(self, ids: List[str]) -> None:
        for d in self._items:
            if d.id in ids:
                d.answered = True

    def open_count(self) -> int:
        """Doubts the class teacher can still take."""
        return sum(1 for d in self._items if d.checked and d.open and not d.passed)

    def public(self, n: int = 8) -> List[Dict[str, Any]]:
        return [d.public() for d in self.top(n)]

    def all(self) -> List[Doubt]:
        return list(self._items)

    def kept(self) -> List[Dict[str, Any]]:
        """The class's questions as its summary keeps them. held = looked at
        and not shown to the room; waiting = nobody could look at it. A
        private message keeps what it takes to go on with it, should the
        class be opened again. No word on `care` = it may be one."""
        return [{"id": d.id, "text": d.text, "by": d.by, "by_name": d.by_name, "votes": d.votes, "spoken": d.spoken,
                 "answered": d.answered, "topic_index": d.topic_index, "passed": d.passed, "removed": d.removed,
                 "held": d.checked is False, "waiting": d.checked is None, "same": sorted(d.same), "answer": d.answer,
                 "answer_by": d.answer_by, "answer_name": d.answer_name, "part": d.part, "corrected": d.corrected, "again": d.again,
                 "others": d.others, "chat": d.chat, "care_by": d.care_by, **({} if d.unsure and not d.care and not d.answer else {"care": d.care}),
                 **({name: getattr(d, name) for name in _KEPT_PRIVATE} if d.care else {})} for d in self._items]

    def dump(self) -> Dict[str, Any]:
        """Plain data, for the class checkpoint. One that was with the model
        is looked at anew by the server that carries the class on. What asks
        for nothing stands apart: a server from before there was `chat` would
        count it as an open question."""
        def row(d: Doubt) -> Dict[str, Any]:
            return {"id": d.id, "text": d.text, "by": d.by, "by_name": d.by_name, "at_ms": d.at_ms, "checked": d.checked,
                    **{name: getattr(d, name) for name in _KEPT}, "ai": "due" if d.with_ai else d.ai, "others": d.others,
                    **{name: sorted(getattr(d, name)) for name in _KEPT_SETS}}
        return {"n": self._n, "items": [row(d) for d in self._items if not d.chat], "chat": [row(d) for d in self._items if d.chat],
                "became": dict(self._became)}

    @classmethod
    def restore(cls, state: Any) -> "DoubtBoard":
        board = cls()
        if not isinstance(state, dict):
            return board
        for row in [*(state.get("items") or []), *(state.get("chat") or [])]:
            if not isinstance(row, dict) or not row.get("id") or not isinstance(row.get("text"), str):
                continue
            d = Doubt(
                id=str(row["id"]), text=row["text"], by=str(row.get("by") or ""), by_name=str(row.get("by_name") or ""),
                at_ms=row["at_ms"] if type(row.get("at_ms")) is int else 0,
                checked=row["checked"] if isinstance(row.get("checked"), bool) else None,
                others=row["others"] if isinstance(row.get("others"), dict) else {},
                **{name: row[name] if type(row.get(name)) is type(left_out) else left_out for name, left_out in _KEPT.items()},
                **{name: {str(v) for v in (row.get(name) or [])} for name in _KEPT_SETS})
            if "care" not in row:          # from a server that knew of no private messages: here, words of trouble are looked at alone
                d.unsure = d.checked is False
                d.worry = d.checked is None and (care.sounds_like(d.text) or private_detail(d.text))
            board._items.append(d)
        board._items.sort(key=lambda d: int(d.id[1:]) if d.id[1:].isdecimal() else 0)      # in the order they came
        became = state.get("became")
        board._became = {str(old): str(now) for old, now in became.items()} if isinstance(became, dict) else {}
        n = state.get("n")
        # never hand out an id that is already in use, here or on a learner's screen
        board._n = ID_JUMP + max(n if isinstance(n, int) else 0, len(board._items),
                                 *[int(d.id[1:]) for d in board._items if d.id[1:].isdecimal()], 0)
        return board
