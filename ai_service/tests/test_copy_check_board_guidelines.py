"""Remarks are worded by the exam's board, from data files (board_guidelines.py)."""
import pytest

from app.schemas.copy_check import ExamContext
from app.services.copy_check import board_guidelines as bg
from app.services.copy_check import grader as g
from app.services.copy_check import orchestrator
from app.services.copy_check.prompt_builder import comment_style_block, marking_rules_block


@pytest.fixture(autouse=True)
def _fresh(monkeypatch):
    monkeypatch.delenv(bg.ENV_DIR, raising=False)
    monkeypatch.delenv(bg.MARKING_ENV_DIR, raising=False)
    bg.reload()
    yield
    bg.reload()


@pytest.mark.parametrize("board,title", [
    ("CBSE", "CBSE"), ("cbse class 10", "CBSE"), ("C.B.S.E", "CBSE"),
    ("ICSE", "ICSE / ISC"), ("ISC Class 12", "ICSE / ISC"), ("CISCE", "ICSE / ISC"),
    ("Maharashtra State Board", "State board"), ("Tamil Nadu Board", "State board"),
    ("UP Board", "State board"), ("Karnataka SSLC (KSEEB)", "State board"),
    ("NIOS", "NIOS"), ("IGCSE", "IB / Cambridge / Edexcel"), ("Cambridge A Level", "IB / Cambridge / Edexcel"),
    ("Some Unknown Board", None), ("", None), (None, None),
    ("IB ACIO", None), ("SSC CGL", None),
])
def test_board_names_find_their_profile(board, title):
    found = bg.find(board)
    assert (found.title if found else None) == title


def test_the_longest_alias_wins():
    assert bg.find("Cambridge IGCSE").title == "IB / Cambridge / Edexcel"
    assert bg.find("cbse").title == "CBSE"


def test_the_exams_own_text_beats_the_board():
    title, text = bg.resolve({"board": "CBSE", "comment_guidelines": "Write remarks in two words."})
    assert text == "Write remarks in two words." and "institute" in title


def test_only_the_board_is_read_not_a_dashboard_papers_free_text_level():
    assert bg.resolve({"level": "CBSE Class X"}) == ("", "")
    assert comment_style_block({"level": "CBSE Class X", "subject": "Maths"}) == ""


def test_no_board_means_the_prompt_is_unchanged():
    assert comment_style_block(None) == ""
    assert comment_style_block({"board": "Nowhere Board"}) == ""
    plain = g.CopyCheckGrader(llm=None, exam_context={"subject": "Maths"})._system_for({}, False)
    unknown = g.CopyCheckGrader(llm=None, exam_context={"subject": "Maths", "board": "Nowhere Board"})._system_for({}, False)
    assert plain == unknown



def test_the_style_goes_into_the_grading_prompt_even_for_an_api_copy():
    grader = g.CopyCheckGrader(llm=None, exam_context={"board": "CBSE"}, grading_instructions=False)
    system = grader._system_for({}, False)
    assert "REMARK STYLE (CBSE)" in system and "marking scheme" in system
    assert "EXAMINER'S INSTRUCTIONS" not in system       # still a dashboard-only feature


def test_the_style_cannot_override_marks_or_format():
    block = comment_style_block({"board": "ICSE"})
    assert "never changes the marks" in block and "one-score rule" in block


def test_an_operators_directory_adds_a_board_without_touching_the_package(tmp_path, monkeypatch):
    (tmp_path / "gseb.md").write_text("title: Test Board\naliases: test board, tb\n\nWrite 'ok' only.\n")
    monkeypatch.setenv(bg.ENV_DIR, str(tmp_path))
    bg.reload()
    assert bg.find("TB Class 9").title == "Test Board"
    assert bg.find("CBSE").title == "CBSE"               # the built-in ones are still there


def test_a_broken_file_is_skipped_and_the_rest_still_load(tmp_path, monkeypatch):
    (tmp_path / "bad.md").write_text("no header at all")
    (tmp_path / "good.md").write_text("aliases: goodboard\n\nBe brief.\n")
    monkeypatch.setenv(bg.ENV_DIR, str(tmp_path))
    bg.reload()
    assert bg.find("goodboard").text == "Be brief."
    assert bg.find("CBSE") is not None


def test_every_builtin_profile_parses():
    profiles = {p for _, p in bg._index("")}
    assert {p.title for p in profiles} >= {"CBSE", "ICSE / ISC", "State board", "NIOS", "IB / Cambridge / Edexcel"}
    assert all(p.aliases and p.text for p in profiles)


def test_the_request_schema_keeps_board_and_guidelines():
    ctx = ExamContext(board="CBSE", comment_guidelines="x", level="school")
    assert ctx.model_dump()["board"] == "CBSE" and ctx.model_dump()["comment_guidelines"] == "x"


def test_a_remark_style_turns_on_a_remark_for_every_answer():
    assert orchestrator._has_remark_style({"board": "CBSE"}) is True
    assert orchestrator._has_remark_style({"comment_guidelines": "x"}) is True
    assert orchestrator._has_remark_style({"level": "school"}) is False
    assert orchestrator._has_remark_style(None) is False


def test_no_builtin_profile_asks_for_mark_figures_in_a_remark():
    # The grading prompt forbids a mark figure in a margin note (the score carries it); a profile that
    # asks for "Formula 1/2" or "(-1)" is overruled by it and its style never shows (Circles, 12-16).
    import re
    for _alias, profile in bg._index(""):
        assert not re.search(r"\d\s*/\s*\d|\(\s*[-+]\s*\d|\b[MAB]\d\b", profile.text), profile.title
        assert "Never write a mark figure" in profile.text, profile.title


# How the board MARKS, as against how remarks are worded. A real Grade 6 copy lost
# a part's marks again for a slip already cut in the step before it.
def test_a_cbse_copy_is_marked_by_the_cbse_rules():
    system = g.CopyCheckGrader(llm=None, exam_context={"board": "CBSE", "subject": "Maths"})._system_for({}, False)
    assert "MARKING RULES (CBSE" in system
    for rule in ("Step marking", "Error carried forward", "Alternative method", "Check before you cut"):
        assert rule in system
    # Marks first, wording after.
    assert system.index("MARKING RULES") < system.index("REMARK STYLE")


def test_marking_rules_apply_to_typed_answers_too():
    system = g.CopyCheckGrader(llm=None, exam_context={"board": "cbse class 9"})._system_for({}, True)
    assert "MARKING RULES (CBSE" in system


def test_no_marking_rules_without_a_board_that_has_them():
    assert marking_rules_block(None) == ""
    assert marking_rules_block({"board": "ICSE"}) == ""
    assert marking_rules_block({"board": "Nowhere Board"}) == ""
    # An institute's own remark wording never switches marking rules on.
    assert marking_rules_block({"comment_guidelines": "CBSE style please"}) == ""
    plain = g.CopyCheckGrader(llm=None, exam_context={"subject": "Maths", "board": "ICSE"})._system_for({}, False)
    assert "MARKING RULES" not in plain


def test_the_marking_rules_keep_the_rubric_and_format():
    block = marking_rules_block({"board": "CBSE"})
    assert "rubric's criteria and maxima" in block and "one-score rule" in block


def test_every_builtin_marking_profile_parses():
    for f in bg.MARKING_DIR.glob("*.md"):
        profile = bg.parse(f.read_text(encoding="utf-8"), f.stem)
        assert profile is not None and len(profile.text) <= bg.GUIDELINES_CAP, f.name

