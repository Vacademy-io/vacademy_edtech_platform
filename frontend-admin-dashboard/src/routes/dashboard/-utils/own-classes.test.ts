import { describe, expect, it } from 'vitest';
import { keepOwnClasses, localDayKey, ownClassesToday } from './own-classes';

const days = [
    { date: '2026-12-31', sessions: [{ schedule_id: 'a' }, { schedule_id: 'b' }] },
    { date: '2027-01-01', sessions: [{ schedule_id: 'c' }] },
];

describe('keepOwnClasses', () => {
    it('keeps only the classes the teacher takes and drops empty days', () => {
        expect(keepOwnClasses(days, [{ scheduleId: 'b', date: '2026-12-31' }])).toEqual([
            { date: '2026-12-31', sessions: [{ schedule_id: 'b' }] },
        ]);
    });
    it('keeps the institute list when the timetable names no class', () => {
        expect(keepOwnClasses(days, [])).toBe(days);
        expect(keepOwnClasses(days, undefined)).toBe(days);
    });
    it('passes a list that has not loaded straight through', () => {
        expect(keepOwnClasses(undefined, [{ scheduleId: 'a', date: '2026-12-31' }])).toBeUndefined();
    });
});

describe('ownClassesToday', () => {
    it('counts the classes dated today, finished ones included', () => {
        const own = [
            { scheduleId: 'a', date: '2026-12-31' },
            { scheduleId: 'b', date: '2026-12-31' },
            { scheduleId: 'c', date: '2027-01-01' },
        ];
        expect(ownClassesToday(own, '2026-12-31')).toBe(2);
        expect(ownClassesToday(own, '2027-01-02')).toBe(0);
    });
    it('is undefined when the timetable names no class', () => {
        expect(ownClassesToday([], '2026-12-31')).toBeUndefined();
        expect(ownClassesToday(undefined, '2026-12-31')).toBeUndefined();
    });
});

describe('localDayKey', () => {
    it('formats a local date as yyyy-MM-dd', () => {
        expect(localDayKey(new Date(2027, 0, 4))).toBe('2027-01-04');
    });
});
