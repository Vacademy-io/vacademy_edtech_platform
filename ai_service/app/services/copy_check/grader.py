"""LLM grading wrapper.

Wraps ChatLLMClient (OpenRouter primary, Gemini fallback). Adds:
  - JSON-only response_format hint to the system prompt
  - Per-copy token guard (logs warn at 20k, raises at 50k)
  - Strong-model escalation when verdict confidence < ESCALATION_CONF_THRESHOLD

Note: OpenRouter does not currently support transparent prompt caching for
arbitrary models — Anthropic's cache_control markers and Gemini's cached_content
both require provider-specific request shaping. Implementing that lives in a
future PR; for now the rubric block is resent in full on every grading call.
The transcript is NOT resent in full: locate.py narrows each call to the pages
holding that question's answer (see orchestrator step 2b).
"""
from __future__ import annotations

import contextvars
import json
import logging
import re
from typing import Any, Optional

from ..chat_llm_client import ChatLLMClient
from .prompt_builder import build_grading_prompt, comment_style_block, examiner_instructions_block, grading_system_for, marking_rules_block
from . import cbe_render
from .typed_answers import build_typed_grading_prompt, cbe_grading_system, typed_grading_system
from .validator import coerce_confidence

logger = logging.getLogger(__name__)

# z-ai/glm-5.3-flash: $0.075/M in, $0.25/M out — cheaper than the
# gemini-2.5-flash-lite ($0.10/$0.40) it replaces, and it reads handwriting,
# which is what this pipeline actually needs (see vision_transcript.py).
# NOTE: this endpoint REFUSES `reasoning: {enabled: false}` and, given no
# reasoning key at all, spends the entire max_tokens budget thinking and
# returns empty content. chat_llm_client seeds it as "on-low" for that reason —
# do not remove that seed without re-testing a real copy end to end.
#
# Release 2: the model is the 'evaluation' use case (ai_model_defaults,
# super-admin portal) — see evaluation_model(). This literal is only the hard
# fallback when the registry cannot be read. A teacher's explicit
# preferred_model still wins for grading.
DEFAULT_MODEL = "z-ai/glm-5.3-flash"
# A low-confidence question is re-asked of the platform evaluation model at a
# lower temperature rather than escalated to another family: the pipeline must
# not silently spend a different provider's tokens on a copy. Hard fallback;
# the live value is the grader's default_model.
ESCALATION_MODEL = DEFAULT_MODEL
ESCALATION_CONF_THRESHOLD = 0.60
MAX_ESCALATIONS_PER_COPY = 2
# Budget tuned for typical 8-question copies. Each grading call re-sends the
# full OCR transcript + rubric + system prompt (~5-8k tokens), so 8 questions
# burn ~70k tokens just on grading; criteria-generation and escalations add
# more. The floor is 250k; a paper with more questions gets more, because a
# fixed cap is exactly what zeroed questions 38-64 of a 64-question paper on
# 2026-09-20 ("needs manual review" for half the sheet) while the institute was
# still charged per question. Per-call provider limits apply independently.
WARN_TOKENS_PER_COPY = 80_000
FAIL_TOKENS_PER_COPY = 250_000
TOKENS_PER_QUESTION_ALLOWANCE = 7_000


def evaluation_model(db: Any = None) -> str:
    """The 'evaluation' use-case default model (super-admin portal), or
    DEFAULT_MODEL if the registry cannot be read. No failover chain is used
    for copy-check (see ESCALATION_MODEL). Cached 30 s by model_selection."""
    try:
        from ..model_selection import resolve_model_sync, resolve_models
        if db is not None:
            primary, _fallbacks = resolve_models(db, "evaluation", hard_fallback=DEFAULT_MODEL)
        else:
            primary, _fallbacks = resolve_model_sync("evaluation", hard_fallback=DEFAULT_MODEL)
        return primary if isinstance(primary, str) and primary else DEFAULT_MODEL
    except Exception as exc:  # noqa: BLE001
        logger.warning("evaluation model lookup failed (%s); using %s", exc, DEFAULT_MODEL)
        return DEFAULT_MODEL


def token_budget_for(question_count: int) -> int:
    """Per-copy hard cap: the historical floor, or room for every question."""
    return max(FAIL_TOKENS_PER_COPY, int(question_count) * TOKENS_PER_QUESTION_ALLOWANCE)


def _strip_code_fence(text: str) -> str:
    """LLMs sometimes return ```json ... ``` despite response_format hints."""
    text = text.strip()
    if text.startswith("```"):
        text = re.sub(r"^```(json)?\s*\n", "", text, count=1)
        text = re.sub(r"\n?```\s*$", "", text, count=1)
    return text.strip()


def _parse_json_or_retry_payload(content: str) -> dict[str, Any]:
    cleaned = _strip_code_fence(content)
    try:
        return json.loads(cleaned)
    except json.JSONDecodeError:
        # Last-ditch: find the first { and the last } and try to parse that span.
        start = cleaned.find("{")
        end = cleaned.rfind("}")
        if start != -1 and end > start:
            return json.loads(cleaned[start : end + 1])
        raise


def _breakdown_contradicts_total(payload: dict[str, Any]) -> bool:
    """True when the per-criterion trace cannot be reconciled with the mark.

    The model occasionally emits every `criteria_breakdown[].marks` as 0 while
    the same objects' `reason` text says "Full marks — ..." and `marks_awarded`
    is non-zero. validator.validate_and_cap cannot repair that: its rescale is
    `marks_awarded / bsum`, so a zero sum is guarded out and the all-zero
    breakdown passes straight through. The teacher then sees "6/10" above four
    criteria that each read 0 — the audit trail contradicting the mark it is
    supposed to justify. Cheaper to notice and re-ask than to ship.
    """
    breakdown = payload.get("criteria_breakdown") or []
    if not breakdown:
        return False
    try:
        awarded = float(payload.get("marks_awarded") or 0)
        bsum = sum(float(it.get("marks") or 0) for it in breakdown)
    except (TypeError, ValueError):
        return True
    return awarded > 0 and bsum <= 0


_STATED_CUT = re.compile(r"(\d+(?:\.\d+)?)\s+marks?\s+(?:is |are |was |were )?(?:deducted|cut|lost)", re.I)


def reason_mark_conflicts(payload: dict[str, Any], rubric: Optional[dict[str, Any]]) -> list[str]:
    """Criteria whose reason states another cut than their mark shows: "1 mark
    deducted because ..." on 2.5 out of 3. About one long answer in seven came back
    like that, and the teacher reads the reason as the explanation of the mark.
    Reasons with no figure, and criteria not found in the rubric, say nothing."""
    items = payload.get("criteria_breakdown") if isinstance(payload, dict) else None
    maxima: dict[str, float] = {}
    for c in (rubric or {}).get("rubric") or []:
        try:
            maxima.setdefault(str(c.get("criteria_name") or "").strip().lower(), float(c.get("max_marks")))
        except (AttributeError, TypeError, ValueError):
            continue
    out: list[str] = []
    for item in items if isinstance(items, list) else []:
        if not isinstance(item, dict):
            continue
        name = str(item.get("criteria_name") or "").strip()
        ceiling = maxima.get(name.lower())
        stated = [float(v) for v in _STATED_CUT.findall(str(item.get("reason") or ""))]
        try:
            marks = float(item.get("marks"))
        except (TypeError, ValueError):
            continue
        if ceiling is None or not stated:
            continue
        cut = ceiling - marks
        # A quarter mark apart is rounding: shares such as 1.2 are marked in half steps.
        if abs(sum(stated) - cut) > 0.26 and abs(stated[0] - cut) > 0.26:
            out.append(f'"{name}": {marks:g} out of {ceiling:g} is a cut of {cut:g}, '
                       f"but its reason says {sum(stated):g}")
    return out


# A reason's lead: "2 marks deducted because".
_REASON_LEAD = re.compile(
    r"\d+(?:\.\d+)?\s+marks?\s+(?:is |are |was |were )?(?:deducted|cut|lost)\s+(?:because|as|for|since)\b", re.I)
# A reason that starts on a figure, breaks off and starts over: "1 mark... actually ",
# "1 mark... ". Only a figure followed straight by an ellipsis: "1 mark deducted
# because A; 0.5 mark deducted because B" is two cuts, each with its own row.
_ABANDONED_START = re.compile(
    r"^\s*\d+(?:\.\d+)?\s*marks?\s*(?:\.{2,}|\u2026)\s*(?:(?:actually|wait|sorry|i mean)\b[\s,:;-]*)?", re.I)


def tidy_reason_leads(payload: Any, rubric: Optional[dict[str, Any]] = None) -> Any:
    """A reason that broke off and started over - "1 mark... actually 2 marks
    deducted because LIFO closing stock ..." - reached the teacher's review screen
    as written. The broken-off start is dropped when the reason's own lead follows
    it straight away; every other reason is left exactly as written. Returns the
    payload, changed in place. (`rubric` is not needed; kept for the callers.)"""
    items = payload.get("criteria_breakdown") if isinstance(payload, dict) else None
    if not isinstance(items, list):
        return payload
    for item in items:
        if not isinstance(item, dict):
            continue
        reason = str(item.get("reason") or "")
        start = _ABANDONED_START.match(reason)
        if not start:
            continue
        rest = reason[start.end():].lstrip()
        if _REASON_LEAD.match(rest):
            item["reason"] = rest
    return payload


# Which step of the copy-check a grading-side call belongs to. A contextvar,
# not an attribute: questions are graded concurrently, and an escalation on one
# question must not relabel another question's first call.
_GRADE_STAGE: contextvars.ContextVar[str] = contextvars.ContextVar("copy_check_grade_stage", default="grade")


def _usage_int(value: Any) -> int:
    try:
        return max(0, int(value or 0))
    except (TypeError, ValueError):
        return 0


def usage_breakdown(usage: Optional[dict[str, Any]]) -> dict[str, int]:
    """{prompt, cached, completion, reasoning} from an OpenAI-shaped usage
    object. `cached` is the part of `prompt` the gateway served from its
    prompt cache (Isoquant/OpenAI: prompt_tokens_details.cached_tokens)."""
    usage = usage or {}
    prompt = usage.get("prompt_tokens")
    completion = usage.get("completion_tokens")
    if prompt is None and completion is None:
        prompt = usage.get("total_tokens") or usage.get("totalTokenCount") or 0
        completion = 0
    pdet = usage.get("prompt_tokens_details") or {}
    cdet = usage.get("completion_tokens_details") or {}
    cached = (pdet.get("cached_tokens") if isinstance(pdet, dict) else None) or usage.get("cached_tokens") or 0
    reasoning = (cdet.get("reasoning_tokens") if isinstance(cdet, dict) else None) or 0
    return {
        "prompt": _usage_int(prompt),
        "cached": _usage_int(cached),
        "completion": _usage_int(completion),
        "reasoning": _usage_int(reasoning),
    }


class _StageSink:
    """What a pipeline step gets as `token_sink`: the grader's own counters,
    with every call labelled by the step that made it (token ledger)."""

    def __init__(self, grader: "CopyCheckGrader", stage: str):
        self._grader = grader
        self.stage = stage

    def add_usage(self, usage: dict[str, Any]) -> None:
        self._grader.add_usage(usage, stage=self.stage)

    def add_tokens(self, n: int) -> None:
        self._grader.add_tokens(n, stage=self.stage)


class CopyCheckGrader:
    def __init__(
        self,
        llm: ChatLLMClient,
        institute_id: Optional[str] = None,
        user_id: Optional[str] = None,
        token_budget: int = FAIL_TOKENS_PER_COPY,
        exam_context: Optional[dict[str, Any]] = None,
        default_model: Optional[str] = None,
        grading_instructions: bool = False,
    ):
        self.llm = llm
        # Model used when the teacher picked none, and for escalations: the
        # 'evaluation' use case, resolved once per copy by the orchestrator.
        self.default_model = default_model or DEFAULT_MODEL
        # {"level","subject",...} from the grade request: picks the grading
        # persona (T0.25). Absent = the constant "school teacher" prompt.
        self.exam_context = exam_context or {}
        # Whether exam_context.instructions also go into the grading prompt
        # (dashboard runs). Partner API instructions shape the rubric only,
        # as they always have.
        self.grading_instructions = grading_instructions
        self.institute_id = institute_id
        self.user_id = user_id
        self.token_budget = max(int(token_budget or 0), FAIL_TOKENS_PER_COPY)
        self._tokens_used = 0
        # Prompt/completion split, accumulated across all LLM calls for this copy
        # so per-copy credit billing can price input and output tokens correctly.
        self._prompt_tokens = 0
        self._completion_tokens = 0
        self._escalations_used = 0
        # Token ledger: {stage: {calls, prompt, cached, completion, reasoning}}.
        # Diagnostics only - billing still reads prompt/completion_tokens.
        self._stages: dict[str, dict[str, int]] = {}

    def _system_for(self, question: dict[str, Any], typed: bool) -> str:
        """System prompt for this question: the question's own subject (Java
        sends it per question) or the paper's, at the paper's level."""
        subject = question.get("subject") or self.exam_context.get("subject")
        level = self.exam_context.get("level")
        if typed and cbe_render.is_cbe(question):
            # Spreadsheet & written response: an accountancy examiner with the
            # own-figure rule, whatever the paper's subject persona.
            system = cbe_grading_system()
        elif typed:
            system = typed_grading_system(subject, level)
        else:
            system = grading_system_for(subject, level)
        # A board's marking rules and remark style apply to partner API copies
        # as well; the examiner's instructions below are a dashboard feature only.
        system += marking_rules_block(self.exam_context)
        system += comment_style_block(self.exam_context)
        if not self.grading_instructions:
            return system
        return system + examiner_instructions_block(self.exam_context)

    def sink(self, stage: str) -> _StageSink:
        """A token_sink for one pipeline step (vision, locate, ...)."""
        return _StageSink(self, stage)

    def _ledger_add(self, stage: str, part: dict[str, int]) -> None:
        row = self._stages.setdefault(
            stage or "other", {"calls": 0, "prompt": 0, "cached": 0, "completion": 0, "reasoning": 0})
        row["calls"] += 1
        for key, value in part.items():
            row[key] = row.get(key, 0) + value

    def stage_ledger(self) -> dict[str, dict[str, int]]:
        """Copy of the per-step token ledger."""
        return {k: dict(v) for k, v in self._stages.items()}

    def add_tokens(self, n: int, stage: str = "rubric") -> None:
        """External counter for non-grading calls (e.g. criteria generation
        in rubric.RubricResolver) so the per-copy budget covers every LLM call,
        not just the grading ones. Criteria generation is input-heavy, so count
        it toward the prompt side for billing."""
        n = max(0, int(n or 0))
        self._tokens_used += n
        self._prompt_tokens += n
        self._ledger_add(stage, {"prompt": n, "cached": 0, "completion": 0, "reasoning": 0})
        if self._tokens_used > WARN_TOKENS_PER_COPY:
            logger.warning(
                "copy-check token usage high: %d (warn threshold %d)",
                self._tokens_used, WARN_TOKENS_PER_COPY,
            )

    def add_usage(self, usage: dict[str, Any], stage: Optional[str] = None) -> None:
        """Same warn-threshold accounting as add_tokens, but also splits
        prompt vs completion tokens (calculate_credits prices input/output
        tokens differently for billing). Self-contained — does NOT delegate
        to add_tokens, since that method attributes its whole count to the
        prompt side and would double-count here. Falls back to counting an
        unsplit total entirely as prompt tokens when the provider doesn't
        report the split — grading calls are dominated by the resent
        OCR+rubric context anyway, so this is a conservative under-charge
        rather than an over-charge."""
        part = usage_breakdown(usage)
        prompt = part["prompt"]
        completion = part["completion"]
        self._ledger_add(stage or _GRADE_STAGE.get(), part)
        self._prompt_tokens += prompt
        self._completion_tokens += completion
        self._tokens_used += prompt + completion
        if self._tokens_used > WARN_TOKENS_PER_COPY:
            logger.warning(
                "copy-check token usage high: %d (warn threshold %d)",
                self._tokens_used, WARN_TOKENS_PER_COPY,
            )

    @property
    def tokens_used(self) -> int:
        return self._tokens_used

    @property
    def prompt_tokens(self) -> int:
        return self._prompt_tokens

    @property
    def completion_tokens(self) -> int:
        return self._completion_tokens

    async def grade_question(
        self,
        question: dict[str, Any],
        rubric: dict[str, Any],
        layout_map: dict[str, Any],
        preferred_model: Optional[str] = None,
        page_ids: Optional[list[str]] = None,
    ) -> dict[str, Any]:
        """`page_ids`: only these pages of the transcript go into the prompt
        (from locate.py). None = the whole copy."""
        model = preferred_model or self.default_model
        verdict = await self._call(question, rubric, layout_map, model, page_ids)
        # The model writes "low" or "85%" here often enough; read it the way
        # the validator will, instead of letting float() fail the question.
        if (
            coerce_confidence(verdict.get("confidence")) < ESCALATION_CONF_THRESHOLD
            and self._escalations_used < MAX_ESCALATIONS_PER_COPY
        ):
            self._escalations_used += 1
            logger.info(
                "Escalating Q%s to %s (conf=%.2f)",
                question["question_id"], self.default_model,
                coerce_confidence(verdict.get("confidence")),
            )
            label = _GRADE_STAGE.set("grade_escalation")
            try:
                verdict = await self._call(question, rubric, layout_map, self.default_model, page_ids)
            except Exception as e:
                logger.warning(f"Escalation failed, keeping initial verdict: {e}")
            finally:
                _GRADE_STAGE.reset(label)
        return tidy_reason_leads(verdict, rubric)

    async def _call(
        self,
        question: dict[str, Any],
        rubric: dict[str, Any],
        layout_map: dict[str, Any],
        model: str,
        page_ids: Optional[list[str]] = None,
    ) -> dict[str, Any]:
        if self._tokens_used >= self.token_budget:
            raise RuntimeError(
                f"copy-check token budget exhausted: {self._tokens_used} >= {self.token_budget}"
            )
        prompt = build_grading_prompt(
            question, rubric, layout_map,
            neighbour_question_labels=question.get("neighbour_labels"),
            page_ids=page_ids,
        )
        messages = [
            {"role": "system", "content": self._system_for(question, typed=False)},
            {"role": "user", "content": prompt},
        ]
        return await self._complete(messages, question, model, rubric)

    async def grade_typed_question(
        self,
        question: dict[str, Any],
        rubric: dict[str, Any],
        preferred_model: Optional[str] = None,
    ) -> dict[str, Any]:
        """An answer typed in the online player (`question["student_answer"]`):
        no transcript, no annotations. Same budget, escalation and JSON repair
        as a copy."""
        model = preferred_model or self.default_model
        verdict = await self._call_typed(question, rubric, model)
        if (
            coerce_confidence(verdict.get("confidence")) < ESCALATION_CONF_THRESHOLD
            and self._escalations_used < MAX_ESCALATIONS_PER_COPY
        ):
            self._escalations_used += 1
            try:
                verdict = await self._call_typed(question, rubric, self.default_model)
            except Exception as e:
                logger.warning(f"Escalation failed, keeping initial verdict: {e}")
        return tidy_reason_leads(verdict, rubric)

    async def _call_typed(self, question: dict[str, Any], rubric: dict[str, Any], model: str) -> dict[str, Any]:
        if self._tokens_used >= self.token_budget:
            raise RuntimeError(
                f"copy-check token budget exhausted: {self._tokens_used} >= {self.token_budget}"
            )
        messages = [
            {"role": "system", "content": self._system_for(question, typed=True)},
            {"role": "user", "content": build_typed_grading_prompt(question, rubric)},
        ]
        return await self._complete(messages, question, model, rubric)

    async def _settle_reasons(self, messages: list[dict[str, str]], content: str, parsed: dict[str, Any],
                              conflicts: list[str], question: dict[str, Any], rubric: Optional[dict[str, Any]],
                              model: str) -> dict[str, Any]:
        """Ask once which is right, the mark or the reason. Best effort: the first
        verdict stands unless the reply settles every conflict."""
        logger.info("Q%s: reason and mark disagree (%s); re-asking once",
                    question.get("question_id"), "; ".join(conflicts))
        try:
            fix = await self.llm.chat_completion(
                messages=messages + [
                    {"role": "assistant", "content": content},
                    {"role": "user", "content": (
                        "In your criteria_breakdown the mark and the reason disagree:\n- "
                        + "\n- ".join(conflicts)
                        + "\nFor each of these, look at the answer and the criterion's guidelines again and decide "
                        "what it really earns - the mark may be wrong, or the reason. Then re-send the whole "
                        "verdict with marks, reasons, marks_awarded and the `score` annotation all agreeing. "
                        "Change nothing else. Return ONLY the JSON object."
                    )},
                ],
                temperature=0.0,
                max_tokens=8000,
                institute_id=self.institute_id,
                user_id=self.user_id,
                model=model,
            )
            self.add_usage(fix.get("usage"), stage="grade_repair")
            settled = _parse_json_or_retry_payload(fix.get("content") or "")
            lines = settled.get("criteria_breakdown") if isinstance(settled, dict) else None
            if (isinstance(lines, list) and len(lines) == len(parsed.get("criteria_breakdown") or [])
                    and settled.get("marks_awarded") is not None
                    and not _breakdown_contradicts_total(settled)
                    and not reason_mark_conflicts(settled, rubric)
                    and (settled.get("annotations") or not parsed.get("annotations"))):
                return settled
        except Exception as e:  # noqa: BLE001
            logger.warning(f"reason/mark re-check failed, keeping original verdict: {e}")
        return parsed

    async def _complete(self, messages: list[dict[str, str]], question: dict[str, Any], model: str,
                        rubric: Optional[dict[str, Any]] = None) -> dict[str, Any]:
        try:
            response = await self.llm.chat_completion(
                messages=messages,
                temperature=0.1,
                max_tokens=8000,
                institute_id=self.institute_id,
                user_id=self.user_id,
                model=model,
            )
        except Exception:
            logger.exception("Grading LLM call failed")
            raise

        # Token bookkeeping (best-effort — providers report usage differently).
        self.add_usage(response.get("usage"))

        content = response.get("content") or ""
        try:
            parsed = _parse_json_or_retry_payload(content)
        except Exception:
            parsed = None
        if parsed is not None:
            if not _breakdown_contradicts_total(parsed):
                conflicts = reason_mark_conflicts(parsed, rubric)
                if not conflicts or self._tokens_used >= self.token_budget:
                    return parsed
                return await self._settle_reasons(messages, content, parsed, conflicts, question, rubric, model)
            logger.warning(
                "Q%s: criteria_breakdown sums to 0 against %s marks awarded; re-asking once",
                question.get("question_id"), parsed.get("marks_awarded"),
            )
            try:
                fix = await self.llm.chat_completion(
                    messages=messages + [
                        {"role": "assistant", "content": content},
                        {
                            "role": "user",
                            "content": (
                                "Your criteria_breakdown gives every criterion 0 marks, but you "
                                f"awarded {parsed.get('marks_awarded')}. Those cannot both be true. "
                                "Re-send the SAME verdict with each criteria_breakdown[].marks set to "
                                "the marks that criterion actually earned, so they sum to "
                                "marks_awarded. Change nothing else. Return ONLY the JSON object."
                            ),
                        },
                    ],
                    temperature=0.0,
                    max_tokens=8000,
                    institute_id=self.institute_id,
                    user_id=self.user_id,
                    model=model,
                )
                self.add_usage(fix.get("usage"), stage="grade_repair")
                repaired = _parse_json_or_retry_payload(fix.get("content") or "")
                if not _breakdown_contradicts_total(repaired):
                    return repaired
            except Exception as e:
                logger.warning(f"breakdown repair failed, keeping original verdict: {e}")
            # Keep the verdict either way: the headline mark and the written
            # reasons are still useful, and validator will surface what it can.
            return parsed

        logger.warning("LLM returned unparseable JSON; re-prompting once")
        retry_messages = messages + [
            {"role": "assistant", "content": content},
            {
                "role": "user",
                "content": "Your previous reply was not valid JSON. Return ONLY the JSON object, no prose, no code fences.",
            },
        ]
        retry = await self.llm.chat_completion(
            messages=retry_messages,
            temperature=0.0,
            max_tokens=8000,
            institute_id=self.institute_id,
            user_id=self.user_id,
            # Must pin the same model: this retry's output IS the grade that
            # gets returned. Omitting model= silently downgraded the actual
            # grade to ChatLLMClient's free default even when the teacher
            # explicitly picked a premium model.
            model=model,
        )
        self.add_usage(retry.get("usage"), stage="grade_repair")
        return _parse_json_or_retry_payload(retry.get("content") or "")


async def call_llm_for_criteria(
    llm: ChatLLMClient,
    system: str,
    user: str,
    preferred_model: Optional[str] = None,
    institute_id: Optional[str] = None,
    token_sink: Optional["CopyCheckGrader"] = None,
) -> dict[str, Any]:
    """Used by rubric.RubricResolver for the LLM-derived branch.

    `token_sink`: if supplied, the response's usage is counted against the
    grader's per-copy budget so criteria-generation calls share the same
    cap as grading calls.
    """
    response = await llm.chat_completion(
        messages=[
            {"role": "system", "content": system},
            {"role": "user", "content": user},
        ],
        temperature=0.2,
        max_tokens=1200,
        institute_id=institute_id,
        # No pick = the 'evaluation' use case (not the platform chat default).
        model=preferred_model or evaluation_model(),
    )
    if token_sink is not None:
        token_sink.add_usage(response.get("usage"))
    return _parse_json_or_retry_payload(response.get("content") or "")
