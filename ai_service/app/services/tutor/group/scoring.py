"""Marking and points for a class quiz. Pure: no I/O, no model.

A class quiz must be marked the instant it closes, for everyone at once, so
multiple-choice and numeric checks are marked here without a model. (In the
one-to-one tutor the live model marks every answer; that does not scale to a
room.) Open answers go to the model in batches; see `ports.BrainPort`.
"""
from __future__ import annotations

import re
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Sequence, Tuple

# Points for a correct answer: a floor for being right plus a bonus for speed.
BASE_POINTS = 500
SPEED_POINTS = 500
# Each correct answer in a row after the first adds this, up to the cap.
STREAK_STEP = 50
STREAK_CAP = 250
# An open answer has no speed bonus (typing speed is not understanding).
OPEN_POINTS = 600
# Taking part in an ungraded round (a poll, or an open round with no marker).
PARTICIPATION_POINTS = 100

# A bare letter: "B", "(b)", "Option B", "b."
_LETTER = re.compile(r"^\s*(?:(?i:option)\s*)?\(?([a-fA-F])\)?[\s.:)\-]*$")
# A letter that is clearly a label in front of text: "(B) 9.8", "B) 9.8",
# "B. 9.8", "B: 9.8", "Option B - 9.8". A plain "A force is ..." is a sentence.
_LETTER_PREFIX = re.compile(r"^\s*(?:(?i:option)\s+([a-fA-F])\b[\s.:)\-]*|\(([a-fA-F])\)\s*|([a-fA-F])[.):]\s+)\S")
# The same, for the label in front of an option ("(B) 9.8 m/s", "2. Force").
_OPTION_LABEL = re.compile(r"^\s*(?:\(([a-fA-F1-6])\)\s*|([a-fA-F1-6])[.):]\s+)(?=\S)")
# "12,000" / "1,00,000" / "1,234.5" are grouped digits; "9,8" is a decimal comma.
_GROUPED = r"\d{1,3}(?:,\d{2,3})*,\d{3}(?:\.\d+)?"
_NUM = r"(?:" + _GROUPED + r"|\d+(?:[.,]\d+)?|\.\d+)(?:[eE][-+]?\d+)?"
_GROUPED_NUMBER = re.compile(_GROUPED + r"(?:[eE][-+]?\d+)?")
# One number as people write it: 3 x 10^8, 10^-3, 2 1/2, 3/4, 9.8, with an
# optional sign ("-", "minus"), a count word (lakh, million) and a percent sign.
_EXPRESSION = re.compile(
    r"(?P<sign>(?:minus|negative)\s+|[-+]\s?)?"
    r"(?P<body>"
    r"(?P<man>" + _NUM + r")\s*[x*·]\s*10\s*(?:\^|\*\*)\s*\(?\s*(?P<exp>[-+]?\d+)\s*\)?"
    r"|10\s*(?:\^|\*\*)\s*\(?\s*(?P<pow>[-+]?\d+)\s*\)?"
    r"|(?P<whole>\d+)\s+(?P<mnum>\d+)\s*/\s*(?P<mden>\d+)(?!\d)(?!\s*/)"
    r"|(?P<fnum>" + _NUM + r")\s*/\s*(?P<fden>" + _NUM + r")(?!\d)(?!\s*/)"
    r"|(?P<plain>" + _NUM + r"))"
    r"(?:\s*(?P<mult>hundred|thousand|lakhs?|lacs?|crores?|million|billion)\b)?"
    r"(?P<pct>\s*(?:%|percent\b|per\s*cent\b))?",
    re.IGNORECASE)
_MULTIPLIER = {"hundred": 1e2, "thousand": 1e3, "lakh": 1e5, "lac": 1e5, "crore": 1e7, "million": 1e6, "billion": 1e9}
_SUPERSCRIPT_RUN = re.compile(r"[⁰¹²³⁴⁵⁶⁷⁸⁹⁻⁺]+")
_SUPERSCRIPT = str.maketrans("⁰¹²³⁴⁵⁶⁷⁸⁹⁻⁺", "0123456789-+")
_VULGAR = {"½": "1/2", "⅓": "1/3", "⅔": "2/3", "¼": "1/4", "¾": "3/4", "⅕": "1/5", "⅛": "1/8"}
_VULGAR_RUN = re.compile("[" + "".join(_VULGAR) + "]")
_LETTERS_BEFORE = re.compile(r"[^\W\d_]+$")
# Letters written straight in front of an amount that are not a unit's own
# digits ("Rs500" is five hundred; the 2 of "m2" or "H2O" is not an answer).
_MONEY = ("rs", "re", "inr", "usd", "eur", "gbp")


def _norm(s: Any) -> str:
    return re.sub(r"\s+", " ", str(s or "").strip().lower()).strip(" .")


def _strip_label(text_: str) -> str:
    """'(B) 9.8 m/s' -> '9.8 m/s'."""
    return _norm(_OPTION_LABEL.sub("", text_ or "", count=1))


def _bare_options(options: List[str]) -> List[str]:
    """Options without their labels, so labelled and bare text compare equal.
    Labels are removed only when every option carries one and they run in
    order (a, b, c ... or 1, 2, 3 ...): "A. P. J. Abdul Kalam" among unlabelled
    names keeps its initials."""
    labels = []
    for o in options:
        m = _OPTION_LABEL.match(o or "")
        labels.append((m.group(1) or m.group(2)).lower() if m else None)
    in_order = all(lab is not None for lab in labels) and (
        labels == [chr(ord("a") + i) for i in range(len(labels))]
        or labels == [str(i + 1) for i in range(len(labels))])
    return [_strip_label(o) if in_order else _norm(o) for o in options]


def resolve_mcq_answer(check: Dict[str, Any]) -> Optional[int]:
    """Index of the correct option of a compiled mcq check, or None when the
    plan does not say unambiguously (the engine then asks the model once per
    class, never per learner; if that fails too the question is asked as an
    unmarked poll). A wrong key would mark the whole room wrongly, so a guess
    is never returned.

    A compiled check carries `expected` as text, not an index, so it is
    matched against the options: an explicit index, exact text, a bare or
    clearly labelled letter, then one-and-only-one option named inside the
    expected line."""
    options = [str(o or "") for o in (check.get("options") or [])]
    if not options:
        return None
    idx = check.get("correct_index")
    if isinstance(idx, int) and not isinstance(idx, bool) and 0 <= idx < len(options):
        return idx
    expected = str(check.get("expected") or "").strip()
    if not expected:
        return None
    exp = _norm(expected)
    bare = _bare_options(options)
    full = [_norm(o) for o in options]
    # exact text (with or without its label)
    exact = [i for i in range(len(options)) if exp and exp in (bare[i], full[i])]
    if len(exact) == 1:
        return exact[0]
    if len(exact) > 1:
        return None
    m = _LETTER.match(expected)
    if m:
        letter = ord(m.group(1).lower()) - ord("a")
        return letter if letter < len(options) else None
    m = _LETTER_PREFIX.match(expected)
    if m:
        letter = ord(next(g for g in m.groups() if g).lower()) - ord("a")
        # "B) 9.8 m/s": the text after the label must not name another option
        tail = _norm(_LETTER_PREFIX.sub(lambda mm: mm.group(0)[-1], expected, count=1))
        named = [i for i in range(len(options)) if tail and tail in (bare[i], full[i])]
        if len(named) == 1:
            return named[0]
        return letter if letter < len(options) else None
    # Exactly one option is named inside the expected line. An option whose
    # text sits inside another matched option ("force" in "net force") does not
    # count on its own; two separate options named ("X, not Y") is unclear.
    inside = [i for i in range(len(options))
              if bare[i] and re.search(r"(?<![\w.])" + re.escape(bare[i]) + r"(?![\w])", exp)]
    if len(inside) > 1 and re.search(r"\b(?:not|rather than|instead of|unlike|except|nor)\b", exp):
        return None
    inside = [i for i in inside if not any(j != i and bare[i] != bare[j] and bare[i] in bare[j] for j in inside)]
    if len(inside) == 1:
        return inside[0]
    return None


def _plain(raw: str) -> float:
    return float(raw.replace(",", "") if _GROUPED_NUMBER.fullmatch(raw) else raw.replace(",", "."))


def _numbers(text_: Any, *, strict: bool) -> List[Tuple[float, bool]]:
    """Every number written in a text, in order, as (value, written as a
    percent). Understands 3/4, 2 1/2, 3 x 10^8, 10^-3, "minus 5", "2 lakh"
    and "50%". The exponent of a unit (m/s^2) is not a number of its own;
    `strict` (an answer key) also leaves out digits that belong to a word
    (m2, H2O)."""
    s = str(text_ or "").replace("−", "-").replace("×", "x")
    s = _VULGAR_RUN.sub(lambda m: " " + _VULGAR[m.group(0)], s)
    s = _SUPERSCRIPT_RUN.sub(lambda m: "^" + m.group(0).translate(_SUPERSCRIPT), s)
    out: List[Tuple[float, bool]] = []
    for m in _EXPRESSION.finditer(s):
        sign = (m.group("sign") or "").strip().lower()
        lead = s[:m.start()]
        prev = lead[-1:]
        if not sign and (prev.isdigit() or (prev == "." and lead[-2:-1].isdigit())):
            continue                           # the tail of something like 1.2.3
        if prev and prev in "^_" or lead.endswith("**"):
            continue                           # a unit's exponent or an index: s^2, s^-2, x_1
        negative = sign in ("minus", "negative")
        if sign == "-":
            # between two things a "-" is a hyphen or a subtraction, not a sign
            negative = not (prev.isalnum() or (prev and prev in ")]"))
        if strict and not sign and prev.isalpha():
            word = _LETTERS_BEFORE.search(lead)
            if word is None or word.group(0).lower() not in _MONEY:
                continue                       # digits that belong to a word: m2, H2O
        try:
            if m.group("man") is not None:
                value = _plain(m.group("man")) * 10.0 ** int(m.group("exp"))
            elif m.group("pow") is not None:
                value = 10.0 ** int(m.group("pow"))
            elif m.group("whole") is not None:
                value = int(m.group("whole")) + int(m.group("mnum")) / int(m.group("mden"))
            elif m.group("fnum") is not None:
                value = _plain(m.group("fnum")) / _plain(m.group("fden"))
            else:
                value = _plain(m.group("plain"))
        except (ValueError, ZeroDivisionError, OverflowError):
            continue
        word = (m.group("mult") or "").lower().rstrip("s")
        value *= _MULTIPLIER.get(word, 1.0)
        out.append((-value if negative else value, m.group("pct") is not None))
    return out


def _close(a: float, b: float, tolerance: float) -> bool:
    return abs(a - b) <= max(abs(b) * tolerance, 1e-9)


def parse_number(text_: Any) -> Optional[float]:
    """The first number in a typed or spoken answer ('about 9,8 m/s' -> 9.8,
    '12,000 rupees' -> 12000, '3/4' -> 0.75, '3 x 10^8' -> 300000000)."""
    found = _numbers(text_, strict=False)
    return found[0][0] if found else None


def _expected_number(text_: Any) -> Optional[Tuple[float, bool]]:
    """The one number an answer key stands for, as (value, written as a
    percent); None when it names none, or more than one ("between 3 and 5",
    "x = 2, y = 3", "5:30"). The same amount written twice ("3/4 or 0.75",
    "0.5 (50%)") is one number."""
    found = _numbers(text_, strict=True)
    if not found:
        return None
    first = found[0]
    amount = lambda v: (v[0] / 100.0) if v[1] else v[0]
    for other in found[1:]:
        if not (_close(other[0], first[0], 1e-9) or _close(amount(other), amount(first), 1e-9)):
            return None
    return first


def parse_expected_number(text_: Any) -> Optional[float]:
    """The number a numeric check is marked against, or None when its
    expected answer cannot be marked as one number (it is then asked as an
    open question, and marked by the model against the whole text)."""
    got = _expected_number(text_)
    return got[0] if got else None


def numeric_correct(expected: Any, given: Any, *, tolerance: float = 0.01) -> Optional[bool]:
    """True/False, or None when the expected answer is not one number (the
    round is then treated as an open one). The learner's answer is the first
    number they wrote, in whatever form: 0.75 and 3/4 are the same answer,
    and so are 0.5 and 50% when only one of the two was written as a percent."""
    want = _expected_number(expected)
    if want is None:
        return None
    found = _numbers(given, strict=False)
    if not found:
        return False
    value, percent = found[0]
    tries = [value]
    if percent != want[1]:
        tries.append(value / 100.0 if percent else value * 100.0)
    return any(_close(v, want[0], tolerance) for v in tries)


def points_for(*, correct: bool, elapsed_ms: int, window_ms: int, streak_before: int, speed: bool = True) -> int:
    """Points for one answer. `streak_before` = correct answers in a row
    before this one."""
    if not correct:
        return 0
    if not speed:
        return OPEN_POINTS + min(streak_before * STREAK_STEP, STREAK_CAP)
    window_ms = max(window_ms, 1)
    left = min(max(window_ms - max(elapsed_ms, 0), 0), window_ms) / window_ms
    return BASE_POINTS + int(round(SPEED_POINTS * left)) + min(streak_before * STREAK_STEP, STREAK_CAP)


@dataclass
class Standing:
    identity: str
    name: str
    points: int = 0
    streak: int = 0
    best_streak: int = 0
    correct: int = 0
    answered: int = 0
    # Concept ids this learner got wrong or did not answer: what a one-to-one
    # follow-up session should pick up.
    weak: List[str] = field(default_factory=list)
    # Order of first appearance, so equal points rank the same but list stably.
    seq: int = 0


class Scoreboard:
    """Points, streaks and ranks for one class. Learners never see each
    other's details beyond a first name and points on the leaderboard."""

    def __init__(self) -> None:
        self._by_id: Dict[str, Standing] = {}

    def ensure(self, identity: str, name: str = "") -> Standing:
        st = self._by_id.get(identity)
        if st is None:
            st = Standing(identity=identity, name=name or "Learner", seq=len(self._by_id))
            self._by_id[identity] = st
        elif name and st.name in ("", "Learner"):
            st.name = name
        return st

    def get(self, identity: str) -> Optional[Standing]:
        return self._by_id.get(identity)

    def rename(self, identity: str, name: str) -> None:
        """Shown to the class by this name from here on."""
        st = self._by_id.get(identity)
        if st is not None and name:
            st.name = name

    def record(self, identity: str, *, correct: Optional[bool], gained: int, concept_id: Optional[str]) -> Standing:
        """Apply one round's outcome. `correct=None` = an ungraded round
        (a poll, the quick guess): points only. The streak is left alone and
        it is not counted in `answered`, which is "marked questions answered"
        and so never more than the questions asked."""
        st = self.ensure(identity)
        st.points += max(gained, 0)
        if correct is None:
            return st
        st.answered += 1
        if correct:
            st.correct += 1
            st.streak += 1
            st.best_streak = max(st.best_streak, st.streak)
            if concept_id and concept_id in st.weak:
                st.weak.remove(concept_id)
        else:
            st.streak = 0
            if concept_id and concept_id not in st.weak:
                st.weak.append(concept_id)
        return st

    def missed(self, identity: str, concept_id: Optional[str]) -> None:
        """A graded round this learner did not answer: breaks the streak and
        counts as weak, without counting as an answer."""
        st = self.ensure(identity)
        st.streak = 0
        if concept_id and concept_id not in st.weak:
            st.weak.append(concept_id)

    def ranked(self) -> List[Tuple[int, Standing]]:
        """(rank, standing), best first. Equal points share a rank (1, 2, 2, 4)."""
        ordered = sorted(self._by_id.values(), key=lambda s: (-s.points, s.seq))
        out: List[Tuple[int, Standing]] = []
        rank, last_points = 0, None
        for i, st in enumerate(ordered, start=1):
            if st.points != last_points:
                rank, last_points = i, st.points
            out.append((rank, st))
        return out

    def rank_of(self, identity: str) -> Optional[int]:
        for rank, st in self.ranked():
            if st.identity == identity:
                return rank
        return None

    def top(self, n: int = 5) -> List[Dict[str, Any]]:
        return [{"rank": rank, "name": st.name, "points": st.points, "streak": st.streak}
                for rank, st in self.ranked()[:max(n, 0)] if st.points > 0]

    def standings(self) -> Sequence[Standing]:
        return [st for _, st in self.ranked()]

    def __len__(self) -> int:
        return len(self._by_id)

    def dump(self) -> List[Dict[str, Any]]:
        """Plain data, for the class checkpoint."""
        return [{"identity": st.identity, "name": st.name, "points": st.points, "streak": st.streak,
                 "best_streak": st.best_streak, "correct": st.correct, "answered": st.answered,
                 "weak": list(st.weak), "seq": st.seq}
                for st in sorted(self._by_id.values(), key=lambda x: x.seq)]

    @classmethod
    def restore(cls, rows: Any) -> "Scoreboard":
        board = cls()
        for row in rows if isinstance(rows, list) else []:
            if not isinstance(row, dict) or not row.get("identity"):
                continue
            st = board.ensure(str(row["identity"]), str(row.get("name") or ""))
            st.points = max(_int(row.get("points")), 0)
            st.streak = max(_int(row.get("streak")), 0)
            st.best_streak = max(_int(row.get("best_streak")), st.streak)
            st.correct = max(_int(row.get("correct")), 0)
            st.answered = max(_int(row.get("answered")), st.correct)
            st.weak = [str(c) for c in (row.get("weak") or []) if c]
        return board


def _int(value: Any) -> int:
    return value if isinstance(value, int) and not isinstance(value, bool) else 0


def first_name(name: str) -> str:
    """What classmates see of a learner on the leaderboard: a first name."""
    parts = [p for p in re.split(r"\s+", (name or "").strip()) if p]
    return parts[0][:24] if parts else "Learner"
