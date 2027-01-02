import { useTranslation } from 'react-i18next';
import { percentDelta, Stat, StatStrip } from '@/components/design-system/stat-strip';
import type { LiveActivityAnalytics } from '../-services/live-activity-service';

/**
 * The headline numbers, each against the preceding window of equal length: "18 leads" only means
 * something next to what yesterday did. Needs attention is the only one that earns a colour,
 * because it is the only one that asks for something.
 */
export function KpiTiles({ data }: { data: LiveActivityAnalytics }) {
    // Explicit locale: these format in the language the admin chose, not whatever the
    // browser happens to be set to.
    const { i18n } = useTranslation();
    const locale = i18n.language;
    const k = data.kpis;
    const connectRate =
        k.callsPlaced > 0 ? Math.round((k.callsConnected / k.callsPlaced) * 100) : null;

    return (
        <StatStrip columns={5}>
            <Stat label="Leads" value={k.leads} {...against(k.leads, k.previousLeads)} />
            <Stat
                label="Enrolments"
                value={k.enrolments}
                {...against(k.enrolments, k.previousEnrolments)}
            />
            <Stat
                label="Revenue"
                value={formatMoney(k.revenue, k.currency, locale)}
                {...against(k.revenue, k.previousRevenue)}
            />
            <Stat
                label="Calls connected"
                value={k.callsConnected}
                hint={
                    connectRate === null ? undefined : `${connectRate}% of ${k.callsPlaced} placed`
                }
            />
            <Stat
                label="Needs attention"
                value={k.needsAttention}
                tone="warning"
                hint="Filled the form, not enrolled"
            />
        </StatStrip>
    );
}

/** The change against the window before. Nothing before is said in words, never as "+100%". */
const against = (current: number, previous: number) => {
    if (previous === 0) return { hint: 'No earlier figure' };
    const percent = Math.round(((current - previous) / previous) * 100);
    return percent === 0
        ? { hint: 'No change' }
        : { delta: percentDelta(percent), hint: 'vs the period before' };
};

function formatMoney(amount: number, currency: string | undefined, locale: string): string {
    const n = Math.round(amount).toLocaleString(locale);
    return currency ? `${currency} ${n}` : n;
}
