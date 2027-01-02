import { useMemo, useState } from 'react';
import {
    Area,
    Bar,
    BarChart,
    CartesianGrid,
    Cell,
    ComposedChart,
    LabelList,
    Line,
    ResponsiveContainer,
    Tooltip,
    XAxis,
    YAxis,
} from 'recharts';
import { cn } from '@/lib/utils';
import {
    CHART,
    chartActiveDot,
    chartAxis,
    chartGrid,
    ChartLegend,
    ChartTooltipBox,
} from '@/components/design-system/charts/chart-kit';
import { DeltaText, percentDelta, Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';
import type {
    DashboardForecastMonth,
    DashboardSeriesPoint,
    DashboardYearPoint,
} from '@/services/payment-dashboard';
import {
    formatCompact,
    formatFull,
    heatLevel,
    monthLabel,
    percentChange,
    visibleYears,
} from '../-utils/dashboardMath';
import { formatDate } from '@/lib/formatters';

/**
 * The hero card's trend: money collected in each of the last 12 months as a filled area, with the
 * same months a year earlier as a dashed line for scale.
 */
export function CollectedTrend({
    months,
    currency,
}: {
    months: DashboardSeriesPoint[];
    currency: string | null;
}) {
    const last12 = months.slice(-12);
    const prior12 = months.slice(-24, -12);
    const data = last12.map((p, i) => ({
        label: monthLabel(p.bucket),
        full: monthLabel(p.bucket, true),
        current: p.collected,
        previous: prior12[i]?.collected ?? 0,
    }));
    const hasPrevious = data.some((d) => d.previous > 0);
    return (
        <div className="h-40">
            <ResponsiveContainer width="100%" height="100%">
                <ComposedChart data={data} margin={{ top: 8, right: 4, bottom: 0, left: 4 }}>
                    <XAxis dataKey="label" {...chartAxis} interval="preserveStartEnd" />
                    <YAxis hide />
                    <Tooltip
                        cursor={{ stroke: CHART.grid }}
                        content={({ active, payload }) => {
                            if (!active || !payload?.length) return null;
                            const p = payload[0]!.payload as (typeof data)[number];
                            return (
                                <ChartTooltipBox title={p.full}>
                                    <div className="font-semibold text-neutral-900">
                                        {formatFull(p.current, currency)} collected
                                    </div>
                                    {hasPrevious && (
                                        <div className="text-neutral-600">
                                            A year earlier: {formatFull(p.previous, currency)}
                                        </div>
                                    )}
                                </ChartTooltipBox>
                            );
                        }}
                    />
                    {hasPrevious && (
                        <Line
                            dataKey="previous"
                            type="linear"
                            stroke={CHART.previous}
                            strokeDasharray="4 4"
                            strokeWidth={2}
                            dot={false}
                            activeDot={false}
                            isAnimationActive={false}
                        />
                    )}
                    <Area
                        dataKey="current"
                        type="linear"
                        stroke={CHART.brand}
                        strokeWidth={2}
                        fill={CHART.brand}
                        fillOpacity={0.1}
                        dot={false}
                        activeDot={chartActiveDot(CHART.brand)}
                        isAnimationActive={false}
                    />
                </ComposedChart>
            </ResponsiveContainer>
        </div>
    );
}

type Metric = 'collected' | 'payers' | 'new_payers';

const METRICS: { key: Metric; label: string }[] = [
    { key: 'collected', label: 'Collected' },
    { key: 'payers', label: 'Paying learners' },
    { key: 'new_payers', label: 'New paying learners' },
];

/**
 * The last 12 months as bars with the same month a year earlier as a line — one scale, so the two
 * read against each other directly.
 */
export function RevenueByMonth({
    months,
    currency,
}: {
    months: DashboardSeriesPoint[];
    currency: string | null;
}) {
    const [metric, setMetric] = useState<Metric>('collected');
    const value = (p: DashboardSeriesPoint | undefined) =>
        !p
            ? 0
            : metric === 'collected'
              ? p.collected
              : metric === 'payers'
                ? p.payers
                : p.new_payers ?? 0;
    const fmt = (v: number) =>
        metric === 'collected' ? formatCompact(v, currency) : v.toLocaleString('en-IN');

    const last12 = months.slice(-12);
    const prior12 = months.slice(-24, -12);
    const data = last12.map((p, i) => ({
        label: monthLabel(p.bucket),
        full: monthLabel(p.bucket, true),
        current: value(p),
        previous: value(prior12[i]),
    }));
    // A learner who pays every month is one paying learner in each month, so twelve monthly counts
    // do not add up to a yearly headcount. That tab shows the monthly average instead of a sum.
    // (Collected and first payments do add up.)
    const averaged = metric === 'payers';
    const total = data.reduce((s, d) => s + d.current, 0) / (averaged ? data.length || 1 : 1);
    const previousTotal =
        data.reduce((s, d) => s + d.previous, 0) / (averaged ? data.length || 1 : 1);
    const delta = percentDelta(percentChange(total, previousTotal), {
        title: 'Against the 12 months before',
    });
    const best = data.reduce<(typeof data)[number] | null>(
        (b, d) => (d.current > (b?.current ?? 0) ? d : b),
        null
    );

    return (
        <div>
            <Tabs value={metric} onValueChange={(v) => setMetric(v as Metric)}>
                <TabsList>
                    {METRICS.map((m) => (
                        <TabsTrigger key={m.key} value={m.key}>
                            {m.label}
                        </TabsTrigger>
                    ))}
                </TabsList>
            </Tabs>
            <div className="mt-4 flex flex-wrap items-end justify-between gap-x-8 gap-y-3">
                <div>
                    <div className="flex flex-wrap items-baseline gap-x-2">
                        <span className="text-h2 text-neutral-900">
                            {fmt(averaged ? Math.round(total) : total)}
                        </span>
                        {delta && <DeltaText delta={delta} />}
                    </div>
                    <p className="text-caption text-neutral-600">
                        {averaged ? 'Average per month, last 12 months' : 'Last 12 months'}
                        {best && best.current > 0 && `. Best: ${best.full}, ${fmt(best.current)}`}
                    </p>
                </div>
                <ChartLegend
                    items={[
                        { key: 'current', label: 'Last 12 months', color: CHART.brand },
                        { key: 'previous', label: 'A year earlier', color: CHART.previous },
                    ]}
                />
            </div>
            <div className="mt-3 h-64">
                <ResponsiveContainer width="100%" height="100%">
                    <ComposedChart data={data} margin={{ top: 8, right: 8, bottom: 0, left: 0 }}>
                        <CartesianGrid {...chartGrid} />
                        <XAxis dataKey="label" {...chartAxis} />
                        <YAxis {...chartAxis} width={56} tickFormatter={(v: number) => fmt(v)} />
                        <Tooltip
                            cursor={{ fill: CHART.hover }}
                            content={({ active, payload }) => {
                                if (!active || !payload?.length) return null;
                                const p = payload[0]!.payload as (typeof data)[number];
                                const ch = percentChange(p.current, p.previous);
                                return (
                                    <ChartTooltipBox title={p.full}>
                                        <div className="font-semibold text-neutral-900">
                                            {metric === 'collected'
                                                ? formatFull(p.current, currency)
                                                : p.current}
                                        </div>
                                        <div className="text-neutral-600">
                                            A year earlier:{' '}
                                            {metric === 'collected'
                                                ? formatFull(p.previous, currency)
                                                : p.previous}
                                        </div>
                                        {ch !== null && p.previous > 0 && (
                                            <DeltaText
                                                delta={{
                                                    text: `${Math.abs(ch).toFixed(1)}%`,
                                                    direction: ch >= 0 ? 'up' : 'down',
                                                    good: ch >= 0,
                                                }}
                                            />
                                        )}
                                    </ChartTooltipBox>
                                );
                            }}
                        />
                        <Bar
                            dataKey="current"
                            fill={CHART.brand}
                            radius={[4, 4, 0, 0]}
                            maxBarSize={24}
                            isAnimationActive={false}
                        />
                        <Line
                            dataKey="previous"
                            stroke={CHART.previous}
                            strokeWidth={2}
                            dot={false}
                            activeDot={chartActiveDot(CHART.previous)}
                            isAnimationActive={false}
                        />
                    </ComposedChart>
                </ResponsiveContainer>
            </div>
        </div>
    );
}

/** Balances still to come, by the month they fall due. */
export function ForecastChart({
    months,
    currency,
}: {
    months: DashboardForecastMonth[];
    currency: string | null;
}) {
    // Up to 12 dated months, and the undated balance (sorted last by the API) is always kept.
    const shown = [
        ...months.filter((m) => m.month).slice(0, 12),
        ...months.filter((m) => !m.month),
    ];
    const data = shown.map((m) => ({
        label: m.month ? monthLabel(m.month) : 'No date',
        full: m.month ? monthLabel(m.month, true) : 'No due date',
        amount: m.amount,
        learners: m.learners,
    }));
    if (data.length === 0) {
        return (
            <p className="py-10 text-center text-body text-neutral-500">
                Nothing scheduled to come in.
            </p>
        );
    }
    return (
        <div className="h-60">
            <ResponsiveContainer width="100%" height="100%">
                <BarChart data={data} margin={{ top: 22, right: 8, bottom: 0, left: 8 }}>
                    <XAxis dataKey="label" {...chartAxis} />
                    <YAxis hide />
                    <Tooltip
                        cursor={{ fill: CHART.hover }}
                        content={({ active, payload }) => {
                            if (!active || !payload?.length) return null;
                            const p = payload[0]!.payload as (typeof data)[number];
                            return (
                                <ChartTooltipBox title={p.full}>
                                    <div className="font-semibold text-neutral-900">
                                        {formatFull(p.amount, currency)} expected
                                    </div>
                                    <div className="text-neutral-600">
                                        {p.learners} learner{p.learners === 1 ? '' : 's'}
                                    </div>
                                </ChartTooltipBox>
                            );
                        }}
                    />
                    <Bar
                        dataKey="amount"
                        fill={CHART.brand}
                        radius={[4, 4, 0, 0]}
                        maxBarSize={32}
                        isAnimationActive={false}
                    >
                        <LabelList
                            dataKey="amount"
                            position="top"
                            formatter={(v: number) => formatCompact(v, currency)}
                            className="fill-neutral-800 text-caption font-semibold"
                        />
                    </Bar>
                </BarChart>
            </ResponsiveContainer>
        </div>
    );
}

/** Collected per financial year; the running year is drawn lighter and marked "so far". */
export function YearChart({
    years,
    currency,
}: {
    years: DashboardYearPoint[];
    currency: string | null;
}) {
    // Years before the institute took any money are empty bars that only push the real ones aside.
    const data = visibleYears(years).map((y) => ({
        label: `FY ${y.financial_year}`,
        amount: y.collected,
        partial: y.partial,
    }));
    if (data.every((d) => d.amount === 0)) {
        return (
            <p className="py-10 text-center text-body text-neutral-500">
                No payments in these years.
            </p>
        );
    }
    return (
        <div>
            <div className="h-56">
                <ResponsiveContainer width="100%" height="100%">
                    <BarChart data={data} margin={{ top: 22, right: 8, bottom: 0, left: 8 }}>
                        <XAxis dataKey="label" {...chartAxis} />
                        <YAxis hide />
                        <Tooltip
                            cursor={{ fill: CHART.hover }}
                            content={({ active, payload }) => {
                                if (!active || !payload?.length) return null;
                                const p = payload[0]!.payload as (typeof data)[number];
                                return (
                                    <ChartTooltipBox
                                        title={`${p.label}${p.partial ? ' (so far)' : ''}`}
                                    >
                                        <div className="font-semibold text-neutral-900">
                                            {formatFull(p.amount, currency)} collected
                                        </div>
                                    </ChartTooltipBox>
                                );
                            }}
                        />
                        <Bar
                            dataKey="amount"
                            radius={[4, 4, 0, 0]}
                            maxBarSize={48}
                            isAnimationActive={false}
                        >
                            {data.map((d) => (
                                <Cell
                                    key={d.label}
                                    fill={d.partial ? CHART.brandSoft : CHART.brand}
                                />
                            ))}
                            <LabelList
                                dataKey="amount"
                                position="top"
                                formatter={(v: number) => formatCompact(v, currency)}
                                className="fill-neutral-800 text-caption font-semibold"
                            />
                        </Bar>
                    </BarChart>
                </ResponsiveContainer>
            </div>
            {data.some((d) => d.partial) && (
                <p className="mt-2 text-caption text-neutral-500">
                    The lighter bar is the current year so far.
                </p>
            )}
        </div>
    );
}

const HEAT_CLASSES = [
    'fill-neutral-100',
    'fill-primary-100',
    'fill-primary-200',
    'fill-primary-300',
    'fill-primary-400',
    'fill-primary-500',
];

/** A calendar day from its "YYYY-MM-DD" bucket, at local midnight (not UTC, which can shift it). */
const dayOf = (bucket: string): Date => {
    const [y, m, d] = bucket.split('-').map(Number);
    return new Date(y ?? 1970, (m ?? 1) - 1, d ?? 1);
};

const WEEKDAYS = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];

/** Money received per day, one square per day, weeks as columns (Monday on top). */
export function CollectionCalendar({
    days,
    currency,
}: {
    days: DashboardSeriesPoint[];
    currency: string | null;
}) {
    const [hover, setHover] = useState<DashboardSeriesPoint | null>(null);
    const { cells, weeks, monthMarks, max, stats } = useMemo(() => {
        const out: { point: DashboardSeriesPoint; week: number; weekday: number }[] = [];
        const marks: { week: number; label: string }[] = [];
        const byWeekday = Array.from({ length: 7 }, () => 0);
        let week = 0;
        let lastMonth = '';
        days.forEach((p, i) => {
            const date = dayOf(p.bucket);
            const weekday = (date.getDay() + 6) % 7; // Monday = 0
            if (i > 0 && weekday === 0) week += 1;
            const monthKey = p.bucket.slice(0, 7);
            if (monthKey !== lastMonth) {
                // A month that starts too close to the previous label would print over it —
                // the newer month wins.
                if (marks.length && week - marks[marks.length - 1]!.week < 3) marks.pop();
                marks.push({ week, label: date.toLocaleDateString('en-IN', { month: 'short' }) });
                lastMonth = monthKey;
            }
            byWeekday[weekday] = (byWeekday[weekday] ?? 0) + p.collected;
            out.push({ point: p, week, weekday });
        });
        const paying = days.filter((p) => p.collected > 0);
        const total = paying.reduce((sum, p) => sum + p.collected, 0);
        const busiest = paying.reduce<DashboardSeriesPoint | null>(
            (b, p) => (p.collected > (b?.collected ?? 0) ? p : b),
            null
        );
        const topWeekday = byWeekday.indexOf(Math.max(...byWeekday));
        return {
            cells: out,
            weeks: week + 1,
            monthMarks: marks,
            max: Math.max(0, ...days.map((p) => p.collected)),
            stats: {
                payingDays: paying.length,
                average: paying.length ? total / paying.length : 0,
                busiest,
                topWeekday: total > 0 ? WEEKDAYS[topWeekday] : null,
            },
        };
    }, [days]);

    const size = 18;
    const gap = 4;
    const left = 34;
    const top = 20;
    const width = left + weeks * (size + gap);
    const height = top + 7 * (size + gap);
    const dayLabel = (bucket: string) =>
        formatDate(dayOf(bucket), { weekday: 'short', year: undefined });

    return (
        <div className="flex flex-col gap-6 xl:flex-row xl:items-start">
            <div className="min-w-0">
                <div className="overflow-x-auto">
                    <svg
                        width={width}
                        height={height}
                        className="block"
                        role="img"
                        aria-label="Money received per day"
                    >
                        {monthMarks.map((m) => (
                            <text
                                key={`${m.week}-${m.label}`}
                                x={left + m.week * (size + gap)}
                                y={12}
                                className="fill-neutral-600 text-caption"
                            >
                                {m.label}
                            </text>
                        ))}
                        {['Mon', 'Wed', 'Fri'].map((d, i) => (
                            <text
                                key={d}
                                x={0}
                                y={top + i * 2 * (size + gap) + size - 4}
                                className="fill-neutral-600 text-caption"
                            >
                                {d}
                            </text>
                        ))}
                        {cells.map((c) => (
                            <rect
                                key={c.point.bucket}
                                x={left + c.week * (size + gap)}
                                y={top + c.weekday * (size + gap)}
                                width={size}
                                height={size}
                                rx={4}
                                className={cn(
                                    HEAT_CLASSES[heatLevel(c.point.collected, max)],
                                    'cursor-pointer'
                                )}
                                onMouseEnter={() => setHover(c.point)}
                                onMouseLeave={() => setHover(null)}
                            />
                        ))}
                    </svg>
                </div>
                <div className="mt-3 flex flex-wrap items-center justify-between gap-3 text-caption text-neutral-500">
                    <span>
                        {hover
                            ? `${dayLabel(hover.bucket)} · ${formatFull(hover.collected, currency)} from ${hover.payments} payment${hover.payments === 1 ? '' : 's'}`
                            : 'Hover a day to see what came in.'}
                    </span>
                    <span className="flex items-center gap-1.5">
                        Less
                        {HEAT_CLASSES.map((c) => (
                            <svg key={c} width={12} height={12} aria-hidden>
                                <rect width={12} height={12} rx={3} className={c} />
                            </svg>
                        ))}
                        More
                    </span>
                </div>
            </div>
            <StatStrip columns={2} compact className="flex-1 auto-rows-[auto_1fr]">
                <Stat label="Days with payments" value={`${stats.payingDays} of ${days.length}`} />
                <Stat
                    label="Average on those days"
                    value={formatCompact(stats.average, currency)}
                />
                <Stat
                    label="Busiest day"
                    value={stats.busiest ? formatCompact(stats.busiest.collected, currency) : '—'}
                    hint={stats.busiest ? dayLabel(stats.busiest.bucket) : undefined}
                />
                <Stat label="Strongest weekday" value={stats.topWeekday ?? '—'} />
            </StatStrip>
        </div>
    );
}
