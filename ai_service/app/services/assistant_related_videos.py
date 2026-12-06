"""
Vacademy Assistant: related training videos and webinar recordings.

The Assist Dock's Training library and the past webinars that have a recording
(both served by community_service) are matched to a how-to question, so the
assistant can point the admin to a video next to its written steps. The chat
panel shows the matches as cards under the answer.

* The catalogue is the same for every institute. It is read with the caller's
  own JWT, from the endpoints the dashboard reads, and kept per process for
  CATALOG_TTL_SECONDS.
* Each entry is embedded once per process (keyed by a hash of its text) with
  the platform embedding model. The question's vector is the one the help
  search has just computed (embed_query's cache), so once the catalogue is warm
  a question costs no extra embedding call.
* Matching is strict: the best entry must reach MIN_SCORE and the others must be
  close to it, so an unrelated question gets no video rather than a loose one.
* Nothing here raises: any failure means "no videos", and the help answer goes
  on without them.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import math
import re
import threading
import time
from typing import Any, Dict, List, Optional, Sequence, Tuple
from urllib.parse import urlparse

logger = logging.getLogger(__name__)

TRAINING_PATH = "/community-service/training/v1/videos"
WEBINARS_PATH = "/community-service/webinars/v1"

KIND_TRAINING = "training"
KIND_WEBINAR = "webinar"

#: How long one read of the catalogue is used before it is read again.
CATALOG_TTL_SECONDS = 600
#: After a failed read, how long to wait before trying again.
RETRY_AFTER_FAILURE_SECONDS = 60
FETCH_TIMEOUT_SECONDS = 5.0

#: Most videos suggested for one question.
MAX_VIDEOS = 3
#: Cosine similarity the best match must reach (google/gemini-embedding-001, 768 dims).
#: Tuned on the live catalogue: how-to questions with a video score 0.70 to 0.79,
#: questions without one stay under 0.66.
MIN_SCORE = 0.69
#: Further matches are kept only within this distance of the best one.
CLOSE_TO_BEST = 0.03

_STEP_PREFIX = re.compile(r"^\s*\d+\s*[.)]\s*")

_lock = threading.Lock()
_catalog: Dict[str, Any] = {"loaded": False, "at": 0.0, "entries": [], "by_key": {}}
#: Embedding of each entry text, keyed by the text's hash.
_vectors: Dict[str, List[float]] = {}


def _clean_title(title: Any) -> str:
    """The title without its "3. " step number."""
    return _STEP_PREFIX.sub("", str(title or "")).strip()


def _safe_url(url: Any) -> Optional[str]:
    value = str(url or "").strip()
    try:
        parsed = urlparse(value)
    except ValueError:
        return None
    return value if parsed.scheme in ("http", "https") and parsed.netloc else None


def _entry(entry_id: str, kind: str, title: str, section: str, url: str, text: str) -> Dict[str, Any]:
    return {
        "id": entry_id,
        "kind": kind,
        "title": title,
        "section": section,
        "url": url,
        "text": text,
        "hash": hashlib.sha256(text.encode("utf-8")).hexdigest(),
    }


def training_entry(row: Any) -> Optional[Dict[str, Any]]:
    """A catalogue entry for one TrainingVideoDto, or None when it cannot be shown."""
    if not isinstance(row, dict) or row.get("active") is False:
        return None
    entry_id = str(row.get("id") or "").strip()
    title = _clean_title(row.get("title"))
    url = _safe_url(row.get("fileUrl"))
    if not (entry_id and title and url):
        return None
    path = [str(p).strip() for p in row.get("modulePath") or [] if str(p).strip()]
    # The last breadcrumb segment is the video's own title.
    if path and _clean_title(path[-1]).lower() == title.lower():
        path = path[:-1]
    section = " › ".join(path)
    lines = [title]
    if section:
        lines.append(f"Section: {section}")
    description = str(row.get("description") or "").strip()
    if description:
        lines.append(description)
    keywords = [str(k).strip() for k in row.get("keywords") or [] if str(k).strip()]
    if keywords:
        lines.append("Also known as: " + ", ".join(keywords))
    return _entry(entry_id, KIND_TRAINING, title, section, url, "\n".join(lines))


def webinar_entry(row: Any) -> Optional[Dict[str, Any]]:
    """A catalogue entry for one WebinarDto that has a recording, else None."""
    if not isinstance(row, dict) or row.get("active") is False:
        return None
    entry_id = str(row.get("id") or "").strip()
    title = str(row.get("title") or "").strip()
    url = _safe_url(row.get("recordingUrl"))
    if not (entry_id and title and url):
        return None
    lines = [title, "Webinar recording"]
    description = str(row.get("description") or "").strip()
    if description:
        lines.append(description)
    return _entry(entry_id, KIND_WEBINAR, title, "", url, "\n".join(lines))


async def _fetch_catalog(ctx: Any) -> Optional[List[Dict[str, Any]]]:
    """Both lists from community_service; None when neither could be read."""
    from ..config import get_settings
    from .assistant_tool_registry import _service_json

    base = get_settings().community_service_base_url.rstrip("/")
    training, webinars = await asyncio.gather(
        _service_json(ctx, "GET", base, TRAINING_PATH, timeout=FETCH_TIMEOUT_SECONDS),
        _service_json(ctx, "GET", base, WEBINARS_PATH, timeout=FETCH_TIMEOUT_SECONDS),
    )
    if not isinstance(training, list) and not isinstance(webinars, list):
        return None
    entries = [e for e in map(training_entry, training if isinstance(training, list) else []) if e]
    entries += [e for e in map(webinar_entry, webinars if isinstance(webinars, list) else []) if e]
    return entries


async def _catalog_entries(ctx: Any) -> List[Dict[str, Any]]:
    """The cached catalogue, read again once it is older than CATALOG_TTL_SECONDS."""
    with _lock:
        if _catalog["loaded"] and time.monotonic() - _catalog["at"] < CATALOG_TTL_SECONDS:
            return list(_catalog["entries"])
    fresh = await _fetch_catalog(ctx)
    with _lock:
        if fresh is not None:
            _catalog.update(
                loaded=True,
                at=time.monotonic(),
                entries=fresh,
                by_key={(e["kind"], e["id"]): e for e in fresh},
            )
        else:
            # Keep what was read before (if anything) and try again in a minute.
            _catalog.update(
                loaded=True,
                at=time.monotonic() - CATALOG_TTL_SECONDS + RETRY_AFTER_FAILURE_SECONDS,
            )
        return list(_catalog["entries"])


async def _entry_vectors(
    entries: List[Dict[str, Any]], embedder: Any, institute_id: str
) -> Dict[str, List[float]]:
    """The embedding of every entry that has one, embedding the new texts first."""
    with _lock:
        missing = [e for e in entries if e["hash"] not in _vectors]
    if missing:
        vectors = await embedder.embed_batch([e["text"] for e in missing], institute_id)
        with _lock:
            for entry, vector in zip(missing, vectors):
                if vector:
                    _vectors[entry["hash"]] = vector
            # Forget texts that are no longer in the catalogue.
            current = {e["hash"] for e in entries} | {e["hash"] for e in _catalog["entries"]}
            for stale in [h for h in _vectors if h not in current]:
                del _vectors[stale]
    with _lock:
        return {e["hash"]: _vectors[e["hash"]] for e in entries if e["hash"] in _vectors}


def _cosine(a: Sequence[float], b: Sequence[float]) -> float:
    dot = sum(x * y for x, y in zip(a, b))
    norm = math.sqrt(sum(x * x for x in a)) * math.sqrt(sum(y * y for y in b))
    return dot / norm if norm else 0.0


def pick_matches(scored: List[Tuple[float, Dict[str, Any]]]) -> List[Tuple[float, Dict[str, Any]]]:
    """
    The entries worth suggesting, best first: none unless the best reaches
    MIN_SCORE, then those within CLOSE_TO_BEST of it, at most MAX_VIDEOS. A video
    filed under two sections is suggested once.
    """
    ranked = sorted(scored, key=lambda item: item[0], reverse=True)
    if not ranked or ranked[0][0] < MIN_SCORE:
        return []
    floor = max(MIN_SCORE, ranked[0][0] - CLOSE_TO_BEST)
    picked: List[Tuple[float, Dict[str, Any]]] = []
    titles = set()
    for score, entry in ranked:
        if score < floor or len(picked) >= MAX_VIDEOS:
            break
        title = entry["title"].lower()
        if title in titles:
            continue
        titles.add(title)
        picked.append((score, entry))
    return picked


async def find_related_videos(query: str, ctx: Any, embedder: Any, institute_id: str) -> List[Dict[str, Any]]:
    """
    Up to MAX_VIDEOS videos for the question, best first, each as
    ``{id, kind, title, section, score}``; [] when none fits or anything fails.
    ``institute_id`` is the one the help search embedded the question under, so
    its vector comes from embed_query's cache.
    """
    if not str(query or "").strip() or not getattr(ctx, "bearer_token", None):
        return []
    try:
        entries = await _catalog_entries(ctx)
        if not entries:
            return []
        query_vector = await embedder.embed_query(query, institute_id)
        if not query_vector:
            return []
        vectors = await _entry_vectors(entries, embedder, institute_id)
        scored = [(_cosine(query_vector, vectors[e["hash"]]), e) for e in entries if e["hash"] in vectors]
        return [
            {"id": e["id"], "kind": e["kind"], "title": e["title"], "section": e["section"],
             "score": round(score, 3)}
            for score, e in pick_matches(scored)
        ]
    except Exception as e:  # noqa: BLE001 — the help answer must not fail over a video
        logger.warning("assistant related videos lookup failed: %s", type(e).__name__)
        return []


def refs_in_tool_result(raw: Any) -> List[Dict[str, Any]]:
    """The ``videos`` a help-search result named (``[]`` for any other result)."""
    try:
        data = json.loads(raw) if isinstance(raw, str) else None
    except ValueError:
        return []
    videos = data.get("videos") if isinstance(data, dict) else None
    return [v for v in videos if isinstance(v, dict)] if isinstance(videos, list) else []


def cards_for(refs: Sequence[Any]) -> List[Dict[str, Any]]:
    """
    The cards the chat panel shows for the videos a turn's help searches named:
    ``{id, kind, title, section, url}``, in order, without repeats, at most
    MAX_VIDEOS. Links come from the catalogue, never from the model.
    """
    with _lock:
        by_key = dict(_catalog["by_key"])
    cards: List[Dict[str, Any]] = []
    seen = set()
    for ref in refs or []:
        if not isinstance(ref, dict):
            continue
        key = (str(ref.get("kind") or ""), str(ref.get("id") or ""))
        entry = by_key.get(key)
        if entry is None or key in seen:
            continue
        seen.add(key)
        cards.append({k: entry[k] for k in ("id", "kind", "title", "section", "url")})
        if len(cards) >= MAX_VIDEOS:
            break
    return cards


def is_card(value: Any) -> bool:
    """A stored card the chat view can show (older or damaged rows are skipped)."""
    return (
        isinstance(value, dict)
        and value.get("kind") in (KIND_TRAINING, KIND_WEBINAR)
        and all(isinstance(value.get(k), str) and value.get(k) for k in ("id", "title", "url"))
    )


def _reset_for_tests() -> None:
    with _lock:
        _catalog.update(loaded=False, at=0.0, entries=[], by_key={})
        _vectors.clear()
