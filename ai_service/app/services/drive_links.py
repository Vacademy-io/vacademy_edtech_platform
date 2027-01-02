"""
Google Drive share links → direct download links, for the importers that fetch a
public file (course PDFs, course / invite images, website images).

Admins paste the link Drive's Share button gives them
(``https://drive.google.com/file/d/<id>/view?usp=sharing``). That URL answers an
HTML viewer page, so the importers used to refuse it as the wrong type and the
connected AI had to work out the ``uc?export=download`` form itself. A file that
is not shared publicly answers a Google sign-in page instead; that case gets its
own message so the admin knows what to change.
"""
from __future__ import annotations

import re
from typing import Optional
from urllib.parse import parse_qs, urlsplit

_DRIVE_HOSTS = ("drive.google.com", "docs.google.com")
_FILE_PATH_RE = re.compile(r"^/file/d/([A-Za-z0-9_-]{10,})(?:/|$)")
_ID_RE = re.compile(r"^[A-Za-z0-9_-]{10,}$")
#: A Docs / Sheets / Slides editor or viewer page (HTML) — not its /export download.
_EDITOR_PAGE_RE = re.compile(r"^/(document|spreadsheets|presentation)/d/[A-Za-z0-9_-]+(/(edit|view|preview|copy|htmlview))?/?$")

DRIVE_NOT_SHARED = (
    "Google Drive did not hand over the file: it is probably not shared publicly. Ask the admin to open the file "
    "in Drive → Share → General access → 'Anyone with the link', then send the link again."
)
DRIVE_FOLDER = (
    "That is a Google Drive FOLDER link. Ask the admin for the file's own link (right-click the file → Share → "
    "Copy link)."
)
GOOGLE_EDITOR_DOC = (
    "That is a Google Docs / Sheets / Slides link, not a file. Ask the admin to download it (File → Download → PDF), "
    "upload that file to Drive, share it as 'Anyone with the link' and send the file's link."
)


def is_drive_url(url: str) -> bool:
    try:
        host = (urlsplit(str(url or "").strip()).hostname or "").lower()
    except ValueError:
        return False
    return host in _DRIVE_HOSTS or host == "drive.usercontent.google.com"


def drive_link_problem(url: str) -> Optional[str]:
    """
    The message for a Google link that is not one file (a Drive folder, a Docs / Sheets / Slides editor page),
    else None. Export links (…/export?format=pdf) ARE files and pass.
    """
    try:
        parts = urlsplit(str(url or "").strip())
    except ValueError:
        return None
    host = (parts.hostname or "").lower()
    if host == "drive.google.com" and "/folders/" in parts.path:
        return DRIVE_FOLDER
    if host == "docs.google.com" and _EDITOR_PAGE_RE.match(parts.path):
        return GOOGLE_EDITOR_DOC
    return None


def drive_download_url(url: str) -> str:
    """
    A Drive file's share link (``/file/d/<id>/view…``, ``/open?id=<id>``) → its download link
    ``https://drive.google.com/uc?export=download&id=<id>``, keeping a ``resourcekey`` (older shared files
    need it). Links that already download (``/uc?…``, drive.usercontent.google.com) and every other URL
    come back unchanged.
    """
    raw = str(url or "").strip()
    try:
        parts = urlsplit(raw)
    except ValueError:
        return raw
    if parts.scheme.lower() != "https" or (parts.hostname or "").lower() != "drive.google.com":
        return raw
    query = parse_qs(parts.query)
    file_id = None
    match = _FILE_PATH_RE.match(parts.path)
    if match:
        file_id = match.group(1)
    elif parts.path == "/open":
        ids = query.get("id") or []
        file_id = ids[0] if ids and _ID_RE.match(ids[0]) else None
    if not file_id:
        return raw
    out = f"https://drive.google.com/uc?export=download&id={file_id}"
    key = (query.get("resourcekey") or [""])[0]
    if key and re.match(r"^[A-Za-z0-9_-]+$", key):
        out += f"&resourcekey={key}"
    return out


__all__ = ["DRIVE_NOT_SHARED", "DRIVE_FOLDER", "GOOGLE_EDITOR_DOC", "is_drive_url", "drive_link_problem",
           "drive_download_url"]
