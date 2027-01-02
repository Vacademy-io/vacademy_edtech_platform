"""Read aloud for course content — see services/read_aloud.py.

The institute and the learner come from the verified token (pinned by the
`clientId` header); the voice comes from the institute's saved setting.
No handler holds a database connection across a synthesis call.
"""
from __future__ import annotations

import logging
from typing import Any, Dict, List, Optional

from fastapi import APIRouter, Depends, HTTPException, Request
from pydantic import BaseModel, Field
from sqlalchemy import text as sql

from ..core.security import PinnedPrincipal, get_pinned_principal
from ..db import db_session
from ..models.ai_token_usage import RequestType
from ..services import read_aloud as svc
from ..services.ai_billing import UC, charge_tool, metering_from_request, preflight_tool_credits
from ..services.institute_setting_reader import load_institute_setting_data
from ..services.provider_rates import tts_cost_usd
from ..services.tutor.roles import is_staff, normalize_roles

logger = logging.getLogger(__name__)

router = APIRouter(prefix="/read-aloud/v1", tags=["read-aloud"])

SAMPLE_TEXT = "This is how your lessons will sound. Students can listen to a whole page, or only to the part they select."


class SpeakIn(BaseModel):
    segments: List[str] = Field(..., min_length=1, max_length=svc.MAX_SEGMENTS)
    slide_id: Optional[str] = Field(None, max_length=64)


class SampleIn(BaseModel):
    voice: str = Field(..., pattern=r"^(NATURAL|PREMIUM)$")
    gender: str = Field("FEMALE", pattern=r"^(FEMALE|MALE)$")


def _affordable(institute_id: str, tool_key: str, chars: int) -> bool:
    """False only when the balance is known to be too low. On its own session:
    a failed price lookup must not stop a lesson."""
    try:
        with db_session() as db:
            est = preflight_tool_credits(db, tool_key=tool_key, tool_params={"transcript_chars": chars},
                                         institute_id=institute_id, use_case=UC.READ_ALOUD)
            return est.get("sufficient") is not False
    except Exception as exc:  # noqa: BLE001
        from ..services.metering.limit_gate import is_limit_exceeded

        if is_limit_exceeded(exc):
            return False
        logger.warning("read aloud: price check failed", exc_info=True)
        return True


def _new_chars_today(db, institute_id: str, user_id: str) -> int:
    row = db.execute(sql(
        "SELECT COALESCE(SUM(character_count), 0) FROM ai_token_usage "
        "WHERE user_id = :u AND institute_id = :i AND request_type = 'tts_premium' "
        "AND created_at >= now() - interval '24 hours'"), {"u": user_id, "i": institute_id}).first()
    return int(row[0] or 0) if row else 0


@router.post("/speak", summary="Audio for the next few sentences of a lesson")
async def speak(body: SpeakIn, request: Request,
                user: PinnedPrincipal = Depends(get_pinned_principal)) -> Dict[str, Any]:
    with db_session() as db:
        choice = svc.choice_from_setting(load_institute_setting_data(db, user.institute_id, svc.SETTING_KEY))
        if choice is None:
            raise HTTPException(status_code=403, detail="Read aloud is turned off")
        if choice.tier == svc.FREE:
            raise HTTPException(status_code=409, detail="This institute uses the device's own voice")
        used_today = _new_chars_today(db, user.institute_id, user.user_id)
    segments = svc.clean_segments(body.segments)
    total = sum(len(s) for s in segments)
    if total > svc.MAX_BATCH_CHARS:
        raise HTTPException(status_code=413, detail="Too much text in one request")
    if not total:
        raise HTTPException(status_code=400, detail="Nothing to read aloud")

    tool_key = svc.TOOL_KEYS[choice.tier]
    # Stored audio keeps playing when credits or the daily limit run out; only
    # new audio stops, and the app reads those sentences with the device's voice.
    allow_new = used_today < svc.DAILY_NEW_CHARS and _affordable(user.institute_id, tool_key, total)
    clips = await svc.speak_all(segments, choice, allow_new)

    chars = sum(c.chars for c in clips)
    if chars:
        with db_session() as db:
            try:
                charge_tool(
                    db, tool_key=tool_key, tool_params={"transcript_chars": chars},
                    request_type=RequestType.TTS_PREMIUM, model=next(c.provider for c in clips if c.chars),
                    institute_id=user.institute_id, user_id=user.user_id, character_count=chars,
                    provider_cost_usd=sum(tts_cost_usd(c.provider, c.chars) for c in clips),
                    idempotency_key=svc.batch_key(clips, user.institute_id), use_case=UC.READ_ALOUD,
                    metering=metering_from_request(request, user.institute_id, user=user),
                    usage_context={"slide_id": body.slide_id, "feature": "read_aloud"},
                    description_label="Read aloud",
                )
            except Exception:  # noqa: BLE001 — the audio is made; a failed charge must not lose it
                logger.warning("read aloud: billing failed", exc_info=True)
    return {"urls": [c.url for c in clips]}


@router.post("/sample", summary="Hear a voice before choosing it (staff)")
async def sample(body: SampleIn, user: PinnedPrincipal = Depends(get_pinned_principal)) -> Dict[str, Any]:
    if not is_staff(sorted(normalize_roles(user.roles)), is_root=bool(user.is_root_user)):
        raise HTTPException(status_code=403, detail="Only staff can do this")
    # One fixed line per voice, so it is made once for the whole platform and not charged.
    clip = await svc.speak(SAMPLE_TEXT, svc.Choice(body.voice, body.gender.lower()))
    if not clip.url:
        raise HTTPException(status_code=503, detail="This voice is not available right now")
    return {"url": clip.url}


__all__ = ["router"]
