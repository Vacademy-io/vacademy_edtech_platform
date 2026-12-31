import { useTranslation } from 'react-i18next';
import { CHART } from '@/components/design-system/charts/chart-kit';
import { SectionCard } from '@/components/design-system/section-card';
import { SplitBar } from '@/components/design-system/split-bar';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import type { AssessmentOverviewDataInterface } from '@/types/assessment-overview';

/**
 * How a test or a homework went, at a glance: the averages, who has done it and who has not,
 * and the plain facts. One for both, so the two pages cannot drift apart.
 */
export function OverviewSummary({
    overview,
    facts,
}: {
    overview: AssessmentOverviewDataInterface;
    facts: ReadonlyArray<{ label: string; value: string }>;
}) {
    const { t } = useTranslation('assessmentQuestionsPieChart');
    const parts = [
        {
            key: 'attempted',
            label: t('chart.attempted'),
            value: overview.total_attempted,
            color: CHART.brand,
        },
        {
            key: 'ongoing',
            label: t('chart.ongoing'),
            value: overview.total_ongoing,
            color: CHART.brandSoft,
        },
        {
            key: 'pending',
            label: t('chart.pending'),
            value: Math.max(
                0,
                overview.total_participants - overview.total_ongoing - overview.total_attempted
            ),
            color: CHART.previous,
        },
    ];
    return (
        <div className="flex w-full flex-col gap-4">
            <StatStrip columns={3}>
                <Stat label={t('info.totalParticipants')} value={overview.total_participants} />
                <Stat label={t('stats.avgMarks')} value={overview.average_marks.toFixed(2)} />
                <Stat
                    label={t('stats.avgDuration')}
                    value={`${(overview.average_duration / 60).toFixed(1)} ${t('stats.avgDurationUnit')}`}
                />
            </StatStrip>
            <SectionCard title={t('breakdown.title')}>
                <SplitBar label={t('breakdown.title')} parts={parts} />
                <ul className="mt-3 flex flex-wrap gap-x-6 gap-y-1 text-body text-neutral-700">
                    {parts.map((part) => (
                        <li key={part.key} className="flex items-center gap-2">
                            <span
                                aria-hidden
                                className="size-2 rounded-full"
                                style={{ backgroundColor: part.color }} // design-lint-ignore: the same chart colour as the bar
                            />
                            {part.label}
                            <span className="font-medium tabular-nums text-neutral-900">
                                {part.value}
                            </span>
                        </li>
                    ))}
                </ul>
            </SectionCard>
            <dl className="grid grid-cols-1 gap-x-8 gap-y-4 px-1 sm:grid-cols-2">
                {facts.map((fact) => (
                    <div key={fact.label} className="min-w-0">
                        <dt className="text-caption text-neutral-600">{fact.label}</dt>
                        <dd className="break-words text-body text-neutral-900">{fact.value}</dd>
                    </div>
                ))}
            </dl>
        </div>
    );
}
