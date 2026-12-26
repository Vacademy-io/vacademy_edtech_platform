"""Deterministic plan for a QUIZ slide: no model call.

An opening topic, then ONE TOPIC PER QUESTION — a question is its own board,
cleared before the next — whose single concept's check IS the question. The
board shows the stem (and the options for MCQ) so the learner sees what they
are answering; the say text reads it aloud. Validated with QUIZ_LIMITS, since
a six-option question is the question, not a wall of text.
"""
from __future__ import annotations

from typing import Dict, List

from ...schemas.tutor import (
    BulletOp, Check, ConceptDraft, HeadingOp, KeyTerm, TeachingPlanDraft, TextOp, TopicDraft,
)
from . import languages as tutor_langs
from .slide_source import SlideSource

_INTRO = {
    "en": "Let's check what you remember from this chapter, {student_name}. I will ask a few quick questions; answer in your own words and we'll see how it goes.",
    "hi": "चलो देखते हैं {student_name}, इस अध्याय से आपको क्या याद है। मैं कुछ छोटे सवाल पूछूँगी; अपने शब्दों में जवाब दीजिए।",
    "bn": "চলুন দেখি {student_name}, এই অধ্যায় থেকে আপনার কী মনে আছে। আমি কয়েকটা ছোট প্রশ্ন করব; নিজের ভাষায় উত্তর দিন।",
    "kn": "ಬನ್ನಿ {student_name}, ಈ ಅಧ್ಯಾಯದಿಂದ ನಿಮಗೆ ಏನು ನೆನಪಿದೆ ಅಂತ ನೋಡೋಣ. ನಾನು ಕೆಲವು ಸಣ್ಣ ಪ್ರಶ್ನೆಗಳನ್ನು ಕೇಳುತ್ತೇನೆ; ನಿಮ್ಮದೇ ಮಾತುಗಳಲ್ಲಿ ಉತ್ತರಿಸಿ.",
}
_ASK = {"en": "Question {n}: {stem}", "hi": "सवाल {n}: {stem}", "bn": "প্রশ্ন {n}: {stem}", "kn": "ಪ್ರಶ್ನೆ {n}: {stem}"}
_ASK_OPTIONS = {"en": " The options are: {opts}.", "hi": " विकल्प हैं: {opts}।", "bn": " বিকল্পগুলো হলো: {opts}।", "kn": " ಆಯ್ಕೆಗಳು: {opts}."}
_RUBRIC_MCQ = {"en": "Full credit for choosing: {answer}. No partial credit.", "hi": "सही विकल्प: {answer}। आंशिक अंक नहीं।"}
_RUBRIC_OPEN = {"en": "Full credit when the answer matches: {answer}. Half credit for the right idea in the wrong words.", "hi": "पूरा अंक जब उत्तर मेल खाए: {answer}। सही विचार पर आधा अंक।"}


# A quiz staff wrote for a group class (SlideSource.quiz_style == "class"): the
# question itself is put to the room as a timed question, so the narration
# only announces it.
_INTRO_CLASS = {
    "en": "Quiz time, {student_name}. {n} quick questions: answer as fast as you can.",
    "hi": "क्विज़ का समय, {student_name}। {n} छोटे सवाल हैं: जितनी जल्दी हो सके जवाब दीजिए।",
    "bn": "কুইজের সময়, {student_name}। {n}টি ছোট প্রশ্ন: যত তাড়াতাড়ি পারেন উত্তর দিন।",
    "kn": "ಕ್ವಿಜ್ ಸಮಯ, {student_name}. {n} ಸಣ್ಣ ಪ್ರಶ್ನೆಗಳು: ಆದಷ್ಟು ಬೇಗ ಉತ್ತರಿಸಿ.",
}
_ASK_CLASS = {"en": "Question {n}.", "hi": "सवाल {n}।", "bn": "প্রশ্ন {n}।", "kn": "ಪ್ರಶ್ನೆ {n}."}
_RUBRIC_POLL = {"en": "There is no single right answer: every answer takes part.",
                "hi": "इसका कोई एक सही जवाब नहीं है: हर जवाब शामिल है।"}


def _t(table: Dict[str, str], lang: str, **kw: str) -> str:
    return table.get(lang, table["en"]).format(**kw)


def _shorten(text: str, n: int = 140) -> str:
    text = " ".join((text or "").split())
    return text if len(text) <= n else text[: n - 1] + "…"


def compile_class_quiz(source: SlideSource, lang: str = "en") -> TeachingPlanDraft:
    """Questions staff wrote for a group class, as ONE board: an opening
    line, then a step per question whose check is the question. The teacher
    says only "Question 3."; the class engine reads the question out and
    starts the clock. A question with options and no right one marked is
    asked as a poll."""
    other = tutor_langs.second_language(lang)
    n = len(source.questions)
    title = _shorten(source.title or "Quiz", 60)
    concepts: List[ConceptDraft] = [ConceptDraft(
        id="t1c1", title="Quiz", concept_tags=["quiz.intro"],
        board_ops=[HeadingOp(op="heading", id="t1-h", text=title),
                   TextOp(op="text", id="t1c1-t", text=f"{n} question(s)")],
        say=_t(_INTRO_CLASS, lang, student_name="{student_name}", n=str(n)),
        say_i18n={other: _t(_INTRO_CLASS, other, student_name="{student_name}", n=str(n))},
        teach_notes="The opening of a quiz. Do not teach here; the questions are the lesson.",
        check=Check(type="none"),
    )]
    for i, q in enumerate(source.questions, start=1):
        opts = [o["text"] for o in q.options if o["text"]][:6]
        is_mcq = len(opts) >= 2
        answer = "; ".join(q.correct_texts)
        if is_mcq:
            rubric = _t(_RUBRIC_MCQ, lang, answer=_shorten(answer, 200)) if answer else _t(_RUBRIC_POLL, lang)
        else:
            rubric = _t(_RUBRIC_OPEN, lang, answer=_shorten(answer, 200)) if answer else _t(_RUBRIC_POLL, lang)
        concepts.append(ConceptDraft(
            id=f"t1c{i + 1}", title=_shorten(f"Question {i}", 40), concept_tags=[f"quiz.q{i}"],
            board_ops=[],
            say=_t(_ASK_CLASS, lang, n=str(i)), say_i18n={other: _t(_ASK_CLASS, other, n=str(i))},
            teach_notes=(q.explanation or "Ask, wait, then confirm the answer briefly.")[:600],
            check=Check(type="mcq" if is_mcq else "open", prompt=_shorten(q.stem, 400), options=opts if is_mcq else [],
                        expected=_shorten(answer, 400) or None, rubric=rubric, misconceptions=[], question_id=q.id,
                        option_ids=[o["id"] for o in q.options if o["text"]][:6] if is_mcq else [],
                        pass_threshold=1.0 if is_mcq else 0.7),
        ))
    return TeachingPlanDraft(
        language=lang, objectives=[f"Answer {n} question(s) on {title}"],
        key_terms=[KeyTerm(term="quiz", meaning="a quick check of understanding")],
        topics=[TopicDraft(id="t1", title=title, estimated_seconds=20 + 45 * n, concepts=concepts, summary_ops=[])],
    )


def compile_quiz(source: SlideSource, lang: str = "en") -> TeachingPlanDraft:
    if getattr(source, "quiz_style", "review") == "class":
        return compile_class_quiz(source, lang)
    other = tutor_langs.second_language(lang)
    topics: List[TopicDraft] = [TopicDraft(
        id="t1",
        title=f"Quick check: {source.title or 'this chapter'}",
        estimated_seconds=20,
        concepts=[ConceptDraft(
            id="t1c1",
            title="Quick check",
            concept_tags=["quiz.intro"],
            board_ops=[
                HeadingOp(op="heading", id="t1-h", text=_shorten(source.title or "Quick check", 60)),
                TextOp(op="text", id="t1c1-t", text=f"{len(source.questions)} question(s)"),
            ],
            say=_t(_INTRO, lang, student_name="{student_name}"),
            say_i18n={other: _t(_INTRO, other, student_name="{student_name}")},
            teach_notes="Warm-up. Do not teach here; the questions are the lesson.",
            check=Check(type="none"),
        )],
        summary_ops=[],
    )]
    for i, q in enumerate(source.questions, start=1):
        t = f"t{i + 1}"
        is_mcq = q.question_type in ("MCQS", "MCQM", "MCQ", "TRUE_FALSE") and bool(q.options)
        opts = [o["text"] for o in q.options if o["text"]]
        answer = "; ".join(q.correct_texts) if q.correct_texts else (q.explanation or "")
        say = _t(_ASK, lang, n=str(i), stem=_shorten(q.stem, 220))
        say_o = _t(_ASK, other, n=str(i), stem=_shorten(q.stem, 220))
        if is_mcq and opts:
            say += _t(_ASK_OPTIONS, lang, opts="; ".join(_shorten(o, 60) for o in opts[:6]))
            say_o += _t(_ASK_OPTIONS, other, opts="; ".join(_shorten(o, 60) for o in opts[:6]))
        board = [TextOp(op="text", id=f"{t}c1-q", text=_shorten(f"Q{i}. {q.stem}", 220))]
        if is_mcq and opts:
            board.append(BulletOp(op="bullet", id=f"{t}c1-o", items=[_shorten(o, 80) for o in opts[:6]]))
        rubric = _t(_RUBRIC_MCQ if is_mcq else _RUBRIC_OPEN, lang, answer=_shorten(answer, 200) or "(see explanation)")
        topics.append(TopicDraft(
            id=t,
            title=_shorten(f"Question {i}", 40),
            estimated_seconds=45,
            concepts=[ConceptDraft(
                id=f"{t}c1",
                title=_shorten(f"Question {i}", 40),
                concept_tags=[f"quiz.q{i}"],
                board_ops=board,
                say=say,
                say_i18n={other: say_o},
                teach_notes=(q.explanation or "Ask, wait, then confirm the correct answer briefly.")[:600],
                check=Check(
                    type="mcq" if is_mcq else "open",
                    prompt=_shorten(q.stem, 400),
                    options=opts[:6] if is_mcq else [],
                    expected=_shorten(answer, 400) or None,
                    rubric=rubric,
                    misconceptions=[],
                    question_id=q.id,
                    option_ids=[o["id"] for o in q.options if o["text"]][:6] if is_mcq else [],
                    pass_threshold=1.0 if is_mcq else 0.7,
                ),
            )],
            summary_ops=[],
        ))
    return TeachingPlanDraft(
        language=lang,
        objectives=[f"Recall the key points checked by {len(source.questions)} question(s)"],
        key_terms=[KeyTerm(term="quiz", meaning="a quick check of understanding")],
        topics=topics,
    )
