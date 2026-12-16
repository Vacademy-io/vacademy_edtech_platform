import { useMemo, useState, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretRight, WarningCircle } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import type { LearnerQuizDetailRow } from '../../-types/quiz-results-types';
import {
    DEPTH_LEVELS,
    buildLearnerGroups,
    learnerMatchesScope,
    type DepthLevel,
    type DepthScope,
    type LearnerDepthGroup,
} from './quiz-results-rollup';
import { ScoreMeter, formatPercent, scoreToneOf } from './quiz-results-shared';

const NEXT_LEVEL: Record<DepthLevel, DepthLevel> = {
    SUBJECT: 'MODULE',
    MODULE: 'CHAPTER',
    CHAPTER: 'QUIZ',
    QUIZ: 'QUIZ',
};

/**
 * One learner's quizzes at a chosen depth: Subject, Module, Chapter or Quiz.
 *
 * Mirrors the Quiz-wise depth view, but for a single learner — each row combines the
 * quizzes of that part of the course the learner has sat, so a teacher can see which
 * chapter they are weak in without scanning every quiz. The Quiz level hands back to the
 * existing per-quiz list (via `renderQuizzes`), narrowed to whatever was drilled into.
 */
export default function LearnerDepthSection({
    quizzes,
    renderQuizzes,
}: {
    quizzes: LearnerQuizDetailRow[];
    renderQuizzes: (quizzes: LearnerQuizDetailRow[]) => ReactNode;
}) {
    const { t } = useTranslation('studyLibraryQuizResultsDepth');
    const [level, setLevel] = useState<DepthLevel>('QUIZ');
    const [scope, setScope] = useState<DepthScope>({});
    const [trail, setTrail] = useState<{ label: string; level: DepthLevel }[]>([]);

    const availableLevels = useMemo(
        () =>
            DEPTH_LEVELS.filter(
                (option) =>
                    option === 'QUIZ' ||
                    buildLearnerGroups(quizzes, option).some((group) => group.name !== null)
            ),
        [quizzes]
    );
    const activeLevel = availableLevels.includes(level) ? level : 'QUIZ';

    const scoped = useMemo(
        () => quizzes.filter((quiz) => learnerMatchesScope(quiz, scope)),
        [quizzes, scope]
    );
    const groups = useMemo(
        () => (activeLevel === 'QUIZ' ? [] : buildLearnerGroups(scoped, activeLevel)),
        [scoped, activeLevel]
    );

    const levelLabel: Record<DepthLevel, string> = {
        SUBJECT: t('level.subject'),
        MODULE: t('level.module'),
        CHAPTER: t('level.chapter'),
        QUIZ: t('level.quiz'),
    };

    const chooseLevel = (next: DepthLevel) => {
        setLevel(next);
        setScope({});
        setTrail([]);
    };

    const drillInto = (group: LearnerDepthGroup) => {
        setScope((previous) => ({ ...previous, ...group.scope }));
        setTrail((previous) => [
            ...previous,
            { label: group.name ?? t('notMapped'), level: group.level },
        ]);
        setLevel(NEXT_LEVEL[group.level]);
    };

    const goToTrail = (index: number) => {
        const kept = trail.slice(0, index + 1);
        setTrail(kept);
        if (kept.length === 0) {
            setScope({});
            setLevel(availableLevels[0] ?? 'QUIZ');
            return;
        }
        const keptLevels = new Set(kept.map((step) => step.level));
        setScope((previous) => ({
            subject: keptLevels.has('SUBJECT') ? previous.subject : undefined,
            module: keptLevels.has('MODULE') ? previous.module : undefined,
            chapter: keptLevels.has('CHAPTER') ? previous.chapter : undefined,
        }));
        setLevel(NEXT_LEVEL[kept[kept.length - 1]!.level]);
    };

    // With nothing to group by (a course with no subjects, modules or chapters) the
    // switch would offer only "Quiz" — show the plain list instead of a one-option control.
    if (availableLevels.length <= 1) return <>{renderQuizzes(quizzes)}</>;

    return (
        <div className="flex flex-col gap-3">
            <div className="flex flex-wrap items-center gap-3">
                <div
                    className="inline-flex w-fit gap-1 rounded-lg border border-neutral-200 bg-neutral-50 p-1"
                    role="group"
                    aria-label={t('levelAriaLabel')}
                >
                    {availableLevels.map((option) => {
                        const isActive = activeLevel === option;
                        return (
                            <button
                                key={option}
                                type="button"
                                aria-pressed={isActive}
                                onClick={() => chooseLevel(option)}
                                className={cn(
                                    'cursor-pointer rounded-md px-3 py-1 text-caption transition-colors duration-200',
                                    'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300',
                                    isActive
                                        ? 'bg-white font-semibold text-neutral-800 shadow-sm'
                                        : 'text-neutral-500 hover:text-neutral-700'
                                )}
                            >
                                {levelLabel[option]}
                            </button>
                        );
                    })}
                </div>

                {trail.length > 0 && (
                    <nav
                        aria-label={t('breadcrumbAriaLabel')}
                        className="flex flex-wrap items-center gap-1 text-caption text-neutral-500"
                    >
                        <button
                            type="button"
                            onClick={() => goToTrail(-1)}
                            className="cursor-pointer rounded-sm px-1 text-primary-500 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
                        >
                            {t('allCourse')}
                        </button>
                        {trail.map((step, index) => {
                            const isLast = index === trail.length - 1;
                            return (
                                <span
                                    key={`${step.level}-${index}`}
                                    className="flex items-center gap-1"
                                >
                                    <CaretRight className="size-3" aria-hidden="true" />
                                    {isLast ? (
                                        <span className="font-medium text-neutral-700">
                                            {step.label}
                                        </span>
                                    ) : (
                                        <button
                                            type="button"
                                            onClick={() => goToTrail(index)}
                                            className="cursor-pointer rounded-sm px-1 text-primary-500 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300"
                                        >
                                            {step.label}
                                        </button>
                                    )}
                                </span>
                            );
                        })}
                    </nav>
                )}
            </div>

            {activeLevel === 'QUIZ' ? (
                renderQuizzes(scoped)
            ) : (
                <>
                    <p className="text-caption text-neutral-500">
                        {t('learnerDepth.hint', { level: levelLabel[activeLevel].toLowerCase() })}
                    </p>
                    <ol className="flex flex-col gap-2">
                        {groups.map((group) => (
                            <li key={group.key}>
                                <button
                                    type="button"
                                    onClick={() => drillInto(group)}
                                    className={cn(
                                        'flex w-full cursor-pointer items-center gap-3 rounded-md border border-neutral-200 bg-white px-3 py-2.5 text-start transition-colors duration-200',
                                        'hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300'
                                    )}
                                >
                                    <div className="min-w-0 flex-1">
                                        <p className="truncate text-body font-medium text-neutral-700">
                                            {group.name ?? t('notMapped')}
                                        </p>
                                        <p className="truncate text-caption text-neutral-400">
                                            {group.parentPath.length > 0
                                                ? group.parentPath.join(' › ')
                                                : ' '}
                                        </p>
                                        {group.weakestQuizTitle && group.quizzesAttempted > 1 && (
                                            <p className="mt-0.5 flex items-center gap-1 truncate text-caption text-neutral-500">
                                                {group.weakestQuizScore !== null &&
                                                    group.weakestQuizScore < 50 && (
                                                        <WarningCircle
                                                            className="size-3.5 shrink-0 text-danger-600"
                                                            aria-hidden="true"
                                                        />
                                                    )}
                                                {t('learnerDepth.header.weakest')}:{' '}
                                                {group.weakestQuizTitle} (
                                                {formatPercent(group.weakestQuizScore)})
                                            </p>
                                        )}
                                    </div>

                                    <div className="w-20 shrink-0 text-end tabular-nums">
                                        <p className="text-body text-neutral-700">
                                            {group.quizzesAttempted} / {group.quizCount}
                                        </p>
                                        <p className="text-caption text-neutral-400">
                                            {t('learnerDepth.header.quizzesDone')}
                                        </p>
                                    </div>

                                    <div className="w-32 shrink-0">
                                        {group.quizzesAttempted === 0 ? (
                                            <span className="block text-end text-caption text-neutral-400">
                                                {t('learnerDepth.notAttempted')}
                                            </span>
                                        ) : (
                                            <ScoreMeter
                                                percent={group.avgScorePercent}
                                                tone={scoreToneOf(group.avgScorePercent)}
                                                subLabel={t('learnerDepth.marksOf', {
                                                    obtained: Math.round(group.marksObtained * 100) / 100,
                                                    total: Math.round(group.attemptedMaxMarks * 100) / 100,
                                                })}
                                            />
                                        )}
                                    </div>

                                    <div className="hidden w-16 shrink-0 text-end tabular-nums sm:block">
                                        {group.passMarkQuizzes > 0 ? (
                                            <>
                                                <p className="text-body text-neutral-700">
                                                    {group.passed} / {group.passMarkQuizzes}
                                                </p>
                                                <p className="text-caption text-neutral-400">
                                                    {t('learnerDepth.header.passed')}
                                                </p>
                                            </>
                                        ) : null}
                                    </div>

                                    <CaretRight
                                        className="size-4 shrink-0 text-neutral-400"
                                        aria-hidden="true"
                                    />
                                </button>
                            </li>
                        ))}
                    </ol>
                </>
            )}
        </div>
    );
}
