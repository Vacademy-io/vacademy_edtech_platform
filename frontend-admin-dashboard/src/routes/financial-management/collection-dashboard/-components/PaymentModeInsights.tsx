import { useTranslation } from 'react-i18next';
import { chartColor } from '@/components/design-system/charts/chart-kit';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { SplitBar } from '@/components/design-system/split-bar';
import type { PaymentModeShare } from '../-hooks/useCollectionDashboard';

/** How people paid: one bar cut by payment mode, and the list that names the parts. */
export const PaymentModeInsights = ({ modes }: { modes: PaymentModeShare[] }) => {
    const { t } = useTranslation('financialManagementPaymentModeInsights');
    return (
        <SectionCard title={t('heading')} className="h-full">
            {modes.length === 0 ? (
                <EmptyState compact title={t('noData')} />
            ) : (
                <>
                    <SplitBar
                        label={t('heading')}
                        parts={modes.map((mode) => ({
                            key: mode.name,
                            label: mode.name,
                            value: mode.share,
                        }))}
                    />
                    <ul className="mt-3 divide-y divide-neutral-100">
                        {modes.map((mode, index) => (
                            <li key={mode.name} className="flex items-center gap-2.5 py-2">
                                <span
                                    aria-hidden
                                    className="size-2.5 shrink-0 rounded-full"
                                    style={{ backgroundColor: chartColor(index) }} // design-lint-ignore: the chart palette's own colour
                                />
                                <span className="min-w-0 flex-1 truncate text-body text-neutral-800">
                                    {mode.name}
                                </span>
                                <span className="text-body font-semibold tabular-nums text-neutral-900">
                                    {mode.share}%
                                </span>
                            </li>
                        ))}
                    </ul>
                </>
            )}
        </SectionCard>
    );
};
