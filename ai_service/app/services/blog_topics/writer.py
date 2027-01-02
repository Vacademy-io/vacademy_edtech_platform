"""Write a blog post from a topic: "Use this topic" in the editor, and the blog engine's nightly post.

Steps (blog generator spec, "Generation pipeline", trimmed to what runs today):
  1. research  the top 5 Google results for the keyword (and, for a comparison, the rivals' own pages):
               the facts each states, with its link, and what they cover and miss
  2. outline   an answer in the first lines, sections that cover what the top results miss, the course
               placed where it honestly fits; shaped by the blog type
  3. write     the article in the institute's voice: only its real selling points, fees and the facts
               found (each linked), no AI cliches; a comparison gets a side-by-side table and a verdict
  4. check     a second AI pass checks claims against the facts and the rules; it is rewritten once on a
               failure, then kept with needs_review and the problems
  5. seo       title, slug, SEO title (<= 60) and description (<= 160), excerpt, tags, category; an FAQ,
               links to 2-4 of its own posts, a dated Sources list and an enquiry section

Nothing is published here: the editor gets the fields (Use this topic), or the engine saves a draft.
The run's cost is charged to the institute's AI credits as one row.
"""
from __future__ import annotations

import asyncio
import json
import logging
import re
import uuid
from datetime import datetime, timezone
from typing import Any, Awaitable, Callable, Dict, List, Literal, Optional

from pydantic import BaseModel, ConfigDict, Field

from . import db as btdb
from . import form as form_mod
from . import images as images_mod
from . import links as links_mod
from . import llm, providers, site_learn, site_posts, store
from .cost import RunCost
from .providers import Counter, ProviderFailed, ProviderUnavailable

logger = logging.getLogger(__name__)

STEPS = ("research", "outline", "write", "check", "images", "seo")
WORDS = {"SHORT": 800, "STANDARD": 1500, "LONG": 2500}
TOP_PAGES = 5
PAGE_CHARS = 3500
RIVAL_PAGES = 2
EST_USD = 0.15  # the affordability check before writing: ~2 searches + 4-6 AI calls on a long article
TEXT_USD = {"SHORT": 0.08, "STANDARD": 0.12, "LONG": 0.2}  # the estimate shown before writing, by length


class WriteOptions(BaseModel):
    """Chosen before writing ("Use this topic"), or the blog engine's settings."""
    model_config = ConfigDict(extra="ignore")
    length: Optional[Literal["SHORT", "STANDARD", "LONG"]] = None  # None = the topic's own
    images: images_mod.ImageOptions = Field(default_factory=images_mod.ImageOptions)
    context_id: Optional[str] = Field(None, max_length=64)  # a context read next to Find topics: its facts


def estimate(opts: WriteOptions, topic_length: str = "STANDARD") -> Dict[str, Any]:
    """AI credits the write will cost, roughly: the text by length, plus every image it may generate."""
    from .finder import estimate_credits

    length = opts.length or topic_length or "STANDARD"
    text = float(estimate_credits(TEXT_USD.get(length, TEXT_USD["STANDARD"])))
    each = float(images_mod.credits_per_image())
    imgs = opts.images.max_generated() * each
    return {"length": length, "text_credits": round(text, 2), "image_credits": round(imgs, 2),
            "credits_per_image": round(each, 2), "max_generated_images": opts.images.max_generated(),
            "total_credits": round(text + imgs, 2)}
BANNED = ("in today's fast-paced world", "in today's digital age", "delve", "unlock the power", "game-changer",
          "game changer", "navigating the", "it's important to note", "in the ever-evolving", "a testament to",
          "embark on", "look no further", "in conclusion", "elevate your", "seamless", "tapestry",
          "revolutionize", "unleash")
TYPE_GUIDE = {
    "COMPARISON": "Open with a verdict box (one paragraph: who should pick which). Then a side-by-side <table> "
                  "(fees, batch size, mode, results, support), then 'Best for' by use case. Present the "
                  "institute as one honest option with its real strengths and limits.",
    "ALTERNATIVES": "A quick-pick <table> first (name, best for, fees), then one section per option with pros, "
                    "cons and price; the institute is one fair option.",
    "BEST_LIST": "A criteria list for choosing, then a ranked list with why each is there and who it suits; "
                 "include the institute fairly, not always first.",
    "HOW_TO": "State the problem in one line, then numbered steps, then a short checklist.",
    "TREND": "What happened, what it means for the reader, what to do this week. Under 900 words.",
    "CASE_STUDY": "The situation, what was done, the result in numbers from the input only, and what the "
                  "reader can copy. Never invent people or results.",
}

_SCRIPT = re.compile(r"<(script|style|noscript|svg|nav|footer|header)\b.*?</\1>", re.I | re.S)
_TAG = re.compile(r"<[^>]+>")


def page_text(html: Optional[str], limit: int = PAGE_CHARS) -> str:
    """The readable text of a fetched page: scripts, styles and site chrome dropped, tags stripped."""
    if not html:
        return ""
    t = _TAG.sub(" ", _SCRIPT.sub(" ", html))
    t = re.sub(r"&nbsp;|&#160;", " ", t)
    t = re.sub(r"&amp;", "&", t)
    return " ".join(t.split())[:limit]


# ----------------------------------------------------------------------
# AI outputs
# ----------------------------------------------------------------------
class Fact(BaseModel):
    model_config = ConfigDict(extra="ignore")
    fact: str = Field(description="One checkable fact, in your words, as the page states it")
    url: str = Field(description="The page it comes from, exactly as given")


class Research(BaseModel):
    model_config = ConfigDict(extra="ignore")
    facts: List[Fact] = Field(default_factory=list, description="Up to 25 facts useful for the post")
    covered: List[str] = Field(default_factory=list, description="What the top results all cover")
    missing: List[str] = Field(default_factory=list, description="What a reader still needs that they miss")


class Section(BaseModel):
    model_config = ConfigDict(extra="ignore")
    heading: str
    points: List[str] = Field(default_factory=list)


class Outline(BaseModel):
    model_config = ConfigDict(extra="ignore")
    title: str = Field(description="The post's title: the keyword in natural words, a clear promise")
    answer_first: str = Field(description="The answer to the reader's main question in 2 sentences")
    sections: List[Section] = Field(description="H2 sections in order")
    faq: List[str] = Field(default_factory=list, description="3-6 questions the post answers at the end")


class Faq(BaseModel):
    model_config = ConfigDict(extra="ignore")
    q: str
    a: str


class Article(BaseModel):
    model_config = ConfigDict(extra="ignore")
    title: str
    excerpt: str = Field(description="1-2 sentences for the card, under 220 characters")
    seo_title: str = Field(description="Under 60 characters, the keyword near the start")
    seo_description: str = Field(description="Under 160 characters, with a reason to click")
    html: str = Field(description="The body as HTML: <p>, <h2>, <h3>, <ul>, <ol>, <table>, <strong>, <a href>. "
                                  "No <h1>, no FAQ, no sources list, no inline styles")
    faq: List[Faq] = Field(default_factory=list)
    tags: List[str] = Field(default_factory=list, description="Up to 6 short tags")


class Check(BaseModel):
    model_config = ConfigDict(extra="ignore")
    ok: bool = Field(description="True when the post can go to a human reviewer as it is")
    unsupported_claims: List[str] = Field(default_factory=list,
                                          description="Claims about other institutes, prices or results that "
                                                      "no FACT or SELLING POINT supports")
    problems: List[str] = Field(default_factory=list, description="Anything else that must be fixed")


# ----------------------------------------------------------------------
# steps
# ----------------------------------------------------------------------
async def _research(topic: Dict[str, Any], brief: Dict[str, Any], rivals: List[Dict[str, Any]], counter: Counter,
                    ctx: llm.CallContext) -> Dict[str, Any]:
    gl, hl = brief.get("country") or "in", (brief.get("languages") or ["en"])[0]
    keyword = topic["primary_keyword"]
    urls: List[Dict[str, Any]] = []
    try:
        serp = await providers.serper().serp(keyword, gl=gl, hl=hl, counter=counter)
        urls = [{"url": o["url"], "title": o.get("title")} for o in (serp.get("organic") or [])[:TOP_PAGES]
                if o.get("url")]
    except (ProviderUnavailable, ProviderFailed) as exc:
        logger.warning("blog writer: no search results for %r: %s", keyword, exc)
    if topic.get("format") in ("COMPARISON", "ALTERNATIVES"):
        named = [store.norm_keyword(n) for n in (topic.get("plan_json") or {}).get("competitors") or []]
        have = {u["url"] for u in urls}
        for r in rivals:
            if len([u for u in urls if u.get("rival")]) >= RIVAL_PAGES:
                break
            if r.get("domain") and any(n and n in store.norm_keyword(r["name"]) for n in named):
                url = f"https://{r['domain']}"
                if url not in have:
                    urls.append({"url": url, "title": r["name"], "rival": True})
    texts = await asyncio.gather(*(providers.fetch_text(u["url"], max_bytes=1_500_000) for u in urls))
    pages = [{**u, "text": page_text(t)} for u, t in zip(urls, texts) if page_text(t)]
    if not pages:
        return {"pages": [], "facts": [], "covered": [], "missing": []}
    prompt = [f"KEYWORD: {keyword}", f"TOPIC: {topic['title']}", "", "PAGES:"]
    for p in pages:
        prompt += [f"--- {p['url']} ({p.get('title') or ''})", p["text"]]
    out = await llm.ask(
        "You research a blog post. From the pages, take only facts they state (prices, dates, numbers, "
        "features, rules) with the page's url, and say what they all cover and what a reader still needs. "
        "Never add a fact the pages do not state.", "\n".join(prompt), Research, purpose="write.research",
        ctx=ctx, max_tokens=3000)
    known = {p["url"] for p in pages}
    facts = [f.model_dump() for f in out.facts if f.url in known][:25]
    return {"pages": [{"url": p["url"], "title": p.get("title")} for p in pages], "facts": facts,
            "covered": out.covered[:10], "missing": out.missing[:10]}


def _context(topic: Dict[str, Any], brief: Dict[str, Any], research: Dict[str, Any],
             course: Optional[Dict[str, Any]], posts: List[Dict[str, Any]]) -> str:
    f = form_mod.prefill(topic, brief, {})
    lines = [
        f"TOPIC: {topic['title']}", f"BLOG TYPE: {form_mod.TYPE_LABELS.get(topic.get('format'), topic.get('format'))}",
        f"KEYWORD: {topic['primary_keyword']}", f"AUDIENCE: {f.get('audience') or brief.get('audience') or ''}",
        f"COVER (rivals or tools): {', '.join(f.get('competitors') or []) or '-'}",
        f"ANGLE: {f.get('angle') or '-'}", f"LANGUAGE: {topic.get('language') or 'en'}",
        f"INSTITUTE: {brief.get('brand') or ''}; offer: {brief.get('offer') or ''}",
        "SELLING POINTS (the only claims allowed about the institute): "
        + ("; ".join(brief.get("selling_points") or []) or "-"),
    ]
    if course:
        price = f", one student pays about {course['currency'] or ''} {course['value']:,.0f}" if course.get("value") else ""
        lines.append(f"COURSE THIS POST SELLS: {course.get('name')}{price}")
    lines += ["", "WHAT THE TOP RESULTS COVER: " + ("; ".join(research.get("covered") or []) or "-"),
              "WHAT THEY MISS: " + ("; ".join(research.get("missing") or []) or "-"), "", "FACTS (fact | url):"]
    lines += [f"- {x['fact']} | {x.get('url') or 'from: ' + str(x.get('source') or 'the context')}"
              for x in research.get("facts") or []] or ["- (none found)"]
    if research.get("context"):
        lines += ["", "CONTEXT THE INSTITUTE ADDED (build the post on it; cite its facts): " + research["context"]]
    if posts:
        lines += ["", "ITS OWN POSTS (link 2-4 that fit with <a href=\"ADDRESS\">, the address exactly as listed; "
                  "never make one up):"]
        lines += [f"- {p.get('url') or p['slug']} | {p['title']}" for p in posts[:40]]
    return "\n".join(lines)


WRITER_RULES = (
    "Rules: write for a person deciding, in plain {lang} words, short paragraphs, the answer in the first two "
    "lines. Use only the FACTS (link each with <a href=\"url\">) and the SELLING POINTS; never invent prices, "
    "results, rankings, reviews or people. If a fact is missing say what to check instead. Be fair to rivals. "
    "Place the course where it honestly fits, once or twice, not in every section. Never use these phrases: "
    + "; ".join(BANNED) + ". {guide} Aim for about {words} words."
)


async def _outline(ctx_text: str, topic: Dict[str, Any], words: int, ctx: llm.CallContext) -> Outline:
    guide = TYPE_GUIDE.get(topic.get("format"), "")
    return await llm.ask(
        "You plan a blog post that ranks and brings enquiries. "
        + WRITER_RULES.format(lang=topic.get("language") or "en", guide=guide, words=words),
        ctx_text, Outline, purpose="write.outline", ctx=ctx, max_tokens=2000)


async def _draft(ctx_text: str, outline: Outline, topic: Dict[str, Any], words: int, ctx: llm.CallContext,
                 fix: Optional[List[str]] = None) -> Article:
    guide = TYPE_GUIDE.get(topic.get("format"), "")
    user = ctx_text + "\n\nOUTLINE:\n" + json.dumps(outline.model_dump(), ensure_ascii=False)
    if fix:
        user += "\n\nTHE LAST DRAFT FAILED THESE CHECKS; FIX ALL OF THEM:\n" + "\n".join(f"- {x}" for x in fix)
    return await llm.ask(
        "You write the blog post from the outline. "
        + WRITER_RULES.format(lang=topic.get("language") or "en", guide=guide, words=words),
        user, Article, purpose="write.draft", ctx=ctx, max_tokens=min(12000, int(words * 3.2) + 1500))


def with_context(research: Dict[str, Any], added: Dict[str, Any]) -> Dict[str, Any]:
    """The research plus a context's facts (first: the post is built on them) and its linkable sources."""
    facts = [{"fact": f["fact"], "url": f.get("url"), "source": f.get("source")} for f in added.get("facts") or []]
    pages = list(research.get("pages") or [])
    have = {p["url"] for p in pages}
    for f in facts:
        if f.get("url") and f["url"] not in have:
            have.add(f["url"])
            pages.append({"url": f["url"], "title": f.get("source")})
    return {**research, "facts": (facts + list(research.get("facts") or []))[:40], "pages": pages,
            "context": added.get("summary")}


def banned_found(html: str) -> List[str]:
    low = page_text(html, 10 ** 7).lower()
    return [b for b in BANNED if b in low]


async def _check(article: Article, ctx_text: str, ctx: llm.CallContext) -> Dict[str, Any]:
    problems = [f"Remove the phrase '{b}'" for b in banned_found(article.html)]
    try:
        out = await llm.ask(
            "You review a blog post before a human sees it. Flag every claim about another institute, a price, a "
            "result, a ranking or a date that no FACT or SELLING POINT below supports, and anything misleading. "
            "Recompute every cost example yourself against PRICING when it is given: flag an example that uses "
            "a rate below its plan's volume, skips a plan's fixed yearly fee or minimum, or gets the sum wrong. "
            "Flag a sentence that talks about the institute as if it were someone else (it is its own website).",
            ctx_text + "\n\nPOST:\n" + page_text(article.html, 30000), Check, purpose="write.check", ctx=ctx,
            max_tokens=1500)
        problems += [f"Unsupported claim: {c}" for c in out.unsupported_claims] + list(out.problems)
        ok = out.ok and not problems
    except (llm.LLMUnavailable, llm.InvalidOutput):
        ok = not problems
        problems.append("The automatic fact check could not run; check the claims by hand")
    return {"ok": ok, "problems": problems[:12]}


def _esc(s: str) -> str:
    return (s or "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")


def assemble(article: Article, research: Dict[str, Any], *, course: Optional[Dict[str, Any]],
             site: Optional[str], today: str, cta: Optional[Dict[str, Any]] = None,
             brand: Optional[str] = None) -> str:
    """The body plus the parts built here, not by the AI: FAQ, an enquiry section and a dated Sources list
    of the pages whose facts the post links."""
    parts = [article.html.strip()]
    if article.faq:
        parts.append("<h2>Frequently asked questions</h2>"
                     + "".join(f"<h3>{_esc(f.q)}</h3><p>{_esc(f.a)}</p>" for f in article.faq[:8]))
    if course and course.get("name"):
        link = f' <a href="{_esc(site)}">Enquire now</a>' if site else ""
        parts.append(f"<h2>Interested in {_esc(course['name'])}?</h2><p>Talk to us about batches, fees and "
                     f"admission.{link}</p>")
    elif cta and cta.get("url"):
        # a website engine's post: send the reader to the page that sells what the post is about
        name = _esc(cta.get("title") or brand or "it")
        parts.append(f"<h2>Next step</h2><p>See how {_esc(brand or 'we')} handles this: "
                     f'<a href="{_esc(cta["url"])}">{name}</a>.</p>')
    used = [p for p in research.get("pages") or [] if p["url"] in article.html]
    if used:
        parts.append("<h2>Sources</h2><ul>" + "".join(
            f'<li><a href="{_esc(p["url"])}">{_esc(p.get("title") or p["url"])}</a> (checked on {today})</li>'
            for p in used) + "</ul>")
    return "\n".join(parts)


def _trim(s: str, n: int) -> str:
    s = " ".join((s or "").split())
    return s if len(s) <= n else s[: n - 1].rsplit(" ", 1)[0].rstrip(",;:-") + "…"


def _sanitize(html: str) -> str:
    from ..assistant_tools_blog import sanitize_blog_html
    warnings: List[str] = []
    return sanitize_blog_html(html, warnings)


async def write(agent: Dict[str, Any], topic: Dict[str, Any], *, cost: RunCost,
                step: Callable[[str], Awaitable[None]],
                econ: Optional[Dict[str, Dict[str, Any]]] = None,
                options: Optional[WriteOptions] = None, user_id: Optional[str] = None) -> Dict[str, Any]:
    """The post's fields for the editor (or the engine's draft)."""
    options = options or WriteOptions()
    agent_id, institute_id = agent["id"], agent["institute_id"]
    day = datetime.now(timezone.utc).date()
    ctx = llm.CallContext(institute_id=institute_id, agent_id=agent_id, day=day, run=cost)
    counter = Counter(agent_id, day, run=cost)
    brief = agent.get("brief_json") or {}
    rivals = (agent.get("cursor_json") or {}).get("rivals") or []
    f = form_mod.prefill(topic, brief, agent.get("settings_json") or {})
    words = WORDS.get(options.length or f.get("length") or "STANDARD", 1500)
    house = site_learn.learned(agent).get("style") or {}
    if not options.length and house.get("median_words"):
        words = max(800, min(3000, int(house["median_words"])))  # as long as the website's own posts
    if econ is None and agent.get("destination_id"):
        econ = {}  # a website's engine sells that website's product, not the institute's courses
    elif econ is None:
        from . import strategy
        econ = strategy.economics(await asyncio.to_thread(strategy.snapshot, institute_id))
    course = (econ or {}).get((topic.get("plan_json") or {}).get("course_id") or "")

    await step("research")
    research = await _research(topic, brief, rivals, counter, ctx)
    from .context import load as load_context
    added = load_context(agent, options.context_id)
    if added:
        research = with_context(research, added)

    def posts():
        with btdb.session() as db:
            return [p for p in store.institute_posts(db, institute_id, limit=80,
                                                     destination_id=agent.get("destination_id"))
                    if p.get("status") == "PUBLISHED"]
    own_posts = await asyncio.to_thread(posts)
    # Articles already on the institute's websites: linked like its own posts, and their slugs taken.
    on_site = ([p for p in site_learn.learned_posts(agent) if p["slug"] not in {q["slug"] for q in own_posts}]
               or await site_posts.existing_site_posts(institute_id, {p["slug"] for p in own_posts},
                                                       destination_id=agent.get("destination_id")))
    own_posts = own_posts + on_site
    ctx_text = _context(topic, brief, research, course, own_posts)
    target = site_learn.target_for(agent, topic)
    if target:
        ctx_text += (f"\n\nTHE PAGE THIS POST LEADS TO: {target['url']} ({target.get('title') or target['path']}). "
                     "Link to it once where it helps the reader decide; the call to action at the end points there.")
    ctx_text += site_learn.style_brief(agent)
    prices = site_learn.pricing_text(agent)
    if prices:
        ctx_text += ("\n\nPRICING (the website's own pricing page, the only prices to use for its product). Each "
                     "plan has a yearly fee, pages included, a rate and an extra-page rate. A cost example must use "
                     "the plan that applies at that volume: a plan's fee is paid in full even when fewer pages are "
                     "used, a lower rate needs that plan's volume, and extra pages cost the extra-page rate. Show "
                     "the cheapest honest option and the arithmetic.\n" + prices)

    await step("outline")
    outline = await _outline(ctx_text, topic, words, ctx)

    await step("write")
    article = await _draft(ctx_text, outline, topic, words, ctx)

    await step("check")
    check = await _check(article, ctx_text, ctx)
    if not check["ok"]:
        await step("write")
        article = await _draft(ctx_text, outline, topic, words, ctx, fix=check["problems"])
        await step("check")
        check = await _check(article, ctx_text, ctx)

    # every link to the website opens: slugs and bare paths become real addresses, dead ones go
    def blog_address() -> Optional[str]:
        if not agent.get("destination_id"):
            return None
        with btdb.session() as db:
            rows = store.destination_sites(db, institute_id, agent["destination_id"], active_only=False)
        return rows[0]["blog_url"] if rows else None

    async def opens(url: str) -> bool:
        return bool(await providers.fetch_text(url, max_bytes=400_000))
    fixed_html, link_stats = await links_mod.fix(
        article.html, posts=own_posts, pages=site_learn.learned(agent).get("pages") or [],
        blog_url=await asyncio.to_thread(blog_address), own_hosts=brief.get("own_hosts") or [], opens=opens)
    article = article.model_copy(update={"html": fixed_html})
    if link_stats["removed"]:
        check["problems"] = (check["problems"] + [
            f"{link_stats['removed']} link(s) to pages that do not exist were removed; add one if a sentence needs it"])[:12]

    await step("images")
    pics = await images_mod.for_post(
        institute_id, options.images, title=article.title or outline.title, ctx=ctx, user_id=user_id,
        blog_type=form_mod.TYPE_LABELS.get(topic.get("format"), "blog"), brand=brief.get("brand") or "",
        sections=[sec.heading for sec in outline.sections])
    if pics["generated"]:
        cost.add_images(pics["generated"], float(images_mod.credits_per_image()))
    if pics["inline"]:
        article = article.model_copy(update={"html": images_mod.insert_after_sections(
            article.html, [images_mod.figure(p["url"], p["alt"]) for p in pics["inline"]])})

    await step("seo")
    hosts = brief.get("own_hosts") or []
    site = f"https://{hosts[0]}" if hosts else None
    today = datetime.now(timezone.utc).strftime("%d %b %Y")
    html = _sanitize(assemble(article, research, course=course, site=site, today=today,
                              cta=target, brand=brief.get("brand")))
    tags = list(dict.fromkeys([topic["primary_keyword"]] + [t.strip() for t in article.tags if t.strip()]))[:6]
    return {
        "title": _trim(article.title or outline.title or topic["title"], 200),
        "slug": site_posts.taken_slug(store.norm_keyword(topic["primary_keyword"]).replace(" ", "-")[:120], on_site),
        "excerpt": _trim(article.excerpt, 300),
        "content_html": html,
        "seo_title": _trim(article.seo_title or article.title, 60),
        "seo_description": _trim(article.seo_description or article.excerpt, 160),
        "category": f.get("category") or form_mod.TYPE_LABELS.get(topic.get("format")) or None,
        "tags": tags,
        "template": f.get("layout") or "CLASSIC",
        "recommended_course_ids": [course_id] if (course_id := (topic.get("plan_json") or {}).get("course_id")) else [],
        "cover_image_url": (pics["cover"] or {}).get("url"),
        "images_generated": pics["generated"],
        "needs_review": not check["ok"],
        "review_notes": check["problems"],
        "sources": [p for p in research.get("pages") or [] if p["url"] in html],
        "topic_id": topic["id"],
    }


# ----------------------------------------------------------------------
# the job (Use this topic)
# ----------------------------------------------------------------------
_TASKS: set = set()


def _db(fn, *a, **kw):
    with btdb.session() as db:
        return fn(db, *a, **kw)


def _now() -> str:
    return datetime.now(timezone.utc).isoformat()


async def run_job(agent: Dict[str, Any], job_id: str, user_id: Optional[str], topic: Dict[str, Any],
                  options: Optional[WriteOptions] = None) -> None:
    from .finder import charge

    cost = RunCost()

    async def step(name: str) -> None:
        await asyncio.to_thread(_db, store.set_job, agent["id"], "write", job_id, {"step": name})

    try:
        post = await write(agent, topic, cost=cost, step=step, options=options, user_id=user_id)
        credits = await asyncio.to_thread(charge, agent["institute_id"], user_id, job_id, cost, kind="write",
                                          description="Blog topics: write a post")
        await asyncio.to_thread(_db, store.set_job, agent["id"], "write", job_id, {
            "status": "done", "post": post, "finished_at": _now(), "credits": credits})
    except Exception as exc:  # noqa: BLE001
        logger.exception("blog writer: job %s failed for %s", job_id, agent["id"])
        msg = ("The AI could not write the post right now. Please try again."
               if isinstance(exc, (llm.LLMUnavailable, llm.InvalidOutput)) else "Something went wrong while writing.")
        await asyncio.to_thread(_db, store.set_job, agent["id"], "write", job_id, {
            "status": "failed", "error": msg, "finished_at": _now()})


async def start(agent: Dict[str, Any], user_id: Optional[str], topic: Dict[str, Any],
                options: Optional[WriteOptions] = None) -> Dict[str, Any]:
    job = {"id": str(uuid.uuid4()), "status": "running", "step": "research", "started_at": _now(), "by": user_id,
           "topic_id": topic["id"]}
    running = await asyncio.to_thread(_db, store.claim_job, agent["id"], "write", job)
    if running is not None:
        return running
    task = asyncio.get_running_loop().create_task(run_job(agent, job["id"], user_id, topic, options),
                                                  name=f"blog-topics-write-{job['id']}")
    _TASKS.add(task)
    task.add_done_callback(_TASKS.discard)
    return job


def view(job: Dict[str, Any]) -> Dict[str, Any]:
    out = {"id": job.get("id"), "status": job.get("status"), "step": job.get("step"), "steps": list(STEPS),
           "error": job.get("error"), "credits": job.get("credits"), "topic_id": job.get("topic_id")}
    if job.get("status") == "running":
        try:
            started = datetime.fromisoformat(str(job.get("started_at")))
            if (datetime.now(timezone.utc) - started).total_seconds() > store.JOB_STALE_S["write"]:
                out.update(status="failed", error="Writing took too long. Please try again.")
        except ValueError:
            pass
    if job.get("status") == "done":
        out["post"] = job.get("post")
    return out
