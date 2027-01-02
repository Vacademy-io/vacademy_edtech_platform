import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber } from '@/lib/formatters';
import { fetchAnalyticsActiveUsersRealtime } from '../../-services/dashboard-services';
import { AnalyticsErrorDisplay } from './AnalyticsErrorDisplay';

interface RealTimeActiveUsersWidgetProps {
    instituteId: string;
}

/** How many people are signed in at this moment. */
export default function RealTimeActiveUsersWidget({ instituteId }: RealTimeActiveUsersWidgetProps) {
    const { t } = useTranslation('dashboardRealTimeActiveUsersWidget');
    const { data, isLoading, error, refetch } = useQuery<number | { totalActiveUsers?: number }>({
        queryKey: ['analytics-realtime-users', instituteId],
        queryFn: () => fetchAnalyticsActiveUsersRealtime(instituteId),
        refetchInterval: 10000, // Refetch every 10 seconds for real-time feel
        staleTime: 5000, // Data considered fresh for 5 seconds
        gcTime: 30000, // Keep in cache for 30 seconds after becoming unused
    });
    const online = typeof data === 'number' ? data : data?.totalActiveUsers ?? 0;

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            className="h-full"
        >
            {error ? (
                <AnalyticsErrorDisplay
                    error={error}
                    widgetName={t('error.widgetName')}
                    onRetry={() => refetch()}
                />
            ) : isLoading ? (
                <Skeleton className="h-10 w-24" />
            ) : (
                <>
                    <p className="text-display tabular-nums text-neutral-900">
                        {formatNumber(online)}
                    </p>
                    <p className="mt-1 flex items-center gap-1.5 text-caption text-neutral-500">
                        <span aria-hidden className="size-1.5 rounded-full bg-success-500" />
                        {t('stats.liveUpdates')}
                    </p>
                </>
            )}
        </SectionCard>
    );
}
