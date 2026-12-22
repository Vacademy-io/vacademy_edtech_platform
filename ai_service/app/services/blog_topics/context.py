"""Context for a post: sources the person adds next to Find topics, so topics (and the writing) can be
about something specific, not only the institute's courses.

Sources (up to MAX_SOURCES): a web page, a PDF or text file (uploaded through the media upload, given as
its public URL), a YouTube video (its captions), a video or audio file (transcribed, charged per minute),
a Knowledge Base item or a note (their text, sent by the dashboard). Reading reuses the Knowledge Base's
readers (kb.parsing: scrape, PDF with OCR for scanned pages, YouTube captions) and the platform's
transcription (openrouter_transcription).

The AI turns what was read into a context brief: a summary, the subjects, facts each with its source,
the questions it raises and search terms. Find topics uses it (its search terms seed the research, its
facts and questions become signals, grouping is told about it; mode ONLY keeps topics to the context,
WITH_INSTITUTE connects it to what the institute sells), and the writer cites its facts.

Reading runs as a job (cursor_json.context, polled); the last MAX_KEPT briefs are kept in
cursor_json.contexts so a Find or a write can name one by id. Charged to AI credits as one row.
"""
from __future__ import annotations

import asyncio
import logging
import uuid
from datetime import datetime, timezone
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, ConfigDict, Field

from . import db as btdb
from . import llm, store
from .cost import RunCost

logger = logging.getLogger(__name__)

MAX_SOURCES = 5
SOURCE_CHARS = 12_000         # of each source's text, into the brief
MAX_MEDIA_SECONDS = 30 * 60   # a longer recording is refused before any paid call
MEDIA_USD_PER_MINUTE = 0.002  # the estimate only; the real cost is what the provider reports
DIGEST_USD = 0.02
MAX_KEPT = 10
TEXT_KINDS = ("KB", "NOTE")


class ContextSource(BaseModel):
    model_config = ConfigDict(extra="ignore")
    kind: Literal["URL", "FILE", "YOUTUBE", "MEDIA", "KB", "NOTE"]
    value: str = Field(min_length=1, max_length=60_000, description="The link, or the text for KB / NOTE")
    title: Optional[str] = Field(None, max_length=200)
    minutes: Optional[float] = Field(None, ge=0, description="MEDIA: its length, when the dashboard knows it")


class ContextIn(BaseModel):
    model_config = ConfigDict(extra="ignore")
    sources: List[ContextSource] = Field(min_length=1, max_length=MAX_SOURCES)


class Fact(BaseModel):
    model_config = ConfigDict(extra="ignore")
    fact: str
    source: int = Field(description="The number of the source it comes from")


class ContextBrief(BaseModel):
    model_config = ConfigDict(extra="ignore")
    summary: str = Field(description="3-5 sentences: what this material is about and why it matters to readers")
    subjects: List[str] = Field(default_factory=list, description="Up to 8 subjects it covers")
    facts: List[Fact] = Field(default_factory=list, description="Up to 25 checkable facts it states")
    questions: List[str] = Field(default_factory=list, description="Up to 10 questions a reader would now ask")
    search_terms: List[str] = Field(default_factory=list,
                                    description="Up to 6 short searches (2-5 words) people type about this")


def estimate(ctx_in: ContextIn) -> Dict[str, Any]:
    """AI credits reading this context will cost, roughly: the summary, plus transcription per minute."""
    from .finder import estimate_credits

    minutes = sum(float(s.minutes or 10) for s in ctx_in.sources if s.kind == "MEDIA")
    per_min = float(estimate_credits(MEDIA_USD_PER_MINUTE))
    base = float(estimate_credits(DIGEST_USD))
    return {"text_credits": round(base, 2), "media_minutes": round(minutes, 1),
            "credits_per_media_minute": round(per_min, 3), "media_credits": round(per_min * minutes, 2),
            "total_credits": round(base + per_min * minutes, 2)}


async def read_source(src: ContextSource, cost: RunCost) -> Dict[str, Any]:
    """{"kind", "title", "url", "text", "ok", "error"}: never raises."""
    out: Dict[str, Any] = {"kind": src.kind, "title": src.title, "url": None, "text": "", "ok": False, "error": None}
    try:
        if src.kind in TEXT_KINDS:
            out.update(text=src.value.strip(), ok=bool(src.value.strip()))
            return out
        url = src.value.strip()
        if not url.startswith(("https://", "http://")):
            out["error"] = "That is not a link."
            return out
        out["url"] = url
        if src.kind != "MEDIA":
            from ..kb import parsing  # the Knowledge Base's readers (scrape, PDF with OCR, YouTube captions)

        if src.kind == "URL":
            doc = await parsing.parse_url(url)
        elif src.kind == "YOUTUBE":
            doc = await parsing.parse_youtube(url, purpose="kb_ingest")
        elif src.kind == "FILE":
            from ..safe_http import safe_fetch
            res = await safe_fetch(url, max_bytes=40_000_000, timeout=30.0, total_timeout=90.0)
            data, ctype = res.content, (res.headers.get("content-type") or "").lower()
            if data[:5] == b"%PDF-" or "pdf" in ctype or url.lower().split("?")[0].endswith(".pdf"):
                doc = await parsing.parse_pdf(data, extract_figures=False)
            elif ctype.startswith("text/") or url.lower().split("?")[0].endswith((".txt", ".md", ".csv")):
                doc = parsing.parse_text(data.decode("utf-8", errors="replace"))
            else:
                out["error"] = "Only PDF or text files can be read. For a Word file, save it as PDF."
                return out
        else:  # MEDIA
            from ...config import get_settings
            from ..openrouter_transcription import DurationExceeded, transcribe_media
            try:
                tr = await transcribe_media(url, api_key=get_settings().openrouter_api_key or "",
                                            max_seconds=MAX_MEDIA_SECONDS)
            except DurationExceeded:
                out["error"] = f"The recording is longer than {MAX_MEDIA_SECONDS // 60} minutes."
                return out
            cost.add_call(tr.cost_usd, search=False)
            out.update(text=tr.text, ok=bool(tr.text.strip()), minutes=round(tr.duration_seconds / 60, 1))
            if not out["ok"]:
                out["error"] = "Nothing could be heard in the recording."
            return out
        text = "\n".join(p.text for p in (doc.pages or []) if getattr(p, "text", None)).strip()
        out.update(text=text, ok=bool(text))
        if not text:
            out["error"] = "Nothing readable was found there."
    except Exception as exc:  # noqa: BLE001 - one source never stops the others
        logger.info("blog context: could not read %s: %s", src.kind, exc)
        out["error"] = "It could not be read." if src.kind != "YOUTUBE" else "Its captions could not be read."
    return out


async def digest(read: List[Dict[str, Any]], *, ctx: llm.CallContext) -> Dict[str, Any]:
    usable = [r for r in read if r["ok"]]
    if not usable:
        raise ValueError("None of the sources could be read.")
    lines = ["SOURCES:"]
    for i, r in enumerate(read, 1):
        if r["ok"]:
            lines += [f"--- {i}. {r.get('title') or r.get('url') or r['kind']}", r["text"][:SOURCE_CHARS]]
    out = await llm.ask(
        "You read material an education institute wants its blog to be about. Summarise it, list its subjects, "
        "take only facts it states (with the source number), the questions a reader would ask next, and short "
        "searches people type about it. Never add facts the material does not state.",
        "\n".join(lines), ContextBrief, purpose="context", ctx=ctx, max_tokens=2500)
    facts = []
    for f in out.facts[:25]:
        if 1 <= f.source <= len(read) and read[f.source - 1]["ok"]:
            src = read[f.source - 1]
            facts.append({"fact": f.fact.strip(), "url": src.get("url"),
                          "source": src.get("title") or src.get("url") or src["kind"].lower()})
    return {"summary": out.summary.strip(), "subjects": out.subjects[:8], "facts": facts,
            "questions": out.questions[:10], "search_terms": [t.strip().lower() for t in out.search_terms[:6] if t.strip()]}


# ----------------------------------------------------------------------
# the job, and the kept briefs
# ----------------------------------------------------------------------
_TASKS: set = set()


def _db(fn, *a, **kw):
    with btdb.session() as db:
        return fn(db, *a, **kw)


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


def sources_hash(sources: List[ContextSource]) -> str:
    """Identifies a set of sources: the blog engine re-reads its context only when this changes."""
    import hashlib
    import json
    raw = json.dumps([s.model_dump(include={"kind", "value"}) for s in sources], sort_keys=True)
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


async def read_all(sources: List[ContextSource], *, cost: RunCost, ctx: llm.CallContext) -> Dict[str, Any]:
    """Read and summarise in one go (the blog engine): {"brief", "sources"}; ValueError when none could be read."""
    read = list(await asyncio.gather(*(read_source(s, cost) for s in sources)))
    return {"brief": await digest(read, ctx=ctx), "sources": [public_source(r) for r in read]}


def public_source(r: Dict[str, Any]) -> Dict[str, Any]:
    return {k: r.get(k) for k in ("kind", "title", "url", "ok", "error", "minutes")} | {"chars": len(r.get("text") or "")}


async def run_job(agent: Dict[str, Any], job_id: str, user_id: Optional[str], ctx_in: ContextIn) -> None:
    from .finder import charge

    cost = RunCost()
    ctx = llm.CallContext(institute_id=agent["institute_id"], agent_id=agent["id"],
                          day=datetime.now(timezone.utc).date(), run=cost)
    try:
        read = list(await asyncio.gather(*(read_source(s, cost) for s in ctx_in.sources)))
        await asyncio.to_thread(_db, store.set_job, agent["id"], "context", job_id,
                                {"step": "digest", "sources": [public_source(r) for r in read]})
        brief = await digest(read, ctx=ctx)
        credits = await asyncio.to_thread(charge, agent["institute_id"], user_id, job_id, cost, kind="context",
                                          description="Blog topics: read context")
        kept = {"id": job_id, "at": _now(), "brief": brief, "sources": [public_source(r) for r in read]}
        await asyncio.to_thread(_db, store.keep_context, agent["id"], kept, MAX_KEPT)
        await asyncio.to_thread(_db, store.set_job, agent["id"], "context", job_id, {
            "status": "done", "brief": brief, "finished_at": _now(), "credits": credits})
    except Exception as exc:  # noqa: BLE001
        logger.exception("blog context: job %s failed for %s", job_id, agent["id"])
        msg = str(exc) if isinstance(exc, ValueError) else "The context could not be read right now."
        await asyncio.to_thread(_db, store.set_job, agent["id"], "context", job_id, {
            "status": "failed", "error": msg, "finished_at": _now()})


async def start(agent: Dict[str, Any], user_id: Optional[str], ctx_in: ContextIn) -> Dict[str, Any]:
    job = {"id": str(uuid.uuid4()), "status": "running", "step": "read", "started_at": _now(), "by": user_id,
           "sources": [{"kind": s.kind, "title": s.title or (s.value if s.kind not in TEXT_KINDS else None)}
                       for s in ctx_in.sources]}
    running = await asyncio.to_thread(_db, store.claim_job, agent["id"], "context", job)
    if running is not None:
        return running
    task = asyncio.get_running_loop().create_task(run_job(agent, job["id"], user_id, ctx_in),
                                                  name=f"blog-topics-context-{job['id']}")
    _TASKS.add(task)
    task.add_done_callback(_TASKS.discard)
    return job


def view(job: Dict[str, Any]) -> Dict[str, Any]:
    out = {k: job.get(k) for k in ("id", "status", "step", "error", "credits", "sources", "brief")}
    if job.get("status") == "running":
        try:
            started = datetime.fromisoformat(str(job.get("started_at")))
            if (datetime.now(timezone.utc) - started).total_seconds() > store.JOB_STALE_S["context"]:
                out.update(status="failed", error="Reading took too long. Please try again.")
        except ValueError:
            pass
    return out


def added_at(agent: Dict[str, Any], context_id: Optional[str]) -> Optional[str]:
    """When the kept context with this id was added (ISO), or None."""
    for c in (agent.get("cursor_json") or {}).get("contexts") or []:
        if context_id and c.get("id") == context_id:
            return c.get("at")
    return None


def load(agent: Dict[str, Any], context_id: Optional[str]) -> Optional[Dict[str, Any]]:
    """A kept brief by id (from the agent row already read), or None."""
    if not context_id:
        return None
    for c in (agent.get("cursor_json") or {}).get("contexts") or []:
        if c.get("id") == context_id:
            return c.get("brief")
    return None
