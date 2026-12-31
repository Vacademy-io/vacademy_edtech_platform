import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { percentDelta, Stat, StatStrip } from '@/components/design-system/stat-strip';
import type { KpiKey, ReportKpi } from '../../-utils/report-kpis';
import { SectionError } from './ReportSection';

/** The order the numbers are shown in while they load. */
const KPI_ORDER: readonly KpiKey[] = [
    'peopleAdded',
    'messagesSent',
    'replies',
    'callsConnected',
    'demosBooked',
    'conversions',
    'creditsSpent',
    'costPerDemo',
];

/**
 * A number with a list behind it: the label is the link and its ::after stretches over the whole
 * cell, so the cell is one big target while the explanation stays above it (z-10) and keeps
 * working. A cell is never a link inside a link or a button inside a link.
 */
const CELL_LINK_CLASS =
    'after:absolute after:inset-0 hover:after:bg-neutral-900/5 focus-visible:outline-none focus-visible:after:ring-2 focus-visible:after:ring-inset focus-visible:after:ring-ring';

function Kpi({ kpi }: { kpi: ReportKpi }) {
    const { t } = useTranslation('engagementDailyReport');
    const link = kpi.link ?? null;
    const compared = kpi.delta !== null && kpi.deltaLabel;
    return (
        <Stat
            label={
                link ? (
                    <Link
                        to={link.to as never}
                        search={link.search as never}
                        aria-label={t('links.openKpi', { label: kpi.label, value: kpi.value })}
                        className={CELL_LINK_CLASS}
                    >
                        {kpi.label}
                    </Link>
                ) : (
                    kpi.label
                )
            }
            info={kpi.hint}
            value={kpi.value}
            delta={percentDelta(kpi.delta, {
                lowerIsBetter: kpi.lowerIsBetter,
                title: kpi.deltaTitle ?? kpi.deltaLabel ?? undefined,
            })}
            hint={
                compared || kpi.detail ? (
                    <>
                        {compared && <span className="block">{kpi.deltaLabel}</span>}
                        {kpi.detail && <span className="line-clamp-2">{kpi.detail}</span>}
                    </>
                ) : undefined
            }
        />
    );
}

interface KpiCardsProps {
    kpis: ReportKpi[];
    isLoading: boolean;
    hasError: boolean;
    onRetry: () => void;
}

/**
 * The eight headline numbers, each with its change against the previous period (the day before,
 * for one day). A number above zero opens the items behind it.
 */
export function KpiCards({ kpis, isLoading, hasError, onRetry }: KpiCardsProps) {
    const { t } = useTranslation('engagementDailyReport');
    if (hasError) return <SectionError onRetry={onRetry} />;
    return (
        <StatStrip>
            {isLoading
                ? KPI_ORDER.map((key) => (
                      <Stat key={key} label={t(`kpi.${key}.label`)} value={null} loading />
                  ))
                : kpis.map((k) => <Kpi key={k.key} kpi={k} />)}
        </StatStrip>
    );
}
