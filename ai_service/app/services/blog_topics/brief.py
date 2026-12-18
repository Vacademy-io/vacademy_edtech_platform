"""The niche brief: what the researcher researches for one institute.

Derived by AI from the institute (name, type, place, website), its active courses and its existing
catalogue blog posts; an admin may edit it (brief_source EDITED, then it is never rebuilt on its own).
An AUTO brief is rebuilt when what it was derived from changes (brief_hash) or it is 30 days old.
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


SYSTEM = (
    "You plan content research for the blog of an education institute. From the institute and its courses, "
    "write the niche brief a researcher uses to find what the institute's future learners search for. "
    "Seeds are what learners type, not course names. Prefer the learner's own words; include exam names, "
    "career questions, comparisons and fees questions where they fit. Do not invent competitors you are "
    "not sure exist."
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
    }


def _inputs(institute_id: str) -> Dict[str, Any]:
    with btdb.session() as db:
        return {
            "institute": store.institute_profile(db, institute_id),
            "courses": store.institute_courses(db, institute_id),
            "posts": [p["title"] for p in store.institute_posts(db, institute_id, limit=60)],
            "hosts": store.institute_hosts(db, institute_id),
        }


def inputs_hash(inputs: Dict[str, Any]) -> str:
    basis = {"i": inputs.get("institute"), "c": sorted((c.get("name") or "") + "|" + (c.get("tags") or "")
                                                      for c in inputs.get("courses") or [])}
    return hashlib.sha256(json.dumps(basis, sort_keys=True, default=str).encode()).hexdigest()


def needs_rebuild(agent: Dict[str, Any], current_hash: str) -> bool:
    if not agent.get("brief_json"):
        return True
    if agent.get("brief_source") == "EDITED":
        return False
    if agent.get("brief_hash") != current_hash:
        return True
    built = agent.get("brief_built_at")
    if isinstance(built, str):
        built = datetime.fromisoformat(built)
    return built is None or datetime.now(timezone.utc) - built.astimezone(timezone.utc) > REBUILD_AFTER


async def ensure_brief(agent: Dict[str, Any], *, ctx: llm.CallContext, force: bool = False) -> Dict[str, Any]:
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
    inst = inputs.get("institute") or {}
    courses = inputs.get("courses") or []
    lines = [f"Institute: {inst.get('name') or '?'} (type: {inst.get('type') or '?'}); "
             f"place: {', '.join(str(inst[k]) for k in ('city', 'state', 'country') if inst.get(k)) or 'unknown'}; "
             f"website: {inst.get('website_url') or 'none'}", "", "Courses:"]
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


def apply_edit(agent: Dict[str, Any], edited: Dict[str, Any]) -> Dict[str, Any]:
    """An admin's brief: validated, own hosts kept, stored as EDITED."""
    brief = normalize({**(agent.get("brief_json") or {}), **edited})
    brief["own_hosts"] = (agent.get("brief_json") or {}).get("own_hosts") or []
    with btdb.session() as db:
        store.set_brief(db, agent["id"], brief, "EDITED", agent.get("brief_hash"))
    return brief
