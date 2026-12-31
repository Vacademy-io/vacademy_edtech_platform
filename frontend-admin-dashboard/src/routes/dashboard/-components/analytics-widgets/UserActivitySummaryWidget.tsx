import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { formatTime } from '@/lib/formatters';
import { fetchAnalyticsActivityToday } from '../../-services/dashboard-services';
import { AnalyticsErrorDisplay } from './AnalyticsErrorDisplay';
import { spentTime } from './activity-parts';

interface UserActivitySummaryWidgetProps {
    instituteId: string;
}

/** How busy today has been, in six numbers. */
export default function UserActivitySummaryWidget({ instituteId }: UserActivitySummaryWidgetProps) {
    const { t } = useTranslation('dashboardUserActivitySummaryWidget');
    const { data, isLoading, error, refetch } = useQuery({
        queryKey: ['analytics-activity-today', instituteId],
        queryFn: () => fetchAnalyticsActivityToday(instituteId),
        staleTime: 60_000,
        gcTime: 120_000,
        refetchInterval: 60_000,
        retry: false,
    });

    // A day without a session has no busiest hour; the server sends 0, which is midnight.
    const busiestHour = data?.total_sessions
        ? formatTime(new Date(2000, 0, 1, data.peak_activity_hour || 0), { minute: undefined })
        : '—';

    const figures = [
        { label: t('stats.uniqueUsers'), value: data?.unique_active_users || 0 },
        { label: t('stats.sessions'), value: data?.total_sessions || 0 },
        { label: t('stats.apiCalls'), value: data?.total_api_calls || 0 },
        { label: t('stats.activityTime'), value: spentTime(data?.total_activity_time_minutes) },
        { label: t('stats.avgSession'), value: spentTime(data?.average_session_duration_minutes) },
        { label: t('stats.peakHour'), value: busiestHour },
    ];

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            className="h-full"
            flush={!error}
        >
            {error ? (
                <AnalyticsErrorDisplay
                    error={error}
                    widgetName={t('error.widgetName')}
                    onRetry={() => refetch()}
                />
            ) : (
                <StatStrip columns={3} compact>
                    {figures.map((figure) => (
                        <Stat
                            key={figure.label}
                            label={figure.label}
                            value={figure.value}
                            loading={isLoading}
                        />
                    ))}
                </StatStrip>
            )}
        </SectionCard>
    );
}
