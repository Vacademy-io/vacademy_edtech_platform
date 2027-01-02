"""A remark is sized to the page it is written on (Circles copy, 2026-12-16: remarks a third the size
of the handwriting beside them)."""
import types

from app.services.copy_check import annotator


def _page(width):
    return types.SimpleNamespace(rect=types.SimpleNamespace(width=width), number=0)


def test_a_remark_on_an_a4_page_is_sized_as_before(monkeypatch):
    monkeypatch.setattr(annotator, "_handwriting_fontfile", lambda: None)
    _, size, _ = annotator._pen(_page(595.0))
    assert size == annotator._NOTE_FONTSIZE


def test_a_remark_on_a_phone_photo_page_grows_with_the_page(monkeypatch):
    monkeypatch.setattr(annotator, "_handwriting_fontfile", lambda: None)
    _, a4, _ = annotator._pen(_page(595.0))
    _, big, _ = annotator._pen(_page(1500.0))
    assert big > a4 * 1.8
    assert big < a4 * annotator._page_k(_page(1500.0))     # slower than the marks


def test_remarks_on_a_phone_photo_page_are_a_little_bigger_than_the_first_version(monkeypatch):
    monkeypatch.setattr(annotator, "_handwriting_fontfile", lambda: None)
    page = _page(1500.0)
    _, size, _ = annotator._pen(page)
    assert 18.5 <= size <= 22.0                                   # was ~17; A4 stays 8.5
    a4 = _page(595.0)
    assert annotator._pen(a4)[1] == annotator._NOTE_FONTSIZE
