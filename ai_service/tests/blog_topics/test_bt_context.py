"""Context next to Find topics: reading sources, the brief, and how Find and the writer use it."""
from __future__ import annotations

import asyncio
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path
from types import SimpleNamespace

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import context, finder, llm, writer  # noqa: E402
from app.services.blog_topics.cost import RunCost  # noqa: E402


def _doc(text):
    return SimpleNamespace(pages=[SimpleNamespace(text=text)])


@pytest.fixture
def fake_parsing(monkeypatch):
    import app.services.kb.parsing as parsing

    async def parse_url(url):
        return _doc(f"page at {url}")

    async def parse_youtube(url, purpose="kb_ingest"):
        assert purpose == "kb_ingest"
        return _doc("captions of the talk")

    async def parse_pdf(data, extract_figures=True):
        assert data.startswith(b"%PDF-") and extract_figures is False
        return _doc("syllabus text")
    monkeypatch.setattr(parsing, "parse_url", parse_url)
    monkeypatch.setattr(parsing, "parse_youtube", parse_youtube)
    monkeypatch.setattr(parsing, "parse_pdf", parse_pdf)
    return parsing


def _read(kind, value, **kw):
    return asyncio.run(context.read_source(context.ContextSource(kind=kind, value=value, **kw), RunCost()))


def test_read_note_url_youtube_and_bad_links(fake_parsing):
    assert _read("NOTE", "  Weekend batch for working people ")["text"] == "Weekend batch for working people"
    assert _read("URL", "https://news.in/neet")["text"] == "page at https://news.in/neet"
    assert _read("YOUTUBE", "https://youtu.be/abcdefghijk")["text"] == "captions of the talk"
    bad = _read("URL", "news.in/neet")
    assert bad["ok"] is False and bad["error"] == "That is not a link."


def test_read_file_pdf_or_text_only(fake_parsing, monkeypatch):
    import app.services.safe_http as safe_http

    async def fetch(url, **kw):
        body = {"pdf": b"%PDF-1.7 ...", "doc": b"PK\x03\x04"}["pdf" if "pdf" in url else "doc"]
        return SimpleNamespace(content=body, headers={"content-type": "application/octet-stream"})
    monkeypatch.setattr(safe_http, "safe_fetch", fetch)
    assert _read("FILE", "https://cdn/x/syllabus.pdf")["text"] == "syllabus text"
    doc = _read("FILE", "https://cdn/x/notes.docx")
    assert doc["ok"] is False and "PDF" in doc["error"]


def test_read_media_refuses_long_recordings_and_counts_its_cost(monkeypatch):
    import app.services.openrouter_transcription as tr
    calls = {}

    async def transcribe(url, *, api_key, max_seconds=None, **kw):
        calls["max"] = max_seconds
        if "long" in url:
            raise tr.DurationExceeded(9999)
        return SimpleNamespace(text="the seminar", duration_seconds=600, cost_usd=0.01)
    monkeypatch.setattr(tr, "transcribe_media", transcribe)
    cost = RunCost()
    ok = asyncio.run(context.read_source(context.ContextSource(kind="MEDIA", value="https://cdn/a.mp3"), cost))
    assert ok["text"] == "the seminar" and ok["minutes"] == 10 and cost.summary()["usd"] == 0.01
    assert calls["max"] == context.MAX_MEDIA_SECONDS
    long = _read("MEDIA", "https://cdn/long.mp4")
    assert long["ok"] is False and "30 minutes" in long["error"]


def test_digest_keeps_facts_of_read_sources_only(monkeypatch):
    async def ask(system, user, output, *, purpose, ctx=None, max_tokens=0):
        assert "--- 2." not in user  # the unreadable source is not sent
        return context.ContextBrief(summary=" NEET pattern changes. ", subjects=["NEET 2027"],
                                    facts=[context.Fact(fact="Negative marking stays", source=1),
                                           context.Fact(fact="made up", source=2),
                                           context.Fact(fact="out of range", source=9)],
                                    questions=["Will the syllabus shrink?"], search_terms=[" NEET 2027 Pattern "])
    monkeypatch.setattr(llm, "ask", ask)
    read = [{"kind": "URL", "title": "NTA notice", "url": "https://nta.ac.in/n", "text": "...", "ok": True},
            {"kind": "URL", "title": None, "url": "https://x", "text": "", "ok": False}]
    b = asyncio.run(context.digest(read, ctx=None))
    assert b["summary"] == "NEET pattern changes." and b["search_terms"] == ["neet 2027 pattern"]
    assert b["facts"] == [{"fact": "Negative marking stays", "url": "https://nta.ac.in/n", "source": "NTA notice"}]
    with pytest.raises(ValueError):
        asyncio.run(context.digest([read[1]], ctx=None))


def test_estimate_charges_media_per_minute(monkeypatch):
    monkeypatch.setattr(finder, "estimate_credits", lambda usd=0: __import__("decimal").Decimal(str(round(usd * 100, 3))))
    est = context.estimate(context.ContextIn(sources=[
        context.ContextSource(kind="URL", value="https://a"),
        context.ContextSource(kind="MEDIA", value="https://b.mp3", minutes=20)]))
    assert est["media_minutes"] == 20 and est["credits_per_media_minute"] == 0.2
    assert est["media_credits"] == 4.0 and est["total_credits"] == 6.0
    with pytest.raises(Exception):
        context.ContextIn(sources=[context.ContextSource(kind="NOTE", value="x")] * 6)


def test_find_uses_the_context_terms_and_signals():
    ctx = {"search_terms": ["neet 2027 pattern"], "subjects": ["NEET 2027"], "questions": ["Will cutoffs rise?"]}
    brief = {"seeds": ["neet coaching", "neet 2027 pattern"], "brand": "X"}
    assert finder.context_brief(brief, ctx, only=True)["seeds"] == ["neet 2027 pattern"]
    assert finder.context_brief(brief, ctx, only=False)["seeds"] == ["neet 2027 pattern", "neet coaching"]
    sig = finder.context_signals(ctx)
    assert [s["text"] for s in sig] == ["Will cutoffs rise?", "NEET 2027"] and {s["source"] for s in sig} == {"context"}
    now = datetime.now(timezone.utc)
    assert finder._since({"last_seen_at": now.isoformat()}, now - timedelta(seconds=5))
    assert not finder._since({"last_seen_at": (now - timedelta(days=1)).isoformat()}, now - timedelta(seconds=5))


def test_writer_cites_the_context_first():
    research = {"pages": [{"url": "https://top1", "title": "Top"}], "facts": [{"fact": "f1", "url": "https://top1"}]}
    added = {"summary": "Pattern change", "facts": [{"fact": "Negative marking stays", "url": "https://nta.ac.in/n",
                                                     "source": "NTA notice"},
                                                    {"fact": "Weekend batch", "url": None, "source": "note"}]}
    out = writer.with_context(research, added)
    assert [f["fact"] for f in out["facts"]] == ["Negative marking stays", "Weekend batch", "f1"]
    assert out["pages"][-1] == {"url": "https://nta.ac.in/n", "title": "NTA notice"} and out["context"] == "Pattern change"
    text = writer._context({"id": "t", "title": "T", "primary_keyword": "k", "format": "HOW_TO"}, {}, out, None, [])
    assert "Weekend batch | from: note" in text and "CONTEXT THE INSTITUTE ADDED" in text


def test_load_finds_a_kept_context_by_id():
    agent = {"cursor_json": {"contexts": [{"id": "c1", "brief": {"summary": "s"}}]}}
    assert context.load(agent, "c1") == {"summary": "s"}
    assert context.load(agent, "nope") is None and context.load(agent, None) is None
