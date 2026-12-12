"""
Super Admin — the institute agent (/super-admin/v1/institute-agent).

Vacademy staff pick an institute and ask what the platform can do for it. The agent reads the source
code on main, the capability map generated from it, and that institute's own data (read-only), and
answers with one of: answered, setting_change, partly_possible, gap, needs_institute_data. Every
question is logged with its outcome so the team can mark answers right or wrong and pick up gaps.

Platform staff only (SUPER_ADMIN_USER_IDS), the same gate as routers/super_admin.py — fails closed.
Asking returns a run id at once; the page polls GET /runs/{id}.
"""
from __future__ import annotations

from typing import Any, Dict, Optional

from fastapi import APIRouter, Depends, HTTPException, Query
from pydantic import BaseModel, Field
from sqlalchemy.orm import Session

from ..core.security import get_current_user
from ..db import db_dependency
from ..schemas.auth import CustomUserDetails
from ..services.institute_agent import code_store, loop, prompts, runs
from .super_admin import _require_super_admin

router = APIRouter(prefix="/super-admin/v1/institute-agent", tags=["Super Admin — Institute agent"])


class AskBody(BaseModel):
    institute_id: str = Field(..., min_length=1, max_length=255)
    question: str = Field(..., min_length=3, max_length=4000)
    route: Optional[str] = Field(None, max_length=500)


class FeedbackBody(BaseModel):
    verdict: Optional[str] = Field(None, pattern="^(right|partly|wrong)$")
    note: Optional[str] = Field(None, max_length=4000)


class ProfileBody(BaseModel):
    business: Optional[str] = Field(None, max_length=4000)
    commercial: Optional[str] = Field(None, max_length=4000)
    notes: Optional[str] = Field(None, max_length=4000)


def _actor(user: CustomUserDetails) -> str:
    return str(getattr(user, "user_id", "") or "")


@router.get("/status", summary="Is the agent ready: model, map size, source copy")
def status(user: CustomUserDetails = Depends(get_current_user)) -> Dict[str, Any]:
    _require_super_admin(user)
    return {**code_store.status(), "model": loop.DEFAULT_MODEL, "effort": loop.DEFAULT_EFFORT, "outcomes": list(prompts.OUTCOMES)}


@router.post("/ask", summary="Ask a question about one institute; returns a run id to poll")
def ask(body: AskBody, user: CustomUserDetails = Depends(get_current_user), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    _require_super_admin(user)
    try:
        run_id = runs.start_run(db, body.institute_id.strip(), body.question.strip(), (body.route or "").strip() or None,
                                _actor(user), getattr(user, "full_name", None) or getattr(user, "username", None))
    except ValueError as e:
        raise HTTPException(status_code=404, detail=str(e))
    return {"id": run_id, "status": "queued"}


@router.get("/runs/{run_id}", summary="One run: status, answer, what the agent looked at")
def get_run(run_id: str, user: CustomUserDetails = Depends(get_current_user), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    _require_super_admin(user)
    run = runs.get_run(db, run_id)
    if not run:
        raise HTTPException(status_code=404, detail="run not found")
    return run


@router.get("/runs", summary="The question log, newest first, with counts by outcome and by review")
def list_runs(
    institute_id: Optional[str] = Query(None, max_length=255),
    outcome: Optional[str] = Query(None, max_length=32),
    feedback: Optional[str] = Query(None, pattern="^(right|partly|wrong|unmarked)$"),
    limit: int = Query(50, ge=1, le=200),
    offset: int = Query(0, ge=0),
    user: CustomUserDetails = Depends(get_current_user),
    db: Session = Depends(db_dependency),
) -> Dict[str, Any]:
    _require_super_admin(user)
    return runs.list_runs(db, institute_id, outcome, feedback, limit, offset)


@router.post("/runs/{run_id}/feedback", summary="Mark an answer right, partly right or wrong")
def feedback(run_id: str, body: FeedbackBody, user: CustomUserDetails = Depends(get_current_user),
             db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    _require_super_admin(user)
    if not runs.set_feedback(db, run_id, body.verdict, body.note, _actor(user)):
        raise HTTPException(status_code=404, detail="run not found")
    return {"ok": True}


@router.get("/profile/{institute_id}", summary="The team's notes about an institute, given to the agent")
def get_profile(institute_id: str, user: CustomUserDetails = Depends(get_current_user), db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    _require_super_admin(user)
    return runs.get_profile(db, institute_id)


@router.put("/profile/{institute_id}", summary="Save the team's notes about an institute")
def put_profile(institute_id: str, body: ProfileBody, user: CustomUserDetails = Depends(get_current_user),
                db: Session = Depends(db_dependency)) -> Dict[str, Any]:
    _require_super_admin(user)
    runs.save_profile(db, institute_id, body.business, body.commercial, body.notes, _actor(user))
    return runs.get_profile(db, institute_id)
