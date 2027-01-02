"""2026-12-25: the report's analysis gets a second backend that is really a second one.

Sarvam's one balance pays for speech-to-text, the talking model and the post-call
analysis. It ran out on 17, 18 and 23 Dec. The calls went on (the talking model fell
back to Vertex), but 738 reports were stored as "Automatic analysis unavailable":
the analysis's own fallback, "vertex", resolved to Sarvam a second time.
"""
import asyncio
import dataclasses
import threading
from concurrent.futures import ThreadPoolExecutor
from types import SimpleNamespace

import httpx
import pytest

from app import report as rpt


def _s(**over):
    base = dict(llm_provider="sarvam", llm_fallback_provider="vertex", vertex_project_id="proj",
                vertex_credentials_json='{"type": "service_account"}', vertex_credentials_path="",
                vertex_location="asia-south1", vertex_model="gemini-2.5-flash",
                report_vertex_fallback=True, report_vertex_thinking_budget=0)
    return dataclasses.replace(rpt.get_settings(), **{**base, **over})


def _http_error(code):
    req = httpx.Request("POST", "http://x/chat/completions")
    return httpx.HTTPStatusError("boom", request=req, response=httpx.Response(code, request=req))


def _outcome():
    return SimpleNamespace(corr="c", context={"agent": {"dispositions": ["Interested", "Not_Interested"]}},
                           transcript=[{"role": "assistant", "text": "Do you want admission?"},
                                       {"role": "user", "text": "tell me the fees first"}])


# ── which backends are asked ─────────────────────────────────────────────────

def test_a_sarvam_and_vertex_pair_analyses_on_sarvam_then_on_vertex():
    for s in (_s(), _s(llm_provider="vertex", llm_fallback_provider="sarvam")):
        first, second = rpt._analysis_targets(s)
        assert first == (s.sarvam_llm_base_url, s.sarvam_api_key, s.sarvam_llm_model)
        assert second == (rpt._VERTEX, "", "google/gemini-2.5-flash")
    assert rpt._analysis_targets(_s(vertex_model="publishers/x/models/y"))[1][2] == "publishers/x/models/y"


@pytest.mark.parametrize("over", [
    dict(vertex_project_id=""),                         # Vertex is not set up
    dict(vertex_credentials_json="", vertex_credentials_path=""),
    dict(report_vertex_fallback=False),                 # the kill switch
    dict(llm_fallback_provider=""),                     # the conversation does not use Vertex
    dict(llm_fallback_provider="bedrock"),
])
def test_without_vertex_the_list_is_what_it_was(over):
    s = _s(**over)
    assert rpt._analysis_targets(s) == [(s.sarvam_llm_base_url, s.sarvam_api_key, s.sarvam_llm_model)]


def test_a_keyed_different_fallback_is_still_the_only_second_backend():
    s = _s(llm_fallback_provider="google", gemini_api_key="k")
    assert [t[0] for t in rpt._analysis_targets(s)] == [s.sarvam_llm_base_url, s.google_llm_base_url]
    # Vertex set up on the PRIMARY side too: still two backends, never a third.
    s = _s(llm_provider="vertex", llm_fallback_provider="google", gemini_api_key="k")
    assert [t[0] for t in rpt._analysis_targets(s)] == [s.sarvam_llm_base_url, s.google_llm_base_url]


# ── how Vertex is asked ──────────────────────────────────────────────────────

def test_the_vertex_target_gets_its_regional_url_and_a_live_token(monkeypatch):
    monkeypatch.setattr(rpt, "_vertex_token", lambda s: "tok-1")
    s = _s()
    url, key, model = asyncio.run(rpt._resolved(s, rpt._analysis_targets(s)[1]))
    assert url == ("https://asia-south1-aiplatform.googleapis.com/v1/projects/proj"
                   "/locations/asia-south1/endpoints/openapi")
    assert (key, model) == ("tok-1", "google/gemini-2.5-flash")
    url, _, _ = asyncio.run(rpt._resolved(_s(vertex_location="global"), (rpt._VERTEX, "", "m")))
    assert url.startswith("https://aiplatform.googleapis.com/v1/projects/proj/locations/global/")
    other = ("https://api.example/v1", "k", "m")
    assert asyncio.run(rpt._resolved(s, other)) == other


def test_geminis_thinking_is_set_and_never_eats_the_answers_room():
    s = _s()
    vertex = rpt._vertex_base_url(s)
    off = rpt._analysis_payload(s, vertex, "google/gemini-2.5-flash", "p")
    assert off["extra_body"] == {"google": {"thinking_config": {"thinking_budget": 0}}}
    assert off["max_tokens"] == 1400 and "reasoning_effort" not in off
    on = rpt._analysis_payload(_s(report_vertex_thinking_budget=512), vertex, "m", "p")
    assert on["extra_body"]["google"]["thinking_config"]["thinking_budget"] == 512
    assert on["max_tokens"] == 1400 + 512
    sarvam = rpt._analysis_payload(s, s.sarvam_llm_base_url, s.sarvam_llm_model, "p")
    assert sarvam["reasoning_effort"] is None and "extra_body" not in sarvam and sarvam["max_tokens"] == 1400
    plain = rpt._analysis_payload(s, "https://openrouter.ai/api/v1", "m", "p")
    assert "reasoning_effort" not in plain and "extra_body" not in plain


def test_the_token_is_minted_once_and_renewed_only_when_it_has_run_out(monkeypatch):
    from google.oauth2 import service_account

    class Creds:
        def __init__(self):
            self.valid, self.token, self.refreshes = False, None, 0

        def refresh(self, request):
            self.refreshes += 1
            assert request.keywords == {"timeout": rpt._VERTEX_TOKEN_TIMEOUT} and rpt._VERTEX_TOKEN_TIMEOUT < 10
            self.valid, self.token = True, f"tok-{self.refreshes}"

    built = []

    def from_info(info, scopes):
        assert scopes == [rpt._VERTEX_SCOPE] and info == {"type": "service_account"}
        built.append(Creds())
        return built[-1]

    monkeypatch.setattr(service_account.Credentials, "from_service_account_info", staticmethod(from_info))
    monkeypatch.setattr(rpt, "_vertex_creds", None)
    s = _s()
    assert rpt._vertex_token(s) == "tok-1" and rpt._vertex_token(s) == "tok-1"
    assert len(built) == 1 and built[0].refreshes == 1
    built[0].valid = False                      # an hour later
    assert rpt._vertex_token(s) == "tok-2" and len(built) == 1


def test_a_hanging_token_does_not_use_up_the_shared_threads(monkeypatch):
    """Five reports wait for a token that hangs; the pool live calls read speech from is free."""
    go = threading.Event()
    monkeypatch.setattr(rpt, "_vertex_token", lambda s: go.wait(5) and "tok")

    async def run():
        loop = asyncio.get_running_loop()
        shared = ThreadPoolExecutor(max_workers=2)
        loop.set_default_executor(shared)
        waiting = [asyncio.create_task(rpt._resolved(_s(), (rpt._VERTEX, "", "m"))) for _ in range(5)]
        await asyncio.sleep(0.05)
        try:
            await asyncio.wait_for(asyncio.to_thread(lambda: None), timeout=1.0)
        finally:
            go.set()
        return await asyncio.gather(*waiting)
    assert [t[1] for t in asyncio.run(run())] == ["tok"] * 5


# ── a refused analysis is answered by Vertex ─────────────────────────────────

def test_out_of_credit_on_sarvam_is_answered_by_vertex(monkeypatch):
    s = _s()
    monkeypatch.setattr(rpt, "get_settings", lambda: s)
    monkeypatch.setattr(rpt, "_vertex_token", lambda s_: "tok")
    asked = []

    async def fake(s_, base_url, api_key, model, prompt, corr):
        asked.append((base_url, api_key, model))
        if len(asked) == 1:
            raise _http_error(402)
        return {"disposition": "Interested", "summary": "Asked the fees."}

    monkeypatch.setattr(rpt, "_analysis_request", fake)
    out = asyncio.run(rpt._analyze(_outcome()))
    assert out["disposition"] == "Interested"
    assert out["analysisError"] == f"{s.sarvam_llm_model}: HTTP 402"
    assert asked[1] == (rpt._vertex_base_url(s), "tok", "google/gemini-2.5-flash")


def test_a_token_that_cannot_be_had_is_one_more_failed_backend_never_a_crash(monkeypatch):
    s = _s()
    monkeypatch.setattr(rpt, "get_settings", lambda: s)

    def no_token(s_):
        raise RuntimeError("invalid_grant")

    monkeypatch.setattr(rpt, "_vertex_token", no_token)
    asked = []

    async def fake(s_, base_url, api_key, model, prompt, corr):
        asked.append(base_url)
        raise _http_error(402)

    monkeypatch.setattr(rpt, "_analysis_request", fake)
    out = asyncio.run(rpt._analyze(_outcome()))
    assert asked == [s.sarvam_llm_base_url]
    assert out["disposition"] == "Incomplete"
    assert out["summary"] == "Automatic analysis unavailable; see transcript."
    assert "HTTP 402" in out["analysisError"] and "invalid_grant" in out["analysisError"]


def test_the_label_question_after_a_vertex_answer_goes_to_vertex_too(monkeypatch):
    s = _s()
    monkeypatch.setattr(rpt, "get_settings", lambda: s)
    monkeypatch.setattr(rpt, "_vertex_token", lambda s_: "tok")
    script = "OUTCOME\n- Interested_Course_Named: chose a course.\n- Interested_No_Course: wants it, course open.\n"
    agent = {"systemPrompt": script,
             "dispositions": ["Interested_Course_Named", "Interested_No_Course", "Incomplete"]}
    asked = []

    async def fake(s_, base_url, api_key, model, prompt, corr):
        asked.append(base_url)
        if len(asked) == 1:
            raise _http_error(402)
        return {"disposition": "Interested_Course_Named" if len(asked) == 2 else "Interested_No_Course"}

    monkeypatch.setattr(rpt, "_analysis_request", fake)
    o = _outcome()
    o.context = {"agent": agent}
    out = asyncio.run(rpt._analyze(o))
    assert out["disposition"] == "Interested_No_Course"
    assert asked == [s.sarvam_llm_base_url, rpt._vertex_base_url(s), rpt._vertex_base_url(s)]
