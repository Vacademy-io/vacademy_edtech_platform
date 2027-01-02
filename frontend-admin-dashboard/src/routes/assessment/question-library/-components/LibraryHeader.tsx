import { useTranslation } from 'react-i18next';
import { FileXls, Files, Plus, Tag } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import type { LibraryNode, LibrarySummary } from '../-services/question-library-services';
import { DIFFICULTIES, difficultyBar } from './library-constants';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { EmptyState } from '@/components/design-system/empty-state';
import { Highlights } from '@/components/design-system/highlights';

/** One stacked bar for an EASY/MEDIUM/HARD split, with a legend unless compact. */
export const DifficultyBar = ({
    counts,
    compact = false,
}: {
    counts: Record<string, number>;
    /** Bar only, for cards. */
    compact?: boolean;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const total = DIFFICULTIES.reduce((sum, level) => sum + (counts[level] ?? 0), 0);
    if (total === 0) {
        return <span className="text-caption text-neutral-500">{t('stats.noDifficulty')}</span>;
    }
    return (
        <div className="flex flex-col gap-2">
            <div className="flex h-2 w-full overflow-hidden rounded-full bg-neutral-100">
                {DIFFICULTIES.map((level) =>
                    counts[level] ? (
                        <div
                            key={level}
                            className={cn('h-full', difficultyBar[level])}
                            // Data-driven share of the bar; no token can express it.
                            style={{ width: `${(counts[level] / total) * 100}%` }}
                        />
                    ) : null
                )}
            </div>
            {!compact && (
                <div className="flex flex-wrap gap-3 text-caption text-neutral-600">
                    {DIFFICULTIES.map((level) => (
                        <span key={level} className="flex items-center gap-1">
                            <span className={cn('size-2 rounded-full', difficultyBar[level])} />
                            {t(`difficulty.${level}`)} {counts[level] ?? 0}
                        </span>
                    ))}
                </div>
            )}
        </div>
    );
};

/** What an institute sees until the library has content: one message, and how it will work. */
export const LibraryComingSoon = () => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const steps = [
        { title: t('comingSoon.pickTitle'), text: t('comingSoon.pickText') },
        { title: t('comingSoon.addTitle'), text: t('comingSoon.addText') },
        { title: t('comingSoon.editTitle'), text: t('comingSoon.editText') },
    ];
    return (
        <EmptyState title={t('comingSoon.title')} description={t('comingSoon.text')}>
            <ol className="mt-4 grid w-full max-w-3xl grid-cols-1 gap-px overflow-hidden rounded-xl border border-neutral-200 bg-neutral-200 text-start sm:grid-cols-3">
                {steps.map((step, index) => (
                    <li key={step.title} className="flex flex-col gap-1 bg-card p-4">
                        <span className="text-caption tabular-nums text-neutral-500">
                            {index + 1}
                        </span>
                        <span className="text-body font-semibold text-neutral-900">
                            {step.title}
                        </span>
                        <span className="text-caption text-neutral-600">{step.text}</span>
                    </li>
                ))}
            </ol>
        </EmptyState>
    );
};

export const LibraryHeader = ({
    summary,
    nodes,
    loading,
    onNewTopic,
    onImportPaper,
    onImportTags,
    onImportExcel,
    onShowUnsorted,
    onOpenTopic,
    readOnly = false,
}: {
    summary?: LibrarySummary;
    nodes: LibraryNode[];
    loading: boolean;
    onNewTopic: () => void;
    onImportPaper: () => void;
    onImportTags: () => void;
    /** Owner only: many questions at once from the Excel template. */
    onImportExcel?: () => void;
    onShowUnsorted: () => void;
    onOpenTopic: (id: string) => void;
    /** Browsing only: no write buttons, and no stats about how the library is filed. */
    readOnly?: boolean;
}) => {
    const { t } = useTranslation('assessmentQuestionLibrary');
    const total = summary?.total_questions ?? 0;
    const unsorted = summary?.unsorted_questions ?? 0;
    const sortedShare = total > 0 ? Math.round(((total - unsorted) / total) * 100) : 0;

    // Leaf topics are where questions are actually picked from, so "thin" is judged there.
    const parents = new Set(nodes.map((node) => node.parent_id).filter(Boolean));
    const leaves = nodes.filter((node) => !parents.has(node.id) && !node.child_count);
    const thinnest = [...leaves].sort((a, b) => a.question_count - b.question_count).slice(0, 3);
    const biggest = [...nodes].sort((a, b) => b.question_count - a.question_count)[0];

    return (
        <div className="flex flex-col gap-4">
            <div className="flex flex-col gap-3 lg:flex-row lg:items-start lg:justify-between lg:gap-6">
                <p className="max-w-prose text-pretty text-body text-neutral-600">
                    {readOnly ? t('readOnly.description') : t('header.description')}
                </p>
                {!readOnly && (
                    <div className="flex shrink-0 flex-wrap gap-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            className="gap-2"
                            onClick={onImportTags}
                        >
                            <Tag size={16} />
                            {t('header.importTags')}
                        </MyButton>
                        {onImportExcel && (
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="medium"
                                className="gap-2"
                                onClick={onImportExcel}
                            >
                                <FileXls size={16} />
                                {t('header.importExcel')}
                            </MyButton>
                        )}
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="medium"
                            className="gap-2"
                            onClick={onImportPaper}
                        >
                            <Files size={16} />
                            {t('header.importPaper')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="medium"
                            className="gap-2"
                            onClick={onNewTopic}
                        >
                            <Plus size={16} />
                            {t('header.newTopic')}
                        </MyButton>
                    </div>
                )}
            </div>

            <StatStrip columns={readOnly ? 3 : 4}>
                <Stat
                    loading={loading}
                    label={t('stats.questions')}
                    value={total}
                    delta={
                        summary?.added_last_week
                            ? { text: summary.added_last_week, direction: 'up', good: true }
                            : undefined
                    }
                    hint={t(summary?.added_last_week ? 'stats.thisWeek' : 'stats.nothingNew')}
                />
                <Stat
                    loading={loading}
                    label={t('stats.topics')}
                    value={summary?.topic_count ?? 0}
                    hint={
                        biggest && biggest.question_count > 0
                            ? t('stats.biggest', {
                                  name: biggest.name,
                                  count: biggest.question_count,
                              })
                            : t('stats.noTopicsYet')
                    }
                />
                {!readOnly && (
                    <Stat
                        loading={loading}
                        label={t('stats.sorted')}
                        value={`${sortedShare}%`}
                        hint={
                            unsorted > 0 ? (
                                <button
                                    type="button"
                                    onClick={onShowUnsorted}
                                    className="font-medium text-primary-600 underline-offset-4 hover:underline"
                                >
                                    {t('stats.unsortedLink', { count: unsorted })}
                                </button>
                            ) : (
                                t('stats.allSorted')
                            )
                        }
                    />
                )}
                <Stat
                    loading={loading}
                    label={t('stats.difficultyMix')}
                    value={<DifficultyBar counts={summary?.by_difficulty ?? {}} />}
                />
            </StatStrip>

            {!readOnly && !loading && thinnest.length > 0 && thinnest[0]!.question_count < 10 && (
                <Highlights
                    items={thinnest
                        .filter((node) => node.question_count < 10)
                        .map((node) => ({
                            key: node.id,
                            tone: 'warning',
                            label: t('insights.thinTopics'),
                            title: node.name,
                            text: t('insights.questions', { count: node.question_count }),
                            onSelect: () => onOpenTopic(node.id),
                        }))}
                />
            )}
        </div>
    );
};
