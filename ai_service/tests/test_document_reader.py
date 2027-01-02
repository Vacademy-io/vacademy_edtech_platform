"""Offline tests for reading onboarding papers (services/document_reader.py and
POST /ai-service/internal/documents/v1/read). No network, no DB."""
from __future__ import annotations

import io
import json
import os
import sys
from pathlib import Path

os.environ.setdefault("OPENROUTER_API_KEY", "or-platform")
sys.path.insert(0, str(Path(__file__).resolve().parent.parent.parent))

import pytest  # noqa: E402
from fastapi import FastAPI  # noqa: E402
from fastapi.testclient import TestClient  # noqa: E402
from PIL import Image  # noqa: E402

from ai_service.app.config import get_settings  # noqa: E402
from ai_service.app.routers import internal_documents  # noqa: E402
from ai_service.app.services import document_reader, llm_router  # noqa: E402

TOKEN = {"X-Internal-Service-Token": "svc-secret"}
URL = "/ai-service/internal/documents/v1/read"
DETAILS = [{"key": "name", "label": "Full name"}, {"key": "dob", "label": "Date of birth", "is_date": True}]
BODY = {"institute_id": "i1", "document_name": "Birth certificate", "file_ids": ["f1"], "details": DETAILS}


def _photo(size=(3000, 2000), orientation=None) -> bytes:
    out = io.BytesIO()
    img = Image.new("RGB", size, "white")
    exif = img.getexif()
    if orientation:
        exif[0x0112] = orientation
    img.save(out, "JPEG", exif=exif)
    return out.getvalue()


def _pdf(pages: int, password: str = "") -> bytes:
    fitz = pytest.importorskip("fitz")
    doc = fitz.open()
    for i in range(pages):
        doc.new_page().insert_text((72, 72), f"page {i}")
    if password:
        return doc.tobytes(encryption=fitz.PDF_ENCRYPT_AES_256, user_pw=password, owner_pw=password)
    return doc.tobytes()


def test_photo_is_turned_upright_and_shrunk():
    page = document_reader.to_pages([_photo(orientation=6)])[0]
    with Image.open(io.BytesIO(page)) as img:
        assert img.height > img.width
        assert max(img.size) == document_reader.MAX_EDGE_PX


def test_pages_stop_at_the_limit_across_files():
    assert len(document_reader.to_pages([_photo((50, 50)), _pdf(20)])) == document_reader.MAX_PAGES


@pytest.mark.parametrize("data", [b"not a file", b"%PDF-1.7 broken"])
def test_a_damaged_file_is_unreadable(data):
    with pytest.raises(document_reader.DocumentUnreadable):
        document_reader.to_pages([data])


def test_a_locked_pdf_is_unreadable():
    with pytest.raises(document_reader.DocumentUnreadable):
        document_reader.to_pages([_pdf(1, "secret")])


def test_only_asked_for_details_survive_and_blanks_are_empty():
    answer = document_reader.parse_answer("```json\n" + json.dumps({
        "looks_right": True, "seen_as": "a cat", "clear": "yes",
        "values": {"name": " Asha   Rao ", "dob": "not visible", "caste": "x"}}) + "\n```", DETAILS)
    assert answer == {"looks_right": True, "seen_as": None, "clear": None, "values": {"name": "Asha Rao", "dob": None}}


@pytest.fixture
def client(monkeypatch):
    monkeypatch.setattr(get_settings(), "internal_service_token", "svc-secret")
    monkeypatch.setattr(internal_documents, "_models", lambda: ["m1", "m2"])
    monkeypatch.setattr(internal_documents, "_can_pay", lambda body, model: True)
    charged = []
    monkeypatch.setattr(internal_documents, "_charge", lambda body, model, usage: charged.append((model, usage)))

    async def fetch(_file_id):
        return _photo((100, 80))

    monkeypatch.setattr(internal_documents, "_fetch", fetch)
    app = FastAPI()
    app.include_router(internal_documents.router, prefix="/ai-service")
    c = TestClient(app)
    c.charged = charged
    return c


def _model_says(monkeypatch, *replies):
    seen, queue = [], list(replies)

    async def fake(payload, use_case=None, models=None, **_kw):
        seen.append((payload, models))
        reply = queue.pop(0)
        if isinstance(reply, Exception):
            raise reply
        return llm_router.ChainResult(content=reply, model="m1", router="openrouter",
                                      usage={"prompt_tokens": 10, "completion_tokens": 2, "total_tokens": 12})

    monkeypatch.setattr(llm_router, "chat_with_chain", fake)
    return seen


GOOD = json.dumps({"looks_right": True, "clear": True, "values": {"name": "Asha Rao", "dob": "2010-04-01"}})


def test_needs_the_service_token(client):
    assert client.post(URL, json=BODY).status_code == 401


def test_reads_and_charges_once(client, monkeypatch):
    seen = _model_says(monkeypatch, GOOD)
    r = client.post(URL, json=BODY, headers=TOKEN)
    assert r.json()["values"] == {"name": "Asha Rao", "dob": "2010-04-01"}
    user = seen[0][0]["messages"][1]["content"]
    assert "Birth certificate" in user[0]["text"] and "dob: Date of birth (date)" in user[0]["text"]
    assert user[1]["image_url"]["url"].startswith("data:image/jpeg;base64,")
    assert client.charged == [("m1", {"prompt_tokens": 10, "completion_tokens": 2, "total_tokens": 12})]


def test_a_bad_reply_is_tried_again_and_both_calls_are_charged(client, monkeypatch):
    _model_says(monkeypatch, "sorry", GOOD)
    assert client.post(URL, json=BODY, headers=TOKEN).json()["looks_right"] is True
    assert client.charged[0][1]["total_tokens"] == 24


def test_no_credits_reads_nothing(client, monkeypatch):
    monkeypatch.setattr(internal_documents, "_can_pay", lambda body, model: False)
    seen = _model_says(monkeypatch)
    assert client.post(URL, json=BODY, headers=TOKEN).json() == {"error": "NO_CREDITS"}
    assert not seen and not client.charged


def test_every_model_down_is_reported_not_raised(client, monkeypatch):
    _model_says(monkeypatch, llm_router.ChainExhausted("document_read", []))
    r = client.post(URL, json=BODY, headers=TOKEN)
    assert r.status_code == 200 and r.json() == {"error": "UNAVAILABLE"}
