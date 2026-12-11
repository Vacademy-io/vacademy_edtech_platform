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
import contextlib
import datetime as dt
import json
from zoneinfo import ZoneInfo
import logging
import os
import re
import time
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


def _label_meaning(agent: Dict[str, Any], label: str) -> str:
    """What the agent's own script says this label means ("- Label: meaning"), or ""."""
    m = re.search(r"(?m)^[\s\-*•]*[\"`*]*" + re.escape(label)
                  + r"[\"`*]*[ \t]*[:—–][ \t]*(\S.*)$", agent.get("systemPrompt") or "")
    return m.group(1).strip()[:400] if m else ""


def _look_alike_labels(agent: Dict[str, Any]) -> List[List[tuple]]:
    """Groups of labels that differ only after their first word (Interested_Course_Named /
    Interested_No_Course), each as [(label, meaning from the agent's own script), …]. PURE.
    A group counts only when the script defines every label in it ("- Label: meaning")."""
    groups: Dict[str, List[str]] = {}
    for label in [str(d).strip() for d in (agent.get("dispositions") or []) if str(d).strip()]:
        groups.setdefault(re.split(r"[_\s]+", label)[0].casefold(), []).append(label)
    out: List[List[tuple]] = []
    for labels in groups.values():
        found = [(x, _label_meaning(agent, x)) for x in labels]
        if len(labels) > 1 and all(m for _, m in found):
            out.append(found)
    return out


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
    prompt = ("A phone call was labelled as one of these, and they are easy to confuse:\n"
              + "\n".join(f"- {x}: {meaning}" for x, meaning in group)
              + "\nWhich one is it? Judge by the CALLER's words. A one-word or cut-off reply to the "
              "assistant's question counts in full (\"computer के।\", \"business.\"). A word the caller "
              "clearly does not want, or only asks the meaning of, does not. Speech recognition misspells "
              "words, so match by sound (\"full technique\" = Polytechnic). Return ONLY JSON: "
              f"{{\"disposition\": one of {[x for x, _ in group]}}}\n\nTranscript:\n{transcript}\n\nJSON:")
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


# A caller turn that can be a "yes" to what the assistant asked, in its simplest forms.
_MAYBE_YES_RE = re.compile(r"\b(?:want|lena|chaht\w*|karna)\b|लेना|लेंगे|चाह|करना|करवा|करा", re.IGNORECASE)
# The assistant ending a call with "we will call later".
_ASSISTANT_LATER_RE = re.compile(
    r"बाद\s*में[^।?!.]{0,25}(?:call|कॉल|phone|फोन|बात)|\bbaad\s+m(?:e|ein)\b[^.?!]{0,25}\bcall\b|"
    r"\bcall\s+(?:you\s+)?(?:back\s+)?later\b", re.IGNORECASE)


# "Can you hear me?": a yes to that is not a yes to the offer.
_HEAR_ME_RE = re.compile(r"सुन\s*पा|सुनाई|आवा[जज़]|हेलो|हैलो|दोबारा\s*बोल|\bhello\b|\bhear\b|\bawaa?z\b|\bsun\s+pa",
                         re.IGNORECASE)


# "अच्छा" is as often "I see" as yes: not enough on its own.
_ONLY_I_SEE = frozenset({"achha", "accha", "acha", "अच्छा"})


def _yes_after_question(spoken: List[Dict[str, Any]]) -> bool:
    """A turn that can be a yes came in answer to a question of the assistant's, before the
    assistant spoke again. PURE."""
    asked = False
    for t in spoken:
        text = t["text"].casefold()
        if t["role"] == "assistant":
            asked = "?" in text
        elif asked and (_MAYBE_YES_RE.search(text)
                        or any(w.strip(_WORD_STRIP) in _AFFIRMATIVE_WORDS for w in text.split())):
            return True
    return False


def _only_said_yes(outcome: CallOutcome) -> bool:
    """The caller said nothing but greetings and yes, and one yes answered the assistant's
    question (not "can you hear me?"), after which the assistant went on. PURE.

    Needs no model, so these calls keep their label when the model is rate-limited."""
    if _has_substance(outcome):
        return False
    spoken = [t for t in outcome.transcript if t.get("text") and not t["text"].lstrip().startswith("[")]
    for i in range(1, len(spoken) - 1):
        asked, reply, then = spoken[i - 1:i + 2]
        if (asked["role"], reply["role"], then["role"]) != ("assistant", "user", "assistant"):
            continue
        question = re.findall(r"[^।?!.]*\?", asked["text"])
        if (question and not _HEAR_ME_RE.search(question[-1]) and "?" not in reply["text"]
                and any(w.strip(_WORD_STRIP) in _AFFIRMATIVE_WORDS - _ONLY_I_SEE
                        for w in reply["text"].casefold().split())):
            return True
    return False


def _second_look(analysis: Dict[str, Any], outcome: CallOutcome) -> List[str]:
    """The labels worth one more question for this call, or []. PURE.

    Only for an agent whose own script defines a pair of interested labels AND the other
    label at stake: such a script has a label for "yes, and nothing more", which the general
    evidence rules (a bare "haan" is not interest) can never give it.
      * Incomplete, though the caller may have said yes to the assistant's question;
      * Not_Interested, though the assistant closed with "we will call later"."""
    agent = outcome.context.get("agent") or {}
    pair = next((g for g in _look_alike_labels(agent) if all(_is_interest_label(x) for x, _ in g)), None)
    if not pair or (_machine_markers(outcome) and _person_turns(outcome) == 0):
        return []
    label = analysis.get("disposition")
    spoken = [t for t in outcome.transcript if t.get("text") and not t["text"].lstrip().startswith("[")]
    if label == _INSUFFICIENT:
        labels = [*[x for x, _ in pair], _INSUFFICIENT] if _yes_after_question(spoken) else []
    elif _norm_label(label) == "notinterested":
        promised = any(t["role"] == "assistant" and _ASSISTANT_LATER_RE.search(t["text"]) for t in spoken)
        callback = _callback_disposition(agent.get("dispositions") or [])
        labels = [callback, label] if promised and callback else []
    else:
        labels = []
    return labels if all(_label_meaning(agent, x) for x in labels) else []


async def _settle_by_script(analysis: Dict[str, Any], outcome: CallOutcome) -> None:
    """Ask the one question _second_look found, with the agent's own script. Never raises;
    on any failure the label stands.

    Kashi Institute, 2026-12-02..11: about 1,500 people said "हाँ" to "do you want college
    admission?", were asked which course, and hung up. The script calls that
    Interested_No_Course; the report said Incomplete, so the lead got no tier and nobody
    called, though 156 of them had been told a counselor would."""
    agent = outcome.context.get("agent") or {}
    labels = _second_look(analysis, outcome)
    if not labels:
        return
    was = analysis.get("disposition")
    if was == _INSUFFICIENT and _only_said_yes(outcome):
        # The pair's label for "nothing more was said": the one the script calls no/without/undecided.
        plain = [x for x in labels if re.search(r"(?:^|_|\s)(?:no|without|undecided)(?:_|\s|$)", x, re.IGNORECASE)]
        if len(plain) == 1:
            _apply_script_label(analysis, plain[0], outcome)
            return
    s = get_settings()
    if was == _INSUFFICIENT:
        rules = (
            "- A plain yes (\"हाँ\", \"जी\", \"हाँ बोलिए\", \"ठीक है\") said right after the assistant asked whether "
            "they want it IS an answer: that is interest, even if the call ended straight after.\n"
            "- It is NOT an answer when the same call also shows they do not want it or it cannot apply: they refuse, "
            "have already done it, say they are too old, uneducated or working and not studying, joke, abuse, or ask "
            "to be left alone.\n"
            "- It is NOT an answer when it only replies to \"can you hear me?\" or \"hello?\", or when the caller is "
            "plainly talking to someone else or only noise was heard.\n"
            f"- If you are not sure, answer {_INSUFFICIENT}.\n")
    else:
        rules = (
            f"- {labels[0]} ONLY when the caller's own words say one of: they are busy or in a crowd right now, the "
            "person concerned is not there, they will ask someone or think and then tell, or please call/talk later.\n"
            f"- Everything else is {was}: \"अभी नहीं\", \"अभी नहीं करेंगे\", \"not now\", not studying, too old, "
            "working, no such child, still in school, next year, already admitted. The ASSISTANT offering to call "
            "later never turns any of these into a callback.\n"
            f"- If you are not sure, answer {was}.\n")
    prompt = ("Choose the outcome of this phone call by the assistant's own script.\n\n"
              f"SCRIPT:\n{(agent.get('systemPrompt') or '')[:12000]}\n\n"
              "Outcomes to choose from:\n"
              + "\n".join(f"- {x}: {_label_meaning(agent, x)}" for x in labels)
              + "\n\nHow to judge:\n" + rules
              + "- Judge by the CALLER's words. Speech recognition misspells words, so match by sound.\n"
              f"Return ONLY JSON: {{\"disposition\": one of {labels}}}\n\n"
              f"Transcript:\n{_transcript_text(outcome.transcript)}\n\nJSON:")
    try:
        picked = str((await _analysis_request(s, *_llm_target(s), prompt, outcome.corr))
                     .get("disposition") or "").strip()
    except Exception as e:
        logger.warning("second look at the label failed (%s) corr=%s — keeping %s",
                       _analysis_error_reason(e), outcome.corr, was)
        return
    if picked not in labels or picked == was:
        return
    _apply_script_label(analysis, picked, outcome)


def _apply_script_label(analysis: Dict[str, Any], picked: str, outcome: CallOutcome) -> None:
    was = analysis.get("disposition")
    logger.info("label %s -> %s by the agent's script corr=%s", was, picked, outcome.corr)
    analysis["disposition"] = picked
    analysis["dispositionDowngradedFrom"] = None
    if was == _INSUFFICIENT:
        analysis["summary"] = ("The caller said yes to the assistant's question. "
                               "The call ended before they gave more details."
                               if not _has_substance(outcome) else analysis.get("summary"))
        analysis["followUp"] = "CALL"
        analysis["followUpGist"] = "Worth a call — said yes on the call, but it ended before the details were settled."
    else:
        analysis["callbackRequested"] = True
        analysis["followUp"] = "CALL_LATER"
        analysis["followUpGist"] = "Call again later — not a good time, or someone else has to decide."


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
        "meetingRequested (boolean: true ONLY if the caller AGREED to a scheduled meeting, demo, "
        "visit or callback at a specific day/time — not vague 'maybe later'), "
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
        + artefact_spec + condition_spec +
        f"\nTranscript:\n{transcript}\n\nJSON:"
    )
    # 2026-11-19: 12 analyses failed in one 15-minute window (11:47-12:02 IST),
    # nothing before or after — the one analysis model was rate-limited or slow
    # for a while, and every call in that window lost its callback and its label
    # with no record of why. Now: one retry on a TRANSIENT error, then the
    # conversation's own fallback LLM, and the reason rides on the report.
    targets = [_llm_target(s)]
    fb = (getattr(s, "llm_fallback_provider", "") or "").strip()
    if fb:
        fb_target = _llm_target(s, fb)
        # Only a DIFFERENT, keyed backend: a "vertex" fallback resolves to Sarvam,
        # the same target a Sarvam primary already failed on.
        same = (fb_target[0], fb_target[2]) == (targets[0][0], targets[0][2])
        if fb_target[1] and not same:
            targets.append(fb_target)
    errors: List[str] = []
    started = time.monotonic()
    for i, (base_url, api_key, model) in enumerate(targets):
        if i > 0 and time.monotonic() - started > _FALLBACK_BUDGET_SECS:
            # The report waits on this; a pod restart meanwhile loses it outright,
            # which is worse than the heuristic. Keep the worst case near the old one.
            errors.append(f"{model}: skipped, analysis already took "
                          f"{time.monotonic() - started:.0f}s")
            break
        try:
            parsed = await _analysis_request(s, base_url, api_key, model, prompt, outcome.corr)
        except Exception as e:
            reason = _analysis_error_reason(e)
            errors.append(f"{model}: {reason}")
            more = i + 1 < len(targets)
            logger.warning("analysis failed on %s (%s) corr=%s%s", model, reason, outcome.corr,
                           " — trying the fallback model" if more else "")
            continue
        _coerce_disposition(parsed, dispositions, outcome.corr)
        await _settle_look_alike(s, (base_url, api_key, model), parsed, agent, transcript, outcome.corr)
        if errors:
            # Answered by the fallback: keep what the primary did, for the next burst.
            parsed["analysisError"] = "; ".join(errors)[:300]
        return parsed
    _note_analysis_failure(outcome.corr, errors)
    return {"disposition": _INSUFFICIENT,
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


async def _analysis_request(s, base_url: str, api_key: str, model: str, prompt: str,
                            corr: str) -> Dict[str, Any]:
    """One analysis on one model: the JSON, or an exception. Retries once on a
    transient HTTP error and once on unparseable JSON; never loops."""
    payload = {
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


def _caller_accepts_slot(text: str) -> bool:
    words = [w.strip(_WORD_STRIP) for w in text.casefold().split()]
    if any(w in _AFFIRMATIVE_WORDS or w in _SLOT_ACCEPT_WORDS for w in words):
        return True
    # Naming a time back ("5 baje", "evening better") is engaging with the slot.
    return bool(_TIME_WORD_RE.search(text))


def _proposal_unanswered(outcome: CallOutcome) -> bool:
    """True when the assistant put a day/time on the table and the CALLER never
    said one accepting or time-naming word after it.

    Measured from the transcript, because the analyser's own meetingRequested /
    meetingDatetimeIso are exactly what it gets wrong: call 8d4ba02f
    (2026-11-19, 23 s) ended on the bot's "दस मिनट दिखा दूँ, कल Friday दोपहर तीन
    बजे?" with no answer, and the model filled BOTH fields from that proposal
    ("proposed a demo … which constitutes an agreed booking"), walking straight
    through _drop_unevidenced_booking.

    Deliberately one-sided, so a real booking is never lost:
      * no assistant time mention at all, or the CALLER named a time first →
        False (their own slot, or nothing to judge — the existing guard still
        applies);
      * ANY caller acceptance or time after the FIRST assistant time mention →
        False, so "haan, 5 baje theek hai" followed by the bot's own "anything
        else?" still books, and so does a caller who named the slot themselves.
    """
    turns = [t for t in outcome.transcript
             if t.get("text") and not str(t["text"]).lstrip().startswith("[")
             and t.get("role") in ("user", "assistant")]
    # The first slot named by EITHER side. A caller who named it first proposed
    # it ("Friday 4 pm" → bot: "Booked for Friday 4 pm. Thank you!"): the bot's
    # confirmation is then the last turn, and that is a booking, not a pitch.
    first = next((i for i, t in enumerate(turns)
                  if (t["role"] == "assistant" and _SLOT_RE.search(t["text"]))
                  or (t["role"] == "user" and _TIME_WORD_RE.search(t["text"]))), None)
    if first is None or turns[first]["role"] == "user":
        return False
    return not any(t["role"] == "user" and _caller_accepts_slot(t["text"])
                   for t in turns[first + 1:])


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
    return not any(h in d for h in _BOOKING_LABEL_HINTS)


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


async def build_and_post_report(outcome: CallOutcome, call_uuid: Optional[str]) -> bool:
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
        _drop_unevidenced_interest(analysis, outcome)
        # AFTER the booking and interest guards: a callback label like "Follow_Up_Scheduled"
        # reads as booking-shaped to them, and a caller who asked for a call-back
        # must not be degraded to a failed call on the way through.
        _promote_callback(analysis, outcome,
                          list((ctx.get("agent") or {}).get("dispositions") or []))
        _sanitize_follow_up(analysis, outcome.corr)
    # Last, on purpose: the gates and guards above are right for agents with no label for a
    # bare yes; this only reopens their answer for an agent whose script has one.
    await _settle_by_script(analysis, outcome)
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
        # claim we refused). admin_core's parser reads named keys and ignores the rest,
        # so these ride along in raw_payload and answer "what did the model actually
        # say before we overruled it?" without a schema change or a transcript read.
        "dispositionRawLabel": analysis.get("dispositionRawLabel"),
        "dispositionDowngradedFrom": analysis.get("dispositionDowngradedFrom"),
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
        "transcript": _transcript_text(outcome.transcript) or None,
        # The same lines with WHEN they were said (seconds since connect), for
        # the dashboard's chat-style transcript that follows the recording.
        # admin_core keeps the verbatim body in ai_call_result.raw_payload.
        "transcriptTurns": transcript_turns(outcome.transcript),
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
