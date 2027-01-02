"""Where the researcher's outside data comes from. No DataForSEO: volume is Google's own.

  * autocomplete  our own scraper of Google's suggest endpoint (free); Serper /autocomplete when it is
                  refused or rate-limited
  * serp          Serper /search: top results, People also ask, related searches
  * news          Serper /news, past week
  * planner       Google Ads Keyword Planner (volume, competition, bids, 12 months) through admin_core's
                  internal endpoint, on Vacademy's own Google Ads account
  * ideas         Keyword Planner keyword ideas for seed keywords
  * ai_answer     Perplexity Sonar through OpenRouter: what an AI answer says and cites
  * pages         sitemaps and feeds through safe_http (own fetcher)

Every reply is cached in blog_topic_search_cache (store.CACHE_DAYS per kind); a real call is counted on
blog_topic_day through a Counter. Keys come from the environment and are never logged.
"""
from __future__ import annotations

import asyncio
import hashlib
import itertools
import json
import logging
import os
import threading
import time
from dataclasses import dataclass
from datetime import date
from typing import Any, Dict, List, Optional

import httpx

from ..web_search_service import _DEFAULT_MODEL as _WEB_SEARCH_MODEL
from . import db as btdb
from . import store
from .cost import RunCost

logger = logging.getLogger(__name__)

SUGGEST_URL = "https://suggestqueries.google.com/complete/search"
SERPER_BASE = "https://google.serper.dev"
OPENROUTER_URL = "https://openrouter.ai/api/v1/chat/completions"
PLANNER_ROUTE = "/admin-core-service/internal/marketing/v1/keyword-planner"
# the platform's Perplexity Sonar model, the same one web search uses (no new model literal here)
SONAR_MODEL = _WEB_SEARCH_MODEL

TIMEOUT_S = 20.0
SERPER_USD_PER_CREDIT = 0.001
SONAR_USD_FALLBACK = 0.006          # when OpenRouter sends no cost: $5/1k requests + tokens, rounded up
SUGGEST_MIN_GAP_S = 1.2             # our own scraper is polite: at most ~1 request a second per replica
SUGGEST_COOLDOWN_S = 30 * 60        # after a refusal, go straight to Serper for half an hour
UA = "Mozilla/5.0 (compatible; VacademyTopicResearcher/1.0; +https://vacademy.io)"

GEO_IDS = {"in": 2356, "us": 2840, "gb": 2826, "ae": 2784, "au": 2036, "ca": 2124, "sg": 2702, "np": 2524,
           "bd": 2050, "lk": 2144, "sa": 2682, "qa": 2634, "za": 2710, "ng": 2566, "ke": 2404, "my": 2458,
           "ph": 2608, "id": 2360, "nz": 2554}
LANGUAGE_IDS = {"en": 1000, "hi": 1023, "mr": 1030, "ta": 1130, "te": 1131, "bn": 1056, "gu": 1072,
                "kn": 1086, "ml": 1098, "pa": 1110, "ur": 1041, "ar": 1019}


class ProviderUnavailable(Exception):
    """Not configured, or refused (keys, access level): skip this source for now."""


class ProviderFailed(Exception):
    """A transient failure: try again next sweep."""


@dataclass
class Counter:
    agent_id: str
    day: date
    run: Optional[RunCost] = None  # a Find topics run: what it spent, for its credit charge

    def count(self, usd: float, *, search: bool = False) -> None:
        if self.run is not None:
            self.run.add_call(usd, search=search)
        try:
            with btdb.session() as db:
                store.bump_day(db, self.agent_id, self.day, searches=1 if search else 0, paid_calls=0 if search else 1,
                               cost_usd=round(usd, 6))
        except Exception:  # noqa: BLE001 - a counter never fails a call
            logger.warning("blog topics: could not count a call for agent %s", self.agent_id, exc_info=True)


def cache_key(provider: str, kind: str, query: str, params: Any = "") -> str:
    raw = f"{provider}|{kind}|{' '.join(str(query).lower().split())}|{json.dumps(params, sort_keys=True)}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def _get_cached(key: str, kind: str) -> Optional[Any]:
    try:
        with btdb.session() as db:
            return store.cached(db, key, kind)
    except Exception:  # noqa: BLE001
        return None


def _put_cached(key: str, provider: str, kind: str, query: str, results: Any) -> None:
    try:
        with btdb.session() as db:
            store.put_cache(db, key=key, provider=provider, kind=kind, query=query, results=results)
    except Exception:  # noqa: BLE001
        logger.warning("blog topics: cache write failed", exc_info=True)


async def _cached_call(provider: str, kind: str, query: str, params: Any, fetch) -> Any:
    key = cache_key(provider, kind, query, params)
    hit = await asyncio.to_thread(_get_cached, key, kind)
    if hit is not None:
        return hit
    result = await fetch()
    await asyncio.to_thread(_put_cached, key, provider, kind, query, result)
    return result


# ----------------------------------------------------------------------
# Serper
# ----------------------------------------------------------------------
def _serper_keys() -> List[str]:
    csv = os.getenv("BLOG_TOPICS_SERPER_API_KEYS") or os.getenv("SERPER_API_KEYS") or ""
    if not csv:
        try:
            from ...config import get_settings
            csv = get_settings().serper_api_keys or ""
        except Exception:  # noqa: BLE001
            csv = ""
    return [k.strip() for k in csv.split(",") if k.strip()]


class Serper:
    def __init__(self, keys: Optional[List[str]] = None, transport: Optional[httpx.AsyncBaseTransport] = None):
        self._keys = keys if keys is not None else _serper_keys()
        self._cycle = itertools.cycle(range(len(self._keys))) if self._keys else None
        self._lock = threading.Lock()
        self._transport = transport

    @property
    def available(self) -> bool:
        return bool(self._keys)

    async def _post(self, path: str, body: dict, counter: Optional[Counter]) -> dict:
        if not self._keys:
            raise ProviderUnavailable("SERPER_API_KEYS is not set")
        with self._lock:
            start = next(self._cycle) if self._cycle else 0
        last = ""
        async with httpx.AsyncClient(timeout=TIMEOUT_S, transport=self._transport) as client:
            for key in self._keys[start:] + self._keys[:start]:
                try:
                    resp = await client.post(SERPER_BASE + path, json=body,
                                             headers={"X-API-KEY": key, "Content-Type": "application/json"})
                except httpx.HTTPError as exc:
                    raise ProviderFailed(f"serper: {type(exc).__name__}") from None
                if resp.status_code in (401, 403, 429):
                    last = f"HTTP {resp.status_code}"
                    continue
                if resp.status_code >= 400:
                    raise ProviderFailed(f"serper: HTTP {resp.status_code}")
                data = resp.json()
                if counter:
                    await asyncio.to_thread(counter.count, float(data.get("credits") or 1) * SERPER_USD_PER_CREDIT,
                                            search=True)
                return data
        raise ProviderUnavailable(f"serper: every key refused ({last})")

    async def serp(self, q: str, *, gl: str, hl: str = "en", counter: Optional[Counter] = None) -> Dict[str, Any]:
        """{organic:[{rank,title,url,snippet,date}], paa:[{question,snippet,url}], related:[str]}"""
        async def fetch():
            # num left out: 10 results is the default, and a plain search is the most likely to carry
            # Google's People also ask box
            data = await self._post("/search", {"q": q, "gl": gl, "hl": hl}, counter)
            if data.get("organic") and not data.get("peopleAlsoAsk"):
                logger.info("serper: no People also ask for %r (answer has %s)", q, ", ".join(sorted(data)))
            return {
                "organic": [{"rank": int(o.get("position") or i), "title": str(o.get("title") or "")[:300],
                             "url": o.get("link"), "snippet": str(o.get("snippet") or "")[:400], "date": o.get("date")}
                            for i, o in enumerate(data.get("organic") or [], start=1) if o.get("link")],
                "paa": [{"question": p.get("question"), "snippet": str(p.get("snippet") or "")[:300],
                         "url": p.get("link")} for p in (data.get("peopleAlsoAsk") or []) if p.get("question")],
                "related": [r.get("query") for r in (data.get("relatedSearches") or []) if r.get("query")],
            }
        return await _cached_call("serper", "serp", q, {"gl": gl, "hl": hl}, fetch)

    async def news(self, q: str, *, gl: str, hl: str = "en", counter: Optional[Counter] = None) -> List[Dict[str, Any]]:
        async def fetch():
            data = await self._post("/news", {"q": q, "gl": gl, "hl": hl, "tbs": "qdr:w", "num": 10}, counter)
            return [{"title": n.get("title"), "url": n.get("link"), "snippet": str(n.get("snippet") or "")[:300],
                     "date": n.get("date"), "source": n.get("source")}
                    for n in (data.get("news") or []) if n.get("title")]
        return await _cached_call("serper", "news", q, {"gl": gl, "hl": hl}, fetch)

    async def places(self, q: str, *, gl: str, hl: str = "en",
                     counter: Optional[Counter] = None) -> List[Dict[str, Any]]:
        """Google Maps results for a local search ("NEET coaching in Indore"): the institutes around one,
        [{name, address, rating, reviews, website, category}]."""
        async def fetch():
            data = await self._post("/places", {"q": q, "gl": gl, "hl": hl}, counter)
            out = []
            for p in data.get("places") or []:
                if not p.get("title"):
                    continue
                out.append({"name": str(p["title"])[:150], "address": str(p.get("address") or "")[:200],
                            "rating": p.get("rating"), "reviews": p.get("ratingCount"),
                            "website": p.get("website"), "category": p.get("category")})
            return out
        return await _cached_call("serper", "places", q, {"gl": gl, "hl": hl}, fetch)

    async def autocomplete(self, q: str, *, gl: str, hl: str = "en",
                           counter: Optional[Counter] = None) -> List[str]:
        data = await self._post("/autocomplete", {"q": q, "gl": gl, "hl": hl}, counter)
        return [s.get("value") for s in (data.get("suggestions") or []) if s.get("value")]


# ----------------------------------------------------------------------
# autocomplete: own scraper first
# ----------------------------------------------------------------------
class Suggest:
    """Google's public suggest endpoint (the one browsers use), politely paced; Serper on refusal."""

    def __init__(self, serper: Serper, transport: Optional[httpx.AsyncBaseTransport] = None):
        self._serper = serper
        self._transport = transport
        self._lock = asyncio.Lock()
        self._last = 0.0
        self._cooldown_until = 0.0

    async def _own(self, q: str, gl: str, hl: str) -> Optional[List[str]]:
        if time.monotonic() < self._cooldown_until:
            return None
        async with self._lock:
            wait = SUGGEST_MIN_GAP_S - (time.monotonic() - self._last)
            if wait > 0:
                await asyncio.sleep(wait)
            self._last = time.monotonic()
            try:
                async with httpx.AsyncClient(timeout=10.0, transport=self._transport) as client:
                    resp = await client.get(SUGGEST_URL, params={"client": "firefox", "q": q, "hl": hl, "gl": gl},
                                            headers={"User-Agent": UA})
            except httpx.HTTPError:
                return None
        if resp.status_code != 200:
            logger.info("blog topics: own autocomplete refused (HTTP %s); Serper for 30 min", resp.status_code)
            self._cooldown_until = time.monotonic() + SUGGEST_COOLDOWN_S
            return None
        try:
            data = json.loads(resp.content.decode(resp.encoding or "utf-8", errors="replace"))
            return [str(s) for s in data[1] if s]
        except (ValueError, IndexError, TypeError):
            self._cooldown_until = time.monotonic() + SUGGEST_COOLDOWN_S
            return None

    async def suggest(self, q: str, *, gl: str, hl: str = "en", counter: Optional[Counter] = None) -> List[str]:
        async def fetch():
            got = await self._own(q, gl, hl)
            if got is not None:
                return {"via": "own", "items": got}
            return {"via": "serper", "items": await self._serper.autocomplete(q, gl=gl, hl=hl, counter=counter)}
        result = await _cached_call("suggest", "autocomplete", q, {"gl": gl, "hl": hl}, fetch)
        return list(result.get("items") or [])


# ----------------------------------------------------------------------
# Google Ads Keyword Planner via admin_core
# ----------------------------------------------------------------------
class KeywordPlanner:
    """Unavailable (until the next restart of the check, 1 h) after admin_core answers 503: no account
    connected, no developer token, or Explorer access. Scores then use neutral volume."""

    def __init__(self, base_url: Optional[str] = None, transport: Optional[httpx.AsyncBaseTransport] = None):
        self._base = base_url
        self._transport = transport
        self._off_until = 0.0
        self.last_problem: Optional[str] = None

    def _url(self, path: str) -> str:
        base = self._base
        if base is None:
            from ...config import get_settings
            base = get_settings().admin_core_service_base_url
        return base.rstrip("/") + PLANNER_ROUTE + path

    async def _post(self, path: str, body: dict) -> List[Dict[str, Any]]:
        if time.monotonic() < self._off_until:
            raise ProviderUnavailable(self.last_problem or "keyword planner unavailable")
        from ..internal_auth import internal_auth_headers

        headers = await internal_auth_headers({"Content-Type": "application/json"})
        try:
            async with httpx.AsyncClient(timeout=60.0, transport=self._transport) as client:
                resp = await client.post(self._url(path), json=body, headers=headers)
        except httpx.HTTPError as exc:
            raise ProviderFailed(f"keyword planner: {type(exc).__name__}") from None
        if resp.status_code in (401, 403, 503) or (resp.status_code >= 400 and "DEVELOPER_TOKEN" in resp.text):
            self.last_problem = f"keyword planner: HTTP {resp.status_code} {resp.text[:200]}"
            self._off_until = time.monotonic() + 3600
            raise ProviderUnavailable(self.last_problem)
        if resp.status_code >= 400:
            raise ProviderFailed(f"keyword planner: HTTP {resp.status_code} {resp.text[:200]}")
        self.last_problem = None
        return list((resp.json() or {}).get("results") or [])

    async def metrics(self, keywords: List[str], *, gl: str, hl: str = "en",
                      counter: Optional[Counter] = None) -> Dict[str, Dict[str, Any]]:
        """{keyword_norm: metrics}. Cached per keyword for 30 days; only the misses are asked."""
        geo, lang = GEO_IDS.get(gl, 2356), LANGUAGE_IDS.get(hl, 1000)
        out: Dict[str, Dict[str, Any]] = {}
        misses: List[str] = []
        for k in keywords:
            norm = store.norm_keyword(k)
            if not norm or norm in out or norm in misses:
                continue
            hit = await asyncio.to_thread(_get_cached, cache_key("gads", "planner", norm, [geo, lang]), "planner")
            if hit is not None:
                out[norm] = hit
            else:
                misses.append(norm)
        for i in range(0, len(misses), 500):
            batch = misses[i:i + 500]
            rows = await self._post("/historical-metrics", {"keywords": batch, "geo": str(geo), "language": str(lang)})
            if counter:
                await asyncio.to_thread(counter.count, 0.0)
            got = {store.norm_keyword(r.get("keyword") or ""): r for r in rows}
            for norm in batch:
                row = got.get(norm) or {"keyword": norm, "avg_monthly_searches": 0, "monthly": []}
                out[norm] = row
                await asyncio.to_thread(_put_cached, cache_key("gads", "planner", norm, [geo, lang]), "gads",
                                        "planner", norm, row)
        return out

    async def ideas(self, seeds: List[str], *, gl: str, hl: str = "en", limit: int = 150,
                    counter: Optional[Counter] = None) -> List[Dict[str, Any]]:
        geo, lang = GEO_IDS.get(gl, 2356), LANGUAGE_IDS.get(hl, 1000)

        async def fetch():
            rows = await self._post("/ideas", {"keywords": seeds[:20], "geo": str(geo), "language": str(lang),
                                               "limit": limit})
            if counter:
                await asyncio.to_thread(counter.count, 0.0)
            return rows
        return await _cached_call("gads", "ideas", "|".join(sorted(seeds[:20])), [geo, lang, limit], fetch)


# ----------------------------------------------------------------------
# AI answers (Perplexity Sonar via OpenRouter)
# ----------------------------------------------------------------------
class AIAnswers:
    def __init__(self, api_key: Optional[str] = None, transport: Optional[httpx.AsyncBaseTransport] = None):
        if api_key is None:
            api_key = os.getenv("OPENROUTER_API_KEY") or ""
            if not api_key:
                try:
                    from ...config import get_settings
                    api_key = get_settings().openrouter_api_key or ""
                except Exception:  # noqa: BLE001
                    api_key = ""
        self._key = api_key
        self._transport = transport

    @property
    def available(self) -> bool:
        return bool(self._key)

    async def ask(self, query: str, *, country: str, counter: Optional[Counter] = None,
                  institute_id: Optional[str] = None) -> Dict[str, Any]:
        """{answer, citations:[url], follow_ups:[str]} for a query a learner might type into an AI assistant."""
        if not self._key:
            raise ProviderUnavailable("OPENROUTER_API_KEY is not set")

        async def fetch():
            body = {"model": SONAR_MODEL, "temperature": 0.2, "max_tokens": 700, "messages": [
                {"role": "system", "content": (
                    "Answer as a helpful search assistant for a learner in " + country + ". Be concise. "
                    "After the answer, add a line 'FOLLOW-UPS:' and then 5 follow-up questions the learner is "
                    "likely to ask next, one per line.")},
                {"role": "user", "content": query}]}
            try:
                async with httpx.AsyncClient(timeout=60.0, transport=self._transport) as client:
                    resp = await client.post(OPENROUTER_URL, json=body, headers={
                        "Authorization": f"Bearer {self._key}", "Content-Type": "application/json"})
            except httpx.HTTPError as exc:
                raise ProviderFailed(f"sonar: {type(exc).__name__}") from None
            if resp.status_code in (401, 402, 403):
                raise ProviderUnavailable(f"sonar: HTTP {resp.status_code}")
            if resp.status_code >= 400:
                raise ProviderFailed(f"sonar: HTTP {resp.status_code}")
            data = resp.json()
            usage = data.get("usage") or {}
            usd = float(usage.get("cost") or SONAR_USD_FALLBACK)
            if counter:
                await asyncio.to_thread(counter.count, usd)
            await asyncio.to_thread(_record_sonar, usage, institute_id, usd)
            content = str(((data.get("choices") or [{}])[0].get("message") or {}).get("content") or "")
            answer, _, tail = content.partition("FOLLOW-UPS:")
            follow = [ln.strip(" -*0123456789.)\t") for ln in tail.splitlines()]
            cites = data.get("citations") or [a.get("url_citation", {}).get("url")
                                              for a in ((data.get("choices") or [{}])[0].get("message") or {})
                                              .get("annotations") or [] if isinstance(a, dict)]
            return {"answer": answer.strip()[:3000], "citations": [c for c in cites if c][:20],
                    "follow_ups": [f for f in follow if len(f) > 8][:8]}
        return await _cached_call("sonar", "ai_answer", query, {"country": country}, fetch)


def _record_sonar(usage: dict, institute_id: Optional[str], usd: float) -> None:
    try:
        from ...models.ai_token_usage import ApiProvider, RequestType
        from ..usage_record_only import record_usage_only

        record_usage_only(
            api_provider=ApiProvider.OPENAI, request_type=RequestType.AGENT, model=SONAR_MODEL,
            prompt_tokens=int(usage.get("prompt_tokens") or 0), completion_tokens=int(usage.get("completion_tokens") or 0),
            institute_id=institute_id, metadata={"feature": "blog_topics", "purpose": "ai_answer", "cost_usd": usd},
            use_case="blog_topics",
        )
    except Exception:  # noqa: BLE001
        logger.debug("blog topics: sonar usage record skipped", exc_info=True)


# ----------------------------------------------------------------------
# own fetcher (sitemaps, feeds)
# ----------------------------------------------------------------------
async def fetch_text(url: str, *, max_bytes: int = 3_000_000) -> Optional[str]:
    from ..safe_http import SafeFetchError, safe_fetch

    try:
        res = await safe_fetch(url, max_bytes=max_bytes, timeout=15.0, total_timeout=30.0, allow_http=True,
                               headers={"User-Agent": UA})
    except SafeFetchError:
        return None
    if res.status_code != 200:
        return None
    return res.content.decode("utf-8", errors="replace")


# ----------------------------------------------------------------------
# shared instances
# ----------------------------------------------------------------------
_serper: Optional[Serper] = None
_suggest: Optional[Suggest] = None
_planner: Optional[KeywordPlanner] = None
_ai: Optional[AIAnswers] = None


def serper() -> Serper:
    global _serper
    if _serper is None:
        _serper = Serper()
    return _serper


def suggest() -> Suggest:
    global _suggest
    if _suggest is None:
        _suggest = Suggest(serper())
    return _suggest


def planner() -> KeywordPlanner:
    global _planner
    if _planner is None:
        _planner = KeywordPlanner()
    return _planner


def ai_answers() -> AIAnswers:
    global _ai
    if _ai is None:
        _ai = AIAnswers()
    return _ai


def set_providers(*, serper_: Optional[Serper] = None, suggest_: Optional[Suggest] = None,
                  planner_: Optional[KeywordPlanner] = None, ai_: Optional[AIAnswers] = None) -> None:
    """Tests: replace the shared instances."""
    global _serper, _suggest, _planner, _ai
    _serper, _suggest, _planner, _ai = serper_, suggest_, planner_, ai_
