"""Every link a post makes to its own website must open.

The writer is asked to link 2-4 of the website's posts and the page the post leads to, but the AI writes
those links in many shapes: the slug alone ("ai-copy-checking-cost"), a root path without the blog's
folder ("/how-accurate-is-ai-copy-checking"), or a slug it half-remembers. On a website whose posts live
at /blog/<slug>/ the first two open "page not found", and so does the third. fix() rewrites each link to
the website's own address before the post is saved:

  a known post (by slug, or a near-identical one)   -> that post's real address
  a known selling page (/pricing, /compare/x)        -> that page's address
  any other link to the website                      -> kept only if the page opens, else the words stay
                                                        and the link goes
  links to other websites                            -> as written (the facts' sources)
"""
from __future__ import annotations

import asyncio
import difflib
import re
from typing import Any, Awaitable, Callable, Dict, Iterable, List, Optional, Tuple
from urllib.parse import urljoin, urlparse

_A = re.compile(r'<a\b([^>]*?)\bhref="([^"]*)"([^>]*)>(.*?)</a>', re.I | re.S)
NEAR = 0.85  # a slug this close to a real post's slug is that post (a word dropped or added)
MAX_CHECKS = 12


def _host(u: str) -> str:
    return (urlparse(u).hostname or "").lower().removeprefix("www.")


def _clean(path: str) -> str:
    return "/" + path.split("?")[0].split("#")[0].strip("/")


async def fix(html: str, *, posts: Iterable[Dict[str, Any]], pages: Iterable[Dict[str, Any]],
              blog_url: Optional[str], own_hosts: Iterable[str],
              opens: Callable[[str], Awaitable[bool]]) -> Tuple[str, Dict[str, int]]:
    """(html with every own-site link opening, {"fixed", "removed"}). blog_url is where the website's
    posts live (https://site/blog); without it (a Vacademy site) slug links are kept as slugs."""
    posts = [p for p in posts if p.get("slug")]
    trailing = any(str(p.get("url") or "").endswith("/") for p in posts) or (blog_url or "").endswith("/")
    base = (blog_url or "").rstrip("/")
    root = f"{urlparse(base).scheme}://{urlparse(base).netloc}" if base else None
    hosts = {h.lower().removeprefix("www.") for h in own_hosts if h} | ({_host(base)} if base else set())
    by_slug = {p["slug"]: p for p in posts}
    by_path = {_clean(urlparse(p["url"]).path): p["url"] for p in pages if p.get("url")}

    def post_url(slug: str) -> str:
        p = by_slug[slug]
        if p.get("url"):
            return p["url"]
        return f"{base}/{slug}{'/' if trailing else ''}" if base else slug

    plan: List[Tuple[re.Match, Optional[str], bool]] = []  # (link, new href or None = drop, needs a check)
    for m in _A.finditer(html):
        href = m.group(2).strip()
        u = urlparse(href)
        if href.startswith(("#", "mailto:", "tel:")) or (u.scheme and u.scheme not in ("http", "https")):
            continue
        if u.scheme and _host(href) not in hosts:
            continue  # another website: a fact's source
        path = _clean(u.path if u.scheme else href)
        slug = path.rsplit("/", 1)[-1]
        if slug in by_slug:
            plan.append((m, post_url(slug), False))
        elif path in by_path:
            plan.append((m, by_path[path], False))
        elif slug and (near := difflib.get_close_matches(slug, list(by_slug), n=1, cutoff=NEAR)):
            plan.append((m, post_url(near[0]), False))
        elif root:
            # not a page the engine knows: keep it only if it opens on the website
            guess = href if u.scheme else (urljoin(root + "/", path.lstrip("/")) if href.startswith("/")
                                           else f"{base}/{slug}{'/' if trailing else ''}")
            plan.append((m, guess, True))
        elif not u.scheme and "/" not in href.strip("/"):
            plan.append((m, None, False))  # a slug no post has, on a Vacademy site
    checks = list(dict.fromkeys(new for _, new, check in plan if check and new))[:MAX_CHECKS]
    ok = dict(zip(checks, await asyncio.gather(*(opens(u) for u in checks)))) if checks else {}

    out, last, stats = [], 0, {"fixed": 0, "removed": 0}
    for m, new, check in plan:
        if check and not ok.get(new or ""):
            new = None
        out.append(html[last:m.start()])
        if new is None:
            out.append(m.group(4))  # the words stay, the dead link goes
            stats["removed"] += 1
        else:
            if new != m.group(2).strip():
                stats["fixed"] += 1
            out.append(f'<a{m.group(1)}href="{new}"{m.group(3)}>{m.group(4)}</a>')
        last = m.end()
    out.append(html[last:])
    return "".join(out), stats
