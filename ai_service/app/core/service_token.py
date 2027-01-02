"""The service-to-service token check, in one place.

INTERNAL_SERVICE_TOKEN is the value this service sends and accepts. While the value is being
changed, INTERNAL_SERVICE_TOKEN_ACCEPT (comma-separated) lists further values that are accepted
too, so senders and receivers can move one at a time. Unset, only the main value counts.
"""
from __future__ import annotations

import hmac
import logging
import time
from typing import Any, Optional

logger = logging.getLogger(__name__)

_NOTE_EVERY_S = 60.0
_last_note: dict[str, float] = {}


def matches(token: Optional[str], settings: Any, where: str = "unnamed") -> bool:
    """Constant-time; compares against every accepted value. False when none is configured.

    When a listed (not the main) value matched, writes SERVICE_TOKEN_LISTED_VALUE_USED at most once
    a minute per place and slot, so it is known when a listed value can be dropped. Never logs the value.
    """
    main = settings.internal_service_token
    if not main or not token:
        return False
    given = str(token).encode("utf-8")
    slot = -1
    for i, value in enumerate((main, *accepted_extras(settings))):
        hit = hmac.compare_digest(given, str(value).encode("utf-8"))
        if hit and slot < 0:
            slot = i
    if slot > 0:
        note_listed_value(where, slot)
    return slot >= 0


def note_listed_value(where: str, slot: int) -> None:
    key = f"{where}#{slot}"
    now = time.monotonic()
    last = _last_note.get(key)
    if last is None or now - last >= _NOTE_EVERY_S:
        _last_note[key] = now
        logger.warning("SERVICE_TOKEN_LISTED_VALUE_USED where=%s slot=%s", where, slot)


def accepted_extras(settings: Any) -> list[str]:
    raw = getattr(settings, "internal_service_token_accept", None)
    if not isinstance(raw, str):
        return []
    return [v.strip() for v in raw.split(",") if v.strip()]
