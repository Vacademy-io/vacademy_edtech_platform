/**
 * A QUESTION or QUIZ slide as the learner's board shows it: the question and
 * its options, read-only. The learner's slide data carries no answer key, so
 * there is nothing to reveal here and nothing is ever submitted. Pure — see
 * the tests.
 */

interface RichTextLike {
  content?: string | null;
}

export interface QuestionLike {
  id?: string | null;
  parent_rich_text?: RichTextLike | null;
  /** QUESTION slides. */
  text_data?: RichTextLike | null;
  /** QUIZ slide questions. */
  text?: RichTextLike | null;
  options?: Array<{ id?: string | null; text?: RichTextLike | null }> | null;
  status?: string | null;
  question_order?: number | null;
}

export interface QuestionSlideLike {
  source_type?: string | null;
  question_slide?: QuestionLike | null;
  quiz_slide?: { questions?: QuestionLike[] | null } | null;
}

export interface BoardQuestion {
  passageHtml: string;
  html: string;
  options: Array<{ id: string; html: string }>;
}

const html = (value: RichTextLike | null | undefined): string =>
  typeof value?.content === "string" ? value.content : "";

function toBoardQuestion(question: QuestionLike): BoardQuestion {
  return {
    passageHtml: html(question.parent_rich_text),
    html: html(question.text_data) || html(question.text),
    options: (question.options || [])
      .filter((option) => !!option)
      .map((option, index) => ({ id: option.id ? String(option.id) : String(index), html: html(option.text) })),
  };
}

/** The questions of a QUESTION slide (one) or a QUIZ slide (in order). Empty when the slide holds none. */
export function boardQuestionsOf(slide: QuestionSlideLike | null | undefined): BoardQuestion[] {
  if (!slide) return [];
  const type = (slide.source_type || "").toUpperCase();
  if (type === "QUIZ" || (!slide.question_slide && slide.quiz_slide)) {
    return (slide.quiz_slide?.questions || [])
      .filter((question) => !!question && (question.status || "").toUpperCase() !== "DELETED")
      .slice()
      .sort((a, b) => (a.question_order ?? 0) - (b.question_order ?? 0))
      .map(toBoardQuestion);
  }
  return slide.question_slide ? [toBoardQuestion(slide.question_slide)] : [];
}

/** The question to show for a saved index (kept inside the list). */
export function clampQuestionIndex(index: number, count: number): number {
  if (!(count > 0)) return 0;
  const whole = typeof index === "number" && Number.isFinite(index) ? Math.floor(index) : 0;
  return Math.min(count - 1, Math.max(0, whole));
}

/** A, B, C … for an option's position. */
export function optionLetter(index: number): string {
  return index >= 0 && index < 26 ? String.fromCharCode(65 + index) : String(index + 1);
}

/** Rich text is stored as HTML; a legacy document slide may instead hold a file id. */
export function looksLikeHtml(value: string | null | undefined): boolean {
  const content = (value || "").trim();
  return content.startsWith("<") || content.includes("<html") || content.includes("<body");
}
