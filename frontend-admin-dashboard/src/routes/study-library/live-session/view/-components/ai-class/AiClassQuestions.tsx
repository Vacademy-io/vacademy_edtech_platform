import { CheckCircle } from '@phosphor-icons/react';
import { Progress } from '@/components/ui/progress';
import { useAiClassText } from '../../../-components/ai-class/useAiClassText';
import type { AiClassRound } from '../../../-services/ai-class';
import { tallyRound } from '../../../-utils/ai-class';

/** Every question the class asked, with how it was answered. */
export function AiClassQuestions({ rounds }: { rounds: AiClassRound[] }) {
    const { t } = useAiClassText();
    return (
        <section className="flex flex-col gap-3">
            <h4 className="text-body font-semibold text-neutral-700">{t('report.questions')}</h4>
            {rounds.length === 0 ? (
                <p className="text-body text-neutral-500">{t('report.questionsNone')}</p>
            ) : (
                <ol className="grid gap-3 lg:grid-cols-2">
                    {rounds.map((round) => (
                        <QuestionTally key={round.round_id} round={round} />
                    ))}
                </ol>
            )}
        </section>
    );
}

function QuestionTally({ round }: { round: AiClassRound }) {
    const { t } = useAiClassText();
    const tally = tallyRound(round);
    // The answer is written out only when no option below already carries the mark.
    const writtenAnswer =
        round.graded && !tally.options.some((option) => option.right) ? round.correct_text : null;

    return (
        <li className="flex flex-col gap-3 rounded-md border border-neutral-200 p-4">
            <div className="flex flex-wrap items-baseline justify-between gap-x-3 text-caption text-neutral-500">
                <span>
                    {round.number > 0
                        ? t('report.question', { number: round.number })
                        : t('report.quickGuess')}
                </span>
                <span className="font-semibold text-neutral-700">
                    {round.graded
                        ? tally.percentRight === null
                            ? null
                            : t('report.percentRight', { percent: tally.percentRight })
                        : t('report.notMarked')}
                </span>
            </div>
            <p className="break-words text-body font-semibold text-neutral-700">{round.prompt}</p>
            {tally.options.length > 0 ? (
                <ul className="flex flex-col gap-2">
                    {tally.options.map((option, index) => (
                        <li key={index} className="flex flex-col gap-1">
                            <div className="flex items-start justify-between gap-3 text-body text-neutral-600">
                                <span className="flex min-w-0 items-start gap-1.5 break-words">
                                    {option.text}
                                    {option.right ? (
                                        <span className="flex shrink-0 items-center gap-1 text-caption font-semibold text-success-600">
                                            <CheckCircle size={14} weight="fill" />
                                            {t('report.rightAnswer')}
                                        </span>
                                    ) : null}
                                </span>
                                <span className="shrink-0">
                                    {t('report.optionTally', {
                                        count: option.count,
                                        percent: option.percent,
                                    })}
                                </span>
                            </div>
                            <Progress
                                value={option.percent}
                                aria-hidden
                                className="h-2 border border-neutral-200"
                            />
                        </li>
                    ))}
                </ul>
            ) : null}
            {writtenAnswer ? (
                <p className="text-body text-neutral-600">
                    {t('report.rightAnswerIs', { answer: writtenAnswer })}
                </p>
            ) : null}
            <p className="text-caption text-neutral-500">
                {t('report.answeredOf', { answered: tally.answered, people: tally.people })}
            </p>
        </li>
    );
}
