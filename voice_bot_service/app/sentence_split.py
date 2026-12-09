"""Never end a spoken sentence on a single-letter abbreviation ("B. Tech").

Why (12-04 review of 12-03 calls): the Bihar agent asks "आप कौन सा course
करना चाहते हैं — BBA, BCA, Polytechnic या B. Tech?". pipecat's TTS text
aggregator asks NLTK where the sentence ends once it sees "." plus one more
character, and NLTK splits "… या B. T…" after "B.". "Tech?" then became its own
sentence and, when the caller cut in, it played later on its own — "जी। Tech?",
"कोई बात नहीं। Tech?" — in 126 of the 673 calls (19%) that said "B. Tech".

The fix wraps the matcher the aggregator uses: a boundary that falls right
after a lone letter + "." ("B.", "M. A.") is skipped and the next boundary is
used instead, so "… या B. Tech?" stays one sentence. Everything else is the
original matcher's answer.
"""
from __future__ import annotations

import re

import logging

logger = logging.getLogger(__name__)

# A single Latin letter followed by "." at the very end: "B.", " M.", "(A."
_INITIAL_END = re.compile(r"(?:^|[\s(\"'—–-])[A-Za-z]\.\s*$")


def skip_initials(match):
    """Wrap a match_endofsentence-style function (text -> end index or 0)."""

    def _match(text: str) -> int:
        offset = 0
        stripped_len = len((text or "").rstrip())
        for _ in range(16):                    # bounded: a few initials per sentence at most
            p = match(text[offset:])
            if not p:
                return 0
            end = offset + p
            if _INITIAL_END.search(text[:end]) and end < stripped_len:
                offset = end                   # "B." with more text after it: not an end
                continue
            return end
        return 0

    _match._vac_skip_initials = True
    return _match


def sentence_end(pattern, buf: str):
    """End index of the first spoken sentence in ``buf`` (``pattern`` = a regex for
    the terminator), never after a lone initial ("… या B." then "Tech?"); None when
    no complete sentence is in yet — wait for more tokens.

    The NoRepeatGate splits the LLM stream itself, so the TTS-side fix above did
    not cover it: when the course question was a repeat it dropped "… या B." and
    let the orphan "Tech?" through — "ठीक है। Tech?" in 313 of 3,399 calls (12-08).
    """
    start = 0
    while True:
        m = pattern.search(buf, start)
        if not m:
            return None
        if _INITIAL_END.search(buf[:m.start() + 1]):
            start = m.end()            # "B." — the sentence goes on
            continue
        return m.end()


def install() -> bool:
    """Patch pipecat's TTS text aggregator to use the wrapped matcher. Safe to
    call more than once; False (and the original behaviour) on any failure."""
    try:
        from pipecat.utils.text import simple_text_aggregator as sta
        if getattr(sta.match_endofsentence, "_vac_skip_initials", False):
            return True
        sta.match_endofsentence = skip_initials(sta.match_endofsentence)
        return True
    except Exception:
        logger.exception("sentence-split: could not install the initials fix")
        return False
