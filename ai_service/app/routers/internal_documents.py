"""
Reading a paper handed in during onboarding: POST /ai-service/internal/documents/v1/read.

Service-to-service only (X-Internal-Service-Token), called by admin_core after
the upload is stored. The caller sends media file ids; the files are fetched
here from private storage. Charges the institute's credits by tokens used.

Always answers 200 with either the reading or {"error": CODE}:
  NO_CREDITS   the institute cannot pay for it (or hit its usage limit)
  UNREADABLE   the file could not be opened
  UNAVAILABLE  storage or every model failed
"""
from __future__ import annotations

import asyncio
import logging
from typing import Any, Dict, List, Optional

import httpx
from fastapi import APIRouter, Depends
from pydantic import BaseModel, Field

from ..dependencies import require_internal_service_token
from ..services import document_reader

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/internal/documents/v1", tags=["Internal documents"],
                   dependencies=[Depends(require_internal_service_token)])


class Detail(BaseModel):
    key: str = Field(..., max_length=64)
    label: str = Field(..., max_length=200)
    is_date: bool = False


class ReadRequest(BaseModel):
    institute_id: str
    user_id: Optional[str] = None
    subject_user_id: Optional[str] = None
    document_id: Optional[str] = None
    document_name: str = Field(..., max_length=200)
    document_hint: Optional[str] = Field(None, max_length=2000)
    file_ids: List[str] = Field(..., min_length=1, max_length=10)
    details: List[Detail] = Field(..., min_length=1, max_length=15)


@router.post("/read", summary="Read chosen details from an uploaded paper (service-to-service)")
async def read_document(body: ReadRequest) -> Dict[str, Any]:
    models = await asyncio.to_thread(_models)
    if not await asyncio.to_thread(_can_pay, body, models[0]):
        return {"error": "NO_CREDITS"}
    try:
        files = [await _fetch(file_id) for file_id in body.file_ids]
        pages = await asyncio.to_thread(document_reader.to_pages, files)
    except document_reader.DocumentUnreadable:
        return {"error": "UNREADABLE"}
    except Exception as exc:  # noqa: BLE001
        logger.warning("document_read %s: files not available (%s)", body.document_id, type(exc).__name__)
        return {"error": "UNAVAILABLE"}

    details = [d.model_dump() for d in body.details]
    messages = document_reader.build_messages(body.document_name, body.document_hint, details, pages)
    try:
        answer, model, usage = await document_reader.ask(messages, details, models)
    except Exception as exc:  # noqa: BLE001
        logger.warning("document_read %s: no model answered (%s)", body.document_id, type(exc).__name__)
        return {"error": "UNAVAILABLE"}
    await asyncio.to_thread(_charge, body, model, usage)
    return answer or {"error": "UNAVAILABLE"}


def _models() -> List[str]:
    from ..constants.model_defaults import NON_GLM_FALLBACK
    from ..services.model_selection import resolve_model_sync

    primary, fallbacks = resolve_model_sync(document_reader.USE_CASE, hard_fallback=NON_GLM_FALLBACK)
    return [primary, *fallbacks]


async def _fetch(file_id: str) -> bytes:
    from ..services.media_file_client import get_file_url

    url = await get_file_url(file_id, 1)
    data = bytearray()
    async with httpx.AsyncClient(timeout=30.0, follow_redirects=True) as client:
        async with client.stream("GET", url) as resp:
            resp.raise_for_status()
            async for chunk in resp.aiter_bytes():
                data.extend(chunk)
                if len(data) > document_reader.MAX_BYTES:
                    raise document_reader.DocumentUnreadable("too large")
    return bytes(data)


def _meter(body: ReadRequest) -> Dict[str, Any]:
    from ..services.ai_billing import metering_system

    ctx = metering_system(subject_user_id=body.subject_user_id, surface="INTERNAL")
    return dict(ctx.as_fields()) if ctx is not None and hasattr(ctx, "as_fields") else {}


def _can_pay(body: ReadRequest, model: str) -> bool:
    from ..db import db_session
    from ..models.ai_token_usage import RequestType
    from ..schemas.credits import CreditCheckRequest
    from ..services.ai_billing import UC
    from ..services.credit_service import CreditService

    try:
        with db_session() as db:
            return CreditService(db).check_credits(CreditCheckRequest(
                institute_id=body.institute_id, request_type=RequestType.CONTENT.value, model=model,
                estimated_tokens=3000, user_id=body.user_id, use_case=UC.DOCUMENT_READ,
            )).has_sufficient_credits
    except Exception as exc:  # noqa: BLE001 - includes a usage limit that blocks this feature
        logger.warning("document_read %s: not allowed (%s)", body.document_id, type(exc).__name__)
        return False


def _charge(body: ReadRequest, model: str, usage: Dict[str, int]) -> None:
    from ..models.ai_token_usage import RequestType
    from ..services.ai_billing import UC, record_llm_billing

    record_llm_billing(
        request_type=RequestType.CONTENT, model=model,
        prompt_tokens=usage["prompt_tokens"], completion_tokens=usage["completion_tokens"],
        total_tokens=usage["total_tokens"] or usage["prompt_tokens"] + usage["completion_tokens"],
        institute_id=body.institute_id, user_id=body.user_id,
        request_id=None, metadata={"document_id": body.document_id, "source": "onboarding_document"},
        use_case=UC.DOCUMENT_READ, metering=_meter(body), usage_context={"document_id": body.document_id},
    )
