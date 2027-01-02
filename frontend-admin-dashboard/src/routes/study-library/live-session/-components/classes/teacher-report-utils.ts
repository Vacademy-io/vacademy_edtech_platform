import {
    addDays,
    addMonths,
    addWeeks,
    endOfMonth,
    endOfWeek,
    startOfMonth,
    startOfWeek,
} from 'date-fns';
import type { TeachingRecord } from '@/services/teacher-report';
import { dayKey, shortDate } from './timetable-utils';

export const RANGES = ['day', 'week', 'month'] as const;
export type Range = (typeof RANGES)[number];

export const rangeOf = (range: Range, anchor: Date): { from: string; to: string } => {
    if (range === 'day') return { from: dayKey(anchor), to: dayKey(anchor) };
    if (range === 'week') {
        return {
            from: dayKey(startOfWeek(anchor, { weekStartsOn: 1 })),
            to: dayKey(endOfWeek(anchor, { weekStartsOn: 1 })),
        };
    }
    return { from: dayKey(startOfMonth(anchor)), to: dayKey(endOfMonth(anchor)) };
};

export const moveRange = (range: Range, anchor: Date, by: 1 | -1): Date => {
    if (range === 'day') return addDays(anchor, by);
    return range === 'week' ? addWeeks(anchor, by) : addMonths(startOfMonth(anchor), by);
};

export const rangeLabel = ({ from, to }: { from: string; to: string }): string =>
    from === to ? shortDate(from) : `${shortDate(from)} – ${shortDate(to)}`;

/** The time of a moment on the class's own clock. */
export const clockTime = (instant: string | null, timezone: string): string => {
    if (!instant) return '';
    const options = { hour: '2-digit', minute: '2-digit', hourCycle: 'h23' } as const;
    try {
        return new Intl.DateTimeFormat('en-GB', { ...options, timeZone: timezone }).format(
            new Date(instant)
        );
    } catch {
        return new Intl.DateTimeFormat('en-GB', options).format(new Date(instant));
    }
};

/** A cell starting with one of these would run as a formula in a spreadsheet. */
const safe = (value: string): string => (/^[=+\-@\t\r]/.test(value) ? `'${value}` : value);

/** One row per teacher and class. A blank cell means not measured. */
export const csvRows = (
    records: TeachingRecord[],
    label: (key: string) => string
): Record<string, string | number>[] =>
    records.map((r) => ({
        [label('column.teacher')]: safe(r.teacher.name ?? ''),
        [label('column.date')]: r.date,
        [label('column.class')]: safe(r.title ?? ''),
        Starts: r.startTime,
        Ends: r.endTime ?? '',
        [label('column.status')]: label(`status.${r.status}`),
        'Substitute for': safe(r.covering?.name ?? ''),
        [label('column.joined')]: clockTime(r.joinedAt, r.timezone),
        [label('column.left')]: clockTime(r.leftAt, r.timezone),
        'Minutes late': r.lateMinutes ?? '',
        'Minutes left early': r.earlyMinutes ?? '',
        'Minutes over': r.overMinutes ?? '',
        'Minutes scheduled': r.scheduledMinutes,
        'Minutes taught': r.taughtMinutes ?? '',
        [label('column.basis')]: r.basis ? label(`basis.${r.basis}`) : '',
        [label('column.reason')]: safe(r.correctionReason ?? ''),
    }));
