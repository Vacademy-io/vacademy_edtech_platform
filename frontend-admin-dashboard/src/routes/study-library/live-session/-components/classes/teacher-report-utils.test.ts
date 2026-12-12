import { describe, expect, it } from 'vitest';
import type { TeachingRecord } from '@/services/teacher-report';
import { clockTime, csvRows, moveRange, rangeOf } from './teacher-report-utils';

describe('teacher report', () => {
    it('covers whole weeks and months', () => {
        expect(rangeOf('day', new Date(2026, 11, 11))).toEqual({
            from: '2026-12-11',
            to: '2026-12-11',
        });
        expect(rangeOf('week', new Date(2026, 11, 13))).toEqual({
            from: '2026-12-07',
            to: '2026-12-13',
        });
        expect(rangeOf('month', new Date(2026, 1, 10))).toEqual({
            from: '2026-02-01',
            to: '2026-02-28',
        });
    });

    it('does not skip a short month', () => {
        expect(rangeOf('month', moveRange('month', new Date(2026, 0, 31), 1)).from).toBe(
            '2026-02-01'
        );
    });

    it('shows times on the clock of the class', () => {
        expect(clockTime('2026-12-01T04:37:00Z', 'Asia/Kolkata')).toBe('10:07');
        expect(clockTime('2026-12-01T18:30:00Z', 'Asia/Kolkata')).toBe('00:00');
        expect(clockTime(null, 'Asia/Kolkata')).toBe('');
    });

    it('leaves unmeasured cells blank and cannot start a formula', () => {
        const row = csvRows(
            [
                {
                    title: '=HYPERLINK("x")',
                    date: '2026-12-01',
                    startTime: '10:00',
                    endTime: null,
                    teacher: { id: 't', name: 'Asha' },
                    status: 'NO_RECORD',
                    lateMinutes: null,
                    taughtMinutes: null,
                    scheduledMinutes: 60,
                } as TeachingRecord,
            ],
            (key) => key
        )[0];
        expect(row?.['column.class']).toBe('\'=HYPERLINK("x")');
        expect(row?.['Minutes late']).toBe('');
        expect(row?.['Minutes taught']).toBe('');
    });
});
