"""Exact sections for companion lessons: a topic teaches its own pages only."""
from app.services.kb_companion.sections import approved_figures, curate_figures, section_chunks, slice_section

TEXT = ("CHAPTER OUTLINE\nHealth Factors\nGerm Theory\nMaslow's Needs\n"
        "HEALTH FACTORS\nHeredity and environment shape health every day.\n"
        "Germ Theory (Fig. 1.2)\nOne agent causes one disease, people believed. "
        "MASLOW’S NEEDS\nFood, safety, love, esteem, growth are needs.\nSUMMARY\nAnswer key a b c d.")
HEADS = ["Health Factors", "Germ Theory", "Maslow's Needs"]


def _chunks(size=90, overlap=30):
    out, i = [], 0
    while i < len(TEXT):
        out.append({"chunk_id": f"c{len(out)}", "content_text": TEXT[i:i + size], "page_start": 1, "page_end": 1})
        i += size - overlap
    return out


def _text(title, end="Summary"):
    return "".join(c["content_text"] for c in slice_section(_chunks(), HEADS, title, end))


def test_each_section_holds_its_own_text_only():
    factors, germ, maslow = (_text(h) for h in HEADS)
    assert "Heredity" in factors and "agent" not in factors and "OUTLINE" not in factors
    assert "agent" in germ and "Heredity" not in germ and "Food" not in germ
    assert "Food" in maslow and "Answer key" not in maslow


def test_overlap_between_chunks_is_not_repeated():
    assert _text("Health Factors").count("Heredity") == 1


def test_unplaced_or_out_of_order_headings_fall_back():
    assert slice_section(_chunks(), [*HEADS, "Not Printed"], "Germ Theory") is None
    assert slice_section(_chunks(), HEADS[::-1], "Germ Theory") is None
    assert slice_section(_chunks(), HEADS, "Other") is None


class _Repo:
    def __init__(self, meta):
        self.meta = meta

    def get_source(self, *_):
        return {"meta": self.meta}

    def get_chunks_for_pages(self, **_):
        return _chunks()


def test_only_chapters_that_opt_in_change():
    kb, node = {"id": "k", "institute_id": "i"}, {"level": "subtopic", "source_id": "s", "title": "Germ Theory"}
    assert section_chunks(_Repo({"headings_manual": HEADS}), kb, node) is None
    assert section_chunks(_Repo({"headings_manual": HEADS, "lesson_sections": {"end": "Summary"}}), kb, node)
    assert section_chunks(_Repo({}), kb, {"level": "topic", "source_id": "s"}) is None


def test_a_heading_glued_to_a_sentence_counts_only_in_capitals():
    body = "Alpha Part\nText one ends here. BETA PART\nText two. Alpha Part\nmore two.\n"
    got = slice_section([{"chunk_id": "c", "content_text": body}], ["Alpha Part", "Beta Part"], "Beta Part")
    assert got[0]["content_text"].startswith("BETA PART") and "more two" in got[0]["content_text"]


def test_text_read_out_of_order_is_given_back_to_its_section():
    body = "Alpha\nabout alpha. 2. Safety needs text. Fig. 1 end of alpha.\nBeta\n1. Food needs.\nGamma\nlast."
    moved = [{"from": "2. Safety", "to": "Fig. 1", "section": "Beta"}]
    args = ([{"chunk_id": "c", "content_text": body}], ["Alpha", "Beta", "Gamma"])
    alpha, beta = (slice_section(*args, h, moved=moved)[0] for h in ("Alpha", "Beta"))
    assert "Safety" not in alpha["content_text"] and "end of alpha" in alpha["content_text"]
    assert "Safety" in beta["content_text"] and "Food" in beta["content_text"]
    assert "Safety" not in slice_section(*args, "Gamma", moved=moved)[0]["content_text"]


def test_rev_changes_only_the_version_mark():
    a, b = (slice_section(_chunks(), HEADS, "Germ Theory", "Summary", rev=r) for r in (None, 2))
    assert [c["content_text"] for c in a] == [c["content_text"] for c in b]
    assert a[0]["clip"] != b[0]["clip"]


def test_only_approved_figures_are_used_with_their_own_captions():
    listed = {"f1": {"caption": "Fig. 1.2: Germ theory", "section": "Germ Theory"}}
    repo = _Repo({"headings_manual": HEADS, "lesson_sections": {"end": "Summary", "figures": listed}})
    kb = {"id": "k", "institute_id": "i"}
    ids = {h: [f for c in section_chunks(repo, kb, {"level": "subtopic", "source_id": "s", "title": h})
               for f in c["figure_ids"]] for h in HEADS}
    assert ids == {"Health Factors": [], "Germ Theory": ["f1"], "Maslow's Needs": []}
    raw = [{"id": "f1", "caption": "wrong"}, {"id": "banner", "caption": "Add Ons"}]
    got = curate_figures(raw, approved_figures(repo, "i", "s"))
    assert [(f["id"], f["caption"]) for f in got] == [("f1", "Fig. 1.2: Germ theory")]
    assert curate_figures(raw, approved_figures(_Repo({}), "i", "s")) == raw
