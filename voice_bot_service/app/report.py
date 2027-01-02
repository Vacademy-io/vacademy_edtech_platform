"""End-of-call analysis + report. Builds the AiCallReport-shaped JSON that
admin_core's VacademyAiReportParser reads (we author both sides of the contract)
and POSTs it to the generic AI-voice webhook — which drives the whole existing
outcome pipeline (disposition classification → assign/stop/retry → workflow
resume → Call Intelligence).

The disposition is CONSTRAINED to the vocabulary the institute's settings
understand (context.agent.dispositions), so the classifier works unchanged.
Analysis runs as one non-streaming Sarvam chat-completions call over the
transcript; if it fails or returns garbage we degrade to a safe heuristic
("Incomplete") rather than dropping the report — a missing report would strand
the workflow until its safety timeout.
"""
from __future__ import annotations

import asyncio
import concurrent.futures
import contextlib
import datetime as dt
import functools
import json
from zoneinfo import ZoneInfo
import logging
import os
import re
import threading
import time
import unicodedata
from typing import Any, Dict, List, Optional

import httpx

from . import admin_core, diagnostics
from .agent_domain import is_general_agent
from .bot import CallOutcome
from .config import get_settings

logger = logging.getLogger(__name__)

_ANALYSIS_TIMEOUT = httpx.Timeout(20.0, connect=5.0)

# The "I cannot judge this call" label. Every degraded path already wrote this
# string; it is named here because it now has a THIRD job beyond the sentinel and
# the heuristic fallback: it is offered to the model as an explicit, legal answer
# (see _analyze), so a thin transcript has somewhere to go other than a guess.
#
# It is deliberately the same label admin_core's classifier routes to RETRY. An
# unjudgeable call should be re-dialled, never closed.
_INSUFFICIENT = "Incomplete"

# Notes _analyze leaves for the label corrections. _judge_call removes both, so
# neither reaches the report.
#   _UNJUDGED: no model gave an outcome. analysisError cannot say this — it is
#   also set when the first backend failed and the second one answered.
#   _RUN: when the analysis started, which backend answered, which ones failed.
_UNJUDGED = "_unjudged"
_RUN = "_analysisRun"


def _transcript_text(transcript: List[Dict[str, str]]) -> str:
    return "\n".join(f"{t['role']}: {t['text']}" for t in transcript if t.get("text"))


def transcript_turns(transcript) -> List[Dict[str, Any]]:
    """The transcript as timed turns for the dashboard's call transcript:
    [{role, text, t, te}] with t/te = seconds since the call connected, when the
    transcript kept times (bot.TimedTranscript); without them, no t/te. Total:
    a bad entry is skipped, never raised."""
    out: List[Dict[str, Any]] = []
    stamp = getattr(transcript, "stamp", None)
    for e in transcript or []:
        try:
            text = (e.get("text") or "").strip()
            if not text:
                continue
            turn: Dict[str, Any] = {"role": e.get("role") or "user", "text": text[:2000]}
            st = stamp(e) if stamp else None
            if st:
                turn["t"], turn["te"] = st[0], st[1]
            out.append(turn)
        except Exception:
            continue
    return out


# How a cut opening's line ends (bot.CallOutcome.opening_cut). At the END of
# the line: several readers treat a line that STARTS with "[" as a synthetic
# cue, not speech. Plain words — the call log and the public API show it.
_CUT_OPENING_MARKS = {"cut": "[cut off here]", "hangup": "[the call ended here]"}


class _WithCutOpening(list):
    """The transcript plus the cut opening's line, in time order. Keeps
    `stamp` (transcript_turns reads the times through it). `marked`: the line
    ends in one of _CUT_OPENING_MARKS — the caller did not hear all of it."""

    marked = False

    def __init__(self, transcript, entry: Dict[str, str], t, te):
        stamp = getattr(transcript, "stamp", None)
        items = list(transcript or [])
        at = 0
        if stamp is not None and t is not None:
            at = len(items)
            for i, e in enumerate(items):
                st = stamp(e) if isinstance(e, dict) else None
                if st and st[0] > t:
                    at = i
                    break
        super().__init__(items[:at] + [entry] + items[at:])
        self._stamp, self._entry = stamp, entry
        self._times = [t, te if te is not None else t] if t is not None else None

    def stamp(self, entry):
        if entry is self._entry:
            return self._times
        return self._stamp(entry) if self._stamp else None


def transcript_with_cut_opening(outcome):
    """The call transcript as a READER should see it: the analysis prompt and
    the two transcripts the report carries.

    A cached opening's text reaches the played transcript only when its whole
    clip has played, so an opening the caller cut — or hung up on — left no
    line: in the week of 18-24 Dec 2026 that read as "the agent skipped its
    introduction" on 1,632 calls, and a "हाँ" over a half-played opening read
    as a reply to nothing. The bot records what had played beside the
    transcript (outcome.opening_cut) and it is merged HERE only. Every guard
    and counter in this file still reads outcome.transcript: a partial line
    there would be a second copy of the greeting to _played_invariants and one
    more exchange to _person_turns. Without a cut opening this returns
    outcome.transcript itself."""
    tr = outcome.transcript
    try:
        oc = getattr(outcome, "opening_cut", None)
        text = " ".join(str((oc or {}).get("text") or "").split()) if isinstance(oc, dict) else ""
        if not text:
            return tr
        how = str(oc.get("how") or "")
        # "said": cut in its last instant — heard through, shown as said.
        mark = "" if how == "said" else _CUT_OPENING_MARKS.get(how, _CUT_OPENING_MARKS["cut"])
        t, te = oc.get("t"), oc.get("te")
        ok = lambda x: isinstance(x, (int, float)) and not isinstance(x, bool)
        merged = _WithCutOpening(
            tr, {"role": "assistant", "text": f"{text} … {mark}" if mark else text},
            float(t) if ok(t) else None, float(te) if ok(te) else None)
        merged.marked = bool(mark)
        return merged
    except Exception:
        logger.exception("report: could not merge the cut opening corr=%s",
                         getattr(outcome, "corr", ""))
        return tr


def _now_stamp(now: dt.datetime) -> str:
    """"Wednesday, 9 September 2026, 4:00 PM" — the un-padded day and hour the
    analyser is given to resolve "tomorrow 3pm" against.

    Assembled by hand rather than with strftime("%A, %-d %B %Y, %-I:%M %p"): the
    `%-d` / `%-I` no-padding modifiers are a glibc extension and raise
    ValueError("Invalid format string") on Windows, which made _analyze — and so
    every prompt assertion about it — impossible to unit-test off the container.
    Output is byte-identical to the glibc format on Linux.
    """
    return (f"{now.strftime('%A')}, {now.day} {now.strftime('%B')} {now.year}, "
            f"{now.hour % 12 or 12}:{now.strftime('%M')} {now.strftime('%p')}")


def _llm_target(s, provider: Optional[str] = None):
    """Mirror providers.build_llm's provider switch — the analysis call must run on
    the same backend as the conversation (a Sarvam-only analysis 401s forever on an
    OpenRouter-fallback deployment, degrading every call to disposition=Incomplete
    → the classifier retries leads who just completed a full conversation).

    `provider` picks another backend with the same rules — the analysis fallback
    passes LLM_FALLBACK_PROVIDER, the second LLM the conversation itself already
    trusts. None = the primary, exactly as before."""
    provider = s.llm_provider if provider is None else provider
    if provider == "google":
        return s.google_llm_base_url, s.gemini_api_key, s.google_llm_model
    if provider == "openrouter":
        return s.openrouter_base_url, s.openrouter_api_key, s.openrouter_model
    # "vertex" conversation → analyse on Sarvam. The analysis is a one-shot HTTP
    # OpenAI-style call with a static bearer key; Vertex needs a refreshing OAuth
    # token + a region/project base URL, which doesn't fit here. Sarvam is always
    # configured (it still serves STT+TTS under Vertex) and analysis isn't latency-
    # critical, so classify + summarise on Sarvam. Non-vertex sarvam falls through here too.
    return s.sarvam_llm_base_url, s.sarvam_api_key, s.sarvam_llm_model


# Every degraded or skipped analysis path returns these three keys explicitly rather
# than omitting them. admin_core reads promisedSends to decide what to actually send,
# and a MISSING key must not be distinguishable from an EMPTY one downstream — else a
# failed analysis reads as "the model considered it and found nothing promised".
_NO_SENDS: Dict[str, Any] = {"promisedSends": [], "declinedSends": [], "conditionsMet": [], "whatsappNumber": None, "email": None}

# ── follow-up gist ───────────────────────────────────────────────────────────
# ONE SENTENCE, written for the counsellor deciding whether to pick up the phone
# for this lead: the recommendation and the concrete reason from the call.
#   "Worth a call — runs a 50-member hybrid studio, sends links by hand, asked
#    about pricing."
#   "Skip — reached a school reception, not a yoga trainer."
#   "Call back Tuesday after 4pm — she asked for that slot; sounded keen."
#
# This is NOT a grade of our agent and NOT a restatement of the disposition. The
# disposition is a label the classifier chose from a closed list; leadRating is a
# number; neither tells a human what actually happened on the call or what to do
# about it. The gist is the thing a counsellor reads in the list to decide, in one
# glance, whether this lead is worth their time — including on the calls that ended
# Incomplete because the audio broke or the label was refused, which is exactly
# where the engaged-but-unjudged routing now sends them a lead with no label to go
# on.
#
# followUp is a closed vocabulary used ONLY to colour the sentence and to filter
# ("show me the ones worth calling"). It is never rendered as a word on its own —
# the sentence is the product.
_FOLLOW_UP_LEVELS = ("CALL", "CALL_LATER", "SKIP")
# Hard backstop on the sentence. The prompt asks for under 30 words; a counsellor
# is scanning a table cell, not reading a summary — that field already exists.
_GIST_MAX_CHARS = 240

# NULL means NOT ASSESSED, never "fine" — the same contract as diag_health in V416.
# Every degraded or skipped path returns these keys explicitly rather than omitting
# them, so a missing key is indistinguishable from an assessed-and-empty one.
_NO_FOLLOW_UP: Dict[str, Any] = {"followUp": None, "followUpGist": None}


def _parse_analysis_json(content: str):
    """The analyser's JSON, or None. Tolerates fences, prose around the object,
    trailing commas, and a truncated tail (cuts back to the last complete
    top-level field) — the shapes seen in production. Never raises."""
    if not content:
        return None
    m = re.search(r"\{.*\}", content, re.DOTALL) or re.search(r"\{.*", content, re.DOTALL)
    if not m:
        return None
    raw = m.group(0)
    for cand in (raw, re.sub(r",\s*([}\]])", r"\1", raw)):
        try:
            return json.loads(cand)
        except Exception:
            pass
    trimmed = raw
    for _ in range(40):
        i = max(trimmed.rfind(",\n"), trimmed.rfind(", \""), trimmed.rfind(",\""))
        if i <= 0:
            break
        trimmed = trimmed[:i]
        try:
            return json.loads(trimmed + "}")
        except Exception:
            continue
    return None


def _look_alike_labels(agent: Dict[str, Any]) -> List[List[tuple]]:
    """Groups of labels that differ only after their first word (Interested_Course_Named /
    Interested_No_Course), each as [(label, meaning from the agent's own script), …]. PURE.
    A group counts only when the script defines every label in it ("- Label: meaning")."""
    script = agent.get("systemPrompt") or ""
    groups: Dict[str, List[str]] = {}
    for label in [str(d).strip() for d in (agent.get("dispositions") or []) if str(d).strip()]:
        groups.setdefault(re.split(r"[_\s]+", label)[0].casefold(), []).append(label)
    out: List[List[tuple]] = []
    for labels in groups.values():
        found = [(x, re.search(r"(?m)^[\s\-*•]*[\"`*]*" + re.escape(x)
                               + r"[\"`*]*[ \t]*[:—–][ \t]*(\S.*)$", script)) for x in labels]
        if len(labels) > 1 and all(m for _, m in found):
            out.append([(x, m.group(1).strip()[:400]) for x, m in found])
    return out


def _defined_refusal(agent: Dict[str, Any], taken: List[str]) -> Optional[tuple]:
    """(label, meaning) of the agent's "not interested" label when its script defines one. PURE."""
    script = agent.get("systemPrompt") or ""
    for label in [str(d).strip() for d in (agent.get("dispositions") or []) if str(d).strip()]:
        if label in taken or re.sub(r"[\W_]+", "", label).casefold() != "notinterested":
            continue
        m = re.search(r"(?m)^[\s\-*•]*[\"`*]*" + re.escape(label)
                      + r"[\"`*]*[ \t]*[:—–][ \t]*(\S.*)$", script)
        return (label, m.group(1).strip()[:400]) if m else None
    return None


def _look_alike_prompt(group: List[tuple], transcript: str) -> str:
    """The narrow "which of these is it?" question, with the script's own definitions. PURE."""
    return ("A phone call was labelled as one of these, and they are easy to confuse:\n"
            + "\n".join(f"- {x}: {meaning}" for x, meaning in group)
            + "\nWhich one is it? Judge by the CALLER's words, and by their LAST clear answer: a later "
            "no outweighs an earlier yes. A one-word or cut-off reply to the assistant's question "
            "counts for exactly what it says; follow the definitions above for what a subject "
            "alone (\"computer\", \"business\") means. A word the caller clearly does not want, or "
            "only asks the meaning of, does not count. Speech recognition misspells words, so match "
            "by sound (\"full technique\" = Polytechnic). Return ONLY JSON: "
            f"{{\"disposition\": one of {[x for x, _ in group]}}}\n\nTranscript:\n{transcript}\n\nJSON:")


async def _settle_look_alike(s, target: tuple, parsed: Dict[str, Any], agent: Dict[str, Any],
                             transcript: str, corr: str) -> None:
    """The label is one of a look-alike group: ask which one, with the script's own
    definitions. Never raises; on any failure the first answer stands.

    The analyser only ever saw the bare names. Bihar Lead Qualifier, 2026-12-10: callers
    said "computer" or "engineering", the agent noted it, and most of those calls were
    filed Interested_No_Course. A SEPARATE question, because definitions inside the main
    prompt also moved labels that were right (a bare "haan" to interested, refusals and
    callbacks to Incomplete): here no other label can change."""
    group = next((g for g in _look_alike_labels(agent)
                  if parsed.get("disposition") in [x for x, _ in g]), None)
    if not group:
        return
    # A caller who said yes and then no, or "already took admission", was filed with the
    # interested labels and this question could not move them out (Kashi director,
    # 2026-12-13). The agent's own refusal label joins the choices when its script defines it.
    refusal = _defined_refusal(agent, [x for x, _ in group])
    if refusal:
        group = [*group, refusal]
    prompt = _look_alike_prompt(group, transcript)
    try:
        picked = str((await _analysis_request(s, *target, prompt, corr)).get("disposition") or "").strip()
    except Exception as e:
        logger.warning("look-alike label check failed (%s) corr=%s — keeping %s",
                       _analysis_error_reason(e), corr, parsed.get("disposition"))
        return
    if picked in [x for x, _ in group] and picked != parsed.get("disposition"):
        logger.info("label %s -> %s by the script's definition corr=%s",
                    parsed.get("disposition"), picked, corr)
        parsed["disposition"] = picked


# ── Vertex as the second analysis backend ────────────────────────────────────
# One Sarvam balance pays for speech-to-text, the talking model AND this analysis.
# It ran out on 17, 18 and 23 Dec 2026. The calls carried on, because the talking
# model fell back to Vertex, but 738 reports were filed "Automatic analysis
# unavailable": the analysis's "vertex" fallback resolved to Sarvam again, the
# account that had just refused. Vertex serves an OpenAI-style endpoint in its own
# region; what it lacks is a static key, so the token is minted here.
_VERTEX = "vertex"            # in a target's base_url slot: _resolved() fills it in
_VERTEX_SCOPE = "https://www.googleapis.com/auth/cloud-platform"
_vertex_creds: Any = None
_vertex_lock = threading.Lock()
# The token call has its own single thread and a short timeout. google-auth waits
# 120 s by default, and a wait_for() around a thread gives up on the thread but does
# not free it: a few reports ending while the token address hangs would fill
# asyncio's shared pool, which live calls use to read cached speech.
_VERTEX_TOKEN_TIMEOUT = 8.0
_vertex_pool = concurrent.futures.ThreadPoolExecutor(max_workers=1, thread_name_prefix="vertex-token")


def _vertex_ready(s) -> bool:
    return bool((getattr(s, "vertex_project_id", "") or "").strip()
                and ((getattr(s, "vertex_credentials_json", "") or "").strip()
                     or (getattr(s, "vertex_credentials_path", "") or "").strip()))


def _vertex_base_url(s) -> str:
    loc = (s.vertex_location or "").strip() or "asia-south1"
    host = "aiplatform.googleapis.com" if loc == "global" else f"{loc}-aiplatform.googleapis.com"
    return (f"https://{host}/v1/projects/{s.vertex_project_id.strip()}"
            f"/locations/{loc}/endpoints/openapi")


def _vertex_token(s) -> str:
    """A live access token for the Vertex service account. BLOCKING (one HTTPS call
    about once an hour): run it on _vertex_pool. The credentials are built once and
    google-auth renews the token a few minutes before it expires."""
    global _vertex_creds
    from google.auth.transport.requests import Request
    from google.oauth2 import service_account
    with _vertex_lock:
        if _vertex_creds is None:
            raw = (s.vertex_credentials_json or "").strip()
            _vertex_creds = (
                service_account.Credentials.from_service_account_info(
                    json.loads(raw), scopes=[_VERTEX_SCOPE]) if raw else
                service_account.Credentials.from_service_account_file(
                    s.vertex_credentials_path.strip(), scopes=[_VERTEX_SCOPE]))
        if not _vertex_creds.valid:
            _vertex_creds.refresh(functools.partial(Request(), timeout=_VERTEX_TOKEN_TIMEOUT))
        return _vertex_creds.token


async def _resolved(s, target: tuple) -> tuple:
    """A target ready to POST to: Vertex gets its URL and a live token, any other
    target is returned as it is. Raises when the token cannot be had."""
    if target[0] != _VERTEX:
        return target
    token = await asyncio.wait_for(
        asyncio.get_running_loop().run_in_executor(_vertex_pool, _vertex_token, s), timeout=10.0)
    return _vertex_base_url(s), token, target[2]


def _analysis_targets(s) -> List[tuple]:
    """(base_url, api_key, model) to ask, in order: the analysis model, then the
    conversation's own fallback LLM when it is a different, keyed backend."""
    targets = [_llm_target(s)]
    fb = (getattr(s, "llm_fallback_provider", "") or "").strip()
    if fb:
        fb_target = _llm_target(s, fb)
        # Only a DIFFERENT, keyed backend: a "vertex" fallback resolves to Sarvam,
        # the same target a Sarvam primary already failed on.
        same = (fb_target[0], fb_target[2]) == (targets[0][0], targets[0][2])
        if fb_target[1] and not same:
            targets.append(fb_target)
    # A Sarvam + Vertex pairing, in either order, analyses on Sarvam both times.
    # Vertex itself is the second backend then: the one the conversation already
    # falls back to, so no new vendor reads a transcript.
    if (len(targets) == 1 and _VERTEX in ((getattr(s, "llm_provider", "") or "").strip(), fb)
            and getattr(s, "report_vertex_fallback", True) and _vertex_ready(s)):
        model = (s.vertex_model or "").strip()
        targets.append((_VERTEX, "", model if "/" in model else f"google/{model}"))
    return targets


async def _analyze(outcome: CallOutcome) -> Dict[str, Any]:
    s = get_settings()
    agent = outcome.context.get("agent") or {}
    dispositions = agent.get("dispositions") or [
        "Interested", "Likely_Interested", "Callback", "Not_Interested", _INSUFFICIENT,
    ]
    # The model MUST have a legal way to say "the transcript does not support any of
    # these". Most agent vocabularies are pure outcome labels (Demo_Booked, Not_
    # Interested, Wrong_Person, …) with no such option, so the model was being asked
    # to pick an outcome for a call that had none — and it obliged, inventing the
    # conversation that would justify its pick. Observed on institute 3716991c
    # (2026-09-09): 13 of 31 near-silent calls got a decisive label, one of them a
    # Demo_Booked with a fabricated name, member count, platform and meeting time
    # from a transcript whose only caller turn was "Hello."
    #
    # Appended, never substituted: the admin's own vocabulary is untouched, and the
    # membership check below already treats this label as valid on every agent.
    if _INSUFFICIENT not in dispositions:
        dispositions = [*dispositions, _INSUFFICIENT]
    questions = agent.get("extractionQuestions") or []
    transcript = _transcript_text(outcome.transcript)
    if not transcript.strip():
        return {"disposition": _INSUFFICIENT, "summary": "No conversation captured.",
                "leadRating": None, "extractedQa": {}, "callbackRequested": False,
                "callbackTimeText": None, "meetingRequested": False,
                "meetingDatetimeIso": None, "meetingDatetimeText": None,
                "meetingType": None, **_NO_SENDS, **_NO_FOLLOW_UP}
    # What the judge READS has the opening the caller cut (see
    # transcript_with_cut_opening); the emptiness test above does not — an
    # opening nobody answered is still no conversation.
    _read = transcript_with_cut_opening(outcome)
    cut_opening_note = ""
    if _read is not outcome.transcript:
        transcript = _transcript_text(_read)
    if getattr(_read, "marked", False):
        cut_opening_note = (
            "NOTE on the transcript: the assistant line ending in \"[cut off here]\" or "
            "\"[the call ended here]\" is its opening, which stopped at that point — the "
            "caller did NOT hear the rest of it. A yes-type reply that follows (\"हाँ\", "
            "\"yes\", \"ठीक है\", \"बोलिए\") is not an answer to a question the caller had "
            "not yet heard; judge it by what was asked and heard after that. A clear refusal "
            "over the opening (\"नहीं चाहिए\", \"not interested\", or a \"नहीं\" after "
            "which the assistant closed the call) still counts as a refusal of the call.\n")

    # Current date/time so the analyser can resolve relative dates spoken on the call
    # ("tomorrow 3pm", "day after") into a concrete ISO instant. Same tz convention as
    # the live prompt (agent tz, default Asia/Kolkata).
    tzname = (agent.get("timezone") or outcome.context.get("timezone") or "Asia/Kolkata").strip()
    try:
        now = dt.datetime.now(ZoneInfo(tzname))
    except Exception:
        tzname, now = "Asia/Kolkata", dt.datetime.now(ZoneInfo("Asia/Kolkata"))
    now_stamp = _now_stamp(now)
    now_offset = now.strftime("%z")
    now_offset = f"{now_offset[:3]}:{now_offset[3:]}" if now_offset else "+05:30"

    # Send rules turn a promise made ON the call into a real WhatsApp/email/meeting
    # (docs/crm/AI_CALL_ACTIONS.md). The artefact vocabulary is CLOSED and comes from
    # the agent's own rules, exactly like `dispositions` — the model may not invent a
    # key admin_core has no rule for, and admin_core drops one that slips through.
    #
    # An agent with no rules gets NO extra prompt text and NO extra keys. This prompt is
    # already large and every agent alive today sends nothing, so the additive path must
    # cost them zero tokens and zero behaviour change.
    artefacts = [str(a).strip() for a in (agent.get("sendArtefacts") or []) if str(a).strip()]
    artefact_spec = (
        f"promisedSends (array, a subset of {artefacts}: ONLY artefacts the assistant "
        "explicitly OFFERED and the caller ACCEPTED on this call — a mention in passing "
        "is NOT a promise, and an artefact the caller declined is NOT a promise. Empty "
        "array if none), "
        "whatsappNumber (the number the caller confirmed for the send, digits with "
        "country code, or null if they accepted but named no number), "
        "email (only if the caller actually spoke an email address; null otherwise), "
        f"declinedSends (array, a subset of {artefacts}: ONLY artefacts the assistant "
        "explicitly OFFERED and the caller REFUSED — 'nahi', 'not now', 'don't send'. An "
        "artefact never offered is NOT declined, and one they simply did not respond to is "
        "NOT declined. Empty array if none).\n"
    ) if artefacts else ""

    # The admin's own trigger conditions, in their words. Closed vocabulary again: the
    # model may only echo back conditions we asked about, so a rule can never fire on a
    # sentence the model invented. Costs nothing when no rule uses one.
    conditions = [str(c).strip() for c in (agent.get("sendConditions") or []) if str(c).strip()]
    condition_spec = (
        f"conditionsMet (array, a subset of {conditions}: return ONLY those statements that "
        "the transcript CLEARLY supports. If a statement is not clearly true, leave it out. "
        "Never invent a statement that is not in that list).\n"
    ) if conditions else ""

    # "counsellor" is the education word for the person who follows up. A
    # non-education agent's report names a team member instead (AAIBUZZ/IRPL,
    # calls c43e9ce7, e6cb5f47, 2026-10-16); an education agent's prompt is
    # unchanged, byte for byte.
    _general = is_general_agent(agent)
    _human = "team member" if _general else "counsellor"
    # The gist examples too: a yoga studio and a school reception steer the
    # summary of a call about something else entirely toward one of those
    # businesses. Neutral examples for a non-education agent only.
    _gist_examples = (
        "'Worth a call — asked about the price and wants the details on WhatsApp.' or "
        "'Skip — reached a reception desk, not the person who enquired.' or "
        if _general else
        "'Worth a call — runs a 50-member "
        "hybrid studio, sends links by hand, asked about pricing.' or 'Skip — reached "
        "a school reception, not a yoga trainer.' or ")
    prompt = (
        "You analyse a phone call transcript between an assistant and a caller.\n"
        # Evidence discipline. Without this the model was handed a bare list of labels
        # with no definitions and no requirement to show its work, so on a transcript
        # of "Hello." it picked a plausible-sounding outcome and then wrote the
        # supporting facts to match — including the meetingRequested/meetingDatetimeIso
        # pair that _drop_unevidenced_booking cross-checks, defeating that guard from
        # inside the same JSON response.
        "EVIDENCE RULES — these override every other instruction below:\n"
        "1. Judge ONLY what the transcript literally contains. Never infer, complete or "
        "imagine a turn that is not there. A transcript often ends mid-sentence because "
        "the caller hung up — that is not a conversation for you to finish on their "
        "behalf.\n"
        f"2. If the transcript does not clearly support any other label, answer "
        f"\"{_INSUFFICIENT}\". A greeting, a silence, or a bare 'yes'/'haan'/'ok' with no "
        "further content is NOT evidence of interest, identity, refusal or a booking. "
        f"\"{_INSUFFICIENT}\" is a CORRECT and expected answer on a short or one-sided "
        "call — always prefer it to a guess.\n"
        "3. Never state a name, phone number, platform, "
        + ("quantity" if _general else "member count")
        + ", price, place or "
        "time the caller did not actually say. In extractedQa use null for every "
        "question the caller did not answer; do not fill one in from what a business "
        "like theirs would probably say.\n"
        "4. A booking/demo/meeting label requires BOTH that the CALLER agreed "
        "AND that a specific day or time was spoken on the call. If no time was agreed, "
        "the label is not a booking, meetingRequested is false and meetingDatetimeIso "
        "is null. A time the ASSISTANT proposed is not agreed until a later CALLER turn "
        "accepts it — if the call ends on the assistant's proposal, nothing was booked.\n"
        # 2026-11-18 call e5371fdd: "is it okay if I call you back at some time?" /
        # "I'll give you a call." was saved callback=false, Incomplete — rule 4 used
        # to demand a time for a CALLBACK too, so a caller who asked to talk later
        # with no time given fell through to a failed call.
        "5. A call-back needs no time: callbackRequested is true whenever the CALLER "
        "asked to be called later or said they will call back, with or without a time. "
        "An answering machine or recorded message asking to call later is not a "
        "callback.\n"
        # The bare label list never said what interest IS, so a caller who only
        # listened, asked who was calling, or said they were busy came back
        # "Interested" — and admin_core turns that label into a hot-lead alert.
        "6. An interested-type label needs the CALLER's own words showing interest: they "
        "asked about the offering (price, timing, how it works, details), asked for "
        "something to be sent, agreed to a next step, or said they want it. Listening to "
        "the pitch, 'ok'/'haan'/'hmm', asking who is calling or where from, saying they are "
        "busy or will talk later, or hanging up after the pitch is NOT interest.\n"
        f"RIGHT NOW it is {now_stamp} ({tzname}, UTC offset {now_offset}). Use this to resolve any "
        "relative day the caller mentioned into an exact date.\n"
        f"Return STRICT JSON with keys: disposition (exactly one of {dispositions} — "
        f"\"{_INSUFFICIENT}\" whenever the evidence is thin), "
        "summary (2-3 sentences), leadRating (integer 1-10 interest score or null), "
        "extractedQa (object: question -> answer, only what was actually said"
        + (f"; questions of interest: {questions}" if questions else "")
        + "), callbackRequested (boolean, see rule 5), callbackTimeText (the caller's own "
        "words for when to call back, e.g. 'tomorrow evening', or null if they gave no time), "
        "meetingRequested (boolean: true ONLY if the caller AGREED to a scheduled meeting, demo "
        "or visit at a specific day/time — not vague 'maybe later'. A call-back is NEVER a "
        "meeting: it goes in callbackRequested, and one call is either a call-back or a meeting, "
        "never both), "
        "meetingAgreementQuote (the CALLER's exact words agreeing to that day and time, copied "
        "verbatim from the transcript in the SAME script it is written in (Devanagari stays "
        "Devanagari), e.g. 'haan Thursday teen baje theek hai' or 'हाँ गुरुवार तीन बजे ठीक है'; "
        "when the caller answered the offered time with just 'हाँ' / 'haan' / 'yes', quote that one "
        "word; null when no caller turn says it — a bare 'ok', 'hmm' or 'ji' is not agreement), "
        "meetingDatetimeIso (ISO 8601 with offset for the agreed meeting time resolved from RIGHT "
        f"NOW, e.g. '2026-07-23T15:00:00{now_offset}', or null if none agreed), "
        "meetingDatetimeText (the caller's own words for the time, e.g. 'tomorrow 3 pm', or null), "
        "meetingType (short label: 'demo' | 'visit' | 'call' | 'meeting', or null), "
        # Asked for last, so the model has already committed to the disposition and
        # the evidence fields before it advises a human. The gist must rest on the
        # same EVIDENCE RULES as everything above — a recommendation built on an
        # invented fact is worse than none.
        f"followUp (one of {list(_FOLLOW_UP_LEVELS)}: should a HUMAN {_human} "
        "personally call this lead next? CALL = yes, worth a person's time now — a "
        "real need, a question the assistant could not answer, or interest without a "
        "booking; CALL_LATER = yes, but at the time the caller asked for; SKIP = no — "
        "wrong person, a clear refusal, a business that does not fit, or nothing to "
        "pursue. Judge the LEAD, not the assistant), "
        f"followUpGist (ONE sentence, under 30 words, written for the {_human} "
        "deciding whether to pick up the phone: lead with the recommendation, then the "
        "concrete reason FROM THIS CALL — what they run, what they asked, what they "
        "objected to, when they said to call. e.g. "
        + _gist_examples
        + "'Call back Tuesday after 4pm — "
        "she asked for that slot and sounded keen.' Plain words, no preamble, do not "
        "restate the disposition label, never include a fact the caller did not say).\n"
        + artefact_spec + condition_spec + cut_opening_note +
        f"\nTranscript:\n{transcript}\n\nJSON:"
    )
    # 2026-11-19: 12 analyses failed in one 15-minute window (11:47-12:02 IST),
    # nothing before or after — the one analysis model was rate-limited or slow
    # for a while, and every call in that window lost its callback and its label
    # with no record of why. Now: one retry on a TRANSIENT error, then the
    # conversation's own fallback LLM, and the reason rides on the report.
    targets = _analysis_targets(s)
    errors: List[str] = []
    failed: List[tuple] = []
    started = time.monotonic()
    for i, target in enumerate(targets):
        model = target[2]
        if i > 0 and time.monotonic() - started > _FALLBACK_BUDGET_SECS:
            # The report waits on this; a pod restart meanwhile loses it outright,
            # which is worse than the heuristic. Keep the worst case near the old one.
            errors.append(f"{model}: skipped, analysis already took "
                          f"{time.monotonic() - started:.0f}s")
            break
        try:
            base_url, api_key, model = await _resolved(s, target)
            parsed = await _analysis_request(s, base_url, api_key, model, prompt, outcome.corr)
        except Exception as e:
            reason = _analysis_error_reason(e)
            errors.append(f"{model}: {reason}")
            failed.append(target)
            more = i + 1 < len(targets)
            logger.warning("analysis failed on %s (%s) corr=%s%s", model, reason, outcome.corr,
                           " — trying the fallback model" if more else "")
            continue
        if not str(parsed.get("disposition") or "").strip():
            parsed[_UNJUDGED] = True     # "{}": an answer, but no outcome in it
        parsed[_RUN] = {"started": started, "answered": target, "failed": failed}
        _coerce_disposition(parsed, dispositions, outcome.corr)
        await _settle_look_alike(s, (base_url, api_key, model), parsed, agent, transcript, outcome.corr)
        if errors:
            # Answered by the fallback: keep what the primary did, for the next burst.
            parsed["analysisError"] = "; ".join(errors)[:300]
        return parsed
    _note_analysis_failure(outcome.corr, errors)
    return {_UNJUDGED: True,
            "disposition": _INSUFFICIENT,
            "summary": "Automatic analysis unavailable; see transcript.",
            "leadRating": None, "extractedQa": {}, "callbackRequested": False,
            "callbackTimeText": None, **_NO_SENDS, **_NO_FOLLOW_UP,
            # Not a recommendation (followUp stays NULL = not assessed): the plain
            # fact, so the list does not show an engaged lead as nothing at all.
            "followUpGist": "Automatic analysis failed — read the transcript before deciding.",
            "analysisError": "; ".join(errors)[:300] or "unknown"}


# Transient = worth one more try on the SAME model after a short pause. A 4xx other
# than 429 (bad key, bad request) will fail identically, and a timeout means the
# model is slow right now — both go straight to the fallback instead of doubling
# the wait.
_ANALYSIS_RETRY_BACKOFF_SECS = 2.0
# The fallback model is tried only while the primary used less than this: a primary
# timeout (20 s) still falls back, a primary that timed out AND retried does not.
_FALLBACK_BUDGET_SECS = 25.0
# Analysis and the interest label question TOGETHER end by this, counted from the
# start of the analysis: the old worst case (two backends timing out at 20 s each).
_LABEL_BUDGET_SECS = 40.0
# With less than this left the question is not worth sending.
_LABEL_MIN_SECS = 3.0


def _is_transient(e: BaseException) -> bool:
    if isinstance(e, httpx.HTTPStatusError):
        code = e.response.status_code if e.response is not None else 0
        return code == 429 or code >= 500
    return isinstance(e, (httpx.ConnectError, httpx.RemoteProtocolError, httpx.ReadError))


def _analysis_error_reason(e: BaseException) -> str:
    if isinstance(e, httpx.HTTPStatusError) and e.response is not None:
        return f"HTTP {e.response.status_code}"
    if isinstance(e, httpx.TimeoutException):
        return "timeout"
    return f"{type(e).__name__}: {str(e)[:120]}"


def _analysis_payload(s, base_url: str, model: str, prompt: str) -> Dict[str, Any]:
    """The request body for one analysis on one backend. PURE."""
    payload: Dict[str, Any] = {
        "model": model,
        "messages": [{"role": "user", "content": prompt}],
        "temperature": 0.1,
        # 500 truncated a 226 s call's JSON mid-object (call 862aa6a0, 2026-09-12:
        # "Expecting ',' delimiter … char 1807") and the whole analysis degraded
        # to "unavailable". The schema plus a long extractedQa needs ~900.
        "max_tokens": 1400,
    }
    if base_url == s.sarvam_llm_base_url:
        # Literal null disables Sarvam's hybrid thinking — without it the whole
        # 500-token budget goes to reasoning and content comes back None. Keyed on the
        # resolved target (Sarvam) not the provider, so a "vertex" conversation — whose
        # analysis runs on Sarvam — still disables thinking.
        payload["reasoning_effort"] = None
    elif "aiplatform.googleapis.com/" in base_url:
        # Gemini thinks by default and its thinking is paid out of max_tokens: probed
        # 2026-12-25 on gemini-2.5-flash, 1,145 of 1,400 tokens went on thinking and the
        # answer was cut ("finish_reason": "length"). The budget is therefore explicit,
        # and whatever it allows is added on top of the room the JSON needs.
        budget = max(0, int(getattr(s, "report_vertex_thinking_budget", 0) or 0))
        payload["extra_body"] = {"google": {"thinking_config": {"thinking_budget": budget}}}
        payload["max_tokens"] += budget
    return payload


async def _analysis_request(s, base_url: str, api_key: str, model: str, prompt: str,
                            corr: str) -> Dict[str, Any]:
    """One analysis on one model: the JSON, or an exception. Retries once on a
    transient HTTP error and once on unparseable JSON; never loops."""
    payload = _analysis_payload(s, base_url, model, prompt)

    async def _post() -> str:
        for attempt in (1, 2):
            try:
                async with httpx.AsyncClient(timeout=_ANALYSIS_TIMEOUT) as client:
                    resp = await client.post(
                        f"{base_url}/chat/completions",
                        headers={"Authorization": f"Bearer {api_key}"},
                        json=payload,
                    )
                    resp.raise_for_status()
                    # `or ""`: reasoning models (e.g. Sarvam-30b/-105b) return content=None
                    # when max_tokens dies mid-think — degrade to the heuristic, don't crash.
                    return resp.json()["choices"][0]["message"].get("content") or ""
            except Exception as e:
                if attempt == 1 and _is_transient(e):
                    logger.warning("analysis %s on %s corr=%s — retrying once in %.0fs",
                                   _analysis_error_reason(e), model, corr,
                                   _ANALYSIS_RETRY_BACKOFF_SECS)
                    await asyncio.sleep(_ANALYSIS_RETRY_BACKOFF_SECS)
                    continue
                raise
        raise RuntimeError("unreachable")

    content = await _post()
    parsed = _parse_analysis_json(content)
    if parsed is None:
        # One retry with the model told what went wrong — cheaper than a
        # lost analysis, and it never loops.
        logger.warning("analysis JSON unparseable corr=%s — retrying once", corr)
        payload["messages"].append({"role": "assistant", "content": content[:4000]})
        payload["messages"].append({"role": "user", "content":
            "That was not valid JSON. Return ONLY the JSON object, complete and valid, "
            "nothing before or after it."})
        content = await _post()
        parsed = _parse_analysis_json(content)
        if parsed is None:
            raise ValueError("analysis JSON unparseable after retry")
    return parsed


# A burst of failed analyses is an outage, not bad luck: each one loses that call's
# label and callback. One ERROR line when more than _BURST_COUNT fail inside
# _BURST_WINDOW_SECS, so a log watch catches the next 11:47-12:02 while it happens.
_BURST_WINDOW_SECS = 600.0
_BURST_COUNT = 3
_analysis_failures: List[float] = []


def _note_analysis_failure(corr: str, errors: List[str]) -> None:
    try:
        now = time.time()
        _analysis_failures.append(now)
        while _analysis_failures and now - _analysis_failures[0] > _BURST_WINDOW_SECS:
            _analysis_failures.pop(0)
        logger.error("analysis failed on every model corr=%s errors=%s — degrading to "
                     "heuristic", corr, errors)
        if len(_analysis_failures) > _BURST_COUNT:
            logger.error("analysis-burst: %d analyses failed in the last %.0f min — the "
                         "analysis model is down or rate-limited; those calls carry no label "
                         "or callback until re-analysed", len(_analysis_failures),
                         _BURST_WINDOW_SECS / 60)
    except Exception:
        pass


def _sanitize_follow_up(analysis: Dict[str, Any], corr: str) -> None:
    """Closed vocabulary + a length cap on the gist.

    followUp colours the sentence and feeds a filter, so an unrecognised value must
    become NULL ("not assessed") rather than reach the UI as a mystery string — and
    NULL must never be read as CALL. The gist is model prose, so it is collapsed to
    one line and hard-capped; the prompt asks for one sentence but a cap is cheaper
    than trusting that.
    """
    try:
        raw = str(analysis.get("followUp") or "").strip()
        norm = raw.upper().replace(" ", "_").replace("-", "_")
        if norm and norm not in _FOLLOW_UP_LEVELS:
            logger.info("report: unrecognised followUp %r — recording as not assessed "
                        "corr=%s", raw, corr)
        analysis["followUp"] = norm if norm in _FOLLOW_UP_LEVELS else None

        gist = str(analysis.get("followUpGist") or "").strip()
        # Collapse any newlines the model adds: this lands in a single table cell.
        gist = " ".join(gist.split())
        if len(gist) > _GIST_MAX_CHARS:
            gist = gist[:_GIST_MAX_CHARS - 1].rstrip() + "…"
        analysis["followUpGist"] = gist or None
    except Exception:
        # A cosmetic field must never cost the report.
        logger.exception("report: sentiment sanitise failed corr=%s", corr)
        analysis["followUp"] = None
        analysis["followUpGist"] = None


def _caller_word_count(outcome: CallOutcome) -> int:
    """How many words the caller actually contributed.

    A MEASURED fact, not a model judgement, which is the point: admin_core routes
    on it (see AiCallOutcomeClassifier's engaged-but-unjudged branch), and routing a
    lead to a human must not depend on the same model whose label we distrusted.
    """
    return sum(len(t.split()) for t in _caller_turns(outcome))


def _norm_label(s: Any) -> str:
    """Alphanumerics only, casefolded — so "Demo_Booked", "demo booked" and
    "DemoBooked" are one label. Separator and case drift is the model restyling a
    label we gave it, not choosing a different one."""
    return "".join(ch for ch in str(s).casefold() if ch.isalnum())


def _coerce_disposition(parsed: Dict[str, Any], dispositions: List[str], corr: str) -> None:
    """Force the model's label into the agent's vocabulary, recovering near-misses.

    The membership check this replaces was exact-match, and a label that missed was
    overwritten with the sentinel and then FORGOTTEN — no log, no field, nothing.
    That silently destroyed real judgements: in the 2026-09-09 audit of institute
    3716991c, five substantive conversations (one 230s call where the prospect spelled
    out that he tracks attendance and payments by hand — a textbook qualified lead)
    all landed on Incomplete and were routed to retry instead of to a human, and the
    label the model had actually chosen was unrecoverable after the fact.

    Two changes. Case/separator drift is now RECOVERED rather than discarded, and a
    label that genuinely is not in the vocabulary is logged and preserved on
    `dispositionRawLabel` so the next occurrence is diagnosable from the report
    instead of requiring a transcript read.

    Still coerces rather than trusting an unknown label: admin_core keys retry,
    assignment and lead status off this string, so a label it has no rule for must
    not reach it. The sentinel routes to retry, which is the recoverable direction.
    """
    label = parsed.get("disposition")
    raw = str(label).strip() if label is not None else ""
    if raw in dispositions:
        return

    target = _norm_label(raw)
    if target:
        for d in dispositions:
            if _norm_label(d) == target:
                if d != raw:
                    logger.info("report: disposition %r normalised to %r corr=%s", raw, d, corr)
                parsed["disposition"] = d
                return

    if raw:
        parsed["dispositionRawLabel"] = raw
        logger.warning(
            "report: disposition %r is not in this agent's vocabulary %s — coercing to "
            "%s (lead goes to retry, not closed) corr=%s",
            raw, dispositions, _INSUFFICIENT, corr)
    parsed["disposition"] = _INSUFFICIENT


# Disposition labels that assert a MEETING WAS SECURED. Substring match on a
# normalized label, because the vocabulary is per-agent and we cannot enumerate
# it: "Demo_Booked", "Counselling_Scheduled", "Session_Booked", "Meeting_Fixed".
_BOOKING_LABEL_HINTS = ("book", "schedul", "demo", "meeting", "appointment", "slot")


def _drop_unevidenced_booking(analysis: Dict[str, Any], corr: str) -> None:
    """Refuse a "we booked it" disposition the analyser's OWN evidence contradicts.

    The analysis prompt specifies meetingRequested tightly — "true ONLY if the
    caller AGREED to a scheduled meeting, demo, visit or callback at a specific
    day/time — not vague 'maybe later'" — and asks for a concrete
    meetingDatetimeIso alongside it. The disposition field gets no such
    treatment: the model is handed a bare list of labels with no definitions and
    no requirement to show evidence, and the only validation afterwards is a
    membership check (is the label spelled right), never an evidence check.

    So the same model, in the same JSON response, can return a disposition of
    "Demo_Booked" while reporting meetingRequested=false and no datetime.
    Observed on prod call 775ac5ac (2026-08-14): 23 seconds, the caller asked
    "Where from?", got a pitch instead of an answer, hung up — and the lead was
    stamped Demo_Booked. That row's own ai_summary described no demo at all.

    This is the expensive direction of error. A wrongly-retried lead is
    recoverable; a lead falsely marked as booked is not — nobody follows up,
    and if the agent carries a booking_page_id admin_core's auto-book will
    create a real calendar entry off it.

    A booking-shaped label now requires BOTH halves of the evidence: the caller
    agreed (meetingRequested) AND a concrete time was resolved
    (meetingDatetimeIso). The first cut of this guard early-returned on EITHER
    signal, so half-evidence was enough to keep the label — and prod call
    0519330a (2026-09-09, institute 3716991c) walked straight through it:
    24 seconds, the caller's entire contribution was "Hello / Okay / Yes / Yeah /
    Yes", the model returned meetingRequested=true with meetingDatetimeIso=None,
    and the lead was stamped Demo_Booked. A demo with no time is not a booking,
    whatever the model asserts about the caller's enthusiasm.

    An agent whose vocabulary has a softer label ("Demo_Requested") is untouched:
    the hints below only match labels that CLAIM a secured slot. Degrades to
    Incomplete, which routes the lead to retry rather than closing it — the same
    fallback _analyze already uses when it cannot judge a call at all.
    """
    try:
        label = str(analysis.get("disposition") or "")
        norm = _norm_label(label)
        if not norm or not any(h in norm for h in _BOOKING_LABEL_HINTS):
            return
        agreed = bool(analysis.get("meetingRequested"))
        when = str(analysis.get("meetingDatetimeIso") or "").strip()
        if agreed and when:
            return
        logger.warning(
            "report: disposition %r claims a booking but the analyser reported "
            "meetingRequested=%s and meeting time %r — degrading to %s corr=%s",
            label, analysis.get("meetingRequested"), when or None, _INSUFFICIENT, corr)
        analysis["disposition"] = _INSUFFICIENT
        analysis["dispositionDowngradedFrom"] = label
        # A label we just refused must not leave its own evidence standing —
        # admin_core auto-books off meetingRequested + meetingDatetimeIso
        # independently of the disposition, so leaving them would create the very
        # calendar entry this guard exists to prevent.
        analysis["meetingRequested"] = False
        analysis["meetingDatetimeIso"] = None
    except Exception:
        # Never cost the report: an unexpected shape here must leave the
        # analysis exactly as the model returned it.
        logger.exception("report: booking-evidence check failed corr=%s", corr)


# A spoken day or time, in the scripts saaras emits: "3 baje", "तीन बजे", "5 pm",
# "kal", "Friday", "शाम". Used only to find WHERE in the call a time was first put
# on the table, never to read what the time was.
# Devanagari has no \b that works across matras, so a Hindi word is fenced by
# "no Devanagari letter on either side" — "कल" must not match inside "निकलना".
_DV = r"(?<![ऀ-ॿ]){}(?![ऀ-ॿ])"


def _dv(*words: str) -> str:
    return "|".join(_DV.format(w) for w in words)


# A SLOT the assistant offers: a clock time, a weekday, or tomorrow/day-after.
# Deliberately not "today/morning/evening" — "Good evening" is a greeting, and a
# greeting counted as the offer would widen the window to the whole call.
_SLOT_RE = re.compile(
    r"\d{1,2}\s*(?::\s*\d{2}|\.\d{2})?\s*(?:am|pm|a\.m\.|p\.m\.|o'?clock|baje\b|बजे)"
    r"|\bbaje\b|\b(?:kal|parso|parson|tomorrow|monday|tuesday|wednesday|thursday|"
    r"friday|saturday|sunday|somvar|mangalvar|budhvar|guruvar|shukravar|shanivar|ravivar)\b|"
    + _dv("बजे", "कल", "परसों", "सोमवार", "मंगलवार", "बुधवार", "गुरुवार", "शुक्रवार",
          "शनिवार", "रविवार"),
    re.IGNORECASE)
# A time the CALLER names back ("evening better", "5 baje") — broader, since here
# a false hit only means "do not downgrade", which is today's behaviour.
_TIME_WORD_RE = re.compile(
    _SLOT_RE.pattern + r"|\b(?:aaj|today|tonight|morning|afternoon|evening|noon|subah|"
    r"dopahar|shaam|sham|raat)\b|" + _dv("आज", "सुबह", "दोपहर", "शाम", "रात"),
    re.IGNORECASE)

# Acceptance beyond _AFFIRMATIVE_WORDS that people use for a slot.
_SLOT_ACCEPT_WORDS = frozenset({
    "done", "fine", "chalega", "chalegi", "confirm", "confirmed", "perfect",
    "works", "alright", "चलेगा", "चलेगी", "डन", "फाइन", "कन्फर्म",
})


# G4: words that only acknowledge; alone they never accept a day or a time.
_BARE_ACK_WORDS = frozenset({
    "ok", "okay", "okk", "okey", "ji", "jee", "hmm", "hm", "hmmm", "mm", "achha", "accha", "acha",
    "theek", "thik", "hai", "sir", "madam", "mam", "ma'am", "acha-acha",
    "जी", "अच्छा", "ठीक", "है", "हम्म", "ओके",
})
# G4: a clear yes to a slot (beyond naming a time back).
_SLOT_YES_WORDS = frozenset({
    "yes", "yeah", "yep", "haan", "han", "ha", "hn", "sure", "confirm", "confirmed", "done", "chalega",
    "chalegi", "perfect", "fine", "works", "pakka", "bilkul", "booked", "book", "alright", "right",
    "correct", "sahi",
    "हाँ", "हां", "हा", "पक्का", "बिल्कुल", "चलेगा", "चलेगी", "डन", "कन्फर्म", "फाइन",
    # STT often writes "haan ji" as one word.
    "haanji", "hanji", "haanjee", "हाँजी", "हांजी", "जीहाँ", "जीहां",
})
# G4: busy or later — a slot "accepted" in the same breath as these was not accepted.
_NOT_NOW_RE = re.compile(
    r"\b(?:busy|(?:call|talk|baat|speak)\s+(?:me\s+|you\s+)?later|later\s+(?:call|baat|dekh)|not now|abhi nahi|abhi nhi|baad (?:me|mein|main)|bad (?:me|mein)|call back|"
    r"callback|sochk|soch ke|think about|dekhte|dekhenge|maybe|shayad|not sure|pata nahi)\b|"
    + _dv("बाद में", "बाद मे", "बाद मैं", "व्यस्त", "बिजी", "सोच"),
    re.IGNORECASE)


def _caller_accepts_slot(text: str) -> bool:
    """G4: a CALLER turn accepts the slot just offered: a clear yes or a time named back, never a bare
    'ok' / 'ji' / 'hmm', and never with busy or later words in the same turn."""
    if not text or _NOT_NOW_RE.search(text):
        return False
    words = [w.strip(_WORD_STRIP) for w in text.casefold().split()]
    words = [w for w in words if w]
    if any(w in _SLOT_YES_WORDS or w in _SLOT_ACCEPT_WORDS for w in words):
        return True
    # Naming a time back ("5 baje", "evening better") is engaging with the slot.
    return bool(_TIME_WORD_RE.search(text))


def _proposal_unanswered(outcome: CallOutcome) -> bool:
    """True when the assistant put a day/time on the table and the CALLER's next answer did not
    accept it (G4).

    Measured from the transcript, because the analyser's own meetingRequested /
    meetingDatetimeIso are exactly what it gets wrong: call 8d4ba02f (2026-11-19, 23 s) ended on the
    bot's proposal with no answer, and the model filled BOTH fields from that proposal.

    The slot that counts is the LAST one the assistant offered or read back. The caller's next turn
    (a stray "hello" skipped) must accept it: a clear yes or a time named back, with no busy or later
    words. A read-back of a slot the caller already accepted is confirmed by "ji" / "theek hai" too.
    A yes several turns later, or a bare "ok/ji/hmm" to a first offer, does not book anything. A caller
    who named the slot themselves and was never asked about another one is left alone: their own slot.
    """
    return _offer_accepted(outcome) is False


def _transcript_turns(outcome: CallOutcome) -> List[Dict[str, Any]]:
    return [{"role": t.get("role"), "text": str(t.get("text"))} for t in outcome.transcript
            if t.get("text") and not str(t["text"]).lstrip().startswith("[")
            and t.get("role") in ("user", "assistant")]


def _offer_accepted(outcome: CallOutcome) -> Optional[bool]:
    """None when the assistant never offered a day/time; else whether the caller accepted the last one."""
    turns = _transcript_turns(outcome)
    last_offer = None
    for i, t in enumerate(turns):
        if _is_slot_offer(turns, i):
            last_offer = i
    if last_offer is None:
        return None
    answer = _next_caller_answer(turns, last_offer)
    if answer is None:
        return False
    if _caller_accepts_slot(answer):
        return True
    return _is_read_back(turns, last_offer) and _caller_confirms(answer)


# A caller turn that only says hello (a line glitch, a "hello?" before answering) is not their answer.
_HELLO_ONLY_WORDS = frozenset({"hello", "helo", "hallo", "hlo", "हेलो", "हैलो", "हलो", "sir", "madam", "mam"})
_NEGATION_RE = re.compile(r"\b(?:no|nahi|nahin|nhi|na|mat)\b|" + _dv("नहीं", "ना", "नही", "मत"), re.IGNORECASE)


def _next_caller_answer(turns: List[Dict[str, Any]], offer: int) -> Optional[str]:
    for t in turns[offer + 1:]:
        if t["role"] != "user":
            continue
        words = [w for w in _norm_quote(t["text"]).split()]
        if words and all(w in _HELLO_ONLY_WORDS for w in words):
            continue
        return t["text"]
    return None


def _is_read_back(turns: List[Dict[str, Any]], i: int) -> bool:
    """The assistant repeating a slot the caller just accepted or named, to check it ("Thursday 3 PM, right?")."""
    prev = next((turns[j] for j in range(i - 1, -1, -1) if turns[j]["role"] == "user"), None)
    return prev is not None and _caller_accepts_slot(prev["text"])


def _caller_confirms(text: str) -> bool:
    """A yes to a read-back: also "ji", "ok", "theek hai", as long as there is no no, busy or later."""
    if not text or _NOT_NOW_RE.search(text) or _NEGATION_RE.search(text):
        return False
    words = [w.strip(_WORD_STRIP) for w in text.casefold().split()]
    return any(w in _BARE_ACK_WORDS or w in _SLOT_YES_WORDS for w in words if w)


# The assistant saying a slot is now booked ("book ho gaya", "kar diya"): a confirmation, not a new offer.
_BOOKED_RE = re.compile(
    r"\b(?:book(?:ed)?\s+(?:ho\s+gaya|ho\s+gayi|kar\s+diya|kar\s+di|hai)|booked|confirm(?:ed)?\s+(?:ho\s+gaya|kar\s+diya)|"
    r"rakh\s+diya|fix\s+(?:ho\s+gaya|kar\s+diya)|done)\b|"
    + _dv("बुक हो गया", "बुक हो गई", "बुक कर दिया", "कन्फर्म हो गया", "कन्फर्म कर दिया", "रख दिया", "फिक्स कर दिया"),
    re.IGNORECASE)


def _is_slot_offer(turns: List[Dict[str, Any]], i: int) -> bool:
    """An assistant turn that puts a day/time to the caller and waits for their answer: a proposal or a
    read-back. A statement right after the caller accepted a slot ("Done, Thursday 3 baje book ho gaya")
    only confirms it and is not a new offer, so it never needs another yes (G4), even when it ends on an
    unrelated question ("... book ho gaya. Kuch aur poochna hai?")."""
    t = turns[i]
    if t["role"] != "assistant" or not _SLOT_RE.search(t["text"]):
        return False
    accepted_before = _is_read_back(turns, i)
    if accepted_before and _BOOKED_RE.search(t["text"]):
        return False
    if "?" in t["text"]:
        return True
    return not accepted_before


def _norm_quote(text: str) -> str:
    return " ".join(w.strip(_WORD_STRIP) for w in str(text or "").casefold().split() if w.strip(_WORD_STRIP))


def _quoted_yes_found(analysis: Dict[str, Any], outcome: CallOutcome) -> bool:
    """G5: the analyser quoted the caller's agreement: a lone yes word that was the caller's whole answer to
    the offered time, or two or more words found word for word in one CALLER turn (or two in a row, when the yes spans them), and that text accepts a slot (a clear yes or
    a time, no busy or later words)."""
    # The transcript itself shows the caller accepting the time the assistant offered: that is the proof,
    # whether or not the analyser's quote matches it word for word ("3 baje" for "teen baje").
    if _offer_accepted(outcome) is True:
        return True
    quote = _norm_quote(analysis.get("meetingAgreementQuote"))
    if not quote:
        return False
    if len(quote.split()) < 2:
        # A one-word yes ("हाँ", "haan", "yes") is proof only as the caller's whole answer, right after
        # the assistant put a day or time to them: a Hindi caller often says just "हाँ" to the slot.
        return quote in _SLOT_YES_WORDS and _single_yes_to_offer(quote, outcome)
    said = [str(t["text"]) for t in outcome.transcript if t.get("role") == "user" and t.get("text")]
    candidates = said + [said[k] + " " + said[k + 1] for k in range(len(said) - 1)]
    for text in candidates:
        if f" {quote} " in f" {_norm_quote(text)} " and _caller_accepts_slot(text):
            return True
    return False


def _single_yes_to_offer(word: str, outcome: CallOutcome) -> bool:
    """A caller turn that is just this yes word (punctuation and "ji" allowed), answering the assistant's
    slot offer just before it."""
    turns = [{"role": t.get("role"), "text": str(t.get("text") or "")} for t in outcome.transcript
             if t.get("text")]
    for i, t in enumerate(turns):
        if t["role"] != "user":
            continue
        words = [w for w in _norm_quote(t["text"]).split() if w not in ("ji", "jee", "जी")]
        if words != [word] or not _caller_accepts_slot(t["text"]):
            continue
        prev = next((j for j in range(i - 1, -1, -1) if turns[j]["role"] == "assistant"), None)
        if prev is not None and _is_slot_offer(turns, prev):
            return True
    return False


def _interest_label(dispositions: List[str]) -> Optional[str]:
    """The agent's own label for interest without a booking (Demo_Interested before Interested)."""
    norm = [(d, _norm_label(d)) for d in dispositions or []]
    for d, n in norm:
        if "interest" in n and "demo" in n and "not" not in n:
            return d
    for d, n in norm:
        if "interest" in n and "not" not in n and "un" not in n[:2]:
            return d
    return None


def _require_quoted_yes(analysis: Dict[str, Any], outcome: CallOutcome, dispositions: List[str]) -> None:
    """G5: no booking without proof of yes. A meeting or a booking-shaped label stands only when the
    caller's own words agreeing to that day and time are quoted and found. Otherwise the meeting fields
    are cleared and the call is logged as interest in a demo (the agent's interest label when it has
    one), so a counsellor follows it up instead of a calendar entry nobody agreed to."""
    corr = outcome.corr
    try:
        label = str(analysis.get("disposition") or "")
        booking_label = bool(label) and any(h in _norm_label(label) for h in _BOOKING_LABEL_HINTS) \
            and "interest" not in _norm_label(label)
        if not (analysis.get("meetingRequested") or booking_label):
            return
        if _quoted_yes_found(analysis, outcome):
            # G3: one call is a meeting OR a call-back, never both.
            analysis["callbackRequested"] = False
            return
        logger.warning("report: no quoted yes for the meeting (quote %r) — logging demo interest, "
                       "not a booking corr=%s", analysis.get("meetingAgreementQuote"), corr)
        analysis["meetingRequested"] = False
        analysis["meetingDatetimeIso"] = None
        analysis["demoInterest"] = True
        if booking_label:
            analysis["disposition"] = _interest_label(dispositions) or _INSUFFICIENT
            analysis["dispositionDowngradedFrom"] = label
    except Exception:
        logger.exception("report: proof-of-yes check failed corr=%s", corr)


def _drop_unanswered_proposal(analysis: Dict[str, Any], outcome: CallOutcome) -> None:
    """Refuse a meeting the caller never answered — label AND auto-book fields.

    The fields are cleared whatever the label: admin_core books and raises the
    "demo agreed" alert off meetingRequested + meetingDatetimeIso alone, so an
    "Interested" call carrying the bot's own proposal would still have produced
    a calendar entry nobody agreed to. A booking-shaped label degrades the same
    way _drop_unevidenced_booking does, to the retry-safe sentinel (and to a
    human when the caller engaged — admin_core's engaged_unjudged branch).
    """
    corr = outcome.corr
    try:
        if not (analysis.get("meetingRequested") or analysis.get("meetingDatetimeIso")
                or any(h in _norm_label(analysis.get("disposition") or "")
                       for h in _BOOKING_LABEL_HINTS)):
            return
        if not _proposal_unanswered(outcome):
            return
        label = str(analysis.get("disposition") or "")
        if label and any(h in _norm_label(label) for h in _BOOKING_LABEL_HINTS):
            logger.warning("report: %r rests on a time only the assistant proposed — the "
                           "caller never accepted it; degrading to %s corr=%s",
                           label, _INSUFFICIENT, corr)
            analysis["disposition"] = _INSUFFICIENT
            analysis["dispositionDowngradedFrom"] = label
        elif analysis.get("meetingRequested"):
            logger.warning("report: meeting time %r was only proposed by the assistant — "
                           "not booking it corr=%s", analysis.get("meetingDatetimeIso"), corr)
        analysis["meetingRequested"] = False
        analysis["meetingDatetimeIso"] = None
    except Exception:
        logger.exception("report: unanswered-proposal check failed corr=%s", corr)


# ── "Interested" the caller never showed ─────────────────────────────────────
# admin_core reads any label containing "interested" (and nothing negated or
# booking-shaped, EngagementCallOutcomeService.verdict) as a hot lead: a CRM
# follow-up due now and a team alert "please call them while they are interested".
# The analyser was given no definition of interest, so a caller who listened, asked
# who was calling, or said they were busy came back Interested.
#
# Measured on the caller's words, one-sided like the booking guards: any sign of
# interest keeps the label; only a refusal, or a thin call with no such sign, loses
# it — to the retry-safe sentinel (admin_core sends an engaged caller to a human).
# A long call with no keyword is left to the model: a prospect describing their
# business at length is a lead even without saying "price".
_INTEREST_RE = re.compile(
    r"\b(?:price|pricing|prices|fee|fees|cost|costs|charges?|kitna|kitne|kitni|rupees?|"
    r"discount|emi|course|courses|batch|batches|classes|demo|trial|admission|syllabus|"
    r"timings?|duration|details?|info|information|brochure|interested|chahiye|want|"
    r"need|join|enrol|enroll|register|whatsapp|send|bhej\w*|share|bata\w*|samjha\w*|"
    r"explain|tell\s+me|how\s+much|how\s+does|kaise|online|offline|location|address|"
    r"certificate|placement)\b|"
    + _dv("कितना", "कितने", "कितनी", "फीस", "कोर्स", "डेमो", "एडमिशन", "बैच", "चाहिए",
          "जानकारी", "डिटेल", "डिटेल्स", "व्हाट्सएप")
    + r"|(?<![ऀ-ॿ])(?:बता|भेज|समझा)",
    re.IGNORECASE)
# A plain refusal. Removed from the text BEFORE the interest search, so "not
# interested" / "nahi chahiye" / "don't send" never count as interest.
_REFUSAL_RE = re.compile(
    r"\bnot\s+interested\b|\bno\s+interest\b|\binterest(?:ed)?\s+nahi\w*|"
    r"\bnah(?:i|in|ee)\s+chahiye\b|\bnai\s+chahiye\b|\bno\s+need\b|"
    r"\b(?:don'?t|do\s+not)\s+(?:need|want|call|send)\b|\bcall\s+mat\b|"
    r"\bmat\s+(?:karo|karna|kijiye|bhejo)\b|\bzaro?o?rat\s+nahi\w*|\bneed\s+nahi\b|"
    r"\bwrong\s+number\b|\bgalat\s+number\b|\bnot\s+required\b|"
    r"\balready\s+(?:joined|enrolled|taken|done|bought)\b|"
    r"नहीं\s*चाहिए|ज़?ज?रूरत\s*नहीं|इंटरेस्टेड\s*नहीं|इंटरेस्ट\s*नहीं|कॉल\s*मत|गलत\s*नंबर",
    re.IGNORECASE)
# Busy / later: not a refusal and not interest. Removed before the interest search
# ("class mein hoon" is not a question about classes) and from the thin count.
_BUSY_RE = re.compile(
    r"\bbusy\b|\bbaad\s+m(?:e|ein)\b|\blater\b|\babhi\s+nah(?:i|in)\b|\bdriving\b|"
    r"\b(?:meeting|class|office|kaam)\s+m(?:e|ein)\b|बाद\s*में|अभी\s*नहीं|बिज़?ी",
    re.IGNORECASE)
# Asking who is calling is not interest in what they are calling about.
_IDENTITY_RE = re.compile(
    r"\bwho\s+(?:is\s+this|are\s+you|is\s+calling|is\s+speaking)\b|"
    r"\bwhere\s+(?:are\s+you\s+)?(?:calling\s+)?from\b|\bwhich\s+company\b|"
    r"\bka?(?:u|o)n\s+(?:bol\s+raha|bol\s+rahe|bol\s+rahi|hai|ho)\w*|\bka?(?:u|o)n\b|"
    r"\bkaha?n?\s+se\b|\bkidhar\s+se\b|\bkya\s+naam\b|कौन|कहा[ँं]?\s*से",
    re.IGNORECASE)
# Words that carry nothing once greetings, "ok", "who is this" and busy talk are out:
# "abhi main busy hoon, baad mein call karna" leaves only these. ANY other word — even
# a one-word answer like "CBSE" to "which board?" — is the caller engaging, and keeps
# the label: this guard only removes Interested where the caller said nothing at all.
_FILLER_WORDS = frozenset({
    "hai", "hain", "ho", "hoon", "hu", "hun", "main", "mai", "me", "mein", "raha", "rahe",
    "rahi", "kar", "karo", "karna", "karenge", "karunga", "call", "phone", "abhi", "toh",
    "to", "na", "kya", "thank", "thanks", "you", "i", "am", "is", "it", "this", "that",
    "the", "a", "no", "bye", "sorry", "wait", "ek", "minute", "second", "bhai", "are",
    "aap", "ap", "baat", "my", "please", "and", "what", "huh", "nahi", "nahin",
    "है", "हैं", "हो", "हूँ", "हूं", "मैं", "में", "रहा", "रहे", "रही", "बोल", "कर", "करो",
    "करना", "अभी", "तो", "क्या", "कॉल", "फोन", "धन्यवाद", "आप", "बात", "नहीं",
})
_THIN_CALLER_WORDS = 0


def _is_interest_label(label: str) -> bool:
    """Mirror of admin_core EngagementCallOutcomeService.verdict == INTERESTED."""
    d = _norm_label(label)
    if not d or "interested" not in d:
        return False
    if re.search(r"notinterested|wrongnumber|notrelevant|donotcall|wrongperson", d):
        return False
    if re.search(r"not|cancel|declin|reject|noshow|lost|uninterest", d):
        return False
    # admin_core reads interest first now: "Demo_Interested" is interest, not a booking (G7).
    return True


def _interest_evidence(outcome: CallOutcome) -> tuple:
    """(interest shown, refused, content words left) from the caller's own turns."""
    text = " ".join(_caller_turns(outcome)).casefold()
    refused = bool(_REFUSAL_RE.search(text))
    rest = _REFUSAL_RE.sub(" ", text)
    rest = _BUSY_RE.sub(" ", rest)
    interest = bool(_INTEREST_RE.search(rest))
    rest = _IDENTITY_RE.sub(" ", rest)
    # "kal call karna" / "shaam ko" is WHEN to call back (a callback, rule 5), not
    # interest; an agreed meeting time already returned early in the caller.
    rest = _TIME_WORD_RE.sub(" ", rest)
    words =[w.strip(_WORD_STRIP) for w in rest.split()]
    content = [w for w in words if w and w not in _GREETING_WORDS
               and w not in _AFFIRMATIVE_WORDS and w not in _FILLER_WORDS]
    return interest, refused, len(content)


def _drop_unevidenced_interest(analysis: Dict[str, Any], outcome: CallOutcome) -> None:
    """Refuse an interested-type label the caller's words do not support."""
    corr = outcome.corr
    try:
        label = str(analysis.get("disposition") or "")
        if not _is_interest_label(label):
            return
        if analysis.get("meetingRequested") and analysis.get("meetingDatetimeIso"):
            return                   # an agreed meeting survived both booking guards
        interest, refused, content = _interest_evidence(outcome)
        if interest:
            return
        if not refused and content > _THIN_CALLER_WORDS:
            return
        why = ("the caller refused" if refused else
               f"the caller said nothing showing interest ({content} content words)")
        logger.warning("report: %r but %s — degrading to %s corr=%s",
                       label, why, _INSUFFICIENT, corr)
        analysis["disposition"] = _INSUFFICIENT
        analysis["dispositionDowngradedFrom"] = label
    except Exception:
        logger.exception("report: interest-evidence check failed corr=%s", corr)


# Callback-type labels, best first. "callback" outranks a generic follow-up because
# admin_core treats any label containing it as an explicit call-back instruction
# (AiCallOutcomeClassifier.isExplicitCallback) — the precise meaning we have.
_CALLBACK_LABEL_HINTS = ("callback", "callagain", "calllater", "followup")


def _callback_disposition(dispositions: List[str]) -> Optional[str]:
    for hint in _CALLBACK_LABEL_HINTS:
        for d in dispositions or []:
            if hint in _norm_label(d):
                return d
    return None


def _promote_callback(analysis: Dict[str, Any], outcome: CallOutcome,
                      dispositions: List[str]) -> None:
    """A caller who asked to be called back is not a failed call.

    Call 66e34cec (2026-11-19, 104 s): "I'll revert back… you can call on the same
    number", "Tomorrow. Evening." — callbackRequested=true, and AiCallFollowThrough
    correctly queued the AI callback, but the label was Incomplete, so the CRM and
    every report counted a warm lead next to the hello-only pickups.

    Only ever replaces the "no conclusion" sentinel, and only with a label the
    agent itself defines — never a decisive label, never an invented one. A call
    the answering machine took (machine greeting, no person after it) is not a
    callback whatever the analyser thought: "please call back later" is the
    recording, and the flag is cleared so no follow-up is raised for it.
    """
    corr = outcome.corr
    try:
        if not analysis.get("callbackRequested"):
            return
        if _machine_markers(outcome) and _person_turns(outcome) == 0:
            logger.info("report: callback reported on a machine-only call — clearing corr=%s", corr)
            analysis["callbackRequested"] = False
            analysis["callbackTimeText"] = None
            return
        if analysis.get("disposition") != _INSUFFICIENT:
            return
        label = _callback_disposition(dispositions)
        if not label:
            return
        logger.info("report: caller asked for a callback — %s instead of %s corr=%s",
                    label, _INSUFFICIENT, corr)
        analysis["disposition"] = label
    except Exception:
        logger.exception("report: callback promotion failed corr=%s", corr)


# ── A real answer the model filed as "no conclusion" ─────────────────────────
# One agent, 18-24 Dec 2026. In one week 1,368 calls ended with the assistant telling
# the caller "our admission counsellor will call you" and were filed Incomplete — so
# nobody did. Two independent readers judged 700 of that week's calls against the
# institute's own rules: about half of those 1,368 callers had said in their own
# words that they want admission, or had said yes and then talked about the student
# or about when the family will decide; the other half had only said "हाँ". The same
# readers found a real refusal in four of ten Incomplete calls that contain a short
# "no", and the caller wanting admission in one of twelve.
#
# So neither "a counsellor was promised" nor "the caller said no" can decide a label
# on its own. Both rules below ask for the two things together — what the ASSISTANT
# did, and plain words from the CALLER — and both keep to the terms of
# _promote_callback: only the "no conclusion" sentinel is ever replaced, only by a
# label the agent's own script defines, and anything unclear is left alone.
#
# Measured on calls the rules were not written from: the interest rule was right on
# 82-88% of the calls it moved and found 70% of the callers the readers called
# interested (today's Interested_No_Course labels scored 62% with the same readers);
# the refusal rule was right on 20 of 21. Without the assistant's promise the same
# caller words were right less than half the time — "कहाँ admission लेना है?" is a
# question, and speech recognition also hears our own voice as the caller — which is
# why the promise is not optional. Those figures are from the first version; both rules
# have been tightened since and must be measured again. The refusal rule therefore only
# watches until its dispositionWouldBe has been counted on real calls.

# Devanagari LETTERS and signs only. _DV above also treats the danda as a letter, so
# a word followed by "।" — how Sarvam ends almost every final — never matches there.
_HI_LETTER = "[ऀ-ॣॱ-ॿ]"


def _hi(*words: str) -> str:
    return "(?<!" + _HI_LETTER + ")(?:" + "|".join(words) + ")(?!" + _HI_LETTER + ")"


# Every "no" speech recognition writes, in both scripts.
_NO_FORMS = ("नहीं", "नही", "नहीँ", "नहि", "नहिं", "नाहीं", "नाही", "नइखे")
_NO = "(?:" + _hi(*_NO_FORMS) + r"|\bnah(?:i|in|ii|ee|een)\b|\bnai\b)"
_NO_WORDS = frozenset(_NO_FORMS) | {"no", "nope", "नो", "nahi", "nahin", "nahii", "nahee", "naheen",
                                    "nai"}
_NEGATIONS = _NO_WORDS | {"मत", "नै", "not", "mat", "dont", "never"}
# "ना" / "न" negate only BEFORE the verb; after it they are the Bihar tag ("लेना है ना").
_PRE_NEGATIONS = _NEGATIONS | {"ना", "न"}
_QUESTION_WORDS = frozenset({
    "क्या", "कौन", "कौनसा", "कौनसी", "किस", "किसको", "किसे", "किसका", "काहे", "क्यों", "कैसे",
    "कैसा", "कहाँ", "कहां", "कितना", "कितने", "कितनी", "कब",
    "kya", "kab", "kaun", "kon", "kis", "kyun", "kyon", "kyu", "kaise", "kahan", "kitna", "kitni",
    "what", "when", "who", "why", "how", "which", "where"})
_YES_WORDS = frozenset({"हाँ", "हां", "हा", "जी", "yes", "yeah", "haan", "han", "ha", "ji",
                        "बिल्कुल", "हौ", "हो"})
_YES_PADDING = frozenset({"हम्म", "हूँ", "हूं", "ठीक", "अच्छा", "है", "sir", "madam", "मैडम",
                          "सर", "ma'am"})

# ── the subjects a caller or the assistant can be talking about ──────────────
_COURSE_WORDS = {
    "bba": "bba", "बीबीए": "bba", "bca": "bca", "बीसीए": "bca",
    "b.tech": "btech", "btech": "btech", "tech": "btech", "बीटेक": "btech", "बी.टेक": "btech",
    "engineering": "btech", "इंजीनियरिंग": "btech",
    "polytechnic": "poly", "पॉलिटेक्निक": "poly", "पॉलीटेक्निक": "poly", "diploma": "poly",
    "डिप्लोमा": "poly", "computer": "computer", "कंप्यूटर": "computer", "iti": "iti", "आईटीआई": "iti",
    "mba": "mba", "mca": "mca", "bsc": "bsc", "b.sc": "bsc", "ba": "ba", "b.a": "ba", "b.com": "bcom",
    "bcom": "bcom", "b.ed": "bed", "nursing": "nursing", "नर्सिंग": "nursing"}
_ADMISSION_WORDS = frozenset({"admission", "admissions", "एडमिशन", "दाखिला", "दाख़िला", "नामांकन",
                              "dakhila"})
# What a wish must be about ("करना है" / "चाहिए" / "chahiye" / "want to" say nothing alone).
_STUDY_WORDS = _ADMISSION_WORDS | frozenset(_COURSE_WORDS) | frozenset({
    "पढ़ाई", "padhai", "study", "studies", "course", "कोर्स", "college", "कॉलेज", "degree",
    "graduation", "नाम", "यही", "वही"})
# … and what it is about when it is not admission: a job, money, information, talking.
_OTHER_SUBJECTS = frozenset({
    "job", "जॉब", "नौकरी", "naukri", "naukari", "काम", "kaam", "role", "salary", "teach", "teaching",
    "loan", "लोन", "card", "कार्ड", "पैसा", "पैसे", "money", "scholarship", "hostel", "हॉस्टल", "room",
    "fee", "fees", "फीस", "certificate", "जानकारी", "jankari", "jaankari", "information", "info",
    "detail", "details", "डिटेल", "डिटेल्स", "brochure", "link", "number", "नंबर", "help", "मदद",
    "cancel", "कैंसल", "कैंसिल", "रद्द", "बात", "बताना", "पूछना", "जानना", "know", "ask", "talk", "speak", "say", "tell", "call"})

# ── the caller wants it ──────────────────────────────────────────────────────
# What the caller says they will do or want done: take it, get it done for someone,
# study. Followed by "है / चाहते हैं / था / पड़ेगा", or said as a plain future.
_WANT_TAKE_RE = re.compile(
    _hi("लेना", "लेनी", "लेने", "कराना", "करवाना", "कराने", "करवाने", "दिलाना", "दिलवाना",
        "पढ़ना", "पढ़ने", "पढ़ाना", "पढ़वाना", "लिखवाना", "लिखाना")
    + r"\s+(?:तो\s+|ही\s+|भी\s+)?"
    + _hi("है", "हैं", "हई", "था", "थी", "थे", "चाहते", "चाहता", "चाहती", "चाहेंगे", "चाहूंगा",
          "चाहूँगा", "चाहूंगी", "चाहूँगी", "पड़ेगा")
    + r"|\b(?:lena|padhna)\s+(?:hai|hain|chah(?:te|ta|ti))\b", re.IGNORECASE)
# "करना है" needs its object: "revert करना है" and "बात करना है" are not this.
_WANT_DO_RE = re.compile(
    _hi("करना", "करनी", "करने") + r"\s+(?:तो\s+|ही\s+|भी\s+)?"
    + _hi("है", "हैं", "हई", "था", "चाहते", "चाहता", "चाहती", "चाहेंगे")
    + r"|\bkar(?:a|wa|va)?na\s+(?:hai|hain|chah(?:te|ta|ti))\b", re.IGNORECASE)
_WANT_FUTURE_RE = re.compile(
    _hi("लेंगे", "लेंगी", "लूंगा", "लूँगा", "लूंगी", "लूँगी", "कराएंगे", "कराएँगे", "करवाएंगे",
        "करवाएँगे", "दिलाएंगे", "दिलाएँगे", "दिलवाएंगे", "लेब", "लेबे", "लेबई", "लेबो", "पढ़ब",
        "करवाइब", "लिखवाइब")
    + "|" + _hi("लेवे", "लेबे", "करे", "पढ़े", "करावे", "करवावे", "लिखावे", "लिखवावे")
    + r"\s+के\s+" + _hi("बा", "बाटे", "बाड़े", "हई", "है", "चाही", "चाहीं", "पड़ी"))
_WANT_NEED_RE = re.compile(
    _hi("चाहिए", "चाही", "चाहीं", "चाहिये") + r"|\bcha(?:hiye|hie|iye|ahiye)\b|\bchah(?:te|ta|ti)\b|"
    r"\bi\s+want\b|\bwant\s+to\b|\blike\s+to\b", re.IGNORECASE)
_INTERESTED_RE = re.compile(_hi("इच्छुक") + r"|\binterested\b", re.IGNORECASE)
# Asking US to get it done: "admission करवा दीजिए", "admission दिला दो बच्ची का".
_WANT_DONE_RE = re.compile(
    _hi("करवा", "करा", "दिला", "दिलवा") + r"\s+" + _hi("दीजिए", "दीजिये", "दीजिएगा", "दो", "दें")
    + r"|\b(?:kar[ao]?wa|kara|dila|dilwa)\s+(?:dijiye|dijie|dijiyega|do|den)\b", re.IGNORECASE)
# "I would like to join (your college)". Not "join the army": what is joined is ours or unsaid.
_WANT_JOIN_RE = re.compile(
    r"\b(?:want|like)\s+to\s+join(?=\s*(?:[.,!।]|$|(?:please|sir|madam|ma'am)\b|"
    r"(?:(?:the|your|this|a|any)\s+)?(?:college|course|class|institute|admission|b\.?\s?tech|bba|bca|"
    r"polytechnic)\b))", re.IGNORECASE)
# (pattern, must it name the study itself?). "लेना है" is an answer to our question as it
# stands (but see _takes_something_else); "करना है" and "चाहिए" are said about anything.
_WANT_RULES = ((_WANT_TAKE_RE, False), (_WANT_DO_RE, True), (_WANT_FUTURE_RE, False),
               (_WANT_NEED_RE, True), (_WANT_DONE_RE, True), (_WANT_JOIN_RE, False), (_INTERESTED_RE, False))
# In "दवा लेना है" the word before the verb is what they take. These are not such a word:
# who takes it, and how or when. (Family and time words are read by their own patterns.)
_TAKERS_AND_TIMES = _YES_WORDS | _YES_PADDING | frozenset({
    "hello", "हेलो", "हैलो", "नमस्ते",
    "मुझे", "मुझको", "मैं", "हम", "हमें", "हमको", "आप", "उसको", "उसे", "इसको", "इसे", "उनको", "उन्हें", "मेरे",
    "मेरी", "मेरा", "हमारे", "हमारी", "अपने", "खुद", "जरूर", "ज़रूर", "पक्का", "जल्दी", "अब", "यहीं", "यहाँ",
    "यहां", "वहीं", "लेकिन", "पर", "मगर", "mujhe", "mujhko", "main", "mai", "hum", "hume", "hame", "humko",
    "usko", "use", "unko", "mere", "meri", "apne", "zaroor", "jaldi", "ab", "yahan"})
_POSTPOSITIONS = frozenset({"को", "के", "का", "की", "में", "से", "पर", "तक", "लिए", "बाद", "करके",
                            "देकर", "होकर", "ko", "ke", "ka",
                            "ki", "me", "mein", "se", "par", "liye", "baad"})
_PARTICLES = frozenset({"तो", "ही", "भी", "to", "toh", "hi", "bhi"})
_PAST_WORDS = frozenset({"था", "थी", "थे"})
# "देख लेंगे" (we will see) borrows the verb "take" and wants nothing.
_NOT_TAKING = frozenset({"देख", "सोच", "पूछ", "समझ", "जान", "सुन", "बता", "मिल", "कर"})

# ── the caller refuses ───────────────────────────────────────────────────────
_REFUSED_VERB = (_hi("चाहिए", "चाहिये", "चाही", "लेना", "लेनी", "करना", "करनी", "कराना", "करानी",
                     "करवाना", "करवानी", "पढ़ना", "पढ़ाना", "दिलाना", "दिलवाना", "लिखवाना")
                 + r"|\b(?:cha(?:hiye|hie|iye|ahiye)|leni|lena|kar(?:a|wa|va)?n[ai]|padh(?:a)?na)\b")
_INTEREST_WORD = (r"(?:\binterest(?:ed)?\b|"
                  + _hi("इंटरेस्ट", "इंटरेस्टेड", "इंट्रेस्ट", "इंट्रेस्टेड", "इन्टरेस्ट", "इन्टरेस्टेड", "रुचि",
                        "दिलचस्पी", "इच्छुक", "इच्छा") + ")")
_PHONE = r"(?:\b(?:call|phone)\b|" + _hi("कॉल", "फोन", "फ़ोन") + ")"
_DO_IT = (r"(?:" + _hi("करना", "करो", "करिए", "करिएगा", "करें", "कीजिए", "कीजिएगा", r"किया\s+कर\S*")
          + r"|\b(?:kar(?:na|o|iye|iyega|en)|kijiye|kijiyega)\b)")
# "call मत करना" with its verb: "call मत काटिए" is the opposite. "परेशान मत कीजिए" (do not
# bother me) is the same request; "परेशान मत होइए" (do not worry) is a kindness.
_BOTHER = r"(?:\b(?:disturb|par[ei]?shaan|par[ei]?shan)\b|" + _hi("परेशान", "डिस्टर्ब") + ")"
_NO_CALLS_RE = re.compile(
    "(?:" + _PHONE + "|" + _BOTHER + r")\s+(?:" + _hi("मत", "ना", "न") + r"|\b(?:mat|na)\b|" + _NO + r")\s+" + _DO_IT
    + r"|\b(?:don'?t|do\s+not)\s+(?:call|phone|disturb)\b", re.IGNORECASE)
_NO_INTEREST_RE = re.compile(
    "(?:" + _hi("मेरा", "मेरी", "हमारा", "हमारी") + r"\s+(?=" + _INTEREST_WORD + r")|\b(?:mera|meri|hamara)\s+)?(?:"
    r"\bnot\s+(?:at\s+all\s+)?interested\b|\bno\s+interest\b|" + _hi(r"नॉट\s+इंटरेस्टेड") + "|"
    + _INTEREST_WORD + r"\s+(?:बिल्कुल\s+|bilkul\s+|ही\s+|भी\s+|hi\s+)?" + _NO + "|"
    + _NO + r"\s+(?:है\s+|hai\s+)?" + _INTEREST_WORD + ")", re.IGNORECASE)
_REFUSAL_PHRASE_RE = re.compile(
    _NO_CALLS_RE.pattern + "|" + _NO_INTEREST_RE.pattern + "|"
    + _NO + r"\s+(?:तो\s+|भी\s+|ही\s+)?(?:" + _REFUSED_VERB + "|"
    + _hi("चाहते", "चाहता", "चाहती", "चाहेंगे", "लेंगे", "लूंगा", "लूँगा", "कराएंगे", "करवाएंगे")
    + r"|\b(?:chah(?:te|ta|ti)|lenge)\b)"
    # "लेना है नहीं", but not "लेना है नहीं तो …" ("I must take it, or else …")
    + "|(?:" + _REFUSED_VERB + r")\s+(?:ही\s+|भी\s+|है\s+|hai\s+)?" + _NO + r"(?!\s+(?:तो|to)\s)|"
    + "(?:" + _hi("ज़रूरत", "जरूरत") + r"|\b[zj]aro?o?rat\b)\s+(?:ही\s+)?" + _NO + "|"
    + _hi(r"रहने\s+(?:दीजिए|दीजिएगा|दो|दें|दीजिये)") + "|"
    + r"\brehne\s+(?:do|dijiye|dijie|de)\b|"
    + r"\b(?:don'?t|do\s+not)\s+(?:want|need)\b|\bno\s+need\b|\bnot\s+(?:required|needed)\b",
    re.IGNORECASE)
# Not a refusal: the number or the person is wrong, and that has its own label. It only
# cancels interest evidence.
_WRONG_NUMBER_RE = re.compile(r"(?:\bwrong|\bgalat|रॉन्ग|रॉंग|गलत|ग़लत)\s*(?:number|person|नंबर|नम्बर)",
                              re.IGNORECASE)
# The only words that may stand beside a refusal phrase for it to be a refusal of the
# OFFER beyond doubt. Any other word may be the thing refused ("loan नहीं लेना है", "BCA
# नहीं चाहिए"), a part of a list ("इसमें से कोई नहीं", "ये वाला नहीं") or the person who is not
# going ("मेरा नहीं करवाना"). "तो" is left out too: "मुझे तो नहीं लेना है" goes on "… but he does".
_REFUSAL_COMPANY = _NO_WORDS | _ADMISSION_WORDS | frozenset({
    "ना", "न", "जी", "ji", "sir", "madam", "mam", "ma'am", "मैडम", "सर", "भाई", "भैया", "bhai", "bhaiya",
    "मुझे", "मुझको", "मैं", "हम", "हमें", "हमको", "आप", "को", "का", "की", "के", "में", "है", "हैं", "हूँ", "हूं",
    "ही", "भी", "अब", "बस", "ठीक", "अच्छा", "बिल्कुल", "दोबारा", "धन्यवाद", "सॉरी", "प्लीज", "प्लीज़",
    "mujhe", "mujhko", "main", "mai", "hum", "ham", "hume", "hame", "hamein", "humko", "aap", "ko", "ka",
    "ki", "ke", "me", "mein", "hai", "hain", "hoon", "hun", "hu", "bhi", "hi", "ab", "bas", "bilkul",
    "i", "i'm", "am", "we", "it", "to", "take", "get", "again", "anymore", "please", "sorry", "thank",
    "thanks", "you", "ok", "okay"})
# … and beside what the refusal itself names. "college" says nothing new next to "admission".
_NAMED_COMPANY = frozenset({"college", "कॉलेज", "पढ़ाई", "padhai", "in", "a", "the"})
_CALLS_COMPANY = frozenset({"call", "कॉल", "फोन", "फ़ोन", "phone"})
_STUDYING_WORDS = frozenset({"पढ़ना", "पढ़नी", "पढ़ाई", "padhna", "padhai", "study", "studies"})
# Words that may stand beside a bare "नहीं" without making it anything but a no. No "हम",
# "मैं", "मुझे": with no verb, "हम नहीं" is "not ME".
_BARE_NO_COMPANY = _NO_WORDS | frozenset({
    "ना", "न", "जी", "ji", "sir", "madam", "mam", "ma'am", "मैडम", "सर", "भाई", "भैया",
    "बस", "धन्यवाद", "thank", "thanks", "you", "sorry", "सॉरी"})
_HELLO_WORDS = frozenset({"hello", "हेलो", "हैलो", "नमस्ते", "नमस्कार", "प्रणाम", "hi", "hey", "namaste",
                          "namaskar"})
# What each kind of refusal is called in the report's watch-only note.
_REFUSAL_RULES = {
    "bare": "a bare no to the offer question",
    "plain": "a refusal, with no object, of the offer question",
    "named": "a refusal that names admission or studying",
    "calls": "asked for no more calls"}

# ── the caller puts it off ───────────────────────────────────────────────────
# In time, or because they are busy: an enquiry or a callback, never a refusal.
_LATER_RE = re.compile(
    _BUSY_RE.pattern + r"|\b(?:tomorrow|tonight|evening|morning|next|after|soon|not\s+now|week|month|"
    r"year|exams?|results?|kal|shaam|sham|subah|baad|agle|agli|saal|phir\s+kabhi)\b|"
    + _hi("कल", "परसों", "शाम", "सुबह", "दोपहर", "रात", "साल", "महीने", "महीना", "हफ्ते", "अगले",
          "अगली", "अगला", "बाद", r"थोड़ी\s+देर", "परीक्षा", "एग्जाम", "रिजल्ट", "रिज़ल्ट", "बिजी", "बिज़ी",
          "ड्यूटी", r"फिर\s+कभी", r"फिर\s+(?:call|कॉल|फोन|बात)")
    + r"|(?:\btime\b|" + _hi("टाइम", "समय") + r")\s+(?:अभी\s+)?" + _NO, re.IGNORECASE)
_TODAY_RE = re.compile(_hi("अभी", "आज") + r"|\b(?:abhi|aaj|now|today)\b", re.IGNORECASE)
# "call कीजिएगा", "call me": asking to be rung (not "call मत करना" or "don't call me").
_RING_ME_RE = re.compile(
    "(?<!मत )(?<!don't )(?<!dont )(?<!not )" + _PHONE + r"\s+(?:back\b|me\b|" + _DO_IT + "|" + _hi(r"कर\s+ली\S*", r"कर\s+लेना", r"कर\s+दी\S*")
    + ")", re.IGNORECASE)
# How and when the family will decide. Not "आप पूछ रही हैं" / "पूछिए", which are about us.
_DECIDING_RE = re.compile(
    r"\bpo?u?o?chh?(?:na|ke|kar|kr|enge|unga|ungi|oonga)?\b(?!\s+rah)|\bsoch(?:na|ke|kar|kr|enge|unga|ungi|te)?\b|"
    r"\bbata(?:a?unga|a?ungi|oonga|enge|yenge|ega|egi)\b|\bbata\s+(?:denge|dunga|dungi)\b|"
    +     _hi(r"पूछ(?!\s+रह|िए|िये|ो)\S*", r"बतिया\S*", r"सोच\S*", "decide", "तय",
        "बता(?:एंगे|एँगे|ऊँगी|ऊंगी|ऊंगा|ऊँगा|वेंगे|एगा|एगी)", r"बता\s+देंगे", "बोलेगा", "बोलेगी",
        "जानेगा", "जानेगी", "मर्जी", "मर्ज़ी"), re.IGNORECASE)
_WE_WILL_SEE_RE = re.compile(_hi("देखेंगे", r"देखते\s+हैं", r"देख\s+लेंगे") + r"|\bdekh(?:enge|te)\b",
                             re.IGNORECASE)
# School itself is what they study NOW; it bears on the decision only with a "when"
# ("inter के बाद", "result आने दीजिए").
_SCHOOL_RE = re.compile(
    r"\b(?:exams?|results?|inter|matric|10th|12th|board|pass)\b|"
    + _hi("परीक्षा", "रिजल्ट", "रिज़ल्ट", "एग्जाम", "इंटर", "मैट्रिक", "दसवीं", "बारहवीं", "पास"),
    re.IGNORECASE)
_WHEN_RE = re.compile(r"\bafter\b|" + _hi("बाद", "तब", "आने", "आएगा", "आ जाए"), re.IGNORECASE)
_STUDENT_RE = re.compile(
    _hi("विद्यार्थी", "बच्चा", "बच्चे", "बच्ची", "बच्चों", "बेटा", "बेटी", "बेटे", "लड़का", "लड़की",
        "लड़के", "बचवा", "लइका", "लइकी", "पोता", "पोती", "भतीजा", "भतीजी", "भांजा", "नाती",
        "नातिन", "बेटवा", "बिटिया", "गदेल")
    + r"|\b(?:student|son|daughter|bet[aei]|bachch?[aei]|ladk[aei])\b", re.IGNORECASE)
# Talk OF the student bears on the decision with a word of study in it, not of a wedding,
# or of a job ("मेरा बेटा नौकरी करता है", "मैं teacher हूँ, बच्चों को पढ़ाता हूँ").
_STUDYING_RE = re.compile(_hi("पढ़ना", "पढ़ने", "पढ़ेगा", "पढ़ेगी", "पढ़ेंगे", r"पढ़\s+(?:रह|ले)\S*", "पढ़ता", "पढ़ती", "पढ़ते")
                          + r"|\bpadh(?:na|ne|ega|egi|ta|ti|te)?\b", re.IGNORECASE)
_JOB_WORDS = frozenset({"job", "जॉब", "नौकरी", "naukri", "naukari", "काम", "kaam", "salary", "teacher",
                        "टीचर", "शिक्षक"})
# Someone else at home may be the one who wants it. ("भाई" alone is only how they address us.)
_RELATIVE_RE = re.compile(
    _STUDENT_RE.pattern + "|" + _hi("बहन", "मम्मी", "पापा", "पिताजी", "माँ", "मां", "पत्नी",
                                    r"(?:भाई|भैया)\s+(?:को|के|का|से|की)", r"(?:छोटा|छोटे|बड़ा|बड़े|मेरा|मेरे)\s+भाई",
                                    "दोस्त", "दीदी")
    + r"|\b(?:friend|cousin|wife|husband|brother|sister|behan|mummy|papa|bhai\s+(?:ko|ke|ka|se))\b", re.IGNORECASE)

# ── already admitted elsewhere ───────────────────────────────────────────────
_DONE_RE = re.compile(
    _hi("ले", "कर", "करा", "करवा", "हो", "लिखा", "लिखवा") + r"\s+"
    + _hi("लिया", "लिए", "ली", "चुके", "चुका", "चुकी", "गया", "गई", "गए")
    + "|" + _hi(r"पहले\s+से") + r"|\balready\b|\b(?:le|kar|kara|karwa|ho)\s+(?:liya|gaya|chuk[aei])\b",
    re.IGNORECASE)
_TAKEN_RE = re.compile(_hi("ले", "करा", "करवा", "लिखा", "लिखवा") + r"\s+" + _hi("लिया", "ली", "चुके", "चुका",
                                                                              "चुकी"))
# "BCA कर रहे हैं", "BCA किया था", "BCA में हूँ": what they study or studied, not a choice.
_NOW_OR_THEN_RE = re.compile(
    _hi("रहा", "रही", "रहे", "था", "थी", "थे", "किया", r"में\s+(?:है|हैं|हूँ|हूं)")
    + r"|\b(?:raha|rahi|rahe|tha|kiya|did|doing|m(?:e|ein)\s+h(?:ai|oon|un))\b", re.IGNORECASE)
_DONE_COMPANY = _NO_WORDS | _YES_WORDS | frozenset({
    "ले", "कर", "करा", "करवा", "लिखा", "लिखवा", "लिया", "लिए", "ली", "चुके", "चुका", "चुकी", "गया", "गई",
    "गए", "है", "हैं", "मेरा", "मेरी", "हमारा", "हमने", "मैंने", "पहले", "से", "ही", "तो", "अब", "बस", "सर",
    "मैडम", "already", "le", "liya", "gaya", "ho", "hai", "kar", "kara", "karwa", "चुकी"})

# ── what the assistant said ──────────────────────────────────────────────────
# The assistant told the caller that a PERSON will ring them — not "we will call later"
# (a callback), not "the counsellor will tell you" (an answer it could not give), and not
# "ring our counsellor yourself" ("counselor को call करके पूछ लीजिए").
_PERSON = r"(?:counsel+ors?|काउंसलर|काउन्सलर|सलाहकार|team|टीम|expert|advisor|mentor)"
_RINGS = r"(?:call|कॉल|फ़ोन|फोन|संपर्क|contact|phone)"
_TOLD_TO_RING = _PERSON + r"\s+(?:को|से)\s+(?:\S+\s+){0,2}?(?:" + _RINGS + "|बात)"
_HANDOFF_RE = re.compile(
    "(?!" + _TOLD_TO_RING + ")" + _PERSON + "(?:(?!" + _TOLD_TO_RING + r")[^।.?!]){0,60}?(?:"
    + _RINGS + r"[^।.?!]{0,24}?(?:करेंगे|करेंगी|करेगा|करेगी|कर\s+(?:लेंगे|लेंगी|लेगा|लेगी|देंगे|देंगी|देगा|देगी)|will"
    r"|करके(?=[^।.?!]{0,60}?(?:ेंगे|ेंगी|ेगा|ेगी)|\s*$))"
    r"|(?:आपसे|आप\s+से)\s+(?:\S+\s+){0,2}?बात\s+(?:करेंगे|करेंगी|करेगा|करेगी|कर\s+(?:लेंगे|लेंगी)))"
    "|" + _PERSON + r"\s+(?:का|की|के|से)\s[^।.?!]{0,30}?" + _RINGS
    + r"\s+(?:आपको\s+|भी\s+)?(?:आएगा|आएगी|आयेगा|आयेगी|आ\s+(?:जाएगा|जाएगी|जायेगा|जायेगी))"
    r"|(?:counsel+or|team|expert|advisor|mentor|someone)\s+(?:\w+\s+){0,3}?will\s+"
    r"(?:\w+\s+){0,2}?(?:call|contact|reach|get\s+in\s+touch)", re.IGNORECASE)
# "Can you hear me?" and "could you say that again?" — a yes or no to these says
# nothing about the offer. They are also glued to the END of a real question when the
# caller went quiet, so only the tail of the assistant's turn is read.
_HEAR_CHECK = ("सुन पा रहे", "आवाज़ आपको आ रही", "आवाज़ नहीं आ रही", "दोबारा बोल", "hear me",
               "are you there", "say that again")
# "Am I speaking with …?", "can we talk now?": a yes to these is not a yes to the offer.
_CAN_WE_TALK_RE = re.compile(r"बात\s+(?:कर|हो)\s+(?:सक|रह)\S*|speaking\s+(?:with|to)|good\s+time|can\s+we\s+talk",
                             re.IGNORECASE)
_OFFER_RE = re.compile(r"admission|एडमिशन|दाखिला|course|कोर्स|पढ़ना|पढ़ाई|class|क्लास|"
                       r"demo|डेमो|join|enrol", re.IGNORECASE)
_COURSE_QUESTION_RE = re.compile("(?:" + _hi("कौन", "कौनसा", "किस") + r"|\b(?:which|what|kaun|kis)\b)[^?]*?(?:"
                                 + _hi("कोर्स") + r"|\bcourse\b)", re.IGNORECASE)
_ASKS_WANT_RE = re.compile(
    _hi("लेना", "लेनी", "कराना", "करवाना", "करना", "दिलाना") + r"\s+" + _hi("है", "हैं") + "|"
    + _hi("चाहते", "चाहती", "चाहता", "चाहेंगे", "चाहेंगी", "चाहिए", "इच्छुक")
    + r"|\b(?:want|like\s+to|interested|chahte|chahenge|lena\s+hai)\b", re.IGNORECASE)
# The words a plain "do you want admission?" is made of. A question with any other word
# asks something narrower or else ("BBA", "इस course", "loan", "इसी साल", "अपने बच्चे का"), and a
# "नहीं" to it is a no to THAT — unless the opening's own question has the word too.
_PLAIN_OFFER_WORDS = _ADMISSION_WORDS | frozenset({
    "क्या", "आप", "आपको", "हमारे", "हमारी", "यहाँ", "यहां", "में",
    "से", "के", "का", "की", "को", "तहत", "तो", "जी", "जी,", "सर", "मैडम", "अच्छा", "ठीक", "है", "हैं", "हेलो",
    "माफ़", "माफ", "कीजिए", "कीजिएगा", "करिए", "किसी", "कोई", "भी", "या", "नहीं", "college", "कॉलेज",
    "institute", "scheme", "योजना", "लेना", "लेनी", "कराना", "करवाना", "करना", "दिलाना", "चाहते",
    "चाहती", "चाहता", "चाहेंगे", "चाहेंगी", "चाहिए", "इच्छुक", "sorry", "sir", "madam", "do", "you", "want",
    "to", "take", "get", "in", "our", "the", "a", "for", "are", "interested", "would", "like", "kya",
    "aap", "lena", "chahte", "chahenge", "hai", "hain", "mein", "me", "ka", "or", "not", "नमस्ते", "so"})
# Trailing courtesies after the caller's real last word.
_CLOSING_WORDS = frozenset({"ठीक", "है", "अच्छा", "ok", "okay", "ओके", "जी", "हाँ", "हां", "धन्यवाद", "शुक्रिया",
                            "thank", "you", "thanks", "bye", "हम्म", "चलिए", "नमस्ते"})
# The assistant's goodbye: a thank-you or a farewell and nothing else. "counselor call
# करेंगे, धन्यवाद" is not only that, so a "हाँ" after it may be a yes to the call.
_FAREWELL_WORDS = frozenset({"धन्यवाद", "शुक्रिया", "अलविदा", "दिन", "thank", "thanks", "bye", "goodbye", "day"})
_GOODBYE_WORDS = _FAREWELL_WORDS | _CLOSING_WORDS | _HELLO_WORDS | frozenset({
    "कोई", "बात", "नहीं", "आप", "आपके", "आपका", "आपको", "समय", "के", "का", "लिए", "देने", "करने", "करके", "बहुत",
    "हैं", "हो", "रहे", "शुभ", "अच्छे", "से", "समझ", "गई", "गयी", "गया", "लगा", "सर", "मैडम", "माफ़", "माफ",
    "कीजिए", "कीजिएगा", "for", "your", "time", "have", "a", "nice", "good", "great", "no", "problem", "so",
    "much", "very", "sir", "madam", "alright"})
# A caller turn with no content: a greeting, a yes, a courtesy, "go on", "I can hear you".
_LINE_CHECK_RE = re.compile(
    _hi(r"आवाज़\s+(?:तो\s+)?आ\s+रही", r"आवाज\s+(?:तो\s+)?आ\s+रही", r"सुन\s+(?:पा\s+)?(?:रहा|रही|रहे)",
        r"सुनाई\s+दे\s+(?:रहा|रही)")
    + r"|\ba+wa+[zj]\s+aa?\s+rahi\b|\bsun\s+(?:raha|rahi|rahe)\b", re.IGNORECASE)
_GO_ON_WORDS = frozenset({"बोलिए", "बोलिये", "बोलो", "कहिए", "कहिये", "बताइए", "बताइये", "बताओ",
                          "boliye", "bolo", "kahiye", "bataiye", "batao"})
# How they address us, or, said alone, who it is for ("भाई", "भैया है").
_BROTHER_WORDS = frozenset({"भाई", "भैया", "bhai", "bhaiya"})
_IS_WORDS = frozenset({"है", "हैं", "हूँ", "हूं", "hai", "hain", "hoon", "hun"})
_EMPTY_WORDS = (_CLOSING_WORDS | _YES_WORDS | _YES_PADDING | _HELLO_WORDS | _GO_ON_WORDS | _BROTHER_WORDS
                | _IS_WORDS) | frozenset({
    "मैम", "mam", "hmm", "hm", "theek", "thik", "achha", "accha", "acha", "yep", "sure"})
# All we can say without giving a yes or no after it any content.
_PLEASANTRIES = _GOODBYE_WORDS | _EMPTY_WORDS | {"और"}
# A question with no question mark of its own: "आप राहुल बोल रहे हैं न।", "आप free हैं, क्या …?".
_TAG_QUESTION_RE = re.compile(r"(?<!ठीक )" + _hi("है", "हैं", "हो") + r"\s*(?:,|" + _hi("न", "ना") + ")")
# "None of these", for the label question.
_NONE_OF_THESE = ("none of the above: talk of a job, a request for information only, current "
                  "studies, or no clear wish to take admission")


def _clean(text: Any) -> str:
    """One spelling for the patterns: NFC (a "ढ़" written as one code point becomes the two
    the patterns hold), "नहीं-नहीं" as two words, a straight apostrophe."""
    t = unicodedata.normalize("NFC", str(text)).replace("\u2019", "'")
    return re.sub(r"(?<=[^\s\-])[\-\u2010\u2011](?=[^\s\-])", " ", t)


# "बी टेक", "बी.सी.ए": one course, however its letters are spaced.
_SPELT_COURSE_RE = re.compile(_hi(r"बी[.\s]+टेक", r"बी[.\s]*बी[.\s]*ए", r"बी[.\s]*सी[.\s]*ए"))


def _turn_words(text: str) -> List[str]:
    low = re.sub(r"\bb\.?\s+tech\b", "b.tech", text.casefold())
    low = _SPELT_COURSE_RE.sub(lambda m: re.sub(r"[.\s]", "", m.group(0)), low)
    return [w for w in (w.strip(_WORD_STRIP) for w in low.split()) if w]


def _clauses(text: str) -> List[str]:
    """The turn cut at its punctuation, each piece keeping its own mark. "B.Tech" stays whole."""
    return [c for c in (c.strip() for c in re.split(r"(?<=[।?!,;])\s*|(?<=\.)\s+", text)) if c]


def _spoken_turns(outcome: CallOutcome) -> List[tuple]:
    """(role, text) for every real turn, in order — synthetic "[…]" cues left out.

    An opening cut in its very last instant WAS heard, question and all, but left no
    line: it is read with the others, so a "नहीं" after it has its question."""
    oc = getattr(outcome, "opening_cut", None)
    heard = isinstance(oc, dict) and oc.get("how") == "said"
    transcript = transcript_with_cut_opening(outcome) if heard else outcome.transcript
    return [(t.get("role"), _clean(t["text"])) for t in transcript
            if t.get("text") and not t["text"].lstrip().startswith("[")]


def _repeats_assistant(text: str, turns: List[tuple], i: int) -> bool:
    """A long caller line made of the assistant's own nearby words: our voice heard on
    their line, or the caller reading the question back. Short answers reuse the
    question's words too ("admission तो लेना है"), so only six words and up."""
    words = set(_turn_words(text))
    if len(words) < 6:
        return False
    return any(role == "assistant" and len(words & set(_turn_words(said))) >= 0.8 * len(words)
               for role, said in turns[max(0, i - 3):i + 2])


# ── reading the caller ───────────────────────────────────────────────────────

def _is_question(text: str) -> bool:
    return "?" in text or any(w in _QUESTION_WORDS for w in _turn_words(text))


def _negates(word: str, before_verb: bool = False) -> bool:
    return word in (_PRE_NEGATIONS if before_verb else _NEGATIONS) or word.endswith("n't")


def _wish_subject(before: str, after: str, english: bool) -> Optional[bool]:
    """What a wish is about: True = study, False = something else, None = not said.
    The nearest word decides: "college में job चाहिए" is about the job. Hindi puts it
    before the verb, English after ("I want to know …"); what follows a Hindi verb is
    the next thing said ("लेना है details भेज दीजिए")."""
    same_clause = _turn_words((_clauses(before) or [""])[-1]
                              if not before.rstrip().endswith((",", "।", ".", ";")) else "")
    following = _turn_words((_clauses(after) or [""])[0])
    for w in [*reversed(same_clause[-3:]), *(following[:6] if english else ())]:
        if w in _STUDY_WORDS:
            return True
        if w in _OTHER_SUBJECTS:
            return False
    # "BBA, चाहिए": speech recognition puts its commas anywhere. "चाहिए admission".
    near = _turn_words(before)[-3:] + following[:2]
    return True if any(w in _STUDY_WORDS for w in near) else None


def _takes_something_else(before: List[str]) -> bool:
    """The word before "लेना है" is a thing we do not offer: "दवा", "नई bike", "question
    paper". Not who takes it ("मुझे", "राहुल को", "भाई को") nor when ("result के बाद", "इस साल")."""
    word = next((w for w in reversed(before) if w not in _PARTICLES and not _TODAY_RE.fullmatch(w)), "")
    return bool(word) and not (
        word in _TAKERS_AND_TIMES or word in _POSTPOSITIONS or word in _STUDY_WORDS
        or any(rx.search(word) for rx in (_RELATIVE_RE, _LATER_RE)))


def _want_said(text: str, past: bool = True, asked: bool = True) -> Optional[str]:
    """The caller's plain statement that they want it, or None. A question is not one
    ("कहाँ admission लेना है?"), nor is anything negated ("नहीं लेना है") or about something
    else ("loan लेना है"). past=False leaves out what they once wanted ("लेना था").
    asked=False: we had not just asked about admission or a course, so a "लेना है" that
    names nothing to study says nothing."""
    low = _clean(text).casefold()
    if _is_question(low):
        return None
    words = _turn_words(low)
    for rx, must_name_study in _WANT_RULES:
        for m in rx.finditer(low):
            said = set(m.group(0).split())
            # Only the words around it are read: a line repeated for minutes must not cost more.
            left, right = low[max(0, m.start() - 300):m.start()], low[m.end():m.end() + 300]
            before, after = _turn_words(left), _turn_words(right)
            here = [] if re.search(r"[,।.;!]\s*$", left) else _turn_words((_clauses(left) or [""])[-1])
            # "मुझे नहीं, उसको लेना है": that no was about someone else. (With nothing
            # between, "नहीं, लेना है", the comma may only be speech recognition's.)
            if (any(_negates(w, before_verb=True) for w in (here or before)[-2:])
                    or any(_negates(w) for w in after[:1])):
                continue
            if not past and said & _PAST_WORDS:
                continue
            about = _wish_subject(left, right,
                                  english=bool(re.search(r"want|like|interested", m.group(0))))
            if about is False:
                continue
            if (rx is _WANT_TAKE_RE and about is None and not _STUDYING_RE.search(m.group(0))
                    and (_takes_something_else(here)
                         or not (asked or any(w in _STUDY_WORDS for w in words)))):
                continue
            if must_name_study and about is None and not all(
                    w in said or w in _YES_WORDS or w in _YES_PADDING for w in words):
                continue
            if rx is _WANT_FUTURE_RE and before and before[-1] in _NOT_TAKING and about is None:
                continue
            # "मैं college में पढ़ाना चाहता हूँ" wants to TEACH; "बेटे को पढ़ाना है" wants admission.
            if "पढ़ाना" in said and not ("को" in before or _STUDENT_RE.search(low)):
                continue
            return m.group(0)
    return None


def _voiced_wish(text: str, past: bool = True) -> bool:
    """A wish anywhere in the turn, clause by clause: "BCA नहीं चाहिए, BBA चाहिए", and
    "admission लेना है, fees कितनी है?" where the turn as a whole is a question."""
    return any(_want_said(t, past) for t in (text, *_clauses(text)))


def _puts_off(text: str) -> bool:
    """Not now / later / after the result / I am busy — in time, not in principle."""
    return bool(_LATER_RE.search(text)
                or (_TODAY_RE.search(text) and any(_negates(w) for w in _turn_words(text))))


def _leaves_it_open(text: str) -> bool:
    """Puts it off, asks to be rung, or still has to decide or ask at home."""
    return bool(_puts_off(text) or _RING_ME_RE.search(text) or _DECIDING_RE.search(text)
                or _WE_WILL_SEE_RE.search(text))


def _courses(text: str) -> set:
    return {_COURSE_WORDS[w] for w in _turn_words(text) if w in _COURSE_WORDS}


def _bare_no(text: str) -> bool:
    """"नहीं", "जी नहीं", "नहीं नहीं sir". A bare "ना" is a filler as often as a no."""
    words = _turn_words(text)
    return any(w in _NO_WORDS for w in words) and all(w in _BARE_NO_COMPANY for w in words)


def _refusal_kind(text: str) -> Optional[str]:
    """How the turn says no, a key of _REFUSAL_RULES, or None. Not when the same turn
    wants it ("BCA नहीं चाहिए, BBA चाहिए"), only puts it off, or names what else it refuses.
    "plain" = no object at all: it refuses whatever was just asked."""
    if _bare_no(text):
        return "bare"
    if _voiced_wish(text, past=False) or _puts_off(text):
        return None
    plain = None
    for clause in _clauses(text):
        words = set(_turn_words(clause))
        if (not _REFUSAL_PHRASE_RE.search(clause) or _is_question(clause)
                or _courses(clause) or words & (_OTHER_SUBJECTS - {"call"})):
            continue
        if _NO_CALLS_RE.search(clause):
            return "calls"
        if words & (_ADMISSION_WORDS | _STUDYING_WORDS):
            return "named"
        plain = "plain"
    return plain


# ── reading the assistant ────────────────────────────────────────────────────

def _is_hear_check(assistant_text: str) -> bool:
    tail = assistant_text.casefold()[-70:]
    return any(k in tail for k in _HEAR_CHECK)


def _handoff_promised(turns: List[tuple]) -> bool:
    return any(role == "assistant" and _HANDOFF_RE.search(text) for role, text in turns)


def _assistant_before(turns: List[tuple], i: int) -> str:
    """What the assistant said last before turn i. One reply can be several lines."""
    j = i - 1
    while j >= 0 and turns[j][0] != "assistant":
        j -= 1
    said: List[str] = []
    while j >= 0 and turns[j][0] == "assistant":
        said.insert(0, turns[j][1])
        j -= 1
    return " ".join(said)


def _sentences(text: str) -> List[str]:
    return [x for x in (x.strip() for x in re.split(r"(?<=[।?!])\s*|(?<=\.)\s+", text)) if x]


def _asks(sentence: str) -> bool:
    return sentence.endswith("?") or sentence.startswith("क्या ")


def _questions(text: str) -> List[str]:
    """The question sentences of an assistant turn, in order."""
    return [x for x in _sentences(text) if _asks(x)]


def _says_goodbye(text: str) -> bool:
    """Thanks or a farewell and nothing more, so what the caller says next is a courtesy.
    "राहुल जी" is only how they are addressed."""
    words = set(_turn_words(re.sub(r"\S+\s+जी" + "(?!" + _HI_LETTER + ")", " ", text)))
    return bool(words & _FAREWELL_WORDS) and words <= _GOODBYE_WORDS and not _questions(text)


def _opening_question(turns: List[tuple], agent: Dict[str, Any]) -> str:
    """The want-it question the opening line asked, or "". The first assistant line is
    the opening only if it is the agent's own (either side of an "A || B" test)."""
    first = next((text for role, text in turns if role == "assistant"), "")
    asked = next((q for q in reversed(_questions(first))
                  if _OFFER_RE.search(q) and _ASKS_WANT_RE.search(q)), "")
    authored = _clean(agent.get("openingLine") or "")
    words = set(_turn_words(asked))
    if authored and (not _courses(asked) <= _courses(authored)
                     or len(words & set(_turn_words(authored))) < 0.8 * len(words)):
        return ""
    return asked


def _asks_the_offer(question: str, opening: str) -> bool:
    """Does this question ask whether they WANT admission — so that a bare "नहीं" to it is
    a refusal? The opening's own question, or a plain "do you want admission?"."""
    words, opening_words = set(_turn_words(question)), set(_turn_words(opening))
    if not question or not _ASKS_WANT_RE.search(question) or _DONE_RE.search(question):
        return False
    near_opening = bool(opening_words) and len(words & opening_words) >= 0.8 * len(opening_words)
    extra = words - _PLAIN_OFFER_WORDS
    if extra and not (near_opening and extra <= opening_words):
        return False                 # it asks about something narrower, or something else
    if extra and _courses(question) != _courses(opening):
        return False                 # one course out of the opening's list
    if (any(_negates(w) for w in words)
            and not re.search(r"या\s+नहीं|\bor\s+not\b", question, re.IGNORECASE)):
        return False                 # "admission नहीं लेना है?" — a "नहीं" to that is unclear
    return bool(words & _ADMISSION_WORDS) or (near_opening and not opening_words & _ADMISSION_WORDS)


def _answers_the_offer(turns: List[tuple], i: int, opening: str) -> bool:
    """The assistant's turn just before ENDS on whether they want admission. With anything
    after that question, or "am I speaking to …?" before it, a no may be about that."""
    said = _assistant_before(turns, i)
    sentences = _sentences(said)
    last = max((k for k, x in enumerate(sentences) if _asks(x)), default=None)
    if last is None or _is_hear_check(said):
        return False
    after = [w for x in sentences[last + 1:] for w in _turn_words(x)]
    return (_asks_the_offer(sentences[last], opening)
            and all(w in _HELLO_WORDS or w in _CLOSING_WORDS for w in after)
            and not any(_asks(x) and _CAN_WE_TALK_RE.search(x) for x in sentences[:last]))


def _refuses_offer(turns: List[tuple], i: int, opening: str) -> bool:
    """Does the caller's turn refuse the offer? One that names admission or forbids calls
    always does. One with no object ("नहीं", "नहीं चाहिए") refuses what was just asked: the
    offer only when that was the question, else the bus, the hostel or one course."""
    kind = _refusal_kind(turns[i][1])
    if kind == "named":
        # "नहीं पढ़ना है" to "BBA पढ़ना चाहेंगे?" or "Patna में पढ़ना है?" is a no to that.
        asked = (_questions(_assistant_before(turns, i)) or [""])[-1]
        return (bool(set(_turn_words(turns[i][1])) & _ADMISSION_WORDS)
                or not (_courses(asked) or set(_turn_words(asked)) & _STUDYING_WORDS)
                or _answers_the_offer(turns, i, opening))
    return kind == "calls" or (kind is not None and _answers_the_offer(turns, i, opening))


def _already_admitted(turns: List[tuple], i: int) -> bool:
    """An admission already TAKEN. "12th कर लिया है" is school finished — the very moment
    people look for a college."""
    text = turns[i][1]
    if not _DONE_RE.search(text) or _voiced_wish(text, past=False):
        return False
    words = set(_turn_words(text))
    if words & _ADMISSION_WORDS or (words & {"college", "कॉलेज", "नाम"} and _TAKEN_RE.search(text)):
        return True
    # Said with no object at all, it answers what we asked: "admission", unless we asked about school.
    return words <= _DONE_COMPANY and not _SCHOOL_RE.search(_assistant_before(turns, i))


def _family_deciding(text: str) -> bool:
    """They talk of the student's studies, or of how and when the family will decide."""
    words = set(_turn_words(text))
    studies = (words & (_STUDY_WORDS - {"नाम", "यही", "वही"}) or _STUDYING_RE.search(text)
               or _SCHOOL_RE.search(text))
    return bool(_DECIDING_RE.search(text)
                or (_STUDENT_RE.search(text) and studies and not words & _JOB_WORDS)
                or (_SCHOOL_RE.search(text) and _WHEN_RE.search(text)))


def _asked_if_they_want(said: str) -> bool:
    """The assistant just asked whether they want admission, or a course ("तो आप BBA करना
    चाहते हैं?"). With or without a question mark, and whatever hear-check was glued to its end."""
    return any(((_OFFER_RE.search(x) or _courses(x)) and _ASKS_WANT_RE.search(x)) or (_asks(x) and len(_courses(x)) > 1)
               for x in _sentences(said))


def _picks_a_course(turns: List[tuple], i: int, agent: Dict[str, Any]) -> bool:
    """"BCA" / "B.Tech computer science वाला" to "कौन सा course करना चाहेंगे?": one of the
    courses the script or the assistant named, chosen rather than studied, asked about or
    refused."""
    text = turns[i][1]
    words = _turn_words(text)
    offered = _courses(" ".join([_clean(agent.get("systemPrompt") or ""),
                                 *(said for role, said in turns[:i] if role == "assistant")]))
    said = _assistant_before(turns, i)
    return bool(_courses(text) & offered and len(words) <= 6 and not _is_question(text)
                and not any(_negates(w) or w in _OTHER_SUBJECTS or w in _JOB_WORDS for w in words)
                and not (_DONE_RE.search(text) or _NOW_OR_THEN_RE.search(text))
                and any(_COURSE_QUESTION_RE.search(x) or len(_courses(x)) > 1
                        for x in _sentences(said) if _asked_if_they_want(x)))


def _yes_to_a_question(turns: List[tuple], i: int) -> bool:
    words = _turn_words(turns[i][1])
    if not (any(w in _YES_WORDS for w in words)
            and all(w in _YES_WORDS or w in _YES_PADDING for w in words)):
        return False
    said = _assistant_before(turns, i)
    asked = (_questions(said) or [""])[-1]
    return bool(asked and not _is_hear_check(said)
                and (_OFFER_RE.search(asked) or not _CAN_WE_TALK_RE.search(asked)))


def _promotion_evidence(outcome: CallOutcome) -> Optional[str]:
    """The caller's words that make an inconclusive call an enquiry, or None.

    Needs the assistant's promise that a person will call, AND either a plain
    statement of wanting it, or a bare yes to a question and AFTER it talk of the
    student's studies, of when the family will decide, or one of the offered courses
    picked. A refusal of the offer, a wrong number or an admission already taken wipes
    out whatever came before it."""
    turns = _spoken_turns(outcome)
    if not _handoff_promised(turns):
        return None
    agent = outcome.context.get("agent") or {}
    opening = _opening_question(turns, agent)
    want = talk = None
    said_yes = yes_to_offer = False
    for i, (role, text) in enumerate(turns):
        if role != "user" or _repeats_assistant(text, turns, i):
            continue
        if (_refuses_offer(turns, i, opening)
                or _WRONG_NUMBER_RE.search(text) or _already_admitted(turns, i)):
            want, talk, said_yes, yes_to_offer = None, None, False, False
            continue
        asked = _asked_if_they_want(_assistant_before(turns, i))
        if _want_said(text, asked=asked):
            want = text
        elif _refusal_kind(text) not in (None, "bare"):
            # "नहीं चाहिए" to the bus or the hostel takes nothing back. Said when we had
            # asked nothing, it is about the promised call: enough against mere talk.
            if not _questions(_assistant_before(turns, i)):
                talk, said_yes, yes_to_offer = None, False, False
        elif _yes_to_a_question(turns, i):
            said_yes, yes_to_offer = True, yes_to_offer or asked
        elif talk is None and ((said_yes and _family_deciding(text))
                               or (yes_to_offer and _picks_a_course(turns, i, agent))):
            talk = text
    return want or talk


def _human_follow_up(analysis: Dict[str, Any], agent: Dict[str, Any], said: str) -> None:
    """A promoted lead must not carry the "skip" the model wrote for an empty call."""
    if analysis.get("followUp") in ("CALL", "CALL_LATER"):
        return
    human = "team member" if is_general_agent(agent) else "counsellor"
    analysis["followUp"] = "CALL"
    analysis["followUpGist"] = (f"Worth a call — the caller said \u201c{said.strip()[:90]}\u201d and "
                                f"was told a {human} will call.")


async def _ask_label(s, analysis: Dict[str, Any], prompt: str, corr: str) -> str:
    """The label question on the backend that answered the analysis, then on at most one
    other — never one that has just failed on this call, and never past the time the
    analysis and this question share. "" when nobody answered."""
    run = analysis.get(_RUN) or {}
    started = run.get("started", time.monotonic())
    answered, failed = run.get("answered"), run.get("failed") or []
    targets = [t for t in _analysis_targets(s) if t != answered and t not in failed]
    for target in ([answered] if answered else []) + targets[:1 if answered else 2]:
        left = _LABEL_BUDGET_SECS - (time.monotonic() - started)
        if left < _LABEL_MIN_SECS:
            logger.warning("interest promotion: no time left for the label question corr=%s", corr)
            break

        async def ask(target=target):
            return await _analysis_request(s, *(await _resolved(s, target)), prompt, corr)
        try:
            return str((await asyncio.wait_for(ask(), timeout=left)).get("disposition") or "").strip()
        except Exception as e:
            logger.warning("interest promotion: label question failed on %s (%s) corr=%s",
                           target[2], _analysis_error_reason(e), corr)
    return ""


async def _promote_evidenced_interest(s, analysis: Dict[str, Any], outcome: CallOutcome,
                                      agent: Dict[str, Any]) -> None:
    """The assistant promised a call from a person and the caller's own words show an
    enquiry, yet the model filed "no conclusion": ask which of the script's interested
    labels it is, or none. Never raises, and any doubt leaves the label where it was."""
    corr = outcome.corr
    try:
        if not getattr(s, "report_promote_evidenced", True):
            return
        if analysis.get("disposition") != _INSUFFICIENT:
            return
        # No model judged the call (asking the same dead backends again only delays the
        # report), or a guard above has just taken a label away and must not be undone.
        if analysis.get(_UNJUDGED) or analysis.get("dispositionDowngradedFrom"):
            return
        group = next((g for g in _look_alike_labels(agent)
                      if any(_is_interest_label(x) for x, _ in g)), None)
        if not group:
            return                   # only where the script itself defines its interested labels
        said = _promotion_evidence(outcome)
        if not said:
            return
        refusal = _defined_refusal(agent, [x for x, _ in group])
        choices = [*group, *([refusal] if refusal else []), (_INSUFFICIENT, _NONE_OF_THESE)]
        prompt = _look_alike_prompt(choices, _transcript_text(transcript_with_cut_opening(outcome)))
        picked = await _ask_label(s, analysis, prompt, corr)
        if picked not in [x for x, _ in group] or not _is_interest_label(picked):
            logger.info("report: caller said %r and a call was promised, but the label question "
                        "answered %r — keeping %s corr=%s", said[:60], picked, _INSUFFICIENT, corr)
            return
        logger.info("report: caller said %r and was promised a call — %s instead of %s corr=%s",
                    said[:60], picked, _INSUFFICIENT, corr)
        analysis["disposition"] = picked
        analysis["dispositionPromotedFrom"] = _INSUFFICIENT
        # "Interested in some OTHER course" is a cold label: no advice to ring them.
        if "other" not in _norm_label(picked):
            _human_follow_up(analysis, agent, said)
    except Exception:
        logger.exception("report: interest promotion failed corr=%s", corr)


def _asks_only_the_offer(turns: List[tuple], i: int, opening: str) -> bool:
    """The assistant's turn before ends on the offer and asks nothing else. One "नहीं" to "क्या
    आप free हैं? क्या आप admission लेना चाहते हैं?" may answer either."""
    said = _assistant_before(turns, i)
    return (_answers_the_offer(turns, i, opening) and not _TAG_QUESTION_RE.search(said)
            and all(_asks_the_offer(x, opening) for x in _sentences(said)
                    if _asks(x) or _is_question(x)))


def _refuses_it_all(turns: List[tuple], i: int, opening: str) -> bool:
    """The refusal is of the offer or of every call, not of what was just asked. A refusal
    that names admission or a call needs no offer question before it, but words that only
    hand back our own ("दूसरे शहर में admission चाहिए?", "शाम को call करवा दूँ?") refuse just that."""
    if _asks_only_the_offer(turns, i, opening):
        return True
    said, words = _assistant_before(turns, i), set(_turn_words(turns[i][1]))
    kind = _refusal_kind(turns[i][1])
    if kind == "calls" and words & _CALLS_COMPANY:
        return not (re.search(_PHONE + "|" + _PERSON, said, re.IGNORECASE) or _LATER_RE.search(said)
                    or "बात" in _turn_words(said))
    if kind == "named" and words & _ADMISSION_WORDS:
        return all(_asks_the_offer(x, opening) for x in _sentences(said)
                   if (_asks(x) or _ASKS_WANT_RE.search(x))
                   and (set(_turn_words(x)) & _ADMISSION_WORDS or _STUDYING_RE.search(x)))
    return False


def _unmistakable_refusal(turns: List[tuple], i: int, opening: str) -> bool:
    """A refusal of the offer and NOTHING else in the turn that could change what is
    refused, by whom, or whether it is a statement at all."""
    text = turns[i][1]
    kind = _refusal_kind(text)
    if _is_question(text) or not kind or not _refuses_it_all(turns, i, opening):
        return False
    if kind == "bare":
        return True
    allowed = _REFUSAL_COMPANY | {"named": _NAMED_COMPANY, "calls": _CALLS_COMPANY}.get(kind, frozenset())
    rest = " ".join(_REFUSAL_PHRASE_RE.sub(" ", c.casefold()) for c in _clauses(text))
    return (all(w in allowed for w in _turn_words(rest))
            and any(role == "assistant" and _OFFER_RE.search(said) for role, said in turns[:i]))


def _says_nothing(turns: List[tuple], i: int, opening: str) -> bool:
    """A caller turn with no content: a greeting, "बोलिए", or a yes, a no or a courtesy.

    Those last three take their meaning from what we had just said ("is it for your son?",
    "are you Rahul?", "I will call in the evening."), so they are empty only after the
    offer, after pleasantries, and a yes also after "can you hear me?"."""
    text = turns[i][1]
    words = _turn_words(_LINE_CHECK_RE.sub(" ", text))
    checked = bool(_LINE_CHECK_RE.search(text))
    no = _bare_no(" ".join(w for w in words if w not in _HELLO_WORDS))
    if no and checked:
        return False                 # "आवाज़ आ रही नहीं"
    if not no and not all(w in _EMPTY_WORDS for w in words):
        return False
    if set(words) & _BROTHER_WORDS and set(words) <= _BROTHER_WORDS | _IS_WORDS:
        return False
    if all(w in _HELLO_WORDS or w in _GO_ON_WORDS or (checked and w in _IS_WORDS) for w in words):
        return True
    if _asks_only_the_offer(turns, i, opening):
        return True
    said = _assistant_before(turns, i)
    if _questions(said):
        return not no and all(_is_hear_check(x) or _asks_the_offer(x, opening) for x in _questions(said))
    return (all(w in _PLEASANTRIES for w in _turn_words(said))
            or (any(w in _GO_ON_WORDS for w in words)       # not "ok, tell me then" to a later call
                and not re.search(_PHONE, said, re.IGNORECASE) and not _LATER_RE.search(said)))


def _speaks_against_a_refusal(text: str) -> bool:
    """A wish, a course picked, "later", "ask at home", someone else it may be for, a wrong
    number: one such turn anywhere and the call is not a plain refusal."""
    return bool(_voiced_wish(text) or _leaves_it_open(text) or _WRONG_NUMBER_RE.search(text)
                or _RELATIVE_RE.search(text)
                or (_courses(text) and not any(_negates(w) for w in _turn_words(text))))


def _final_refusal(outcome: CallOutcome) -> Optional[str]:
    """The caller's last real word, when it is beyond doubt a no to the offer — else None.

    No model is asked and the lead is never rung again, so every doubt means None: the
    call then stays "no conclusion", exactly as it was. No list of things a caller might
    say is ever complete ("class में हूँ", "मैं राहुल नहीं हूँ", "cousin के लिए था"), so the rule is
    the other way round: the call must hold NOTHING but the refusal."""
    oc = getattr(outcome, "opening_cut", None)
    if isinstance(oc, dict) and oc.get("text") and oc.get("how") != "said":
        return None                  # they did not hear the question: the model judges
    turns = _spoken_turns(outcome)
    caller = [i for i, (role, _) in enumerate(turns) if role == "user"]
    if any(_speaks_against_a_refusal(turns[i][1]) for i in caller):
        return None
    opening = _opening_question(turns, outcome.context.get("agent") or {})
    # A courtesy after our goodbye is not their last word. After anything else it is an answer.
    courtesies: List[int] = []
    while (caller and all(w in _CLOSING_WORDS for w in _turn_words(turns[caller[-1]][1]))
           and _says_goodbye(_assistant_before(turns, caller[-1]))):
        courtesies.append(caller.pop())
    if not caller:
        return None
    last = caller[-1]
    if not _unmistakable_refusal(turns, last, opening):
        return None
    if not all(_says_nothing(turns, i, opening) or _unmistakable_refusal(turns, i, opening) for i in caller[:-1]):
        return None
    # The same breath: caller lines with no assistant line between. "हाँ" / "नहीं" is no answer.
    def same_breath(i: int) -> bool:
        return all(role == "user" for role, _ in turns[min(i, last):max(i, last)])
    if any(w in _YES_WORDS for i in courtesies if same_breath(i) for w in _turn_words(turns[i][1])):
        return None
    if _refusal_kind(turns[last][1]) in ("bare", "plain") and not all(
            w in _BARE_NO_COMPANY or w in _HELLO_WORDS or _refusal_kind(turns[i][1])
            for i in caller[:-1] if same_breath(i) for w in _turn_words(turns[i][1])):
        return None
    return turns[last][1]


def _promote_evidenced_refusal(analysis: Dict[str, Any], outcome: CallOutcome,
                               agent: Dict[str, Any]) -> None:
    """The caller's last word was a plain no to the offer and the model filed "no
    conclusion": use the script's own refusal label, so the lead is not rung again.

    With report_refusal_correction "watch" (the default) it decides the same and only
    writes down what it would have filed; no label, follow-up or summary changes."""
    corr = outcome.corr
    try:
        mode = getattr(get_settings(), "report_refusal_correction", "watch")
        if mode == "off":
            return
        if analysis.get("disposition") != _INSUFFICIENT:
            return
        # No model judged the call; or it judged something else that a guard replaced.
        if any(analysis.get(k) for k in (_UNJUDGED, "dispositionDowngradedFrom", "dispositionRawLabel")):
            return
        if (analysis.get("callbackRequested") or analysis.get("callbackTimeText")
                or str(analysis.get("followUp") or "").upper() == "CALL_LATER"):
            return
        refusal = _defined_refusal(agent, [])
        if not refusal:
            return
        said = _final_refusal(outcome)
        if not said:
            return
        if mode != "on":
            analysis["dispositionWouldBe"] = refusal[0]
            analysis["dispositionWouldBeWhy"] = (
                f"{_REFUSAL_RULES[_refusal_kind(said)]}: \u201c{said.strip()[:90]}\u201d")
            logger.info("report: caller's last word was %r — would be %s, watch only, keeping %s "
                        "corr=%s", said[:60], refusal[0], _INSUFFICIENT, corr)
            return
        logger.info("report: caller's last word was %r — %s instead of %s corr=%s",
                    said[:60], refusal[0], _INSUFFICIENT, corr)
        analysis["disposition"] = refusal[0]
        analysis["dispositionPromotedFrom"] = _INSUFFICIENT
        analysis["followUp"] = "SKIP"
        analysis["followUpGist"] = f"Skip — the caller refused: \u201c{said.strip()[:90]}\u201d."
    except Exception:
        logger.exception("report: refusal promotion failed corr=%s", corr)


# Spoken acceptance, in both scripts saaras actually emits. Deliberately NOT a
# per-artefact word map: artefact keys are per-institute ("scholarship_quiz") and the
# calls are Hinglish, so a key-to-spoken-words map would be right for the one institute
# it was written for and wrong for every other. What IS checkable without guessing is
# whether the caller ever agreed to anything at all.
# Spoken acceptance, in both scripts saaras actually emits. Deliberately NOT a
# per-artefact word map: artefact keys are per-institute ("scholarship_quiz") and the
# calls are Hinglish, so a key-to-spoken-words map would be right for the one institute
# it was written for and wrong for every other. What IS checkable without guessing is
# whether the caller ever agreed to anything at all.
#
# WHOLE WORDS, not substrings. The first cut of this matched substrings and the token
# "ha" fired on "kaun bol raha hai" — a caller asking who we were read as consent to a
# WhatsApp send. "ji" inside "jinke" and "ok" inside "book" are the same trap. Hindi
# verb stems that legitimately need a prefix match get their own tuple below.
_AFFIRMATIVE_WORDS = frozenset({
    "haan", "han", "ha", "hn", "ji", "jee", "achha", "accha", "acha", "theek", "thik",
    "sahi", "bilkul", "ok", "okay", "yes", "yeah", "yep", "sure", "please", "pakka",
    "हाँ", "हां", "हा", "जी", "अच्छा", "ठीक", "सही", "बिल्कुल", "पक्का",
})

# Prefix-matched: these are verb stems whose inflections all mean the same consent
# ("bhej do", "bhejiye", "bhejna", "भेजिए", "भेजना").
_AFFIRMATIVE_PREFIXES = ("bhej", "send", "share", "भेज")

# Punctuation stripped before matching, including the Devanagari danda Sarvam appends
# to almost every final ("हाँ।").
_WORD_STRIP = "।॥.,!?…\"'`~()[]{}:;-–—"


def _sanitize_sends(analysis: Dict[str, Any], outcome: CallOutcome,
                    agent: Dict[str, Any], corr: str) -> None:
    """Keep only the promises we can stand behind. Sibling of _drop_unevidenced_booking.

    The error directions are NOT symmetric, which is why this is stricter than the
    booking guard. A dropped send costs a follow-up message. A send the caller never
    agreed to is an unsolicited WhatsApp on a channel where that is a Meta violation,
    not merely rude — and the number came from a transcript, so it may not even be
    the person we called.

    Four passes: closed vocabulary (the model may not invent an artefact admin_core
    has no rule for), de-duplication, acceptance evidence, and contact sanity.
    """
    try:
        allowed = {str(a).strip() for a in (agent.get("sendArtefacts") or []) if str(a).strip()}
        raw = analysis.get("promisedSends")
        promised = [str(x).strip() for x in raw if str(x).strip()] if isinstance(raw, list) else []

        unknown = [k for k in promised if k not in allowed]
        if unknown:
            logger.warning("report: dropping promised artefact(s) %s with no rule on this "
                           "agent corr=%s", unknown, corr)
        promised = [k for k in promised if k in allowed]

        seen: set = set()
        promised = [k for k in promised if not (k in seen or seen.add(k))]

        # Declines: same closed vocabulary and de-duplication. The evidence bar is
        # deliberately LOWER than for a promise, because the error directions invert -
        # a missed decline means we send something unwanted, so a decline we are unsure
        # about should still count. A refusal also needs no contact details.
        raw_declined = analysis.get("declinedSends")
        declined = ([str(x).strip() for x in raw_declined if str(x).strip()]
                    if isinstance(raw_declined, list) else [])
        declined = [k for k in declined if k in allowed]
        seen_d: set = set()
        declined = [k for k in declined if not (k in seen_d or seen_d.add(k))]
        # An artefact cannot be both accepted and refused on one call. Trust the refusal:
        # sending something the caller may have declined is the expensive mistake.
        both = [k for k in declined if k in promised]
        if both:
            logger.warning("report: %s reported as BOTH promised and declined - treating as "
                           "declined corr=%s", both, corr)
            promised = [k for k in promised if k not in declined]
        analysis["declinedSends"] = declined

        # Custom conditions: closed vocabulary only. The model may echo back a statement
        # the admin wrote, never one it composed, so a rule cannot fire on invented text.
        wanted = {str(c).strip() for c in (agent.get("sendConditions") or []) if str(c).strip()}
        raw_cond = analysis.get("conditionsMet")
        met = ([str(x).strip() for x in raw_cond if str(x).strip()]
               if isinstance(raw_cond, list) else [])
        invented = [c for c in met if c not in wanted]
        if invented:
            logger.warning("report: dropping %d invented condition(s) corr=%s", len(invented), corr)
        analysis["conditionsMet"] = [c for c in met if c in wanted]

        # Evidence. REPORT_REQUIRE_CONVERSATION already guarantees a caller turn exists
        # by the time we get here; this asks the narrower question of whether any of
        # those turns was an agreement.
        if promised:
            words = [w.strip(_WORD_STRIP) for w in
                     " ".join(_caller_turns(outcome)).casefold().split()]
            agreed = any(w in _AFFIRMATIVE_WORDS for w in words) or any(
                w.startswith(_AFFIRMATIVE_PREFIXES) for w in words)
            if not agreed:
                logger.warning("report: analyser claims %s promised but no caller turn "
                               "contains an acceptance — dropping all corr=%s",
                               promised, corr)
                promised = []
        analysis["promisedSends"] = promised

        digits = "".join(ch for ch in str(analysis.get("whatsappNumber") or "") if ch.isdigit())
        analysis["whatsappNumber"] = digits if 10 <= len(digits) <= 15 else None
        email = str(analysis.get("email") or "").strip()
        analysis["email"] = email if (email.count("@") == 1 and " " not in email
                                      and "." in email.split("@")[-1]) else None
    except Exception:
        # Fail CLOSED, unlike the booking guard which leaves the model's answer alone.
        # There, leaving it costs a wrong label; here it would cost a message we cannot
        # prove anyone asked for.
        logger.exception("report: send-evidence check failed — sending nothing corr=%s", corr)
        analysis["promisedSends"] = []
        analysis["whatsappNumber"] = None
        analysis["email"] = None


def _diagnostics_blob(outcome: CallOutcome) -> Optional[Dict[str, Any]]:
    """Never raises: diagnostics are a debugging aid, the report is the product."""
    try:
        d = getattr(outcome, "diagnostics", None)
        if d is None:
            return None
        # Fill in what only the report knows, then freeze the verdict.
        d.user_turns = len(_caller_turns(outcome))
        d.transfer_requested = bool(outcome.transfer_requested)
        d.transfer_registered = bool(outcome.transfer_registered)
        if outcome.crashed:
            d.crash = getattr(outcome, "crash_detail", None) or "pipeline_error"
        d.machine_markers = _machine_markers(outcome)
        d.person_turns = _person_turns(outcome)
        d.opening_replays, d.repeated_lines, d.repeated_line_samples = _played_invariants(outcome)
        # The bot's own deliberate re-says are not a replay: the opening cut
        # before half of it played, or re-said to the person a call screener
        # handed over (opening_resaid, bumped by run_bot._resay_opening). The
        # transcript test above only caught them by accident of how a
        # re-delivery was split into entries; once an acknowledgement over the
        # re-said opening stopped splitting it (2026-10-14), calls 662d1c80 and
        # aa5e2e5f replayed RED "said its opening again mid-call" on the same
        # audio that had been GREEN.
        d.opening_replays = max(0, d.opening_replays - (d.opening_resaid or 0))
        payload = diagnostics.to_payload(d)
        _alert(outcome, payload)
        return payload
    except Exception:
        logger.exception("diagnostics blob failed corr=%s", outcome.corr)
        return None


def _played_invariants(outcome: CallOutcome) -> tuple:
    """(opening_replays, repeated_lines, samples) over the PLAYED transcript —
    the same two invariants sim.replay checks offline, so a live call fails
    the same way a replayed one would."""
    import re as _re
    from app.turntake import spoken_key, caller_checking_presence, caller_asked_to_repeat
    tr = [t for t in outcome.transcript if isinstance(t, dict) and t.get("text")]
    bot = [t["text"] for t in tr if t.get("role") == "assistant"]
    if not bot:
        return 0, 0, []
    opening = spoken_key(" ".join(bot[0].split()[:6]))
    replays, seen_user = 0, False
    # Start AFTER the opening itself. Pickup noises ("Hi.", "हाँ।") are recorded
    # before it, so starting at tr[1] counted the one-and-only opening as its own
    # replay whenever the callee spoke first — 6 false REDs in the 23 Sep batch.
    first_bot = next(i for i, t in enumerate(tr) if t.get("role") == "assistant")
    # An opening cut within its first words at pickup ("नमस्कार," then "हॅलो.")
    # is a failed start, and the bot says it again on purpose: the opening is
    # the re-said line, not the fragment. Call f9b9f575 (2026-09-25) was RED
    # for exactly that — the fragment's one word matched the full opening.
    frag = spoken_key(bot[0])
    if len(bot[0].split()) < 4 and frag:
        nxt = next((i for i in range(first_bot + 1, len(tr))
                    if tr[i].get("role") == "assistant"), None)
        if nxt is not None and spoken_key(tr[nxt]["text"]).startswith(frag):
            first_bot = nxt
            opening = spoken_key(" ".join(tr[nxt]["text"].split()[:6]))
    for t in tr[first_bot + 1:]:
        if t.get("role") == "user":
            if not (caller_checking_presence(t["text"]) or caller_asked_to_repeat(t["text"])):
                seen_user = True
        elif seen_user and opening and opening in spoken_key(t["text"]):
            replays += 1
    said: Dict[str, int] = {}
    repeats: List[str] = []
    for idx, t in enumerate(tr):
        if t.get("role") != "assistant":
            continue
        for s in _re.split(r"(?<=[.!?।])\s+", t["text"]):
            s = s.strip()
            if len(s.split()) < 5:
                continue
            k = spoken_key(s)
            if k in said:
                between = [u["text"] for u in tr[said[k] + 1:idx] if u.get("role") == "user"]
                if not any(caller_checking_presence(u) or caller_asked_to_repeat(u) for u in between):
                    repeats.append(s[:80])
            said[k] = idx
    return replays, len(repeats), repeats


def _alert(outcome: CallOutcome, payload: Optional[Dict[str, Any]]) -> None:
    """One WARNING line per call whose health is not GREEN, with the fault
    codes — so a journald watch (or a person grepping) sees the calls that
    went wrong without opening the dashboard. The founder found six defects
    by ear on 2026-09-15 that the counters had already logged at INFO."""
    try:
        v = payload or {}
        if v.get("health") in ("AMBER", "RED"):
            logger.warning("call-alert corr=%s health=%s headline=%r faults=%s",
                           outcome.corr, v.get("health"), v.get("headlineText"),
                           ",".join(f"{c}:{l}" for c, l in (v.get("faultLevels") or {}).items()))
    except Exception:
        pass


# Verbatim IVR/voicemail openers seen in the live corpus. EVIDENCE ONLY in v1 —
# scored into the LIKELY_MACHINE fault, never used to change a disposition.
_MACHINE_MARKERS = (
    # English
    "forwarded to voicemail", "leave a message", "after the tone", "not available",
    "switched off", "will be recorded for monitoring", "please hold while",
    "press one", "is currently unavailable", "out of coverage",
    "record your name", "reason for calling", "if this person is available",
    "at the tone", "voice mail", "voicemail",
    # Devanagari. Sarvam's saarika is pinned to hi-IN and TRANSLITERATES English
    # audio into Devanagari, so an English voicemail greeting arrives looking like
    # "इफ यू रिकॉर्ड योर नेम एंड रीज़न फॉर कॉलिंग…" and matched NONE of the ASCII
    # markers above. That is exactly how a voicemail wrote disposition=Callback
    # onto a real lead on 2026-08-03 (corr e461549e).
    "रिकॉर्ड योर नेम", "रीज़न फॉर कॉलिंग", "लीव अ मैसेज", "वॉइस मेल", "वॉइसमेल",
    "अवेलेबल", "आफ्टर द टोन", "स्विच ऑफ", "उपलब्ध नहीं",
)


def _machine_markers(outcome: CallOutcome) -> List[str]:
    hits: List[str] = []
    for t in _caller_turns(outcome)[:3]:
        low = t.lower()
        for m in _MACHINE_MARKERS:
            if m in low and m not in hits:
                hits.append(m)
    return hits


def _person_turns(outcome: CallOutcome) -> int:
    """How many times a PERSON answered the bot after the machine greeting.

    A marker says a recording spoke first, not that nobody came after it. A
    call screener answers, then the person picks up and talks: live calls
    b5b43ae1 (the father, 2:41, 18 turns, Interested_Follow_Up_Needed) and
    34452119 (the mother, 2:14, Quiz_Link_Sent) both opened with Google's "If
    you record your name and reason for calling…" and were both flagged AMBER
    "Probably an answering machine" on 2026-10-02.

    Counted per EXCHANGE: the caller turns between two bot turns count once,
    when one of them is past the greeting (after the last marker in the window
    _machine_markers reads), is not itself the machine (marker, carrier
    phrase, screener hold), carries a word beyond a greeting or a bare yes
    (the _has_substance test, per turn) and was not counted before. Once per
    exchange is what a recording cannot fake: it plays its fragments in a row
    whatever we say, so however many land they are one exchange per bot turn,
    while a person answers each of ours. Per exchange and not "the turn right
    after ours", because people say "हाँ।" and then the answer as two finals
    (call 8b8533fc). Over 133 replay records a screener or voicemail with
    nobody behind it scored at most 2 (787aa111: the screen's "Thanks.
    Arushi." relay, then "I'm sorry."); the two calls above score 8 and 9
    on their own replay records.
    """
    from app.turntake import is_carrier_announcement, is_screener_hold
    after = 0
    for i, t in enumerate(_caller_turns(outcome)[:3]):
        low = t.lower()
        if any(m in low for m in _MACHINE_MARKERS):
            after = i + 1
    seen: set = set()
    n_user, open_exchange = 0, False
    for t in outcome.transcript:
        role, text = t.get("role"), t.get("text") or ""
        # Same caller turns as _caller_turns (synthetic "[…]" cues skipped), so
        # `after` indexes the turns the markers were read from.
        if not text or text.lstrip().startswith("["):
            continue
        if role == "assistant":
            open_exchange = True
            continue
        if role != "user":
            continue
        n_user += 1
        if n_user <= after or not open_exchange:
            continue
        low = text.lower()
        if (any(m in low for m in _MACHINE_MARKERS) or is_carrier_announcement(text)
                or is_screener_hold(text)):
            continue
        words = [w for w in (w.strip(_WORD_STRIP) for w in text.casefold().split()) if w]
        key = " ".join(words)
        if key in seen or not any(w not in _GREETING_WORDS and w not in _AFFIRMATIVE_WORDS
                                  for w in words):
            continue
        seen.add(key)
        open_exchange = False
    return len(seen)


def _caller_turns(outcome: CallOutcome) -> List[str]:
    """The caller's REAL words (synthetic bracketed cues excluded)."""
    return [t["text"] for t in outcome.transcript
            if t.get("role") == "user" and t.get("text")
            and not t["text"].lstrip().startswith("[")]


def _is_conversation(outcome: CallOutcome) -> bool:
    """Did a two-sided conversation actually happen?

    Guards the disposition path: 23 live calls where the caller contributed no
    real words still received Not_Interested / Wrong_Person / Wrong_Number.

    Deliberately ONLY a caller-turn test. Requiring a played ASSISTANT turn too
    would misfire in exactly the case we are fixing elsewhere: when our own
    audio never played (a wedged TTS socket) the caller may still have spoken —
    including a terminal "not interested". Forcing that to Incomplete flips a
    STOP into admin_core's retry path and re-dials someone who refused.

    NOTE this does NOT catch answering machines: voicemail greetings ARE caller
    text ("Your call has been forwarded to voicemail"), so those still reach the
    classifier. Machine detection is a separate, explicit fix — see the plan's
    later item; do not mistake this gate for it.
    """
    return len(_caller_turns(outcome)) >= 1


# Caller words that carry NO classifiable content on their own: greetings, openers,
# backchannel and forms of address. Bare AFFIRMATIONS count as contentless too and
# are reused from _AFFIRMATIVE_WORDS above rather than duplicated — "yes" in answer
# to "do you have two minutes?" says nothing about interest, identity or a booking.
#
# NEGATIONS are deliberately ABSENT from both sets, so a caller whose only word was
# "no" / "nahi" / "नहीं" still reaches the classifier. That is the case
# _is_conversation's docstring protects: forcing a refusal to Incomplete flips a STOP
# into retry and re-dials someone who already said no. Thin evidence of a refusal is
# still evidence, and honouring it errs toward not calling back.
#
# WHOLE WORDS after stripping punctuation, per the "ha" / "kaun bol raha hai" trap
# documented on _AFFIRMATIVE_WORDS.
_GREETING_WORDS = frozenset({
    "hello", "helo", "hallo", "hi", "hey", "namaste", "namaskar", "salaam", "sat",
    "sriakal", "sir", "madam", "maam", "mam", "ji", "hmm", "hm", "mm", "mmm", "uh",
    "um", "uhh", "huh", "eh", "aa", "haa", "speaking", "who", "kaun", "kon", "boliye",
    "bolo", "bol", "kahiye", "hn",
    "हेलो", "हैलो", "नमस्ते", "नमस्कार", "सर", "मैडम", "जी", "कौन", "बोलिए", "बोलो",
    "कहिए", "हम्म", "हूँ", "हूं",
})


def _has_substance(outcome: CallOutcome) -> bool:
    """Did the caller contribute anything a disposition could actually rest on?

    _is_conversation asks whether the caller spoke AT ALL; this asks whether what
    they said carries meaning. The gap between those two questions is where the
    fabrications lived: a bare "Hello." is one caller turn, so it passed that gate,
    reached the classifier, and the classifier — asked to pick an outcome label for a
    call that had no outcome — invented one along with the conversation that would
    justify it.

    Measured on institute 3716991c, 2026-09-09: 31 of 77 calls had the caller
    contributing three words or fewer, and 13 of those were stamped with a decisive
    disposition. Call ee49966e is the limit case — 8 seconds, caller said only
    "Hello.", the bot's own opening line still mid-sentence, and the report claimed a
    named prospect had agreed to a demo at a specific time, ran 50 members on Zoom and
    distributed links by hand. Every one of those facts was generated, and the
    fabricated meetingRequested/meetingDatetimeIso pair also walked it past
    _drop_unevidenced_booking.

    A call failing this test is NOT a judgement that the lead is uninterested — it is
    a refusal to guess. It routes to Incomplete and therefore to retry, which is what
    should happen to someone who picked up and never got a word in.
    """
    words = [w.strip(_WORD_STRIP) for w in
             " ".join(_caller_turns(outcome)).casefold().split()]
    return any(w and w not in _GREETING_WORDS and w not in _AFFIRMATIVE_WORDS
               for w in words)


def _status(outcome: CallOutcome) -> str:
    # The lead answered (the WS only opens on answer); "completed" iff they
    # actually spoke — a dead-air pickup classifies as no-answer downstream.
    # Bracketed turns are SYNTHETIC (the "[unclear sound from the caller]"
    # backchannel cue) — counting them marked dead-air pickups "completed",
    # which admin_core's classifier treats as a real connect (workflow resumes,
    # no retry). Only real transcribed words count.
    said_something = any(
        t["role"] == "user" and t.get("text") and not t["text"].lstrip().startswith("[")
        for t in outcome.transcript
    )
    if said_something:
        return "completed"
    # A pipeline crash before anyone spoke is OUR failure, not the lead not
    # answering: "failed" keeps the call log honest (mapStatus: failed→FAILED,
    # while an unknown status would stamp COMPLETED) and still lands in the
    # classifier's not-connected → retry path, which is right for a crash.
    if outcome.crashed:
        return "failed"
    return "no-answer"


# ── failed-report spool ──────────────────────────────────────────────────────
# The report is the linchpin binding a call to its lead (disposition, workflow
# resume, retry accounting, billing). Two inline POST attempts already exist;
# when both fail (admin_core deploy window, network blip) the report used to be
# LOST — the paused CALL_AI workflow then sat until its safety timeout. Failed
# reports now spool to disk (on the tts-cache volume, so they survive restarts)
# and a background sweeper re-posts them every minute for up to 24h.

# Deliberately SHORT (default 20 min, env-overridable). A report re-posted late
# is processed FRESH by admin_core (it dedupes per call_uuid, not per lead), and
# applyDecision writes lead status with NO recency guard — so a stale no-answer/
# failed report delivered AFTER a newer call already advanced the lead would
# regress it (e.g. QUALIFIED → Retry-Pending). The CALL_AI redial cadence is
# ~120 min by default; capping the spool well under that keeps a spooled report
# landing before the next dial completes, so it can't clobber a newer outcome.
# Covers ordinary transient failures (deploy windows ~6-10 min, LB blips); a
# longer admin_core outage parks reports as .dead (logged CRITICAL) — a rare,
# loud, manually-recoverable case, still strictly better than the pre-spool loss.
_SPOOL_MAX_AGE_SECS = float(os.environ.get("REPORT_SPOOL_MAX_AGE_SECS", "").strip() or 20 * 60)
_SPOOL_SWEEP_INTERVAL_SECS = 60.0


def _spool_path(corr: str) -> str:
    safe = re.sub(r"[^A-Za-z0-9_-]", "_", corr or "unknown")[:80]
    return os.path.join(get_settings().report_spool_dir, f"{safe}.json")


def spool_report(institute_id: Optional[str], token: Optional[str],
                 payload: Dict[str, Any]) -> Optional[str]:
    """Persist a failed report for the sweeper. Returns the path or None."""
    try:
        d = get_settings().report_spool_dir
        os.makedirs(d, exist_ok=True)
        path = _spool_path(str(payload.get("correlationId") or ""))
        rec = {"instituteId": institute_id, "token": token,
               "payload": payload, "spooledAt": time.time()}
        tmp = f"{path}.{os.getpid()}.tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(rec, f)
        os.replace(tmp, path)
        logger.error("report spooled for retry corr=%s -> %s",
                     payload.get("correlationId"), path)
        return path
    except Exception:
        logger.exception("report spool write failed corr=%s", payload.get("correlationId"))
        return None


async def sweep_report_spool() -> tuple:
    """One pass over the spool: re-POST each report, delete on success, park as
    .dead past 24h. Returns (posted, remaining) for logging/tests."""
    d = get_settings().report_spool_dir
    try:
        names = [n for n in os.listdir(d) if n.endswith(".json")]
    except FileNotFoundError:
        return (0, 0)
    # Load then order by spooledAt (= call-end time), NOT filename (= corr, which
    # is random): if several reports are queued, the OLDEST call's outcome must
    # deliver first so a newer call's status can't be overwritten by a stale one.
    loaded = []
    posted = remaining = 0
    for name in names:
        path = os.path.join(d, name)
        try:
            with open(path, "r", encoding="utf-8") as f:
                loaded.append((path, json.load(f)))
        except Exception:
            logger.exception("spool: unreadable %s — parking as .dead", name)
            with contextlib.suppress(Exception):
                os.replace(path, path + ".dead")
    def _spooled_at(rec: Dict[str, Any]) -> float:
        # Defensive: a corrupt non-numeric spooledAt must not raise inside sort()
        # and stall the ENTIRE sweep every minute (spool_report only ever writes a
        # float, so this is belt-and-suspenders). Unknown → 0.0 = deliver first.
        try:
            return float(rec.get("spooledAt") or 0)
        except (TypeError, ValueError):
            return 0.0

    for path, rec in sorted(loaded, key=lambda pr: _spooled_at(pr[1])):
        ok = await admin_core.post_report(
            rec.get("instituteId"), rec.get("token"), rec.get("payload") or {})
        if ok:
            posted += 1
            with contextlib.suppress(Exception):
                os.remove(path)
            logger.info("spool: report delivered corr=%s",
                        (rec.get("payload") or {}).get("correlationId"))
        elif time.time() - float(rec.get("spooledAt") or 0) > _SPOOL_MAX_AGE_SECS:
            logger.critical("spool: report UNDELIVERABLE past max age (%.0fs) corr=%s — parking "
                            "as .dead (lead outcome lost; investigate admin_core webhook)",
                            _SPOOL_MAX_AGE_SECS, (rec.get("payload") or {}).get("correlationId"))
            with contextlib.suppress(Exception):
                os.replace(path, path + ".dead")
        else:
            remaining += 1
    return (posted, remaining)


async def report_spool_sweeper() -> None:
    """Lifespan background task: retry spooled reports forever."""
    while True:
        await asyncio.sleep(_SPOOL_SWEEP_INTERVAL_SECS)
        try:
            posted, remaining = await sweep_report_spool()
            if posted or remaining:
                logger.info("spool sweep: posted=%d remaining=%d", posted, remaining)
        except asyncio.CancelledError:
            raise
        except Exception:
            logger.exception("spool sweep failed")


async def _ladder_tts_cache(outcome: CallOutcome, diag_blob) -> None:
    """Hand this call's cache candidates to the ledger, off the event loop.

    Total by construction. A cache that learns nothing saves no money, which is a
    very different order of problem from a report that never lands — so nothing
    here may raise, and nothing here may delay the post.
    """
    try:
        cands = getattr(outcome, "tts_candidates", None)
        if cands is None:
            return
        # The PLAYED transcript: assistant entries recorded by
        # PlayedTranscriptRecorder, which sits after transport.output() and so
        # holds only text the transport released at playout position.
        played = " ".join(t.get("text") or "" for t in outcome.transcript
                          if t.get("role") == "assistant")
        blob = diag_blob or {}

        # ONE line per call with the whole story. This is what you grep during a
        # rollout: the diagnostics blob has the same numbers, but reaching it means
        # opening a call in the UI, and the first question is always "is it hitting
        # at all". Only emitted when the cache actually ran — a line of zeroes for
        # every OFF agent would bury the calls that matter.
        tts = blob.get("tts") or {}
        if tts.get("cacheHits") is not None:
            hits, misses = tts.get("cacheHits") or 0, tts.get("cacheMisses") or 0
            total = hits + misses
            logger.info(
                "tts-cache: call summary corr=%s agent=%s hits=%d misses=%d rate=%s "
                "chars_saved=%s secs_saved=%s",
                outcome.corr,
                (outcome.context.get("agent") or {}).get("name") or "?",
                hits, misses,
                f"{(hits / total * 100):.0f}%" if total else "n/a",
                tts.get("cacheCharsSaved"), tts.get("cacheSecsSaved"))

        n = await asyncio.to_thread(
            cands.flush, played_text=played,
            verdict_faults=blob.get("faults") or [],
            health=blob.get("health") or "")
        if n:
            logger.info("tts-cache: laddered %d sentence(s) corr=%s", n, outcome.corr)
            # Render now rather than on the next tick: the sentence this call just
            # qualified should be available to the NEXT call, not five minutes of
            # calls later. The sweeper still defers if the box is carrying load.
            from . import ttswarm
            ttswarm.request_sweep()
    except Exception:
        logger.exception("tts-cache: laddering failed corr=%s", outcome.corr)


async def _judge_call(outcome: CallOutcome) -> Dict[str, Any]:
    """Everything the report concludes about a call: the gates, the analysis and every
    guard, in their fixed order. Nothing is posted or stored here, so a past call can be
    judged again from its saved transcript exactly as a live one is."""
    ctx = outcome.context
    # Never let the classifier judge a call the caller never took part in — see
    # _is_conversation — nor one where their only words were a greeting or a bare
    # "yes" — see _has_substance. Skipping _analyze also saves the LLM round trip on
    # the 17% of dials that are answering machines.
    #
    # Two independent kill-switches because the gates carry different risk: the
    # caller-turn test has been live for months, the substance floor is newer and
    # strictly stricter. REPORT_REQUIRE_SUBSTANCE=false reverts only the new gate.
    s = get_settings()
    no_turn = s.report_require_conversation and not _is_conversation(outcome)
    no_substance = s.report_require_substance and not _has_substance(outcome)
    if no_turn or no_substance:
        # Distinct summaries on purpose: these two reasons are told apart by
        # fingerprinting ai_summary when auditing a batch, and collapsing them would
        # hide which gate is carrying the volume.
        if no_turn:
            reason = "no caller turn captured"
            summary = "No two-sided conversation took place (no caller turn captured)."
        else:
            reason = "caller said nothing beyond a greeting or bare acknowledgement"
            summary = ("No substantive conversation took place (caller said nothing "
                       "beyond a greeting or bare acknowledgement).")
        logger.info("report: %s corr=%s (%d caller turns) — forcing %s, skipping analysis",
                    reason, outcome.corr, len(_caller_turns(outcome)), _INSUFFICIENT)
        analysis = {
            "disposition": _INSUFFICIENT,
            "summary": summary,
            "leadRating": None, "extractedQa": {}, "callbackRequested": False,
            "callbackTimeText": None, "meetingRequested": False,
            "meetingDatetimeIso": None, "meetingDatetimeText": None, "meetingType": None,
            **_NO_SENDS,
            # No recommendation is made here — the analyser never ran, and a caller
            # who said nothing gives a counsellor nothing to decide on. The gist
            # still says so in plain words, and says what happens next, so the
            # counsellor is not left guessing why the cell is otherwise empty.
            **_NO_FOLLOW_UP,
            "followUpGist": ("Nothing to go on — " + reason
                             + "; the AI will retry, no manual call needed yet."),
        }
    else:
        analysis = await _analyze(outcome)
        _drop_unevidenced_booking(analysis, outcome.corr)
        _drop_unanswered_proposal(analysis, outcome)
        # G5: a booking needs the caller's own quoted yes to that day and time.
        _require_quoted_yes(analysis, outcome, list((ctx.get("agent") or {}).get("dispositions") or []))
        _drop_unevidenced_interest(analysis, outcome)
        # BEFORE the callback promotion: a caller who wants it and asks to be rung
        # later is an enquiry whose timing is open, and the callback flag still rides.
        await _promote_evidenced_interest(s, analysis, outcome, ctx.get("agent") or {})
        # AFTER the booking and interest guards: a callback label like "Follow_Up_Scheduled"
        # reads as booking-shaped to them, and a caller who asked for a call-back
        # must not be degraded to a failed call on the way through.
        _promote_callback(analysis, outcome,
                          list((ctx.get("agent") or {}).get("dispositions") or []))
        # LAST, so "not now, call me later" stays a callback and never becomes a refusal.
        _promote_evidenced_refusal(analysis, outcome, ctx.get("agent") or {})
        for note in (_UNJUDGED, _RUN):
            analysis.pop(note, None)
        _sanitize_follow_up(analysis, outcome.corr)
    return analysis


async def build_and_post_report(outcome: CallOutcome, call_uuid: Optional[str]) -> bool:
    ctx = outcome.context
    analysis = await _judge_call(outcome)
    agent = ctx.get("agent") or {}
    _sanitize_sends(analysis, outcome, agent, outcome.corr)

    payload: Dict[str, Any] = {
        "call_uuid": call_uuid or f"vai-{outcome.corr}",
        "correlationId": outcome.corr,
        "direction": ctx.get("direction") or "OUTBOUND",
        "campaignType": "inbound" if (ctx.get("direction") or "").upper() == "INBOUND" else "outbound",
        "campaignId": agent.get("id") or "default",
        "status": _status(outcome),
        "durationSeconds": outcome.duration_seconds(),
        "callStart": dt.datetime.fromtimestamp(
            outcome.connected_at, tz=dt.timezone.utc
        ).isoformat().replace("+00:00", "Z"),
        "disposition": analysis.get("disposition"),
        # Diagnosis only. Set when a guard overrode the model (dispositionRawLabel = a
        # label outside the agent's vocabulary, dispositionDowngradedFrom = a booking
        # claim we refused, dispositionPromotedFrom = the "no conclusion" we replaced).
        # dispositionWouldBe / dispositionWouldBeWhy: the refusal correction in watch
        # mode, what it would have filed and on which words, so it can be counted on
        # real calls before anyone switches it on. admin_core's parser reads named keys
        # and ignores the rest, so these ride along in raw_payload and answer "what did
        # the model actually say before we overruled it?" without a schema change or a
        # transcript read.
        "dispositionRawLabel": analysis.get("dispositionRawLabel"),
        "dispositionDowngradedFrom": analysis.get("dispositionDowngradedFrom"),
        "dispositionPromotedFrom": analysis.get("dispositionPromotedFrom"),
        "dispositionWouldBe": analysis.get("dispositionWouldBe"),
        "dispositionWouldBeWhy": analysis.get("dispositionWouldBeWhy"),
        # The counsellor's one-sentence answer to "do I call this lead myself?",
        # shown under the disposition. followUp only colours it and filters on it.
        # NULL = not assessed; never read it as CALL.
        "followUp": analysis.get("followUp"),
        "followUpGist": analysis.get("followUpGist"),
        # MEASURED caller engagement. admin_core routes an unjudged-but-engaged call
        # to a human off this number rather than off the model's label — see
        # AiCallOutcomeClassifier. Always present, including on the gated paths where
        # no analysis ran at all.
        "callerWordCount": _caller_word_count(outcome),
        "leadRating": analysis.get("leadRating"),
        "summary": analysis.get("summary"),
        "extractedQa": analysis.get("extractedQa") or {},
        "callbackRequested": bool(analysis.get("callbackRequested")),
        "callbackTimeText": analysis.get("callbackTimeText"),
        # Meeting intent → admin_core auto-books on the agent's linked booking page.
        "meetingRequested": bool(analysis.get("meetingRequested")),
        "meetingDatetimeIso": analysis.get("meetingDatetimeIso"),
        "meetingDatetimeText": analysis.get("meetingDatetimeText"),
        "meetingType": analysis.get("meetingType"),
        # Artefacts the caller ACCEPTED on the call. admin_core resolves each against
        # the agent's send rules and creates the real WhatsApp/email/meeting action.
        "promisedSends": analysis.get("promisedSends") or [],
        "declinedSends": analysis.get("declinedSends") or [],
        "conditionsMet": analysis.get("conditionsMet") or [],
        "whatsappNumber": analysis.get("whatsappNumber"),
        "email": analysis.get("email"),
        "transferAttempted": outcome.transfer_requested,
        "transferStatus": "registered" if outcome.transfer_registered
                          else ("failed" if outcome.transfer_requested else None),
        # True when the pipeline crashed mid-call — observability for "completed"
        # calls whose conversation was cut short by US rather than the caller.
        "systemError": bool(outcome.crashed),
        # Per-call technical diagnostics: a health verdict + named fault codes +
        # the counters behind them. admin_core's report parser is lenient and
        # stores the verbatim body in ai_call_result.raw_payload, so this is
        # queryable the day it ships, before any backend change. Total by
        # construction — a diagnostics bug must never cost us the report.
        "diagnostics": _diagnostics_blob(outcome),
        # With the opening the caller cut or hung up on, as far as it played
        # (transcript_with_cut_opening) — without it those calls read as if the
        # agent had never spoken.
        "transcript": _transcript_text(transcript_with_cut_opening(outcome)) or None,
        # The same lines with WHEN they were said (seconds since connect), for
        # the dashboard's chat-style transcript that follows the recording.
        # admin_core keeps the verbatim body in ai_call_result.raw_payload.
        "transcriptTurns": transcript_turns(transcript_with_cut_opening(outcome)),
        "phoneNumber": ctx.get("leadPhone"),
        "customerName": ctx.get("leadName"),
        # Prior-attempt counter computed by admin_core at context time — feeds the
        # outcome classifier's exhaustion path (priorAttempts).
        "callRetry": ctx.get("callRetry"),
        # correlationId also rides metadata — the Aavtaar-convention round-trip
        # path AiVoiceWebhookService/OutcomeProcessor read.
        "metadata": {
            "correlationId": outcome.corr,
            "subjectType": "LEAD",
            "subjectId": ctx.get("responseId"),
            # When the call actually ended (UTC ISO). Rides along even if the
            # report is delivered late by the spool sweeper, so admin_core CAN
            # (future) discount a stale report before it overwrites a newer
            # outcome's lead status — the out-of-order-clobber guard (deep-review W3).
            "reportGeneratedAt": dt.datetime.fromtimestamp(
                outcome.ended_at or time.time(), tz=dt.timezone.utc
            ).isoformat().replace("+00:00", "Z"),
        },
    }
    # Why the analysis failed (or what the primary did before the fallback answered).
    # Top level AND inside diagnostics, which is what the call panel reads: the
    # 2026-11-19 burst could not be diagnosed once the pod logs were gone.
    if analysis.get("analysisError"):
        payload["analysisError"] = analysis["analysisError"]
        if isinstance(payload.get("diagnostics"), dict):
            payload["diagnostics"]["analysisError"] = analysis["analysisError"]
    ok = await admin_core.post_report(ctx.get("instituteId"), ctx.get("webhookToken"), payload)
    if not ok:
        spool_report(ctx.get("instituteId"), ctx.get("webhookToken"), payload)
    logger.info("report posted corr=%s ok=%s disposition=%s status=%s",
                outcome.corr, ok, payload["disposition"], payload["status"])

    # AFTER the post, deliberately. The speech cache learns only from calls that
    # worked, and _diagnostics_blob above already froze the verdict this needs —
    # but laddering writes to SQLite, which can block on the sweeper's lock for
    # up to the connect timeout. A report that lands late strands a paused
    # CALL_AI workflow; a sentence learned late costs one vendor render. Those
    # are not the same order of problem, so the report goes first.
    await _ladder_tts_cache(outcome, payload.get("diagnostics"))
    return ok
