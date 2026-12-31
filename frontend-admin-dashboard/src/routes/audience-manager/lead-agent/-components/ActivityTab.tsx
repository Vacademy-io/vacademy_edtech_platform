import { useMemo } from 'react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Skeleton } from '@/components/ui/skeleton';
import { formatDate, formatNumber } from '@/lib/formatters';
import { EmptyState, ErrorState } from '@/routes/manage-pages/site-assistant/-components/TabStates';
import type { AgentStatsDay } from '../-types';
import { useAgentStats } from '../-hooks/use-lead-agent';
import { apiErrorMessage } from '../-services/lead-agent-api';
import {
    axisWidthFor,
    CHART,
    chartAxis,
    chartGrid,
    ChartLegend,
    chartMargin,
    ChartTooltip,
} from '@/components/design-system/charts/chart-kit';
import { SectionCard } from '@/components/design-system/section-card';
import {
    Table,
    TableBody,
    TableCell,
    TableFooter,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

const DAYS = 14;

const SERIES = [
    { key: 'delivered', label: 'Delivered', color: CHART.good },
    { key: 'review', label: 'To approve', color: CHART.warning },
    { key: 'rejected', label: 'Rejected', color: CHART.previous },
] as const;

const COLUMNS: { key: keyof AgentStatsDay; label: string }[] = [
    { key: 'discovered', label: 'Found' },
    { key: 'researched', label: 'Researched' },
    { key: 'delivered', label: 'Delivered' },
    { key: 'review', label: 'To approve' },
    { key: 'rejected', label: 'Rejected' },
    { key: 'searches', label: 'Searches' },
    { key: 'pages', label: 'Pages read' },
    { key: 'credits', label: 'Credits' },
];

const dayLabel = (day: string) => formatDate(`${day}T00:00:00`, { year: undefined });

/** Last 14 days of the agent's counters (lead_agent_day). */
export function ActivityTab({ agentId }: { agentId: string }) {
    const q = useAgentStats(agentId, DAYS);
    const rows = useMemo(
        () => [...(q.data ?? [])].sort((a, b) => a.day.localeCompare(b.day)),
        [q.data]
    );
    const totals = useMemo(() => {
        const t: Record<string, number> = {};
        for (const c of COLUMNS) t[c.key] = rows.reduce((s, r) => s + Number(r[c.key] || 0), 0);
        return t;
    }, [rows]);

    if (q.isLoading) return <Skeleton className="h-64 w-full" />;
    if (q.isError)
        return (
            <ErrorState
                message={apiErrorMessage(q.error, 'Could not load the activity.')}
                onRetry={() => void q.refetch()}
            />
        );
    if (rows.length === 0)
        return (
            <EmptyState title="No activity yet">
                Daily numbers appear here once the agent has run.
            </EmptyState>
        );

    const chartData = rows.map((r) => ({ ...r, label: dayLabel(r.day) }));

    return (
        <div className="flex flex-col gap-6">
            <SectionCard title={<>Leads per day, last {DAYS} days</>}>
                <div className="h-56 w-full">
                    <ResponsiveContainer width="100%" height="100%">
                        <BarChart data={chartData} margin={chartMargin}>
                            <CartesianGrid {...chartGrid} />
                            <XAxis dataKey="label" minTickGap={16} {...chartAxis} />
                            <YAxis
                                allowDecimals={false}
                                width={axisWidthFor(
                                    chartData,
                                    SERIES.map((x) => x.key),
                                    String,
                                    true
                                )}
                                {...chartAxis}
                            />
                            <Tooltip
                                cursor={{ fill: CHART.hover }}
                                content={
                                    <ChartTooltip
                                        names={Object.fromEntries(
                                            SERIES.map((x) => [x.key, x.label])
                                        )}
                                    />
                                }
                            />
                            {SERIES.map((x, i) => (
                                <Bar
                                    key={x.key}
                                    isAnimationActive={false}
                                    dataKey={x.key}
                                    stackId="leads"
                                    fill={x.color}
                                    stroke={CHART.surface}
                                    strokeWidth={1}
                                    maxBarSize={24}
                                    radius={i === SERIES.length - 1 ? [4, 4, 0, 0] : 0}
                                />
                            ))}
                        </BarChart>
                    </ResponsiveContainer>
                </div>
                <ChartLegend items={SERIES} className="mt-3" />
            </SectionCard>

            <div className="overflow-x-auto rounded-xl border border-neutral-200">
                <Table className="min-w-max">
                    <TableHeader className="bg-neutral-50">
                        <TableRow>
                            <TableHead scope="col">Day</TableHead>
                            {COLUMNS.map((c) => (
                                <TableHead key={c.key} scope="col" className="text-end">
                                    {c.label}
                                </TableHead>
                            ))}
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {[...rows].reverse().map((r) => (
                            <TableRow key={r.day}>
                                <TableHead
                                    scope="row"
                                    className="h-auto py-2.5 text-body text-neutral-900"
                                >
                                    {dayLabel(r.day)}
                                </TableHead>
                                {COLUMNS.map((c) => (
                                    <TableCell key={c.key} className="text-end">
                                        {formatNumber(Number(r[c.key] || 0), {
                                            maximumFractionDigits: c.key === 'credits' ? 2 : 0,
                                        })}
                                    </TableCell>
                                ))}
                            </TableRow>
                        ))}
                    </TableBody>
                    <TableFooter>
                        <TableRow>
                            <TableHead scope="row">Total</TableHead>
                            {COLUMNS.map((c) => (
                                <TableCell key={c.key} className="text-end font-semibold">
                                    {formatNumber(totals[c.key] ?? 0, {
                                        maximumFractionDigits: c.key === 'credits' ? 2 : 0,
                                    })}
                                </TableCell>
                            ))}
                        </TableRow>
                    </TableFooter>
                </Table>
            </div>
        </div>
    );
}
