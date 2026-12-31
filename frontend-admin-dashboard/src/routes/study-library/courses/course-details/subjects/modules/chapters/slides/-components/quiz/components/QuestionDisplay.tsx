import { sanitizeContentHtml } from '@/lib/sanitize-content-html';
import React, { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { TransformedQuestion } from '../types';
import { CaretDown, CaretUp, PencilSimple, Trash } from '@phosphor-icons/react';
import { cn, isRichTextEmpty } from '@/lib/utils';
import { actionName } from '@/lib/action-names';
import { codeToWords } from '@/lib/formatters';
import { normaliseNumericTolerance } from '@/routes/assessment/question-papers/-utils/numeric-tolerance';
import { useFormContext } from 'react-hook-form';
import { isCbeQuestionType } from '@/routes/assessment/question-papers/-utils/cbe-question';
import { CbeQuestionSummary } from '@/routes/assessment/question-papers/-components/QuestionPaperTemplatesTypes/CbeResponse/cbe-question-summary';

interface QuestionDisplayProps {
    question: TransformedQuestion;
    /**
     * Index of this question in the full form array, including soft-deleted rows.
     * Used only to address the question in onEdit/onDelete — never for display.
     */
    questionIndex: number;
    /** 1-based position among the visible (non-deleted) questions. */
    displayNumber: number;
    onEdit: (index: number) => void;
    onDelete: (index: number) => void;
}

const QuestionDisplay: React.FC<QuestionDisplayProps> = ({
    question,
    questionIndex,
    displayNumber,
    onEdit,
    onDelete,
}) => {
    const { t } = useTranslation('studyLibraryQuestionDisplay');
    const { t: tKind } = useTranslation('assessmentSubmissionReview');
    // The quiz editor renders this inside its form; the CBE summary reads the question from it.
    const formContext = useFormContext();
    const isCbe = isCbeQuestionType(question.questionType);

    const renderOptions = (options: Array<{ id: string; name: string; isSelected: boolean }>) => {
        const correctCount = options.filter((opt) => opt.isSelected).length;
        return (
            <div className="mt-3 space-y-2">
                <div className="text-caption font-medium text-neutral-600">{t('optionsLabel')}</div>
                <div role="list" className="grid grid-cols-1 gap-x-6 sm:grid-cols-2">
                    {options.map((option, optionIndex) => (
                        <div
                            key={optionIndex}
                            role="listitem"
                            className="flex items-start gap-2 py-1.5 text-body"
                        >
                            <span
                                className={cn(
                                    'w-4 shrink-0 font-medium',
                                    option.isSelected ? 'text-success-700' : 'text-neutral-500'
                                )}
                            >
                                {String.fromCharCode(65 + optionIndex)}
                            </span>
                            <div
                                className="min-w-0 flex-1 text-neutral-900"
                                dangerouslySetInnerHTML={{
                                    __html: sanitizeContentHtml(option.name || ''),
                                }}
                            />
                            {option.isSelected && (
                                <span className="shrink-0 text-caption font-medium text-success-700">
                                    {t('correct')}
                                </span>
                            )}
                        </div>
                    ))}
                </div>
                <div className="text-caption text-neutral-600">
                    <span className="font-medium">
                        {t('correctAnswerLabel', { count: correctCount })}{' '}
                    </span>
                    {options
                        .map((option, index) =>
                            option.isSelected ? String.fromCharCode(65 + index) : null
                        )
                        .filter(Boolean)
                        .join(', ')}
                </div>
            </div>
        );
    };

    const renderSubjectiveAnswer = (
        answerText: string | undefined,
        label: string = t('correctAnswerSingularLabel')
    ) => {
        const hasAnswer =
            answerText && answerText.trim() !== '' && answerText !== 'No answer provided';
        return (
            <div className="mt-3 space-y-2">
                <div className="text-caption font-medium text-neutral-600">{label}</div>
                <div
                    className={cn(
                        'rounded-md border border-neutral-200 bg-neutral-50 p-3 text-body',
                        hasAnswer ? 'text-neutral-900' : 'text-neutral-600'
                    )}
                >
                    <div
                        dangerouslySetInnerHTML={{
                            __html: sanitizeContentHtml(hasAnswer ? answerText : `<em>${t('noAnswerProvided')}</em>`),
                        }}
                    />
                </div>
            </div>
        );
    };

    const renderNumericAnswer = (validAnswers: (number | string)[]) => {
        const tolerance = normaliseNumericTolerance(question.numericTolerance);
        return (
            <div className="mt-3 space-y-2">
                <div className="text-caption font-medium text-neutral-600">{t('correctAnswersLabel')}</div>
                <div className="flex flex-wrap gap-2">
                    {validAnswers.map((answer, answerIndex) => (
                        <div
                            key={answerIndex}
                            className="rounded-full bg-success-50 px-2 py-0.5 text-caption font-medium text-success-700"
                        >
                            {answer}
                        </div>
                    ))}
                </div>
                {tolerance !== undefined && (
                    <div className="text-xs text-neutral-600">
                        {t('toleranceLabel', { value: tolerance })}
                    </div>
                )}
            </div>
        );
    };

    const renderCorrectAnswerIndex = (validAnswers: (number | string)[], questionType: string) => {
        if (!validAnswers || validAnswers.length === 0) return null;

        return (
            <div className="mt-3 space-y-2">
                <div className="text-caption font-medium text-neutral-600">{t('correctAnswersLabel')}</div>
                <div className="flex flex-wrap gap-2">
                    {validAnswers.map((answerIndex, index) => (
                        <div
                            key={index}
                            className="rounded-full bg-success-50 px-2 py-0.5 text-caption font-medium text-success-700"
                        >
                            {typeof answerIndex === 'number'
                                ? t('optionWithIndex', {
                                      letter: String.fromCharCode(65 + answerIndex),
                                      index: answerIndex,
                                  })
                                : t('optionId', { id: answerIndex })}
                        </div>
                    ))}
                </div>
            </div>
        );
    };

    const renderExplanation = (explanation: string) => {
        if (isRichTextEmpty(explanation)) return null;

        return (
            <div className="mt-4 space-y-2">
                <div className="text-caption font-medium text-neutral-600">{t('explanationLabel')}</div>
                <div className="rounded-md border border-neutral-200 bg-neutral-50 p-3 text-xs">
                    <div
                        className="text-slate-700"
                        dangerouslySetInnerHTML={{
                            __html: sanitizeContentHtml(explanation),
                        }}
                    />
                </div>
            </div>
        );
    };

    // Passage show more/less logic
    const [showFullPassage, setShowFullPassage] = useState(false);
    const getPassageText = (html: string) => {
        const tmp = new DOMParser().parseFromString(html, 'text/html').body;
        return tmp.innerText || tmp.textContent || '';
    };
    const passageText = question.parentRichTextContent
        ? getPassageText(question.parentRichTextContent)
        : '';
    const passageCharLimit = 120;
    const passageIsLong = passageText.length > passageCharLimit;
    const passageToShow =
        showFullPassage || !passageIsLong
            ? question.parentRichTextContent || ''
            : question.parentRichTextContent
              ? (() => {
                    // Find the cutoff point in the HTML for the first N chars of plain text
                    let count = 0;
                    let cutoffIdx = 0;
                    const tmp = new DOMParser().parseFromString(
                        question.parentRichTextContent,
                        'text/html'
                    ).body;
                    const walker = document.createTreeWalker(tmp, NodeFilter.SHOW_TEXT, null);
                    let node;
                    while ((node = walker.nextNode()) && count < passageCharLimit) {
                        const text = node.textContent || '';
                        if (count + text.length > passageCharLimit) {
                            cutoffIdx += passageCharLimit - count;
                            count = passageCharLimit;
                            break;
                        } else {
                            count += text.length;
                            cutoffIdx += text.length;
                        }
                    }
                    // Fallback: just use substring of plain text if HTML is too complex
                    if (cutoffIdx === 0) return passageText.slice(0, passageCharLimit) + '...';
                    // Otherwise, slice the HTML string at the cutoff point
                    // This is a best-effort and may break HTML if tags are not closed
                    return passageText.slice(0, passageCharLimit) + '...';
                })()
              : '';

    return (
        <div className="relative flex flex-col gap-3 rounded-lg border border-neutral-200 bg-white p-4">
            <div className="flex items-center justify-between">
                <div className="flex items-baseline gap-3">
                    <div className="min-w-4 text-body font-semibold tabular-nums text-neutral-900">
                        {displayNumber}
                    </div>
                    {/* Inline label next to number */}
                    {question.questionType === 'CMCQS' ||
                    question.questionType === 'CMCQM' ||
                    question.questionType === 'CNUMERIC' ? (
                        <span className="text-caption text-neutral-600">
                            {t('passageLabel')}
                        </span>
                    ) : (
                        <span className="text-caption text-neutral-600">
                            {t('questionLabel')}
                        </span>
                    )}
                </div>

                <div className="flex items-center gap-2">
                    <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">
                        {tKind(`type.${question.questionType}`, {
                            defaultValue: codeToWords(question.questionType),
                        })}
                    </span>
                    {question.marks != null && (
                        <span className="text-caption text-neutral-600">
                            {t('marksBadge', { count: question.marks })}
                        </span>
                    )}
                    <button
                        type="button"
                        title={actionName('edit')}
                        className="flex size-8 items-center justify-center rounded-md text-neutral-600 hover:bg-neutral-100 hover:text-neutral-900"
                        onClick={() => onEdit(questionIndex)}
                    >
                        <PencilSimple className="size-4" />
                    </button>
                    <button
                        type="button"
                        title={actionName('delete')}
                        className="flex size-8 items-center justify-center rounded-md text-neutral-600 hover:bg-danger-50 hover:text-danger-600"
                        onClick={() => onDelete(questionIndex)}
                    >
                        <Trash className="size-4" />
                    </button>
                </div>
            </div>

            {/* rich-text-content applies table/list/blockquote styling to read-only
                rich-text HTML (questions, options, explanation, passage) so tables
                render with borders here just like in the editor. */}
            <div className="rich-text-content ms-7">
                {/* Show comprehension passage, question, and explanation for comprehension question types */}
                {question.questionType === 'CMCQS' ||
                question.questionType === 'CMCQM' ||
                question.questionType === 'CNUMERIC' ? (
                    <>
                        {question.parentRichTextContent && (
                            <div className="mb-3">
                                <div
                                    className="text-sm text-neutral-700"
                                    style={{ whiteSpace: 'pre-line' }}
                                >
                                    <div
                                        dangerouslySetInnerHTML={{
                                            __html: sanitizeContentHtml(passageToShow),
                                        }}
                                    />
                                    {passageIsLong && (
                                        <button
                                            type="button"
                                            className="ms-1 mt-1 flex items-center gap-1 text-xs text-primary-600 underline hover:text-primary-700 focus:outline-none"
                                            onClick={() => setShowFullPassage((prev) => !prev)}
                                        >
                                            {showFullPassage ? t('showLess') : t('showMore')}
                                            {showFullPassage ? (
                                                <CaretUp size={14} />
                                            ) : (
                                                <CaretDown size={14} />
                                            )}
                                        </button>
                                    )}
                                </div>
                            </div>
                        )}
                        {/* Add Question label above question card for comprehension types */}
                        <div className="mb-1 text-caption font-medium text-neutral-600">
                            {t('questionLabel')}
                        </div>
                        <div className="mb-3">
                            <div className="text-body text-neutral-900">
                                <div
                                    dangerouslySetInnerHTML={{
                                        __html: sanitizeContentHtml(question.questionName || ''),
                                    }}
                                />
                            </div>
                        </div>
                        {/* Options/Answers and Explanation will be rendered below */}
                    </>
                ) : isCbe && formContext ? (
                    // Spreadsheet & Written Response: scenario, requirements and parts with their marks.
                    <CbeQuestionSummary
                        form={formContext}
                        basePath={`questions.${questionIndex}`}
                        className="mb-3"
                    />
                ) : (
                    <>
                        <div className="mb-3">
                            <div className="text-body text-neutral-900">
                                <div
                                    dangerouslySetInnerHTML={{
                                        __html: sanitizeContentHtml(question.questionName || t('untitledQuestion')),
                                    }}
                                />
                            </div>
                        </div>
                        {/* Options/Answers and Explanation will be rendered below */}
                    </>
                )}

                {/* Display Answer Options based on question type */}
                {(question.questionType === 'MCQS' || question.questionType === 'CMCQS') &&
                    question.singleChoiceOptions &&
                    question.singleChoiceOptions.length > 0 &&
                    renderOptions(question.singleChoiceOptions)}

                {(question.questionType === 'MCQM' || question.questionType === 'CMCQM') &&
                    question.multipleChoiceOptions &&
                    question.multipleChoiceOptions.length > 0 &&
                    renderOptions(question.multipleChoiceOptions)}

                {question.questionType === 'TRUE_FALSE' &&
                    question.trueFalseOptions &&
                    question.trueFalseOptions.length > 0 &&
                    renderOptions(question.trueFalseOptions)}

                {/* Show message when options are expected but not found */}
                {(question.questionType === 'MCQS' || question.questionType === 'CMCQS') &&
                    (!question.singleChoiceOptions ||
                        question.singleChoiceOptions.length === 0) && (
                        <div className="mt-3 space-y-2">
                            <div className="text-caption text-warning-700">
                                <span className="font-medium">{t('noteLabel')} </span>
                                {t('noOptionsFound', { type: question.questionType })}
                            </div>
                            {question.validAnswers &&
                                renderCorrectAnswerIndex(
                                    question.validAnswers,
                                    question.questionType
                                )}
                        </div>
                    )}

                {(question.questionType === 'MCQM' || question.questionType === 'CMCQM') &&
                    (!question.multipleChoiceOptions ||
                        question.multipleChoiceOptions.length === 0) && (
                        <div className="mt-3 space-y-2">
                            <div className="text-caption text-warning-700">
                                <span className="font-medium">{t('noteLabel')} </span>
                                {t('noOptionsFound', { type: question.questionType })}
                            </div>
                            {question.validAnswers &&
                                renderCorrectAnswerIndex(
                                    question.validAnswers,
                                    question.questionType
                                )}
                        </div>
                    )}

                {question.questionType === 'TRUE_FALSE' &&
                    (!question.trueFalseOptions || question.trueFalseOptions.length === 0) && (
                        <div className="mt-3 space-y-2">
                            <div className="text-caption text-warning-700">
                                <span className="font-medium">{t('noteLabel')} </span>
                                {t('noTrueFalseOptionsFound')}
                            </div>
                            {question.validAnswers &&
                                renderCorrectAnswerIndex(
                                    question.validAnswers,
                                    question.questionType
                                )}
                        </div>
                    )}

                {(question.questionType === 'NUMERIC' || question.questionType === 'CNUMERIC') &&
                    question.validAnswers &&
                    question.validAnswers.length > 0 &&
                    renderNumericAnswer(question.validAnswers)}

                {(question.questionType === 'LONG_ANSWER' ||
                    question.questionType === 'ONE_WORD') &&
                    renderSubjectiveAnswer(question.subjectiveAnswerText || '')}
                {/* Move explanation rendering here, after options/answers */}
                {renderExplanation(question.explanation || '')}
            </div>
        </div>
    );
};

export default QuestionDisplay;
