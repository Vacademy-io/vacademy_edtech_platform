"""Exact book sections for a companion lesson.

Chunks are linked to ONE topic each, by page. In a two-column textbook a single
page holds three or four headings, so a lesson could be handed its neighbour's
text. Here a subtopic's text is cut out of the chapter between its own printed
heading and the next one.

Opt-in per chapter, through the source's meta_json:
    {"headings_manual": [...], "lesson_sections": {"end": "Summary"}}
`end` is an optional heading that closes the last section (summary, exercises).
Two more optional keys repair a chapter by hand:
    "moved": [{"from": "...", "to": "...", "section": "<heading>"}]
        text read out of order (columns on a page): from the first phrase up to
        the second, it is taken out of where it landed and given to `section`.
    "rev": {"<heading>": 2}
        marks that lesson as outdated, so it is written again (and billed again).
    "figures": {"<figure id>": {"caption": "Fig. 1.5: ...", "section": "<heading>"}}
        the chapter's real figures. Any other extracted image (adverts, banners,
        stock photos) is never shown, in a lesson or in an answer.
Without the key nothing changes: a changed passage set is a new lesson version,
which would recompile and re-bill lessons that institutes already have.
"""
from __future__ import annotations

import re
from typing import Any, Dict, List, Optional, Tuple

MAX_OVERLAP = 600
MIN_OVERLAP = 20
_QUOTES = str.maketrans({"’": "'", "‘": "'", "–": "-", "—": "-", " ": " "})


def _join(chunks: List[Dict[str, Any]]) -> Tuple[str, List[int]]:
    """Chunk texts as one string without the overlap between neighbours, plus
    the offset at which each chunk's own text starts."""
    text, starts = "", []
    for c in chunks:
        body = c.get("content_text") or ""
        cut = 0
        for n in range(min(len(text), len(body), MAX_OVERLAP), MIN_OVERLAP - 1, -1):
            if text.endswith(body[:n]):
                cut = n
                break
        if text and not cut:
            text += "\n"
        starts.append(len(text))
        text += body[cut:]
    return text, starts


def _heading_at(text: str, title: str) -> Optional[int]:
    """Last place `title` stands as a heading: it starts a line and ends one (a
    bracketed figure reference may follow). Text extraction sometimes glues a
    heading to the sentence before it; that counts only when printed in capitals.
    Last, because chapter openers list every heading before the sections begin."""
    words = [re.escape(w) for w in title.translate(_QUOTES).split()]
    if not words:
        return None
    pattern = (r"(?im)(?:^[ \t#*]*|(?<=[.?!] ))(" + r"\s+".join(words)
               + r")[ \t*:]*(?:\([^)\n]{1,40}\)[ \t*]*)?$")
    plain = text.translate(_QUOTES)
    found = [m.start(1) for m in re.finditer(pattern, plain)
             if m.group(1).isupper() or not plain[plain.rfind("\n", 0, m.start(1)) + 1:m.start(1)].strip(" \t#*")]
    return found[-1] if found else None


def _phrase_at(text: str, phrase: str, start: int = 0) -> Optional[int]:
    words = [re.escape(w) for w in phrase.translate(_QUOTES).split()]
    m = re.compile(r"\s+".join(words)).search(text.translate(_QUOTES), start) if words else None
    return m.start() if m else None


def _spans(text: str, lo: int, hi: int, title: str, moved: List[Dict[str, Any]]) -> List[Tuple[int, int]]:
    """The section's text ranges in reading order, after the hand repairs."""
    spans, extra = [(lo, hi)], []
    for m in moved:
        a = _phrase_at(text, str(m.get("from") or ""))
        b = _phrase_at(text, str(m.get("to") or ""), a) if a is not None else None
        if a is None or b is None or b <= a:
            continue
        if m.get("section") == title:
            extra.append((a, b))
        spans = [(x, y) for s, e in spans for x, y in ((s, min(e, a)), (max(s, b), e)) if y > x] \
            if a < hi and b > lo else spans
    return sorted(spans + extra)


def slice_section(chunks: List[Dict[str, Any]], headings: List[str], title: str,
                  end: Optional[str] = None, moved: Optional[List[Dict[str, Any]]] = None,
                  rev: Any = None) -> Optional[List[Dict[str, Any]]]:
    """The chunks of `title`'s section, clipped to it. None when the headings
    cannot all be placed in book order (the caller keeps the page-linked chunks)."""
    if title not in headings or not chunks:
        return None
    text, starts = _join(chunks)
    marks = [_heading_at(text, h) for h in [*headings, *([end] if end else [])]]
    if any(m is None for m in marks) or any(b <= a for a, b in zip(marks, marks[1:])):
        return None
    i = headings.index(title)
    lo, hi = marks[i], marks[i + 1] if i + 1 < len(marks) else len(text)
    spans = _spans(text, lo, hi, title, [m for m in moved or [] if isinstance(m, dict)])
    out = []
    for c, a, b in zip(chunks, starts, [*starts[1:], len(text)]):
        cuts = [(max(a, x), min(b, y)) for x, y in spans if min(b, y) > max(a, x)]
        part = "\n".join(p for p in (text[x:y].strip() for x, y in cuts) if p)
        if part:
            clip = "+".join(f"{x}-{y}" for x, y in cuts) + (f"#{rev}" if rev else "")
            out.append({**c, "content_text": part, "clip": clip})
    return out or None


def section_chunks(repo, kb: Dict[str, Any], node: Dict[str, Any]) -> Optional[List[Dict[str, Any]]]:
    """The node's exact section, or None when its chapter has not opted in."""
    if node.get("level") != "subtopic" or not node.get("source_id"):
        return None
    source = repo.get_source(node["source_id"], kb["institute_id"])
    meta = (source or {}).get("meta") or {}
    opts = meta.get("lesson_sections")
    if not isinstance(opts, dict):
        return None
    headings = [" ".join(str(h).split()) for h in meta.get("headings_manual") or []]
    chunks = repo.get_chunks_for_pages(
        kb_id=kb["id"], institute_id=kb["institute_id"], page_start=1, page_end=100000,
        limit=400, source_id=node["source_id"],
    )
    title = node.get("title") or ""
    moved, rev = opts.get("moved"), opts.get("rev")
    out = slice_section(chunks, headings, title, opts.get("end"), moved if isinstance(moved, list) else None,
                        rev.get(title) if isinstance(rev, dict) else None)
    approved = opts.get("figures")
    if out and isinstance(approved, dict):
        mine = [fid for fid, f in approved.items() if (f or {}).get("section") == title]
        for i, c in enumerate(out):
            c["figure_ids"] = mine if i == 0 else []
    return out


def approved_figures(repo, institute_id: str, source_id: Optional[str]) -> Optional[Dict[str, Any]]:
    """The chapter's hand-made figure list, or None when it has none."""
    meta = (repo.get_source(source_id, institute_id) or {}).get("meta") or {} if source_id else {}
    opts = meta.get("lesson_sections")
    figs = opts.get("figures") if isinstance(opts, dict) else None
    return figs if isinstance(figs, dict) else None


def curate_figures(figures: List[Dict[str, Any]], approved: Optional[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """Only approved figures, under their approved captions."""
    if approved is None:
        return figures
    return [{**f, "caption": (approved[str(f["id"])] or {}).get("caption") or f.get("caption")}
            for f in figures if str(f.get("id")) in approved]
