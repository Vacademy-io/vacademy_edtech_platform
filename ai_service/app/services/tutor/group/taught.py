"""What has been taught in this class so far: what a written answer to a
learner may rest on (see `answers.py`). Pure: no I/O.

A list that grows at its end, in the order things happened, so the beginning of
what the model is given stays the same from one question to the next (and is
paid for once). Each part has a number that is never used again. The steps of
the lesson have theirs from the start, in the lesson's order; whatever else
happens gets the next one:

  * step: a step of the lesson the AI teacher gives, with the words on its
    board; taken off again when she does not come to its end;
  * asked: a question put to the class, once it is over, with its right answer;
  * said: a short explanation she gave when she was called;
  * reply: a learner's question she answered aloud;
  * heard: what the person who teaches said, when their own app sends it as
    text. Kept in memory only: it is never stored, and another server that
    carries the class on begins without it.

Never in it: a question the class was not asked yet, who asked or answered
anything, and what staff wrote to one learner in private.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Dict, Iterable, List, Optional, Set, Tuple

from . import typed

# All that happened, together. Past this the oldest parts are left out, a good piece at a time:
# taking a little off the front at every question would change the beginning every time.
MAX_CHARS = 60_000
KEPT_CHARS = 42_000
LESSON_CHARS = 90_000                  # of the whole lesson, where it is given as one
HEARD_PART_CHARS = 1_500               # what a person says is one part up to about here, then a new one
BOARD_CHARS = 1_500
PART_CHARS = 6_000

STEP, ASKED, SAID, REPLY, HEARD = "step", "asked", "said", "reply", "heard"
Place = Tuple[int, int]                # (topic, step) in the lesson


def board_words(ops: Iterable[Any]) -> str:
    """The words on a step's board, in the order they are drawn."""
    out: List[str] = []

    def add(*values: Any) -> None:
        words = " ".join(typed.one_line(v) if isinstance(v, str) else str(v) for v in values if v not in (None, ""))
        if words:
            out.append(words)

    def walk(items: Any) -> None:
        for op in items if isinstance(items, (list, tuple)) else []:
            if not isinstance(op, dict):
                continue
            kind = op.get("op")
            if kind in ("heading", "text", "callout", "annotate", "arrow"):
                add(op.get("text"))
            elif kind == "bullet":
                for item in op.get("items") or []:
                    add(item)
            elif kind == "formula":
                add(op.get("latex"), f"({op['caption']})" if op.get("caption") else None)
            elif kind == "table":
                for row in op.get("rows") or []:
                    if isinstance(row, (list, tuple)):
                        add(" | ".join(typed.one_line(str(c)) for c in row))
            elif kind in ("svg", "image", "video"):
                add(f"[Picture: {typed.one_line(op['description'])}]" if isinstance(op.get("description"), str) and op["description"].strip()
                    else None)
            elif kind == "columns":
                for col in op.get("columns") or []:
                    walk(col)

    walk(list(ops))
    return " / ".join(dict.fromkeys(out))[:BOARD_CHARS]


@dataclass
class Part:
    n: int
    kind: str
    title: str = ""
    said: str = ""
    board: str = ""

    @property
    def size(self) -> int:
        return len(self.title) + len(self.said) + len(self.board) + 40

    def public(self) -> Dict[str, Any]:
        return {"n": self.n, "kind": self.kind, "title": self.title, "said": self.said, "board": self.board}


class Taught:
    def __init__(self, lesson: Iterable[Tuple[Place, str, str, Iterable[Any]]] = ()) -> None:
        """`lesson` = its steps in order: (place, title, what is said, what is drawn)."""
        self._steps: Dict[Place, Part] = {}
        for place, title, said, ops in lesson:
            self._steps[place] = Part(len(self._steps) + 1, STEP, typed.one_line(title), typed.one_line(said)[:PART_CHARS], board_words(ops))
        self._n = len(self._steps)
        self._parts: List[Part] = []
        self._theirs: Set[Place] = set()   # steps a person taught, before they gave her the rest of the lesson
        self.moves = 0                     # how many parts there were so far: "how far the class is"

    def _add(self, part: Part) -> None:
        if not part.n:
            self._n += 1
            part.n = self._n
        part.said, part.board = part.said[:PART_CHARS], part.board[:BOARD_CHARS]
        self._parts.append(part)
        self.moves += 1
        if sum(p.size for p in self._parts) > MAX_CHARS:
            while len(self._parts) > 1 and sum(p.size for p in self._parts) > KEPT_CHARS:
                self._parts.pop(0)

    def step(self, place: Place) -> None:
        """A step the AI teacher gives. One given again is not listed twice."""
        part = self._steps.get(place)
        if part is not None and part not in self._parts:
            self._add(part)

    def cut(self, place: Place) -> None:
        """It was not said to its end (skipped, or left for another one)."""
        part = self._steps.get(place)
        self._parts = [p for p in self._parts if p is not part]

    def led(self, until: Place) -> None:
        """A person taught as far as this in their own way, and gives her the rest."""
        self._theirs = {place for place, part in self._steps.items() if place < until and part not in self._parts}

    def asked(self, *, prompt: str, options: Iterable[str], right: Optional[str]) -> None:
        """A question that is over. One without a right answer teaches nothing."""
        if not right or not str(prompt or "").strip():
            return
        listed = "; ".join(typed.one_line(str(o)) for o in options)
        said = typed.one_line(prompt) + (f" Options: {listed}." if listed else "") + f" Right answer: {typed.one_line(str(right))}"
        if not any(p.kind == ASKED and p.said == said for p in self._parts):
            self._add(Part(0, ASKED, said=said))

    def said(self, *, title: str, said: str, board: Iterable[str] = ()) -> None:
        self._add(Part(0, SAID, title=typed.one_line(title), said=typed.one_line(said),
                       board=" / ".join(typed.one_line(b) for b in board)))

    def replied(self, *, question: str, answer: str) -> None:
        self._add(Part(0, REPLY, title=typed.one_line(question), said=typed.one_line(answer)))

    def heard(self, text_: str) -> None:
        text_ = typed.one_line(text_)
        if not text_:
            return
        last = self._parts[-1] if self._parts else None
        if last is not None and last.kind == HEARD and len(last.said) < HEARD_PART_CHARS:
            last.said = f"{last.said} {text_}"[:PART_CHARS]
            return
        self._add(Part(0, HEARD, said=text_))

    def parts(self) -> List[Dict[str, Any]]:
        """What happened so far, in order."""
        return [p.public() for p in self._parts]

    def lesson(self, *, whole: bool = True) -> List[Dict[str, Any]]:
        """What the lesson has for what a person teaches in their own way:
        all of it, given or not, while they lead (`whole`); and once they gave
        her the rest, what came before that."""
        out, size = [], 0
        for p in [part for place, part in self._steps.items() if whole or place in self._theirs]:
            size += p.size
            if size > LESSON_CHARS:
                break
            out.append(p.public())
        return out

    def number_of(self, place: Optional[Place]) -> Optional[int]:
        """The number of a step, once it was given (and as long as it is on the list)."""
        part = self._steps.get(place) if place is not None else None
        return part.n if part is not None and part in self._parts else None

    @property
    def last(self) -> Optional[Part]:
        return self._parts[-1] if self._parts else None

    def title_of(self, n: Any) -> str:
        """What a part is called on a screen; "" for one with no name of its own."""
        return next((p.title for p in (*self._steps.values(), *self._parts) if p.n == n and p.kind in (STEP, SAID)), "")

    # ── the class's checkpoint ───────────────────────────────────────────────

    def dump(self) -> Dict[str, Any]:
        """Plain data. A step is kept as its number; what a person said is left out."""
        return {"n": self._n, "moves": self.moves, "theirs": sorted(self._steps[place].n for place in self._theirs), "parts": [
            {"n": p.n, "k": STEP} if p.kind == STEP else {"n": p.n, "k": p.kind, "title": p.title, "said": p.said, "board": p.board}
            for p in self._parts if p.kind != HEARD]}

    def restore(self, state: Any) -> None:
        """Carry on from a dump made with the very same lesson."""
        if not isinstance(state, dict):
            return
        steps = {p.n: p for p in self._steps.values()}
        for row in state["parts"] if isinstance(state.get("parts"), list) else []:
            n = _whole(row.get("n")) if isinstance(row, dict) else 0
            if row and row.get("k") == STEP and n in steps:
                self._add(steps[n])
            elif n > len(steps) and row.get("k") in (ASKED, SAID, REPLY) and isinstance(row.get("said"), str):
                self._add(Part(n, row["k"], str(row.get("title") or ""), row["said"], str(row.get("board") or "")))
        theirs = state["theirs"] if isinstance(state.get("theirs"), list) else []
        self._theirs = {place for place, part in self._steps.items() if part.n in theirs}
        self._n = max(self._n, _whole(state.get("n")), *(p.n for p in self._parts), 0)
        self.moves = max(self.moves, _whole(state.get("moves")))


def _whole(value: Any) -> int:
    return value if isinstance(value, int) and not isinstance(value, bool) else 0


__all__ = ["ASKED", "HEARD", "Part", "REPLY", "SAID", "STEP", "Taught", "board_words"]
