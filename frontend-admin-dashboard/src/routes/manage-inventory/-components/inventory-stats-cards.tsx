import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { useInventoryStats } from '../-hooks/use-inventory-data';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { formatNumber } from '@/lib/formatters';

export const InventoryStatsCards = () => {
    const { data: stats, isLoading } = useInventoryStats();
    const batchPlural = getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch);

    if (isLoading) return <StatStripSkeleton count={5} />;

    return (
        <StatStrip columns={5}>
            <Stat label={`All ${batchPlural}`} value={stats?.total_sessions ?? 0} />
            <Stat label="Unlimited" value={stats?.unlimited_sessions ?? 0} hint="No seat limit" />
            <Stat
                label="Total seats"
                value={formatNumber(stats?.total_capacity ?? 0)}
                hint={`${formatNumber(stats?.total_available ?? 0)} free`}
            />
            <Stat
                label="Almost full"
                value={stats?.critical_sessions ?? 0}
                hint="Under 10% of seats left"
                tone="danger"
            />
            <Stat
                label="Filling up"
                value={stats?.low_availability_sessions ?? 0}
                hint="10–20% of seats left"
                tone="warning"
            />
        </StatStrip>
    );
};
