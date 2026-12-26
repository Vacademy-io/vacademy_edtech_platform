"""One timed question put to the whole class. Pure: no I/O.

The server's clock is the only clock: a round opens and closes at server
times, an answer is stamped when the server receives it, and the first answer
is final ("locked in").
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional

from . import scoring, typed

MCQ = "mcq"
NUMERIC = "numeric"
OPEN = "open"
POLL = "poll"       # a guess before teaching: no right answer, no streak

# A tap that left the phone before the bell but arrived just after still
# counts (network delay), scored as if it arrived at the bell.
GRACE_MS = 600
MAX_ANSWER_CHARS = 240

# How long each kind of round stays open by default (seconds).
DEFAULT_SECONDS = {MCQ: 20, NUMERIC: 30, OPEN: 45, POLL: 12}


@dataclass
class Answer:
    identity: str
    at_ms: int                       # elapsed since the round opened
    choice: Optional[int] = None     # mcq / poll
    text: Optional[str] = None       # numeric / open
    spoken: bool = False
    correct: Optional[bool] = None   # None until graded (or ungraded round)
    gained: int = 0


@dataclass
class RoundResult:
    round_id: str
    kind: str
    concept_id: Optional[str]
    people: int                      # learners present when the round closed
    answered: int
    correct: int
    counts: List[int]                # per option (mcq / poll)
    correct_index: Optional[int]
    correct_text: Optional[str]
    fastest: Optional[Dict[str, Any]]    # {"identity", "ms"} of the quickest correct answer
    graded: bool

    @property
    def percent_correct(self) -> int:
        """Of the learners PRESENT, not of those who answered: a silent half
        of the room is half the room not getting it."""
        base = max(self.people, self.answered, 1)
        return int(round(100 * self.correct / base))

    @property
    def percent_answered(self) -> int:
        return int(round(100 * self.answered / max(self.people, self.answered, 1)))

    @property
    def top_wrong_index(self) -> Optional[int]:
        """The most chosen wrong option: the class's shared misconception."""
        if self.correct_index is None or not self.counts:
            return None
        wrong = [(n, i) for i, n in enumerate(self.counts) if i != self.correct_index and n > 0]
        return max(wrong)[1] if wrong else None


@dataclass
class QuizRound:
    round_id: str
    kind: str
    prompt: str
    options: List[str]
    concept_id: Optional[str]
    opens_at_ms: int
    closes_at_ms: int
    correct_index: Optional[int] = None
    expected: Optional[str] = None
    number: int = 0                  # 1-based question number in the class
    closed: bool = False
    answers: Dict[str, Answer] = field(default_factory=dict)

    @property
    def window_ms(self) -> int:
        return max(self.closes_at_ms - self.opens_at_ms, 1)

    @property
    def graded(self) -> bool:
        return self.kind != POLL

    def public(self, now_ms: int) -> Dict[str, Any]:
        """What learners are told: never the answer."""
        return {
            "round_id": self.round_id, "kind": self.kind, "prompt": self.prompt, "options": list(self.options),
            "number": self.number, "opens_at_ms": self.opens_at_ms, "closes_at_ms": self.closes_at_ms,
            "seconds": int(round(self.window_ms / 1000)), "remaining_ms": max(self.closes_at_ms - now_ms, 0),
        }

    def submit(self, identity: str, *, now_ms: int, choice: Any = None, text_: Any = None, spoken: bool = False) -> str:
        """Record an answer. Returns "ok", or why it was refused: "closed",
        "late", "duplicate", "invalid"."""
        if self.closed:
            return "closed"
        if now_ms > self.closes_at_ms + GRACE_MS:
            return "late"
        if identity in self.answers:
            return "duplicate"
        elapsed = min(max(now_ms - self.opens_at_ms, 0), self.window_ms)
        if self.kind in (MCQ, POLL):
            if isinstance(choice, bool) or not isinstance(choice, int) or not (0 <= choice < len(self.options)):
                return "invalid"
            self.answers[identity] = Answer(identity=identity, at_ms=elapsed, choice=choice, spoken=spoken)
            return "ok"
        if isinstance(text_, (int, float)) and not isinstance(text_, bool):
            text_ = repr(text_)          # a device may send a typed number as a number
        value = typed.one_line(text_)[:MAX_ANSWER_CHARS].strip()
        if not value:
            return "invalid"
        self.answers[identity] = Answer(identity=identity, at_ms=elapsed, text=value, spoken=spoken)
        return "ok"

    def grade(self, *, open_scores: Optional[Dict[str, float]] = None, pass_threshold: float = 0.7) -> None:
        """Mark every answer. Deterministic for mcq / numeric; an open round
        uses `open_scores` (identity -> 0..1 from the model) and stays
        ungraded (correct=None) for anyone the model did not score."""
        for a in self.answers.values():
            if self.kind == MCQ:
                a.correct = (a.choice == self.correct_index) if self.correct_index is not None else None
            elif self.kind == NUMERIC:
                a.correct = scoring.numeric_correct(self.expected, a.text)
            elif self.kind == OPEN:
                s = (open_scores or {}).get(a.identity)
                a.correct = None if s is None else (s >= pass_threshold)
            else:
                a.correct = None

    def result(self, *, people: int) -> RoundResult:
        counts = [0] * len(self.options)
        for a in self.answers.values():
            if a.choice is not None and 0 <= a.choice < len(counts):
                counts[a.choice] += 1
        right = [a for a in self.answers.values() if a.correct]
        fastest = min(right, key=lambda a: a.at_ms) if right else None
        graded = self.graded and any(a.correct is not None for a in self.answers.values())
        if self.kind == MCQ and self.correct_index is not None:
            graded = True
        correct_text = self.expected
        if self.kind == MCQ and self.correct_index is not None and self.correct_index < len(self.options):
            correct_text = self.options[self.correct_index]
        return RoundResult(
            round_id=self.round_id, kind=self.kind, concept_id=self.concept_id, people=people,
            answered=len(self.answers), correct=len(right), counts=counts,
            correct_index=self.correct_index if self.kind == MCQ else None,
            correct_text=(correct_text or None) if self.graded else None,
            fastest={"identity": fastest.identity, "ms": fastest.at_ms} if fastest else None, graded=graded,
        )


def round_from_check(check: Dict[str, Any], *, round_id: str, concept_id: Optional[str], prompt: str, now_ms: int,
                     seconds: Optional[int] = None, number: int = 0, correct_index: Optional[int] = None) -> QuizRound:
    """A compiled check -> a class round. An mcq whose right option is not
    known (neither compiled nor resolved by the caller) is still asked, as an
    ungraded poll, rather than marked wrongly for the whole room."""
    kind = str(check.get("type") or OPEN)
    options = [str(o) for o in (check.get("options") or []) if str(o or "").strip()]
    expected = str(check.get("expected") or "").strip() or None
    if kind == MCQ and len(options) >= 2:
        idx = correct_index if correct_index is not None else scoring.resolve_mcq_answer({**check, "options": options})
        kind = MCQ if idx is not None else POLL
        correct_index = idx
    elif kind == NUMERIC and scoring.parse_expected_number(expected) is not None:
        options = []                       # an answer key that is not one number is asked as an open question
    else:
        kind, options, correct_index = OPEN, [], None
    secs = int(seconds or DEFAULT_SECONDS[kind])
    return QuizRound(round_id=round_id, kind=kind, prompt=prompt, options=options, concept_id=concept_id,
                     opens_at_ms=now_ms, closes_at_ms=now_ms + secs * 1000, correct_index=correct_index,
                     expected=expected, number=number)
