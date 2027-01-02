"""Google Trends: how much people search for a few keywords relative to each other, and whether it is rising.

Real Google data, but relative (0-100 within the keywords compared), never a monthly count. Read straight
from Google Trends' public endpoints (what the open-source pytrends library does), no new dependency:

  1. open trends.google.com once for its cookie,
  2. /trends/api/explore with the keywords (max 5, one country, 12 months) for the time-series widget,
  3. /trends/api/widgetdata/multiline with that widget's token for the weekly values.

Google answers 429 when asked too often, so the engine asks once per post, for its top candidates only, and
any failure gives no data (the topic is scored without it, as before).
"""
from __future__ import annotations

import json
import logging
from typing import Any, Dict, List, Optional

import httpx

logger = logging.getLogger(__name__)

BASE = "https://trends.google.com"
MAX_KEYWORDS = 5
TIMEOUT = 20.0
UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/124.0 Safari/537.36")


def _json(text: str) -> Any:
    """Trends prefixes its JSON with )]}' to stop it being run as a script."""
    return json.loads(text[text.index("{"):] if "{" in text else text)


def summarise(keywords: List[str], timeline: List[Dict[str, Any]]) -> Dict[str, Dict[str, Any]]:
    """Per keyword: average interest over the year (0-100 relative to the busiest keyword compared), the
    last three months against the nine before (rising / steady / falling) and the weekly values."""
    out: Dict[str, Dict[str, Any]] = {}
    for i, kw in enumerate(keywords):
        vals = [float((p.get("value") or [0] * len(keywords))[i]) for p in timeline if not p.get("isPartial")]
        if not vals:
            continue
        recent, before = vals[-13:], vals[:-13] or vals
        avg_recent, avg_before = sum(recent) / len(recent), sum(before) / len(before)
        change = (avg_recent - avg_before) / avg_before if avg_before else (1.0 if avg_recent else 0.0)
        out[kw] = {
            "avg": round(sum(vals) / len(vals), 1),
            "recent": round(avg_recent, 1),
            "change": round(change, 2),
            "trend": "rising" if change >= 0.15 else "falling" if change <= -0.15 else "steady",
            "weeks": len(vals),
        }
    top = max((v["avg"] for v in out.values()), default=0)
    for v in out.values():
        v["relative"] = round(100 * v["avg"] / top) if top else 0  # the busiest keyword compared = 100
    return out


async def interest(keywords: List[str], geo: str = "IN", *,
                   transport: Optional[httpx.AsyncBaseTransport] = None) -> Dict[str, Dict[str, Any]]:
    """{keyword: {avg, recent, change, trend, relative, weeks}} for up to five keywords; {} on any failure."""
    kws = [k.strip() for k in dict.fromkeys(keywords) if k and k.strip()][:MAX_KEYWORDS]
    if not kws:
        return {}
    geo = (geo or "").upper()[:2]
    common = {"hl": "en-US", "tz": "-330"}
    try:
        async with httpx.AsyncClient(timeout=TIMEOUT, headers={"User-Agent": UA}, follow_redirects=True,
                                     transport=transport) as client:
            await client.get(f"{BASE}/?geo={geo}")  # sets the NID cookie Trends wants
            req = {"comparisonItem": [{"keyword": k, "geo": geo, "time": "today 12-m"} for k in kws],
                   "category": 0, "property": ""}
            r = await client.get(f"{BASE}/trends/api/explore", params={**common, "req": json.dumps(req)})
            if r.status_code != 200:
                logger.info("google trends explore %s", r.status_code)
                return {}
            widget = next((w for w in _json(r.text).get("widgets") or [] if w.get("id") == "TIMESERIES"), None)
            if not widget:
                return {}
            r = await client.get(f"{BASE}/trends/api/widgetdata/multiline",
                                 params={**common, "req": json.dumps(widget["request"]), "token": widget["token"]})
            if r.status_code != 200:
                logger.info("google trends multiline %s", r.status_code)
                return {}
            timeline = (_json(r.text).get("default") or {}).get("timelineData") or []
    except Exception as exc:  # noqa: BLE001 - no trends data never stops a post
        logger.info("google trends failed: %s", exc)
        return {}
    return summarise(kws, timeline)
