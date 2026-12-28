"""Does this copy answer this test's paper?

A copy written for another paper (the right student, the wrong test) used to come
back as an ordinary checked copy: no answer found for almost every question, a
total of 0 to 3.5 out of 86, ink on the pages and the copy billed. The teacher
saw a bad mark, not the wrong paper.

Two things have to agree before a copy is refused:
- most of the paper's marks went unanswered, and
- most of the copy's writing answers none of the paper's questions.
A student who answered only a few questions fails the first test but not the
second: what little they wrote belongs to the questions they answered.

The limits were set on every checked copy kept for re-drawing (November and
December 2026). Every copy they refuse had answers to another paper,
or two students' copies in one PDF: a grammar test checked against a reading
paper, Science answers against a Physics paper, Geography against Chemistry.
Copies of the right paper with many questions left blank kept under a third of
their writing unplaced, so they still pass.
"""
from __future__ import annotations

import os
import re
from dataclasses import dataclass
from typing import Any, Iterable, Optional

from .choice_groups import _attempted, counted_flags

# A paper this short says too little either way.
MIN_QUESTIONS = 5
# Writing lines (two or more words, not printed on the sheet) a copy needs
# before its writing can be said to answer something else.
MIN_WRITTEN_LINES = 40
# Share of the paper's marks with no answer found.
MIN_UNANSWERED_SHARE = 0.6
# Share of the writing lines that lie in no answer.
MIN_STRAY_SHARE = 0.6
# An answer "spanning" more rows than this is a grader's slip, not an answer.
MAX_SPAN_ROWS = 120

_WORD = re.compile(r"[^\W\d_]{2,}")
# The marks the grader puts on an answer's own rows.
_MARK_STYLES = frozenset({"tick", "cross", "score", "underline", "circle"})


def enabled() -> bool:
    """Platform switch, on unless COPY_CHECK_PAPER_MATCH says off."""
    return os.getenv("COPY_CHECK_PAPER_MATCH", "1").strip().lower() not in ("0", "false", "off", "no")


@dataclass(frozen=True)
class Mismatch:
    unanswered: int
    questions: int
    unanswered_marks: float
    paper_marks: float
    stray_lines: int
    written_lines: int

    @property
    def stray_share(self) -> float:
        return self.stray_lines / self.written_lines if self.written_lines else 0.0


def _is_writing(line: dict[str, Any]) -> bool:
    return not line.get("printed") and len(_WORD.findall(str(line.get("text") or ""))) >= 2


def _answered_rows(verdicts: Iterable[dict[str, Any]], position: dict[str, int]) -> set[int]:
    """Row positions inside some answer: from its first row to its last, the
    rows the grader marked included. A duplicate answer counts as an answer."""
    covered: set[int] = set()
    for v in verdicts:
        main = [str(r) for r in v.get("answer_rows") or []]
        main += [str(a.get("target")) for a in v.get("annotations") or []
                 if isinstance(a, dict) and a.get("style") in _MARK_STYLES]
        for rows in (main, [str(r) for r in v.get("answer_rows_duplicate") or []]):
            spots = [position[r] for r in rows if r in position]
            if spots and max(spots) - min(spots) <= MAX_SPAN_ROWS:
                covered.update(range(min(spots), max(spots) + 1))
    return covered


def check(verdicts: list[dict[str, Any]], layout_map: Optional[dict[str, Any]],
          choice_groups: Optional[Iterable[Any]] = None) -> Optional[Mismatch]:
    """The evidence that this copy answers another paper, or None.

    `verdicts` are the graded questions in paper order; a question the grader
    could not mark (FAILED) counts as answered. Under an "any N of M" choice
    only the questions that count are weighed, so the parts a student was
    allowed to skip are not "unanswered"."""
    if len(verdicts) < MIN_QUESTIONS:
        return None
    lines = [line for page in (layout_map or {}).get("pages") or [] for line in page.get("lines") or []]
    written = [i for i, line in enumerate(lines) if _is_writing(line)]
    if len(written) < MIN_WRITTEN_LINES:
        return None

    flags = counted_flags(verdicts, choice_groups, layout_map)
    counted = [v for v in verdicts if flags.get(str(v.get("question_id")), True)]
    paper_marks = sum(float(v.get("max_marks") or 0) for v in counted)
    if paper_marks <= 0:
        return None
    missing = [v for v in counted if not _attempted(v)]
    missing_marks = sum(float(v.get("max_marks") or 0) for v in missing)
    if missing_marks / paper_marks < MIN_UNANSWERED_SHARE:
        return None

    position = {str(line.get("line_id")): i for i, line in enumerate(lines)}
    covered = _answered_rows(verdicts, position)
    stray = sum(1 for i in written if i not in covered)
    if stray / len(written) < MIN_STRAY_SHARE:
        return None
    return Mismatch(unanswered=len(missing), questions=len(counted), unanswered_marks=missing_marks,
                    paper_marks=paper_marks, stray_lines=stray, written_lines=len(written))


def message(m: Mismatch) -> str:
    """For the teacher (batch panel, bell, email); says what to do next."""
    return (
        f"This copy does not seem to answer this test's question paper: no answer was found for "
        f"{m.unanswered} of {m.questions} questions ({m.unanswered_marks:g} of {m.paper_marks:g} marks), "
        f"and {m.stray_share:.0%} of the writing on the copy belongs to none of them. Check that the "
        "test has the question paper the students wrote and that this PDF is this student's copy, "
        "then check it again. Nothing was charged."
    )
