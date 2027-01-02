"""What a learner typed (or said, as text), as the class keeps it: one line,
with nothing in it that cannot be seen. Pure: no I/O.

A text is looked at by a model before the room sees or hears it, so the
model and the room must be given the same thing. Some signs have no shape of
their own and break that: direction marks can make a line show backwards on
a screen while a model reads it forwards, and the invisible "tag" letters
are read by a model as words no person can see. They are taken out before
the text is kept. The two joiners that Indian scripts and emoji need
(U+200C, U+200D) stay.
"""
from __future__ import annotations

import re
from typing import Any

_UNSEEN = re.compile(
    "[\u0000-\u0008\u000b\u000c\u000e-\u001f\u007f-\u009f"     # control codes (tab and new line become a space below)
    "\u00ad\u180e\u200b\u2060-\u2064\ufeff"                    # soft hyphen, zero-width spaces and joins
    "\u061c\u200e\u200f\u202a-\u202e\u2066-\u206f"             # direction marks
    "\ufff9-\ufffb\U000e0000-\U000e007f"                      # annotation marks, the invisible tag letters
    "\ud800-\udfff]")                                         # half of an emoji: it can be neither sent nor stored


def one_line(text_: Any) -> str:
    """The text on one line, single spaces, without unseen signs. "" for
    anything that is not text."""
    if not isinstance(text_, str):
        return ""
    return " ".join(_UNSEEN.sub("", text_).split())


__all__ = ["one_line"]
