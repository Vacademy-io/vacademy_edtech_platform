"""
The source code the institute agent reads.

The platform repo is public, so the pod downloads the `main` tarball from GitHub and keeps only
source text (no binaries, no build output) under INSTITUTE_AGENT_DIR. It is refreshed when older
than REFRESH_SECONDS; while a refresh runs, or when one fails, the previous copy keeps serving.

For local work, point INSTITUTE_AGENT_CODE_DIR at a checkout and nothing is downloaded.
"""
from __future__ import annotations

import logging
import os
import shutil
import tarfile
import threading
import time
import urllib.request
from pathlib import Path
from typing import Optional

logger = logging.getLogger(__name__)

TARBALL_URL = os.getenv(
    "INSTITUTE_AGENT_TARBALL_URL",
    "https://codeload.github.com/Vacademy-io/vacademy_platform/tar.gz/refs/heads/main",
)
ROOT = Path(os.getenv("INSTITUTE_AGENT_DIR", "/tmp/institute_agent"))
REFRESH_SECONDS = int(os.getenv("INSTITUTE_AGENT_REFRESH_SECONDS", str(6 * 3600)))
MAX_FILE_BYTES = 400_000
MAX_TOTAL_BYTES = 600_000_000

KEEP_EXT = {
    ".java", ".py", ".ts", ".tsx", ".js", ".jsx", ".mjs", ".sql", ".json", ".jsonl", ".md", ".yml", ".yaml",
    ".properties", ".xml", ".html", ".css", ".kt", ".swift", ".sh", ".txt", ".toml", ".gradle",
}
# "public" holds static assets (animations, icons): 12k JSON files and no behaviour.
SKIP_DIRS = {"node_modules", ".git", "dist", "build", "target", "__pycache__", ".next", "vendor", "Pods",
             "public", "demo-stage", "loadtest"}
MAX_JSON_BYTES = 200_000
SKIP_NAMES = {"package-lock.json", "pnpm-lock.yaml", "yarn.lock"}

MAP_DIR = Path(__file__).resolve().parents[2] / "data" / "capability_map"

_lock = threading.Lock()
_current: Optional[Path] = None
_fetched_at: float = 0.0
_refreshing = False


def _wanted(rel: str, size: int) -> bool:
    parts = rel.split("/")
    # The one part of "public" that matters: the English text of every label on the admin screens.
    screen_text = "/public/locales/en/" in "/" + rel and parts[-1].endswith(".json")
    if (not screen_text and any(p in SKIP_DIRS for p in parts[:-1])) or parts[-1] in SKIP_NAMES:
        return False
    ext = os.path.splitext(parts[-1])[1].lower()
    if ext in (".json", ".jsonl") and size > MAX_JSON_BYTES and "capabilit" not in rel and "help_knowledge" not in rel:
        return False
    return ext in KEEP_EXT and 0 < size <= MAX_FILE_BYTES


def _download(dest: Path) -> int:
    """Stream the tarball and write only wanted files under dest. Returns the number of files."""
    dest.mkdir(parents=True, exist_ok=True)
    root = dest.resolve()
    count = total = 0
    req = urllib.request.Request(TARBALL_URL, headers={"User-Agent": "vacademy-ai-service"})
    with urllib.request.urlopen(req, timeout=120) as resp, tarfile.open(fileobj=resp, mode="r|gz") as tar:
        for member in tar:
            if not member.isfile():
                continue
            rel = member.name.split("/", 1)[1] if "/" in member.name else ""
            if not rel or not _wanted(rel, member.size):
                continue
            target = (root / rel).resolve()
            if not str(target).startswith(str(root) + os.sep):  # never write outside dest
                continue
            src = tar.extractfile(member)
            if src is None:
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            with open(target, "wb") as out:
                shutil.copyfileobj(src, out)
            count += 1
            total += member.size
            if total > MAX_TOTAL_BYTES:
                raise RuntimeError("source tarball is larger than expected; stopped")
    return count


def _refresh() -> None:
    global _current, _fetched_at, _refreshing
    new = ROOT / f"code-{int(time.time())}"
    try:
        n = _download(new)
        if n < 1000:
            raise RuntimeError(f"only {n} source files in the tarball")
        old, _current, _fetched_at = _current, new, time.time()
        logger.info("institute agent: source refreshed, %s files at %s", n, new)
        for d in ROOT.glob("code-*"):
            if d != new and d != old:
                shutil.rmtree(d, ignore_errors=True)
    except Exception:
        logger.exception("institute agent: source refresh failed")
        shutil.rmtree(new, ignore_errors=True)
        if _current is None:
            raise
    finally:
        _refreshing = False


def ensure_code() -> Path:
    """Return the folder holding the source. Downloads on first use (takes about a minute)."""
    global _refreshing
    override = os.getenv("INSTITUTE_AGENT_CODE_DIR")
    if override:
        return Path(override)
    with _lock:
        if _current is None:
            _refreshing = True
            _refresh()  # first use: wait for it
        elif time.time() - _fetched_at > REFRESH_SECONDS and not _refreshing:
            _refreshing = True
            threading.Thread(target=_refresh, name="institute-agent-code", daemon=True).start()
        assert _current is not None
        return _current


def status() -> dict:
    map_file = MAP_DIR / "capabilities.jsonl"
    built_from = MAP_DIR / "BUILT_FROM"
    caps = 0
    if map_file.exists():
        with open(map_file, "rb") as f:
            caps = sum(1 for _ in f)
    return {
        "code_ready": bool(os.getenv("INSTITUTE_AGENT_CODE_DIR")) or _current is not None,
        "code_fetched_at": _fetched_at or None,
        "map_capabilities": caps,
        "map_built_from_commit": built_from.read_text().strip() if built_from.exists() else None,
    }
