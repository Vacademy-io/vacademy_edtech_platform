"""Images for a written post: a cover and up to two images inside the article.

Options (`ImageOptions`, chosen before writing on "Use this topic", and in the blog engine's settings):
  cover    AI (generated) | LIBRARY (the institute's media library) | NONE
  inline   how many images inside the article, 0-2
  source   for the inline images: LIBRARY_FIRST (its own photos and screenshots, a generated one only
           where nothing fits) | AI | LIBRARY (never generate)

Generation reuses the course form's image generator (model, price and OpenRouter call), so a blog image
costs what a course image costs; every generated image is stored on S3 and saved in the institute's media
library (editor_media_asset, tags blog + ai). Library images are picked by the AI from their captions,
prompts and names; nothing is picked when nothing fits. Images carry alt text; no text is baked in, no
competitor logos.
"""
from __future__ import annotations

import logging
import re
import uuid
from decimal import Decimal
from typing import Any, Dict, List, Literal, Optional

from pydantic import BaseModel, ConfigDict, Field

from . import llm

logger = logging.getLogger(__name__)

MAX_INLINE = 2


class ImageOptions(BaseModel):
    model_config = ConfigDict(extra="ignore")
    cover: Literal["AI", "LIBRARY", "NONE"] = "AI"
    inline: int = Field(1, ge=0, le=MAX_INLINE)
    source: Literal["LIBRARY_FIRST", "AI", "LIBRARY"] = "LIBRARY_FIRST"

    def max_generated(self) -> int:
        """The most images this choice can generate (what the estimate charges for)."""
        n = 1 if self.cover == "AI" else 0
        if self.source != "LIBRARY":
            n += self.inline
        return n


def credits_per_image() -> Decimal:
    """What one generated image costs, exactly as on the course form."""
    try:
        from ...routers.course_assist import _image_cost, _image_model
        return Decimal(str(_image_cost(_image_model())))
    except Exception:  # noqa: BLE001
        return Decimal("5")


# ----------------------------------------------------------------------
# library
# ----------------------------------------------------------------------
def library(institute_id: str, limit: int = 60) -> List[Dict[str, Any]]:
    """The institute's media library images: url, a description (caption, prompt, name) and size."""
    try:
        from ...repositories.editor_media_asset_repository import EditorMediaAssetRepository
        rows = EditorMediaAssetRepository().list_by_institute(institute_id, kind="image", limit=limit)
    except Exception as exc:  # noqa: BLE001
        logger.info("blog images: media library unavailable: %s", exc)
        return []
    out = []
    for r in rows:
        meta = getattr(r, "extra_metadata", None) or {}
        name = (r.url or "").rsplit("/", 1)[-1]
        about = " ".join(x for x in (meta.get("caption"), r.prompt, " ".join(r.tags or []), name) if x)
        if r.url and r.url.startswith("https://"):
            out.append({"url": r.url, "about": about[:200], "width": r.width, "height": r.height})
    return out


class Pick(BaseModel):
    model_config = ConfigDict(extra="ignore")
    slot: str
    image: Optional[int] = Field(None, description="The number of the library image that fits, or null")
    alt: str = Field("", description="Alt text describing the image for this post, under 120 characters")


class Picks(BaseModel):
    model_config = ConfigDict(extra="ignore")
    picks: List[Pick] = Field(default_factory=list)


async def pick_from_library(slots: List[Dict[str, str]], lib: List[Dict[str, Any]], *,
                            ctx: Optional[llm.CallContext]) -> Dict[str, Dict[str, str]]:
    """{slot: {url, alt}} for the slots a library image really fits; each image used once."""
    if not slots or not lib:
        return {}
    prompt = ["SLOTS (slot | what it should show):"] + [f"- {s['slot']} | {s['brief']}" for s in slots]
    prompt += ["", "LIBRARY (number | about | size):"]
    prompt += [f"{i} | {m['about']} | {m.get('width') or '?'}x{m.get('height') or '?'}" for i, m in enumerate(lib, 1)]
    try:
        out = await llm.ask(
            "You choose images for a blog post from an institute's own media library. Pick an image for a slot "
            "only when its description clearly fits; a logo never fits a section; prefer wide images for the "
            "cover. Use each image at most once. Write alt text for every pick.",
            "\n".join(prompt), Picks, purpose="write.images", ctx=ctx, max_tokens=800)
    except (llm.LLMUnavailable, llm.InvalidOutput):
        return {}
    used: set = set()
    chosen: Dict[str, Dict[str, str]] = {}
    for p in out.picks:
        if p.image and 1 <= p.image <= len(lib) and p.image not in used and p.slot in {s["slot"] for s in slots}:
            used.add(p.image)
            chosen[p.slot] = {"url": lib[p.image - 1]["url"], "alt": p.alt.strip()[:120]}
    return chosen


# ----------------------------------------------------------------------
# generation
# ----------------------------------------------------------------------
async def generate(institute_id: str, prompt: str, *, aspect: str = "16:9",
                   user_id: Optional[str] = None) -> Optional[str]:
    """One generated image, stored on S3 and in the media library; its public URL, or None on failure.

    Goes through the shared ImageGenerationService call, which uses whichever of OpenRouter's two image
    APIs serves the model: chat models (Gemini, GPT image) on chat/completions with `modalities`,
    dedicated image models (Qwen, FLUX, Seedream) on /api/v1/images. The course-assist image model is
    qwen/qwen-image-2.1-turbo, a dedicated one: calling it on chat/completions was a 404, so every blog
    post came out with no images."""
    from ...routers.course_assist import _image_model
    from ..image_service import ImageGenerationService

    model = _image_model()
    full = (f"{prompt.strip()}. Editorial blog illustration, high quality, clean composition, cohesive palette, "
            "no text, no letters, no logos, no watermarks.")
    width, height = _ASPECT_PIXELS.get(aspect, _ASPECT_PIXELS["16:9"])
    service = ImageGenerationService()
    try:
        content, _usage = await service._call_image_generation_llm(full, width, height, model=model)
    except Exception as exc:  # noqa: BLE001
        logger.warning("blog images: generation failed with %s: %s", model, exc)
        content = None
    finally:
        try:
            await service._http_client.aclose()
        except Exception:  # noqa: BLE001
            pass
    if not content:
        logger.warning("blog images: %s returned no image", model)
        return None
    mime = _sniff_mime(content)
    ext = {"image/jpeg": "jpg", "image/webp": "webp"}.get(mime, "png")
    try:
        from ..s3_service import S3Service
        url = S3Service().upload_file_content(content, f"blog.{ext}",
                                              s3_key=f"blog-images/{institute_id}/{uuid.uuid4()}.{ext}",
                                              content_type=mime)
    except Exception as exc:  # noqa: BLE001
        logger.warning("blog images: upload failed: %s", exc)
        return None
    try:
        from ...repositories.editor_media_asset_repository import EditorMediaAssetRepository
        EditorMediaAssetRepository().create(institute_id=institute_id, url=url, kind="image", source="ai",
                                            prompt=prompt[:500], created_by_user_id=user_id, tags=["blog", "ai"],
                                            metadata={"model": model, "caption": prompt[:200]})
    except Exception as exc:  # noqa: BLE001 - the image is still used in the post
        logger.info("blog images: not saved to the media library: %s", exc)
    return url


_ASPECT_PIXELS = {"16:9": (1600, 900), "4:3": (1200, 900), "1:1": (1024, 1024), "3:4": (900, 1200)}


def _sniff_mime(content: bytes) -> str:
    """The image type from its first bytes (the images API returns bare bytes, no data: header)."""
    if content[:3] == b"\xff\xd8\xff":
        return "image/jpeg"
    if content[:4] == b"RIFF" and content[8:12] == b"WEBP":
        return "image/webp"
    return "image/png"


def figure(url: str, alt: str) -> str:
    def esc(s: str) -> str:
        return (s or "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace('"', "&quot;")
    return f'<figure><img src="{esc(url)}" alt="{esc(alt)}" loading="lazy"></figure>'


def insert_after_sections(html: str, figures: List[str]) -> str:
    """Puts each figure after the 1st, 3rd, ... <h2> section's first paragraph, so images spread through
    the article; leftovers go before the FAQ."""
    if not figures:
        return html
    heads = [m.start() for m in re.finditer(r"<h2[\s>]", html, re.I)]
    spots = []
    for k, start in enumerate(heads):
        if k % 2 == 0:
            end = re.search(r"</p>", html[start:], re.I)
            if end:
                spots.append(start + end.end())
    out, last = [], 0
    for spot, fig in zip(spots, figures):
        out += [html[last:spot], fig]
        last = spot
    out.append(html[last:])
    rest = figures[len(spots):]
    return "".join(out) + "".join(rest)


async def for_post(institute_id: str, opts: ImageOptions, *, title: str, blog_type: str, sections: List[str],
                   brand: str, ctx: Optional[llm.CallContext], user_id: Optional[str] = None) -> Dict[str, Any]:
    """{"cover": {url, alt} | None, "inline": [{url, alt, after}], "generated": n}."""
    slots: List[Dict[str, str]] = []
    if opts.cover != "NONE":
        slots.append({"slot": "cover", "brief": f"cover for a {blog_type} post titled '{title}'", "alt": title})
    # the images go after the 1st, 3rd, ... section (insert_after_sections), so they show those sections
    for i, heading in enumerate(sections[::2][: opts.inline]):
        slots.append({"slot": f"inline{i + 1}", "brief": f"section '{heading}' of the post '{title}'",
                      "alt": heading})
    lib_slots = [s for s in slots if (s["slot"] == "cover" and opts.cover == "LIBRARY")
                 or (s["slot"] != "cover" and opts.source in ("LIBRARY_FIRST", "LIBRARY"))]
    lib = library(institute_id) if lib_slots else []
    picked = await pick_from_library(lib_slots, lib, ctx=ctx)
    generated = 0
    out: Dict[str, Any] = {"cover": None, "inline": [], "generated": 0}
    for s in slots:
        got = picked.get(s["slot"])
        may_generate = (s["slot"] == "cover" and opts.cover == "AI") or (
            s["slot"] != "cover" and opts.source in ("AI", "LIBRARY_FIRST"))
        if not got and may_generate:
            url = await generate(institute_id, f"{s['brief']} for {brand or 'an education institute'}",
                                 aspect="16:9", user_id=user_id)
            if url:
                generated += 1
                got = {"url": url, "alt": s["alt"][:120]}
        if got:
            if s["slot"] == "cover":
                out["cover"] = got
            else:
                out["inline"].append(got)
    out["generated"] = generated
    return out
