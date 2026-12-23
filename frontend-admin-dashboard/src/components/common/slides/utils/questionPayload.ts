/* eslint-disable @typescript-eslint/no-explicit-any */
/**
 * Question slides <-> community-service QuestionDTO, in one place for load, save,
 * quick questions and AI generation.
 *
 * The editor edits single/multiple choice (Quiz slide) and free text (Feedback slide).
 * Other types (ONE_WORD, NUMERIC / NUMERICAL, ...) are shown as a free-text slide whose
 * question type and answer key are kept exactly as loaded, so a load -> save round trip
 * never changes them.
 */
import { SlideTypeEnum } from './types';

export const MULTIPLE_CHOICE_MULTI = 'MCQM';
export const MULTIPLE_CHOICE_SINGLE = 'MCQS';
export const FREE_TEXT = 'LONG_ANSWER';

/** Answer-key fields copied back unchanged for types the editor cannot edit. */
export interface PreservedAnswerKey {
    auto_evaluation_json?: string | null;
    parsed_evaluation_object?: Record<string, unknown> | null;
    evaluation_type?: string | null;
    question_response_type?: string | null;
    options_json?: string | null;
    options?: any[] | null;
}

/** Slide-level fields (beside `elements`) that carry the question type. */
export interface QuestionTypeFields {
    /** Question type as stored on the server (MCQS, MCQM, LONG_ANSWER, ONE_WORD, ...). */
    questionType?: string;
    preservedAnswerKey?: PreservedAnswerKey;
}

/** Free-text types whose type and answer key a load -> save round trip keeps. */
const PRESERVABLE_TYPES = new Set([FREE_TEXT, 'ONE_WORD', 'NUMERIC', 'NUMERICAL']);

const TYPE_LABELS: Record<string, string> = {
    MCQS: 'Single choice',
    MCQM: 'Multiple choice (several correct)',
    LONG_ANSWER: 'Free text',
    ONE_WORD: 'One-word answer',
    NUMERIC: 'Number answer',
    NUMERICAL: 'Number answer',
};

/** Human label for a question type (never the raw enum). */
export function questionTypeLabel(type: string | null | undefined): string {
    if (!type) return 'Question';
    return TYPE_LABELS[type.toUpperCase()] || 'Question';
}

export function isMultipleChoiceType(type: string | null | undefined): boolean {
    const value = (type || '').toUpperCase();
    return value === MULTIPLE_CHOICE_SINGLE || value === MULTIPLE_CHOICE_MULTI;
}

/** True for a free-text slide whose type/answer key is kept read-only. */
export function hasPreservedAnswerKey(slide: any): boolean {
    const type = String(slide?.questionType || '').toUpperCase();
    return (
        slide?.type === SlideTypeEnum.Feedback &&
        !!type &&
        type !== FREE_TEXT &&
        !!slide?.preservedAnswerKey
    );
}

/** A quiz slide with no correct option is a poll (ungraded on the server). */
export function isPollQuiz(slide: any): boolean {
    if (slide?.type !== SlideTypeEnum.Quiz) return false;
    const options: any[] = slide?.elements?.singleChoiceOptions || [];
    return !options.some((option) => option?.isSelected);
}

function correctIdsFromEvaluation(json: string | null | undefined): string[] {
    if (!json) return [];
    try {
        const parsed = JSON.parse(json);
        const ids = parsed?.data?.correctOptionIds || parsed?.data?.correct_option_ids;
        return Array.isArray(ids) ? ids.map(String) : [];
    } catch (error) {
        console.error('Failed to parse auto_evaluation_json', error);
        return [];
    }
}

/** QuestionDTO from the server -> the slide fields the editor keeps. */
export function slideFromQuestion(questionData: any): {
    type: SlideTypeEnum;
    questionId: string | undefined;
    elements: Record<string, any>;
} & QuestionTypeFields {
    const questionType = String(questionData?.question_type || FREE_TEXT).toUpperCase();
    const isChoice = isMultipleChoiceType(questionType);
    const timeLimit = (Number(questionData?.default_question_time_mins) || 1) * 60;

    if (isChoice) {
        const correctIds = correctIdsFromEvaluation(questionData?.auto_evaluation_json);
        return {
            type: SlideTypeEnum.Quiz,
            questionId: questionData?.id,
            questionType,
            elements: {
                questionName: questionData?.text?.content || '',
                singleChoiceOptions: (questionData?.options || []).map((opt: any, index: number) => ({
                    id: opt.id,
                    name: opt.text?.content || '',
                    isSelected:
                        correctIds.includes(String(opt.id)) ||
                        correctIds.includes(String(opt.preview_id)) ||
                        (typeof opt.option_order === 'number' &&
                            correctIds.includes(String(opt.option_order + 1))) ||
                        correctIds.includes(String(index + 1)),
                })),
                feedbackAnswer: '',
                timeLimit,
            },
        };
    }

    // Only types the server's save path accepts (AddQuestionManager) keep their type and
    // key; anything else is edited and saved as free text, as before.
    if (!PRESERVABLE_TYPES.has(questionType)) {
        return {
            type: SlideTypeEnum.Feedback,
            questionId: questionData?.id,
            questionType: FREE_TEXT,
            elements: {
                questionName: questionData?.text?.content || '',
                feedbackAnswer: '',
                timeLimit,
            },
        };
    }
    const preserved: PreservedAnswerKey | undefined =
        questionType === FREE_TEXT
            ? undefined
            : {
                  auto_evaluation_json: questionData?.auto_evaluation_json ?? null,
                  parsed_evaluation_object: questionData?.parsed_evaluation_object ?? null,
                  evaluation_type: questionData?.evaluation_type ?? null,
                  question_response_type: questionData?.question_response_type ?? null,
                  options_json: questionData?.options_json ?? null,
                  options: Array.isArray(questionData?.options) ? questionData.options : null,
              };
    return {
        type: SlideTypeEnum.Feedback,
        questionId: questionData?.id,
        questionType,
        preservedAnswerKey: preserved,
        elements: {
            questionName: questionData?.text?.content || '',
            feedbackAnswer: '',
            timeLimit,
        },
    };
}

const richText = (content: string) => ({ id: null, type: 'HTML', content });

/**
 * added_question for a slide (QuestionDTO). `isNew` = the question does not exist on the
 * server yet, so no ids are sent.
 */
export function buildQuestionPayload(slide: any, isNew: boolean): Record<string, any> {
    const elements = slide?.elements || {};
    const isQuiz = slide?.type === SlideTypeEnum.Quiz;
    const storedType = String(slide?.questionType || '').toUpperCase();
    const questionId = isNew || !slide?.questionId ? null : slide.questionId;
    const preserved = hasPreservedAnswerKey(slide)
        ? (slide.preservedAnswerKey as PreservedAnswerKey)
        : null;

    const questionType = isQuiz
        ? storedType === MULTIPLE_CHOICE_MULTI
            ? MULTIPLE_CHOICE_MULTI
            : MULTIPLE_CHOICE_SINGLE
        : preserved
          ? storedType
          : FREE_TEXT;

    const choiceOptions: any[] = isQuiz ? elements.singleChoiceOptions || [] : [];
    const correctPreviewIds = choiceOptions
        .map((option, index) => (option?.isSelected ? index + 1 : null))
        .filter((value): value is number => value !== null);

    const optionRows = isQuiz
        ? choiceOptions.map((option, optIndex) => ({
              id: isNew || !option?.id || String(option.id).startsWith('temp') ? null : option.id,
              preview_id: `${optIndex + 1}`,
              question_id: questionId,
              text: richText(option?.name || `Option ${optIndex + 1}`),
              media_id: '',
              option_order: optIndex,
              explanation_text: richText(''),
          }))
        : (preserved?.options || []).map((option: any, optIndex: number) => ({
              ...option,
              id: isNew ? null : option?.id ?? null,
              question_id: questionId,
              preview_id: option?.preview_id ?? `${optIndex + 1}`,
              option_order: option?.option_order ?? optIndex,
          }));

    let autoEvaluationJson: string | null = null;
    let parsedEvaluation: Record<string, unknown> | null = null;
    if (isQuiz) {
        // No correct option = a poll; the server leaves it ungraded.
        autoEvaluationJson = JSON.stringify({
            type: questionType,
            data: { correctOptionIds: correctPreviewIds.map(String) },
        });
        parsedEvaluation =
            questionType === MULTIPLE_CHOICE_MULTI
                ? { correct_options: correctPreviewIds }
                : { correct_option: correctPreviewIds[0] ?? null };
    } else if (preserved) {
        autoEvaluationJson = preserved.auto_evaluation_json ?? null;
        parsedEvaluation = preserved.parsed_evaluation_object ?? null;
    }

    return {
        // Always null: the server's addQuestions skips a question that has an id, which
        // would leave the slide pointing at its content file instead of a question.
        id: null,
        preview_id: '1',
        section_id: null,
        question_order_in_section: 1,
        text: richText(elements.questionName || 'Question text'),
        media_id: '',
        question_response_type: isQuiz
            ? 'AUTO'
            : preserved
              ? preserved.question_response_type || storedType
              : 'MANUAL',
        question_type: questionType,
        access_level: 'public',
        auto_evaluation_json: autoEvaluationJson,
        options_json: preserved ? preserved.options_json ?? null : null,
        parsed_evaluation_object: parsedEvaluation,
        evaluation_type: isQuiz ? 'auto' : preserved ? preserved.evaluation_type || 'auto' : 'manual',
        explanation_text: richText(''),
        parent_rich_text_id: 'prt_001',
        parent_rich_text: richText(''),
        default_question_time_mins: Math.max(1, Math.round((Number(elements.timeLimit) || 60) / 60)),
        options: optionRows,
        errors: [],
        warnings: [],
    };
}

function stripHtml(value: string): string {
    return String(value || '')
        .replace(/<[^>]*>/g, ' ')
        .replace(/\s+/g, ' ')
        .trim();
}

/**
 * One AI-generated question (ai_service presentation prompt: MCQS | MCQM | ONE_WORD |
 * LONG_ANSWER, `correct_options` preview ids, `ans`) -> slide fields, keeping its type.
 */
export function slideFromAiQuestion(
    questionData: any,
    makeOptionId: () => string
): { type: SlideTypeEnum; elements: Record<string, any> } & QuestionTypeFields {
    const questionType = String(questionData?.question_type || FREE_TEXT).toUpperCase();
    const questionName = questionData?.question?.content || '';
    if (isMultipleChoiceType(questionType)) {
        const correct: string[] = (questionData?.correct_options || []).map(String);
        return {
            type: SlideTypeEnum.Quiz,
            questionType,
            elements: {
                questionName,
                singleChoiceOptions: (questionData?.options || []).map((opt: any, index: number) => ({
                    id: makeOptionId(),
                    name: opt?.content || '',
                    isSelected:
                        correct.includes(String(opt?.preview_id)) ||
                        (opt?.preview_id == null && correct.includes(String(index + 1))),
                })),
            },
        };
    }
    if (questionType === 'ONE_WORD') {
        const answer = stripHtml(questionData?.ans || '');
        return {
            type: SlideTypeEnum.Feedback,
            questionType,
            preservedAnswerKey: {
                auto_evaluation_json: JSON.stringify({ type: 'ONE_WORD', data: { answer } }),
                parsed_evaluation_object: null,
                evaluation_type: 'auto',
                question_response_type: 'ONE_WORD',
                options_json: null,
                options: null,
            },
            elements: { questionName, feedbackAnswer: '' },
        };
    }
    return {
        type: SlideTypeEnum.Feedback,
        questionType: FREE_TEXT,
        elements: { questionName, feedbackAnswer: '' },
    };
}
