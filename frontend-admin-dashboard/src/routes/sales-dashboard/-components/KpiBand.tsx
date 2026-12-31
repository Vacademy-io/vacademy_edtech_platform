import { useQuery } from '@tanstack/react-query';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { fetchKpi } from '../-services/sales-dashboard-services';

interface Props {
    instituteId: string;
    teamId: string | undefined;
    from: number | undefined;
    to: number | undefined;
}

export function KpiBand({ instituteId, teamId, from, to }: Props) {
    const { data, isLoading } = useQuery({
        queryKey: ['sales-dashboard-kpi', instituteId, teamId, from, to],
        enabled: !!instituteId,
        queryFn: () => fetchKpi(instituteId, teamId, from, to),
    });

    return (
        <StatStrip columns={6}>
            <Stat label="Total leads" value={data?.total_leads ?? 0} loading={isLoading} />
            <Stat label="Open" value={data?.open_leads ?? 0} loading={isLoading} />
            <Stat label="Conversions" value={data?.conversions ?? 0} loading={isLoading} />
            <Stat
                label="Conversion rate"
                value={`${Number(data?.conversion_rate ?? 0).toFixed(1)}%`}
                loading={isLoading}
            />
            <Stat
                label="Active counsellors"
                value={data?.active_counsellors ?? 0}
                loading={isLoading}
            />
            <Stat
                label="Overdue follow-ups"
                value={data?.overdue_followups ?? 0}
                tone="danger"
                loading={isLoading}
            />
        </StatStrip>
    );
}
