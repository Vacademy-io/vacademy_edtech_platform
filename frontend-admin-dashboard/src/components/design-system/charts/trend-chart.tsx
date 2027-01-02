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
import { cn } from '@/lib/utils';
import { formatNumber } from '@/lib/formatters';
import {
    axisWidthFor,
    CHART,
    chartActiveDot,
    chartAxis,
    chartGrid,
    ChartLegend,
    ChartTooltip,
    nothingToDraw,
} from './chart-kit';
import { EmptyState } from '../empty-state';

export interface TrendSeries<K extends string = string> {
    key: K;
    label: string;
    /** Left out: the first series is the institute's colour, the next one ink. */
    color?: string;
}

const DEFAULT_COLORS = [CHART.brand, CHART.ink, CHART.previous];

const colorOf = (series: TrendSeries, index: number) =>
    series.color ?? DEFAULT_COLORS[index] ?? CHART.other;

/**
 * Days, weeks or months on the line, one to three counts above it. The first series is what the
 * chart is about (filled softly); the others are read against it, on the same axis.
 */
export function TrendChart<K extends string>({
    data,
    x,
    series,
    formatX = String,
    formatValue = formatNumber,
    label,
    emptyText,
    className,
}: {
    data: ReadonlyArray<Record<K, number | null>>;
    /** The field that holds the day. */
    x: string;
    series: ReadonlyArray<TrendSeries<K>>;
    formatX?: (value: string) => string;
    formatValue?: (value: number) => string;
    /** Says what the picture shows, for screen readers. */
    label: string;
    /** Shown in place of the chart when every value is 0 or missing. Left out: the chart is drawn anyway. */
    emptyText?: string;
    className?: string;
}) {
    const single = data.length === 1;
    const first = series[0];
    if (
        emptyText &&
        nothingToDraw(
            data,
            series.map((s) => s.key)
        )
    ) {
        return (
            <div className={cn('flex h-56 w-full items-center justify-center', className)}>
                <EmptyState compact title={emptyText} />
            </div>
        );
    }
    return (
        <div role="img" aria-label={label} className={cn('h-56 w-full', className)}>
            <ResponsiveContainer width="100%" height="100%">
                <ComposedChart data={[...data]} margin={{ top: 8, right: 8, bottom: 0, left: 0 }}>
                    <CartesianGrid {...chartGrid} />
                    <XAxis
                        dataKey={x}
                        {...chartAxis}
                        tickFormatter={(value) => formatX(String(value))}
                        interval="preserveStartEnd"
                        minTickGap={48}
                        padding={{ left: 8, right: 8 }}
                    />
                    <YAxis
                        {...chartAxis}
                        width={axisWidthFor(
                            data,
                            series.map((s) => s.key),
                            formatValue
                        )}
                        tickCount={4}
                        allowDecimals={false}
                        tickFormatter={(value) => formatValue(Number(value))}
                    />
                    <Tooltip
                        cursor={{ stroke: CHART.previous, strokeWidth: 1 }}
                        content={
                            <ChartTooltip
                                names={Object.fromEntries(series.map((s) => [s.key, s.label]))}
                                format={(value) => formatValue(Number(value))}
                                formatLabel={formatX}
                            />
                        }
                    />
                    {first && (
                        <Area
                            dataKey={first.key}
                            type="linear"
                            stroke={colorOf(first, 0)}
                            strokeWidth={2}
                            fill={colorOf(first, 0)}
                            fillOpacity={0.1}
                            dot={single}
                            activeDot={chartActiveDot(colorOf(first, 0))}
                            isAnimationActive={false}
                        />
                    )}
                    {series.slice(1).map((s, i) => (
                        <Line
                            key={s.key}
                            dataKey={s.key}
                            type="linear"
                            stroke={colorOf(s, i + 1)}
                            strokeWidth={2}
                            dot={single}
                            activeDot={chartActiveDot(colorOf(s, i + 1))}
                            isAnimationActive={false}
                        />
                    ))}
                </ComposedChart>
            </ResponsiveContainer>
        </div>
    );
}

/** The names of the lines, for the card's `actions`. */
export const TrendLegend = ({ series }: { series: ReadonlyArray<TrendSeries> }) => (
    <ChartLegend
        items={series.map((s, i) => ({ key: s.key, label: s.label, color: colorOf(s, i) }))}
    />
);
