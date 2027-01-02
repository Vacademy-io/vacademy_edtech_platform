import { useMemo } from 'react';
import type { Icon } from '@phosphor-icons/react';
import {
    Area,
    CartesianGrid,
    ComposedChart,
    Line,
    ResponsiveContainer,
    Tooltip,
    XAxis,
    YAxis,
} from 'recharts';
import {
    CHART,
    ChartLegend,
    ChartTooltip,
    chartActiveDot,
    chartAxis,
    chartGrid,
    axisWidthFor,
    chartMargin,
    nothingToDraw,
} from '@/components/design-system/charts/chart-kit';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Segmented } from '@/components/design-system/segmented';
import { formatCount, formatDay, formatDayRange } from '@/lib/formatters';
import { DeltaChip, type Tint } from '@/routes/dashboard/-components/crm/crm-cards';
import { GROUP_RANGE_OPTIONS, type GroupRangeDays } from '@/services/group-dashboard';

/** The main series is the institute's colour, a bad result red, any other line ink. */
const lineColor = (series: HeroSeries, index: number): string => {
    if (index === 0) return CHART.brand;
    if (series.tint === 'danger') return CHART.bad;
    return index === 1 ? CHART.ink : CHART.previous;
};

export interface HeroSeries {
    key: string;
    label: string;
    tint: Tint;
    /** One value per day, oldest first (same length as `days`). */
    values: number[];
    /** The first series is drawn as a filled area, the rest as lines. */
}

/**
 * The trend block at the top of the group dashboards (Contacts, Automations, Engagement):
 * one big number with its change, a short explanation and a per-day chart.
 */
export function GroupHero({
    eyebrow,
    value,
    unit,
    delta,
    deltaTitle,
    sub,
    compare,
    days,
    series,
    range,
    onRange,
    fromDay,
    toDay,
    emptyText,
    footer,
}: {
    /** No longer drawn: the title says what the block is about. */
    icon?: Icon;
    eyebrow: string;
    value: string;
    unit: string;
    delta: number | null;
    deltaTitle: string;
    sub: string;
    compare?: string;
    days: string[];
    series: HeroSeries[];
    range: GroupRangeDays;
    onRange: (d: GroupRangeDays) => void;
    fromDay?: string;
    toDay?: string;
    /** Said in place of the chart when every day is 0. */
    emptyText: string;
    /** The rest of the numbers, joined to the foot of the block. */
    footer?: React.ReactNode;
}) {
    const data = useMemo(
        () =>
            days.map((d, i) => {
                const row: Record<string, string | number> = { day: d };
                series.forEach((s) => {
                    row[s.key] = s.values[i] ?? 0;
                });
                return row;
            }),
        [days, series]
    );
    const names = useMemo(() => Object.fromEntries(series.map((s) => [s.key, s.label])), [series]);
    const [first, ...rest] = series;
    const empty = nothingToDraw(
        data,
        series.map((s) => s.key)
    );
    return (
        <SectionCard
            title={eyebrow}
            actions={<RangeSegment value={range} onChange={onRange} />}
            // The strip at the foot runs to the edges.
            className="overflow-hidden"
            bodyClassName="p-0 md:px-0"
        >
            <div className="grid gap-x-8 gap-y-5 px-4 pb-4 pt-3 md:px-5 lg:grid-cols-12">
                <div className="flex min-w-0 flex-col lg:col-span-4">
                    <div className="flex flex-wrap items-baseline gap-x-2.5">
                        <span className="text-display text-neutral-900">{value}</span>
                        <span className="text-body text-neutral-600">{unit}</span>
                        <DeltaChip value={delta} title={deltaTitle} />
                    </div>
                    <p className="mt-1 text-pretty text-body text-neutral-700">{sub}</p>
                    {compare && <p className="text-caption text-neutral-500">{compare}</p>}
                </div>
                <div className="min-w-0 lg:col-span-8">
                    <div className="h-36">
                        {empty ? (
                            <EmptyState compact title={emptyText} className="h-full" />
                        ) : (
                            <ResponsiveContainer width="100%" height="100%">
                                <ComposedChart data={data} margin={{ ...chartMargin, left: 0 }}>
                                    <CartesianGrid {...chartGrid} />
                                    <XAxis
                                        dataKey="day"
                                        minTickGap={32}
                                        tickFormatter={(day) => formatDay(day, { short: true })}
                                        {...chartAxis}
                                    />
                                    <YAxis
                                        {...chartAxis}
                                        width={axisWidthFor(
                                            data,
                                            series.map((s) => s.key),
                                            formatCount
                                        )}
                                        tickCount={4}
                                        allowDecimals={false}
                                        tickFormatter={(value) => formatCount(Number(value))}
                                    />
                                    <Tooltip
                                        cursor={{ stroke: CHART.previous }}
                                        content={
                                            <ChartTooltip
                                                names={names}
                                                format={(v) => formatCount(Math.round(Number(v)))}
                                                formatLabel={(day) => formatDay(day)}
                                            />
                                        }
                                    />
                                    {first && (
                                        <Area
                                            isAnimationActive={false}
                                            type="linear"
                                            dataKey={first.key}
                                            stroke={CHART.brand}
                                            strokeWidth={2}
                                            fill={CHART.brand}
                                            fillOpacity={0.1}
                                            dot={false}
                                            activeDot={chartActiveDot(CHART.brand)}
                                        />
                                    )}
                                    {rest.map((s, i) => (
                                        <Line
                                            key={s.key}
                                            isAnimationActive={false}
                                            type="linear"
                                            dataKey={s.key}
                                            stroke={lineColor(s, i + 1)}
                                            strokeWidth={2}
                                            dot={false}
                                            activeDot={chartActiveDot(lineColor(s, i + 1))}
                                        />
                                    ))}
                                </ComposedChart>
                            </ResponsiveContainer>
                        )}
                    </div>
                    <div className="mt-2 flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
                        {!empty && (
                            <ChartLegend
                                items={series.map((s, i) => ({
                                    key: s.key,
                                    label: s.label,
                                    color: lineColor(s, i),
                                }))}
                            />
                        )}
                        {fromDay && toDay && (
                            <span className="ms-auto text-caption text-neutral-500">
                                {formatDayRange(fromDay, toDay)}
                            </span>
                        )}
                    </div>
                </div>
            </div>
            {footer && <div className="border-t border-neutral-200">{footer}</div>}
        </SectionCard>
    );
}

export function RangeSegment({
    value,
    onChange,
}: {
    value: GroupRangeDays;
    onChange: (d: GroupRangeDays) => void;
}) {
    return (
        <Segmented
            options={GROUP_RANGE_OPTIONS.map((d) => ({ value: d, label: `${d}d` }))}
            value={value}
            onChange={onChange}
        />
    );
}
