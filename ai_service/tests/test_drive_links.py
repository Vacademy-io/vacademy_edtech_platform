"""
Google Drive share links in the importers (course PDFs / images and website images).

Admins paste the link Drive's Share button gives them; it answers an HTML viewer
page, so it must be turned into the download form. A file that is not shared
publicly answers a sign-in page, which gets its own message instead of
"unsupported content type".
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
sys.path.insert(0, str(Path(__file__).resolve().parent))

import httpx  # noqa: E402
import pytest  # noqa: E402
from app.services import course_builder_data as cbd  # noqa: E402
from app.services import safe_http  # noqa: E402
from app.services.drive_links import (  # noqa: E402
    DRIVE_FOLDER,
    DRIVE_NOT_SHARED,
    GOOGLE_EDITOR_DOC,
    drive_download_url,
    drive_link_problem,
)

FILE_ID = "1AbCdEfGhIjKlMnOpQrStUv-Wx"
DOWNLOAD = f"https://drive.google.com/uc?export=download&id={FILE_ID}"


@pytest.mark.parametrize("url", [
    f"https://drive.google.com/file/d/{FILE_ID}/view?usp=sharing",
    f"https://drive.google.com/file/d/{FILE_ID}/view",
    f"https://drive.google.com/file/d/{FILE_ID}/edit?usp=drive_link",
    f"https://drive.google.com/file/d/{FILE_ID}",
    f"https://drive.google.com/open?id={FILE_ID}",
])
def test_drive_share_links_become_download_links(url):
    assert drive_download_url(url) == DOWNLOAD


def test_a_resource_key_is_kept():
    url = f"https://drive.google.com/file/d/{FILE_ID}/view?usp=sharing&resourcekey=0-AbC_d-9"
    assert drive_download_url(url) == f"{DOWNLOAD}&resourcekey=0-AbC_d-9"


@pytest.mark.parametrize("url", [
    "https://example.com/file/d/abcdefghijkl/view",       # not Drive
    f"http://drive.google.com/file/d/{FILE_ID}/view",      # not https: refused elsewhere, never rewritten
    "https://drive.google.com/drive/my-drive",             # no file id
    "https://drive.usercontent.google.com/download?id=abcdefghijkl&export=download",  # already a download
    # Links that already download stay exactly as they are (export=view, resourcekey, confirm…).
    f"https://drive.google.com/uc?id={FILE_ID}&export=download",
    f"https://drive.google.com/uc?export=view&id={FILE_ID}&resourcekey=0-abc",
    f"https://drive.google.com/u/0/uc?id={FILE_ID}&export=download&confirm=t",
    f"https://docs.google.com/uc?export=view&id={FILE_ID}",
])
def test_other_links_are_left_alone(url):
    assert drive_download_url(url) == url


def test_folders_and_google_editor_docs_are_named():
    assert drive_link_problem("https://drive.google.com/drive/folders/1AbCdEfGhIjKl?usp=sharing") == DRIVE_FOLDER
    assert drive_link_problem("https://docs.google.com/document/d/1AbCdEfGhIjKl/edit") == GOOGLE_EDITOR_DOC
    assert drive_link_problem("https://docs.google.com/presentation/d/1AbCdEfGhIjKl/") == GOOGLE_EDITOR_DOC
    # An export link is a real file download: it is never refused.
    assert drive_link_problem("https://docs.google.com/document/d/1AbCdEfGhIjKl/export?format=pdf") is None
    assert drive_link_problem("https://docs.google.com/presentation/d/1AbCdEfGhIjKl/export/pdf") is None
    assert drive_link_problem(f"https://drive.google.com/file/d/{FILE_ID}/view") is None
    assert drive_link_problem("https://example.com/folders/x") is None


def _serve(monkeypatch, body, ctype):
    seen = []

    async def _fetch(url, **kw):
        seen.append(url)
        return safe_http.FetchResult(url=url, status_code=200, headers=httpx.Headers({"content-type": ctype}),
                                     content=body)
    monkeypatch.setattr(safe_http, "safe_fetch", _fetch)
    return seen


@pytest.mark.asyncio
async def test_course_import_fetches_the_download_form(monkeypatch):
    seen = _serve(monkeypatch, b"%PDF-1.7 ...", "application/octet-stream")
    out = await cbd.fetch_public_file(f"https://drive.google.com/file/d/{FILE_ID}/view?usp=sharing",
                                      max_bytes=1000, allowed_types={"application/pdf": "pdf"})
    assert seen == [DOWNLOAD] and out[1:] == ("application/pdf", "pdf")


@pytest.mark.asyncio
async def test_a_private_drive_file_says_how_to_share_it(monkeypatch):
    _serve(monkeypatch, b"<html>Sign in</html>", "text/html; charset=utf-8")
    out = await cbd.fetch_public_file(f"https://drive.google.com/file/d/{FILE_ID}/view", max_bytes=1000,
                                      allowed_types={"application/pdf": "pdf"})
    assert out["error"] == "not_shared" and out["message"] == DRIVE_NOT_SHARED
    # The same HTML from any other site stays a plain wrong-type answer.
    out = await cbd.fetch_public_file("https://example.com/a.pdf", max_bytes=1000,
                                      allowed_types={"application/pdf": "pdf"})
    assert out["error"] == "wrong_type"


@pytest.mark.asyncio
async def test_a_folder_link_is_refused_before_any_download(monkeypatch):
    seen = _serve(monkeypatch, b"", "text/html")
    out = await cbd.fetch_public_file("https://drive.google.com/drive/folders/1AbCdEfGhIjKl", max_bytes=1000,
                                      allowed_types={"application/pdf": "pdf"})
    assert out["error"] == "bad_request" and out["message"] == DRIVE_FOLDER and seen == []


@pytest.mark.asyncio
async def test_website_import_image_handles_drive_links(monkeypatch):
    from app.services import assistant_tools_website_edit as edit_mod
    from test_website_edit_tool import ctx

    seen = _serve(monkeypatch, b"<html>Sign in</html>", "text/html")
    out = json.loads(await edit_mod.execute_website_edit(
        {"action": "import_image", "url": f"https://drive.google.com/file/d/{FILE_ID}/view?usp=sharing"}, ctx()))
    assert seen == [DOWNLOAD]
    assert out["error"] == "not_shared" and out["message"] == DRIVE_NOT_SHARED


@pytest.mark.asyncio
async def test_import_pdf_keeps_its_file_name_unless_one_is_given(monkeypatch):
    from app.services.assistant_tools_course_edit import execute_course_edit
    from test_course_tools import ctx

    names = []

    async def _fetch(url, **kw):
        return b"%PDF-1.7", "application/pdf", "pdf"

    async def _upload(c, content, name, ctype):
        names.append(name)
        return "file-1"
    monkeypatch.setattr(cbd, "fetch_public_file", _fetch)
    monkeypatch.setattr(cbd, "upload_to_media", _upload)
    await execute_course_edit({"action": "import_pdf", "url": "https://example.com/files/My Notes(1).PDF"}, ctx())
    await execute_course_edit({"action": "import_pdf", "url": "https://example.com/a.pdf",
                               "file_name": "Polity | Part 1 & 2"}, ctx())
    assert names == ["my_notes(1).pdf", "polity_part_1_2.pdf"]
