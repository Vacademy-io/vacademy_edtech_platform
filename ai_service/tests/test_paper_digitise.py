"""A question paper attached to an offline test becomes the test's real questions.

The AI checker grades per question against each question's marks, so the
digitiser has to keep every printed question, carry its marks, never invent
a mark it did not see without saying so, and tell the teacher what to verify.
"""
from __future__ import annotations

import asyncio
import json

import fitz  # PyMuPDF
import httpx
import pytest

from app.services import paper_digitise as pd
from app.services import paper_numbering


# ---------------------------------------------------------------------------
# helpers
# ---------------------------------------------------------------------------

def _q(number, text, qtype="LONG_ANSWER", marks=None, section=None, **extra):
    q = {
        "question_number": number,
        "section": section,
        "marks": marks,
        "marks_source": "printed" if marks is not None else "none",
        "question": {"type": "HTML", "content": text},
        "question_type": qtype,
        "tags": ["t"],
        "level": "medium",
    }
    q.update(extra)
    return q


def _pdf_bytes(pages=2, encrypt=False) -> bytes:
    doc = fitz.open()
    for i in range(pages):
        page = doc.new_page()
        page.insert_text((72, 72), f"Q{i + 1}. Explain. [5]")
    kwargs = {}
    if encrypt:
        kwargs = {"encryption": fitz.PDF_ENCRYPT_AES_256, "user_pw": "secret", "owner_pw": "secret"}
    return doc.tobytes(**kwargs)


# ---------------------------------------------------------------------------
# marks
# ---------------------------------------------------------------------------

def test_marks_printed_on_the_question_win_and_sections_fill_the_rest():
    qs = [
        _q("1", "a", marks=3, section="A"),
        _q("2", "b", section="A"),                  # from the section
        _q("3", "c", qtype="MCQS", section="B"),    # from the section
    ]
    sections = [{"name": "A", "marks_each": 2}, {"name": "b", "marks_each": 1}]
    warnings = pd.reconcile_marks(qs, sections, stated_total=6, expected_total=None)
    assert [q["marks"] for q in qs] == [3, 2, 1]
    assert qs[1]["marks_source"] == "section"
    assert warnings == []


def test_unprinted_marks_split_the_known_remainder_and_warn():
    qs = [_q("1", "a", marks=10), _q("2", "b"), _q("3", "c")]
    warnings = pd.reconcile_marks(qs, [], stated_total=None, expected_total=20)
    assert [q["marks"] for q in qs] == [10, 5, 5]
    assert all(q["marks_source"] == "split" for q in qs[1:])
    assert any("split equally" in w for w in warnings)


def test_no_total_anywhere_defaults_to_one_mark_and_says_so():
    qs = [_q("1", "a"), _q("2", "b")]
    warnings = pd.reconcile_marks(qs, [], stated_total=None, expected_total=None)
    assert [q["marks"] for q in qs] == [1.0, 1.0]
    assert any("set to 1 mark" in w for w in warnings)


def test_total_mismatch_is_reported_against_the_paper_first_then_the_teacher():
    qs = [_q("1", "a", marks=4), _q("2", "b", marks=4)]
    assert any("states 10 marks" in w for w in pd.reconcile_marks(qs, [], 10, 8))
    qs = [_q("1", "a", marks=4), _q("2", "b", marks=4)]
    assert any("You entered 10" in w for w in pd.reconcile_marks(qs, [], None, 10))
    qs = [_q("1", "a", marks=4), _q("2", "b", marks=4)]
    assert pd.reconcile_marks(qs, [], 8, 8) == []


def test_marks_written_as_text_are_read():
    qs = [_q("1", "a", marks="5 marks"), _q("2", "b", marks="[2]")]
    pd.reconcile_marks(qs, [], None, None)
    assert [q["marks"] for q in qs] == [5.0, 2.0]


# ---------------------------------------------------------------------------
# rubric
# ---------------------------------------------------------------------------

def test_written_answer_rubric_splits_marks_over_the_marking_points_exactly():
    raw = _q("4", "Explain photosynthesis.", marks=5, marking_points=["light", "chlorophyll", "glucose"])
    rubric = pd.marking_rubric(raw)
    assert rubric["max_marks"] == 5 and rubric["partial_marking_enabled"] is True
    assert [c["max_marks"] for c in rubric["rubric"]] == [1.67, 1.67, 1.66]
    assert sum(c["max_marks"] for c in rubric["rubric"]) == pytest.approx(5)
    assert rubric["rubric"][2]["keywords"] == ["t"]


def test_objective_rubric_is_one_criterion_and_flags_a_model_answer():
    raw = _q("1", "2+2?", qtype="MCQS", marks=1, answer_source="model")
    rubric = pd.marking_rubric(raw)
    assert len(rubric["rubric"]) == 1 and rubric["rubric"][0]["max_marks"] == 1
    assert "inferred by the model" in rubric["rubric"][0]["evaluation_guidelines"]
    printed = pd.marking_rubric(_q("1", "2+2?", qtype="MCQS", marks=1, answer_source="paper"))
    assert "inferred" not in printed["rubric"][0]["evaluation_guidelines"]


# ---------------------------------------------------------------------------
# shaping
# ---------------------------------------------------------------------------

def _mcq(number, marks=1, answer_source="model"):
    return _q(
        number, f"Question {number}?", qtype="MCQS", marks=marks,
        options=[
            {"type": "HTML", "preview_id": "1", "content": "A"},
            {"type": "HTML", "preview_id": "2", "content": "B"},
        ],
        correct_options=["2"], answer_source=answer_source,
    )


def test_build_paper_merges_rounds_dedupes_and_stamps_provenance_and_rubric():
    round1 = {
        "title": "Half Yearly Mock", "total_marks": 7, "duration_minutes": 90,
        "sections": [{"name": "Section A", "instruction": "All compulsory", "marks_each": 1}],
        "questions": [_mcq("1"), _q("2", "Describe soil.", marks=5, marking_points=["types", "uses"])],
        "notes": ["Q2 has an OR choice"], "is_process_completed": False,
    }
    round2 = {
        "questions": [_mcq("1"), _mcq("3", answer_source="paper")],  # Q1 repeated by the model
        "notes": ["Q2 has an OR choice"],
    }
    paper = pd.build_paper([round1, round2], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=7)

    assert paper.title == "Half Yearly Mock" and paper.total_marks == 7 and paper.duration_minutes == 90
    assert [q["question_number"] for q in paper.raw_questions] == ["1", "2", "3"]
    assert len(paper.questions) == 3
    dto = paper.questions[1]
    assert dto["question_type"] == "LONG_ANSWER"
    assert dto["source_type"] == pd.SOURCE_TYPE
    meta = json.loads(dto["source_meta"])
    assert meta == {
        "paper_url": "https://x/p.pdf", "paper_file": "p.pdf", "question_number": "2",
        "marks": 5, "marks_source": "printed", "section": None, "answer_source": None,
    }
    rubric = json.loads(dto["evaluation_criteria_json"])
    assert rubric["max_marks"] == 5 and [c["evaluation_guidelines"] for c in rubric["rubric"]] == ["types", "uses"]
    # The MCQ key comes through in both spellings the readers use.
    key = json.loads(paper.questions[0]["auto_evaluation_json"])["data"]
    assert key["correctOptionIds"] == key["correct_option_ids"]
    # One warning for the model-suggested key (Q1 only; Q3's was printed), notes deduplicated.
    assert sum("AI suggested answers for 1" in w for w in paper.warnings) == 1
    assert paper.warnings.count("Q2 has an OR choice") == 1
    assert paper.marks_total == 7


def test_build_paper_drops_unreadable_questions_but_keeps_the_rest():
    bad = _q("2", "", marks=1)  # no text → the formatter refuses it
    paper = pd.build_paper(
        [{"questions": [_mcq("1"), bad, _q("3", "ok", marks=2)]}],
        pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=None,
    )
    assert [q["question_number"] for q in paper.raw_questions] == ["1", "3"]
    assert any("left out: 2" in w for w in paper.warnings)


def test_build_paper_falls_back_to_the_file_name_as_title_and_normalises_types():
    paper = pd.build_paper(
        [{"questions": [_q("1", "x", qtype="mcq", marks=1, options=[
            {"type": "HTML", "preview_id": "1", "content": "A"},
            {"type": "HTML", "preview_id": "2", "content": "B"}], correct_options=["1"])]}],
        pdf_url="https://x/Class-7-Maths.pdf", file_name="Class-7-Maths.pdf", expected_total=None,
    )
    assert paper.title == "Class-7-Maths"
    assert paper.questions[0]["question_type"] == "MCQS"


# ---------------------------------------------------------------------------
# extraction rounds
# ---------------------------------------------------------------------------

def test_extract_questions_continues_until_the_model_says_done_and_sums_usage(monkeypatch):
    calls = []

    async def fake_generate_json(prompt, models, *, label):
        calls.append(prompt)
        if len(calls) == 1:
            data = {"title": "T", "questions": [_q("1", "a", marks=1), _q("2", "b", marks=1)],
                    "is_process_completed": False}
            return json.dumps(data), "m", {"prompt_tokens": 100, "completion_tokens": 50}
        data = {"questions": [_q("3", "c", marks=1)], "is_process_completed": True}
        return json.dumps(data), "m", {"prompt_tokens": 80, "completion_tokens": 20}

    monkeypatch.setattr(pd.llm_json, "generate_json", fake_generate_json)
    paper = asyncio.run(pd.extract_questions(
        "<p>Q1 a</p>", ["m"], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=3,
    ))
    assert len(calls) == 2
    assert "ALREADY returned questions 1, 2" in calls[1]
    assert [q["question_number"] for q in paper.raw_questions] == ["1", "2", "3"]
    assert (paper.prompt_tokens, paper.completion_tokens, paper.rounds) == (180, 70, 2)


def test_extract_questions_stops_when_a_round_adds_nothing_new(monkeypatch):
    calls = []

    async def fake_generate_json(prompt, models, *, label):
        calls.append(1)
        data = {"questions": [_q("1", "a", marks=1)], "is_process_completed": False}
        return json.dumps(data), "m", {}

    monkeypatch.setattr(pd.llm_json, "generate_json", fake_generate_json)
    paper = asyncio.run(pd.extract_questions(
        "<p>x</p>", ["m"], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=None,
    ))
    assert len(calls) == 2  # first round, then one that repeated itself
    assert len(paper.raw_questions) == 1


def test_extract_questions_keeps_images_through_the_tag_protector(monkeypatch):
    seen = {}

    async def fake_generate_json(prompt, models, *, label):
        seen["prompt"] = prompt
        marker = prompt[prompt.index("<!--DS_TAG:"):prompt.index("-->") + 3]
        data = {"questions": [_q("1", f"Look: {marker}", marks=1)], "is_process_completed": True}
        return json.dumps(data), "m", {}

    monkeypatch.setattr(pd.llm_json, "generate_json", fake_generate_json)
    paper = asyncio.run(pd.extract_questions(
        '<p>Q1 <img src="https://cdn/fig.png"></p>', ["m"],
        pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=None,
    ))
    assert "cdn/fig.png" not in seen["prompt"]  # the model never sees the raw tag
    assert '<img src="https://cdn/fig.png">' in paper.questions[0]["text"]["content"]


# ---------------------------------------------------------------------------
# fetching the attachment
# ---------------------------------------------------------------------------

class _FakeResponse:
    def __init__(self, status_code=200, body=b"", headers=None):
        self.status_code = status_code
        self._body = body
        self.headers = headers or {}

    async def aiter_bytes(self):
        step = 1024
        for i in range(0, len(self._body), step):
            yield self._body[i:i + step]


class _FakeStream:
    def __init__(self, response):
        self._response = response

    async def __aenter__(self):
        return self._response

    async def __aexit__(self, *exc):
        return False


def _fake_client(response=None, error=None):
    class _Client:
        def __init__(self, *a, **k):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *exc):
            return False

        def stream(self, method, url):
            if error:
                raise error
            return _FakeStream(response)

    return _Client


def test_fetch_reads_a_real_pdf_and_counts_pages(monkeypatch):
    body = _pdf_bytes(pages=3)
    monkeypatch.setattr(pd.httpx, "AsyncClient", _fake_client(_FakeResponse(200, body, {"content-type": "application/pdf"})))
    pdf = asyncio.run(pd.fetch_paper_pdf("https://cdn.example.com/x/Mock%20Test%204.pdf"))
    assert pdf.pages == 3 and pdf.file_name == "Mock Test 4.pdf" and pdf.size_bytes == len(body)


@pytest.mark.parametrize(
    "url, response, error, message",
    [
        ("ftp://x/p.pdf", None, None, "not a valid web address"),
        ("https://x/p.pdf", _FakeResponse(403, b""), None, "HTTP 403"),
        ("https://x/p.pdf", _FakeResponse(200, b"", {}), None, "is empty"),
        ("https://x/p.docx", _FakeResponse(200, b"PK\x03\x04docx", {"content-type": "application/vnd.openxmlformats"}), None, "Only PDF"),
        ("https://x/p.pdf", _FakeResponse(200, b"%PDF-1.4 broken", {}), None, "not a readable PDF"),
        ("https://x/p.pdf", None, httpx.ConnectError("boom"), "Check that the attachment opens"),
        ("https://x/p.pdf", _FakeResponse(200, b"x", {"content-length": str(pd.MAX_PDF_BYTES + 1)}), None, "MB"),
    ],
)
def test_fetch_rejects_what_cannot_be_digitised(monkeypatch, url, response, error, message):
    monkeypatch.setattr(pd.httpx, "AsyncClient", _fake_client(response, error))
    with pytest.raises(pd.PaperPdfError) as excinfo:
        asyncio.run(pd.fetch_paper_pdf(url))
    assert message in str(excinfo.value)


def test_fetch_rejects_password_protected_and_oversized_page_counts(monkeypatch):
    monkeypatch.setattr(pd.httpx, "AsyncClient", _fake_client(_FakeResponse(200, _pdf_bytes(1, encrypt=True))))
    with pytest.raises(pd.PaperPdfError, match="password-protected"):
        asyncio.run(pd.fetch_paper_pdf("https://x/locked.pdf"))

    monkeypatch.setattr(pd, "MAX_PAGES", 2)
    monkeypatch.setattr(pd.httpx, "AsyncClient", _fake_client(_FakeResponse(200, _pdf_bytes(3))))
    with pytest.raises(pd.PaperPdfError, match="3 pages"):
        asyncio.run(pd.fetch_paper_pdf("https://x/long.pdf"))


def test_tool_params_and_pricing_key_exist():
    from app.services.tool_cost_estimator import DEFAULT_TOOL_PRICING
    assert pd.tool_params(4) == {"num_pages": 4}
    assert DEFAULT_TOOL_PRICING[pd.TOOL_KEY]["unit_field"] == "pages"


def test_ai_center_retry_refuses_a_digitise_task_instead_of_rerunning_it_generically():
    from app.services import retry_dispatch
    with pytest.raises(retry_dispatch.NotRetryable, match="offline test"):
        retry_dispatch.make_work(
            "PDF_TO_QUESTIONS", {"tool": pd.TOOL_KEY, "pdf_url": "https://x/p.pdf", "pages": 3}, ["m"],
            institute_id="inst", user_id="u", task_id="t",
        )
    # The generic PDF task is untouched.
    work = retry_dispatch.make_work(
        "PDF_TO_QUESTIONS", {"pdfId": "abc"}, ["m"], institute_id="inst", user_id="u", task_id="t",
    )
    assert callable(work)


# ---- 2026-09-20: the first real paper (Class IX English, 64 questions) -------
# Every question saved to the bank failed with `AssessmentRichTextData.content`
# NOT NULL, both TRUE_FALSE keys were lost, a NUMERIC with no answer claimed one,
# and the title carried literal <br>. Each of those is pinned here.


def _raw(**over):
    base = {"question_number": "1", "question": {"type": "HTML", "content": "Q?"}, "marks": 1,
            "answer_source": "model"}
    base.update(over)
    return base


def test_explanation_is_empty_string_never_null():
    paper = pd.build_paper(
        [{"questions": [_raw(question_type="LONG_ANSWER", marking_points=["a"]),
                        _raw(question_number="2", question_type="ONE_WORD", ans="x")]}],
        pdf_url="u", file_name="f.pdf", expected_total=None)
    assert [q["explanation_text"]["content"] for q in paper.questions] == ["", ""]


def test_true_false_key_written_as_the_word_maps_to_the_option():
    paper = pd.build_paper(
        [{"questions": [_raw(question_type="TRUE_FALSE", options=[], correct_options=["FALSE"], ans="FALSE"),
                        _raw(question_number="2", question_type="TRUE_FALSE", options=[], correct_options=["T"])]}],
        pdf_url="u", file_name="f.pdf", expected_total=None)
    keys = [json.loads(q["auto_evaluation_json"])["data"]["correct_option_ids"] for q in paper.questions]
    assert keys == [["2"], ["1"]]
    assert [r["answer_source"] for r in paper.raw_questions] == ["model", "model"]
    assert not any(w.startswith("No answer could be read") for w in paper.warnings)


def test_mcq_key_written_as_the_option_text_maps_and_letters_still_win():
    options = [{"preview_id": "1", "content": "Strata"}, {"preview_id": "2", "content": "<b>Parity</b>"}]
    paper = pd.build_paper(
        [{"questions": [_raw(question_type="MCQS", options=options, correct_options=["parity"]),
                        _raw(question_number="2", question_type="MCQS", options=options, correct_options=["A"])]}],
        pdf_url="u", file_name="f.pdf", expected_total=None)
    keys = [json.loads(q["auto_evaluation_json"])["data"]["correct_option_ids"] for q in paper.questions]
    assert keys == [["2"], ["1"]]


def test_yes_no_and_t_f_options_match_their_own_words():
    from app.services.question_format import match_option_text
    yes_no = [{"preview_id": "1", "text": {"content": "Yes"}}, {"preview_id": "2", "text": {"content": "No"}}]
    t_f = [{"preview_id": "1", "text": {"content": "T"}}, {"preview_id": "2", "text": {"content": "F"}}]
    assert match_option_text(["yes"], yes_no) == ["1"]
    assert match_option_text(["FALSE"], t_f) == ["2"]
    assert match_option_text(["maybe"], yes_no) == []


def test_objective_question_without_a_usable_key_is_flagged_not_pretended():
    paper = pd.build_paper(
        [{"questions": [_raw(question_number="2", question_type="NUMERIC", ans="", answer_source="model"),
                        _raw(question_number="7", question_type="MCQS",
                           options=[{"preview_id": "1", "content": "a"}], correct_options=["zzz"])]}],
        pdf_url="u", file_name="f.pdf", expected_total=None)
    assert [r["answer_source"] for r in paper.raw_questions] == ["none", "none"]
    for q in paper.questions:
        meta = json.loads(q["source_meta"])
        rubric = json.loads(q["evaluation_criteria_json"])["rubric"][0]["evaluation_guidelines"]
        assert meta["answer_source"] == "none"
        assert rubric.startswith("No answer key was available")
    assert any("question(s) 2, 7" in w for w in paper.warnings)
    # they are not counted among the model's suggested answers either
    assert not any("suggested answers" in w for w in paper.warnings)


def test_title_loses_printed_line_breaks():
    paper = pd.build_paper(
        [{"title": "ENGLISH GRAMMAR <br> Part Test-04 &lt;br&gt; Class IX", "questions": [_raw(question_type="ONE_WORD", ans="x")]}],
        pdf_url="u", file_name="f.pdf", expected_total=None)
    assert paper.title == "ENGLISH GRAMMAR - Part Test-04 - Class IX"
    assert pd.clean_title("<b>Maths</b>") == "Maths"
    assert pd.clean_title(None) == ""


def test_a_flattened_question_shape_is_repaired_not_fatal():
    # 2026-09-20: one `"question": "text"` (a bare string) failed the whole read
    # with `'str' object has no attribute 'get'` in _dedupe_key.
    rounds = [{"questions": [
        {"question_number": "1", "question": "State Newton's first law.", "question_type": "LONG_ANSWER",
         "marks": 2, "marking_points": "inertia", "tags": "laws"},
        {"question_number": "2", "question": {"type": "HTML", "content": "Pick one"}, "question_type": "MCQS",
         "options": ["Red", "Blue"], "correct_options": "2", "marks": 1, "answer_source": "model"},
    ]}]
    paper = pd.build_paper(rounds, pdf_url="u", file_name="f.pdf", expected_total=None)
    assert [q["text"]["content"] for q in paper.questions] == ["State Newton's first law.", "Pick one"]
    mcq = json.loads(paper.questions[1]["auto_evaluation_json"])["data"]
    assert mcq["correct_option_ids"] == ["2"]
    assert paper.questions[1]["options"][1]["text"]["content"] == "Blue"
    rubric = json.loads(paper.questions[0]["evaluation_criteria_json"])["rubric"]
    assert rubric[0]["evaluation_guidelines"] == "inertia"


def test_section_header_count_times_marks_means_marks_each_is_the_second_number():
    # "(8 × 1 = 8 Marks)" was read as marks_each 8; eight one-mark tense items
    # became 8/8 each on the first real copy check.
    rounds = [{"sections": [{"name": "Section B", "marks_each": 8, "question_count": 8, "total_marks": 8}],
               "questions": [_raw(question_number=str(i), section="Section B", question_type="ONE_WORD",
                                   ans="x", marks=None) for i in range(1, 4)]}]
    paper = pd.build_paper(rounds, pdf_url="u", file_name="f.pdf", expected_total=None)
    assert [r["marks"] for r in paper.raw_questions] == [1.0, 1.0, 1.0]
    assert paper.sections[0]["marks_each"] == 1.0
    # a consistent header is left alone; no header figures → the model's value stands
    assert pd._section_marks_each({"marks_each": 2, "question_count": 5, "total_marks": 10}) == 2
    assert pd._section_marks_each({"marks_each": 3}) == 3
    assert pd._section_marks_each({}) is None


# ---------------------------------------------------------------------------
# internal choice ("answer any FOUR of the following")
# ---------------------------------------------------------------------------

def _lit_paper_round():
    """The shape of the X English Literature paper: 18 printed questions, MM 40."""
    qs = [_q(f"VI({i})", f"Extract question {i}?", marks=m, section="VI") for i, m in zip("1234", (1, 1, 1, 2))]
    qs += [_q(f"VII({i})", f"Poem question {i}?", marks=m, section="VII") for i, m in zip("1234", (1, 1, 1, 2))]
    qs += [_q(str(i), f"Short answer {i}?", section="VIII") for i in range(1, 6)]   # marks from the header
    qs += [_q(str(i), f"Short answer B{i}?", section="IX") for i in range(1, 4)]
    qs += [_q("X", "Long answer X?", marks=6, section="X"), _q("XI", "Long answer XI?", marks=6, section="XI")]
    return {
        "title": "Literature", "total_marks": 40,
        "sections": [
            {"name": "VI", "instruction": "Read the extract"},
            {"name": "VII", "instruction": "Read the extract"},
            # The model reads "(4*3M=12)" as count 4 - or as the 5 printed; both must give 3 each.
            {"name": "VIII", "instruction": "Answer any FOUR", "marks_each": 3, "question_count": 5,
             "total_marks": 12, "attempt": 4},
            {"name": "IX", "instruction": "Answer any TWO", "question_count": 2, "total_marks": 6, "attempt": 2},
            {"name": "X", "instruction": ""}, {"name": "XI", "instruction": ""},
        ],
        "questions": qs,
    }


def test_any_n_sections_become_choice_groups_and_the_paper_totals_40_not_46():
    paper = pd.build_paper([_lit_paper_round()], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=40)

    marks = {f'{q["section"]}:{q["question_number"]}': q["marks"] for q in paper.raw_questions}
    assert [marks[f"VIII:{i}"] for i in range(1, 6)] == [3, 3, 3, 3, 3]   # 12 / attempt 4, never 12 / 5 printed
    assert [marks[f"IX:{i}"] for i in range(1, 4)] == [3, 3, 3]
    assert paper.marks_total == 46                     # every printed question, as before
    assert paper.paper_total == 40                     # what the paper is out of
    groups = paper.choice_groups
    assert [(g["label"], g["attempt"], g["policy"], len(g["question_indexes"])) for g in groups] == [
        ("VIII", 4, "best", 5), ("IX", 2, "best", 3)]
    # Positions point at the questions handed to the assessment builder.
    assert [paper.raw_questions[i]["section"] for i in groups[0]["question_indexes"]] == ["VIII"] * 5
    assert not any("add up to" in w for w in paper.warnings)
    out = paper.to_dict()
    assert out["paper_total"] == 40 and out["choice_groups"] == groups


def test_a_wrong_stated_total_is_still_reported_against_the_choice_total():
    paper = pd.build_paper([{**_lit_paper_round(), "total_marks": 45}], pdf_url="https://x/p.pdf",
                           file_name="p.pdf", expected_total=None)
    assert any("states 45 marks but the questions add up to 40" in w for w in paper.warnings)


def test_attempt_not_below_the_section_size_is_no_choice():
    round_ = _lit_paper_round()
    for s in round_["sections"]:
        if s["name"] == "IX":
            s["attempt"] = 3          # all three answered: not a choice
    paper = pd.build_paper([round_], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=None)
    assert [g["label"] for g in paper.choice_groups] == ["VIII"]
    # IX is now three compulsory questions sharing the header's 6 marks.
    assert [q["marks"] for q in paper.raw_questions if q["section"] == "IX"] == [2, 2, 2]
    assert paper.paper_total == 40


def test_a_paper_without_choice_is_unchanged():
    round_ = _lit_paper_round()
    for s in round_["sections"]:
        s.pop("attempt", None)
    round_["sections"][2].update(question_count=4, total_marks=12)
    paper = pd.build_paper([round_], pdf_url="https://x/p.pdf", file_name="p.pdf", expected_total=None)
    assert paper.choice_groups == [] and paper.paper_total == paper.marks_total
    assert any("states 40 marks but the questions add up to" in w for w in paper.warnings)


def test_prompt_asks_for_attempt_and_the_printed_maximum():
    prompt = pd._build_prompt("<p>x</p>", [])
    assert '"attempt": number | null' in prompt and "Internal choice" in prompt
    assert "MM: 40" in prompt


# ---------------------------------------------------------------------------
# numbered instructions above the questions, and the split they declare
# ---------------------------------------------------------------------------

_INSTRUCTIONS = [
    "Attempt all 6 questions. Write your answers on the answer sheet.",
    "Part 'A' contains 4 questions and each question in this part carries 'Five marks'.",
    "Part 'B' contains 2 questions and each question in this part carries 'Ten marks'.",
    "Use of Calculator is Prohibited.",
    "Take pi as 22/7",
    "The question paper can be retained by the candidates.",
]
_FOUR_AND_TWO = [{"label": "A", "name": "Part A", "count": 4, "marks": 5.0},
                 {"label": "B", "name": "Part B", "count": 2, "marks": 10.0}]


def _line(number, text):
    return f'<div class="question">{number}. {text}</div>\n'


def _numbers(html):
    return [int(m.group(2)) for m in paper_numbering._HTML_NO.finditer(html)]


def _drifted_paper():
    """As MathPix returns it: printed 1-2 on page one read as 7-8 under the list,
    and page two opens with its own printed 3."""
    lines = [_line(i, text) for i, text in enumerate(_INSTRUCTIONS, start=1)]
    lines += [_line(7, "Find x."), _line(8, "Find y."), "<h2>Institute</h2>\n"]
    lines += [_line(3, "Find z."), _line(4, "Find w."), "<p>Section - B</p>\n"]
    lines += [_line(5, "Prove it."), _line(6, "Draw it.")]
    return "".join(lines)


def test_printed_numbers_come_back_when_questions_continued_the_instructions_list():
    html, changed = paper_numbering.restore_list_numbers(_drifted_paper())
    assert _numbers(html) == [1, 2, 3, 4, 5, 6, 1, 2, 3, 4, 5, 6]
    assert changed == 2
    assert "<h2>Institute</h2>" in html and "Find x." in html


def test_a_paper_whose_questions_already_restart_is_left_alone():
    lines = [_line(i, text) for i, text in enumerate(_INSTRUCTIONS, start=1)]
    html = "".join(lines + [_line(1, "Find x."), _line(2, "Find y.")])
    assert paper_numbering.restore_list_numbers(html) == (html, 0)


def test_plain_questions_are_not_taken_for_an_instructions_list():
    html = "".join(_line(i, f"Solve equation number {i}.") for i in range(1, 12))
    assert paper_numbering.restore_list_numbers(html) == (html, 0)


def test_questions_that_mention_marks_or_candidates_once_are_not_a_list():
    html = "".join([
        _line(1, "How many candidates passed?"), _line(2, "Find x."), _line(3, "Find y."),
        _line(4, "Find z."), _line(5, "Find w."), _line(6, "Find v."),
    ])
    assert paper_numbering.restore_list_numbers(html) == (html, 0)


def test_a_fall_back_that_does_not_fit_the_drift_changes_nothing():
    lines = [_line(i, text) for i, text in enumerate(_INSTRUCTIONS, start=1)]
    html = "".join(lines + [_line(7, "Find x."), _line(8, "Find y."), _line(5, "Find z.")])
    assert paper_numbering.restore_list_numbers(html) == (html, 0)


def test_a_section_that_restarts_at_one_after_the_drift_is_accepted():
    lines = [_line(i, text) for i, text in enumerate(_INSTRUCTIONS, start=1)]
    html, changed = paper_numbering.restore_list_numbers(
        "".join(lines + [_line(7, "Find x."), _line(8, "Find y."), _line(1, "Prove it.")])
    )
    assert _numbers(html)[6:] == [1, 2, 1] and changed == 2


def test_the_declared_split_reads_words_digits_and_quotes():
    assert paper_numbering.declared_split(_drifted_paper()) == _FOUR_AND_TWO
    html = "<p>Section A has 20 questions carrying 1 mark each.</p><p>Section B has 5 questions of 02 marks each.</p>"
    assert [(r["label"], r["count"], r["marks"]) for r in paper_numbering.declared_split(html)] == [
        ("A", 20, 1.0), ("B", 5, 2.0),
    ]


def test_one_part_or_a_part_without_marks_declares_nothing():
    assert paper_numbering.declared_split("<p>Part A contains 20 questions of 5 marks each.</p>") == []
    html = "<p>Part A contains 20 questions.</p><p>Part B contains 10 questions.</p>"
    assert paper_numbering.declared_split(html) == []


def _section_q(number, section, marks):
    return _q(number, f"Question {section} {number}", marks=marks, section=section, marks_source="section")


def test_a_block_read_into_the_wrong_part_is_put_back_and_the_total_is_right():
    # The real failure: a page's questions became "Part B · Block 2" at 10 marks.
    rounds = [{
        "title": "Paper",
        "sections": [{"name": "Part A", "marks_each": 5, "question_count": 4},
                     {"name": "Part B · Block 2", "marks_each": 10},
                     {"name": "Part B", "marks_each": 10, "question_count": 2}],
        "questions": [_section_q("7", "Part A", 5), _section_q("8", "Part A", 5),
                      _section_q("3", "Part B · Block 2", 10), _section_q("4", "Part B · Block 2", 10),
                      _section_q("5", "Part B", 10), _section_q("6", "Part B", 10)],
        "notes": ["Questions 3-4 were placed in section 'Part B · Block 2' to avoid duplicates.", "Q2 needs a figure."],
    }]
    paper = pd.build_paper(rounds, pdf_url="u", file_name="p.pdf", expected_total=40, declared=_FOUR_AND_TWO)
    assert [(q["section"], q["marks"]) for q in paper.raw_questions] == [
        ("Part A", 5.0), ("Part A", 5.0), ("Part A", 5.0), ("Part A", 5.0), ("Part B", 10.0), ("Part B", 10.0),
    ]
    assert paper.paper_total == 40
    assert [s["name"] for s in paper.sections] == ["Part A", "Part B"]
    assert not any("add up to" in w or "Block 2" in w for w in paper.warnings)
    assert any("did not match" in w for w in paper.warnings) and "Q2 needs a figure." in paper.warnings
    assert json.loads(paper.questions[2]["evaluation_criteria_json"])["max_marks"] == 5.0


def test_numbers_repeated_within_a_part_after_the_move_follow_the_paper_order():
    raw = [_section_q("7", "Part A", 5), _section_q("8", "Part A", 5),
           _section_q("7", "Part B · Block 2", 10), _section_q("8", "Part B · Block 2", 10),
           _section_q("5", "Part B", 10), _section_q("6", "Part B", 10)]
    pd.hold_to_declared_split(raw, [], _FOUR_AND_TWO)
    assert [q["question_number"] for q in raw] == ["1", "2", "3", "4", "5", "6"]


def test_a_paper_already_matching_its_split_is_not_touched():
    raw = [_section_q(str(i), "Part A", 5) for i in range(1, 5)] + [_section_q(str(i), "Part B", 10) for i in (1, 2)]
    before = json.dumps(raw)
    held = pd.hold_to_declared_split(raw, [{"name": "Part A"}, {"name": "Part B"}], _FOUR_AND_TWO)
    assert held["warnings"] == [] and json.dumps(raw) == before


def test_parts_printed_in_another_order_still_match_by_label():
    raw = [_section_q("1", "Part B", 10), _section_q("2", "Part B", 10)]
    raw += [_section_q(str(i), "Part A", 5) for i in range(3, 7)]
    before = json.dumps(raw)
    assert pd.hold_to_declared_split(raw, [], _FOUR_AND_TWO)["warnings"] == [] and json.dumps(raw) == before


def test_marks_printed_at_the_question_survive_the_move():
    raw = [_section_q(str(i), "Part A", 5) for i in range(1, 4)]
    raw.append(_q("4", "Asked for 7", marks=7, section="Part B"))
    raw += [_section_q("5", "Part B", 10), _section_q("6", "Part B", 10)]
    pd.hold_to_declared_split(raw, [], _FOUR_AND_TWO)
    assert raw[3]["section"] == "Part A" and raw[3]["marks"] == 7


def test_a_different_question_count_is_reported_not_moved():
    raw = [_section_q(str(i), "Part A", 5) for i in range(1, 6)]
    before = json.dumps(raw)
    held = pd.hold_to_declared_split(raw, [], _FOUR_AND_TWO)
    assert json.dumps(raw) == before
    assert "list 6 questions" in held["warnings"][0] and "5 were read" in held["warnings"][0]


def test_internal_choice_is_left_to_the_choice_rules():
    raw = [_section_q(str(i), "Part A", 5) for i in range(1, 8)]
    held = pd.hold_to_declared_split(raw, [{"name": "Part A", "attempt": 4}], _FOUR_AND_TWO)
    assert held["warnings"] == [] and held["stale_sections"] == []


def test_extract_questions_sends_the_restored_numbers_and_holds_to_the_split(monkeypatch):
    prompts = []

    async def fake_generate(prompt, models, label=""):
        prompts.append(prompt)
        return json.dumps({
            "title": "Paper", "is_process_completed": True, "sections": [],
            "questions": [_section_q(str(i), "Part A", 5) for i in range(1, 3)]
            + [_section_q(str(i), "Part B", 10) for i in range(3, 7)],
        }), "m", {}

    monkeypatch.setattr(pd.llm_json, "generate_json", fake_generate)
    paper = asyncio.run(pd.extract_questions(_drifted_paper(), ["m"], pdf_url="u", file_name="p.pdf",
                                             expected_total=None))
    assert "7. Find x." not in prompts[0] and "1. Find x." in prompts[0]
    assert paper.paper_total == 40


# ---------------------------------------------------------------------------
# rubric from a marking scheme that counts its figures differently
# ---------------------------------------------------------------------------

def test_scheme_figures_split_inside_one_point_are_added_up_for_it():
    points = ["(i) EOQ = 800 units (1.5 marks); orders per year = 20 (0.5 marks)", "(ii) ROL = 700",
              "(iii) Minimum = 300", "(iv) Maximum = 1,320", "(v) Average = 810", "(vi) Danger = 150"]
    raw = _q("Q3", "CALCULATE the stock levels.", marks=10, marking_points=points,
             marking_point_marks=[1.5, 0.5, 2, 2, 2, 1, 1])
    rubric = pd.marking_rubric(raw)
    assert [c["max_marks"] for c in rubric["rubric"]] == [2.0, 2.0, 2.0, 2.0, 1.0, 1.0]
    assert rubric["rubric"][0]["evaluation_guidelines"] == points[0]


def test_points_after_the_scheme_figures_run_out_join_the_last_one():
    points = ["Cost of materials = 1,26,000 (2 marks)", "Abnormal loss = 6,300 (1.5 marks)",
              "Cost borne by usable material = 1,19,700 (1.5 marks)", "Effective cost per kg = 66.50"]
    raw = _q("Q5", "COMPUTE the costs.", marks=5, marking_points=points, marking_point_marks=[2, 1.5, 1.5])
    rubric = pd.marking_rubric(raw)
    assert [c["max_marks"] for c in rubric["rubric"]] == [2.0, 1.5, 1.5]
    assert rubric["rubric"][2]["evaluation_guidelines"] == f"{points[2]}; {points[3]}"


def test_fewer_figures_than_points_with_no_figure_in_the_points_keep_the_equal_split():
    # Which of the four points share the 2 marks is not known: the split stays equal.
    raw = _q("Q2(a)", "EXPLAIN ABC analysis.", marks=3, marking_points=["concept", "A", "B", "C"],
             marking_point_marks=[1, 2])
    assert [c["max_marks"] for c in pd.marking_rubric(raw)["rubric"]] == [0.75, 0.75, 0.75, 0.75]


def test_scheme_figures_that_do_not_add_up_keep_the_equal_split():
    raw = _q("Q6", "Explain.", marks=3, marking_points=["a", "b", "c", "d"], marking_point_marks=[1, 1])
    assert [c["max_marks"] for c in pd.marking_rubric(raw)["rubric"]] == [0.75, 0.75, 0.75, 0.75]


def test_any_two_of_four_listed_points_is_two_criteria_met_by_any_of_them():
    points = ["Continuity in production", "Lower ordering cost", "Less management attention", "Systematic working"]
    raw = _q("Q2(b)", "STATE any two advantages of ABC analysis.", marks=2, marking_points=points,
             marking_point_marks=[1, 1])
    rubric = pd.marking_rubric(raw)
    assert [c["max_marks"] for c in rubric["rubric"]] == [1.0, 1.0]
    assert all(p in rubric["evaluation_instructions"] for p in points)
    assert "any 2" in rubric["evaluation_instructions"]


def test_any_one_without_the_scheme_saying_so_is_not_a_choice():
    raw = _q("Q7", "Give any one reason and explain its effect.", marks=2,
             marking_points=["A valid reason", "Its effect explained"], marking_point_marks=[1, 1])
    rubric = pd.marking_rubric(raw)
    assert [c["criteria_name"] for c in rubric["rubric"]] == ["Point 1", "Point 2"]


def test_any_one_is_never_read_as_a_choice_of_points():
    raw = _q("Q8", "Write a paragraph on any one of the following topics.", marks=5,
             marking_points=["intro", "body", "examples", "language", "conclusion"], marking_point_marks=[5])
    assert [c["criteria_name"] for c in pd.marking_rubric(raw)["rubric"]] == [f"Point {i}" for i in range(1, 6)]


def test_any_two_with_unequal_figures_is_two_different_parts():
    raw = _q("Q9", "Explain any two causes and give one example.", marks=5,
             marking_points=["cause one", "cause two", "cause three", "an example"], marking_point_marks=[3, 2])
    assert not any(" of " in c["criteria_name"] for c in pd.marking_rubric(raw)["rubric"])


def test_a_point_printing_its_own_marks_after_the_figures_ran_out_is_not_merged():
    points = ["Cost = 1,26,000 (2 marks)", "Loss = 6,300 (1.5 marks)", "Borne = 1,19,700 (1.5 marks)",
              "Per kg = 66.50 (1 mark)"]
    raw = _q("Q5", "COMPUTE.", marks=5, marking_points=points, marking_point_marks=[2, 1.5, 1.5])
    assert len(pd.marking_rubric(raw)["rubric"]) == 4


def test_a_teachers_own_criteria_drop_the_any_n_instructions():
    from app.services.copy_check import rubric as rb
    raw = _q("Q2(b)", "STATE any two advantages.", marks=2, marking_points=["a", "b", "c", "d"],
             marking_point_marks=[1, 1])
    made = pd.marking_rubric(raw)
    assert rb.drop_points_instructions(made) is made          # still the paper read's own
    edited = dict(made, rubric=[{"criteria_name": "Advantages", "max_marks": 2.0}])
    assert rb.drop_points_instructions(edited)["evaluation_instructions"] == pd.CRITERIA_INSTRUCTIONS
