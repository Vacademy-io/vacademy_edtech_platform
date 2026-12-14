"""What an HTTPException may tell the caller.

About 120 routes answer ``HTTPException(status, detail=str(e))`` (or
``f"...: {e}"``), so whatever the exception said (SQL, file paths, provider
responses, tracebacks) reached the browser. This handler, installed for every
HTTPException, keeps the answers people need and drops the internals:

  * 4xx with a string detail: unchanged, unless it looks internal (SQL, driver
    or module names, server file paths, tracebacks), then a plain sentence;
  * 5xx with a string detail: always the plain sentence plus a short reference;
    the original goes to the log under the same reference;
  * any non-string detail (structured answers such as {"error": ...}): unchanged.

ERROR_DETAIL_SANITIZE=false switches this off (the previous answers).
"""
from __future__ import annotations

import logging
import os
import re
import uuid

from fastapi import Request
from fastapi.exception_handlers import http_exception_handler
from starlette.exceptions import HTTPException as StarletteHTTPException

logger = logging.getLogger(__name__)

GENERIC = "Something went wrong. Please try again."

_INTERNAL = re.compile(
    r"Traceback \(most recent call last\)|File \"[^\"]+\", line \d+"
    r"|\b(sqlalchemy|psycopg2?|asyncpg|pydantic_core|botocore|boto3|httpx|urllib3|requests)\.\w"
    r"|\b(SELECT|INSERT INTO|UPDATE|DELETE FROM)\b.+\b(FROM|SET|VALUES|WHERE)\b"
    r"|\(Background on this error at|\[SQL:|\bduplicate key value\b|\bviolates [a-z -]*constraint"
    r"|(^|[\s:'\"(=])/(app|tmp|home|root|usr|var|opt|etc|srv|data|mnt|workspace)/\S"
    r"|No such file or directory|\[Errno \d+\]|\bapp\.(services|routers|core|models)\.",
    re.IGNORECASE,
)


def _enabled() -> bool:
    raw = (os.getenv("ERROR_DETAIL_SANITIZE") or "").strip().lower()
    return raw not in ("0", "false", "no", "off")


def client_detail(status_code: int, detail):
    """(detail to send, reference or None). Pure, for tests."""
    if not isinstance(detail, str):
        return detail, None
    if status_code >= 500:
        return None, uuid.uuid4().hex[:8]
    if _INTERNAL.search(detail):
        return GENERIC, None
    return detail, None


async def sanitized_http_exception_handler(request: Request, exc: StarletteHTTPException):
    if not _enabled():
        return await http_exception_handler(request, exc)
    detail, ref = client_detail(exc.status_code, exc.detail)
    if ref is not None:
        logger.warning("HTTP %s on %s ref=%s: %s", exc.status_code, request.url.path, ref,
                       str(exc.detail)[:2000])
        detail = f"{GENERIC} (ref {ref})"
    elif detail is not exc.detail:
        logger.info("HTTP %s on %s: internal detail withheld: %s", exc.status_code, request.url.path,
                    str(exc.detail)[:2000])
    if detail is exc.detail:
        return await http_exception_handler(request, exc)
    clean = StarletteHTTPException(status_code=exc.status_code, detail=detail, headers=exc.headers)
    return await http_exception_handler(request, clean)
