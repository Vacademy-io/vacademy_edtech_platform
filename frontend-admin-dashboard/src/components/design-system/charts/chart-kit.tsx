import type { ReactNode } from 'react';
import type { TooltipProps } from 'recharts';
import { cn } from '@/lib/utils';

/**
 * Everything a chart in this app needs to look like the others. Recharts takes SVG paint
 * values, so tokens go in as hsl(var(--token)).
 *
 * Which colour:
 * - one series: `CHART.brand` (the institute's colour);
 * - that series next to a result or the period before: `CHART.ink`, `CHART.previous`;
 * - several kinds of thing: `chartColor(0)`, `chartColor(1)`… in order, never by eye;
 * - good, warning, bad: `CHART.good`, `CHART.warning`, `CHART.bad`, and only when it means that.
 */
export const CHART = {
    brand: 'hsl(var(--primary-500))',
    /** A second bar of the same thing: expected behind present, target behind done. */
    brandSoft: 'hsl(var(--primary-200))',
    ink: 'hsl(var(--c-ink-800))',
    previous: 'hsl(var(--c-ink-400))',
    other: 'hsl(var(--chart-other))',
    good: 'hsl(var(--success-500))',
    warning: 'hsl(var(--warning-500))',
    bad: 'hsl(var(--danger-500))',
    grid: 'hsl(var(--border))',
    axis: 'hsl(var(--muted-foreground))',
    surface: 'hsl(var(--card))',
    hover: 'hsl(var(--c-ink-100))',
} as const;

/** Several series, in this order. The order keeps neighbours apart for colour-blind readers. */
export const CHART_SERIES = [
    'hsl(var(--chart-1))',
    'hsl(var(--chart-2))',
    'hsl(var(--chart-3))',
    'hsl(var(--chart-4))',
    'hsl(var(--chart-5))',
    'hsl(var(--chart-6))',
    'hsl(var(--chart-7))',
    'hsl(var(--chart-8))',
] as const;

/** The colour of the nth series. After the eighth everything is "Other", never a repeat. */
export const chartColor = (index: number): string => CHART_SERIES[index] ?? CHART.other;

/** Spread on XAxis / YAxis. */
export const chartAxis = {
    tick: { fill: CHART.axis, fontSize: 11 },
    tickLine: false,
    axisLine: false,
} as const;

/** Spread on CartesianGrid: level hairlines only. */
export const chartGrid = { vertical: false, stroke: CHART.grid } as const;

/** Space around a plot, so the first and last points are not cut. */
export const chartMargin = { top: 8, right: 8, left: 8, bottom: 0 } as const;

/** No rows, or every value 0 or missing: say so in a sentence, do not draw a flat line. */
export const nothingToDraw = (data: ReadonlyArray<object>, keys: readonly string[]): boolean =>
    data.every((row) => keys.every((key) => !Number((row as Record<string, unknown>)[key])));

/**
 * Width of a number scale. 36 px holds four characters; a longer top number gets the room it
 * needs, so its first digit is not cut off. The scale may round up past the largest value.
 * `stacked`: the bars sit on top of each other, so the scale goes up to their sum.
 */
export const axisWidthFor = (
    data: ReadonlyArray<object>,
    keys: readonly string[],
    format: (value: number) => string = String,
    stacked = false
): number => {
    let top = 0;
    for (const row of data) {
        let sum = 0;
        for (const key of keys) {
            const value = Number((row as Record<string, unknown>)[key]) || 0;
            sum += value;
            if (!stacked) top = Math.max(top, value);
        }
        if (stacked) top = Math.max(top, sum);
    }
    return Math.max(36, 8 + 7 * format(Math.ceil(top * 1.25)).length);
};

/** The dot that follows the pointer along a line. */
export const chartActiveDot = (color: string) => ({
    r: 5,
    fill: color,
    stroke: CHART.surface,
    strokeWidth: 2,
});

/** The panel a chart shows on hover. */
export function ChartTooltipBox({
    title,
    className,
    children,
}: {
    title?: ReactNode;
    className?: string;
    children: ReactNode;
}) {
    return (
        <div
            className={cn(
                'min-w-36 rounded-lg border border-neutral-200 bg-popover px-3 py-2 text-caption shadow-lg',
                className
            )}
        >
            {title && <p className="mb-1 font-semibold text-neutral-900">{title}</p>}
            {children}
        </div>
    );
}

type Value = number | string;

/** Give this to recharts: `<Tooltip content={<ChartTooltip names={…} format={…} />} />`. */
export function ChartTooltip({
    active,
    payload,
    label,
    names,
    format,
    formatLabel,
}: Partial<TooltipProps<Value, string>> & {
    /** What each series is called, by its data key. */
    names?: Record<string, string>;
    format?: (value: Value, key: string) => ReactNode;
    formatLabel?: (label: string) => ReactNode;
}) {
    if (!active || !payload?.length) return null;
    return (
        <ChartTooltipBox title={formatLabel ? formatLabel(String(label ?? '')) : label}>
            <ul className="flex flex-col gap-0.5">
                {payload
                    .filter((row) => row.value !== null && row.value !== undefined)
                    .map((row) => {
                        const key = String(row.dataKey ?? row.name ?? '');
                        return (
                            <li key={key} className="flex items-center gap-2 text-neutral-600">
                                <ChartKey color={row.color ?? row.stroke ?? row.fill} />
                                <span className="flex-1">{names?.[key] ?? row.name}</span>
                                <span className="ms-3 font-semibold tabular-nums text-neutral-900">
                                    {format ? format(row.value as Value, key) : row.value}
                                </span>
                            </li>
                        );
                    })}
            </ul>
        </ChartTooltipBox>
    );
}

/** The small bar of colour that says which series a word is about. */
export function ChartKey({ color, className }: { color?: string; className?: string }) {
    return (
        <span
            aria-hidden
            className={cn('h-1 w-3 shrink-0 rounded-full', className)}
            style={{ background: color }} // design-lint-ignore: the series colour is data
        />
    );
}

/** Names the series under a chart. Not needed for one series: the title already says it. */
export function ChartLegend({
    items,
    className,
}: {
    items: readonly { key: string; label: ReactNode; color: string; value?: ReactNode }[];
    className?: string;
}) {
    return (
        <ul
            className={cn(
                'flex flex-wrap items-center gap-x-4 gap-y-1 text-caption text-neutral-600',
                className
            )}
        >
            {items.map((item) => (
                <li key={item.key} className="flex items-center gap-1.5">
                    <ChartKey color={item.color} />
                    <span>{item.label}</span>
                    {item.value !== undefined && (
                        <span className="font-semibold tabular-nums text-neutral-900">
                            {item.value}
                        </span>
                    )}
                </li>
            ))}
        </ul>
    );
}
