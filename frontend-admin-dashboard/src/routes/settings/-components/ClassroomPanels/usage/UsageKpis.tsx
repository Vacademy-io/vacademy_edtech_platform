import { useTranslation } from 'react-i18next';
import type { PanelUsageTotals } from '@/classroom-shared/apiTypes';
import { formatNumber } from '@/lib/formatters';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';

export const formatHours = (hours: number): string =>
    formatNumber(hours, { maximumFractionDigits: 1 });

/** Panel hours, rooms used, teachers and idle rooms for the chosen dates. */
export function UsageKpis({ totals }: { totals: PanelUsageTotals }) {
    const { t } = useTranslation('settingsClassroomPanels');
    return (
        <StatStrip>
            <Stat
                label={t('usage.kpi.hours')}
                value={formatHours(totals.panel_hours)}
                hint={t('usage.kpi.hoursCaption', { count: totals.sessions })}
            />
            <Stat
                label={t('usage.kpi.rooms')}
                value={t('usage.kpi.roomsValue', {
                    used: formatNumber(totals.rooms_used),
                    total: formatNumber(totals.rooms_with_panel),
                })}
                hint={t('usage.kpi.roomsCaption')}
            />
            <Stat
                label={t('usage.kpi.teachers')}
                value={formatNumber(totals.teachers)}
                hint={t('usage.kpi.teachersCaption', { count: totals.classes_started })}
            />
            <Stat
                label={t('usage.kpi.idle')}
                value={formatNumber(totals.idle_rooms)}
                hint={t(totals.idle_rooms > 0 ? 'usage.kpi.idleCaption' : 'usage.kpi.idleNone')}
                tone={totals.idle_rooms > 0 ? 'warning' : 'neutral'}
            />
        </StatStrip>
    );
}

export function UsageKpisSkeleton() {
    return <StatStripSkeleton />;
}
