import { useTranslation } from 'react-i18next';
import { CHART } from '@/components/design-system/charts/chart-kit';
import { SectionCard } from '@/components/design-system/section-card';
import { SplitBar } from '@/components/design-system/split-bar';
import { formatCurrency } from '@/utils/finance-utils';
import type { DashboardCollectionResponse } from '@/services/manage-finances';

/** Money that is not due yet is grey, as on the Payments page: it is neither in nor late. */
const PARTS = {
    collected: { dot: 'bg-mark', color: CHART.brand },
    overdue: { dot: 'bg-danger-500', color: CHART.bad },
    later: { dot: 'bg-neutral-400', color: CHART.previous },
} as const;

/**
 * How much of the year's fees is in, how much is late and how much is still to come: one
 * picture for what used to be a bar chart and a gauge of the numbers above it.
 */
export const CollectionProgress = ({
    data,
    collectionRate,
}: {
    data: DashboardCollectionResponse;
    collectionRate: number;
}) => {
    const { t } = useTranslation('financialManagementCollectionDashboardMain');
    const { t: tRate } = useTranslation('financialManagementCollectionRateGauge');
    const { t: tPipeline } = useTranslation('financialManagementCollectionPipelineChart');

    const collected = Math.max(0, data.collectedToDate);
    const overdue = Math.max(0, data.totalOverdue);
    const later = Math.max(0, data.projectedRevenue - collected - overdue);
    const whole = collected + overdue + later;
    const parts = [
        { key: 'collected', value: collected },
        { key: 'overdue', value: overdue },
        { key: 'later', value: later },
    ] as const;

    return (
        <SectionCard aria-label={tPipeline('heading')}>
            <div className="flex flex-col gap-6 lg:flex-row lg:items-center lg:gap-12">
                <div className="shrink-0">
                    <p className="text-caption text-neutral-600">{tRate('heading')}</p>
                    <p className="text-display text-neutral-900">{collectionRate.toFixed(1)}%</p>
                    <p className="max-w-64 text-pretty text-caption text-neutral-600">
                        {t('progress.sentence', {
                            collected: formatCurrency(data.collectedToDate),
                            expected: formatCurrency(data.expectedToDate),
                        })}
                    </p>
                </div>
                <div className="min-w-0 flex-1">
                    <h2 className="mb-3 text-body font-semibold text-neutral-900">
                        {tPipeline('heading')}
                    </h2>
                    <SplitBar
                        label={tPipeline('heading')}
                        className="h-4"
                        parts={parts.map((part) => ({
                            key: part.key,
                            label: t(`progress.${part.key}`),
                            value: part.value,
                            color: PARTS[part.key].color,
                        }))}
                    />
                    <ul className="mt-3 flex flex-wrap gap-x-6 gap-y-1">
                        {parts.map((part) => (
                            <li key={part.key} className="flex items-center gap-2 text-body">
                                <span
                                    aria-hidden
                                    className={`size-2.5 rounded-full ${PARTS[part.key].dot}`}
                                />
                                <span className="text-neutral-700">
                                    {t(`progress.${part.key}`)}
                                </span>
                                <span className="font-semibold tabular-nums text-neutral-900">
                                    {whole > 0 ? Math.round((part.value / whole) * 100) : 0}%
                                </span>
                            </li>
                        ))}
                    </ul>
                </div>
            </div>
        </SectionCard>
    );
};
