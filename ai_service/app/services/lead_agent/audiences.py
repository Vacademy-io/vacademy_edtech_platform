"""Audiences under one agent (plan J1, 2026-12-26).

A brief's industries were only search terms. Each one is now an audience: its own opening angle and,
optionally, its own lead list. A lead is tagged with the audience it was found as, when research saves
it (research._save): lead_json["audience"] = {"name", "angle", "audience_id"}. Delivery sends it to that
audience's list (the agent's own list when none is set), and the engagement engine reads the angle with
the rest of the research (admin_core LeadResearchDataPointProvider), so a school and a coaching institute
do not get the same first message.

A3 rides along: a lead on a competitor's platform gets lead_json["switch_from"] (the platforms' names), so
the counsellor and the engine pitch a switch.
"""
from __future__ import annotations

import re
from typing import Any, Dict, List, Optional

from . import engine_api

ANGLE_MAX = 300


def _key(s: Any) -> str:
    return re.sub(r"\s+", " ", str(s or "")).strip().lower()


def brief_audiences(brief: Dict[str, Any]) -> List[Dict[str, Any]]:
    """The brief's industries as audiences (only the ones with a name or search term)."""
    return [i for i in (brief.get("industries") or []) if isinstance(i, dict) and (i.get("name") or i.get("search_term"))]


def find(cand: Dict[str, Any], lead: Optional[Dict[str, Any]], brief: Dict[str, Any]) -> Optional[Dict[str, Any]]:
    """The brief industry this lead was found as, or None. In order: the Maps search term it came from (the
    plan's lanes and the frontier keep it), the kind its Maps category or name shows, the kind its website
    says it is (what_they_do), and the only industry when the brief has one."""
    industries = brief_audiences(brief)
    if not industries:
        return None
    by_key: Dict[str, Dict[str, Any]] = {}
    for i in industries:
        for k in (i.get("search_term"), i.get("name")):
            if k:
                by_key.setdefault(_key(k), i)
    disc = cand.get("discovery_json") or {}
    term = _key(disc.get("term"))
    if term and term in by_key:
        return by_key[term]
    org = (lead or {}).get("organisation") or {}
    name = org.get("name") or cand.get("org_name") or ""
    listing = disc.get("maps") if isinstance(disc.get("maps"), dict) else {}
    for subject in (str(listing.get("type") or ""), term, str(org.get("what_they_do") or "")):
        if not subject:
            continue
        label = engine_api.maps_kind(subject, name, industries)
        if label and _key(label) in by_key:
            return by_key[_key(label)]
    return industries[0] if len(industries) == 1 else None


def tag(cand: Dict[str, Any], lead: Dict[str, Any], brief: Dict[str, Any],
        score_json: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
    """The lead with its audience (J1) and what it would switch from (A3). Never raises: a lead that cannot
    be tagged goes out as before, to the agent's list with the brief's general pitch."""
    out = dict(lead)
    try:
        industry = find(cand, lead, brief)
        if industry is not None:
            angle = " ".join(str(industry.get("angle") or "").split())[:ANGLE_MAX]
            out["audience"] = {"name": industry.get("name") or industry.get("search_term"),
                               "angle": angle or None,
                               "audience_id": (str(industry.get("audience_id") or "").strip() or None)}
        switch = switch_from(lead, score_json)
        if switch:
            out["switch_from"] = switch
    except Exception:  # noqa: BLE001 - tagging is a refinement, never a reason to lose a lead
        pass
    return out


def switch_from(lead: Dict[str, Any], score_json: Optional[Dict[str, Any]]) -> Optional[str]:
    """The competitor platforms the organisation uses, by name ("Classplus, Teachmint"), or None."""
    flags = [str(f) for f in (score_json or {}).get("flags") or []]
    keys = {f.partition(":")[2] for f in flags if f.startswith("competitor_platform:")}
    if not keys:
        return None
    names = []
    for p in lead.get("platforms") or []:
        if isinstance(p, dict) and p.get("key") in keys and p.get("name"):
            names.append(str(p["name"]))
    if not names:
        names = sorted(k for k in keys if k)
    return ", ".join(dict.fromkeys(names)) or None


def list_for(cand: Dict[str, Any], agent: Dict[str, Any]) -> str:
    """The lead list a candidate is delivered to: its audience's list as the brief says now (an admin who
    changes an audience's list moves the leads still waiting too), else the agent's own."""
    default_list = agent.get("audience_id")
    audience = ((cand.get("lead_json") or {}).get("audience") or {})
    name = _key(audience.get("name"))
    if not name:
        return default_list
    for i in brief_audiences(agent.get("brief_json") or {}):
        if name in (_key(i.get("name")), _key(i.get("search_term"))):
            return str(i.get("audience_id") or "").strip() or default_list
    return default_list


__all__ = ["find", "tag", "switch_from", "list_for", "brief_audiences"]
