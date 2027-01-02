"""What a group AI class costs, and the record of what it used.

One price, charged to the institute: a flat rate per minute the teacher is
teaching (owner decision 2026-12-25: 600 credits per class hour = 10 a
minute), whatever the number of learners. The voice, the model calls and the
face inside the class are part of that price: they are recorded as usage
(what the vendors charged us) but never charged a second time.

Every function here opens its own short database session and never raises:
a billing hiccup must not disturb a class in progress. A minute that could
not be charged is reported as such (`charge_minute` returns False), so the
class keeps it as owed and tries again: it is never counted as charged.
"""
from __future__ import annotations

import logging
from typing import Any, Dict, Optional

from sqlalchemy import text

from ....db import db_session
from ....models.ai_token_usage import ApiProvider, RequestType
from ...ai_billing import (
    UC, charge_tool, metering_kwargs, metering_system, preflight_tool_credits, provider_for_model, supported_kwargs,
)
from ...token_usage_service import TokenUsageService

logger = logging.getLogger(__name__)

CLASS_MINUTE_TOOL = "tutor_class_minute"
# A class is checked against this many minutes of credits before it starts:
# its expected length, at least the first, at most the longest a class may
# run (runner.MAX_CLASS_MINUTES).
PREFLIGHT_MIN_MINUTES = 10
PREFLIGHT_MAX_MINUTES = 180
_TTS_MODELS = {"sarvam": "sarvam:bulbul-v3", "google": "google:chirp3-hd", "edge": "edge:neural",
               "smallest": "smallest:lightning-v3.1", "plivo": "plivo:koyal-v1"}


def _meter() -> Any:
    return metering_system(surface="SCHEDULED")


def credits_per_minute(db: Any) -> Optional[float]:
    """The current rate (the ai_tool_pricing row, else the built-in default)."""
    try:
        from ...tool_cost_estimator import ToolCostEstimator
        est = ToolCostEstimator(db).estimate_with_balance(CLASS_MINUTE_TOOL, {"audio_minutes": 1}, None)
        return float(est.get("estimated_credits"))
    except Exception:  # noqa: BLE001
        return None


def preflight(db: Any, institute_id: str, minutes: int) -> Dict[str, Any]:
    """Can the institute afford a class of about `minutes`? Returns
    {"ok": bool, "minutes", "credits", "balance"}; an unknown balance never
    blocks."""
    minutes = max(PREFLIGHT_MIN_MINUTES, min(PREFLIGHT_MAX_MINUTES, int(minutes or 0)))
    out: Dict[str, Any] = {"ok": True, "minutes": minutes, "credits": None, "balance": None}
    try:
        est = preflight_tool_credits(db, tool_key=CLASS_MINUTE_TOOL, tool_params={"audio_minutes": minutes},
                                     institute_id=institute_id, metering=_meter(), use_case=UC.TUTOR_CLASS,
                                     enforce_limits=False)
    except Exception:  # noqa: BLE001
        logger.warning("class credit check failed for institute %s; allowing", institute_id, exc_info=True)
        return out
    out["credits"], out["balance"] = est.get("estimated_credits"), est.get("current_balance")
    out["ok"] = est.get("sufficient") is not False
    return out


def minute_key(class_id: str, minute_no: int) -> str:
    """What makes a charge for one minute of one class the same charge
    however often it is tried."""
    return f"tutor_class:{class_id}:{minute_no}"


def _on_the_books(db: Any, key: str) -> bool:
    """Is this charge in the credit ledger (or, for an institute on a plan
    that covers it, among the usage events that stand in for a ledger row)?"""
    if db.execute(text("SELECT 1 FROM credit_transactions WHERE external_reference_id = :k LIMIT 1"),
                  {"k": key}).first() is not None:
        return True
    from ...metering import plan_wiring
    return bool(plan_wiring.plan_event_for_key(db, key))


def minute_charged(*, class_id: str, minute_no: int) -> Optional[bool]:
    """Is this minute on the books? None when the database could not say."""
    try:
        with db_session() as db:
            return _on_the_books(db, minute_key(class_id, minute_no))
    except Exception:  # noqa: BLE001
        logger.warning("class %s: could not look minute %s up", class_id, minute_no, exc_info=True)
        return None


def charge_minute(*, class_id: str, institute_id: str, minute_no: int, face: bool = False) -> bool:
    """Charge teaching minute `minute_no` (1-based). True when the minute is
    on the books: charged now, or charged before (the same class and minute
    is only ever charged once, however often this is called). False when it
    could not be charged: the caller keeps it as owed and tries again.

    The shared charging code records the usage first and does not raise when
    the deduction after it fails, so the ledger is looked at afterwards: only
    what is found there counts. `face`: the avatar was on, so the row also
    carries what its vendor charged us for the minute."""
    key = minute_key(class_id, minute_no)
    if not institute_id:
        logger.error("class %s: no institute to charge minute %s to", class_id, minute_no)
        return True                        # nobody to charge: trying again would change nothing
    if minute_charged(class_id=class_id, minute_no=minute_no):
        return True                        # nothing is written twice for a minute already charged
    vendor_cost = None
    if face:
        try:
            from ...spatius_service import SPATIUS_USD_PER_MINUTE
            vendor_cost = SPATIUS_USD_PER_MINUTE
        except Exception:  # noqa: BLE001
            vendor_cost = None
    try:
        with db_session() as db:
            charge_tool(
                db, tool_key=CLASS_MINUTE_TOOL, tool_params={"audio_minutes": 1}, request_type=RequestType.CONVERSATION,
                model="tutor-class", institute_id=institute_id, user_id=None, request_id=class_id,
                idempotency_key=key, seconds=60, provider_cost_usd=vendor_cost,
                use_case=UC.TUTOR_CLASS, metering=_meter(),
                usage_context={"tutor_class_id": class_id, "minute_no": minute_no, "feature": "class_minute", "face": face},
                description_label="AI class",
            )
    except Exception:  # noqa: BLE001
        logger.warning("class %s: charging minute %s failed; it stays owed", class_id, minute_no, exc_info=True)
        return False
    if minute_charged(class_id=class_id, minute_no=minute_no):
        return True
    logger.error("class %s: minute %s is not in the ledger after charging; it stays owed", class_id, minute_no)
    return False


def record_voice(*, kind: str, class_id: str, institute_id: str, language: str, characters: int = 0,
                 provider: str = "sarvam", voice: Optional[str] = None, seconds: Optional[float] = None,
                 cached: bool = False, user_id: Optional[str] = None) -> None:
    """Text-to-speech (kind="tts") or speech-to-text (kind="stt") used by a
    class: recorded with what the vendor charged us, never charged."""
    from ...provider_rates import stt_cost_usd, tts_cost_usd
    try:
        cost = 0.0 if cached else (tts_cost_usd(provider, characters) if kind == "tts" else stt_cost_usd(provider, seconds or 0.0))
        meter = metering_kwargs(UC.TUTOR_CLASS, _meter(),
                                {"tutor_class_id": class_id, "feature": f"class_{kind}", "cached": cached},
                                free_reason="BUNDLED")
        with db_session() as db:
            tus = TokenUsageService(db)
            tus.record_usage(
                api_provider=ApiProvider.GOOGLE_TTS, prompt_tokens=0, completion_tokens=0, total_tokens=0,
                request_type=RequestType.TTS_PREMIUM if kind == "tts" else RequestType.TRANSCRIPTION,
                institute_id=institute_id, user_id=user_id,
                model=_TTS_MODELS.get(provider, provider) if kind == "tts" else "sarvam:saaras-v3",
                request_id=class_id, tts_provider=provider if kind == "tts" else "sarvam",
                character_count=max(int(characters or 0), 0), total_price=cost,
                metadata={"surface": "tutor_class", "language": language, "detail": f"class:{voice}" if voice else "class",
                          "cached": cached, **({"seconds": round(float(seconds), 1)} if seconds else {})},
                **supported_kwargs(tus.record_usage, meter),
            )
            db.commit()
    except Exception:  # noqa: BLE001
        logger.warning("class %s: voice usage not recorded", class_id, exc_info=True)


def record_model(*, class_id: str, institute_id: str, model: str, prompt_tokens: int, completion_tokens: int,
                 kind: str) -> None:
    """A model call made for the whole room (marking a batch of open answers,
    answering the top doubts): recorded, never charged."""
    try:
        meter = metering_kwargs(UC.TUTOR_CLASS, _meter(), {"tutor_class_id": class_id, "feature": f"class_{kind}"},
                                free_reason="BUNDLED")
        with db_session() as db:
            tus = TokenUsageService(db)
            tus.record_usage(
                api_provider=provider_for_model(model), prompt_tokens=int(prompt_tokens or 0),
                completion_tokens=int(completion_tokens or 0),
                total_tokens=int(prompt_tokens or 0) + int(completion_tokens or 0),
                request_type=RequestType.CONVERSATION, institute_id=institute_id, user_id=None, model=model,
                request_id=class_id, metadata={"surface": "tutor_class", "kind": kind},
                **supported_kwargs(tus.record_usage, meter),
            )
            db.commit()
    except Exception:  # noqa: BLE001
        logger.warning("class %s: model usage not recorded", class_id, exc_info=True)


__all__ = ["CLASS_MINUTE_TOOL", "charge_minute", "credits_per_minute", "minute_charged", "minute_key", "preflight",
           "record_model", "record_voice"]
