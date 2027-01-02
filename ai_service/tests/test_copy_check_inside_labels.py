"""The inside copy names questions by the numbers printed on the paper, only when
they differ from the running ones and every question is named once."""
from app.services.copy_check import annotator as a


def _v(qid, number):
    return {"question_id": qid, "question_number": number}


def test_remarks_name_the_question_by_the_number_printed_on_the_paper():
    vs = [_v("a", 3), _v("b", 21), _v("c", 22)]
    a._Q_LABELS[0] = a._label_names({"a": "3", "b": "Q4(a)", "c": ""}, vs)
    try:
        assert a._qname(3) == "Q3"
        assert a._qname(21) == "Q4(a)"
        assert a._qname(22) == "Q22"          # no printed number: the running one
        assert a._qname(99) == "Q99"
    finally:
        a._Q_LABELS[0] = None
    assert a._qname(21) == "Q21"


def test_labels_go_only_when_they_differ_and_name_each_question_once():
    vs = [_v("a", 1), _v("b", 2), _v("c", 3)]
    assert a.numbered_otherwise({"a": "1", "b": "2", "c": "3"}, vs) is None          # the running numbers
    assert a.numbered_otherwise({"a": "1", "b": "Q1(a)", "c": ""}, vs) == {"a": "1", "b": "Q1(a)", "c": ""}
    # Section A 1-2 and Section B 1: two questions would both read "Q1".
    assert a.numbered_otherwise({"a": "1", "b": "2", "c": "1"}, vs) is None
    # A blank label keeps the running number, which may clash with a printed one.
    assert a.numbered_otherwise({"a": "3", "b": "Q2(b)", "c": ""}, vs) is None
    assert a.numbered_otherwise(None, vs) is None and a.numbered_otherwise({}, vs) is None


def test_section_a_numbers_are_written_as_printed_when_q_would_clash_with_section_b():
    vs = [_v("a", 1), _v("b", 2), _v("c", 3), _v("d", 4)]
    names = a._label_names({"a": "1", "b": "2", "c": "Q1", "d": "Q2"}, vs)
    assert names == {"1": "1", "2": "2", "3": "Q1", "4": "Q2"}


def test_a_bracketed_label_still_reads_as_a_question():
    vs = [_v("a", 4)]
    a._Q_LABELS[0] = a._label_names({"a": "(a)"}, vs)
    try:
        assert a._qname(4) == "Q(a)"
    finally:
        a._Q_LABELS[0] = None


def test_a_label_that_is_not_a_printed_number_keeps_the_running_numbers():
    vs = [_v("a", 1), _v("b", 2)]
    assert a._label_names({"a": "Q1(a)", "b": "Q23 (Section D, printed as 23; should be 34)"}, vs) is None
    assert a._label_names({"a": "Q1(a)", "b": "Q10 A"}, vs) is None
    assert a._label_names({"a": "Q1(a)", "b": "Q5.C(II)"}, vs) == {"1": "Q1(a)", "2": "Q5.C(II)"}
