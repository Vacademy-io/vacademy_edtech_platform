
import { useTranslation } from 'react-i18next';
import { MoneyCell } from '@/components/design-system/money-cell';
import { cn } from '@/lib/utils';
import type { NormalizedPnl } from '../-hooks/use-finance';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';

/**
 * A percentage with one decimal. No locale grouping on purpose — a ratio is a
 * small number, and "1,250.0%" reads worse than "1250.0%".
 */
export const formatPercent = (value: number | undefined): string =>
    value === undefined || !Number.isFinite(value) ? '—' : `${value.toFixed(1)}%`;

/** The em dash every absent figure on this screen renders as. */
const Absent = ({ className }: { className?: string }) => (
    <span className={cn('text-muted-foreground', className)}>—</span>
);

/**
 * The four numbers the month is judged on.
 *
 * Revenue is *collected* fee revenue — cash that actually arrived — and the copy
 * says so on the tile rather than in a footnote, because "revenue" next to a
 * payroll cost invites the reader to assume billings and conclude the month went
 * better than it did.
 *
 * Every tile renders an em dash when its figure is absent instead of falling back
 * to zero: on a P&L, a missing number and a zero mean opposite things.
 */
export const PnlKpiCards = ({
    snapshot,
    isLoading,
}: {
    snapshot: NormalizedPnl | undefined;
    isLoading: boolean;
}) => {
    const { t } = useTranslation('erpPnlKpiCards');
    if (isLoading || !snapshot) {
        return <StatStripSkeleton />;
    }

    const { currency, revenue, employerCost, margin, costToRevenuePct } = snapshot;
    const marginIsLoss = margin !== undefined && margin < 0;

    return (
        <StatStrip>
            <Stat
                label={t('tiles.revenue.label')}
                hint={t('tiles.revenue.hint')}
                value={revenue === undefined ? (
                    <Absent />
                ) : (
                    <MoneyCell value={revenue} currency={currency} className="text-start" />
                )}
            />

            <Stat
                label={t('tiles.payrollCost.label')}
                hint={t('tiles.payrollCost.hint')}
                value={employerCost === undefined ? (
                    <Absent />
                ) : (
                    <MoneyCell value={employerCost} currency={currency} className="text-start" />
                )}
            />

            <Stat label={t('tiles.margin.label')} hint={
                    snapshot.marginComputed
                        ? t('tiles.margin.hintComputed')
                        : t('tiles.margin.hintReported')
                } value={margin === undefined ? (
                    <Absent />
                ) : (
                    <MoneyCell
                        value={margin}
                        currency={currency}
                        className={cn(
                            'text-start font-semibold',
                            marginIsLoss ? 'text-danger-600' : 'text-success-600'
                        )}
                    />
                )} />

            <Stat label={t('tiles.costToRevenue.label')} hint={
                    costToRevenuePct === undefined
                        ? t('tiles.costToRevenue.hintMissing')
                        : t('tiles.costToRevenue.hintPresent')
                } value={<span
                    className={cn(
                        'tabular-nums',
                        costToRevenuePct !== undefined && costToRevenuePct > 100 && 'text-danger-600'
                    )}
                >
                    {formatPercent(costToRevenuePct)}
                </span>} />
        </StatStrip>
    );
};
