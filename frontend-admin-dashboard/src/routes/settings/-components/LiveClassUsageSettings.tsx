import { Fragment, useMemo, useState } from 'react';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretRight, Clock, VideoCamera, CalendarBlank, Trash } from '@phosphor-icons/react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card';
import { Skeleton } from '@/components/ui/skeleton';
import { Alert, AlertDescription } from '@/components/ui/alert';
import { Badge } from '@/components/ui/badge';
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@/components/ui/select';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { getInstituteId } from '@/constants/helper';
import { useLiveClassUsage, type LiveClassUsageDay } from '../-services/live-class-usage';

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
    return new Date(2000, 0, 1, h, m).toLocaleTimeString(locale, { hour: 'numeric', minute: '2-digit' });
}

function dayLabel(date: string, locale: string): string {
    return new Date(`${date}T00:00:00`).toLocaleDateString(locale, { weekday: 'short', day: 'numeric', month: 'short' });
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
    const { data, isLoading, isError } = useLiveClassUsage(instituteId, month);

    const monthLabel = (m: string) =>
        new Date(`${m}-01T00:00:00`).toLocaleDateString(locale, { month: 'long', year: 'numeric' });

    const pad = data ? hours(data.padding_minutes, locale) : '1 h';

    return (
        <div className="flex flex-col gap-6">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div className="max-w-2xl">
                    <h2 className="text-lg font-semibold">Live class usage</h2>
                    <p className="text-sm text-muted-foreground">
                        Hours your live class server was running each day. The server starts {pad} before the
                        day&apos;s first class and stops {pad} after the last one, so classes from 4 PM to 10 PM
                        count as 3 PM to 11 PM. Breaks of up to 2 hours between classes are counted; longer
                        breaks are not. Classes deleted after they took place are still counted. Only classes on
                        Vacademy Meet are included; Google Meet, Zoom and YouTube classes are not.
                    </p>
                </div>
                <Select value={month} onValueChange={setMonth}>
                    <SelectTrigger className="w-48">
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
            </div>

            {isLoading && (
                <div className="flex flex-col gap-4">
                    <Skeleton className="h-28 w-full" />
                    <Skeleton className="h-64 w-full" />
                </div>
            )}
            {isError && (
                <Alert variant="destructive">
                    <AlertDescription>Could not load live class usage. Please try again later.</AlertDescription>
                </Alert>
            )}

            {data && (
                <>
                    <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
                        <Card>
                            <CardHeader className="pb-2">
                                <CardDescription className="flex items-center gap-2">
                                    <Clock className="size-4" /> Server hours
                                </CardDescription>
                                <CardTitle className="text-2xl">{hours(data.total_billed_minutes, locale)}</CardTitle>
                            </CardHeader>
                            <CardContent className="text-xs text-muted-foreground">
                                Including {pad} before the first and after the last class each day
                            </CardContent>
                        </Card>
                        <Card>
                            <CardHeader className="pb-2">
                                <CardDescription className="flex items-center gap-2">
                                    <VideoCamera className="size-4" /> Class hours
                                </CardDescription>
                                <CardTitle className="text-2xl">{hours(data.total_class_minutes, locale)}</CardTitle>
                            </CardHeader>
                            <CardContent className="text-xs text-muted-foreground">
                                Time when at least one class was on
                            </CardContent>
                        </Card>
                        <Card>
                            <CardHeader className="pb-2">
                                <CardDescription className="flex items-center gap-2">
                                    <CalendarBlank className="size-4" /> Days with classes
                                </CardDescription>
                                <CardTitle className="text-2xl">{data.days_with_classes}</CardTitle>
                            </CardHeader>
                            <CardContent className="text-xs text-muted-foreground">
                                {data.total_classes.toLocaleString(locale)} classes
                            </CardContent>
                        </Card>
                        <Card>
                            <CardHeader className="pb-2">
                                <CardDescription className="flex items-center gap-2">
                                    <Trash className="size-4" /> Deleted classes counted
                                </CardDescription>
                                <CardTitle className="text-2xl">{data.total_deleted_classes}</CardTitle>
                            </CardHeader>
                            <CardContent className="text-xs text-muted-foreground">
                                Deleted after they took place
                            </CardContent>
                        </Card>
                    </div>

                    {data.days.length === 0 ? (
                        <Card>
                            <CardContent className="py-10 text-center text-sm text-muted-foreground">
                                No Vacademy Meet classes took place in {monthLabel(data.month)}.
                            </CardContent>
                        </Card>
                    ) : (
                        <>
                            <Card>
                                <CardHeader>
                                    <CardTitle className="text-base">Server hours per day</CardTitle>
                                </CardHeader>
                                <CardContent className="h-56">
                                    <ResponsiveContainer width="100%" height="100%">
                                        <BarChart data={data.days.map((d) => ({ date: d.date, h: d.billed_minutes / 60 }))}>
                                            <CartesianGrid strokeDasharray="3 3" vertical={false} />
                                            <XAxis
                                                dataKey="date"
                                                tickFormatter={(d: string) => String(Number(d.slice(8, 10)))}
                                                fontSize={12}
                                            />
                                            <YAxis fontSize={12} width={32} allowDecimals={false} />
                                            <Tooltip
                                                formatter={(v: number) => [hours(v * 60, locale), 'Server hours']}
                                                labelFormatter={(d) => dayLabel(String(d), locale)}
                                            />
                                            <Bar dataKey="h" fill="hsl(var(--primary))" radius={[4, 4, 0, 0]} />
                                        </BarChart>
                                    </ResponsiveContainer>
                                </CardContent>
                            </Card>

                            <Card>
                                <CardHeader>
                                    <CardTitle className="text-base">Day by day</CardTitle>
                                    <CardDescription>
                                        Times in {data.timezone}. Click a day to see its classes.
                                    </CardDescription>
                                </CardHeader>
                                <CardContent className="overflow-x-auto">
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
                                </CardContent>
                            </Card>
                        </>
                    )}
                </>
            )}
        </div>
    );
}
