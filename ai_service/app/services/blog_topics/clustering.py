"""Signals -> topics. The AI groups new signals into blog topics for the institute, or into topics the
agent already has, decides whether an existing post already covers one (REFRESH that post instead of a
NEW one), and drops what does not fit the brief. It sees rejected topics with their reasons and must not
suggest their like again.

A topic carries what the Create blog form needs (form.py): title, blog type, target keyword, audience,
competitors or tools to cover, angle and the questions to answer.
"""
from __future__ import annotations

import asyncio
import json
import logging
from datetime import datetime, timedelta, timezone
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, ConfigDict, Field

from . import db as btdb
from . import llm, site_learn, site_posts, store

logger = logging.getLogger(__name__)

BATCH = 120
MAX_BATCHES = 4
TREND_DAYS = 7
# the Create blog form's "Blog type" dropdown
FORMATS = ("COMPARISON", "ALTERNATIVES", "BEST_LIST", "HOW_TO", "TREND", "CASE_STUDY")


class TopicOut(BaseModel):
    model_config = ConfigDict(extra="ignore")

    title: str = Field(description="Working title of the post, in the reader's words")
    primary_keyword: str = Field(description="The one search phrase the post targets, lower case, as people type it")
    existing_keyword: Optional[str] = Field(None, description="When this is one of the agent's existing topics, "
                                                              "its primary keyword exactly as listed; else null")
    secondary_keywords: List[str] = Field(default_factory=list, description="Up to 8 close variants")
    questions: List[str] = Field(default_factory=list, description="Up to 8 questions the post must answer")
    format: Literal[FORMATS] = Field(description="Blog type: COMPARISON (X vs Y, or us vs them), ALTERNATIVES "  # type: ignore[valid-type]
                                                 "(best alternatives to X), BEST_LIST (best tools / courses / "
                                                 "institutes for ...), HOW_TO (a guide, explainer, fees or "
                                                 "cost question), TREND (news reaction), CASE_STUDY (a result "
                                                 "story or original data)")
    intent: Literal["INFORMATIONAL", "COMMERCIAL", "TRANSACTIONAL", "NAVIGATIONAL"]
    buyer_fit: int = Field(ge=0, le=3, description="0 = no link to the courses, 1 = audience only, "
                                                   "2 = leads naturally to a course, 3 = reader is choosing a course")
    language: str = Field("en", description="Two-letter code of the language the searches are in")
    why_now: str = Field(description="One sentence: the evidence that people want this now")
    audience: Optional[str] = Field(None, description="Who this post is for, when narrower than the brief's "
                                                      "audience; else null")
    competitors: List[str] = Field(default_factory=list, description="Competitors, institutes, tools or courses "
                                                                     "the post must cover by name (needed for "
                                                                     "COMPARISON, ALTERNATIVES and BEST_LIST); "
                                                                     "up to 8, as people name them")
    angle: str = Field("", description="One or two sentences: what the post adds that the results ranking today "
                                       "miss, and where the institute's courses honestly fit")
    course_id: Optional[str] = Field(None, description="The id of the ONE course a reader of this post would buy, "
                                                       "exactly as in COURSES; null when none fits")
    stage: Literal["BUYING", "CONSIDERING", "LEARNING"] = Field(
        "LEARNING", description="Where the searcher is: BUYING (fees, admission, which one to join, vs, reviews), "
                                "CONSIDERING (is it worth it, how to choose, career after), LEARNING (just wants "
                                "to know or study; rarely buys)")
    kind: Literal["NEW", "REFRESH"]
    target_post_id: Optional[str] = Field(None, description="For REFRESH: the id of the existing post to update")
    trend: bool = Field(False, description="True when interest is driven by recent news and will fade in weeks")
    target_page: Optional[str] = Field(None, description="A website engine: the path of the ONE page from "
                                                         "WEBSITE PAGES a reader of this post should go to next "
                                                         "(the industry, use case, comparison or pricing page it "
                                                         "leads to); null when none fits")
    signal_ids: List[int] = Field(description="Numbers of the signals this topic covers")


class ClusterOut(BaseModel):
    model_config = ConfigDict(extra="ignore")

    topics: List[TopicOut] = Field(default_factory=list)
    noise: List[int] = Field(default_factory=list, description="Numbers of signals that fit no useful topic")


SYSTEM = (
    "You are the content strategist of an education institute's blog. You receive search signals people "
    "produced (autocomplete suggestions, People-also-ask questions, forum threads, competitors' new posts, "
    "news, questions leads asked on calls and in chat, AI-assistant follow-ups, Keyword Planner ideas) and "
    "group them into blog post topics that would bring the institute's future learners to its site and turn "
    "them into enquiries.\n"
    "Rules:\n"
    "- One topic = one post = one primary keyword. Merge near-duplicates. Prefer the phrasing people search.\n"
    "- If a signal belongs to one of the EXISTING TOPICS, return that topic with existing_keyword set.\n"
    "- If an EXISTING POST already answers it, return kind REFRESH with target_post_id, only when the post "
    "  would clearly gain from an update; otherwise drop the signal as noise.\n"
    "- An EXISTING POST whose id starts with site: is already on the institute's website (written there, "
    "  not by us): a topic it answers is covered, so drop it. Never REFRESH a site: post.\n"
    "- Never suggest a topic like a REJECTED one (read the reasons), nor anything in the brief's avoid list.\n"
    "- Drop navigational searches for other brands, spam, and anything unrelated to the audience.\n"
    "- Leads' questions are already anonymised; never put a person, phone or place of a person in a topic.\n"
    "- Follow the PLAN: topics should sell its PRIORITY COURSES to its SEGMENTS through BUYER SEARCHES; "
    "  avoid BROWSER SEARCHES unless the topic leads straight to a course. Every topic names the course a "
    "  reader would buy (course_id) and the searcher's stage.\n"
    "- Write for THIS institute, not a generic one: use its BRAND, CATEGORY and SELLING POINTS. Use the place "
    "  in a topic only when the PLAN's market scope is LOCAL, REGIONAL or MIXED (e.g. 'Best NEET coaching in "
    "  Indore: fees, results, batches'); for a NATIONAL scope write for buyers anywhere.\n"
    "- RIVALS are real institutes around it or named by its leads. Signals about a rival (source rival) "
    "  make COMPARISON ('<Brand> vs <Rival>') or ALTERNATIVES ('<Rival> alternatives in <City>') topics; "
    "  name the rivals the post covers in competitors, only from RIVALS. The institute is one fair option, "
    "  never a fake winner; claims about it come only from SELLING POINTS.\n"
    "- Prefer buyer topics: a reader comparing options, looking for alternatives, or asking about fees and "
    "  choice is closest to enrolling. Signals like '[name] vs', '[name] alternatives', 'best ... for' "
    "  make COMPARISON, ALTERNATIVES and BEST_LIST topics; name what they compare in competitors.\n"
    "- Only topics you would bet a writer's day on. Quality over count."
)


def _prompt(brief: Dict[str, Any], signals: List[Dict[str, Any]], topics: List[Dict[str, Any]],
            posts: List[Dict[str, Any]], rivals: Optional[List[Dict[str, Any]]] = None,
            plan: Optional[Dict[str, Any]] = None, courses: Optional[Dict[str, Dict[str, Any]]] = None,
            context: Optional[Dict[str, Any]] = None, context_only: bool = False,
            pages: Optional[List[Dict[str, Any]]] = None, gaps: Optional[List[Dict[str, Any]]] = None,
            competition: Optional[List[str]] = None) -> str:
    lines = list(competition or [])
    if pages:
        gap_paths = {g["path"] for g in gaps or []}
        lines += ["WEBSITE PAGES (path | kind | title | NO POST = no post leads to it yet). Prefer topics whose "
                  "readers need a NO POST page, set target_page to the page each topic leads to, and favour "
                  "buyers: comparisons, alternatives, 'X for <industry>', pricing and how-to-choose over news "
                  "and definitions. Signals with source site_gap are those pages:"]
        lines += [f"- {p['path']} | {p['kind']} | {p.get('title') or '-'}"
                  + (" | NO POST" if p["path"] in gap_paths else "") for p in pages[:60]]
        lines.append("")
    if context:
        lines += ["CONTEXT the institute added (" + ("make topics ONLY about it" if context_only else
                                                   "connect it to what the institute sells") + "):",
                  json.dumps({k: context.get(k) for k in ("summary", "subjects", "questions")}, ensure_ascii=False),
                  "Signals with source context come from it.", ""]
    if plan:
        lines += ["PLAN:", json.dumps({k: plan.get(k) for k in ("summary", "market_scope", "segments",
                                                                 "buyer_searches", "browser_searches", "timing")},
                                      ensure_ascii=False)]
        if plan.get("priority_courses"):
            lines.append("PRIORITY COURSES: " + "; ".join(f"{p['course_id']} ({p.get('why', '')})"
                                                        for p in plan["priority_courses"]))
    if courses:
        lines.append("COURSES (id | name): " + "; ".join(f"{cid} | {c.get('name')}" for cid, c in courses.items()))
    lines += ["", "BRIEF:", json.dumps({k: brief.get(k) for k in ("brand", "category", "local_areas", "audience", "offer",
                                                              "country", "languages", "selling_points",
                                                              "competitors", "avoid")},
                                  ensure_ascii=False)]
    if rivals:
        lines += ["", "RIVALS (name | where found | Google rating | website):"]
        lines += [f"- {r['name']} | {r.get('source')} | "
                  + (f"{r['rating']}★ ({r.get('reviews') or 0} reviews)" if r.get("rating") else "-")
                  + f" | {r.get('domain') or '-'}" for r in rivals[:12]]
    lines += ["", "EXISTING TOPICS (keyword | status | title | reject reason):"]
    for t in topics:
        lines.append(f"- {t['primary_keyword']} | {t['status']} | {t['title']}"
                     + (f" | {t['reject_reason']}" if t.get("reject_reason") else ""))
    lines += ["", "EXISTING POSTS (id | title | what it covers):"] + [
        f"- {p['id']} | {p['title']}" + (f" | {p['about']}" if p.get("about") else "") for p in posts[:150]]
    lines += ["", "SIGNALS (number | source | hits | text):"]
    for i, s in enumerate(signals, start=1):
        extra = ""
        meta = s.get("meta_json") or {}
        if meta.get("volume"):
            extra = f" [volume {meta['volume']}]"
        lines.append(f"{i} | {s['source']} | {s.get('hits') or 1} | {s['text']}{extra}")
    return "\n".join(lines)


def to_rows(out: ClusterOut, signals: List[Dict[str, Any]], topics: List[Dict[str, Any]],
            posts: List[Dict[str, Any]], course_ids: Optional[set] = None,
            page_paths: Optional[set] = None) -> List[Dict[str, Any]]:
    """The AI's topics as upsert rows: signal numbers checked, existing keywords honoured, a REFRESH
    pointing at an unknown post becomes NEW, a target page kept only when it is one of the site's pages."""
    known = {t["keyword_norm"]: t for t in topics}
    post_ids = {p["id"] for p in posts if not p.get("external")}
    site_ids = {p["id"] for p in posts if p.get("external")}
    rows: List[Dict[str, Any]] = []
    for t in out.topics:
        sig = [signals[i - 1] for i in dict.fromkeys(t.signal_ids) if 1 <= i <= len(signals)]
        if not sig:
            continue
        keyword = t.primary_keyword
        if t.existing_keyword and store.norm_keyword(t.existing_keyword) in known:
            keyword = known[store.norm_keyword(t.existing_keyword)]["primary_keyword"]
        if not store.norm_keyword(keyword):
            continue
        kind, target = t.kind, t.target_post_id
        if kind == "REFRESH" and target in site_ids:
            continue  # the website already has it, and that page is not ours to update
        if kind == "REFRESH" and target not in post_ids:
            kind, target = "NEW", None
        if kind == "NEW":
            target = None
        sources: Dict[str, int] = {}
        for s in sig:
            sources[s["source"]] = sources.get(s["source"], 0) + 1
        rows.append({
            "title": t.title.strip(), "primary_keyword": keyword.strip().lower(),
            "secondary_keywords": [k.strip().lower() for k in t.secondary_keywords if k.strip()][:8],
            "questions": [q.strip() for q in t.questions if q.strip()][:8], "format": t.format, "intent": t.intent,
            "buyer_fit": t.buyer_fit, "language": (t.language or "en")[:2].lower(), "why_now": t.why_now.strip(),
            "kind": kind, "target_post_id": target,
            "plan": {"audience": (t.audience or "").strip()[:300] or None,
                     "competitors": list(dict.fromkeys(c.strip() for c in t.competitors if c.strip()))[:8],
                     "angle": t.angle.strip()[:600],
                     "course_id": t.course_id if t.course_id and t.course_id in (course_ids or set()) else None,
                     "stage": t.stage,
                     "target_page": t.target_page if t.target_page and t.target_page in (page_paths or set()) else None},
            "expires_at": (datetime.now(timezone.utc) + timedelta(days=TREND_DAYS)) if t.trend else None,
            "evidence": {"signals": [{"source": s["source"], "text": s["text"], "url": s.get("url")} for s in sig[:10]],
                         "sources": sources},
            "_signal_ids": [s["id"] for s in sig],
        })
    return rows


async def run(agent: Dict[str, Any], brief: Dict[str, Any], *, ctx: llm.CallContext,
              max_batches: int = MAX_BATCHES, rivals: Optional[List[Dict[str, Any]]] = None,
              plan: Optional[Dict[str, Any]] = None,
              courses: Optional[Dict[str, Dict[str, Any]]] = None,
              context: Optional[Dict[str, Any]] = None, context_only: bool = False,
              context_id: Optional[str] = None) -> Dict[str, int]:
    """Clusters up to max_batches batches of new signals. Returns {"batches", "topics_new", "topics_seen"}.
    A topic grouped around a context only is tagged with it (plan.context_id), so a later Find around the
    same context still finds it when that run brings no new signals."""
    stats = {"batches": 0, "topics_new": 0, "topics_seen": 0}
    # what the website already published, with real titles once the engine learned the site
    on_site = (site_learn.learned_posts(agent)
               or await site_posts.existing_site_posts(agent["institute_id"], destination_id=agent.get("destination_id")))
    pages = site_learn.money_pages(agent)
    gaps = site_learn.learned(agent).get("gaps") or []
    from . import competitor_study
    competition = competitor_study.prompt_lines(agent)
    for _ in range(max_batches):
        def load():
            with btdb.session() as db:
                return (store.unclustered(db, agent["id"], BATCH), store.topics_for_prompt(db, agent["id"]),
                        store.institute_posts(db, agent["institute_id"], limit=150,
                                              destination_id=agent.get("destination_id")))
        signals, topics, posts = await asyncio.to_thread(load)
        ours = {p["slug"] for p in posts}
        posts = posts + [p for p in on_site if p["slug"] not in ours]
        if not signals:
            break
        out = await llm.ask(SYSTEM, _prompt(brief, signals, topics, posts, rivals, plan, courses, context, context_only,
                                            pages=pages, gaps=gaps, competition=competition), ClusterOut, purpose="cluster", ctx=ctx)
        rows = to_rows(out, signals, topics, posts, course_ids=set(courses or {}),
                       page_paths={p["path"] for p in pages})
        if context_only and context_id:
            for r in rows:
                r["plan"]["context_id"] = context_id

        def save():
            new = 0
            done: set = set()
            with btdb.session() as db:
                for r in rows:
                    ids = r.pop("_signal_ids")
                    topic_id, created = store.upsert_topic(db, agent, r)
                    store.mark_clustered(db, ids, topic_id)
                    done.update(ids)
                    new += int(created)
                # the rest of the batch (noise, or left out) is done too: it comes back if it repeats in 7 days
                store.mark_clustered(db, [s["id"] for s in signals if s["id"] not in done], None)
                if new and ctx.day:
                    store.bump_day(db, agent["id"], ctx.day, topics_new=new)
            return new
        new = await asyncio.to_thread(save)
        stats["batches"] += 1
        stats["topics_new"] += new
        stats["topics_seen"] += len(rows) - new
        if len(signals) < BATCH:
            break
    return stats
