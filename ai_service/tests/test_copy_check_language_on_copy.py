"""What of a language correction is written on the checked copy
(language_feedback.on_copy): only the words that change. A law copy checked
2026-11-30 had the student's line written out again in red beside 91 of its
120 corrections. Whatever cannot be placed is drawn exactly as before."""
import fitz

from app.services.copy_check import annotator, language_feedback as lf


def _ann(row, quote, correct, said=None, kind="grammar", **extra):
    """A language annotation as the copy check stores it, `quote` found on `row`."""
    at = row.index(quote)
    ann = {"style": "language", "target": "L0", "page_id": "P1", "anchor_text": said or quote,
           "text": correct, "kind": kind,
           "span": [round(at / len(row), 4), round((at + len(quote)) / len(row), 4)],
           "words": lf._word_range(row, at, at + len(quote))}
    ann.update(extra)
    return ann


def _shown(ann, row, next_text=None):
    out = lf.on_copy(ann, row, next_text)
    return None if out is None else (out["anchor_text"], out["text"])


def test_an_added_word_is_written_with_the_word_it_sits_on():
    row = "by an alteration in memorandum of the company"
    ann = _ann(row, "alteration in memorandum", "alteration in the memorandum")
    out = lf.on_copy(ann, row)
    assert (out["anchor_text"], out["text"]) == ("memorandum", "the memorandum")
    assert out["words"] == [4, 4, 8]
    assert out["span"][0] == round(row.index("memorandum") / len(row), 4)
    # The stored annotation is not changed: the feedback keeps the whole quote.
    assert ann["text"] == "alteration in the memorandum"


def test_one_changed_word_in_a_long_quote():
    row = "→ It is a charter of a company."
    ann = _ann(row, "It is a charter of a company.", "It is a charter of the company.")
    out = lf.on_copy(ann, row)
    assert (out["anchor_text"], out["text"]) == ("a", "the")
    assert out["words"] == [6, 6, 8]           # the second "a", not the first


def test_a_word_added_at_the_end_keeps_the_word_before_it():
    row = "Government company"
    assert _shown(_ann(row, row, "Government company is"), row) == ("company", "company is")


def test_a_word_taken_out_keeps_a_neighbour():
    row = "A promoter is a one whose name"
    assert _shown(_ann(row, row, "A promoter is one whose name"), row) == ("a one", "one")


def test_a_stray_full_stop_does_not_keep_shared_words_in():
    row = "company i.e. for charitable object"
    ann = _ann(row, row, "company i.e. for a charitable object.")
    assert _shown(ann, row) == ("charitable", "a charitable")


def test_a_punctuation_error_keeps_its_mark():
    row = "so he is a promoter"
    ann = _ann(row, "he is a promoter", "he is a promoter.", kind="punctuation")
    assert _shown(ann, row) == ("promoter", "promoter.")
    row = "since ravi advised the company"
    ann = _ann(row, "since ravi advised", "Since Ravi advised", kind="punctuation")
    assert _shown(ann, row) == ("since ravi", "Since Ravi")


def test_a_capital_changed_beside_the_fix_does_not_keep_the_line_in():
    row = "Promoter because his name to nothing in any place"
    ann = _ann(row, row, "promoter because his name is nothing in any place")
    assert _shown(ann, row) == ("to", "is")


def test_a_comma_quoted_on_its_own_is_not_a_word():
    row = "→ Here, corporate veil will be lifted"
    ann = _ann(row, "Here, corporate veil will be lifted", "Here, the corporate veil will be lifted",
               said="Here , corporate veil will be lifted")
    assert _shown(ann, row) == ("corporate", "the corporate")


def test_the_ink_reading_is_placed_on_the_transcript_word():
    # The vision pass quotes the ink ("acti"); the row holds the reader's word.
    row = "who actively controls the affairs"
    ann = _ann(row, row, "who actually controls the affairs", said="who acti controls the affairs")
    assert _shown(ann, row) == ("actively", "actually")


def test_a_slip_the_transcript_spells_right_is_still_corrected():
    # The reader writes what the student meant ("comparison"); the ink says
    # "comparision". Real slips like this were 1,000+ of 4,058 corrections on
    # 73 copies (11-10 to 11-30): never dropped, only trimmed.
    row = "resting. In comparison, the young"
    ann = _ann(row, "In comparison,", "In comparison", said="In comparision")
    assert _shown(ann, row) == ("comparison,", "comparison")
    # One word, nothing shared: drawn exactly as before.
    row = "Q5(a) Doctrine of Ultra Vires."
    ann = _ann(row, "Doctrine", "Doctrine", said="Doctreie")
    assert lf.on_copy(ann, row) is ann


def test_a_real_slip_the_row_carries_is_still_written():
    row = "the boards appoint the chief executive"
    assert _shown(_ann(row, "appoint the chief executive", "appoint a chief executive"), row) == ("the", "a")


def test_changed_words_on_another_row_are_drawn_as_before():
    row = "advised the company on how to structure"
    ann = _ann(row, row, "advised the company on how to structure a project loan.",
               said="advised the company on how to structure of project loan.")
    assert lf.on_copy(ann, row) is ann


def test_nothing_is_written_when_the_missing_words_open_the_next_row():
    row = "fulfills the condition required to be a"
    ann = _ann(row, row, "fulfills the condition required to be a Government company.")
    assert lf.on_copy(ann, row, "Government company, as the State holds") is None
    # Words nobody wrote are still asked for.
    assert _shown(ann, row, "since the State holds 52%") == ("a", "a Government company.")
    # A lone "the" opening the next row is chance, not the student's word.
    row = "and no office in"
    ann = _ann(row, row, "and no office in the")
    assert _shown(ann, row, "• The Boards cannot approve the annual") == ("in", "in the")


def test_unchanged_when_nothing_is_shared_or_the_words_no_longer_fit():
    row = "the poet say that he go"
    ann = _ann(row, "go", "goes")
    assert lf.on_copy(ann, row) is ann
    stale = _ann(row, "he go", "he goes")
    assert lf.on_copy(stale, row + " home") is stale           # five words recorded, six now
    assert lf.on_copy(dict(stale, words=None), row) is not None


def test_scheme_symbol_stays_after_the_trimmed_correction():
    row = "by an alteration in memorandum"
    ann = _ann(row, "alteration in memorandum", "alteration in the memorandum X", symbol="X")
    assert _shown(ann, row) == ("memorandum", "the memorandum X")
    whole = _ann(row, "alteration in memorandum", "# alteration in the memorandum",
                 symbol="#", kind="sentence")
    assert lf.on_copy(whole, row) is whole


def test_a_scheme_mark_is_never_left_off_the_copy():
    # Its deduction is in the marks, so the copy has to show it.
    row = "fulfills the condition required to be a"
    ann = _ann(row, row, "fulfills the condition required to be a Government company. X",
               symbol="X", deduct=0.5)
    out = lf.on_copy(ann, row, "Government company, as the State holds")
    assert out is not None and out["text"].endswith(" X")


def test_hindi_vowel_signs_are_letters_not_marks():
    row = "मेरा माता जी आई"
    assert _shown(_ann(row, "मेरा माता", "मेरी माता"), row) == ("मेरा", "मेरी")
    row = "यह कि बात"
    ann = _ann(row, "कि", "की")
    assert lf.on_copy(ann, row) is ann


def test_the_copy_is_drawn_as_before_when_trimming_fails(monkeypatch):
    rows = ["It is a charter of a company."]
    pdf, layout = _scan(rows)
    ann = _ann(rows[0], rows[0], "It is a charter of the company.")
    verdicts = [{"question_id": "q1", "question_number": 1, "marks_awarded": 2, "max_marks": 3,
                 "feedback": "Good.", "annotations": [ann]}]
    drawn = []
    real = annotator._draw_language

    def spy(page, rect, a, *args, **kwargs):
        drawn.append(a["text"])
        return real(page, rect, a, *args, **kwargs)

    def broken(*_args, **_kwargs):
        raise RuntimeError("boom")

    monkeypatch.setattr(annotator, "_draw_language", spy)
    monkeypatch.setattr(lf, "on_copy", broken)
    assert annotator.build_annotated_pdf(pdf, layout, verdicts)
    assert drawn == ["It is a charter of the company."]


# ---- on the drawn copy ----------------------------------------------------

def _scan(lines_text):
    src = fitz.open()
    page = src.new_page(width=595, height=842)
    lines, y = [], 120
    for i, text in enumerate(lines_text):
        page.insert_text((48, y), text, fontsize=13, color=(0.1, 0.15, 0.5))
        lines.append({"line_id": f"L{i}", "text": text, "box": [92, (y - 13) * 2, 700, 34]})
        y += 60
    pix = page.get_pixmap(dpi=144)
    scan = fitz.open()
    scan.new_page(width=595, height=842).insert_image(fitz.Rect(0, 0, 595, 842), pixmap=pix)
    return scan.tobytes(), {"pages": [{"page_id": "P1", "width": 1190, "height": 1684, "lines": lines}]}


def test_the_copy_gets_only_the_changed_words(monkeypatch):
    rows = ["fulfills the condition required to be a", "Government company, as the State holds",
            "It is a charter of a company."]
    pdf, layout = _scan(rows)
    twice = _ann(rows[0], rows[0], "fulfills the condition required to be a Government company.")
    padded = dict(_ann(rows[2], rows[2], "It is a charter of the company."), target="L2")
    verdicts = [{"question_id": "q1", "question_number": 1, "marks_awarded": 2, "max_marks": 3,
                 "feedback": "Good.", "annotations": [{"target": "L1", "style": "tick"}, twice, padded]}]
    drawn = []
    real = annotator._draw_language

    def spy(page, rect, ann, *args, **kwargs):
        drawn.append((ann["anchor_text"], ann["text"]))
        return real(page, rect, ann, *args, **kwargs)

    monkeypatch.setattr(annotator, "_draw_language", spy)
    annotator.build_annotated_pdf(pdf, layout, verdicts)
    assert drawn == [("a", "the")]
    drawn.clear()
    out = annotator.build_annotated_pdf(pdf, layout, verdicts, comment_placement="OUTSIDE")
    panel = fitz.open(stream=out, filetype="pdf")[0]
    text = " ".join(panel.get_text("text", clip=fitz.Rect(595, 0, panel.rect.width,
                                                          panel.rect.height)).split())
    # The panel is a list: it keeps the whole quote.
    assert "It is a charter of a company. -> It is a charter of the company." in text
    assert "Government company." not in text
    assert drawn == [("a", "the")]
