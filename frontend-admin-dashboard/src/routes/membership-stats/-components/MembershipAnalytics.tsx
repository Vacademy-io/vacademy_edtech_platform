import { useTranslation } from 'react-i18next';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import {
    axisWidthFor,
    CHART,
    chartAxis,
    chartGrid,
    ChartLegend,
    ChartTooltip,
} from '@/components/design-system/charts/chart-kit';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { useMembershipAnalytics } from '../-hooks/useMembershipAnalytics';

interface MembershipAnalyticsProps {
    packageSessionIds: string[] | undefined;
    onCardClick?: (range: { start: Date; end: Date }) => void;
}

export function MembershipAnalytics({ packageSessionIds, onCardClick }: MembershipAnalyticsProps) {
    const { t } = useTranslation('membershipStatsMembershipAnalytics');
    const { stats, graphData, dateRanges, isLoading } = useMembershipAnalytics(packageSessionIds);

    if (isLoading) {
        return (
            <div className="flex h-40 items-center justify-center">
                <DashboardLoader />
            </div>
        );
    }

    const periods = [
        { label: t('last24Hours'), counts: stats.last24Hours, range: dateRanges.last24h },
        { label: t('last7Days'), counts: stats.last7Days, range: dateRanges.last7d },
        { label: t('last30Days'), counts: stats.last30Days, range: dateRanges.last30d },
    ];

    return (
        <div className="space-y-4">
            {/* Each number opens the list for its period */}
            <StatStrip columns={3}>
                {periods.map(({ label, counts, range }) => (
                    <Stat
                        key={label}
                        label={label}
                        value={counts.total}
                        hint={`${counts.newUsers} ${t('new')} · ${counts.retainers} ${t('retainer')}`}
                        onClick={() => onCardClick?.(range)}
                    />
                ))}
            </StatStrip>

            <SectionCard
                title={t('weeklyUserTrends')}
                description={t('userRegistrationsLast7Days')}
                actions={
                    <ChartLegend
                        items={[
                            { key: 'newUsers', label: t('newUsers'), color: CHART.brand },
                            { key: 'retainers', label: t('retainers'), color: CHART.ink },
                        ]}
                    />
                }
            >
                <div className="h-56 w-full">
                    <ResponsiveContainer width="100%" height="100%">
                        <BarChart
                            data={graphData}
                            margin={{ top: 8, right: 8, left: 0, bottom: 0 }}
                            maxBarSize={24}
                        >
                            <CartesianGrid {...chartGrid} />
                            <XAxis dataKey="date" {...chartAxis} />
                            <YAxis
                                {...chartAxis}
                                width={axisWidthFor(
                                    graphData,
                                    ['newUsers', 'retainers'],
                                    String,
                                    true
                                )}
                                tickCount={4}
                                allowDecimals={false}
                            />
                            <Tooltip
                                cursor={{ fill: CHART.hover }}
                                content={
                                    <ChartTooltip
                                        names={{
                                            newUsers: t('newUsers'),
                                            retainers: t('retainers'),
                                        }}
                                    />
                                }
                            />
                            <Bar
                                dataKey="newUsers"
                                stackId="a"
                                fill={CHART.brand}
                                stroke={CHART.surface}
                                isAnimationActive={false}
                            />
                            <Bar
                                dataKey="retainers"
                                stackId="a"
                                fill={CHART.ink}
                                stroke={CHART.surface}
                                radius={[4, 4, 0, 0]}
                                isAnimationActive={false}
                            />
                        </BarChart>
                    </ResponsiveContainer>
                </div>
            </SectionCard>
        </div>
    );
}
