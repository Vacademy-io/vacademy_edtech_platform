import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CaretRight, WarningCircle } from '@phosphor-icons/react';
import type { ColumnDef } from '@tanstack/react-table';
import { MyTable, type TableData } from '@/components/design-system/table';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { quizResultsOverviewQueryOptions } from '../../-services/quiz-results-services';
import QuizResultsOverview from './QuizResultsOverview';
import {
    DEPTH_LEVELS,
    buildGroups,
    matchesScope,
    type DepthGroup,
    type DepthLevel,
    type DepthScope,
} from './quiz-results-rollup';
import {
    QuizResultsMessage,
    ScoreMeter,
    formatPercent,
    formatRelative,
    scoreToneOf,
} from './quiz-results-shared';

const STORAGE_KEY = 'quiz-results-depth';

const isDepthLevel = (value: string | null): value is DepthLevel =>
    value !== null && (DEPTH_LEVELS as string[]).includes(value);

/** The level a click on a row of `level` opens. */
const NEXT_LEVEL: Record<DepthLevel, DepthLevel> = {
    SUBJECT: 'MODULE',
    MODULE: 'CHAPTER',
    CHAPTER: 'QUIZ',
    QUIZ: 'QUIZ',
};

/**
 * Quiz-wise view at a chosen depth: Subject, Module, Chapter or Quiz.
 *
 * Every level shows the same measures, rolled up from the quizzes beneath it. Clicking a
 * row narrows to that row and moves one level down, so a teacher can start at the whole
 * course and walk Subject -> Module -> Chapter -> Quiz; the level switch jumps straight to
 * any depth. The Quiz level is the existing quiz list, unchanged apart from being
 * filtered to whatever was narrowed to.
 */
export default function QuizResultsDepthView({
    batchId,
    onOpenQuiz,
}: {
    batchId: string;
    onOpenQuiz: (slideId: string) => void;
}) {
    const { t } = useTranslation('studyLibraryQuizResultsDepth');
    const { data, isLoading, error, refetch } = useQuery(quizResultsOverviewQueryOptions(batchId));
    const quizzes = useMemo(() => data?.quizzes ?? [], [data]);

    const [level, setLevel] = useState<DepthLevel>(() => {
        try {
            const stored = localStorage.getItem(STORAGE_KEY);
            return isDepthLevel(stored) ? stored : 'QUIZ';
        } catch {
            return 'QUIZ';
        }
    });
    const [scope, setScope] = useState<DepthScope>({});
    const [trail, setTrail] = useState<{ label: string; level: DepthLevel }[]>([]);

    // A course with no subjects (or no modules) would offer a level with a single
    // "Not mapped" row. Hide the level rather than offer a dead end.
    const availableLevels = useMemo(
        () =>
            DEPTH_LEVELS.filter((option) => {
                if (option === 'QUIZ') return true;
                const groups = buildGroups(quizzes, option);
                return groups.some((group) => group.name !== null);
            }),
        [quizzes]
    );
    const activeLevel = availableLevels.includes(level) ? level : 'QUIZ';

    const chooseLevel = (next: DepthLevel) => {
        setLevel(next);
        // Jumping straight to a depth means "show me everything at that depth".
        setScope({});
        setTrail([]);
        try {
            localStorage.setItem(STORAGE_KEY, next);
        } catch {
            // Remembering the choice is not worth failing the render for.
        }
    };

    const drillInto = (group: DepthGroup) => {
        setScope((previous) => ({ ...previous, ...group.scope }));
        setTrail((previous) => [
            ...previous,
            { label: group.name ?? t('notMapped'), level: group.level },
        ]);
        setLevel(NEXT_LEVEL[group.level]);
    };

    const goToTrail = (index: number) => {
        // index -1 = back to the top. Rebuild the scope from the trail that survives.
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

    const scoped = useMemo(
        () => quizzes.filter((quiz) => matchesScope(quiz, scope)),
        [quizzes, scope]
    );
    const groups = useMemo(
        () => (activeLevel === 'QUIZ' ? [] : buildGroups(scoped, activeLevel)),
        [scoped, activeLevel]
    );

    const levelLabel: Record<DepthLevel, string> = {
        SUBJECT: t('level.subject'),
        MODULE: t('level.module'),
        CHAPTER: t('level.chapter'),
        QUIZ: t('level.quiz'),
    };

    const columns = useMemo<ColumnDef<DepthGroup>[]>(
        () => [
            {
                id: 'name',
                header: levelLabel[activeLevel],
                size: 260,
                accessorFn: (row) => row.name ?? '',
                cell: ({ row }) => {
                    const group = row.original;
                    return (
                        <div className="min-w-0">
                            <div className="truncate font-medium text-neutral-700">
                                {group.name ?? t('notMapped')}
                            </div>
                            {group.parentPath.length > 0 && (
                                <div className="truncate text-caption text-neutral-400">
                                    {group.parentPath.join(' › ')}
                                </div>
                            )}
                        </div>
                    );
                },
            },
            {
                id: 'quizzes',
                header: () => <div className="text-end">{t('header.quizzes')}</div>,
                size: 100,
                accessorFn: (row) => row.quizCount,
                cell: ({ row }) => (
                    <div className="text-end tabular-nums">
                        <div className="text-neutral-700">{row.original.quizCount}</div>
                        {row.original.quizzesNotStarted > 0 && (
                            <div className="text-caption text-neutral-400">
                                {t('notStarted', { count: row.original.quizzesNotStarted })}
                            </div>
                        )}
                    </div>
                ),
            },
            {
                id: 'participation',
                header: t('header.participation'),
                size: 170,
                accessorFn: (row) => row.participationPercent ?? -1,
                cell: ({ row }) => {
                    const group = row.original;
                    return (
                        <ScoreMeter
                            percent={group.participationPercent}
                            // Coverage, not a grade: no green/red judgement.
                            tone={group.attemptedPairs === 0 ? 'none' : 'neutral'}
                            label={formatPercent(group.participationPercent)}
                            subLabel={t('attemptsOf', {
                                done: group.attemptedPairs,
                                total: group.quizCount * group.enrolledLearners,
                            })}
                        />
                    );
                },
            },
            {
                id: 'avgScore',
                header: t('header.avgScore'),
                size: 160,
                accessorFn: (row) => row.avgScorePercent ?? -1,
                cell: ({ row }) =>
                    row.original.attemptedPairs === 0 ? (
                        <span className="text-caption text-neutral-400">{t('noAttempts')}</span>
                    ) : (
                        <ScoreMeter
                            percent={row.original.avgScorePercent}
                            tone={scoreToneOf(row.original.avgScorePercent)}
                        />
                    ),
            },
            {
                id: 'passed',
                header: () => <div className="text-end">{t('header.passed')}</div>,
                size: 100,
                accessorFn: (row) => row.passedLearners ?? -1,
                cell: ({ row }) =>
                    row.original.passedLearners === null ? (
                        <div className="text-end text-caption text-neutral-400">
                            {t('noPassMark')}
                        </div>
                    ) : (
                        <div className="text-end tabular-nums text-neutral-700">
                            {row.original.passedLearners} / {row.original.passMarkAttempts}
                        </div>
                    ),
            },
            {
                id: 'weakest',
                header: t('header.weakest'),
                size: 220,
                accessorFn: (row) => row.weakestQuizScore ?? 101,
                cell: ({ row }) => {
                    const group = row.original;
                    if (group.weakestQuizScore === null) {
                        return <span className="text-caption text-neutral-400">—</span>;
                    }
                    return (
                        <div className="min-w-0">
                            <div className="truncate text-neutral-700">
                                {group.weakestQuizTitle || t('untitledQuiz')}
                            </div>
                            <div className="flex items-center gap-1 text-caption text-neutral-500">
                                {group.quizzesNeedingAttention > 0 && (
                                    <WarningCircle
                                        className="size-3.5 text-danger-600"
                                        aria-hidden="true"
                                    />
                                )}
                                {t('weakestScore', {
                                    percent: formatPercent(group.weakestQuizScore),
                                })}
                            </div>
                        </div>
                    );
                },
            },
            {
                id: 'lastActivity',
                header: t('header.lastActivity'),
                size: 120,
                accessorFn: (row) => row.lastAttemptAtEpochMillis ?? 0,
                cell: ({ row }) => (
                    <span className="text-caption text-neutral-500">
                        {formatRelative(row.original.lastAttemptAtEpochMillis)}
                    </span>
                ),
            },
        ],
        // levelLabel is rebuilt from t each render; t and the level are the real inputs.
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [t, activeLevel]
    );

    if (error) {
        return (
            <QuizResultsMessage
                tone="danger"
                title={t('error.title')}
                subtitle={t('error.subtitle')}
                action={
                    <MyButton buttonType="secondary" scale="medium" onClick={() => refetch()}>
                        {t('retry')}
                    </MyButton>
                }
            />
        );
    }

    const tableData: TableData<DepthGroup> = {
        content: groups,
        total_pages: 1,
        page_no: 0,
        page_size: Math.max(groups.length, 1),
        total_elements: groups.length,
        last: true,
    };

    const hasScope = trail.length > 0;

    return (
        <div className="flex flex-col gap-4">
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

                {hasScope && (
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
                                <span key={`${step.level}-${index}`} className="flex items-center gap-1">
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
                <QuizResultsOverview batchId={batchId} onOpenQuiz={onOpenQuiz} scope={scope} />
            ) : !isLoading && groups.length === 0 ? (
                <QuizResultsMessage
                    title={t('empty.title')}
                    subtitle={t('empty.subtitle')}
                />
            ) : (
                <>
                    <p className="text-caption text-neutral-500">
                        {t('hint', { level: levelLabel[activeLevel].toLowerCase() })}
                    </p>
                    <MyTable<DepthGroup>
                        data={tableData}
                        columns={columns}
                        isLoading={isLoading}
                        error={null}
                        currentPage={0}
                        scrollable
                        enableColumnPinning={false}
                        onCellClick={(row) => drillInto(row)}
                        className="[&_tbody_tr]:cursor-pointer"
                    />
                </>
            )}
        </div>
    );
}
