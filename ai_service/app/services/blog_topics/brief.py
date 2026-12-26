"""The niche brief: what the researcher researches for one institute.

Derived by AI from the institute itself, not only its courses: its profile (name, type, place, board,
founded, what it says about itself), the text of its live website, its active courses, which lead
campaigns get enquiries and from which cities, the objections leads raise on calls (they name the
institutes they compare with) and its existing blog posts. So the topics can be local ("... in Indore"),
about the brand and its rivals, and built on what the institute really offers.

An admin may edit it (brief_source EDITED, then it is never rebuilt on its own). An AUTO brief is rebuilt
when what it was derived from changes (brief_hash), when it predates BRIEF_VERSION, or after 30 days.
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import re
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, List, Optional

from pydantic import BaseModel, ConfigDict, Field

from . import db as btdb
from . import llm, store
from .providers import GEO_IDS

REBUILD_AFTER = timedelta(days=30)
BRIEF_VERSION = 2  # 2: brand, category, local areas, selling points, rivals named by leads
WEBSITE_TEXT_CHARS = 3000
_TEXT_KEYS = re.compile(r"(title|heading|subtitle|text|description|content|body|quote|about|tagline|label|caption|"
                        r"name|answer|question|summary|subheading|desc)", re.I)
_SKIP_VALUE = re.compile(r"^(https?:|www\.|#[0-9a-f]{3,8}$|rgba?\(|[0-9a-f-]{36}$|data:|/)", re.I)
COUNTRY_TO_GL = {"india": "in", "united states": "us", "usa": "us", "united kingdom": "gb", "uk": "gb",
                 "united arab emirates": "ae", "uae": "ae", "australia": "au", "canada": "ca", "singapore": "sg",
                 "nepal": "np", "bangladesh": "bd", "sri lanka": "lk", "saudi arabia": "sa", "qatar": "qa",
                 "south africa": "za", "nigeria": "ng", "kenya": "ke", "malaysia": "my", "philippines": "ph",
                 "indonesia": "id", "new zealand": "nz"}


class Brief(BaseModel):
    model_config = ConfigDict(extra="ignore")

    audience: str = Field(description="Who reads and buys: e.g. 'NEET aspirants in class 11-12 and their parents'")
    offer: str = Field(description="One line: what the institute sells")
    country: str = Field(description="Two-letter Google country code of the main market, e.g. 'in'")
    languages: List[str] = Field(description="Content languages, two-letter codes, main first, e.g. ['en','hi']")
    seeds: List[str] = Field(description="12-30 short head searches (2-4 words) the audience types into Google "
                                         "about the subjects, exams, careers and decisions the courses serve")
    buyer_queries: List[str] = Field(description="5-10 full questions a buyer asks before choosing a course or "
                                                 "institute like this one, e.g. 'best online NEET coaching for droppers'")
    competitors: List[str] = Field(description="3-8 bare domains of institutes or sites competing for the same "
                                               "readers, e.g. 'allen.ac.in'. Only real, well-known ones")
    avoid: List[str] = Field(default_factory=list, description="Subjects the blog must not cover")
    brand: str = Field("", description="The institute's name as people would search it")
    category: str = Field("", description="What it is, in the words people search with, without the place: "
                                          "e.g. 'NEET coaching', 'CA classes', 'IELTS institute'")
    local_areas: List[str] = Field(default_factory=list, description="The institute's city first, then up to 5 "
                                                                     "nearby cities or areas its leads come from")
    selling_points: List[str] = Field(default_factory=list, description="Up to 8 concrete facts the institute "
                                                                        "states about itself (results, years, "
                                                                        "faculty, board, batch size, fees model). "
                                                                        "Only what the input says; never invent")
    rival_names: List[str] = Field(default_factory=list, description="Up to 8 institutes or brands leads compare "
                                                                     "it with (named in call objections) or that "
                                                                     "clearly compete for the same students")


SYSTEM = (
    "You plan content research for the blog of an education institute. From the institute and its courses, "
    "write the niche brief a researcher uses to find what the institute's future learners search for. "
    "Seeds are what learners type, not course names. Prefer the learner's own words; include exam names, "
    "career questions, comparisons and fees questions where they fit. Include local searches with the "
    "category and the institute's city (e.g. 'neet coaching in indore', 'best neet coaching indore fees'). "
    "Use the website text and the lead data to learn what the institute really offers and who enquires: "
    "the campaigns with most leads matter most. Selling points must be facts from the input only. Rival "
    "names come from the call objections first. Do not invent competitors you are not sure exist."
)


def _clean(xs: List[str], n: int, maxlen: int = 120) -> List[str]:
    out: List[str] = []
    for x in xs or []:
        t = " ".join(str(x).split())[:maxlen]
        if t and t.lower() not in [o.lower() for o in out]:
            out.append(t)
    return out[:n]


def _domain(s: str) -> str:
    s = re.sub(r"^https?://", "", str(s).strip().lower()).split("/")[0]
    return s[4:] if s.startswith("www.") else s


def normalize(raw: Dict[str, Any]) -> Dict[str, Any]:
    """Validates a brief (AI or admin) into the stored shape."""
    b = Brief.model_validate(raw)
    gl = b.country.strip().lower()
    gl = COUNTRY_TO_GL.get(gl, gl)
    if gl not in GEO_IDS:
        gl = "in"
    langs = [lang.strip().lower()[:2] for lang in b.languages if lang.strip()] or ["en"]
    return {
        "audience": b.audience.strip()[:400], "offer": b.offer.strip()[:300], "country": gl,
        "languages": list(dict.fromkeys(langs))[:3],
        "seeds": _clean(b.seeds, 40, 80), "buyer_queries": _clean(b.buyer_queries, 12, 200),
        "competitors": [d for d in dict.fromkeys(_domain(c) for c in b.competitors) if "." in d][:10],
        "avoid": _clean(b.avoid, 20, 120),
        "brand": " ".join(b.brand.split())[:120], "category": " ".join(b.category.split())[:80],
        "local_areas": _clean(b.local_areas, 6, 60), "selling_points": _clean(b.selling_points, 8, 200),
        "rival_names": _clean(b.rival_names, 8, 80), "version": BRIEF_VERSION,
    }


def website_text(raw_jsons: List[str], limit: int = WEBSITE_TEXT_CHARS) -> str:
    """Readable text from the live site JSON: strings under text-like keys, tags stripped, deduplicated."""
    seen: List[str] = []
    total = 0

    def walk(node: Any, key: str = "") -> None:
        nonlocal total
        if total >= limit:
            return
        if isinstance(node, dict):
            for k, v in node.items():
                walk(v, str(k))
        elif isinstance(node, list):
            for v in node:
                walk(v, key)
        elif isinstance(node, str) and _TEXT_KEYS.search(key or ""):
            t = " ".join(re.sub(r"<[^>]+>", " ", node).split())
            if 12 <= len(t) <= 600 and not _SKIP_VALUE.match(t) and t not in seen:
                seen.append(t)
                total += len(t) + 1

    for raw in raw_jsons or []:
        try:
            walk(json.loads(raw))
        except (ValueError, TypeError):
            continue
    return "\n".join(seen)[:limit]


SITE_SYSTEM = (
    "You plan content research for the blog of one business website (a product or a service), run from "
    "an institute's account that may own several such websites. Write the niche brief only from this "
    "website: its own text, what it says about itself and its existing articles. Nothing else the account "
    "does belongs in it. Seeds are what this website's buyers type into Google about the problems the "
    "product solves, the jobs it does, alternatives and prices, not the product's own feature names. "
    "Buyer queries are full questions a buyer asks before choosing a product like this one. The brand is "
    "the product's name. Selling points must be facts from the input only. Competitors are real, "
    "well-known products or sites competing for the same buyers. Local areas only if the site is clearly "
    "local; otherwise leave them empty."
)


def _safe(fn, *a, **kw):
    """A reader whose table may be missing or empty on this database never stops the brief."""
    try:
        with btdb.session() as db:
            return fn(db, *a, **kw)
    except Exception:  # noqa: BLE001
        return []


def _inputs(institute_id: str) -> Dict[str, Any]:
    with btdb.session() as db:
        out = {
            "institute": store.institute_profile(db, institute_id),
            "courses": store.institute_courses(db, institute_id),
            "posts": [p["title"] for p in store.institute_posts(db, institute_id, limit=60)],
            "hosts": store.institute_hosts(db, institute_id),
        }
    out["website"] = website_text(_safe(store.website_json, institute_id))
    out["campaigns"] = _safe(store.lead_campaigns, institute_id)
    out["lead_cities"] = _safe(store.lead_cities, institute_id)
    out["objections"] = [redact_text(o) for o in _safe(store.call_objections, institute_id)][:60]
    return out


async def _site_inputs(agent: Dict[str, Any]) -> Dict[str, Any]:
    """A website's engine: the brief comes from that website (its home page, what its context says,
    its articles), never from the institute's courses, leads or calls."""
    from . import providers, site_posts
    from .writer import page_text

    institute_id, destination_id = agent["institute_id"], agent["destination_id"]

    def load():
        with btdb.session() as db:
            sites = store.destination_sites(db, institute_id, destination_id, active_only=False)
            posts = [p["title"] for p in store.institute_posts(db, institute_id, limit=60,
                                                                destination_id=destination_id)]
            return (sites[0] if sites else None), posts

    site, posts = await asyncio.to_thread(load)
    if not site:
        raise ValueError("The website of this blog engine was removed")
    home = await providers.fetch_text(site["root"] + "/")
    on_site = await site_posts.existing_site_posts(institute_id, set(), destination_id=destination_id)
    summary = ((agent.get("cursor_json") or {}).get("engine") or {}).get("context_summary")
    return {
        "kind": "site",
        "institute": {"name": agent.get("name") or site.get("name") or site["host"], "type": "website",
                      "website_url": site["root"], "description": summary},
        "courses": [],
        "posts": (posts + [p["title"] for p in on_site])[:60],
        "hosts": [site["host"]],
        "website": page_text(home, WEBSITE_TEXT_CHARS),
    }


def redact_text(s: str) -> str:
    from .collectors import redact
    return redact(str(s))


def inputs_hash(inputs: Dict[str, Any]) -> str:
    basis = {"i": inputs.get("institute"), "c": sorted((c.get("name") or "") + "|" + (c.get("tags") or "")
                                                      for c in inputs.get("courses") or []),
             "w": hashlib.sha256((inputs.get("website") or "").encode()).hexdigest()}
    return hashlib.sha256(json.dumps(basis, sort_keys=True, default=str).encode()).hexdigest()


def needs_rebuild(agent: Dict[str, Any], current_hash: str) -> bool:
    if not agent.get("brief_json"):
        return True
    if agent.get("brief_source") == "EDITED":
        return False
    if agent.get("brief_hash") != current_hash:
        return True
    if int((agent.get("brief_json") or {}).get("version") or 1) < BRIEF_VERSION:
        return True
    built = agent.get("brief_built_at")
    if isinstance(built, str):
        built = datetime.fromisoformat(built)
    return built is None or datetime.now(timezone.utc) - built.astimezone(timezone.utc) > REBUILD_AFTER


async def ensure_brief(agent: Dict[str, Any], *, ctx: llm.CallContext, force: bool = False) -> Dict[str, Any]:
    if agent.get("destination_id"):
        inputs = await _site_inputs(agent)
    else:
        inputs = await asyncio.to_thread(_inputs, agent["institute_id"])
    h = inputs_hash(inputs)
    if not force and not needs_rebuild(agent, h):
        return agent["brief_json"]
    brief = await build(inputs, ctx=ctx)
    # own hosts travel with the brief so search results from the institute's own site are recognised
    brief["own_hosts"] = inputs.get("hosts") or []
    website = (inputs.get("institute") or {}).get("website_url")
    if website:
        brief["own_hosts"] = list(dict.fromkeys(brief["own_hosts"] + [_domain(website)]))
    with btdb.session() as db:
        store.set_brief(db, agent["id"], brief, "AUTO", h)
    agent["brief_json"] = brief
    return brief


async def build(inputs: Dict[str, Any], *, ctx: Optional[llm.CallContext] = None) -> Dict[str, Any]:
    if inputs.get("kind") == "site":
        return await build_site(inputs, ctx=ctx)
    inst = inputs.get("institute") or {}
    courses = inputs.get("courses") or []
    lines = [f"Institute: {inst.get('name') or '?'} (type: {inst.get('type') or '?'}); "
             f"place: {', '.join(str(inst[k]) for k in ('address_line', 'city', 'state', 'country') if inst.get(k)) or 'unknown'}; "
             f"website: {inst.get('website_url') or 'none'}"]
    facts = [f"{k.replace('_', ' ')}: {inst[k]}" for k in ("board", "affiliation_number", "founded_date",
                                                           "staff_strength", "school_strength") if inst.get(k)]
    if facts:
        lines.append("Facts: " + "; ".join(str(f) for f in facts))
    for k in ("description", "cover_text"):
        v = " ".join(str(inst.get(k) or "").split())
        if v:
            lines.append(f"{k.replace('_', ' ').capitalize()}: {v[:1200]}")
    if inputs.get("website"):
        lines += ["", "Text on its live website:", inputs["website"]]
    if inputs.get("campaigns"):
        lines += ["", "Lead campaigns with enquiries in the last 6 months (name: leads):"]
        lines += [f"- {c.get('name')}: {c.get('leads')}" for c in inputs["campaigns"]]
    if inputs.get("lead_cities"):
        lines += ["", "Where leads come from (city: leads): "
                  + ", ".join(f"{c.get('city')}: {c.get('leads')}" for c in inputs["lead_cities"])]
    if inputs.get("objections"):
        lines += ["", "Objections leads raised on calls (anonymised):"] + [f"- {o}" for o in inputs["objections"][:40]]
    lines += ["", "Courses:"]
    for c in courses[:40]:
        bits = [f"- {c.get('name')}"]
        if c.get("tags"):
            bits.append(f"tags: {c['tags'][:150]}")
        for k in ("who_should_learn", "why_learn", "about"):
            v = " ".join(str(c.get(k) or "").split())
            if v:
                bits.append(f"{k}: {v[:250]}")
        lines.append(" | ".join(bits))
    if not courses:
        lines.append("- (no active courses; infer from the institute)")
    if inputs.get("posts"):
        lines += ["", "Existing blog posts:"] + [f"- {t}" for t in inputs["posts"][:40]]
    out = await llm.ask(SYSTEM, "\n".join(lines), Brief, purpose="brief", ctx=ctx, max_tokens=4000)
    return normalize(out.model_dump())


async def build_site(inputs: Dict[str, Any], *, ctx: Optional[llm.CallContext] = None) -> Dict[str, Any]:
    """The brief of one website's engine: the product the website sells, from the website alone."""
    site = inputs.get("institute") or {}
    lines = [f"Website: {site.get('name') or '?'} ({site.get('website_url') or '?'})"]
    if site.get("description"):
        lines.append(f"What it says about itself: {' '.join(str(site['description']).split())[:1500]}")
    if inputs.get("website"):
        lines += ["", "Text on its home page:", inputs["website"]]
    if inputs.get("posts"):
        lines += ["", "Existing articles on its blog:"] + [f"- {t}" for t in inputs["posts"][:40]]
    out = await llm.ask(SITE_SYSTEM, "\n".join(lines), Brief, purpose="brief", ctx=ctx, max_tokens=4000)
    return normalize(out.model_dump())


def apply_edit(agent: Dict[str, Any], edited: Dict[str, Any]) -> Dict[str, Any]:
    """An admin's brief: validated, own hosts kept, stored as EDITED."""
    brief = normalize({**(agent.get("brief_json") or {}), **edited})
    brief["own_hosts"] = (agent.get("brief_json") or {}).get("own_hosts") or []
    with btdb.session() as db:
        store.set_brief(db, agent["id"], brief, "EDITED", agent.get("brief_hash"))
    return brief
