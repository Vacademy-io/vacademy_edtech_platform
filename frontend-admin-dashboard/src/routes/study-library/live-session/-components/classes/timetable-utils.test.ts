import { describe, expect, it } from 'vitest';
import type { RollCallEntry, TimetableClass } from '@/services/class-timetable';
import {
    changedEntries,
    groupByDay,
    hasHappened,
    markRestPresent,
    weekDays,
    withStatus,
} from './timetable-utils';

const cls = (date: string, timezone = 'Asia/Kolkata') => ({ date, timezone }) as TimetableClass;

describe('class timetable', () => {
    it('shows Monday to Sunday, also when opened on a Sunday', () => {
        const days = weekDays(new Date(2026, 11, 13));
        expect(days[0]).toBe('2026-12-07');
        expect(days[6]).toBe('2026-12-13');
    });

    it('groups classes by day in order', () => {
        const a = cls('2026-12-07');
        const b = cls('2026-12-07');
        expect(groupByDay([a, b, cls('2026-12-08')]).get('2026-12-07')).toEqual([a, b]);
    });

    it('decides on the clock of the class, not of the browser', () => {
        const now = new Date('2026-12-11T20:00:00Z'); // already the 12th in India
        expect(hasHappened(cls('2026-12-12'), now)).toBe(true);
        expect(hasHappened(cls('2026-12-12', 'America/New_York'), now)).toBe(false);
    });
});

describe('roll call', () => {
    const entries: RollCallEntry[] = [
        { userId: 'a', status: 'ABSENT' },
        { userId: 'b', status: null },
        { userId: 'c', status: 'LATE', lateMinutes: 10 },
    ];

    it('marks the rest present without touching marks already made', () => {
        expect(markRestPresent(entries).map((e) => e.status)).toEqual(['ABSENT', 'PRESENT', 'LATE']);
    });

    it('drops the minutes when a late student is marked otherwise', () => {
        expect(withStatus(entries[2]!, 'PRESENT').lateMinutes).toBeNull();
        expect(withStatus(entries[2]!, 'LATE').lateMinutes).toBe(10);
        expect(withStatus(entries[1]!, 'LATE').lateMinutes).toBe(5);
    });

    it('sends only what changed, and never an unmarked student', () => {
        const now = [entries[0]!, entries[1]!, { ...entries[2]!, lateMinutes: 15 }];
        expect(changedEntries(entries, now).map((e) => e.userId)).toEqual(['c']);
        expect(changedEntries(entries, entries)).toEqual([]);
    });
});
