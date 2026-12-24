"""Finding new organisations for an agent (spec §1 "discover").

One round = a slice of the plan's searches through engine.discovery.pipeline.discover
(search results -> the LLM picks organisations' own sites; buying signals quoted
and checked), plus the Maps lane (Serper /maps: listings with a website, phone,
rating and review count; up to MAPS_PER_ROUND searches while the round still needs
candidates, a whole-country market walked city by city, see places.py). New
organisations are deduplicated by registered domain against this agent's
candidates and the institute's suppressed domains, upserted into the shared
lead_org table and become lead_candidate rows whose home page is scheduled for
fetching in the agent's mode. An agent runs at most round_limit(daily_quota)
rounds a day.

cursor_json makes each round search something new:
  {"day": "2026-10-25", "rounds": 2, "org_key": "…", "org_idx": 8, "org_page": 1,
   "maps_key": "…", "maps_idx": 3, "maps_page": 1, "sig_turn": 17,
   "lane_dry": {"org": 1, "maps": 0, "sig": 0}, "lane_done": {"maps": "wrapped"}}
The plan's organisation searches are taken QUERIES_PER_ROUND at a time; when the
list wraps, the next pass asks Serper for the next results page (up to MAX_PAGE),
so day after day the agent goes deeper instead of repeating itself. org_key and
maps_key fingerprint the lists the positions belong to: a rebuilt plan (or other
industries or places) starts its searches again from the first results page.
sig_turn counts rounds without resetting at midnight: each round's buying-signal and
keyword searches are the next ones from the list of every role, phrase and keyword
(as many as before), and a whole-country market also walks its major cities, so
rounds stop bringing back the same job posts.

Spend where it pays (2026-10-30). Three lanes: organisation search ("org"), Maps ("maps") and buying
signals with keywords ("sig"). A lane is done for the day (lane_done) when it wraps past MAX_PAGE
("wrapped": every query or place has been searched to the last page, so page 1 is not searched again
the same day) or brings back no new organisation in DRY_ROUNDS rounds in a row ("dry", counted in
lane_dry; a round that already found all it was asked for counts for no lane). lane_dry and lane_done
reset when the day changes (new posts and listings appear daily) and for a lane whose list changes (a
rebuilt plan, other industries or places). A round with every lane done spends nothing: no search and
no AI selection. Once the organisation and Maps lanes are done, a round's buying-signal and keyword
searches are doubled (SIGNAL_BOOST), about what the two lanes cost (4 web searches and an AI
selection, up to 3 Maps searches at 3 credits each). The new-centre searches, the weakest source (prod:
8% of 35 sent, 40% rejected as not the kind), run every NEW_CENTRE_EVERY-th round; the other signal
sources take their places (every round when nothing else is left to search: a round without a search
would still use up the day's round limit). A new organisation counts for the lane whose search found
it (found_by_lane: a keyword result is the signal lane's). "Leads for Vacademy" went from ~22 new
organisations per 10 searches in its first days to ~3, while its rounds kept running to the daily limit.

A Maps listing whose category shows a kind the brief does not target at all is skipped before it is
fetched (engine discovery/kinds.py, conservative: an unknown category, or one the listing's name or the
brief's industries could cover, is kept), as is one whose name or category the brief leaves out.

A job post already behind one of the agent's candidates is never read again, and a
new organisation with the name of one the agent has in the same place is skipped
(web and Maps lanes alike). At STANDARD and DEEP validation effort (effort.open_job_post)
the job posts behind hiring signals are opened once a website is found (_PostReader):
a post naming another employer or another place drops that signal, and the post is
remembered (cursor_json["ruled_out_posts"]) so later rounds skip it like a used one.

The search frontier (frontier.py, 2026-11-17): once the plan's Maps lane is past its first results page, a round
the plan's lanes leave short is filled by the frontier's Maps searches: the brief's kinds in more cities (rings
beyond the major ones), new kinds inside the brief's industries, each chosen by how its leads did. The plan's
lanes run exactly as before and are counted dry on what they found themselves.

Routing: organisation searches and website lookups -> Serper (Google); buying-signal
and keyword searches -> Parallel (falls back to Serper when Parallel has no key).
The engine's pure discover() runs on a worker thread; its search / ask callables
hop back onto the event loop (search.run_sync).
"""
from __future__ import annotations

import asyncio
import hashlib
import logging
import math
from concurrent.futures import ThreadPoolExecutor
from typing import Any, Dict, Iterable, List, Optional, Set

from . import db as ladb
from . import effort, engine_api, fetcher, frontier, llm, pacing, places as places_mod, planner, store
from . import search as search_mod
from .search import SearchCounter, SearchFailed, SearchUnavailable

logger = logging.getLogger(__name__)

QUERIES_PER_ROUND = 4
MAX_PAGE = 5
MAX_ROUNDS_PER_DAY = 8          # the least; round_limit() gives a bigger daily quota more
MAX_ROUNDS_CEILING = 60
MAPS_PER_ROUND = 5               # A5: Maps found most of the leads that were sent; 3 a round ran out first
MAX_SIGNAL_QUERIES = 2          # per industry per round (Parallel)
MAX_KEYWORD_QUERIES = 2
MAX_CANDIDATES_PER_ROUND = 30
DRY_ROUNDS = 2                 # rounds in a row with no new organisation: the lane is done for the day
SIGNAL_BOOST = 2               # signal and keyword searches per round once the org and Maps lanes are done
NEW_CENTRE_EVERY = 3           # the new-centre searches run every third round
LANES = ("org", "maps", "sig")
POST_READS_PER_ROUND = 12      # job posts opened for the post check; the rest keep the search result's decision
RULED_OUT_POSTS_KEPT = 300     # posts the check ruled out, remembered in cursor_json so no round reads them again
SELECTION_MAX_TOKENS = 6000  # reasoning counts as output; see llm.REASONING_EFFORT

ALL_BRIEF_SOURCES = ("organisation_search", "maps", "hiring", "keyword", "software_request", "new_centre")
# engine signal source label -> lead_candidate.source
_LABEL_SOURCE = {
    "Hiring posts": "hiring", "LinkedIn posts and jobs": "hiring", "Looking for software": "software_request",
    "Expansion: new branches": "new_centre", "Keyword search": "keyword",
}


def brief_sources(brief: dict) -> List[str]:
    chosen = [s for s in (brief.get("sources") or ALL_BRIEF_SOURCES) if s in ALL_BRIEF_SOURCES]
    return chosen or list(ALL_BRIEF_SOURCES)


def engine_sources(brief: dict) -> List[str]:
    """Discovery source keys of the engine for the brief's sources (maps is ours, not the engine's)."""
    return engine_api.engine_sources(brief_sources(brief))


def candidate_source(engine_candidate: Any) -> str:
    if engine_candidate.source == "signal":
        signals = (engine_candidate.detail or {}).get("signals") or []
        label = signals[0].get("source") if signals else None
        return _LABEL_SOURCE.get(label or "", "hiring")
    return "organisation_search"


def found_by_lane(source: str, query: Optional[str], org_queries: Iterable[str]) -> str:
    """The lane a new organisation counts for: "org" when one of this round's organisation searches found
    it, else "sig". A keyword result on the open web is chosen like a search result (its source is
    organisation_search) but came from the signal lane's keyword search: until 2026-10-31 it counted for
    the organisation lane whenever that lane searched too, so the signal lane was counted dry, and shut for
    the day, while its keyword searches were the ones finding new organisations."""
    return "org" if source == "organisation_search" and query in set(org_queries) else "sig"


def round_limit(daily_quota: Any, productive_rounds: Any = 0) -> int:
    """Discovery rounds an agent may run in a day: MAX_ROUNDS_PER_DAY, or one for every two leads
    of its daily quota when that is more, plus one for every round today that found a new organisation
    (A8), at most MAX_ROUNDS_CEILING. Eight rounds found about a dozen leads a day, so an agent asked for
    100 stopped searching by midday (2026-10-27); and an agent with the default quota of 10 used its 8
    rounds within minutes while they were still finding organisations. Rounds that find nothing earn
    nothing, so a market that has run dry still stops at the base; and rounds only run while the pool
    needs leads (scheduler.pool_need), so a full day's quota stops them before the limit."""
    try:
        quota = int(daily_quota or 0)
    except (TypeError, ValueError):
        quota = 0
    try:
        earned = max(0, int(productive_rounds or 0))
    except (TypeError, ValueError):
        earned = 0
    base = max(MAX_ROUNDS_PER_DAY, min(MAX_ROUNDS_CEILING, math.ceil(quota / 2)))
    return min(MAX_ROUNDS_CEILING, base + earned)


def _fingerprint(items: Iterable[str]) -> str:
    return hashlib.sha256("\n".join(items).encode("utf-8")).hexdigest()[:12]


def maps_combos(industries: List[dict], places: List[str]) -> List[tuple]:
    """(search term, place) pairs place by place, so every industry is searched in the first
    city before the next city starts."""
    terms = [t for t in ((i.get("search_term") or i.get("name")) for i in industries) if t]
    return [(term, place) for place in places if place for term in terms]


def _slice(items: List[str], start: int, n: int) -> List[str]:
    if not items:
        return []
    return [items[(start + i) % len(items)] for i in range(min(n, len(items)))]


def _fresh_cursor(cursor: Optional[dict], day: str) -> Dict[str, Any]:
    c = dict(cursor or {})
    if c.get("day") != day:
        c["day"], c["rounds"], c["productive"] = day, 0, 0
        c["lane_dry"], c["lane_done"] = {}, {}  # every lane searches again on a new day
    c["lane_dry"] = dict(c.get("lane_dry") or {})
    c["lane_done"] = dict(c.get("lane_done") or {})
    c.setdefault("org_idx", 0)
    c.setdefault("org_page", 1)
    c.setdefault("maps_idx", 0)
    c.setdefault("maps_page", 1)
    c.setdefault("sig_turn", 0)
    return c


def signal_places(markets: List[dict], places: List[str], turn: int) -> List[str]:
    """The places this round's buying-signal and keyword searches add: the plan's places, except that a
    whole-country market walks the country and then its major cities (places.py), one step a round, so
    no extra searches run. "school hiring admission counsellor India" brought back the same posts every
    round (2026-10-29)."""
    out = []
    for place in places:
        walk = list(dict.fromkeys([place, *places_mod.maps_places(markets, [place])]))
        out.append(walk[turn % len(walk)])
    return list(dict.fromkeys(out))


# States and union territories: two organisations in one state are not in one place. Delhi, Chandigarh
# and Puducherry are cities too, so they are not listed.
_REGIONS = frozenset({
    "andhra pradesh", "arunachal pradesh", "assam", "bihar", "chhattisgarh", "goa", "gujarat", "haryana",
    "himachal pradesh", "jharkhand", "karnataka", "kerala", "madhya pradesh", "maharashtra", "manipur", "meghalaya",
    "mizoram", "nagaland", "odisha", "orissa", "punjab", "rajasthan", "sikkim", "tamil nadu", "telangana", "tripura",
    "uttar pradesh", "uttarakhand", "uttaranchal", "west bengal", "jammu and kashmir", "kashmir", "ladakh",
    "lakshadweep", "andaman and nicobar islands", "dadra and nagar haveli", "daman and diu", "ncr", "delhi ncr",
})


def _here(*texts: Optional[str]) -> Set[str]:
    """The cities and localities named in these texts (an org's city, a Maps address, a job's location),
    one spelling each, states left out."""
    out: Set[str] = set()
    for t in texts:
        if t:
            out |= {p for p in engine_api.place_keys(t) if p not in _REGIONS}
    return out


def _remember(known: Dict[str, List[Set[str]]], name: str, here: Set[str]) -> None:
    key = engine_api.org_key(name, here)
    if key:
        known.setdefault(key, []).append(set(here))


def _same_org_known(known: Dict[str, List[Set[str]]], name: str, here: Set[str]) -> bool:
    """The agent already has an organisation of this name that is not known to be elsewhere: the same
    name (without its tail or place words) and a place in common, or no place known for one of them."""
    return any(not here or not there or here & there for there in known.get(engine_api.org_key(name, here), []))


class _Router:
    """Sync search callables for the engine thread. A failed search is recorded in `failures` (lane ->
    count) and `last_failure`: the engine skips it quietly, and a round whose searches all failed is not
    a lane running dry (A4)."""

    def __init__(self, loop, *, org_queries: Set[str], signal_queries: Set[str], gl: Optional[str],
                 location: Optional[str], page: int, counter: SearchCounter, country: Optional[str],
                 fresh: bool = False):
        self.fresh = fresh  # A5: the organisation lane is on its list again: past results are not reused
        self.loop, self.org, self.signal = loop, org_queries, signal_queries
        self.gl, self.location, self.page, self.counter, self.country = gl, location, page, counter, country
        self.failures: Dict[str, int] = {}
        self.last_failure: Optional[str] = None

    async def _one(self, query: str):
        try:
            return await self._search(query)
        except Exception as exc:
            lane = "org" if query in self.org else "sig"
            self.failures[lane] = self.failures.get(lane, 0) + 1
            self.last_failure = _failure_text(exc)
            raise

    async def _search(self, query: str):
        parallel = search_mod.parallel()
        if query in self.signal and parallel.available:
            try:
                return await parallel.search(query, country=self.country, counter=self.counter)
            except SearchUnavailable:
                logger.warning("lead agent: Parallel unavailable; using Serper for a signal search")
        page = self.page if query in self.org else 1
        extra = {"fresh": True} if self.fresh and query in self.org else {}
        return await search_mod.serper().search(query, gl=self.gl, location=self.location, page=page,
                                                counter=self.counter, **extra)

    def search(self, query: str):
        return search_mod.run_sync(self.loop, self._one(query))

    def search_many(self, queries: List[str]):
        async def all_of():
            res = await asyncio.gather(*(self._one(q) for q in queries), return_exceptions=True)
            out = []
            for q, r in zip(queries, res):
                if isinstance(r, BaseException):
                    logger.warning("lead agent: search '%s' failed: %s", q[:80], r)
                    out.append([])
                else:
                    out.append(r)
            return out
        return search_mod.run_sync(self.loop, all_of(), timeout=300)


class _PostReader:
    """read_post for the engine thread (effort.open_job_post): a job post through the server fetcher
    (fetcher.read_post: SSRF-safe, robots.txt honoured, a short timeout), each URL read once a round
    and at most POST_READS_PER_ROUND of them. None = not read (a refusal, an error, over the cap):
    the decision made from the search result then stands."""

    def __init__(self, loop):
        self.loop = loop
        self.pages: Dict[str, Optional[str]] = {}
        self.state: Dict[str, Any] = {}  # robots.txt rules and pauses per host, for this round

    def __call__(self, url: str) -> Optional[str]:
        if url in self.pages:
            return self.pages[url]
        html = None
        if len(self.pages) < POST_READS_PER_ROUND:
            try:
                html = search_mod.run_sync(self.loop, fetcher.read_post(url, self.state),
                                           timeout=fetcher.POST_TIMEOUT_S + fetcher.POST_ROBOTS_TIMEOUT_S + 15)
            except Exception as exc:  # noqa: BLE001 - an unread post keeps the search result's decision
                logger.info("lead agent: job post %s not read: %r", url[:120], exc)
        self.pages[url] = html
        return html


def _failure_text(exc: BaseException) -> str:
    """A failed search, in a few words for the agent card ("SearchUnavailable: no Serper key")."""
    return f"{type(exc).__name__}: {str(exc)[:160]}" if str(exc) else type(exc).__name__


def _lane_reset(cursor: Dict[str, Any], lane: str) -> None:
    """A lane whose list changed (a rebuilt plan, other industries or places) searches again today."""
    cursor["lane_dry"].pop(lane, None)
    cursor["lane_done"].pop(lane, None)


def round_sources(sources: List[str], turn: int, *, other_lanes_search: bool = True) -> List[str]:
    """The engine sources this round runs: the new-centre searches only every NEW_CENTRE_EVERY-th round
    (sig_turn), the weakest source on prod (2026-10-30: 35 found, 8% sent, 40% rejected as not the kind,
    mostly news sites reporting a new branch), so the other signal sources take their places.

    When nothing else would search this round (no other signal source, and the organisation and Maps lanes
    done for the day or not chosen: other_lanes_search False), they run every round: until 2026-10-31 two
    rounds in three then searched nothing and still used up the day's round limit."""
    if not other_lanes_search and not any(s not in ("organisation_search", "new_centres") for s in sources):
        return list(sources)
    return [s for s in sources if s != "new_centres" or turn % NEW_CENTRE_EVERY == 0]


async def run_round(agent: Dict[str, Any], plan: Dict[str, Any], need: int) -> Dict[str, Any]:
    """One discovery round for `need` more candidates. Returns a summary."""
    brief = agent.get("brief_json") or {}
    window = agent.get("window_json")
    day = pacing.agent_day(window)
    cursor = _fresh_cursor(agent.get("cursor_json"), day.isoformat())
    if int(cursor.get("rounds") or 0) >= round_limit(agent.get("daily_quota"), cursor.get("productive")):
        return {"skipped": "round limit for today"}
    need = max(1, min(int(need), MAX_CANDIDATES_PER_ROUND))
    markets = [m for m in (agent.get("markets_json") or []) if isinstance(m, dict)]
    first = markets[0] if markets else {}
    guided = planner.guided_request(agent)
    exclude = plan.get("exclude") or engine_api.leave_out(guided)
    industries = plan.get("industries_detail") or engine_api.guided_industries(guided)
    places = plan.get("places") or engine_api.search_places(guided)

    sources = engine_sources(brief)
    turn = int(cursor.get("sig_turn") or 0)
    org_all = list(plan.get("search_queries") or [])
    org_key = _fingerprint(org_all)
    if cursor.get("org_key") != org_key:
        # Another plan: its searches start at the first results page. The plan rebuilt on
        # 2026-10-27 searched its new queries from page 5, where the old list had got to.
        cursor.update(org_key=org_key, org_idx=0, org_page=1, org_passes=0)
        _lane_reset(cursor, "org")
    combos = (maps_combos(industries, places_mod.maps_places(markets, places))
              if "maps" in brief_sources(brief) and industries and places else [])
    if combos:
        maps_key = _fingerprint(f"{term}|{place}" for term, place in combos)
        if cursor.get("maps_key") != maps_key:
            cursor.update(maps_key=maps_key, maps_idx=0, maps_page=1, maps_passes=0)
            _lane_reset(cursor, "maps")
    chosen = {"org": "organisation_search" in sources and bool(org_all), "maps": bool(combos),
              "sig": any(s != "organisation_search" for s in sources)}
    done: Dict[str, str] = cursor["lane_done"]
    alive = {lane for lane in LANES if chosen[lane] and lane not in done}
    # The search frontier (frontier.py): cities and business kinds beyond the plan's lists, once they run thin.
    frontier_on = bool(combos) and await asyncio.to_thread(frontier.has_ready, agent["id"])
    if not alive and not frontier_on:
        # Every lane has run out of new organisations today: no search, no AI selection.
        return {"skipped": "every search lane is used up for today", "lanes_done": dict(done)}

    gl = search_mod.country_code(first.get("country"))
    location = search_mod.market_location(first) if len(markets) == 1 and first.get("city") else None
    counter = SearchCounter(agent["id"], day)
    ctx = llm.CallContext(institute_id=agent["institute_id"], agent_id=agent["id"], day=day)

    known, suppressed, known_orgs, used_posts = await asyncio.to_thread(_known_and_suppressed, agent)
    skip = known | suppressed
    created: List[str] = []
    made = {lane: 0 for lane in LANES}   # new organisations per lane this round
    ran = {lane: False for lane in LANES}
    notes: List[str] = []
    failed: Dict[str, int] = {}          # failed searches per lane this round (A4)
    last_failure: Optional[str] = None

    offer = engine_api.resolve_offer(brief)
    this_round = round_sources(sources, turn, other_lanes_search="org" in alive or "maps" in alive)
    sig_on = "sig" in alive and any(s != "organisation_search" for s in this_round)
    # The org and Maps lanes are done for the day: their share of the round goes to buying signals.
    boost = sig_on and any(chosen[lane] for lane in ("org", "maps")) and all(
        not chosen[lane] or lane in done for lane in ("org", "maps"))
    sig_queries = MAX_SIGNAL_QUERIES * (SIGNAL_BOOST if boost else 1)
    kw_queries = MAX_KEYWORD_QUERIES * (SIGNAL_BOOST if boost else 1)
    round_places = signal_places(markets, places, turn)
    org_slice = _slice(org_all, int(cursor["org_idx"]), QUERIES_PER_ROUND) if "org" in alive else []
    wrapped = bool(org_all) and int(cursor["org_idx"]) + len(org_slice) >= len(org_all)
    signal_set = (_signal_query_set(this_round, industries, round_places, plan, offer, turn, sig_queries, kw_queries)
                  if sig_on else set())

    if org_slice or sig_on:
        ran["org"], ran["sig"] = bool(org_slice), sig_on
        loop = asyncio.get_running_loop()
        router = _Router(loop, org_queries=set(org_slice), signal_queries=signal_set, gl=gl, location=location,
                         page=int(cursor["org_page"]), counter=counter, country=gl,
                         fresh=int(cursor.get("org_passes") or 0) > 0)

        def ask(system: str, user: str, output):
            return search_mod.run_sync(loop, llm.ask(system, user, output, purpose="discover", ctx=ctx,
                                                     max_tokens=SELECTION_MAX_TOKENS), timeout=240)

        read_post = _PostReader(loop) if effort.of(agent).open_job_post else None

        def run() -> Any:
            with ThreadPoolExecutor(max_workers=2, thread_name_prefix="lead-discover") as pool:
                return engine_api.discover(
                    plan=planner.research_plan(plan, org_slice), candidate_count=need, seeds=[], sources=this_round,
                    max_queries=len(org_slice), max_signal_queries=sig_queries,
                    search=router.search, search_many=router.search_many, ask=ask,
                    use_signals=sig_on,
                    background=pool.submit, industries=industries, place=round_places,
                    match_place=plan.get("match_places"), hiring_roles=plan.get("hiring_roles"),
                    keywords=plan.get("keywords"), max_keyword_queries=kw_queries,
                    exclude=exclude, skip_domains=set(skip), signal_turn=turn,
                    skip_signal_urls=used_posts | set(cursor.get("ruled_out_posts") or []),
                    offer=offer, read_post=read_post,
                )

        try:
            outcome = await asyncio.to_thread(run)
        finally:
            for lane, n in router.failures.items():
                failed[lane] = failed.get(lane, 0) + n
            last_failure = router.last_failure or last_failure
        notes.extend(getattr(outcome, "notes", []) or [])
        ruled_out = [s.get("url") for c in outcome.candidates if not c.included
                     for s in (c.detail or {}).get("signals_ruled_out") or [] if s.get("url")]
        if ruled_out:
            # Not behind any candidate, so known_signal_urls would not stop the next round reading
            # the post, looking its organisation up and ruling it out again.
            kept = [*(cursor.get("ruled_out_posts") or []), *ruled_out]
            cursor["ruled_out_posts"] = list(dict.fromkeys(kept))[-RULED_OUT_POSTS_KEPT:]
        for c in outcome.included:
            if not c.domain or not c.website or c.domain in skip or engine_api.is_excluded(c.domain):
                continue
            detail = dict(c.detail or {})
            posts = [(s or {}).get("location") for s in detail.get("signals") or []]
            here = _here(*posts) or _here(first.get("city"))  # where its posts are, else the market's city
            if _same_org_known(known_orgs, c.name or "", here):
                # The same organisation under another domain ("Pulse Academy" at pulseacademy.co.in and
                # pulseacademy-indore.in). By name alone (2026-10-26) this kept the first guess and blocked
                # the right one: The Pathfinder School's Haldwani site after a New Delhi Pathfinder. Since
                # 2026-10-29 the job's place picks the site and a post is read once, so only a same-name
                # organisation in the same place (or with no place known) counts as the same one.
                continue
            _remember(known_orgs, c.name or "", here)
            source = candidate_source(c)
            cid = await asyncio.to_thread(
                _create, agent, domain=c.domain, name=c.name, website=c.website, source=source,
                discovery={"query": detail.get("query"), "url": detail.get("url"), "title": detail.get("title"),
                           "snippet": detail.get("snippet"), "reason": detail.get("reason"),
                           "signals": detail.get("signals") or [], "website_from": detail.get("website_from")},
                market=first)
            skip.add(c.domain)
            if cid:
                created.append(cid)
                made[found_by_lane(source, detail.get("query"), org_slice)] += 1

    unfit = 0
    if "maps" in alive and len(created) < need:
        maps_failed: Dict[str, Any] = {}
        ids, searched, unfit = await _maps_lane(agent, cursor, combos, gl, counter, skip, exclude, industries,
                                                first, need - len(created), known_orgs, failures=maps_failed)
        if maps_failed:
            failed["maps"] = failed.get("maps", 0) + 1
            last_failure = maps_failed.get("error") or last_failure
        created += ids
        made["maps"], ran["maps"] = len(ids), searched > 0

    # Whether the plan's lanes filled the round, before the frontier fills the rest: a plan lane that found
    # nothing while the frontier filled the round is still dry.
    filled = len(created) >= need
    made_frontier = 0
    if frontier_on and not filled:
        try:
            ids, _searched = await frontier.run(agent, room=need - len(created), gl=gl, counter=counter, skip=skip,
                                                exclude=exclude, industries=industries, market=first,
                                                known_orgs=known_orgs)
        except Exception as exc:  # noqa: BLE001 - the round keeps what the plan's lanes found
            logger.exception("lead agent: frontier search of %s failed", agent["id"])
            failed["frontier"] = failed.get("frontier", 0) + 1
            last_failure = _failure_text(exc)
            ids = []
        created += ids
        made_frontier = len(ids)

    # advance the cursor
    if org_slice:
        cursor["org_idx"] = (int(cursor["org_idx"]) + len(org_slice)) % max(1, len(org_all))
        if wrapped:
            if int(cursor["org_page"]) >= MAX_PAGE:
                # Every query searched to the last page: page 1 again tomorrow, not in the next round.
                cursor["org_page"] = 1
                cursor["org_passes"] = int(cursor.get("org_passes") or 0) + 1
                done["org"] = "wrapped"
            else:
                cursor["org_page"] = int(cursor["org_page"]) + 1
    _count_dry(cursor, ran, made, filled=filled, failed=failed)
    cursor["rounds"] = int(cursor.get("rounds") or 0) + 1
    if created:
        cursor["productive"] = int(cursor.get("productive") or 0) + 1
    cursor["sig_turn"] = turn + 1
    await asyncio.to_thread(_finish_round, agent, cursor, day, len(created))
    out = {"created": len(created), "queries": org_slice, "notes": notes[:5], "lanes": made}
    if cursor["lane_done"]:
        out["lanes_done"] = dict(cursor["lane_done"])
    if boost:
        out["signal_boost"] = SIGNAL_BOOST
    if unfit:
        out["maps_other_kind"] = unfit
    if frontier_on:
        out["frontier"] = made_frontier
    if failed:
        out["search_failed"] = dict(failed)
        out["search_error"] = last_failure
    return out


def _count_dry(cursor: Dict[str, Any], ran: Dict[str, bool], made: Dict[str, int], *, filled: bool,
               failed: Optional[Dict[str, int]] = None) -> None:
    """A lane that ran and found a new organisation starts counting again; one that found none counts a
    dry round, and after DRY_ROUNDS in a row is done for the day. A round that found all it was asked for
    counts for no lane: a lane may have found nothing only because another filled the round first. A lane
    whose searches failed and found nothing is not dry either: the provider failed, not the supply (A4).
    Until then an out-of-credit Serper key closed every lane for the day as "used up"."""
    dry, done = cursor["lane_dry"], cursor["lane_done"]
    failed = failed or {}
    for lane in LANES:
        if not ran[lane]:
            continue
        if failed.get(lane) and not made[lane]:
            continue
        if made[lane]:
            dry[lane] = 0
        elif not filled:
            dry[lane] = int(dry.get(lane) or 0) + 1
            if dry[lane] >= DRY_ROUNDS:
                done.setdefault(lane, "dry")


async def _maps_lane(agent, cursor, combos, gl, counter, skip, exclude, industries, market, room,
                     known_orgs: Optional[Dict[str, List[Set[str]]]] = None,
                     failures: Optional[Dict[str, Any]] = None) -> tuple:
    """Up to MAPS_PER_ROUND Maps searches, (term, place) pairs in turn and page by page. Returns (the new
    candidates' ids, searches made, listings skipped as another kind). Wrapping past MAX_PAGE ends the
    lane for the day (cursor lane_done) once that last search has run: page 1 is searched again tomorrow,
    not in the next round. A failed search ends this round's Maps searches and is searched again next round."""
    known_orgs = {} if known_orgs is None else known_orgs
    out: List[str] = []
    searched = unfit = 0
    for _ in range(MAPS_PER_ROUND):
        if len(out) >= room:
            break
        idx = int(cursor.get("maps_idx") or 0)
        term, place = combos[idx % len(combos)]
        page = int(cursor.get("maps_page") or 1)
        try:
            # A5: a list searched through before is searched for real: the 7-day cache would hand back
            # the same listings and the lane would count dry.
            again = {"fresh": True} if int(cursor.get("maps_passes") or 0) > 0 else {}
            places_found = await search_mod.serper().maps(f"{term} {place}", gl=gl, page=page, counter=counter,
                                                          **again)
        except SearchFailed as exc:
            # The cursor moves only past a search that ran: the next round searches this one again. Until
            # 2026-10-31 it moved (and the lane was marked "wrapped") first, so a failed last-page search
            # closed the lane for the day with that page never searched.
            logger.warning("lead agent: maps search failed: %s", exc)
            if failures is not None:
                failures["error"] = _failure_text(exc)
            break
        searched += 1
        cursor["maps_idx"] = (idx + 1) % len(combos)
        used_up = False
        if cursor["maps_idx"] == 0:
            used_up = page >= MAX_PAGE
            cursor["maps_page"] = 1 if used_up else page + 1
        if used_up:
            cursor["lane_done"]["maps"] = "wrapped"
            cursor["maps_passes"] = int(cursor.get("maps_passes") or 0) + 1
        ids, other_kind = await take_listings(agent, places_found, query=f"{term} {place}", place=place,
                                              skip=skip, exclude=exclude, industries=industries, market=market,
                                              room=room - len(out), known_orgs=known_orgs)
        out += ids
        unfit += other_kind
        if used_up:
            break
    return out, searched, unfit


async def take_listings(agent, places_found, *, query: str, place: str, skip, exclude, industries, market, room: int,
                        known_orgs: Dict[str, List[Set[str]]], extra: Optional[Dict[str, Any]] = None) -> tuple:
    """The new organisations among one Maps search's listings, as candidates (at most `room`). Returns (their ids,
    listings skipped as another kind). `extra` goes into each candidate's discovery_json (the frontier's cell)."""
    out: List[str] = []
    unfit = 0
    for p in places_found:
        if len(out) >= room:
            break
        website = p.get("website")
        if website:
            domain = engine_api.registered_domain(website)
            if not domain or domain in skip or engine_api.is_excluded(domain):
                continue
        else:
            # P6b: no website but a phone: kept, judged from the listing alone (research._judged_from_maps)
            # and held for a person or the review grace, like any listing-only lead. Dropped until
            # 2026-12-24, and that is much of the small coaching-institute market.
            domain = store.listing_key(p.get("cid"), p.get("phone")) if p.get("phone") else None
            if not domain or domain in skip:
                continue
        name = (p.get("title") or domain)[:300]
        category = str(p.get("type") or "").strip()
        if engine_api.left_out(f"{name} {category}".strip(), exclude):
            continue
        if not website and engine_api.maps_kind(category, name, industries) is None:
            # P6b: a listing with no website is judged from the listing alone, which must show one of the
            # brief's kinds (research._judged_from_maps rejects it otherwise): not a candidate until it does.
            continue
        if engine_api.maps_kind(category, name, industries) is None \
                and engine_api.maps_other_kind(category, name, industries):
            # "Furniture store" for a garment brief: rejected as "not the kind" after a page fetch and
            # an AI extraction (prod 2026-10-30). Only a kind no industry of the brief covers.
            unfit += 1
            skip.add(domain)  # listed again by the round's next search: judged once
            continue
        here = _here(p.get("address")) or _here(place)  # a search in one city also lists its neighbours
        if _same_org_known(known_orgs, name, here):
            # One organisation, two websites, both on Maps in one city: "Centurion Defence Academy" at
            # centurionacademy.in and centuriondefenceacademy.com, "Quantum Coaching Institute" at two
            # domains, both Lucknow (2026-10-29).
            continue
        _remember(known_orgs, name, here)
        skip.add(domain)
        listing_url = f"https://maps.google.com/?cid={p['cid']}" if p.get("cid") else None
        discovery = {"query": query, "url": website or listing_url, "title": name,
                     "maps": {"phone": p.get("phone"), "rating": p.get("rating"), "reviews": p.get("reviews"),
                              "address": p.get("address"), "type": p.get("type"), "cid": p.get("cid")}}
        if not website:
            discovery["listing_only"] = True
        if extra:
            discovery.update(extra)
        cid = await asyncio.to_thread(
            _create, agent, domain=domain, name=name,
            website=(engine_api.homepage(website) or website) if website else None,
            source="maps", discovery=discovery,
            market={**(market or {}), "city": place if place != (market or {}).get("country") else None})
        if cid:
            out.append(cid)
    return out, unfit


def _signal_query_set(sources, industries, places, plan, offer=None, turn: int = 0,
                      per_industry: int = MAX_SIGNAL_QUERIES, keyword_limit: int = MAX_KEYWORD_QUERIES) -> Set[str]:
    """The exact buying-signal / keyword queries discover() will run, so they can be sent to Parallel:
    the same sources, places, turn, limits and roles (the offer's own when the plan names none, as
    discover() does)."""
    out: Set[str] = set()
    try:
        sig = [s for s in sources if s not in ("organisation_search", "keyword_search")]
        roles = list(plan.get("hiring_roles") or [])
        if offer is not None:
            roles = offer.run_hiring_roles(roles or None)
        if sig:
            out |= {q for _k, q in engine_api.signal_queries(sig, industries, places, per_industry, roles, turn)}
        if "keyword_search" in sources and plan.get("keywords"):
            out |= {q for _c, q in engine_api.keyword_queries(list(plan["keywords"]), industries, places,
                                                             engine_api.default_keyword_channels(),
                                                             keyword_limit * max(1, len(places)), turn)}
    except Exception:  # noqa: BLE001 - routing falls back to Serper for everything
        logger.debug("lead agent: could not precompute signal queries", exc_info=True)
    return out


def _known_and_suppressed(agent) -> tuple:
    """(known domains, suppressed domains, known organisations {name key: [places]}, post URLs already
    behind one of the agent's signals)."""
    with ladb.session() as db:
        known = store.known_domains(db, agent["id"])
        # P5: what the institute's other agents already work is not searched for again.
        known |= store.taken_by_other_agents(db, agent["institute_id"], agent["id"])
        rows = store.known_org_places(db, agent["id"])
        posts = store.known_signal_urls(db, agent["id"])
        supp = store.suppressed(db, agent["institute_id"]).get("DOMAIN", set())
    orgs: Dict[str, List[Set[str]]] = {}
    for row in rows:
        _remember(orgs, row.get("name") or "", _here(row.get("city"), row.get("address"),
                                                     *(row.get("signal_places") or [])))
    return known, set(supp), orgs, posts


def _create(agent, *, domain: str, name: str, website: str, source: str, discovery: dict,
            market: Optional[dict]) -> Optional[str]:
    """Upsert the organisation, add the candidate and schedule its pages (one session)."""
    with ladb.session() as db:
        org_id = store.upsert_org(db, domain=domain, name=name, website=website,
                                  country=(market or {}).get("country"), state=(market or {}).get("state"),
                                  city=(market or {}).get("city"))
        cid = store.insert_candidate(db, agent_id=agent["id"], institute_id=agent["institute_id"], org_id=org_id,
                                     source=source, discovery=discovery)
        if cid is None:
            return None
        cand = store.get_candidate(db, cid)
        fetcher.schedule_candidate(db, cand, agent)
    return cid


def _finish_round(agent, cursor, day, created: int) -> None:
    with ladb.session() as db:
        store.set_cursor(db, agent["id"], cursor)
        store.bump_day(db, agent["id"], day, discovered=created)
    agent["cursor_json"] = cursor


def schedule_discovered(agent: Dict[str, Any]) -> int:
    """Crash recovery: DISCOVERED candidates whose pages were never scheduled."""
    n = 0
    with ladb.session() as db:
        for cand in store.discovered_candidates(db, agent["id"]):
            fetcher.schedule_candidate(db, cand, agent)
            n += 1
    return n


__all__ = ["run_round", "round_limit", "maps_combos", "brief_sources", "engine_sources", "schedule_discovered",
           "candidate_source", "found_by_lane", "signal_places", "round_sources"]
