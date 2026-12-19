"""The service-to-service token check, in one place.

INTERNAL_SERVICE_TOKEN is the value this service sends and accepts. While the value is being
changed, INTERNAL_SERVICE_TOKEN_ACCEPT (comma-separated) lists further values that are accepted
too, so senders and receivers can move one at a time. Unset, only the main value counts.
"""
from __future__ import annotations

import hmac
from typing import Any, Optional


def matches(token: Optional[str], settings: Any) -> bool:
    """Constant-time; compares against every accepted value. False when none is configured."""
    main = settings.internal_service_token
    if not main or not token:
        return False
    given = str(token).encode("utf-8")
    ok = False
    for value in (main, *accepted_extras(settings)):
        ok |= hmac.compare_digest(given, str(value).encode("utf-8"))
    return ok


def accepted_extras(settings: Any) -> list[str]:
    raw = getattr(settings, "internal_service_token_accept", None)
    if not isinstance(raw, str):
        return []
    return [v.strip() for v in raw.split(",") if v.strip()]
