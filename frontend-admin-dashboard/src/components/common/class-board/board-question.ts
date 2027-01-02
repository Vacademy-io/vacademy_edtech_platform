/**
 * A QUESTION or QUIZ slide as the board shows it: the question, its options
 * and — where the slide data carries one — the answer. Read-only: the board
 * never records a response. Pure — see the tests.
 *
 * The answer key is read from the slide when it is shown (staff slide data);
 * it is never written into the board's scene.
 */

interface RichTextLike {
    content?: string | null;
}

interface OptionLike {
    id?: string | null;
    text?: RichTextLike | null;
}

export interface QuestionLike {
    id?: string | null;
    /** A passage the question refers to. */
    parent_rich_text?: RichTextLike | null;
    /** QUESTION slides. */
    text_data?: RichTextLike | null;
    /** QUIZ slide questions. */
    text?: RichTextLike | null;
    explanation_text_data?: RichTextLike | null;
    explanation_text?: RichTextLike | null;
    question_type?: string | null;
    auto_evaluation_json?: string | null;
    options?: OptionLike[] | null;
    status?: string | null;
    question_order?: number | null;
}

export interface QuestionSlideLike {
    source_type?: string | null;
    question_slide?: QuestionLike | null;
    quiz_slide?: { questions?: QuestionLike[] | null } | null;
}

export interface BoardQuestionOption {
    id: string;
    html: string;
    correct: boolean;
}

export interface BoardQuestion {
    passageHtml: string;
    html: string;
    options: BoardQuestionOption[];
    /** The answer of a question without options (a number, a word, a model answer). */
    answerHtml: string;
    explanationHtml: string;
    /** True when there is something to reveal. */
    hasAnswer: boolean;
}

function html(value: RichTextLike | null | undefined): string {
    return typeof value?.content === 'string' ? value.content : '';
}

function escapeHtml(value: string): string {
    return value
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

interface AnswerKey {
    optionIds: string[];
    answerHtml: string;
}

/** The answer key in any of the shapes the slide editors write. Never throws. */
export function readAnswerKey(json: string | null | undefined): AnswerKey {
    const none: AnswerKey = { optionIds: [], answerHtml: '' };
    if (!json || typeof json !== 'string') return none;
    let raw: unknown;
    try {
        raw = JSON.parse(json);
    } catch (e) {
        return none;
    }
    if (!raw || typeof raw !== 'object') return none;
    const top = raw as Record<string, unknown>;
    const data = (top.data && typeof top.data === 'object' ? top.data : {}) as Record<
        string,
        unknown
    >;
    const ids = Array.isArray(data.correctOptionIds)
        ? data.correctOptionIds
        : Array.isArray(top.correct)
          ? top.correct
          : [];
    const optionIds = ids.filter((id) => id !== null && id !== undefined).map((id) => String(id));
    let answerHtml = '';
    if (Array.isArray(data.validAnswers) && data.validAnswers.length) {
        answerHtml = escapeHtml(data.validAnswers.map((value) => String(value)).join(', '));
    } else if (typeof data.answer === 'string') {
        answerHtml = escapeHtml(data.answer);
    } else if (data.answer && typeof data.answer === 'object') {
        const content = (data.answer as RichTextLike).content;
        if (typeof content === 'string') answerHtml = content;
    }
    return { optionIds, answerHtml };
}

function toBoardQuestion(question: QuestionLike): BoardQuestion {
    const key = readAnswerKey(question.auto_evaluation_json);
    const options = (question.options || [])
        .filter((option) => !!option)
        .map((option, index) => {
            const id = option.id ? String(option.id) : String(index);
            return { id, html: html(option.text), correct: key.optionIds.indexOf(id) >= 0 };
        });
    const explanationHtml = html(question.explanation_text_data) || html(question.explanation_text);
    return {
        passageHtml: html(question.parent_rich_text),
        html: html(question.text_data) || html(question.text),
        options,
        answerHtml: options.length ? '' : key.answerHtml,
        explanationHtml,
        hasAnswer:
            options.some((option) => option.correct) ||
            (!options.length && !!key.answerHtml) ||
            !!explanationHtml.replace(/<[^>]*>/g, '').trim(),
    };
}

/** The questions of a QUESTION slide (one) or a QUIZ slide (in order). Empty when the slide holds none. */
export function boardQuestionsOf(slide: QuestionSlideLike | null | undefined): BoardQuestion[] {
    if (!slide) return [];
    const type = (slide.source_type || '').toUpperCase();
    if (type === 'QUIZ' || (!slide.question_slide && slide.quiz_slide)) {
        return (slide.quiz_slide?.questions || [])
            .filter((question) => !!question && (question.status || '').toUpperCase() !== 'DELETED')
            .slice()
            .sort((a, b) => (a.question_order ?? 0) - (b.question_order ?? 0))
            .map(toBoardQuestion);
    }
    return slide.question_slide ? [toBoardQuestion(slide.question_slide)] : [];
}

/** The question to show for a saved index (kept inside the list). */
export function clampQuestionIndex(index: number, count: number): number {
    if (!(count > 0)) return 0;
    const whole = typeof index === 'number' && isFinite(index) ? Math.floor(index) : 0;
    return Math.min(count - 1, Math.max(0, whole));
}

/** A, B, C … for an option's position. */
export function optionLetter(index: number): string {
    return index >= 0 && index < 26 ? String.fromCharCode(65 + index) : String(index + 1);
}
