import { Skeleton } from '@/components/ui/skeleton';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { fetchAnalyticsEngagementTrends } from '../../-services/dashboard-services';
import { TrendChart, TrendLegend } from '@/components/design-system/charts/trend-chart';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

interface DailyActivityTrendWidgetProps {
    instituteId: string;
}

interface TrendDay {
    date: string;
    unique_users: number;
    total_sessions: number;
    total_api_calls: number;
    average_session_duration?: number;
}

interface TrendPoint {
    date: string;
    users: number;
    sessions: number;
    avgDuration: number;
}

function buildFormatDate(t: TFunction) {
    const months = t('chart.months', { returnObjects: true }) as string[];
    return (dateStr: string) => {
        const parsed = new Date(dateStr);
        return t('chart.dateLabel', {
            month: months[parsed.getMonth()],
            day: parsed.getDate(),
        });
    };
}

export default function DailyActivityTrendWidget({ instituteId }: DailyActivityTrendWidgetProps) {
    const { t } = useTranslation('dashboardDailyActivityTrendWidget');
    const { data, isLoading, isError } = useQuery({
        queryKey: ['analytics-daily-trends', instituteId],
        queryFn: () => fetchAnalyticsEngagementTrends(instituteId),
        staleTime: 300_000,
        gcTime: 600_000,
        retry: false,
    });

    const formatDate = buildFormatDate(t);

    const days: TrendDay[] = data?.daily_activity_trend || [];
    const trendData: TrendPoint[] = days
        .map((day) => ({
            date: formatDate(day.date),
            users: day.unique_users,
            sessions: day.total_sessions,
            avgDuration: Math.round(day.average_session_duration || 0),
        }))
        .slice(-7);

    const totalUsers = trendData.reduce((sum, d) => sum + d.users, 0);
    const totalSessions = trendData.reduce((sum, d) => sum + d.sessions, 0);
    const avgDuration =
        trendData.length > 0
            ? Math.round(trendData.reduce((sum, d) => sum + d.avgDuration, 0) / trendData.length)
            : 0;

    const series = [
        { key: 'users' as const, label: t('stats.users') },
        { key: 'sessions' as const, label: t('stats.sessions') },
    ];

    if (isError || (!isLoading && trendData.length === 0)) {
        return (
            <SectionCard
                title={t('header.title')}
                description={t('header.subtitle')}
                className="h-full"
            >
                <EmptyState
                    compact
                    tone={isError ? 'danger' : 'neutral'}
                    title={isError ? t('error.message') : t('empty.message')}
                />
            </SectionCard>
        );
    }

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            className="h-full"
            flush
        >
            <StatStrip columns={3} compact>
                <Stat label={t('stats.users')} value={totalUsers} loading={isLoading} />
                <Stat label={t('stats.sessions')} value={totalSessions} loading={isLoading} />
                <Stat
                    label={t('stats.avgDuration')}
                    value={`${avgDuration}${t('stats.avgDurationUnit')}`}
                    loading={isLoading}
                />
            </StatStrip>
            <div className="border-t border-neutral-200 p-4 md:px-5">
                {isLoading ? (
                    <Skeleton className="h-40 w-full" />
                ) : (
                    <>
                        <TrendChart
                            data={trendData}
                            x="date"
                            series={series}
                            label={t('header.title')}
                            className="h-40"
                        />
                        <TrendLegend series={series} />
                    </>
                )}
            </div>
        </SectionCard>
    );
}
