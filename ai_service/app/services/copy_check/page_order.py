"""Read a copy in the order it was WRITTEN when the scan is in the reverse order.

A copy is often scanned from its last page to its first (a phone stack turned
face down), so PDF page 1 holds the end of the paper. Everything that reads the
copy in sequence then reads it backwards: an answer that carries on to the next
sheet looks cut off at the sheet it started on, so a proof's conclusion on the
next page is "missing" and marks are taken for it (a Circles paper, 2026-12-16:
Q13 lost 1.5 marks that way). The neighbouring-page window of the locator and the
"first / last row of an answer" the grader reports are both in reading order.

How: each page that shows printed-style question numbers ("Q12.", "Question 13")
gets the lowest number on it. Over the PDF's page sequence those climb on a
normally scanned copy and fall on a reversed one. Only a clear, repeated fall
counts (three pages with numbers, at least 85% of the page pairs falling), so a
copy in order, a copy with no numbers and a copy in a mixed order are all left
alone.

What changes: only the order of `layout_map["pages"]` (reading order). Every page
keeps its `page_id` and its `page_index`, its place in the PDF, so drawing the
checked copy and the dashboard's overlay still find the right sheet. Nothing is
drawn differently; a copy already in order is untouched.

COPY_CHECK_PAGE_ORDER=off turns the step off.
"""
from __future__ import annotations

import logging
import os
import re
from typing import Any, Optional

logger = logging.getLogger(__name__)

# "Q12.", "Q.12", "Ques 12", "Question 12:" at the start of a row; a bare "12." is not
# taken, a maths copy is full of numbers.
_QUESTION = re.compile(r"^\s*(?:q|ques|question)\s*\.?\s*(\d{1,3})\b", re.IGNORECASE)
MIN_NUMBERED_PAGES = 3
MIN_FALLING_SHARE = 0.85
REVERSED = "reversed"


def enabled() -> bool:
    return os.getenv("COPY_CHECK_PAGE_ORDER", "on").strip().lower() not in ("0", "false", "off", "no")


def pdf_index(page: dict[str, Any], fallback: int) -> int:
    """The page's place in the PDF: its `page_index`, else its position in the list."""
    idx = page.get("page_index")
    return int(idx) if isinstance(idx, int) and not isinstance(idx, bool) and idx >= 0 else fallback


def pdf_indices(layout_map: dict[str, Any]) -> dict[str, int]:
    """page_id -> place in the PDF, whatever order the list is in."""
    return {str(p.get("page_id")): pdf_index(p, i)
            for i, p in enumerate(layout_map.get("pages") or []) if p.get("page_id")}


def _lowest_question(page: dict[str, Any]) -> Optional[int]:
    found = [int(m.group(1)) for line in page.get("lines") or []
             if (m := _QUESTION.match(str(line.get("text") or "")))]
    return min(found) if found else None


def is_reversed(layout_map: dict[str, Any]) -> bool:
    pages = layout_map.get("pages") or []
    if len(pages) < 2 or layout_map.get("page_order"):
        return False
    # Only a list that is still in PDF order can be judged by its sequence.
    indices = [pdf_index(p, i) for i, p in enumerate(pages)]
    if indices != sorted(indices):
        return False
    firsts = [n for n in (_lowest_question(p) for p in pages) if n is not None]
    if len(firsts) < MIN_NUMBERED_PAGES:
        return False
    falling = rising = 0
    for i in range(len(firsts)):
        for j in range(i + 1, len(firsts)):
            if firsts[i] > firsts[j]:
                falling += 1
            elif firsts[i] < firsts[j]:
                rising += 1
    total = falling + rising
    return total >= MIN_NUMBERED_PAGES and falling / total >= MIN_FALLING_SHARE


def apply(layout_map: dict[str, Any]) -> bool:
    """Put `pages` in reading order when the scan is reversed. True when it did.
    Never raises: a failure leaves the copy as it was."""
    try:
        if not enabled() or not is_reversed(layout_map):
            return False
        pages = layout_map["pages"]
        for i, page in enumerate(pages):
            page["page_index"] = pdf_index(page, i)
        layout_map["pages"] = list(reversed(pages))
        layout_map["page_order"] = REVERSED
        logger.info("Page order: the scan runs last page first; reading %d pages in reverse", len(pages))
        return True
    except Exception:  # noqa: BLE001
        logger.warning("Page order check failed; reading the pages as scanned", exc_info=True)
        return False
