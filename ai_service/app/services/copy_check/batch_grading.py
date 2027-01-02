"""Mark a copy's objective questions several per model call.

Why this exists
---------------
Every question is marked by its own call, and every call re-sends the system
prompt, the rules and the transcript. On a 2-page copy of 50 MCQs that was 50
calls of ~4.7k prompt tokens (236k) to mark fifty one-line answers - Rs 0.89 a
page against Rs 0.17-0.19 for a long-answer copy (measured 2026-11-29).

A keyed MCQ, true/false or one-mark answer needs no reasoning of its own, so
up to BATCH_SIZE of them go into one call: the transcript and rules once, a
block per question, a verdict per question in the usual single-question shape.
On the 50-copy regression set (batches of 10) the marks agreed with the
one-call-per-question run as closely as two such runs agree with each other
(95.6% identical against 96.1%), the score landed on the same row as often
(97.7%), and the grading step cost 38% less; the 50-MCQ copy fell to 38k
prompt tokens with the same mark on every question.

Safety
------
Pre-grading only. `pregrade` returns raw verdicts the orchestrator's loop uses
in place of its FIRST grading call for that question; everything after that
call (validation, the copy-structure check and its second ask, the option
letter rules, the whole-copy re-read of an "unattempted") runs unchanged. A
question the batch left out, answered unusably or was unsure of (confidence
under the escalation threshold) is simply not returned, and the loop marks it
with its own call as before. A failed batch call returns nothing. Off unless
the platform setting `copy_check.batch_objective` is on.
"""
from __future__ import annotations

import logging
import os
import re
from typing import Any, Callable, Optional

from . import cbe_render, locate
from .grader import ESCALATION_CONF_THRESHOLD, _parse_json_or_retry_payload
from .prompt_builder import BATCH_SYSTEM_NOTE, build_batch_grading_prompt
from .validator import coerce_confidence

logger = logging.getLogger(__name__)

SETTING_KEY = "copy_check.batch_objective"
# 25 per call saved more (48%) but agreed slightly less often than two
# single-call runs do (95.0% against 96.1%); 10 stayed inside that.
BATCH_SIZE = max(2, int(os.getenv("COPY_CHECK_BATCH_SIZE", "10")))
CHOICE_TYPES = frozenset({"MCQ", "MCQS", "MCQM", "TRUE_FALSE"})
# Output room per question (a verdict is ~300-400 tokens), capped.
_TOKENS_PER_VERDICT = 700
_MAX_OUTPUT_TOKENS = 16_000


def enabled() -> bool:
    """The platform switch; off when it cannot be read."""
    try:
        from ..platform_settings_service import get_platform_setting
        return get_platform_setting(SETTING_KEY, default=False) is True
    except Exception:  # noqa: BLE001
        logger.debug("batch grading switch unreadable; off", exc_info=True)
        return False


def batchable(question: dict[str, Any]) -> bool:
    """One right answer and nothing to explain: a keyed choice question, or a
    keyed answer worth at most one mark. A keyed numerical worth more carries
    method marks and keeps its own call."""
    if not question.get("correct_answer") or cbe_render.is_cbe(question):
        return False
    if str(question.get("question_type") or "").upper() in CHOICE_TYPES:
        return True
    try:
        return 0 < float(question.get("max_marks") or 0) <= 1
    except (TypeError, ValueError):
        return False


def _usable(raw: Any) -> bool:
    if not isinstance(raw, dict) or raw.get("marks_awarded") is None:
        return False
    return coerce_confidence(raw.get("confidence")) >= ESCALATION_CONF_THRESHOLD


async def grade_batch(
    grader: Any,
    questions: list[dict[str, Any]],
    rubrics: dict[str, dict[str, Any]],
    layout_map: dict[str, Any],
    model: str,
    page_ids: Optional[list[str]] = None,
    other_labels: Optional[list[str]] = None,
) -> dict[str, dict[str, Any]]:
    """{question_id: raw verdict} for the questions the model answered usably.
    Never raises: a failed call or an unreadable reply is {}."""
    if grader.tokens_used >= grader.token_budget:
        return {}
    try:
        prompt = build_batch_grading_prompt(questions, rubrics, layout_map, page_ids, other_labels)
        response = await grader.llm.chat_completion(
            messages=[
                {"role": "system", "content": grader._system_for(questions[0], typed=False) + BATCH_SYSTEM_NOTE},
                {"role": "user", "content": prompt},
            ],
            temperature=0.1,
            max_tokens=min(_MAX_OUTPUT_TOKENS, 1500 + _TOKENS_PER_VERDICT * len(questions)),
            institute_id=grader.institute_id,
            user_id=grader.user_id,
            model=model,
        )
    except Exception as e:  # noqa: BLE001
        logger.warning("Batch grading call failed (%s); marking these %d questions one by one", e, len(questions))
        return {}
    grader.add_usage(response.get("usage"), stage="grade_batch")
    try:
        payload = _parse_json_or_retry_payload(response.get("content") or "")
    except Exception:  # noqa: BLE001
        logger.warning("Batch grading reply was not JSON; marking these %d questions one by one", len(questions))
        return {}
    items = payload.get("results") if isinstance(payload, dict) else payload
    if not isinstance(items, list):
        return {}
    out: dict[str, dict[str, Any]] = {}
    for position, item in enumerate(items):
        if not isinstance(item, dict):
            continue
        m = re.search(r"\d+", str(item.get("question") or ""))
        index = int(m.group()) - 1 if m else position
        if not 0 <= index < len(questions):
            continue
        qid = str(questions[index]["question_id"])
        if qid in out or not _usable(item):
            continue
        out[qid] = {k: v for k, v in item.items() if k != "question"}
    return out


async def pregrade(
    grader: Any,
    questions: list[dict[str, Any]],
    labels: list[str],
    rubric_resolver: Any,
    layout_map: dict[str, Any],
    preferred_model: Optional[str],
    located: dict[str, list[str]],
    question_order: list[str],
    all_page_ids: list[str],
    structure_answers: dict[str, list[str]],
    check: Optional[Callable[[], None]] = None,
) -> dict[str, dict[str, Any]]:
    """Raw verdicts for the copy's objective questions, marked BATCH_SIZE per
    call in paper order. `check` raises when the job was cancelled."""
    model = preferred_model or grader.default_model
    order = {qid: i for i, qid in enumerate(question_order)}
    label_of = {str(q["question_id"]): label for q, label in zip(questions, labels)}
    # (system prompt, pages) decide what one call can carry: questions sharing
    # a persona are grouped, and a group is shown the pages of all its members.
    groups: dict[str, list[tuple[dict[str, Any], dict[str, Any], Optional[list[str]]]]] = {}
    for q in sorted((q for q in questions if batchable(q)),
                    key=lambda q: order.get(str(q["question_id"]), len(order))):
        qid = str(q["question_id"])
        try:
            rubric = await rubric_resolver.resolve(q, preferred_model)
        except Exception:  # noqa: BLE001 - the loop resolves (and reports) it again
            continue
        page_ids = locate.pages_for_question(qid, located, question_order, all_page_ids)
        expected_rows = structure_answers.get(qid) or []
        if expected_rows and page_ids is not None and not all(
                any(str(r).startswith(f"{pid}_") for pid in page_ids) for r in expected_rows):
            page_ids = None  # the locator's pages must not hide the rows the grader is pointed at
        q["answer_rows_hint"] = expected_rows
        q.pop("answer_rows_missed", None)
        groups.setdefault(grader._system_for(q, typed=False), []).append((q, rubric, page_ids))

    out: dict[str, dict[str, Any]] = {}
    for members in groups.values():
        for start in range(0, len(members), BATCH_SIZE):
            chunk = members[start:start + BATCH_SIZE]
            if len(chunk) < 2:
                continue  # nothing to share a call with
            if check is not None:
                check()
            batch_questions = [q for q, _r, _p in chunk]
            inside = {str(q["question_id"]) for q in batch_questions}
            pages: Optional[list[str]] = None
            if all(p is not None for _q, _r, p in chunk):
                wanted = {pid for _q, _r, p in chunk for pid in (p or [])}
                pages = [pid for pid in all_page_ids if pid in wanted]
            graded = await grade_batch(
                grader, batch_questions,
                {str(q["question_id"]): rubric for q, rubric, _p in chunk},
                layout_map, model, pages,
                [label for qid, label in label_of.items() if qid not in inside],
            )
            out.update(graded)
    if out or groups:
        logger.info("Batch grading: %d of %d objective questions marked in batches of up to %d",
                    len(out), sum(len(m) for m in groups.values()), BATCH_SIZE)
    return out
