import { Fragment, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretRight } from '@phosphor-icons/react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Skeleton } from '@/components/ui/skeleton';
import { Badge } from '@/components/ui/badge';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { getInstituteId } from '@/constants/helper';
import { useLiveClassUsage, type LiveClassUsageDay } from '../-services/live-class-usage';
import { SectionCard } from '@/components/design-system/section-card';
import { PageHeader } from '@/components/design-system/page-header';
import { CHART, chartAxis, chartGrid, chartMargin, ChartTooltip } from '@/components/design-system/charts/chart-kit';
import { EmptyState, ErrorState } from '@/components/design-system/empty-state';
import { Stat, StatStrip, StatStripSkeleton } from '@/components/design-system/stat-strip';
import { Explainer, Explainers } from '@/components/settings/shell/explainer';
import { formatTime, formatDate } from '@/lib/formatters';

const REASON_LABELS: Record<string, string> = {
    scheduled: 'Held as scheduled',
    attendance: 'Deleted later; attendance was recorded',
    recording: 'Deleted later; it was recorded',
    deleted_after_start: 'Deleted after it started',
};

/** Last 12 months, newest first, as yyyy-MM. */
function recentMonths(): string[] {
    const out: string[] = [];
    const d = new Date();
    d.setDate(1);
    for (let i = 0; i < 12; i++) {
        out.push(`${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}`);
        d.setMonth(d.getMonth() - 1);
    }
    return out;
}

function hours(minutes: number, locale: string): string {
    return `${(minutes / 60).toLocaleString(locale, { maximumFractionDigits: 2 })} h`;
}

/** "2026-12-04T15:00" → "3:00 PM" (no timezone shift: the server already sent local time). */
function clock(local: string, locale: string): string {
    const [h, m] = local.slice(11, 16).split(':').map(Number);
    return formatTime(new Date(2000, 0, 1, h, m));
}

function dayLabel(date: string, locale: string): string {
    return formatDate(`${date}T00:00:00`, { weekday: 'short', year: undefined });
}

/** Adds "(next day)" when a time falls after the row's date. */
function clockOn(local: string, date: string, locale: string): string {
    return clock(local, locale) + (local.slice(0, 10) > date ? ' (next day)' : '');
}

function DayClasses({ day, locale }: { day: LiveClassUsageDay; locale: string }) {
    return (
        <div className="flex flex-col gap-1.5 py-2">
            {day.class_list.map((c) => (
                <div key={c.schedule_id} className="flex flex-wrap items-center gap-x-3 gap-y-1 text-sm">
                    <span className="w-40 shrink-0 text-muted-foreground">
                        {clock(c.start, locale)} – {clockOn(c.end, day.date, locale)}
                    </span>
                    <span className="font-medium">{c.title || 'Untitled class'}</span>
                    {c.deleted && (
                        <Badge variant="outline" className="text-xs">
                            {REASON_LABELS[c.counted_because] ?? 'Deleted'}
                        </Badge>
                    )}
                </div>
            ))}
        </div>
    );
}

/**
 * Settings → Live Class Usage: how many hours the live-class server ran each day.
 * The server runs from one hour before the day's first class to one hour after its
 * last class; classes deleted after they ran still count.
 */
export default function LiveClassUsageSettings() {
    const { i18n } = useTranslation();
    const locale = i18n.language || 'en';
    const instituteId = getInstituteId();
    const months = useMemo(recentMonths, []);
    const [month, setMonth] = useState(months[0]!);
    const [open, setOpen] = useState<Record<string, boolean>>({});
    const { data, isLoading, isError, refetch } = useLiveClassUsage(instituteId, month);

    const monthLabel = (m: string) =>
        new Date(`${m}-01T00:00:00`).toLocaleDateString(locale, { month: 'long', year: 'numeric' });

    const pad = data ? hours(data.padding_minutes, locale) : '1 h';

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title="Live class usage"
                description="How many hours your live class server was running each day."
                actions={
                    <Select value={month} onValueChange={setMonth}>
                        <SelectTrigger className="h-9 w-48" aria-label="Month">
                            <SelectValue />
                        </SelectTrigger>
                        <SelectContent>
                            {months.map((m) => (
                                <SelectItem key={m} value={m}>
                                    {monthLabel(m)}
                                </SelectItem>
                            ))}
                        </SelectContent>
                    </Select>
                }
            />

            {isLoading && (
                <>
                    <StatStripSkeleton count={4} />
                    <Skeleton className="h-64 w-full" />
                </>
            )}
            {isError && (
                <ErrorState title="Live class usage did not load" onRetry={() => void refetch()} />
            )}

            {data && (
                <>
                    <StatStrip columns={4}>
                        <Stat
                            label="Server hours"
                            value={hours(data.total_billed_minutes, locale)}
                            hint={`From ${pad} before each day's first class to ${pad} after the last`}
                        />
                        <Stat
                            label="Class hours"
                            value={hours(data.total_class_minutes, locale)}
                            hint="When at least one class was on"
                        />
                        <Stat
                            label="Days with classes"
                            value={data.days_with_classes}
                            hint={`${data.total_classes.toLocaleString(locale)} classes`}
                        />
                        <Stat
                            label="Deleted classes counted"
                            value={data.total_deleted_classes}
                            hint="Deleted after they took place"
                        />
                    </StatStrip>

                    {data.days.length === 0 ? (
                        <SectionCard>
                            <EmptyState
                                compact
                                title={`No classes in ${monthLabel(data.month)}`}
                                description="Only classes on Vacademy Meet are counted here."
                            />
                        </SectionCard>
                    ) : (
                        <>
                            <SectionCard title="Server hours per day">
                                <div className="h-56">
                                    <ResponsiveContainer width="100%" height="100%">
                                        <BarChart
                                            data={data.days.map((d) => ({
                                                date: d.date,
                                                h: d.billed_minutes / 60,
                                            }))}
                                            margin={chartMargin}
                                        >
                                            <CartesianGrid {...chartGrid} />
                                            <XAxis
                                                {...chartAxis}
                                                dataKey="date"
                                                tickFormatter={(d: string) =>
                                                    String(Number(d.slice(8, 10)))
                                                }
                                            />
                                            <YAxis {...chartAxis} width={32} allowDecimals={false} />
                                            <Tooltip
                                                cursor={{ fill: CHART.hover }}
                                                content={
                                                    <ChartTooltip
                                                        names={{ h: 'Server hours' }}
                                                        format={(v) => hours(Number(v) * 60, locale)}
                                                        formatLabel={(d) => dayLabel(d, locale)}
                                                    />
                                                }
                                            />
                                            <Bar
                                                dataKey="h"
                                                fill={CHART.brand}
                                                maxBarSize={24}
                                                radius={[4, 4, 0, 0]}
                                            />
                                        </BarChart>
                                    </ResponsiveContainer>
                                </div>
                            </SectionCard>

                            <SectionCard
                                title="Day by day"
                                description={<>Times in {data.timezone}. Choose a day to see its classes.</>}
                                flush
                            >
                                <div className="overflow-x-auto">
                                    <Table>
                                        <TableHeader>
                                            <TableRow>
                                                <TableHead>Date</TableHead>
                                                <TableHead>Classes</TableHead>
                                                <TableHead>Server on</TableHead>
                                                <TableHead className="text-right">Server hours</TableHead>
                                            </TableRow>
                                        </TableHeader>
                                        <TableBody>
                                            {data.days.map((d) => (
                                                <Fragment key={d.date}>
                                                    <TableRow
                                                        className="cursor-pointer"
                                                        onClick={() => setOpen((o) => ({ ...o, [d.date]: !o[d.date] }))}
                                                    >
                                                        <TableCell className="whitespace-nowrap font-medium">
                                                            <span className="inline-flex items-center gap-1">
                                                                {open[d.date] ? <CaretDown className="size-3.5" /> : <CaretRight className="size-3.5" />}
                                                                {dayLabel(d.date, locale)}
                                                            </span>
                                                        </TableCell>
                                                        <TableCell className="whitespace-nowrap">
                                                            {d.classes}
                                                            {d.deleted_classes > 0 && (
                                                                <span className="text-muted-foreground"> ({d.deleted_classes} deleted)</span>
                                                            )}
                                                        </TableCell>
                                                        <TableCell className="whitespace-nowrap text-muted-foreground">
                                                            {(d.server_windows?.length
                                                                ? d.server_windows
                                                                : [{ start: d.server_start, end: d.server_end }]
                                                            )
                                                                .map((w) => `${clock(w.start, locale)} – ${clockOn(w.end, d.date, locale)}`)
                                                                .join(', ')}
                                                            {d.in_progress && <Badge variant="outline" className="ml-2 text-xs">Today, so far</Badge>}
                                                        </TableCell>
                                                        <TableCell className="text-right font-medium">
                                                            {hours(d.billed_minutes, locale)}
                                                        </TableCell>
                                                    </TableRow>
                                                    {open[d.date] && (
                                                        <TableRow className="hover:bg-transparent">
                                                            <TableCell colSpan={4} className="bg-muted/30">
                                                                <p className="text-xs text-muted-foreground">
                                                                    First class {clock(d.first_class_start, locale)}, last class ends{' '}
                                                                    {clockOn(d.last_class_end, d.date, locale)} · {hours(d.class_minutes, locale)} of classes
                                                                </p>
                                                                <DayClasses day={d} locale={locale} />
                                                            </TableCell>
                                                        </TableRow>
                                                    )}
                                                </Fragment>
                                            ))}
                                            <TableRow className="hover:bg-transparent">
                                                <TableCell className="font-semibold">Total</TableCell>
                                                <TableCell className="font-semibold">{data.total_classes}</TableCell>
                                                <TableCell />
                                                <TableCell className="text-right font-semibold">
                                                    {hours(data.total_billed_minutes, locale)}
                                                </TableCell>
                                            </TableRow>
                                        </TableBody>
                                    </Table>
                                </div>
                            </SectionCard>
                        </>
                    )}
                    <Explainers>
                        <Explainer
                            title="How the hours are counted"
                            points={[
                                `The server starts ${pad} before the day's first class and stops ${pad} after the last one. Classes from 4 PM to 10 PM count as 3 PM to 11 PM.`,
                                'A break of up to 2 hours between classes is counted. A longer break is not.',
                                'A class deleted after it took place is still counted.',
                                'Only classes on Vacademy Meet are counted, not Google Meet, Zoom or YouTube.',
                            ]}
                        />
                    </Explainers>
                </>
            )}
        </div>
    );
}
