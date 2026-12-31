import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import {
    axisWidthFor,
    CHART,
    ChartTooltipBox,
    chartAxis,
    chartGrid,
    chartMargin,
} from '@/components/design-system/charts/chart-kit';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Skeleton } from '@/components/ui/skeleton';
import { formatNumber } from '@/lib/formatters';
import { fetchAnalyticsEngagementTrends } from '../../-services/dashboard-services';

interface HourlyActivityWidgetProps {
    instituteId: string;
}

interface HourRow {
    hour: number;
    activity_count: number;
    unique_users: number;
}

interface HourPoint {
    hour: number;
    activity: number;
    users: number;
}

/** The four parts of a day: the hour each one starts, and its name. */
const PARTS = [
    { label: 'period.morning', from: 6, to: 12 },
    { label: 'period.afternoon', from: 12, to: 18 },
    { label: 'period.evening', from: 18, to: 24 },
    { label: 'period.night', from: 0, to: 6 },
];

/** When in the day people are busy: one bar an hour, and a total for each part of the day. */
export default function HourlyActivityWidget({ instituteId }: HourlyActivityWidgetProps) {
    const { t } = useTranslation('dashboardHourlyActivityWidget');
    const { data, isLoading, error } = useQuery({
        queryKey: ['analytics-hourly-activity', instituteId],
        queryFn: () => fetchAnalyticsEngagementTrends(instituteId),
        staleTime: 300000, // 5 minutes - data considered fresh
        gcTime: 600000, // 10 minutes - keep in cache after becoming unused
    });

    const hours = ((data?.hourly_activity ?? []) as HourRow[]).map<HourPoint>((row) => ({
        hour: row.hour,
        activity: row.activity_count,
        users: row.unique_users,
    }));

    const hourLabel = (hour: number) =>
        hour < 12
            ? t('time.am', { hour: hour === 0 ? 12 : hour })
            : t('time.pm', { hour: hour === 12 ? 12 : hour - 12 });

    const peak = hours.reduce<HourPoint | null>(
        (top, row) => (row.activity > (top?.activity ?? 0) ? row : top),
        null
    );
    const nothing = !isLoading && hours.length === 0;

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            actions={
                peak && (
                    <span className="text-caption text-neutral-600">
                        {t('peakHour.label')}{' '}
                        <span className="font-semibold text-neutral-900">
                            {hourLabel(peak.hour)}
                        </span>
                    </span>
                )
            }
            className="h-full"
            flush={!error && !nothing}
        >
            {error || nothing ? (
                <EmptyState
                    compact
                    tone={error ? 'danger' : 'neutral'}
                    title={error ? t('error.message') : t('empty.message')}
                />
            ) : (
                <>
                    <StatStrip columns={4} compact>
                        {PARTS.map((part) => (
                            <Stat
                                key={part.label}
                                label={t(part.label)}
                                value={hours
                                    .filter((row) => row.hour >= part.from && row.hour < part.to)
                                    .reduce((sum, row) => sum + row.activity, 0)}
                                loading={isLoading}
                            />
                        ))}
                    </StatStrip>
                    <div className="border-t border-neutral-200 p-4 md:px-5">
                        {isLoading ? (
                            <Skeleton className="h-40 w-full" />
                        ) : (
                            <div className="h-40">
                                <ResponsiveContainer width="100%" height="100%">
                                    <BarChart data={hours} margin={chartMargin}>
                                        <CartesianGrid {...chartGrid} />
                                        <XAxis
                                            {...chartAxis}
                                            dataKey="hour"
                                            interval={3}
                                            tickFormatter={hourLabel}
                                        />
                                        <YAxis
                                            {...chartAxis}
                                            width={axisWidthFor(hours, ['activity'])}
                                            allowDecimals={false}
                                        />
                                        <Tooltip
                                            cursor={{ fill: CHART.hover }}
                                            content={({ active, payload }) => {
                                                const row = payload?.[0]?.payload as
                                                    | HourPoint
                                                    | undefined;
                                                if (!active || !row) return null;
                                                return (
                                                    <ChartTooltipBox title={hourLabel(row.hour)}>
                                                        <p className="text-neutral-600">
                                                            {t('tooltip.activity', {
                                                                value: formatNumber(row.activity),
                                                            })}
                                                        </p>
                                                        <p className="text-neutral-600">
                                                            {t('tooltip.users', {
                                                                value: formatNumber(row.users),
                                                            })}
                                                        </p>
                                                    </ChartTooltipBox>
                                                );
                                            }}
                                        />
                                        <Bar
                                            dataKey="activity"
                                            fill={CHART.brand}
                                            radius={[4, 4, 0, 0]}
                                            maxBarSize={16}
                                        />
                                    </BarChart>
                                </ResponsiveContainer>
                            </div>
                        )}
                    </div>
                </>
            )}
        </SectionCard>
    );
}
