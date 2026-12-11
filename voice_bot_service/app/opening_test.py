"""Try two opening lines on the same campaign.

An agent's opening line may hold alternatives separated by "||":

    नमस्ते! मैं … बोल रही हूँ। क्या आप … चाहते हैं? || नमस्ते, … से आरुषि। … लेना है?

Each call uses one of them, chosen from its correlation id, so the split is even,
random with respect to the lead, and the same everywhere within a call (the prompt,
the spoken line, the speech cache). The letter (A, B, …) is saved with the call as
diagnostics.openingVariant. One opening, or an empty side, means no test: the line
is used as before.

Why (2026-12-11): of 9,604 answered calls in three days, 1,505 were over within 10 s,
about when the 25-word opening reaches its question.
"""
from __future__ import annotations

import hashlib
from typing import List, Optional, Tuple

SEPARATOR = "||"


def variants(opening: Optional[str]) -> List[str]:
    """The alternatives in an authored opening line. PURE."""
    return [p.strip() for p in (opening or "").split(SEPARATOR) if p.strip()]


def choose(opening: Optional[str], corr: Optional[str]) -> Tuple[str, Optional[str]]:
    """(line to use, variant letter or None when there is nothing to test). PURE."""
    options = variants(opening)
    if len(options) < 2:
        return (options[0] if options else ""), None
    i = int(hashlib.sha256(str(corr or "").encode("utf-8")).hexdigest(), 16) % len(options)
    return options[i], chr(ord("A") + i)
