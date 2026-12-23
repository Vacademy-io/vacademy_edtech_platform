"""Google Search Console: the real Google searches a website already shows up for.

For each search (last 28 days): impressions, clicks, average position and the page Google showed. Real
Google numbers, but only for searches the site already appears for. Two uses:

  opportunities  searches the site shows for but ranks 4-30 on: people already search them and the site is
                 close. They become research signals (source search_console) - the strongest topics there are.
  demand         for a candidate topic, the impressions and position of the matching search: how many times
                 Google showed the site for it in a month (a floor on the searches).

Access: one Google service account for the platform (SEARCH_CONSOLE_SERVICE_ACCOUNT_JSON: its JSON key, raw or
base64). A website owner adds the account's email as a Restricted user of their Search Console property once;
the engine then finds the property for the website by itself (sc-domain:host or https://host/). The access
token is a JWT signed with the key (PyJWT), no Google client library.
"""
from __future__ import annotations

import base64
import json
import logging
import time
from datetime import date, datetime, timedelta, timezone
from typing import Any, Dict, List, Optional
from urllib.parse import quote

import httpx

from . import store

logger = logging.getLogger(__name__)

SCOPE = "https://www.googleapis.com/auth/webmasters.readonly"
API = "https://searchconsole.googleapis.com/webmasters/v3"
DAYS = 28
KEEP_QUERIES = 300
OPPORTUNITY_POSITIONS = (4.0, 30.0)
MIN_IMPRESSIONS = 10
MAX_OPPORTUNITIES = 40

_token: Dict[str, Any] = {}


def account() -> Optional[Dict[str, str]]:
    """The platform's service account (client_email, private_key, token_uri), or None when not set up."""
    from ...config import get_settings

    raw = (getattr(get_settings(), "search_console_service_account_json", None) or "").strip()
    if not raw:
        return None
    try:
        data = json.loads(raw if raw.startswith("{") else base64.b64decode(raw).decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        logger.warning("search console: SEARCH_CONSOLE_SERVICE_ACCOUNT_JSON is not valid JSON or base64 JSON")
        return None
    if not data.get("client_email") or not data.get("private_key"):
        return None
    return {"client_email": data["client_email"], "private_key": data["private_key"],
            "token_uri": data.get("token_uri") or "https://oauth2.googleapis.com/token"}


async def access_token(client: httpx.AsyncClient, acct: Dict[str, str]) -> str:
    """A token for the Search Console API (read only), kept until a minute before it expires."""
    import jwt

    if _token.get("value") and _token.get("email") == acct["client_email"] and _token.get("until", 0) > time.time():
        return _token["value"]
    now = int(time.time())
    assertion = jwt.encode({"iss": acct["client_email"], "scope": SCOPE, "aud": acct["token_uri"],
                            "iat": now, "exp": now + 3600}, acct["private_key"], algorithm="RS256")
    r = await client.post(acct["token_uri"], data={"grant_type": "urn:ietf:params:oauth:grant-type:jwt-bearer",
                                                   "assertion": assertion})
    r.raise_for_status()
    body = r.json()
    _token.update(value=body["access_token"], email=acct["client_email"],
                  until=time.time() + int(body.get("expires_in") or 3600) - 60)
    return _token["value"]


def pick_property(sites: List[Dict[str, Any]], host: str) -> Optional[str]:
    """The website's property among those the account can read: the domain property first, then the
    https URL property (with or without www)."""
    host = host.lower().removeprefix("www.")
    readable = [s.get("siteUrl") for s in sites if (s.get("permissionLevel") or "") != "siteUnverifiedUser"]
    for want in (f"sc-domain:{host}", f"https://{host}/", f"https://www.{host}/", f"http://{host}/"):
        if want in readable:
            return want
    return None


async def read(host: str, *, transport: Optional[httpx.AsyncBaseTransport] = None,
               today: Optional[date] = None) -> Dict[str, Any]:
    """{ok, property, queries, totals, error}: the website's searches of the last 28 days."""
    acct = account()
    if not acct:
        return {"ok": False, "error": "not_configured"}
    end = (today or datetime.now(timezone.utc).date()) - timedelta(days=2)  # Search Console lags ~2 days
    start = end - timedelta(days=DAYS - 1)
    try:
        async with httpx.AsyncClient(timeout=30.0, transport=transport) as client:
            token = await access_token(client, acct)
            auth = {"Authorization": f"Bearer {token}"}
            r = await client.get(f"{API}/sites", headers=auth)
            r.raise_for_status()
            prop = pick_property(r.json().get("siteEntry") or [], host)
            if not prop:
                return {"ok": False, "error": "no_access", "email": acct["client_email"]}
            r = await client.post(f"{API}/sites/{quote(prop, safe='')}/searchAnalytics/query", headers=auth,
                                  json={"startDate": start.isoformat(), "endDate": end.isoformat(),
                                        "dimensions": ["query", "page"], "rowLimit": 1000, "dataState": "final"})
            r.raise_for_status()
            rows = r.json().get("rows") or []
    except httpx.HTTPStatusError as exc:
        return {"ok": False, "error": f"google_{exc.response.status_code}"}
    except Exception as exc:  # noqa: BLE001 - Search Console never stops a post
        logger.info("search console read failed for %s: %s", host, exc)
        return {"ok": False, "error": "unreachable"}
    return {"ok": True, "property": prop, "start": start.isoformat(), "end": end.isoformat(), **by_query(rows)}


def by_query(rows: List[Dict[str, Any]]) -> Dict[str, Any]:
    """Rows per (query, page) folded into one per search: impressions and clicks summed, the position of the
    page with most impressions; the KEEP_QUERIES searches with most impressions."""
    best: Dict[str, Dict[str, Any]] = {}
    for row in rows:
        keys = row.get("keys") or []
        if not keys:
            continue
        q, page = keys[0], keys[1] if len(keys) > 1 else None
        imp, clicks, pos = float(row.get("impressions") or 0), float(row.get("clicks") or 0), float(row.get("position") or 0)
        cur = best.setdefault(q, {"query": q, "impressions": 0.0, "clicks": 0.0, "position": pos, "page": page,
                                  "_top": -1.0})
        cur["impressions"] += imp
        cur["clicks"] += clicks
        if imp > cur["_top"]:
            cur.update(position=pos, page=page, _top=imp)
    queries = sorted(best.values(), key=lambda x: -x["impressions"])[:KEEP_QUERIES]
    for q in queries:
        q.pop("_top", None)
        q["impressions"], q["clicks"], q["position"] = int(q["impressions"]), int(q["clicks"]), round(q["position"], 1)
    pages: Dict[str, Dict[str, float]] = {}
    for r in rows:
        keys = r.get("keys") or []
        if len(keys) < 2 or not keys[1]:
            continue
        p = pages.setdefault(keys[1], {"impressions": 0, "clicks": 0, "_pos": 0.0})
        imp = float(r.get("impressions") or 0)
        p["impressions"] += imp
        p["clicks"] += float(r.get("clicks") or 0)
        p["_pos"] += float(r.get("position") or 0) * imp
    by_page = {u: {"impressions": int(v["impressions"]), "clicks": int(v["clicks"]),
                   "position": round(v["_pos"] / v["impressions"], 1) if v["impressions"] else None}
               for u, v in sorted(pages.items(), key=lambda kv: -kv[1]["impressions"])[:KEEP_QUERIES]}
    return {"queries": queries, "pages": by_page,
            "totals": {"impressions": sum(q["impressions"] for q in queries),
                       "clicks": sum(q["clicks"] for q in queries), "searches": len(best)}}


def page_stats(agent: Dict[str, Any], url: str) -> Optional[Dict[str, Any]]:
    """Google Search for one page of the website (last 28 days): {impressions, clicks, position}."""
    pages = data(agent).get("pages") or {}
    if not url:
        return None
    u = url.rstrip("/")
    for cand in (url, u, u + "/"):
        if cand in pages:
            return pages[cand]
    return None


def data(agent: Dict[str, Any]) -> Dict[str, Any]:
    return (agent.get("cursor_json") or {}).get("gsc") or {}


def opportunities(agent: Dict[str, Any], brand_words: Optional[List[str]] = None) -> List[Dict[str, Any]]:
    """Searches the site shows for but ranks 4-30 on, with real impressions, brand searches left out."""
    brands = [w.lower() for w in brand_words or [] if w and len(w) > 2]
    lo, hi = OPPORTUNITY_POSITIONS
    out = [q for q in data(agent).get("queries") or []
           if lo <= q["position"] <= hi and q["impressions"] >= MIN_IMPRESSIONS
           and not any(b in q["query"].lower() for b in brands)]
    return out[:MAX_OPPORTUNITIES]


def signals(agent: Dict[str, Any], brand_words: Optional[List[str]] = None) -> List[Dict[str, Any]]:
    """The opportunities as research signals: real searches, with their impressions and position."""
    return [{"source": "search_console", "text": q["query"][:480], "url": q.get("page"),
             "meta": {"impressions": q["impressions"], "position": q["position"], "volume": q["impressions"]}}
            for q in opportunities(agent, brand_words)]


def lookup(agent: Dict[str, Any], keyword: str) -> Optional[Dict[str, Any]]:
    """The site's search that matches a topic's keyword: the same words, or the one with most impressions
    that contains all of them. None when the site does not show for it yet."""
    want = store.norm_keyword(keyword)
    words = set(want.split())
    best = None
    for q in data(agent).get("queries") or []:
        norm = store.norm_keyword(q["query"])
        if norm == want:
            return q
        if words and words <= set(norm.split()) and (best is None or q["impressions"] > best["impressions"]):
            best = q
    return best


async def refresh(agent: Dict[str, Any], host: str) -> Dict[str, Any]:
    """Read the website's searches and keep them in cursor_json.gsc (a failed read keeps the last data and
    records why)."""
    from . import db as btdb

    got = await read(host)
    now = datetime.now(timezone.utc).isoformat()
    keep = data(agent) if not got.get("ok") else {}
    value = {**keep, "checked_at": now, "ok": got.get("ok", False), "error": got.get("error"),
             **({k: got.get(k) for k in ("property", "start", "end", "queries", "pages", "totals")}
                if got.get("ok") else {})}

    def save():
        with btdb.session() as db:
            store.set_cursor_key(db, agent["id"], "gsc", value)
    import asyncio
    await asyncio.to_thread(save)
    cursor = dict(agent.get("cursor_json") or {})
    cursor["gsc"] = value
    agent["cursor_json"] = cursor
    return value


def summary(agent: Dict[str, Any]) -> Dict[str, Any]:
    """What the Blog engine page shows under Search demand from Google."""
    acct = account()
    d = data(agent)
    brand = [agent.get("name") or ""]
    return {
        "configured": acct is not None,
        "email": acct["client_email"] if acct else None,
        "connected": bool(d.get("ok")),
        "property": d.get("property"),
        "checked_at": d.get("checked_at"),
        "error": d.get("error"),
        "period": {"start": d.get("start"), "end": d.get("end")} if d.get("ok") else None,
        "totals": d.get("totals"),
        "opportunities": [{k: q[k] for k in ("query", "impressions", "clicks", "position", "page")}
                          for q in opportunities(agent, brand)[:10]],
    }

