"""Files fetched from an address in a request: public websites only, safe names on disk."""
from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace

import pytest
from fastapi import HTTPException

from app.routers import external_video_generation as videos
from app.services import media_search_service, reference_file_service, safe_http
from app.services.reference_file_service import ReferenceFileService
from app.services.safe_http import FetchResult, SafeFetchError, safe_fetch_sync


def _answer(content=b"file", content_type="image/png", status=200):
    return FetchResult(url="https://site.example/x", status_code=status, headers={"content-type": content_type}, content=content)


# ── the wrapper used from threads ────────────────────────────────────────────

@pytest.mark.parametrize("url", ["http://127.0.0.1/x", "http://169.254.169.254/latest", "http://[::1]/", "http://10.0.0.8/x",
                                 "file:///etc/hosts", "http://localhost/x"])
def test_inside_addresses_are_refused(url):
    with pytest.raises(SafeFetchError):
        safe_fetch_sync(url, max_bytes=10, allow_http=True)


def test_it_can_be_called_while_a_loop_is_running():
    async def inside_a_loop():
        with pytest.raises(SafeFetchError):
            safe_fetch_sync("http://127.0.0.1/x", max_bytes=10, allow_http=True)

    asyncio.run(inside_a_loop())


# ── reference files of a video ───────────────────────────────────────────────

@pytest.mark.parametrize("name, kind, expected", [
    ("../../../etc/cron.d/job.pdf", "pdf", "ref_0.pdf"),
    ("/abs/photo.JPG", "image", "ref_0.jpg"),
    ("photo.png/../../x", "image", "ref_0.png"),
    ("noext", "image", "ref_0.png"),
])
def test_the_name_on_disk_is_ours(name, kind, expected):
    extension = Path(name).suffix.lower()
    assert reference_file_service._local_file_name(0, extension, kind) == expected


def test_a_reference_file_that_cannot_be_fetched_is_skipped(monkeypatch, tmp_path):
    asked = []

    def fetch(url, **_options):
        asked.append(url)
        raise SafeFetchError("blocked_address", "That address is not a public website.")

    monkeypatch.setattr(safe_http, "safe_fetch_sync", fetch)
    target = tmp_path / "ref_0.png"
    assert ReferenceFileService(openrouter_key="k")._download("http://10.0.0.8/a.png", target) is False
    assert asked == ["http://10.0.0.8/a.png"] and not target.exists()

    monkeypatch.setattr(safe_http, "safe_fetch_sync", lambda _url, **_o: _answer(b"png"))
    assert ReferenceFileService(openrouter_key="k")._download("https://site.example/a.png", target) is True
    assert target.read_bytes() == b"png"


# ── copying a picture into the editor ────────────────────────────────────────

@pytest.fixture
def stored(monkeypatch):
    kept = []

    class Store:
        def upload_file_content(self, **kwargs):
            kept.append(kwargs)
            return "https://cdn.example/" + kwargs["s3_key"]

    monkeypatch.setattr(media_search_service, "S3Service", Store)
    return kept


def _rehost(url="https://site.example/a.png", kind="image"):
    return media_search_service.MediaSearchService.rehost_remote_url(SimpleNamespace(), url, kind)


@pytest.mark.parametrize("code, error", [("blocked_address", ValueError), ("blocked_host", ValueError), ("bad_url", ValueError),
                                         ("too_large", ValueError), ("timeout", RuntimeError)])
def test_refused_copies_store_nothing(monkeypatch, stored, code, error):
    def fetch(_url, **_options):
        raise SafeFetchError(code, "no")

    monkeypatch.setattr(media_search_service, "safe_fetch_sync", fetch)
    with pytest.raises(error):
        _rehost()
    assert stored == []


def test_a_copy_keeps_only_media_types(monkeypatch, stored):
    monkeypatch.setattr(media_search_service, "safe_fetch_sync", lambda _url, **_o: _answer(content_type="text/html"))
    assert _rehost().endswith(".jpg")
    assert stored[0]["content_type"] == "image/jpeg"


# ── the render worker reporting back ─────────────────────────────────────────

@pytest.mark.parametrize("configured, sent", [("", ""), ("", "x"), (None, "x"), ("right", ""), ("right", "wrong")])
def test_the_render_callback_needs_the_key(monkeypatch, configured, sent):
    monkeypatch.setattr("app.config.get_settings", lambda: SimpleNamespace(render_server_key=configured))
    with pytest.raises(HTTPException) as refused:
        asyncio.run(videos.render_callback("video-1", {"status": "completed"}, x_render_key=sent, db=None))
    assert refused.value.status_code == 401


def test_the_render_callback_with_the_key_goes_on(monkeypatch):
    monkeypatch.setattr("app.config.get_settings", lambda: SimpleNamespace(render_server_key="right"))
    monkeypatch.setattr(videos, "AiVideoRepository", lambda session: SimpleNamespace(get_by_video_id=lambda _id: None))
    with pytest.raises(HTTPException) as missing:
        asyncio.run(videos.render_callback("video-1", {"status": "completed"}, x_render_key="right", db=None))
    assert missing.value.status_code == 404
