import type { ReactNode } from 'react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import {
    axisWidthFor,
    CHART,
    chartAxis,
    chartGrid,
    ChartLegend,
    ChartTooltip,
} from '@/components/design-system/charts/chart-kit';
import { TrendChart } from '@/components/design-system/charts/trend-chart';
import { formatNumber } from '@/lib/formatters';

export interface DayCounts {
    name: string;
    sent: number;
    received: number;
}

/** What went out and what came back, day by day. */
export function DayBars({
    data,
    sent,
    received,
    label,
    formatDay,
}: {
    data: ReadonlyArray<DayCounts>;
    sent: string;
    received: string;
    /** Says what the picture shows, for screen readers. */
    label: string;
    formatDay?: (name: string) => ReactNode;
}) {
    return (
        <div>
            <div role="img" aria-label={label} className="h-56 w-full">
                <ResponsiveContainer width="100%" height="100%">
                    <BarChart
                        data={[...data]}
                        barGap={2}
                        margin={{ top: 8, right: 8, bottom: 0, left: 0 }}
                    >
                        <CartesianGrid {...chartGrid} />
                        <XAxis
                            dataKey="name"
                            {...chartAxis}
                            interval="preserveStartEnd"
                            minTickGap={24}
                        />
                        <YAxis
                            {...chartAxis}
                            width={axisWidthFor(data, ['sent', 'received'], formatNumber)}
                            tickCount={4}
                            allowDecimals={false}
                            tickFormatter={(value) => formatNumber(Number(value))}
                        />
                        <Tooltip
                            cursor={{ fill: CHART.hover }}
                            content={
                                <ChartTooltip names={{ sent, received }} formatLabel={formatDay} />
                            }
                        />
                        <Bar
                            dataKey="sent"
                            fill={CHART.brand}
                            radius={[3, 3, 0, 0]}
                            maxBarSize={28}
                            isAnimationActive={false}
                        />
                        <Bar
                            dataKey="received"
                            fill={CHART.ink}
                            radius={[3, 3, 0, 0]}
                            maxBarSize={28}
                            isAnimationActive={false}
                        />
                    </BarChart>
                </ResponsiveContainer>
            </div>
            <ChartLegend
                className="mt-3"
                items={[
                    { key: 'sent', label: sent, color: CHART.brand },
                    { key: 'received', label: received, color: CHART.ink },
                ]}
            />
        </div>
    );
}

/** The share of people who answered, day by day. */
export const RateTrend = ({
    data,
    label,
}: {
    data: ReadonlyArray<{ name: string; rate: number }>;
    label: string;
}) => (
    <TrendChart
        data={data as ReadonlyArray<Record<'rate', number>>}
        x="name"
        series={[{ key: 'rate', label }]}
        formatValue={(value) => `${formatNumber(value)}%`}
        label={label}
    />
);

export const ChartHeading = ({ children }: { children: ReactNode }) => (
    <h4 className="mb-3 text-body font-semibold text-neutral-900">{children}</h4>
);
