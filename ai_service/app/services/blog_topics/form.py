"""A topic as the Create blog form's fields, for the form's "Find topics" list: one click on a
suggestion fills the form. Field names follow the form in the blog generator spec.

What the topic does not know comes from the agent's settings (tone, lead_campaign_id, category) or a
default per blog type (length, layout); the person can change any of it in the form before Generate.
"""
from __future__ import annotations

from typing import Any, Dict, List, Optional

# Short (800 words) | Standard (1,500) | Long guide (2,500+)
LENGTH_BY_TYPE = {"TREND": "SHORT", "COMPARISON": "STANDARD", "ALTERNATIVES": "STANDARD", "HOW_TO": "STANDARD",
                  "CASE_STUDY": "STANDARD", "BEST_LIST": "LONG"}
# catalogue_blog_post.template, per the spec's template table
LAYOUT_BY_TYPE = {"COMPARISON": "SIDEBAR_TOC", "ALTERNATIVES": "MAGAZINE", "BEST_LIST": "SIDEBAR_TOC",
                  "HOW_TO": "CLASSIC", "TREND": "CLASSIC", "CASE_STUDY": "MAGAZINE"}
TYPE_LABELS = {"COMPARISON": "Comparison", "ALTERNATIVES": "Alternatives", "BEST_LIST": "Best tools list",
               "HOW_TO": "How-to guide", "TREND": "Trend or news", "CASE_STUDY": "Case study"}
TONES = ("PROFESSIONAL", "FRIENDLY")
MAX_SOURCES = 8


def _sources(topic: Dict[str, Any]) -> List[Dict[str, str]]:
    """Links from the evidence (news, competitors' posts, threads, AI-answer citations): facts the writer
    starts from. Leads' questions have no link and stay out."""
    out: List[Dict[str, str]] = []
    seen = set()
    for s in ((topic.get("evidence_json") or {}).get("signals") or []):
        url = (s.get("url") or "").strip()
        if not url.startswith(("http://", "https://")) or url in seen:
            continue
        seen.add(url)
        out.append({"url": url, "title": str(s.get("text") or "")[:200], "source": s.get("source") or ""})
        if len(out) >= MAX_SOURCES:
            break
    return out


def _angle(plan: Dict[str, Any], questions: List[str]) -> str:
    parts = [str(plan.get("angle") or "").strip()]
    if questions:
        parts.append("Questions to answer:\n" + "\n".join(f"- {q}" for q in questions))
    return "\n\n".join(p for p in parts if p)


def prefill(topic: Dict[str, Any], brief: Optional[Dict[str, Any]], settings: Optional[Dict[str, Any]]) -> Dict[str, Any]:
    brief, settings = brief or {}, settings or {}
    plan = topic.get("plan_json") or {}
    blog_type = topic.get("format") or "HOW_TO"
    questions = [q for q in (topic.get("questions_json") or []) if q]
    tone = str(settings.get("tone") or "PROFESSIONAL").upper()
    return {
        "topic_id": topic["id"],
        "title": topic["title"],
        "blog_type": blog_type,
        "target_keyword": topic["primary_keyword"],
        "audience": plan.get("audience") or brief.get("audience") or None,
        "competitors": plan.get("competitors") or [],
        "angle": _angle(plan, questions),
        "questions": questions,
        "sources": _sources(topic),
        "length": LENGTH_BY_TYPE.get(blog_type, "STANDARD"),
        "language": topic.get("language") or "en",
        "tone": tone if tone in TONES else "PROFESSIONAL",
        "lead_campaign_id": settings.get("lead_campaign_id"),
        "category": settings.get("category"),
        "layout": LAYOUT_BY_TYPE.get(blog_type, "CLASSIC"),
        # REFRESH: the form opens this post for an update instead of a new one
        "refresh_post_id": topic.get("target_post_id") if topic.get("kind") == "REFRESH" else None,
    }
