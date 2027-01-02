"""Call intelligence reuses the AI agent's live transcript instead of paying to
re-transcribe the recording (2026-12-21)."""
import asyncio
import json
import sys
from decimal import Decimal
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import pytest  # noqa: E402

from app.services import call_intelligence_service as cis  # noqa: E402
from app.services.call_intelligence_prompt import build_prompt  # noqa: E402

LIVE = ("assistant: नमस्ते! मैं काशी Institute से आरुषि बोल रही हूँ।\n"
        "user: कौन चीज का है college?\n"
        "assistant: यह काशी Institute है।\n"
        "user: ना, हम नहीं लेंगे।")


def test_relabel_maps_speakers_and_keeps_text():
    out = cis._relabel_live_transcript(LIVE)
    lines = out.splitlines()
    assert lines[0].startswith("CALLER: नमस्ते")
    assert lines[1] == "LEAD: कौन चीज का है college?"
    assert lines[3] == "LEAD: ना, हम नहीं लेंगे।"
    assert "assistant:" not in out and "user:" not in out


def test_relabel_empty_and_unlabelled():
    assert cis._relabel_live_transcript(None) == ""
    assert cis._relabel_live_transcript("  \n ") == ""
    # a continuation line without a label is kept
    assert cis._relabel_live_transcript("user: hello\nworld") == "LEAD: hello\nworld"


def test_prompt_speaker_line():
    assert "There is no speaker labelling" in build_prompt("x")
    p = build_prompt("CALLER: hi\nLEAD: no", speaker_labelled=True)
    assert "There is no speaker labelling" not in p
    assert "CALLER is the institute's AI calling agent" in p


class _Recorder:
    def __init__(self):
        self.prompt = None
        self.written = None
        self.stt_called = 0


def _wire(monkeypatch, live_raw, provider="VACADEMY_AI"):
    rec = _Recorder()

    async def fake_url(key):
        return "https://example.invalid/rec.mp3"

    monkeypatch.setattr(cis, "get_file_url", fake_url)
    monkeypatch.setattr(cis, "get_public_file_url", fake_url)
    monkeypatch.setattr(cis, "_read_call_settings", lambda iid: {
        "rating_scale": 10, "objective_hint": None, "qualities": None, "weights": None})

    def fake_live(call_log_id):
        return cis._live_transcript_from_raw(live_raw)

    monkeypatch.setattr(cis, "_live_transcript", fake_live)

    async def fake_stt(url, model):
        rec.stt_called += 1
        return {"text": "recording words", "model": model, "seconds": 40, "cost_usd": 0.001}

    monkeypatch.setattr(cis, "_transcribe_openrouter", fake_stt)
    monkeypatch.setattr(cis, "get_settings", lambda: SimpleNamespace(
        call_intel_stt_backend="openrouter", call_intel_stt_model="openai/gpt-4o-mini-transcribe",
        call_intel_use_live_transcript=True))

    real_build = cis.build_prompt

    def spy_build(transcript, **kw):
        rec.prompt = (transcript, kw)
        return real_build(transcript, **kw)

    monkeypatch.setattr(cis, "build_prompt", spy_build)

    async def fake_gen(prompt, models, label=None):
        return json.dumps({"short_update": "ok"}), "z-ai/glm-5.3-flash", {"prompt_tokens": 1, "completion_tokens": 1}

    monkeypatch.setattr(cis.llm_json, "generate_json", fake_gen)
    monkeypatch.setattr(cis, "_analysis_models", lambda: ["z-ai/glm-5.3-flash"])
    monkeypatch.setattr(cis, "_llm_cost_usd", lambda m, u: 0.0001)
    monkeypatch.setattr(cis, "_columns_from_analysis", lambda *a, **k: {"model": "z-ai/glm-5.3-flash"})

    def fake_write(row_id, call_log_id, institute_id, counsellor, cost, columns, data, *, llm_usage=None, stt_usage=None):
        rec.written = {"cost": cost, "data": data, "stt_usage": stt_usage}

    monkeypatch.setattr(cis, "_deduct_and_write", fake_write)

    class _NullDb:
        def __enter__(self):
            return SimpleNamespace(execute=lambda *a, **k: None)

        def __exit__(self, *a):
            return False

    monkeypatch.setattr(cis, "db_session", lambda: _NullDb())

    async def no_notify(*a):
        return None

    monkeypatch.setattr(cis, "_notify_engagement", no_notify)
    monkeypatch.setattr(cis, "_mark", lambda *a, **k: (_ for _ in ()).throw(AssertionError(f"marked {a} {k}")))
    claimed = {"id": "row1", "call_log_id": "cl1", "institute_id": "inst1",
               "recording_storage_key": "k", "recording_private": True,
               "provider_type": provider, "duration_seconds": 40}
    return rec, claimed


def test_ai_call_uses_live_transcript_and_skips_stt(monkeypatch):
    rec, claimed = _wire(monkeypatch, LIVE)
    asyncio.run(cis.process_one(claimed))
    assert rec.stt_called == 0
    transcript, kw = rec.prompt
    assert transcript.startswith("CALLER:") and "LEAD: ना, हम नहीं लेंगे।" in transcript
    assert kw["speaker_labelled"] is True
    assert rec.written["cost"] == Decimal("0")
    assert rec.written["stt_usage"]["source"] == "live_call_transcript"
    assert "model" not in rec.written["stt_usage"]  # no STT usage row is written
    assert rec.written["data"]["transcript"].startswith("CALLER:")


def test_ai_call_without_live_transcript_falls_back_to_recording(monkeypatch):
    rec, claimed = _wire(monkeypatch, None)
    asyncio.run(cis.process_one(claimed))
    assert rec.stt_called == 1
    transcript, kw = rec.prompt
    assert transcript == "recording words" and kw["speaker_labelled"] is False


def test_switch_off_always_transcribes_recording(monkeypatch):
    rec, claimed = _wire(monkeypatch, LIVE)
    monkeypatch.setattr(cis, "get_settings", lambda: SimpleNamespace(
        call_intel_stt_backend="openrouter", call_intel_stt_model="openai/gpt-4o-mini-transcribe",
        call_intel_use_live_transcript=False))
    asyncio.run(cis.process_one(claimed))
    assert rec.stt_called == 1 and rec.prompt[1]["speaker_labelled"] is False


def test_human_call_never_uses_live_transcript(monkeypatch):
    rec, claimed = _wire(monkeypatch, LIVE, provider="PLIVO")
    monkeypatch.setattr(cis, "_check_credits", lambda iid, d: {"sufficient": True, "cost": Decimal("0.15"), "balance": 10})
    asyncio.run(cis.process_one(claimed))
    assert rec.stt_called == 1 and rec.prompt[1]["speaker_labelled"] is False
