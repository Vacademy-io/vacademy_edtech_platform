import { addDays, format, parseISO, startOfWeek } from 'date-fns';
import type { RollCallEntry, RollCallStatus, TimetableClass } from '@/services/class-timetable';

export const dayKey = (date: Date): string => format(date, 'yyyy-MM-dd');

/** Monday to Sunday of the week `date` is in. */
export const weekDays = (date: Date): string[] => {
    const monday = startOfWeek(date, { weekStartsOn: 1 });
    return Array.from({ length: 7 }, (_, i) => dayKey(addDays(monday, i)));
};

/** Dates are plain calendar days, so they are never shifted to the viewer's time zone. */
export const shortDate = (day: string): string =>
    parseISO(day).toLocaleDateString(undefined, { day: 'numeric', month: 'short' });

export const longDate = (day: string): string =>
    parseISO(day).toLocaleDateString(undefined, { weekday: 'long', day: 'numeric', month: 'long' });

export const groupByDay = (classes: TimetableClass[]): Map<string, TimetableClass[]> => {
    const days = new Map<string, TimetableClass[]>();
    classes.forEach((c) => days.set(c.date, [...(days.get(c.date) ?? []), c]));
    return days;
};

export const timeRange = (c: { startTime: string; endTime: string | null }): string =>
    c.endTime ? `${c.startTime} – ${c.endTime}` : c.startTime;

export const placeLabel = (c: TimetableClass): string =>
    [c.venue?.name, c.venue?.building].filter(Boolean).join(', ');

/** Whether a class day has come, on the class's own clock. */
export const hasHappened = (c: TimetableClass, now = new Date()): boolean => {
    let today = dayKey(now);
    try {
        today = new Intl.DateTimeFormat('en-CA', { timeZone: c.timezone }).format(now);
    } catch {
        // An unknown zone: the viewer's own day is close enough.
    }
    return c.date <= today;
};

/** Everyone not marked yet becomes present; a mark already made is kept. */
export const markRestPresent = (entries: RollCallEntry[]): RollCallEntry[] =>
    entries.map((e) => (e.status ? e : { ...e, status: 'PRESENT' as const }));

/** Minutes are kept only for a late student. */
export const withStatus = (entry: RollCallEntry, status: RollCallStatus): RollCallEntry => ({
    ...entry,
    status,
    lateMinutes: status === 'LATE' ? entry.lateMinutes ?? 5 : null,
});

/** The marks that differ from what is saved: only those are sent. */
export const changedEntries = (
    saved: RollCallEntry[],
    current: RollCallEntry[]
): RollCallEntry[] => {
    const before = new Map(saved.map((e) => [e.userId, e]));
    return current.filter((e) => {
        const old = before.get(e.userId);
        return (
            e.status &&
            (old?.status !== e.status || (old?.lateMinutes ?? null) !== (e.lateMinutes ?? null))
        );
    });
};
