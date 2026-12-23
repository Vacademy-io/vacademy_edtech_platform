"""Is a website really connected? Shown next to each website's tab on the Blog engine page.

A website shows our posts when its build reads the feed and its deploy hook rebuilds it. The surest check
is the result: the website's newest published post opens on the website. Next to it, the deploy hook's
last answer (from admin_core's catalogue_blog_destination) says why when it does not.

  connected    the newest post opens on the website
  updating     a post changed in the last minutes: the website is being rebuilt
  hook_failed  the deploy hook's last call failed
  no_hook      no deploy hook: posts show only when the website is built for another reason
  not_showing  the newest post does not open: the website's one-time code is missing, or its build failed
  waiting      no post published to this website yet, so nothing to check
  paused       the website is paused
"""
from __future__ import annotations

import asyncio
import re
import time
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, Optional

from sqlalchemy import text
from sqlalchemy.orm import Session

from . import providers

CHECK_TTL_S = 600
UPDATING_MIN = 15  # a rebuild takes a few minutes; a post published within this is still on its way
_CACHE: Dict[str, tuple] = {}

LABELS = {
    "connected": "Connected",
    "updating": "Updating the website",
    "hook_failed": "Rebuild failed",
    "no_hook": "No deploy hook",
    "not_showing": "Posts not showing",
    "waiting": "Not checked yet",
    "paused": "Paused",
}


def site_row(db: Session, institute_id: str, destination_id: str) -> Optional[Dict[str, Any]]:
    if not db.execute(text("SELECT to_regclass('catalogue_blog_destination') IS NOT NULL")).scalar():
        return None
    d = db.execute(text("""
        SELECT id, blog_url, status, hook_url IS NOT NULL AND hook_url <> '' AS has_hook, pending_since,
               last_triggered_at, last_result, last_http_status, last_error
          FROM catalogue_blog_destination WHERE id = :d AND institute_id = :i
    """), {"d": destination_id, "i": institute_id}).mappings().first()
    if not d:
        return None
    post = db.execute(text("""
        SELECT slug, title, published_at FROM catalogue_blog_post
         WHERE institute_id = :i AND destination_id = :d AND status = 'PUBLISHED'
           AND (published_at IS NULL OR published_at <= now())
         ORDER BY published_at DESC NULLS LAST LIMIT 1
    """), {"d": destination_id, "i": institute_id}).mappings().first()
    return {**dict(d), "post": dict(post) if post else None}


def _utc(v: Any) -> Optional[datetime]:
    if not v:
        return None
    if isinstance(v, str):
        try:
            v = datetime.fromisoformat(v)
        except ValueError:
            return None
    return v if v.tzinfo else v.replace(tzinfo=timezone.utc)


async def post_live(blog_url: str, post: Dict[str, Any]) -> bool:
    """The post's page opens on the website and is that post (not a page that answers everything)."""
    base = f"{blog_url.rstrip('/')}/{post['slug']}"
    key = f"{base}|{post.get('published_at')}"
    hit = _CACHE.get(key)
    if hit and time.monotonic() - hit[0] < CHECK_TTL_S:
        return hit[1]
    words = [w for w in re.split(r"[^a-z0-9]+", (post.get("title") or "").lower()) if len(w) > 3][:4]
    live = False
    for url in (base + "/", base):
        html = await providers.fetch_text(url, max_bytes=1_500_000)
        if html and (post["slug"] in html or (words and all(w in html.lower() for w in words))):
            live = True
            break
    _CACHE[key] = (time.monotonic(), live)
    return live


async def status(row: Optional[Dict[str, Any]], now: Optional[datetime] = None) -> Dict[str, Any]:
    """{state, label, detail, post_url?} for a website row from site_row."""
    now = now or datetime.now(timezone.utc)

    def out(state: str, detail: str, **extra: Any) -> Dict[str, Any]:
        return {"state": state, "label": LABELS[state], "detail": detail, **extra}

    if not row:
        return out("waiting", "The website is not set up yet.")
    if (row.get("status") or "ACTIVE") != "ACTIVE":
        return out("paused", "Posts are not sent to this website while it is paused.")
    post = row.get("post")
    if not post:
        return out("waiting", "Publish a post to this website to check that it shows there.")
    url = f"{row['blog_url'].rstrip('/')}/{post['slug']}/"
    if await post_live(row["blog_url"], post):
        return out("connected", "Your newest post opens on the website.", post_url=url)
    recent = [t for t in (_utc(post.get("published_at")), _utc(row.get("pending_since")),
                          _utc(row.get("last_triggered_at"))) if t]
    if row.get("pending_since") or any(now - t < timedelta(minutes=UPDATING_MIN) for t in recent):
        return out("updating", "A post changed a few minutes ago; the website is being rebuilt.", post_url=url)
    if row.get("last_result") == "FAILED":
        why = row.get("last_error") or (f"answered {row['last_http_status']}" if row.get("last_http_status") else "")
        return out("hook_failed", f"The website's rebuild did not start{': ' + why if why else ''}. "
                                  "Check the deploy hook.", post_url=url)
    if not row.get("has_hook"):
        return out("no_hook", "Posts show only when the website is next built. Add its deploy hook.",
                   post_url=url)
    return out("not_showing", "Your newest post does not open on the website: its one-time setup code is "
                              "missing, or its last build failed.", post_url=url)


async def statuses(rows: Dict[str, Optional[Dict[str, Any]]]) -> Dict[str, Dict[str, Any]]:
    """status for several websites at once (each check is cached for CHECK_TTL_S)."""
    keys = list(rows)
    got = await asyncio.gather(*(status(rows[k]) for k in keys))
    return dict(zip(keys, got))
