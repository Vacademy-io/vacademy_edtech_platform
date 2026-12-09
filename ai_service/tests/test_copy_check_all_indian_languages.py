"""Every Indian language is read, remarked on in its own script and drawn.

The reader model was removed by its provider and Kannada, Malayalam, Odia and
Assamese were not listed at all, so those copies came back unreadable; Gujarati
and Punjabi were refused. A remark in any script but Devanagari was written as
blanks, and Hindi remarks began with a literal "X mark(s) deducted because"."""
import fitz
import pytest

from app.services.copy_check import annotator as A
from app.services.copy_check import answer_language as al
from app.services.copy_check import prompt_builder as P
from app.services.copy_check.remarks import reason_text

SAMPLES = {
    "kn": "ಉತ್ತರ ಅಪೂರ್ಣವಾಗಿದೆ", "ml": "ഉത്തരം അപൂർണ്ണമാണ്", "or": "ଉତ୍ତର ଅସମ୍ପୂର୍ଣ୍ଣ",
    "as": "উত্তৰ অসম্পূৰ্ণ", "bn": "উত্তর অসম্পূর্ণ", "ta": "விடை முழுமையற்றது", "te": "జవాబు అసంపూర్ణం",
    "gu": "જવાબ અધૂરો છે", "pa": "ਉੱਤਰ ਅਧੂਰਾ ਹੈ", "mr": "उत्तर अपूर्ण आहे", "ur": "جواب نامکمل ہے",
}


@pytest.mark.parametrize("code", sorted(SAMPLES))
def test_the_language_is_listed_and_its_remark_is_not_blanked(code):
    assert al.unsupported({"answer_language": code}) is None
    assert al.needs_strong_reader({"answer_language": code})
    note = A._note_text(SAMPLES[code])
    assert note.split() == SAMPLES[code].split()


@pytest.mark.parametrize("code", sorted(set(SAMPLES) - {"mr"}))
def test_the_grader_is_told_to_write_in_that_language(code):
    block = P.examiner_instructions_block({"answer_language": code, "feedback_language": code})
    assert "FEEDBACK LANGUAGE" in block and al.LANGUAGES[code].name in block


def test_every_panel_language_has_every_word():
    wanted = set(A._PANEL_WORDS["en"])
    for code, words in A._PANEL_WORDS.items():
        assert set(words) == wanted, code


@pytest.mark.parametrize("code,panel", [("bn", "bn"), ("as", "as"), ("kn", "kn"), ("ta", "ta"),
                                        ("ur", "ur")])
def test_the_panel_speaks_the_remarks_language(code, panel):
    text = " ".join([SAMPLES[code]] * 3)
    assert A._panel_language([{"feedback": text, "criteria_breakdown": []}]) == panel


def test_marathi_remarks_get_marathi_words_not_hindi():
    verdicts = [{"feedback": "उत्तर चांगले आहे आणि मुद्दे स्पष्ट आहेत. निष्कर्ष नाही."}]
    assert A._panel_language(verdicts) == "mr"
    assert A._panel_language([{"feedback": "उत्तर अच्छा है और बिंदु स्पष्ट हैं।"}]) == "hi"


def test_a_literal_x_lead_is_not_printed_on_the_copy():
    assert reason_text("X mark(s) deducted because the date is wrong") == "The date is wrong"
    assert reason_text("0.5 mark deducted because the date is wrong") == "The date is wrong"
    assert "X mark(s)" not in P.FEEDBACK_LANGUAGE_HINDI


def test_a_kannada_remark_is_drawn_on_the_copy():
    doc = fitz.open()
    page = doc.new_page(width=400, height=200)
    A._SHAPED_WRITES[0] = 0
    A._pen_text(page, fitz.Point(20, 60), SAMPLES["kn"], 14.0, (0.8, 0, 0), A._hand_rng("t"))
    assert A._SHAPED_WRITES[0] == 1


@pytest.mark.parametrize("code", ["bn", "ta", "kn", "ur"])
def test_a_repeated_remark_is_noticed_in_any_script(code):
    line = " ".join([SAMPLES[code]] * 3)
    assert A._same_remark(line, line + ".")
    assert not A._same_remark(line, " ".join([SAMPLES["te"]] * 3))


def test_spelling_marks_follow_the_language_on_the_copy():
    from app.services.copy_check import language_feedback as lf

    assert lf.unchecked_language("gu") and lf.unchecked_language("kn")
    assert not lf.unchecked_language("hi") and not lf.unchecked_language("")
