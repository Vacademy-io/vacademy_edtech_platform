"""
Related training videos and webinar recordings in the Vacademy Assistant.

Pinned here:

  * the catalogue entries: step numbers dropped, the video's own title left out
    of its section, only http(s) videos, only webinars with a recording;
  * the strict match: nothing under MIN_SCORE, then only matches close to the
    best, at most three, a video filed twice suggested once;
  * the lookup needs the caller's JWT, reads the catalogue once per TTL, embeds
    each entry once, and answers [] on any failure;
  * the help search returns the matches (never their links) in the dashboard and
    none over MCP; with no article it says so and still offers the video;
  * the answer's cards carry the links from the catalogue, in the live message and
    in the chat history.

Community-service and the embedder are faked; nothing leaves the process.
"""
import json
import sys
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import pytest  # noqa: E402

from app.schemas.auth import PinnedPrincipal  # noqa: E402
from app.schemas.assistant import AssistantChatMessage  # noqa: E402
from app.services import assistant_related_videos as rv  # noqa: E402
from app.services import assistant_tool_registry as registry  # noqa: E402
from app.services import embedding_service, rag_service  # noqa: E402

GRADING = {
    "id": "tv-grade", "title": "12. How to Check Subjective Answers Manually",
    "description": "Open the submissions and give marks question by question.",
    "fileUrl": "https://cdn.example.org/check.mp4",
    "modulePath": ["LMS", "Assessments", "12. How to Check Subjective Answers Manually"],
    "keywords": ["grade answers", "copy check"], "active": True,
}
GRADING_TWICE = dict(GRADING, id="tv-grade-2", modulePath=["LMS", "Reports", GRADING["title"]])
COURSE = {
    "id": "tv-course", "title": "1. How to Create a Course from Scratch", "description": "",
    "fileUrl": "https://cdn.example.org/course.mp4", "modulePath": ["LMS", "Courses", "1. How to Create a Course from Scratch"],
    "keywords": [], "active": True,
}
WEBINAR = {"id": "wb-mcp", "title": "Connect MCP with Vacademy", "description": None,
           "recordingUrl": "https://cdn.example.org/mcp.mp4", "active": True}
UPCOMING = {"id": "wb-next", "title": "Next Friday Webinar", "recordingUrl": None, "active": True}


def principal():
    return PinnedPrincipal(user_id="user-1", institute_id="inst-1", roles=["ADMIN"], permissions=[],
                           is_root_user=False)


def vector_for(text):
    """Grading texts point one way, course texts another, the MCP webinar a third."""
    t = text.lower()
    if "subjective" in t or "grade" in t:
        return [1.0, 0.05, 0.0]
    if "course" in t:
        return [0.0, 1.0, 0.0]
    if "mcp" in t or "claude" in t:
        return [0.0, 0.0, 1.0]
    return [0.3, 0.3, 0.3]


class FakeEmbedder:
    def __init__(self, *_args, **_kwargs):
        pass

    async def embed_query(self, text, institute_id="default", model=None):
        FakeEmbedder.queries.append((text, institute_id))
        return vector_for(text)

    async def embed_batch(self, texts, institute_id="default", model=None):
        FakeEmbedder.batches.append(list(texts))
        return [vector_for(t) for t in texts]


@pytest.fixture(autouse=True)
def fresh(monkeypatch):
    rv._reset_for_tests()
    FakeEmbedder.queries, FakeEmbedder.batches = [], []
    yield
    rv._reset_for_tests()


@pytest.fixture
def community(monkeypatch):
    """Fake community-service: answers the two list endpoints and counts the calls."""
    state = {"training": [GRADING, GRADING_TWICE, COURSE], "webinars": [WEBINAR, UPCOMING], "calls": [],
             "fail": False}

    async def fake_service_json(ctx, method, base_url, path, **_kw):
        state["calls"].append((method, path, ctx.bearer_token))
        if state["fail"]:
            return {"error": "fetch_failed", "status": 503}
        return state["training"] if path == rv.TRAINING_PATH else state["webinars"]

    monkeypatch.setattr(registry, "_service_json", fake_service_json)
    return state


def ctx(token="jwt", via_mcp=False):
    return registry.ToolContext(db=None, principal=principal(), keys=("assistant-key", None, "model"),
                                bearer_token=token, via_mcp=via_mcp)


# ── catalogue entries ────────────────────────────────────────────────────
def test_training_entry_reads_like_the_training_popup():
    entry = rv.training_entry(GRADING)
    assert entry["title"] == "How to Check Subjective Answers Manually"
    assert entry["section"] == "LMS › Assessments"
    assert entry["url"] == GRADING["fileUrl"] and entry["kind"] == "training"
    assert entry["text"].splitlines() == [
        "How to Check Subjective Answers Manually",
        "Section: LMS › Assessments",
        GRADING["description"],
        "Also known as: grade answers, copy check",
    ]


@pytest.mark.parametrize("change", [
    {"active": False}, {"fileUrl": None}, {"fileUrl": "javascript:alert(1)"}, {"title": "  "}, {"id": None},
])
def test_training_entry_skips_what_cannot_be_played(change):
    assert rv.training_entry(dict(GRADING, **change)) is None


def test_only_webinars_with_a_recording_are_entries():
    entry = rv.webinar_entry(WEBINAR)
    assert entry["kind"] == "webinar" and entry["url"] == WEBINAR["recordingUrl"] and entry["section"] == ""
    assert rv.webinar_entry(UPCOMING) is None
    assert rv.webinar_entry(dict(WEBINAR, active=False)) is None


# ── the strict match ─────────────────────────────────────────────────────
def _e(title):
    return {"title": title}


def test_nothing_under_the_minimum_score():
    assert rv.pick_matches([(rv.MIN_SCORE - 0.001, _e("a")), (0.2, _e("b"))]) == []


def test_only_matches_close_to_the_best_are_kept_at_most_three():
    best = 0.78
    scored = [(best, _e("a")), (best - 0.01, _e("b")), (best - 0.02, _e("c")), (best - 0.025, _e("d")),
              (best - rv.CLOSE_TO_BEST - 0.001, _e("e"))]
    assert [e["title"] for _, e in rv.pick_matches(scored)] == ["a", "b", "c"]


def test_a_close_match_under_the_minimum_is_dropped():
    scored = [(rv.MIN_SCORE + 0.01, _e("a")), (rv.MIN_SCORE - 0.005, _e("b"))]
    assert [e["title"] for _, e in rv.pick_matches(scored)] == ["a"]


def test_a_video_filed_twice_is_suggested_once():
    scored = [(0.8, _e("Same")), (0.8, _e("same")), (0.79, _e("Other"))]
    assert [e["title"] for _, e in rv.pick_matches(scored)] == ["Same", "Other"]


# ── the lookup ───────────────────────────────────────────────────────────
@pytest.mark.asyncio
async def test_finds_the_grading_video_and_embeds_each_entry_once(community):
    found = await rv.find_related_videos("how do I grade subjective answers", ctx(), FakeEmbedder(), "__help__")
    assert [(v["id"], v["kind"]) for v in found] == [("tv-grade", "training")]
    assert set(found[0]) == {"id", "kind", "title", "section", "score"}
    assert FakeEmbedder.queries == [("how do I grade subjective answers", "__help__")]
    assert len(FakeEmbedder.batches) == 1 and len(FakeEmbedder.batches[0]) == 4  # 3 videos + 1 recording

    again = await rv.find_related_videos("connect claude over mcp", ctx(), FakeEmbedder(), "__help__")
    assert [(v["id"], v["kind"]) for v in again] == [("wb-mcp", "webinar")]
    assert len(community["calls"]) == 2  # both lists read once, then served from the cache
    assert len(FakeEmbedder.batches) == 1  # entries are not embedded again


@pytest.mark.asyncio
async def test_no_token_no_lookup(community):
    assert await rv.find_related_videos("grade answers", ctx(token=None), FakeEmbedder(), "__help__") == []
    assert community["calls"] == [] and FakeEmbedder.queries == []


@pytest.mark.asyncio
async def test_an_unrelated_question_gets_no_video(community):
    assert await rv.find_related_videos("what is the weather", ctx(), FakeEmbedder(), "__help__") == []


@pytest.mark.asyncio
async def test_community_down_means_no_videos_and_a_retry_later(community):
    community["fail"] = True
    assert await rv.find_related_videos("grade answers", ctx(), FakeEmbedder(), "__help__") == []
    assert await rv.find_related_videos("grade answers", ctx(), FakeEmbedder(), "__help__") == []
    assert len(community["calls"]) == 2  # not retried on every question


@pytest.mark.asyncio
async def test_an_embedder_failure_means_no_videos(community):
    class Broken(FakeEmbedder):
        async def embed_query(self, *a, **k):
            raise RuntimeError("provider down")

    assert await rv.find_related_videos("grade answers", ctx(), Broken(), "__help__") == []


# ── the help search ──────────────────────────────────────────────────────
ARTICLE = {"content_text": "1. Open Assessments. 2. Open Evaluation.", "source_id": "evaluate",
           "metadata": {"task": "Evaluate answers", "route_path": "/evaluation", "role": "any"},
           "similarity_score": 0.8}


@pytest.fixture
def help_search(monkeypatch):
    state = {"rows": [ARTICLE]}

    class FakeRag:
        def __init__(self, db, embedding_service):
            pass

        async def search(self, *, institute_id, **_kw):
            return [dict(r) for r in state["rows"]] if institute_id == registry.HELP_KNOWLEDGE_INSTITUTE_ID else []

    monkeypatch.setattr(rag_service, "RAGService", FakeRag)
    monkeypatch.setattr(embedding_service, "EmbeddingService", FakeEmbedder)
    return state


@pytest.mark.asyncio
async def test_help_search_adds_the_videos_without_their_links(community, help_search):
    out = json.loads(await registry.execute_tool(
        "search_help_knowledge", {"query": "how do I grade subjective answers"}, ctx(), None, in_product=True))
    assert out["results"][0]["task"] == "Evaluate answers"
    assert out["videos"] == [{"id": "tv-grade", "kind": "training",
                              "title": "How to Check Subjective Answers Manually", "section": "LMS › Assessments"}]
    assert "Never paste links" in out["videos_note"]
    assert "cdn.example.org" not in json.dumps(out)
    # The question was embedded under the help corpus id, the one the search's cache holds.
    assert {iid for _, iid in FakeEmbedder.queries} == {registry.HELP_KNOWLEDGE_INSTITUTE_ID}


@pytest.mark.asyncio
async def test_no_article_but_a_video(community, help_search):
    help_search["rows"] = []
    out = json.loads(await registry.execute_tool(
        "search_help_knowledge", {"query": "connect claude over mcp"}, ctx(), None, in_product=True))
    assert out["results"] == [] and out["videos"][0]["id"] == "wb-mcp"
    assert "avoid inventing steps" in out["note"] and "video" in out["note"]


@pytest.mark.asyncio
async def test_help_search_without_a_match_keeps_its_old_answer(community, help_search):
    out = json.loads(await registry.execute_tool(
        "search_help_knowledge", {"query": "what is the weather"}, ctx(), None, in_product=True))
    assert set(out) == {"results"}


@pytest.mark.asyncio
async def test_mcp_callers_get_no_videos(community, help_search):
    raw = await registry._execute_search_help_knowledge({"query": "grade subjective answers"}, ctx(via_mcp=True))
    assert "videos" not in json.loads(raw) and community["calls"] == []


# ── the answer's cards ───────────────────────────────────────────────────
@pytest.mark.asyncio
async def test_cards_carry_the_catalogue_links_once_each(community):
    await rv.find_related_videos("grade answers", ctx(), FakeEmbedder(), "__help__")
    result = json.dumps({"results": [], "videos": [{"id": "tv-grade", "kind": "training"},
                                                   {"id": "wb-mcp", "kind": "webinar"}]})
    refs = rv.refs_in_tool_result(result) + [{"id": "tv-grade", "kind": "training"},
                                             {"id": "made-up", "kind": "training"}, "junk"]
    cards = rv.cards_for(refs)
    assert [(c["id"], c["url"]) for c in cards] == [
        ("tv-grade", GRADING["fileUrl"]), ("wb-mcp", WEBINAR["recordingUrl"])]
    assert all(rv.is_card(c) for c in cards)
    assert [AssistantChatMessage(id="1", role="assistant", content="x", videos=cards).videos[0].kind] == ["training"]


def test_refs_in_other_results_are_empty():
    assert rv.refs_in_tool_result("not json") == []
    assert rv.refs_in_tool_result(json.dumps({"results": []})) == []
    assert rv.refs_in_tool_result(None) == []


def test_live_message_event_carries_the_cards():
    from datetime import datetime

    from app.services.assistant_service import _msg_event

    card = {"id": "tv-grade", "kind": "training", "title": "T", "section": "S", "url": "https://x/y.mp4"}
    msg = SimpleNamespace(id=7, message_type="assistant", content="Steps…", meta_data={"videos": [card]},
                          created_at=datetime(2026, 11, 30))
    assert _msg_event(msg)["videos"] == [card]
    msg.message_type = "tool_result"
    assert "videos" not in _msg_event(msg)
