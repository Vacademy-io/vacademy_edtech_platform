"""A website's blog engine (several engines in one institute): it writes about that website's product,
never from the institute's courses, leads, calls or city, and its posts go to that website only."""
from __future__ import annotations

import asyncio
import sys
from contextlib import contextmanager
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2]))

from app.services.blog_topics import brief as brief_mod  # noqa: E402
from app.services.blog_topics import engine, finder, llm, site_posts, store, strategy  # noqa: E402

SITE_AGENT = {"id": "a-telleo", "institute_id": "inst-1", "destination_id": "d-telleo", "name": "Telleo",
              "cursor_json": {"engine": {"context_summary": "Telleo is an AI calling agent for Indian businesses."}}}
OWN_AGENT = {"id": "a-own", "institute_id": "inst-1", "destination_id": None, "cursor_json": {}}
SITE = {"id": "d-telleo", "name": "Telleo", "blog_url": "https://telleo.ai/blog", "host": "telleo.ai",
        "path": "/blog", "root": "https://telleo.ai"}


@contextmanager
def _session():
    yield None


def test_a_website_engine_has_no_institute_plan_or_course_economics(monkeypatch):
    def boom(*a, **kw):
        raise AssertionError("the institute's courses and revenue must not be read")
    monkeypatch.setattr(strategy, "snapshot", boom)
    out = asyncio.run(strategy.ensure(SITE_AGENT, {}, [], ctx=None))
    assert out == {"plan": {}, "economics": {}}


def _collect_sources(monkeypatch, agent):
    called = []

    def src(name):
        async def run(*a, **kw):
            called.append(name)
            return [], ""
        return run

    for name in ("autocomplete", "serp", "forums", "news", "competitors", "internal", "planner_ideas",
                 "local_and_rivals"):
        monkeypatch.setattr(finder.collectors, name, src(name))
    monkeypatch.setattr(finder.btdb, "session", _session)
    monkeypatch.setattr(finder.store, "set_cursor", lambda db, a, c: None)
    asyncio.run(finder._collect(agent, {}, {}, counter=None))
    return set(called)


def test_a_website_engine_does_not_read_the_institute_leads_calls_or_city(monkeypatch):
    site = _collect_sources(monkeypatch, SITE_AGENT)
    assert "internal" not in site and "local_and_rivals" not in site
    assert {"autocomplete", "serp", "forums", "news", "competitors", "planner_ideas"} <= site

    own = _collect_sources(monkeypatch, OWN_AGENT)
    assert {"internal", "local_and_rivals"} <= own


def test_a_website_engine_brief_comes_from_the_website(monkeypatch):
    seen = {}

    async def fetch_text(url, **kw):
        seen["fetched"] = url
        return "<html><body><h1>Telleo</h1><p>AI voice agents that call your leads in Hindi.</p></body></html>"

    async def ask(system, prompt, model, **kw):
        seen["system"], seen["prompt"] = system, prompt
        return model.model_validate({"audience": "Indian SMB sales teams", "offer": "AI calling agent",
                                     "country": "in", "languages": ["en", "hi"], "seeds": ["ai calling agent"],
                                     "buyer_queries": ["best ai calling agent india"],
                                     "competitors": ["example.com"]})

    async def on_site(*a, **kw):
        return [{"slug": "hindi-ai-calling-agent", "title": "Hindi ai calling agent"}]

    def no_courses(*a, **kw):
        raise AssertionError("the institute's courses must not be read")

    monkeypatch.setattr(brief_mod.btdb, "session", _session)
    monkeypatch.setattr(store, "destination_sites", lambda db, i, d=None, active_only=True: [SITE])
    monkeypatch.setattr(store, "institute_posts", lambda db, i, limit=60, destination_id=None: [])
    monkeypatch.setattr(store, "institute_courses", no_courses)
    monkeypatch.setattr(store, "set_brief", lambda *a, **kw: None)
    monkeypatch.setattr(brief_mod.llm, "ask", ask)
    monkeypatch.setattr(site_posts, "existing_site_posts", on_site)
    import app.services.blog_topics.providers as providers
    monkeypatch.setattr(providers, "fetch_text", fetch_text)

    agent = dict(SITE_AGENT)
    brief = asyncio.run(brief_mod.ensure_brief(agent, ctx=None, force=True))

    assert seen["fetched"] == "https://telleo.ai/"
    assert seen["system"] == brief_mod.SITE_SYSTEM
    assert "AI voice agents that call your leads in Hindi" in seen["prompt"]
    assert "Telleo is an AI calling agent" in seen["prompt"]
    assert "Hindi ai calling agent" in seen["prompt"]
    assert "Courses" not in seen["prompt"]
    assert brief["own_hosts"][0] == "telleo.ai"


def test_a_website_engine_saves_its_posts_for_that_website():
    body = engine.post_body({"title": "T", "content_html": "<p>x</p>"}, "Team", "d-telleo")
    assert body["destination_id"] == "d-telleo" and body["status"] == "DRAFT"
    assert engine.post_body({"title": "T"}, None)["destination_id"] is None


def test_blog_images_use_the_shared_image_service_that_picks_the_right_openrouter_api(monkeypatch):
    """qwen/qwen-image-2.1-turbo (the course-assist image model) only answers on OpenRouter's images API;
    the blog used to call chat/completions for it (404), so posts had no images. It now goes through
    ImageGenerationService._call_image_generation_llm, which picks the API per model."""
    from app.services.blog_topics import images
    from app.services import image_service, s3_service

    seen = {}

    async def fake_call(self, prompt, width, height, gemini_key=None, model=None):
        seen.update(prompt=prompt, width=width, height=height, model=model)
        return b"\xff\xd8\xff\xe0fakejpeg", {}

    class FakeS3:
        def upload_file_content(self, content, name, s3_key=None, content_type=None):
            seen.update(key=s3_key, type=content_type, size=len(content))
            return "https://cdn.example.com/" + s3_key

    monkeypatch.setattr(image_service.ImageGenerationService, "_call_image_generation_llm", fake_call)
    monkeypatch.setattr(s3_service, "S3Service", FakeS3)
    import app.routers.course_assist as course_assist
    monkeypatch.setattr(course_assist, "_image_model", lambda: "qwen/qwen-image-2.1-turbo")

    url = asyncio.run(images.generate("inst-1", "an AI agent calling a lead", aspect="16:9"))

    assert seen["model"] == "qwen/qwen-image-2.1-turbo"
    assert (seen["width"], seen["height"]) == (1600, 900)
    assert seen["type"] == "image/jpeg" and seen["key"].startswith("blog-images/inst-1/") and seen["key"].endswith(".jpg")
    assert url.startswith("https://cdn.example.com/blog-images/inst-1/")


def test_no_image_back_means_no_image_not_a_crash(monkeypatch):
    from app.services.blog_topics import images
    from app.services import image_service

    async def nothing(self, *a, **kw):
        return None, {}

    monkeypatch.setattr(image_service.ImageGenerationService, "_call_image_generation_llm", nothing)
    assert asyncio.run(images.generate("inst-1", "x")) is None


def test_a_new_website_engine_starts_from_its_website_as_context():
    start = engine.EngineSettings(context_sources=[{"kind": "URL", "value": "https://yourdomain.com/", "title": "Brand"}])
    dumped = start.model_dump()
    assert dumped["context_sources"][0]["kind"] == "URL" and dumped["context_sources"][0]["value"] == "https://yourdomain.com/"
    assert dumped["enabled"] is False  # nothing runs until the person turns it on
