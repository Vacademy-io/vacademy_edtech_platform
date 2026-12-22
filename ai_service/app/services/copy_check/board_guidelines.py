"""How the remarks on a checked copy are worded, by examination board.

A board's conventions (CBSE marking-scheme steps, ICSE method and accuracy, a
state board's step marks ...) live as data in `board_guidelines/*.md`, never in
code. A file is a short header, a blank line, then the guidance:

    title: CBSE
    aliases: cbse, central board of secondary education

    <the wording rules>

To add or change a board, edit or drop a file there; nothing else changes. A
second directory named by COPY_CHECK_BOARD_GUIDELINES_DIR is read after the
built-in one and wins on a shared alias, so an operator can add a board without
a deploy of this package's files.

What applies to an exam, first match wins:
  1. `comment_guidelines` on the exam (the institute's own text);
  2. the profile whose alias is a whole-word match in `board`; the longest alias wins.
Only `board` is read, never the free-text `level` of a dashboard paper ("CBSE Class X"):
a dashboard copy's prompt stays exactly as it was unless its institute sets one of these.
Nothing matches -> "" and the prompt is exactly what it was.

These rules shape the WORDING of remarks only. Marks, the output format and the
one-score rule are not theirs to change (prompt_builder.comment_style_block).
"""
from __future__ import annotations

import logging
import os
import re
from functools import lru_cache
from pathlib import Path
from typing import Any, NamedTuple

logger = logging.getLogger(__name__)

BUILTIN_DIR = Path(__file__).parent / "board_guidelines"
ENV_DIR = "COPY_CHECK_BOARD_GUIDELINES_DIR"
# How a board MARKS (step marks, error carried forward ...), as against how its
# remarks are worded above. Same file format; read by the board name only.
MARKING_DIR = Path(__file__).parent / "board_marking"
MARKING_ENV_DIR = "COPY_CHECK_BOARD_MARKING_DIR"
GUIDELINES_CAP = 2000


class Profile(NamedTuple):
    title: str
    aliases: tuple[str, ...]
    text: str


def _norm(value: Any) -> str:
    """Lower case, letters and digits only, single spaces; padded so a whole-word
    match is a plain substring test."""
    return " " + " ".join(re.sub(r"[^0-9a-zऀ-ॿ]+", " ", str(value or "").lower()).split()) + " "


def parse(raw: str, fallback_title: str) -> Profile | None:
    head, _, body = raw.replace("\r\n", "\n").partition("\n\n")
    title, aliases = fallback_title, []
    for line in head.split("\n"):
        key, _, value = line.partition(":")
        key = key.strip().lower()
        if key == "title" and value.strip():
            title = value.strip()
        elif key == "aliases":
            aliases = [a.strip() for a in value.split(",") if a.strip()]
    text = body.strip()
    if not aliases or not text:
        return None
    return Profile(title, tuple(aliases), text[:GUIDELINES_CAP])


def _read_dir(path: Path) -> list[Profile]:
    out: list[Profile] = []
    try:
        files = sorted(path.glob("*.md"))
    except OSError:
        return out
    for f in files:
        try:
            profile = parse(f.read_text(encoding="utf-8"), f.stem)
        except Exception:  # noqa: BLE001 - one bad file never takes the others down
            logger.warning("board guidelines: could not read %s", f, exc_info=True)
            continue
        if profile is None:
            logger.warning("board guidelines: %s needs an 'aliases:' header and a body; skipped", f.name)
            continue
        out.append(profile)
    return out


@lru_cache(maxsize=8)
def _index(extra_dir: str, builtin: str = str(BUILTIN_DIR)) -> tuple[tuple[str, Profile], ...]:
    """(normalised alias, profile), the operator's directory after the built-in one."""
    by_alias: dict[str, Profile] = {}
    for directory in (Path(builtin), Path(extra_dir) if extra_dir else None):
        if directory is None:
            continue
        for profile in _read_dir(directory):
            for alias in profile.aliases:
                by_alias[_norm(alias)] = profile
    return tuple(by_alias.items())


def reload() -> None:
    _index.cache_clear()


def find(*names: Any) -> Profile | None:
    """The profile for the first of `names` that matches one; the longest alias wins."""
    return _find(_index(os.getenv(ENV_DIR, "").strip()), names)


def _find(index: tuple[tuple[str, Profile], ...], names: tuple[Any, ...]) -> Profile | None:
    for name in names:
        haystack = _norm(name)
        if not haystack.strip():
            continue
        best: tuple[int, Profile] | None = None
        for alias, profile in index:
            if alias in haystack and (best is None or len(alias) > best[0]):
                best = (len(alias), profile)
        if best is not None:
            return best[1]
    return None


def resolve(exam_context: Any) -> tuple[str, str]:
    """(title, guidance text) for this exam, or ("", "") when none applies."""
    ctx = exam_context if isinstance(exam_context, dict) else {}
    own = str(ctx.get("comment_guidelines") or "").strip()
    if own:
        return "the institute's", own[:GUIDELINES_CAP]
    profile = find(ctx.get("board"))
    return (profile.title, profile.text) if profile else ("", "")


def marking(exam_context: Any) -> tuple[str, str]:
    """(title, marking rules) of the exam's board, or ("", "") when it has none.

    Unlike the remark style these decide marks: step marks, a slip cut once and
    carried forward, credit for another valid method. Only `board` picks them -
    an institute's own remark wording never switches a board's marking on."""
    ctx = exam_context if isinstance(exam_context, dict) else {}
    index = _index(os.getenv(MARKING_ENV_DIR, "").strip(), str(MARKING_DIR))
    profile = _find(index, (ctx.get("board"),))
    return (profile.title, profile.text) if profile else ("", "")
