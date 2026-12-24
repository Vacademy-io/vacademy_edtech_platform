import { TextAa } from '@phosphor-icons/react';
import type { AssignmentTypedAnswer } from '@/types/study-library/user-slide-activity-response-type';

/**
 * What the learner typed into the assignment's own questions (long answer, one word, numeric)
 * or chose (MCQ, true/false), with each question as it read when they submitted.
 */
export const AssignmentTypedAnswers = ({ answers }: { answers: AssignmentTypedAnswer[] }) => {
    if (answers.length === 0) return null;
    return (
        <div className="flex flex-col gap-2">
            <span className="text-caption font-semibold uppercase tracking-wide text-neutral-500">
                Typed Answers ({answers.length})
            </span>
            <ol className="flex flex-col gap-2">
                {answers.map((answer, index) => {
                    const chosen = answer.selected_option_texts ?? [];
                    return (
                        <li
                            key={answer.question_id}
                            className="rounded-md border border-neutral-200 bg-white px-3 py-2.5"
                        >
                            <p className="text-xs font-medium text-neutral-700">
                                {index + 1}. {answer.question_text || 'Question'}
                            </p>
                            {answer.answer_text ? (
                                <p className="mt-1.5 whitespace-pre-wrap break-words text-sm text-neutral-900">
                                    {answer.answer_text}
                                </p>
                            ) : chosen.length > 0 ? (
                                <ul className="mt-1.5 flex flex-wrap gap-1.5">
                                    {chosen.map((option, i) => (
                                        <li
                                            key={`${answer.question_id}-${i}`}
                                            className="rounded-full bg-neutral-100 px-2.5 py-0.5 text-xs text-neutral-800"
                                        >
                                            {option}
                                        </li>
                                    ))}
                                </ul>
                            ) : (
                                <p className="mt-1.5 flex items-center gap-1 text-xs text-neutral-400">
                                    <TextAa size={12} /> No answer
                                </p>
                            )}
                        </li>
                    );
                })}
            </ol>
        </div>
    );
};
