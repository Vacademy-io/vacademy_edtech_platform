"""Digitise a question-paper PDF into gradable questions.

The offline-exam flow (a client's daily use) attaches the paper as a PDF
in the test description; learners download it, solve on paper and upload a scan.
The assessment behind it has one placeholder question ("Upload your answer
sheet.") carrying every mark, so the AI checker — which grades question by
question — has nothing to grade against.

This module turns that attached PDF into the assessment's real questions:

    fetch(pdf_url) → validate → MathPix HTML → LLM extraction (verbatim,
    with marks) → assessment-builder DTOs with a marking rubric each

Rules that matter here and not in the generic PDF→questions tool:
  * Every printed question is kept, in order, with ITS marks — the checker's
    maximum per question comes from here.
  * Nothing is invented as fact: an answer the paper does not print is marked
    `answer_source: "model"` so the teacher is told to verify it.
  * The charge is per page + a flat base, and only when questions come back.
"""
from __future__ import annotations

import asyncio
import copy
import io
import json
import logging
import re
from dataclasses import dataclass, field
from typing import Any, Dict, List, Optional, Sequence, Set, Tuple
from urllib.parse import unquote, urlparse

import httpx

from ..utils.html_tags import HtmlTagProtector
from . import llm_json, paper_numbering, pdf_questions_service
from .question_format import format_questions

logger = logging.getLogger(__name__)

TOOL_KEY = "paper_digitise"
MAX_PDF_BYTES = 25 * 1024 * 1024
MAX_PAGES = 30
# Paper + separate answer key + marking scheme together.
MAX_TOTAL_PAGES = 60
MAX_ROUNDS = 4  # continuation calls for long papers
DOWNLOAD_TIMEOUT_SECONDS = 45.0
SOURCE_TYPE = "QUESTION_PAPER_PDF"
ANSWER_TYPES_WITH_KEY = ("MCQS", "MCQM", "TRUE_FALSE", "ONE_WORD", "NUMERIC")


class PaperPdfError(ValueError):
    """The PDF cannot be digitised for a reason the teacher can act on."""


# ---------------------------------------------------------------------------
# 1. Fetch + validate
# ---------------------------------------------------------------------------

@dataclass
class PaperPdf:
    url: str
    file_name: str
    content: bytes
    pages: int

    @property
    def size_bytes(self) -> int:
        return len(self.content)


def file_name_from_url(url: str) -> str:
    """Last path segment, decoded; never empty."""
    path = urlparse(url).path or ""
    last = path.rsplit("/", 1)[-1]
    try:
        last = unquote(last)
    except Exception:  # noqa: BLE001
        pass
    return last or "question-paper.pdf"


def _count_pages(content: bytes) -> int:
    """Page count via PyMuPDF; raises PaperPdfError for encrypted/unreadable files."""
    try:
        import fitz  # PyMuPDF
    except Exception as exc:  # noqa: BLE001 — the image always has it; tests may not
        raise RuntimeError("PyMuPDF is not available") from exc
    try:
        doc = fitz.open(stream=io.BytesIO(content), filetype="pdf")
    except Exception as exc:  # noqa: BLE001
        raise PaperPdfError("This file is not a readable PDF.") from exc
    try:
        if doc.is_encrypted and not doc.authenticate(""):
            raise PaperPdfError("This PDF is password-protected. Attach an unlocked copy.")
        return int(doc.page_count)
    finally:
        doc.close()


QUESTION_PAPER = "question paper"


async def fetch_paper_pdf(url: str, label: str = QUESTION_PAPER) -> PaperPdf:
    """Download the attached paper and make sure it is something we can read.

    Every failure is a PaperPdfError with a sentence the teacher can act on —
    the description editor accepts any file, so DOCX, images and dead links all
    arrive here. `label` names the document in those sentences ("answer key",
    "marking scheme"); the question paper's wording is unchanged.
    """
    parsed = urlparse(url or "")
    if parsed.scheme not in ("http", "https") or not parsed.netloc:
        raise PaperPdfError(f"The {label} link is not a valid web address.")

    try:
        async with httpx.AsyncClient(timeout=DOWNLOAD_TIMEOUT_SECONDS, follow_redirects=True) as client:
            async with client.stream("GET", url) as resp:
                if resp.status_code >= 400:
                    raise PaperPdfError(
                        f"Could not download the {label} (HTTP {resp.status_code}). "
                        "Re-attach it and try again."
                        if label != QUESTION_PAPER else
                        f"Could not download the question paper (HTTP {resp.status_code}). "
                        "Re-attach it in the description and try again."
                    )
                declared = int(resp.headers.get("content-length") or 0)
                if declared > MAX_PDF_BYTES:
                    raise PaperPdfError(
                        f"The {label} is {declared / (1024 * 1024):.0f} MB; "
                        f"the limit is {MAX_PDF_BYTES // (1024 * 1024)} MB."
                    )
                chunks: List[bytes] = []
                total = 0
                async for chunk in resp.aiter_bytes():
                    total += len(chunk)
                    if total > MAX_PDF_BYTES:
                        raise PaperPdfError(
                            f"The {label} is larger than {MAX_PDF_BYTES // (1024 * 1024)} MB."
                        )
                    chunks.append(chunk)
                content = b"".join(chunks)
                content_type = (resp.headers.get("content-type") or "").split(";")[0].strip().lower()
    except PaperPdfError:
        raise
    except httpx.HTTPError as exc:
        raise PaperPdfError(
            f"Could not download the {label}. Check that the attachment opens in a browser."
        ) from exc

    if not content:
        raise PaperPdfError(f"The {label} file is empty.")
    if not content.startswith(b"%PDF") and content_type != "application/pdf":
        raise PaperPdfError(
            "Only PDF question papers can be digitised. Export the paper as a PDF and attach that."
            if label == QUESTION_PAPER else
            f"The {label} must be a PDF. Export it as a PDF and upload that."
        )

    pages = await asyncio.to_thread(_count_pages, content)
    if pages <= 0:
        raise PaperPdfError("This PDF has no pages.")
    if pages > MAX_PAGES:
        raise PaperPdfError(
            f"This PDF has {pages} pages; a {label} of up to {MAX_PAGES} pages can be digitised."
        )
    return PaperPdf(url=url, file_name=file_name_from_url(url), content=content, pages=pages)


# ---------------------------------------------------------------------------
# 2. Extraction prompt
# ---------------------------------------------------------------------------

_PROMPT = """You are digitising a printed QUESTION PAPER so that students' handwritten answers can be marked question by question.

The paper, converted from PDF to HTML:
<paper>
{paper_html}
</paper>
{documents}
{continuation}

Extract EVERY question exactly as printed, in order. Return ONLY this JSON:
{{
  "title": "string",                       // the paper's own title, e.g. "Half Yearly Mock — Class 7 Social Science"
  "total_marks": number | null,            // the maximum marks the paper states ("MM: 40", "M.M. 40", "Max. Marks 40", "Maximum Marks: 40", "Full Marks 40"), else null
  "duration_minutes": number | null,       // the time allowed the paper states, else null
  "sections": [ {{ "name": "Section A", "instruction": "string", "marks_each": number | null, "question_count": number | null, "total_marks": number | null, "attempt": number | null }} ],
  "choice_groups": [ {{ "question_numbers": ["11(i)", "11(ii)", "11(iii)"], "section": "Section D" | null, "attempt": number }} ],   // a choice printed on ONE question inside a section (rule 10); [] when there is none
  "questions": [
    {{
      "question_number": "1",              // as printed: "1", "2(a)", "Q7"
      "section": "Section A" | null,
      "marks": number | null,              // this question's marks, see rules
      "marks_source": "printed" | "section" | "none",
      "question": {{ "type": "HTML", "content": "string" }},   // verbatim; keep <img> and DS_TAG comments
      "options": [ {{ "type": "HTML", "preview_id": "1", "content": "string" }} ],   // MCQS/MCQM only, preview_id "1".."n"
      "correct_options": ["1"],            // MCQS/MCQM/TRUE_FALSE only
      "ans": "string",                     // ONE_WORD/NUMERIC/LONG_ANSWER expected answer
      "answer_source": "paper" | "model" | "none",
      "marking_points": ["string"],        // 2-5 points a full-mark answer must contain (LONG_ANSWER/ONE_WORD), else []
      "marking_alternatives": [ {{ "marking_points": ["string"], "marking_point_marks": [number] }} ],   // ONLY for an "Either ... OR ..." question: one entry per alternative, with that alternative's own points (and its own per-point marks when a marking scheme gives them); otherwise []
      "question_type": "MCQS" | "MCQM" | "TRUE_FALSE" | "ONE_WORD" | "NUMERIC" | "LONG_ANSWER",
      "tags": ["topic"],
      "level": "easy" | "medium" | "hard"
    }}
  ],
  "notes": ["string"],                     // anything a teacher must check: unreadable text, guessed marks, OR-choices
  "is_process_completed": true | false     // false ONLY if you had to stop before the last printed question
}}

Rules:
1. Verbatim. Copy the wording, numbers, units and sub-parts as printed. Do not paraphrase, merge, split or "improve" questions. Instructions, headers, section titles and the marking-scheme lines are NOT questions. A numbered list of instructions above the first question is not a question either, and its numbers do not count: question_number is the question's own printed number.
2. Sub-parts. "3 (a)…(b)…" printed with ONE mark figure is ONE question containing both parts. Sub-parts printed with their OWN marks are separate questions numbered "3(a)", "3(b)".
3. "OR" choices. Keep both alternatives inside ONE question, prefixed "Either … OR …", and add a note. Give each alternative's marking points in "marking_alternatives" (one entry per alternative, in the order printed); never mix the points of different alternatives into one list. "marking_points" then repeats the first alternative's points.
4. Marks. Use the figure printed next to the question ("[5]", "(2 marks)", "2M"). If none, use the section's "each carries N marks" and set marks_source "section". Instructions such as "Part A contains 20 questions, 5 marks each; Part B contains 10 questions, 10 marks each" set each part's size and marks: the first 20 questions in print order are Part A and the next 10 are Part B, even when a part has no heading of its own. A section header written as "(8 × 1 = 8 Marks)", "8 questions × 1 mark" or "5 x 2 = 10" means COUNT × MARKS-EACH = TOTAL: marks_each is the SECOND number (1, 1, 2 here), never the count and never the total. A block printed as ONE numbered question but made of several scored items (match-the-following pairs, a set of fill-in-the-blanks, "4 × 1") carries the SUM of its items' marks. If nothing is printed anywhere, marks = null and marks_source "none" — never guess a number.
5. Answers. If the paper prints an answer key, use it and set answer_source "paper". Otherwise, for MCQS/MCQM/TRUE_FALSE/ONE_WORD/NUMERIC give your best answer with answer_source "model" (the teacher will verify). For LONG_ANSWER leave ans empty unless printed, but ALWAYS fill marking_points with what a full-mark answer must contain.
6. Types. Single correct option → MCQS; "choose all that apply" → MCQM; true/false → TRUE_FALSE; a numeric result → NUMERIC; a word/phrase → ONE_WORD; everything else (explain, describe, prove, draw, solve with steps) → LONG_ANSWER. For TRUE_FALSE always give options [{{"preview_id":"1","content":"True"}},{{"preview_id":"2","content":"False"}}] and correct_options ["1"] or ["2"]. If an answer cannot be determined (a table or figure is missing), leave it empty and set answer_source "none" — never write "model" for an empty answer.
7. Keep every <img …> tag and every <!--DS_TAG:…--> comment exactly where it appears in the source. A DS_TAG comment is a figure the teacher can see and you cannot: do not report it as missing; say in a note that the answer needs the figure.
8. If the numbering restarts inside a section (a second passage or part printed 1, 2, 3… again), give that block its own section name — the printed heading if there is one ("Passage II", "Part B"), else "<Section> · Block 2" — so no two questions share the same section AND number. Questions starting at 1 after a numbered instructions list are not a restart, and a new page is not a section: a block belongs to the part the paper's instructions and headings put it in, and never takes the marks of a part printed after it.
9. Valid JSON only. No markdown fences, no commentary outside the JSON.
10. Internal choice. When a section lets the student answer only SOME of its questions ("Answer any FOUR of the following", "Attempt any 4", "Do any two", "any 3 out of 5"), set that section's "attempt" to how many must be answered (4 here) - in the field, not only in a note - and still list EVERY printed question of the section. A header such as "(4 × 3M = 12)" on such a section means attempt 4, marks_each 3, total_marks 12 (the total counts only the attempted questions; question_count is then the number to attempt, 4, not the number printed). "attempt" is null when every question of the section must be answered. An "Either … OR …" inside one question is rule 3, not this.
    When the choice is printed on ONE question whose parts are listed as separate questions, and the rest of its section is compulsory ("10. Answer any TWO of the three extracts (a), (b), (c)", "11. Answer any FIVE of the following six questions"), leave the section's "attempt" null and add one "choice_groups" entry for that question: the question_number of each of its parts exactly as you wrote them in "questions", its section, and "attempt" = how many parts must be answered (2, 5). Each part keeps its own marks; a header such as "(5 × 2 = 10)" on it counts only the answered parts. A part belongs to at most one entry.
"""

_CONTINUATION = (
    "You have ALREADY returned questions {done}. Continue from the next printed question "
    "after those; do not repeat any of them. Return the same JSON shape (title/sections may be empty)."
)


# The teacher can upload the answer key and the marking scheme as their own PDFs
# (or one PDF holding both). They are read alongside the paper - never as
# questions - and win over anything the model would otherwise work out itself.
_ANSWER_KEY_BLOCK = """
The institute's ANSWER KEY for this paper, converted from PDF to HTML. It is NOT part of the paper: never take a question from it.
<answer_key>
{html}
</answer_key>
"""

_MARKING_SCHEME_BLOCK = """
The institute's MARKING SCHEME for this paper, converted from PDF to HTML. It is NOT part of the paper: never take a question from it.
<marking_scheme>
{html}
</marking_scheme>
"""

_KEY_AND_SCHEME_BLOCK = """
The institute's ANSWER KEY AND MARKING SCHEME for this paper (one document), converted from PDF to HTML. It is NOT part of the paper: never take a question from it.
<answer_key_and_marking_scheme>
{html}
</answer_key_and_marking_scheme>
"""

_DOCUMENT_RULES = """
Rules for the document(s) above (they override rules 4 and 5 where they apply):
A. Match every entry to its question by the printed question number (and section, when numbering restarts). An entry with no matching question is ignored; never create a question from it.
B. Answers. When the document gives a question's answer, use it - for MCQS/MCQM/TRUE_FALSE as correct_options (map the printed letter/number or option text to the option's preview_id), otherwise as ans - and set answer_source "paper". Only a question it does not cover falls back to rule 5.
C. Marks. When the paper prints no marks for a question but the marking scheme does, use the scheme's figure and set marks_source "scheme". When both print a figure, the paper's figure stays.
D. Marking points. When the marking scheme lists value points or steps for a question, copy them as that question's marking_points (one point or step each, in order, short and verbatim) and add "marking_point_marks": [numbers], the marks the scheme gives each point, same order and length as marking_points (leave it [] when the scheme gives no per-point marks). Exactly one number per point: when the scheme gives one figure for several points together ("the three categories - 2 marks"), write them as ONE point; when it gives two figures inside one step ("EOQ 1.5, orders per year 0.5"), write two points. When the question asks for "any N" of several acceptable points, list every acceptable point and give each the marks one of them earns. These replace the points you would otherwise write. For an "Either ... OR ..." question put each alternative's points and marks in its own "marking_alternatives" entry (rule 3).
"""


def _documents_block(answer_key_html: Optional[str], marking_scheme_html: Optional[str]) -> str:
    """The extra documents and their rules; "" when there are none (prompt unchanged)."""
    key = (answer_key_html or "").strip()
    scheme = (marking_scheme_html or "").strip()
    if not key and not scheme:
        return ""
    if key and scheme and key == scheme:
        parts = [_KEY_AND_SCHEME_BLOCK.format(html=key)]
    else:
        parts = []
        if key:
            parts.append(_ANSWER_KEY_BLOCK.format(html=key))
        if scheme:
            parts.append(_MARKING_SCHEME_BLOCK.format(html=scheme))
    return "".join(parts) + _DOCUMENT_RULES


def _build_prompt(
    paper_html: str,
    already: Sequence[str],
    answer_key_html: Optional[str] = None,
    marking_scheme_html: Optional[str] = None,
) -> str:
    continuation = _CONTINUATION.format(done=", ".join(already)) if already else ""
    return _PROMPT.format(
        paper_html=paper_html,
        documents=_documents_block(answer_key_html, marking_scheme_html),
        continuation=continuation,
    )


# ---------------------------------------------------------------------------
# 3. Post-processing
# ---------------------------------------------------------------------------

@dataclass
class DigitisedPaper:
    title: str
    total_marks: Optional[float]
    duration_minutes: Optional[int]
    sections: List[Dict[str, Any]]
    raw_questions: List[Dict[str, Any]]
    questions: List[Dict[str, Any]]  # assessment-builder DTOs
    warnings: List[str] = field(default_factory=list)
    # Internal choice ("answer any 4 of 5"), positions in `questions` order.
    choice_groups: List[Dict[str, Any]] = field(default_factory=list)
    model: str = ""
    prompt_tokens: int = 0
    completion_tokens: int = 0
    rounds: int = 0

    @property
    def marks_total(self) -> float:
        return round(sum(float(q.get("marks") or 0) for q in self.raw_questions), 2)

    @property
    def paper_total(self) -> float:
        """The paper's maximum, internal choice applied (marks_total when there is none)."""
        return paper_total(self.raw_questions, self.choice_groups)

    def to_dict(self) -> Dict[str, Any]:
        return {
            "title": self.title,
            "total_marks": self.total_marks,
            "duration_minutes": self.duration_minutes,
            "sections": self.sections,
            "questions": self.questions,
            "raw_questions": self.raw_questions,
            "warnings": self.warnings,
            "choice_groups": self.choice_groups,
            "paper_total": self.paper_total,
            "model": self.model,
            "prompt_tokens": self.prompt_tokens,
            "completion_tokens": self.completion_tokens,
        }


def _num(value: Any) -> Optional[float]:
    if value is None or value == "":
        return None
    try:
        out = float(value)
    except (TypeError, ValueError):
        match = re.search(r"\d+(?:\.\d+)?", str(value))
        if not match:
            return None
        out = float(match.group(0))
    return out if out > 0 else None


def _section_marks_each(section: Dict[str, Any]) -> Optional[float]:
    """Marks per question for a section, cross-checked against its count and total.

    "(8 × 1 = 8 Marks)" was read as marks_each 8 on the first real paper — eight
    one-mark tense items became 8/8 each. When the header gives a count and a
    total, total ÷ count is the truth and wins over whatever the model wrote.
    """
    each = _num(section.get("marks_each"))
    count = _num(section.get("question_count"))
    total = _num(section.get("total_marks"))
    # "Answer any FOUR (4 × 3M = 12)": the header's count is how many are
    # answered, not how many are printed - 12 ÷ 5 printed would make every
    # question 2.4.
    attempt = _attempt(section.get("attempt"))
    if attempt:
        count = float(attempt)
    if count and total:
        derived = total / count
        if derived > 0 and (each is None or abs(each * count - total) > 1e-6):
            return round(derived, 2)
    return each


def _attempt(value: Any) -> Optional[int]:
    """How many of a section's questions are answered ("any FOUR" -> 4); None = all."""
    n = _num(value)
    return int(n) if n and float(n).is_integer() and n >= 1 else None


# Extra answers in a choice group: the best-marked ones count. The teacher can
# switch a group to "first" (answer order) when the paper is set that way.
DEFAULT_CHOICE_POLICY = "best"


def choice_groups_for(raw_questions: List[Dict[str, Any]],
                      sections: List[Dict[str, Any]],
                      blocks: Sequence[Dict[str, Any]] = (),
                      unit_sections: Optional[Set[str]] = None) -> List[Dict[str, Any]]:
    """The paper's internal choices: per section with an "attempt", the positions
    (in `raw_questions` order) of its questions and how many of them count.

    A section whose attempt is not below its number of questions is not a
    choice at all (every question is answered) and is left out, so a model
    that writes attempt = 5 on a five-question section changes nothing.

    `blocks` are choices printed on one question inside a section ("11. Answer
    any FIVE of the following six"), as `_resolve_blocks` returns them. They
    follow the section groups; a block that shares a question with an earlier
    group, or no longer offers a choice among the questions here, is left out.

    A section group gets "units" (whole questions read as parts, see
    `_section_units`) only when its name is in `unit_sections` (lowercase);
    None = wherever the parts allow it.
    """
    groups: List[Dict[str, Any]] = []
    for section in sections:
        attempt = _attempt(section.get("attempt"))
        name = str(section.get("name") or "").strip()
        if not attempt or not name:
            continue
        members = [i for i, q in enumerate(raw_questions)
                   if str(q.get("section") or "").strip().lower() == name.lower()]
        if attempt >= len(members):
            continue
        group = {"label": name, "question_indexes": members,
                 "question_numbers": [str(raw_questions[i].get("question_number") or "") for i in members],
                 "attempt": attempt, "policy": DEFAULT_CHOICE_POLICY}
        units = _section_units(raw_questions, members, attempt)
        if units and (unit_sections is None or name.lower() in unit_sections):
            group["units"] = units
        groups.append(group)
    taken = {i for g in groups for i in g["question_indexes"]}
    position = {id(q): i for i, q in enumerate(raw_questions)}
    for block in blocks:
        # By identity: the same question objects are handed on to the questions kept.
        members = [position[id(q)] for q in block["members"] if id(q) in position]
        if block["attempt"] >= len(members) or taken.intersection(members):
            continue
        taken.update(members)
        groups.append({"label": block["label"], "question_indexes": members,
                       "question_numbers": [str(raw_questions[i].get("question_number") or "") for i in members],
                       "attempt": block["attempt"], "policy": DEFAULT_CHOICE_POLICY})
    return groups


def _section_units(raw_questions: List[Dict[str, Any]], members: List[int],
                   attempt: int) -> Optional[List[List[int]]]:
    """A section's "attempt any N" counts whole questions. When its questions
    were read as parts ("3(i)", "3(ii)", "3(iii)", "4(i)" ...), the parts of one
    printed question form one unit, so "attempt any FOUR" of Q3-Q8 keeps four
    questions with all their parts, not the four best parts (56 on an 80-mark
    ICSE paper). Positions grouped by question, in paper order; None when every
    question stands alone, a part has no question number, or the section has
    no more questions than it lets the student answer (then the parts are
    what the student picks from)."""
    parents: List[str] = []
    by_parent: Dict[str, List[int]] = {}
    for i in members:
        parent = _parent_number(raw_questions[i].get("question_number"))
        if parent is None:
            return None
        if parent not in by_parent:
            parents.append(parent)
            by_parent[parent] = []
        by_parent[parent].append(i)
    if len(parents) == len(members) or attempt >= len(parents):
        return None
    # "4" beside "4b" is two questions (a misread number, an OR alternative), not
    # one question in parts: real parts all carry their part ("4(a)", "4(b)").
    for parent, indexes in by_parent.items():
        if len(indexes) > 1 and any(_number_key(raw_questions[i].get("question_number")) == parent
                                    for i in indexes):
            return None
    return [by_parent[p] for p in parents]


def _unit_sections_that_fit(raw_questions: List[Dict[str, Any]], sections: List[Dict[str, Any]],
                            blocks: Sequence[Dict[str, Any]], target: Optional[float]) -> Set[str]:
    """The sections (lowercase names) whose "attempt any N" is read as whole
    questions. With the paper's maximum known, a section keeps its units unless
    counting its parts one by one comes strictly closer to that maximum: parts
    that are really alternatives ("36(a) OR 36(b)") would otherwise be added up."""
    names = {str(g["label"]).lower() for g in choice_groups_for(raw_questions, sections, blocks) if g.get("units")}
    if not names or not target:
        return names
    filled = copy.deepcopy(raw_questions)
    reconcile_marks(filled, sections, target, None)
    with_units = paper_total(filled, choice_groups_for(raw_questions, sections, blocks, names))
    keep: Set[str] = set()
    for name in names:
        without = paper_total(filled, choice_groups_for(raw_questions, sections, blocks, names - {name}))
        if abs(without - target) < abs(with_units - target):
            continue
        keep.add(name)
    return keep


def _number_key(value: Any) -> str:
    """A printed question number compared loosely: "Q 11 (ii)" is "11(ii)"."""
    return re.sub(r"^q\.?", "", re.sub(r"\s+", "", str(value or "")).lower())


def _parent_number(value: Any) -> Optional[str]:
    """The question a part belongs to: "11(ii)" -> "11", "Q10b" -> "10"; None when unnumbered."""
    m = re.match(r"(\d{1,3})", _number_key(value))
    return str(int(m.group(1))) if m else None


def _model_blocks(rounds: Sequence[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """The model's choices printed on one question ({"question_numbers", "section",
    "attempt"}). A question cut by a continuation round comes back as two entries
    with the same question, section and count; they are joined."""
    blocks: List[Dict[str, Any]] = []
    for data in rounds:
        entries = data.get("choice_groups")
        for entry in entries if isinstance(entries, list) else []:
            if not isinstance(entry, dict):
                continue
            numbers = entry.get("question_numbers")
            numbers = [numbers] if isinstance(numbers, (str, int)) else numbers
            numbers = [str(n).strip() for n in numbers if str(n or "").strip()] if isinstance(numbers, list) else []
            attempt = _attempt(entry.get("attempt"))
            if not numbers or not attempt:
                continue
            section = str(entry.get("section") or "").strip()
            parent = _parent_number(numbers[0])
            same = next((b for b in blocks if parent is not None and b["attempt"] == attempt
                         and b["section"].lower() == section.lower()
                         and _parent_number(b["question_numbers"][0]) == parent), None)
            if same is None:
                blocks.append({"question_numbers": numbers, "section": section, "attempt": attempt})
                continue
            known = {_number_key(n) for n in same["question_numbers"]}
            same["question_numbers"] += [n for n in numbers if _number_key(n) not in known]
    return blocks


def _declared_blocks(raw_questions: List[Dict[str, Any]],
                     declared: Sequence[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """The choices the paper prints on a question ("11. Answer any FIVE of the
    following six", paper_numbering.declared_choices) whose parts were read as
    exactly that many questions of one section."""
    blocks: List[Dict[str, Any]] = []
    for row in declared:
        members = [q for q in raw_questions
                   if _parent_number(q.get("question_number")) == row["number"]
                   and _number_key(q.get("question_number")) != row["number"]]
        sections = {str(q.get("section") or "").strip().lower() for q in members}
        if len(members) != row["of"] or len(sections) != 1:
            continue
        blocks.append({"question_numbers": [str(q.get("question_number")) for q in members],
                       "section": str(members[0].get("section") or "").strip(), "attempt": row["attempt"]})
    return blocks


def _resolve_blocks(raw_questions: List[Dict[str, Any]], blocks: Sequence[Dict[str, Any]],
                    taken: Sequence[Dict[str, Any]] = (),
                    labels: Sequence[str] = ()) -> List[Dict[str, Any]]:
    """[{"label", "members", "attempt"}]: the blocks whose every number names
    exactly one question (the block's section decides a number printed in two
    sections), that still offer a choice, and share no question with `taken` or
    with an earlier block. Anything less sure is dropped whole: a wrong choice
    would silently leave answers out of the total."""
    used = {id(q) for q in taken}
    names = {str(n).lower() for n in labels}
    out: List[Dict[str, Any]] = []
    for block in blocks:
        members: List[Dict[str, Any]] = []
        for number in block["question_numbers"]:
            key = _number_key(number)
            hits = [q for q in raw_questions if _number_key(q.get("question_number")) == key]
            if len(hits) > 1 and block["section"]:
                hits = [q for q in hits if str(q.get("section") or "").strip().lower() == block["section"].lower()]
            if len(hits) != 1:
                members = []
                break
            if all(hits[0] is not m for m in members):
                members.append(hits[0])
        if block["attempt"] >= len(members) or any(id(m) in used for m in members):
            continue
        used.update(id(m) for m in members)
        parents = {_parent_number(m.get("question_number")) for m in members}
        first, last = members[0].get("question_number"), members[-1].get("question_number")
        label = f"Q{parents.pop()}" if len(parents) == 1 and None not in parents else f"Q{first} - Q{last}"
        if label.lower() in names and block["section"]:
            label = f"{label} ({block['section']})"
        names.add(label.lower())
        out.append({"label": label, "members": members, "attempt": block["attempt"]})
    return out


def _choice_blocks(raw_questions: List[Dict[str, Any]], sections: List[Dict[str, Any]],
                   rounds: Sequence[Dict[str, Any]], declared: Sequence[Dict[str, Any]],
                   target: Optional[float]) -> List[Dict[str, Any]]:
    """The choices printed on one question inside a section: the model's, plus
    the ones read off the paper's own headers when, and only when, they make the
    questions add up to the paper's maximum (`target`) and the model's alone do not.
    A model that read "any FIVE of six" only into a note left all six in the
    total: 86 on an 80-mark paper."""
    section_groups = choice_groups_for(raw_questions, sections)
    in_sections = [raw_questions[i] for g in section_groups for i in g["question_indexes"]]
    labels = [g["label"] for g in section_groups]
    blocks = _resolve_blocks(raw_questions, _model_blocks(rounds), in_sections, labels)
    if not declared or not target:
        return blocks
    extra = _resolve_blocks(raw_questions, _declared_blocks(raw_questions, declared),
                            in_sections + [m for b in blocks for m in b["members"]],
                            labels + [b["label"] for b in blocks])
    if not extra:
        return blocks
    # Marks as the read below will fill them; the questions themselves are filled there.
    filled = copy.deepcopy(raw_questions)
    reconcile_marks(filled, sections, target, None)

    def total(chosen: List[Dict[str, Any]]) -> float:
        return paper_total(filled, choice_groups_for(raw_questions, sections, chosen))

    if abs(total(blocks) - target) > 0.01 and abs(total(blocks + extra) - target) <= 0.01:
        return blocks + extra
    return blocks


def paper_total(raw_questions: List[Dict[str, Any]], groups: Sequence[Dict[str, Any]]) -> float:
    """The paper's maximum: every compulsory question, plus, per choice group,
    the `attempt` highest-marked of its units (a question, or with "units" a
    question's parts added up; equal marks in practice)."""
    grouped = {i for g in groups for i in g["question_indexes"]}
    total = sum(float(q.get("marks") or 0) for i, q in enumerate(raw_questions) if i not in grouped)
    for g in groups:
        units = g.get("units") or [[i] for i in g["question_indexes"]]
        marks = sorted((sum(float(raw_questions[i].get("marks") or 0) for i in u) for u in units), reverse=True)
        total += sum(marks[: g["attempt"]])
    return round(total, 2)


def _norm_type(value: Any) -> str:
    qt = str(value or "").strip().upper()
    aliases = {"MCQ": "MCQS", "SINGLE_CHOICE": "MCQS", "MULTIPLE_CHOICE": "MCQM", "TF": "TRUE_FALSE",
               "SHORT_ANSWER": "ONE_WORD", "SUBJECTIVE": "LONG_ANSWER", "DESCRIPTIVE": "LONG_ANSWER"}
    return aliases.get(qt, qt)


def _coerce_question(q: Dict[str, Any]) -> Dict[str, Any]:
    """Bring one raw question to the shape the rest of the pipeline assumes.

    The prompt asks for `question: {type, content}` and lists for options,
    correct_options, marking_points and tags, but a model round can flatten any
    of them to a bare string (seen 2026-09-20: `"question": "…"` on one question
    took the whole 7-page read down in `_dedupe_key`). Wrong shapes are repaired,
    never dropped — the question is still on the paper.
    """
    question = q.get("question")
    if isinstance(question, str):
        q["question"] = {"type": "HTML", "content": question}
    elif not isinstance(question, dict):
        q["question"] = {"type": "HTML", "content": ""}
    options = q.get("options")
    if isinstance(options, str):
        options = [options]
    if isinstance(options, list):
        fixed = []
        for i, opt in enumerate(options):
            if isinstance(opt, dict):
                fixed.append(opt)
            elif opt is not None:
                fixed.append({"type": "HTML", "preview_id": str(i + 1), "content": str(opt)})
        q["options"] = fixed
    else:
        q["options"] = []
    for key in ("correct_options", "marking_points", "tags"):
        value = q.get(key)
        if isinstance(value, (str, int, float)):
            q[key] = [str(value)]
        elif not isinstance(value, list):
            q[key] = []
    point_marks = q.get("marking_point_marks")
    if isinstance(point_marks, (int, float, str)):
        point_marks = [point_marks]
    q["marking_point_marks"] = [_num(m) for m in point_marks] if isinstance(point_marks, list) else []
    q["marking_alternatives"] = _coerce_alternatives(q.get("marking_alternatives"))
    if isinstance(q.get("ans"), (list, dict)):
        q["ans"] = json.dumps(q["ans"], ensure_ascii=False) if isinstance(q["ans"], dict) else ", ".join(map(str, q["ans"]))
    return q


def _coerce_alternatives(value: Any) -> List[Dict[str, Any]]:
    """`marking_alternatives` as a list of {marking_points, marking_point_marks}; anything
    else, or an entry with no point, is dropped (the question then marks as before)."""
    if not isinstance(value, list):
        return []
    out: List[Dict[str, Any]] = []
    for entry in value:
        if not isinstance(entry, dict):
            continue
        points = entry.get("marking_points")
        points = [points] if isinstance(points, (str, int, float)) else points
        points = [str(p).strip() for p in points if str(p or "").strip()] if isinstance(points, list) else []
        if not points:
            continue
        marks = entry.get("marking_point_marks")
        marks = [marks] if isinstance(marks, (int, float, str)) else marks
        out.append({"marking_points": points,
                    "marking_point_marks": [_num(m) for m in marks] if isinstance(marks, list) else []})
    return out


def _dedupe_key(q: Dict[str, Any]) -> str:
    number = str(q.get("question_number") or "").strip().lower()
    text = re.sub(r"\s+", " ", re.sub(r"<[^>]+>", "", str((q.get("question") or {}).get("content") or ""))).strip().lower()
    return f"{number}|{text[:80]}"


def reconcile_marks(
    raw_questions: List[Dict[str, Any]],
    sections: List[Dict[str, Any]],
    stated_total: Optional[float],
    expected_total: Optional[float],
    groups: Optional[Sequence[Dict[str, Any]]] = None,
) -> List[str]:
    """Fill missing marks and explain every guess.

    Order of trust: printed on the question → the section's "each carries" →
    an equal split of whatever total is known (the paper's, else the teacher's)
    among the questions that still have none → 1. Every fallback beyond the
    section figure becomes a warning, because the checker's maximum for that
    question is now a guess the teacher must confirm.
    """
    warnings: List[str] = []
    section_each = {
        str(s.get("name") or "").strip().lower(): _num(s.get("marks_each"))
        for s in sections if isinstance(s, dict)
    }
    missing: List[Dict[str, Any]] = []
    for q in raw_questions:
        marks = _num(q.get("marks"))
        if marks is None:
            each = section_each.get(str(q.get("section") or "").strip().lower())
            if each:
                marks = each
                q["marks_source"] = "section"
        if marks is None:
            missing.append(q)
        else:
            q["marks"] = marks

    if missing:
        known = sum(float(q.get("marks") or 0) for q in raw_questions if q not in missing)
        total = stated_total or expected_total
        remainder = (total - known) if total else 0
        if remainder > 0:
            share = round(remainder / len(missing), 2)
            for q in missing:
                q["marks"] = share
                q["marks_source"] = "split"
            warnings.append(
                f"{len(missing)} question(s) had no marks printed; the remaining {remainder:g} "
                f"marks were split equally ({share:g} each). Check them before creating the test."
            )
        else:
            for q in missing:
                q["marks"] = 1.0
                q["marks_source"] = "default"
            warnings.append(
                f"{len(missing)} question(s) had no marks printed and were set to 1 mark. "
                "Check them before creating the test."
            )

    total_found = round(sum(float(q.get("marks") or 0) for q in raw_questions), 2)
    if groups:
        # "Answer any FOUR of five": the paper's maximum counts four of them, so
        # 18 questions adding to 46 on a 40-mark paper is exactly right.
        choice_total = paper_total(raw_questions, groups)
        target = stated_total or expected_total
        if not target or abs(choice_total - target) <= 0.01:
            return warnings
        total_found = choice_total
    if stated_total and abs(total_found - stated_total) > 0.01:
        warnings.append(
            f"The paper states {stated_total:g} marks but the questions add up to {total_found:g}. "
            "Adjust the marks that are wrong."
        )
    elif expected_total and abs(total_found - expected_total) > 0.01:
        warnings.append(
            f"You entered {expected_total:g} total marks but the questions add up to {total_found:g}."
        )
    return warnings


def hold_to_declared_split(
    raw_questions: List[Dict[str, Any]],
    sections: List[Dict[str, Any]],
    declared: Sequence[Dict[str, Any]],
) -> Dict[str, Any]:
    """Hold the questions to the parts the paper's instructions declare.

    "Part A contains 20 questions of 5 marks, Part B 10 of 10" is what the paper
    says about itself, so it beats a model's reading of the headings. When the
    questions read are as many as the parts declare but sit in the wrong parts,
    they are put back in print order: section and marks follow, except marks
    printed at the question or given by the marking scheme. A question count
    that differs is only reported, since the parts cannot be placed safely then
    (sub-parts with their own marks, a question that was missed).

    Returns {"sections", "warnings", "stale_sections"}; `raw_questions` is
    changed in place.
    """
    unchanged: Dict[str, Any] = {"sections": sections, "warnings": [], "stale_sections": []}
    if len(declared) < 2 or not raw_questions:
        return unchanged
    # "Answer any four" makes the printed count and the declared one differ by design.
    if any(_attempt(s.get("attempt")) for s in sections):
        return unchanged
    summary = ", ".join(f"{row['name']} {row['count']} × {row['marks']:g}" for row in declared)
    expected = sum(row["count"] for row in declared)
    if len(raw_questions) != expected:
        return {**unchanged, "warnings": [
            f"The paper's instructions list {expected} questions ({summary}) but {len(raw_questions)} were read. "
            "Check that none is missing or counted twice."
        ]}

    def fits(question: Dict[str, Any], row: Dict[str, Any]) -> bool:
        if question.get("marks_source") in ("printed", "scheme"):
            return True
        marks = _num(question.get("marks"))
        return marks is not None and abs(marks - row["marks"]) <= 0.01

    # Already right, whatever order the parts are printed in.
    by_label: Dict[str, List[Dict[str, Any]]] = {}
    for q in raw_questions:
        by_label.setdefault(paper_numbering.section_label(q.get("section")) or "", []).append(q)
    if all(
        len(by_label.get(row["label"], [])) == row["count"]
        and all(fits(q, row) for q in by_label[row["label"]])
        for row in declared
    ):
        return unchanged

    known_names = {
        paper_numbering.section_label(s.get("name")): str(s.get("name"))
        for s in sections if "·" not in str(s.get("name") or "")
    }
    corrected = 0
    placed: List[Dict[str, Any]] = []
    position = 0
    for row in declared:
        name = known_names.get(row["label"]) or row["name"]
        for q in raw_questions[position:position + row["count"]]:
            if q.get("section") != name or not fits(q, row):
                corrected += 1
            q["section"] = name
            if q.get("marks_source") not in ("printed", "scheme"):
                q["marks"] = row["marks"]
                q["marks_source"] = "section"
        position += row["count"]
        previous = next((s for s in sections if str(s.get("name")) == name), {})
        placed.append({
            **previous,
            "name": name,
            "marks_each": row["marks"],
            "question_count": float(row["count"]),
            "total_marks": row["marks"] * row["count"],
        })

    # Two questions with one number in one part: the numbers cannot be the
    # printed ones either, so they follow the order of the paper.
    seen = set()
    repeated = False
    for q in raw_questions:
        key = (q.get("section"), str(q.get("question_number") or "").strip())
        repeated = repeated or key in seen
        seen.add(key)
    if repeated:
        for i, q in enumerate(raw_questions, start=1):
            q["question_number"] = str(i)

    names = {row["name"] for row in placed}
    return {
        "sections": placed,
        "warnings": [
            f"The paper's instructions set out {summary}. {corrected} question(s) did not match and were "
            "moved to fit. Check the sections and marks."
        ],
        "stale_sections": [str(s.get("name")) for s in sections if str(s.get("name")) not in names],
    }


def _scheme_point_marks(raw: Dict[str, Any], count: int) -> Optional[List[float]]:
    """Per-point marks from the marking scheme, when there is one for every point."""
    marks = raw.get("marking_point_marks") or []
    if not isinstance(marks, list) or len(marks) != count or count == 0:
        return None
    values = [_num(m) for m in marks]
    if any(v is None for v in values):
        return None
    return [float(v) for v in values if v is not None]


# A mark figure written in a scheme point: "... = 800 units (1.5 marks)".
_POINT_FIGURE = re.compile(r"\((\d+(?:\.\d+)?)\s*marks?\)", re.I)


def _regrouped_scheme_points(points: List[str], raw: Dict[str, Any],
                             max_marks: float) -> Optional[Tuple[List[str], List[float]]]:
    """The scheme's per-point marks when the model listed them in another count than
    its points, regrouped so each point carries its own figure: (points, marks).

    A scheme often marks two steps written as one point ("EOQ ... (1.5 marks);
    orders per year ... (0.5 marks)") or one figure for several points ("the
    three categories - 2 marks"). With the counts apart, every such question was
    split equally: a printed 2/2/2/2/1/1 came out 1.67 each, a 2/1.5/1.5 as
    1.25 four times. A point that names as many figures as come next takes them
    all; points after the figures run out belong to the last one. Only when the
    figures add up to the question's marks and every one finds a point; None
    otherwise (the equal split stands)."""
    marks = [_num(m) for m in (raw.get("marking_point_marks") or [])]
    if (not points or not marks or len(marks) == len(points)
            or any(m is None or m < 0 for m in marks)
            or abs(sum(m for m in marks if m is not None) - max_marks) > 0.01):
        return None
    values = [float(m) for m in marks if m is not None]
    out_points: List[str] = []
    out_marks: List[float] = []
    # Fewer figures than points: which points share a figure is only known when
    # every point given one prints that figure itself ("... (1.5 marks)").
    fewer = len(values) < len(points)
    i = 0
    for point in points:
        figures = [float(f) for f in _POINT_FIGURE.findall(point)]
        if i >= len(values):
            if figures:
                return None       # a point printing marks of its own after the figures ran out
            out_points[-1] = f"{out_points[-1]}; {point}"
            continue
        take = 1
        if (len(figures) > 1 and i + len(figures) <= len(values)
                and all(abs(values[i + j] - f) < 0.01 for j, f in enumerate(figures))):
            take = len(figures)
        if fewer and not (len(figures) == 1 and abs(figures[0] - values[i]) < 0.01):
            return None
        out_points.append(point)
        out_marks.append(round(sum(values[i:i + take]), 2))
        i += take
    if i != len(values) or not out_points:
        return None
    return out_points, out_marks


_ANY_N = re.compile(r"\bany\s+(one|two|three|four|five|six|seven|eight|\d+)\b", re.I)
_COUNT_WORDS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8}


def _points_asked(raw: Dict[str, Any], available: int) -> Optional[int]:
    """"State any two advantages": how many of the listed points the answer needs,
    when the question asks for fewer than the scheme lists. None otherwise."""
    text = re.sub(r"<[^>]+>", " ", str((raw.get("question") or {}).get("content") or ""))
    found = _ANY_N.search(text)
    if not found:
        return None
    word = found.group(1).lower()
    n = _COUNT_WORDS.get(word) or (int(word) if word.isdigit() else 0)
    # "Any one" is left alone: a paragraph on "any one of the following topics" or
    # "can any one person ..." is marked on its points, not on one of them.
    if not 2 <= n < available:
        return None
    # Only when the scheme marks it that way too: N figures making up the question
    # ("any two, 1 mark each" over four listed points), or the same figure on every
    # listed point, N of which make up the question. "Give any one reason and
    # explain it" is two parts to cover, not one of two.
    marks = [_num(m) for m in (raw.get("marking_point_marks") or [])]
    if not marks or any(m is None for m in marks):
        return None
    values = [float(m) for m in marks if m is not None]
    total = _num(raw.get("marks")) or 0.0
    equal = max(values) - min(values) <= 0.01
    # "Explain any two causes and give one example" (3 + 2) is two different parts.
    if len(values) == n and equal and abs(sum(values) - total) <= 0.01:
        return n
    if len(values) == available and equal and abs(values[0] * n - total) <= 0.01:
        return n
    return None


# How an "any N of these" rubric's instructions start (copy_check/rubric.py
# recognises it as written by the paper read).
ANY_N_INSTRUCTIONS_START = "The question asks for any"


def _any_n_rubric(points: List[str], n: int, tags: List[str], max_marks: float) -> Dict[str, Any]:
    """A rubric for "any N of these": N equal criteria, each met by any listed point
    not credited already. The scheme's own per-point marks (1 each for "any two",
    over four listed advantages) were read as four points to cover, so two
    correct advantages earned half the question."""
    each = round(max_marks / n, 2)
    shares = [each] * (n - 1) + [round(max_marks - each * (n - 1), 2)]
    accepted = "; ".join(f"({i + 1}) {p}" for i, p in enumerate(points))
    return {
        "max_marks": max_marks,
        "partial_marking_enabled": True,
        "evaluation_instructions": (
            f"{ANY_N_INSTRUCTIONS_START} {n} of the points listed here, and each criterion is one of them: "
            f"{accepted}. Credit each point the answer gives once, in any wording, in the order written; "
            "half marks for a partially correct point. Points beyond the number asked earn nothing more."),
        "rubric": [
            {
                "criteria_name": f"Point {i + 1} of {n}",
                "max_marks": shares[i],
                "keywords": tags if i == n - 1 else [],
                "evaluation_guidelines": ("One valid point from the listed ones, correctly stated, "
                                          "that no earlier criterion has credited"),
            }
            for i in range(n)
        ],
    }


# What every rubric built from a paper's marking points tells the checker.
POINTS_INSTRUCTIONS = (
    "Mark against the points below. Award a point's marks when the student's answer "
    "covers it correctly, in any wording; half marks for a partially correct point."
)
# The same for a rubric whose criteria are not marking points (a paper's
# "Content - 3 | Expression - 2 | Accuracy - 1", or criteria a teacher wrote).
CRITERIA_INSTRUCTIONS = (
    "Mark each criterion on its own, by its guidelines. Give it the share of its marks this "
    "answer earns, from 0 to full; the right points count in any wording."
)

_SPLIT_PAIR = re.compile(
    r"([A-Za-z][A-Za-z &/]{2,40}?)\s*[-\u2013\u2014:=(]+\s*(\d+(?:\.\d+)?)\s*(?:marks?|m)?\s*\)?", re.I)
_SPLIT_HEADING = re.compile(r"^\s*(?:marking|assessment|evaluation)?\s*(?:rubrics?|scheme|criteria)\s*[:\-\u2013]\s*", re.I)
_SPLIT_CONTENT = re.compile(r"\b(content|ideas?|matter|relevance|substance)\b", re.I)
_SPLIT_EXPRESSION = re.compile(r"\b(expression|fluency|organi[sz]ation|coherence|style)\b", re.I)
_SPLIT_LANGUAGE = re.compile(r"\b(accuracy|language|grammar|spellings?|punctuation|vocabulary)\b", re.I)


def _quality_split(point: str) -> List[Tuple[str, float]]:
    """[("Content", 3), ("Expression", 2), ("Accuracy", 1)] when the whole line is a
    split of the marks by quality; [] for an ordinary marking point. It must name the
    student's content AND expression/language: "Formula - 1 | Answer - 1" is a list of
    steps, not a split."""
    text = _SPLIT_HEADING.sub("", re.sub(r"<[^>]+>", " ", point)).strip()
    pairs = [(re.sub(r"^and\s+|\s+(?=\s)", "", m.group(1).strip(), flags=re.I), float(m.group(2))) for m in _SPLIT_PAIR.finditer(text)]
    if len(pairs) < 2 or re.sub(r"[\s|,;/&.+]|\band\b", "", _SPLIT_PAIR.sub("", text)):
        return []
    names = [n for n, _m in pairs]
    if not any(_SPLIT_CONTENT.search(n) for n in names) or not any(
            _SPLIT_EXPRESSION.search(n) or _SPLIT_LANGUAGE.search(n) for n in names):
        return []
    return pairs if all(m > 0 for _n, m in pairs) else []


def _take_quality_split(points: List[str], max_marks: float) -> Tuple[List[str], List[Tuple[str, float]]]:
    """(the points without the split line, the split). The split is used only when it
    adds up to the question's marks; otherwise the points come back as they were."""
    for i, point in enumerate(points):
        split = _quality_split(point)
        if split and abs(sum(m for _n, m in split) - max_marks) < 0.01:
            return points[:i] + points[i + 1:], split
    return points, []


def _quality_rubric(split: List[Tuple[str, float]], expected: str, tags: List[str],
                    max_marks: float, choice: bool = False) -> Dict[str, Any]:
    """The rubric a paper asks for when it splits a question's marks by quality. The
    marking points say what the content must hold; each criterion says what full, half
    and low marks look like, so a weak answer and a strong one do not end up level."""
    rubric = []
    content_done = False
    for name, marks in split:
        if _SPLIT_CONTENT.search(name) and not content_done:
            content_done = True
            guidelines = (f"Points expected: {expected} " if expected else "") + (
                "Full: the points are covered and the question itself is answered, with the comparison, "
                "argument or explanation it asks for. About half: the facts or story are retold but that "
                "comparison, argument or explanation is missing or only named. Low: only one or two points.")
            keywords = tags
        elif _SPLIT_EXPRESSION.search(name):
            guidelines = ("How clearly the answer is expressed and organised. Full: clear, fluent and well "
                          "organised. About half: understandable, but one long run-on or weakly organised. "
                          "Little or none: most sentences are broken and the reader has to guess the meaning.")
            keywords = []
        elif _SPLIT_LANGUAGE.search(name):
            guidelines = ("Accuracy of the student's language: grammar, spelling, tense and punctuation. Full: "
                          "only a few slips. Half: several errors. None: errors in most sentences.")
            keywords = []
        else:
            guidelines = (f"Judge only the answer's {name.lower()}. Full: as the question expects. About half: "
                          "partly there. None: missing or wrong.")
            keywords = []
        rubric.append({"criteria_name": name, "max_marks": marks, "keywords": keywords,
                       "evaluation_guidelines": guidelines})
    instructions = CRITERIA_INSTRUCTIONS
    if choice:
        instructions = (
            "This question offers a choice (OR). The student answers ONE alternative: mark the one they "
            "attempted. The alternative they did not attempt is never a deduction. " + instructions)
    return {"max_marks": max_marks, "partial_marking_enabled": True,
            "evaluation_instructions": instructions, "rubric": rubric}


def _alternative_rubric(alternatives: List[Dict[str, Any]], tags: List[str], max_marks: float) -> Dict[str, Any]:
    """One rubric for a question that offers a choice (Either ... OR ...).

    The student answers ONE alternative and can earn the full marks with either, so the
    criteria are the PARTS of an answer, each carrying what every alternative needs for
    it. Listing the points of all alternatives side by side and splitting the marks over
    them (what this did before) let the alternative that was answered earn only its
    share: a complete 5-mark answer scored 3 (a Circles paper, 2026-12-16)."""
    skeleton = max(alternatives, key=lambda a: len(a["marking_points"]))
    count = len(skeleton["marking_points"])
    weights = _scheme_point_marks({"marking_point_marks": skeleton.get("marking_point_marks")}, count) \
        or [1.0] * count
    scale = max_marks / sum(weights)
    shares = [round(w * scale, 2) for w in weights]
    shares[-1] = round(max_marks - sum(shares[:-1]), 2)
    rubric = []
    for i in range(count):
        parts = [f"Alternative {k + 1}: {alt['marking_points'][i]}"
                 for k, alt in enumerate(alternatives) if i < len(alt["marking_points"])]
        rubric.append({
            "criteria_name": f"Point {i + 1}",
            "max_marks": shares[i],
            "keywords": tags if i == count - 1 else [],
            "evaluation_guidelines": " | ".join(parts),
        })
    return {
        "max_marks": max_marks,
        "partial_marking_enabled": True,
        "evaluation_instructions": (
            "This question offers a choice (OR). The student answers ONE alternative: mark the "
            "alternative they attempted against the matching part of each criterion, and give its "
            "full marks when that alternative is complete. The alternative they did not attempt is "
            "never a deduction. Award a point's marks when the answer covers it correctly, in any "
            "wording; half marks for a partially correct point."
        ),
        "rubric": rubric,
    }


def marking_rubric(raw: Dict[str, Any]) -> Dict[str, Any]:
    """`evaluation_criteria_json` for the AI checker, from what the paper gives us.

    Objective types: one criterion, full marks for the key. Written answers: the
    marking points the model listed, equal split with the remainder on the last
    point so the rubric always sums to the question's marks. Same shape the KB
    paper generator emits, so the evaluator treats both alike.
    """
    max_marks = float(raw.get("marks") or 1)
    qtype = _norm_type(raw.get("question_type"))
    points = [str(p).strip() for p in (raw.get("marking_points") or []) if str(p or "").strip()]
    tags = [str(t) for t in (raw.get("tags") or []) if str(t or "").strip()]
    alternatives = _coerce_alternatives(raw.get("marking_alternatives"))
    if qtype not in ANSWER_TYPES_WITH_KEY:
        # "Content - 3 | Expression - 2 | Accuracy - 1" is how the marks are split, not
        # something the answer must say. Read as one more point it gave expression no
        # marks of its own, and weak and strong writers scored the same.
        if len(alternatives) >= 2:
            taken = [_take_quality_split(a["marking_points"], max_marks) for a in alternatives]
            split = next((s for _p, s in taken if s), []) or _take_quality_split(points, max_marks)[1]
            if split:
                expected = " | ".join(f"Alternative {k + 1}: {' '.join(p)}" for k, (p, _s) in enumerate(taken) if p)
                return _quality_rubric(split, expected, tags, max_marks, choice=True)
            return _alternative_rubric(alternatives, tags, max_marks)
        rest, split = _take_quality_split(points, max_marks)
        if split:
            return _quality_rubric(split, " ".join(rest), tags, max_marks)
    asked = _points_asked(raw, len(points)) if qtype not in ANSWER_TYPES_WITH_KEY else None
    if asked and not alternatives:
        return _any_n_rubric(points, asked, tags, max_marks)
    regrouped = (_regrouped_scheme_points(points, raw, max_marks)
                 if qtype not in ANSWER_TYPES_WITH_KEY and not alternatives else None)
    if regrouped:
        points = regrouped[0]
        raw = dict(raw, marking_point_marks=regrouped[1])
    if qtype in ANSWER_TYPES_WITH_KEY or not points:
        source = raw.get("answer_source")
        if qtype in ANSWER_TYPES_WITH_KEY and source == "none":
            # No key at all: say so, or the checker looks for one that is not there.
            guidelines = ("No answer key was available from the paper. Work out the correct answer from "
                          "the question itself, then full marks if the student's answer matches it; no partial marks.")
        else:
            verify = " The key was inferred by the model, not printed on the paper — the teacher should confirm it." \
                if source == "model" else ""
            guidelines = "Full marks for the correct answer as in the key; no partial marks." + verify
        rubric = [{
            "criteria_name": "Correct answer",
            "max_marks": max_marks,
            "keywords": tags,
            "evaluation_guidelines": guidelines,
        }]
    elif _scheme_point_marks(raw, len(points)):
        # The institute's marking scheme gives each point its own marks: keep its
        # weighting, scaled so the rubric still sums to the question's marks.
        weights = _scheme_point_marks(raw, len(points)) or []
        scale = max_marks / sum(weights)
        shares = [round(w * scale, 2) for w in weights]
        shares[-1] = round(max_marks - sum(shares[:-1]), 2)
        rubric = [
            {
                "criteria_name": f"Point {i + 1}",
                "max_marks": shares[i],
                "keywords": tags if i == len(points) - 1 else [],
                "evaluation_guidelines": point,
            }
            for i, point in enumerate(points)
        ]
    else:
        share = round(max_marks / len(points), 2)
        rubric = [
            {
                "criteria_name": f"Point {i + 1}",
                "max_marks": share if i < len(points) - 1 else round(max_marks - share * (len(points) - 1), 2),
                "keywords": tags if i == len(points) - 1 else [],
                "evaluation_guidelines": point,
            }
            for i, point in enumerate(points)
        ]
    return {
        "max_marks": max_marks,
        "partial_marking_enabled": len(rubric) > 1,
        "evaluation_instructions": POINTS_INSTRUCTIONS,
        "rubric": rubric,
    }


def _provenance(raw: Dict[str, Any], pdf_url: str, file_name: str) -> Dict[str, Any]:
    return {
        "paper_url": pdf_url,
        "paper_file": file_name,
        "question_number": raw.get("question_number"),
        "marks": raw.get("marks"),
        "marks_source": raw.get("marks_source"),
        "section": raw.get("section"),
        "answer_source": raw.get("answer_source"),
    }


def clean_title(value: Any) -> str:
    """One line of plain text: printed papers break titles with <br> (or its escaped
    twin), which the bank would otherwise show literally."""
    text = str(value or "")
    text = re.sub(r"(?i)(?:<br\s*/?>|&lt;br\s*/?&gt;)", " - ", text)
    text = re.sub(r"<[^>]+>", " ", text)
    text = re.sub(r"\s*-\s*(?:-\s*)+", " - ", text)
    return re.sub(r"\s+", " ", text).strip(" -")


def has_answer_key(dto: Dict[str, Any]) -> Optional[bool]:
    """Whether the formatted question carries something the checker can mark against.

    None for types that are marked by rubric rather than key (LONG_ANSWER).
    """
    qtype = str(dto.get("question_type") or "")
    if qtype not in ANSWER_TYPES_WITH_KEY:
        return None
    try:
        data = (json.loads(dto.get("auto_evaluation_json") or "{}") or {}).get("data") or {}
    except ValueError:
        return False
    if qtype in ("MCQS", "MCQM", "TRUE_FALSE"):
        return bool(data.get("correct_option_ids") or data.get("correctOptionIds"))
    if qtype == "NUMERIC":
        return bool(data.get("valid_answers") or data.get("validAnswers"))
    return bool(str(data.get("answer") or "").strip())


def build_paper(
    rounds: List[Dict[str, Any]],
    *,
    pdf_url: str,
    file_name: str,
    expected_total: Optional[float],
    has_answer_key_document: bool = False,
    declared: Sequence[Dict[str, Any]] = (),
    declared_choices: Sequence[Dict[str, Any]] = (),
) -> DigitisedPaper:
    """Merge the LLM round(s) into one paper and shape it for the assessment builder.

    `declared` is the split of parts the paper's instructions state, if any;
    `declared_choices` the "any N of M" headers printed on its questions.
    """
    title = ""
    total_marks: Optional[float] = None
    duration: Optional[int] = None
    sections: List[Dict[str, Any]] = []
    notes: List[str] = []
    seen: set[str] = set()
    raw_questions: List[Dict[str, Any]] = []

    for data in rounds:
        if not title and data.get("title"):
            title = str(data["title"]).strip()
        if total_marks is None:
            total_marks = _num(data.get("total_marks"))
        if duration is None:
            d = _num(data.get("duration_minutes"))
            duration = int(d) if d else None
        for s in data.get("sections") or []:
            if isinstance(s, dict) and s.get("name") and not any(
                str(x.get("name")).lower() == str(s.get("name")).lower() for x in sections
            ):
                sections.append({"name": str(s.get("name")), "instruction": s.get("instruction") or "",
                                 "marks_each": _section_marks_each(s),
                                 "question_count": _num(s.get("question_count")),
                                 "total_marks": _num(s.get("total_marks")),
                                 "attempt": _attempt(s.get("attempt"))})
        notes.extend(str(n) for n in (data.get("notes") or []) if str(n or "").strip())
        for q in data.get("questions") or []:
            if not isinstance(q, dict):
                continue
            _coerce_question(q)
            q["question_type"] = _norm_type(q.get("question_type"))
            key = _dedupe_key(q)
            if key in seen:
                continue
            seen.add(key)
            raw_questions.append(q)

    held = hold_to_declared_split(raw_questions, sections, declared)
    sections = held["sections"]
    # A model's note about a block that no longer exists would only confuse.
    notes = [n for n in notes if not any(name in n for name in held["stale_sections"])]

    blocks = _choice_blocks(raw_questions, sections, rounds, declared_choices, total_marks or expected_total)
    unit_sections = _unit_sections_that_fit(raw_questions, sections, blocks, total_marks or expected_total)
    warnings = held["warnings"] + reconcile_marks(raw_questions, sections, total_marks, expected_total,
                                                  choice_groups_for(raw_questions, sections, blocks, unit_sections))

    formatted: List[Dict[str, Any]] = []
    kept: List[Dict[str, Any]] = []
    dropped: List[str] = []
    keyless: List[str] = []
    model_answers = 0
    for raw in raw_questions:
        # format_questions mutates its input; give it a copy so raw stays intact.
        out = format_questions([json.loads(json.dumps(raw))])
        if not out:
            dropped.append(str(raw.get("question_number") or "?"))
            continue
        dto = out[0]
        # An objective question whose key did not survive formatting (the model
        # wrote nothing, or something no option matches) must not claim a key:
        # the rubric would tell the checker to mark "as in the key", and the
        # review would count it among the verified answers.
        if has_answer_key(dto) is False:
            raw["answer_source"] = "none"
            keyless.append(str(raw.get("question_number") or "?"))
        dto["source_type"] = SOURCE_TYPE
        dto["source_meta"] = json.dumps(_provenance(raw, pdf_url, file_name), ensure_ascii=False)
        dto["evaluation_criteria_json"] = json.dumps(marking_rubric(raw), ensure_ascii=False)
        if raw.get("answer_source") == "model":
            model_answers += 1
        formatted.append(dto)
        kept.append(raw)

    if dropped:
        warnings.append(
            f"{len(dropped)} question(s) could not be read cleanly and were left out: {', '.join(dropped)}."
        )
    if keyless:
        warnings.append(
            f"No answer could be read or worked out for question(s) {', '.join(keyless)}. "
            "Add the answer in the question bank before sheets are checked, or the AI will judge those on its own."
        )
    if model_answers:
        warnings.append(
            f"The answer key you uploaded does not cover {model_answers} objective question(s); "
            "the AI suggested their answers. Verify them — they decide the marks."
            if has_answer_key_document else
            f"The paper prints no answer key; the AI suggested answers for {model_answers} "
            "objective question(s). Verify them — they decide the marks."
        )
    warnings.extend(dict.fromkeys(notes))  # the model's own notes, deduplicated, order kept

    return DigitisedPaper(
        title=clean_title(title) or file_name.rsplit(".", 1)[0],
        total_marks=total_marks,
        duration_minutes=duration,
        sections=sections,
        raw_questions=kept,
        questions=formatted,
        warnings=warnings,
        # Positions in the questions that were kept: a dropped question leaves its group.
        choice_groups=choice_groups_for(kept, sections, blocks, unit_sections),
    )


# ---------------------------------------------------------------------------
# 4. The pipeline
# ---------------------------------------------------------------------------

async def extract_questions(
    paper_html: str,
    models: List[str],
    *,
    pdf_url: str,
    file_name: str,
    expected_total: Optional[float],
    answer_key_html: Optional[str] = None,
    marking_scheme_html: Optional[str] = None,
) -> DigitisedPaper:
    """LLM extraction with continuation rounds for long papers, then shaping.

    `answer_key_html` / `marking_scheme_html` are the teacher's separate
    documents (the same HTML in both when one PDF holds the two); they ride
    along in every round so a continuation still sees them.
    """
    paper_html, renumbered = paper_numbering.restore_list_numbers(paper_html)
    if renumbered:
        logger.info("paper_digitise: restored %d printed question number(s) in %s", renumbered, file_name)
    declared = paper_numbering.declared_split(paper_html)
    protector = HtmlTagProtector()
    protected = protector.protect(paper_html)
    # One protector per document: protect() starts a fresh store each call.
    key_protector = HtmlTagProtector()
    scheme_protector = HtmlTagProtector()
    same_document = bool(answer_key_html) and answer_key_html == marking_scheme_html
    key_protected = key_protector.protect(answer_key_html) if answer_key_html else None
    scheme_protected = (
        key_protected if same_document
        else scheme_protector.protect(marking_scheme_html) if marking_scheme_html else None
    )
    rounds: List[Dict[str, Any]] = []
    already: List[str] = []
    model_used = ""
    prompt_tokens = completion_tokens = 0

    for _ in range(MAX_ROUNDS):
        sanitized, model_used, usage = await llm_json.generate_json(
            _build_prompt(protected, already, key_protected, scheme_protected), models, label="paper_digitise"
        )
        prompt_tokens += int((usage or {}).get("prompt_tokens") or 0)
        completion_tokens += int((usage or {}).get("completion_tokens") or 0)
        restored = protector.restore_in_json(sanitized)
        if key_protected:
            restored = key_protector.restore_in_json(restored)
        if scheme_protected and not same_document:
            restored = scheme_protector.restore_in_json(restored)
        try:
            data = json.loads(restored)
        except ValueError:
            logger.warning("paper_digitise: round returned unparseable JSON; stopping")
            break
        if not isinstance(data, dict):
            break
        new = [q for q in (data.get("questions") or []) if isinstance(q, dict)]
        rounds.append(data)
        numbers = [str(q.get("question_number") or "").strip() for q in new]
        fresh = [n for n in numbers if n and n not in already]
        already.extend(fresh)
        # Done when the model says so, or when a round adds nothing new (a model
        # that ignores the continuation instruction must not loop us forever).
        if data.get("is_process_completed", True) or not fresh:
            break

    paper = build_paper(rounds, pdf_url=pdf_url, file_name=file_name, expected_total=expected_total,
                        has_answer_key_document=bool(answer_key_html), declared=declared,
                        declared_choices=paper_numbering.declared_choices(paper_html))
    paper.model = model_used
    paper.prompt_tokens = prompt_tokens
    paper.completion_tokens = completion_tokens
    paper.rounds = len(rounds)
    return paper


async def _to_html(pdf: PaperPdf) -> str:
    pdf_id = await pdf_questions_service.start_from_bytes(pdf.content, pdf.file_name)
    return await pdf_questions_service.fetch_or_convert_html(pdf_id, allow_poll=True) or ""


async def digitise(
    pdf: PaperPdf,
    models: List[str],
    *,
    expected_total: Optional[float],
    answer_key: Optional[PaperPdf] = None,
    marking_scheme: Optional[PaperPdf] = None,
) -> DigitisedPaper:
    """MathPix → HTML → questions. Raises on MathPix/LLM failure.

    `answer_key` / `marking_scheme` are the teacher's separate PDFs (the same
    object for both when one PDF holds the two); each is converted once, in
    parallel with the paper.
    """
    same = answer_key is not None and answer_key is marking_scheme
    extras = [d for d in (answer_key, None if same else marking_scheme) if d is not None]
    html, *extra_html = await asyncio.gather(_to_html(pdf), *(_to_html(d) for d in extras))
    if not (html or "").strip():
        raise RuntimeError("The PDF converted to an empty document.")
    converted = dict(zip((id(d) for d in extras), extra_html))
    for doc, label in ((answer_key, "answer key"), (marking_scheme, "marking scheme")):
        if doc is not None and not (converted.get(id(doc)) or "").strip():
            raise RuntimeError(f"The {label} PDF converted to an empty document.")
    return await extract_questions(
        html, models, pdf_url=pdf.url, file_name=pdf.file_name, expected_total=expected_total,
        answer_key_html=converted.get(id(answer_key)) if answer_key is not None else None,
        marking_scheme_html=converted.get(id(marking_scheme)) if marking_scheme is not None else None,
    )


def tool_params(pages: int) -> Dict[str, Any]:
    return {"num_pages": int(pages)}


__all__ = [
    "PaperPdf", "PaperPdfError", "DigitisedPaper", "TOOL_KEY", "MAX_PAGES", "MAX_PDF_BYTES",
    "MAX_TOTAL_PAGES", "QUESTION_PAPER",
    "fetch_paper_pdf", "digitise", "extract_questions", "build_paper", "reconcile_marks",
    "choice_groups_for", "paper_total",
    "marking_rubric", "tool_params", "file_name_from_url",
]
