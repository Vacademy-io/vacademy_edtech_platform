import { describe, expect, it } from 'vitest';
import type { SessionSearchResponseItem } from '../../-services/utils';
import {
    batchIdsFor,
    batchLabel,
    classStatus,
    isAssignedTo,
    isTaughtBy,
    monthRange,
    teacherOptions,
    toCalendarClass,
} from './calendar-utils';

const item = (over: Partial<SessionSearchResponseItem>) =>
    ({
        schedule_id: 's1',
        meeting_date: '2026-12-10',
        start_time: '18:00:00',
        last_entry_time: '19:00:00',
        timezone: 'Asia/Kolkata',
        ...over,
    }) as SessionSearchResponseItem;

const batch = (id: string, course: string) => ({
    id,
    level: { level_name: 'default' },
    session: { session_name: '2026' },
    package_dto: { id: course, package_name: course },
});

describe('live class calendar helpers', () => {
    it('reads class times in the class timezone', () => {
        const c = toCalendarClass(item({}));
        expect(c.start.toISOString()).toBe('2026-12-10T12:30:00.000Z');
        expect(c.end.toISOString()).toBe('2026-12-10T13:30:00.000Z');
    });

    it('ends a class that runs past midnight on the next day', () => {
        const c = toCalendarClass(item({ start_time: '23:00:00', last_entry_time: '00:30:00' }));
        expect(c.end.getTime() - c.start.getTime()).toBe(90 * 60 * 1000);
        expect(classStatus(c, new Date(c.start.getTime() + 60_000))).toBe('live');
        expect(classStatus(c, new Date(c.end.getTime() + 60_000))).toBe('past');
    });

    it('drops the default placeholders from batch names', () => {
        expect(batchLabel('DEFAULT', 'Default Physics', 'default')).toBe('Physics');
        expect(batchLabel('Class 10', 'Maths', '2026')).toBe('Class 10 Maths, 2026');
    });

    it('turns a course or batch choice into batch ids', () => {
        const batches = [batch('b1', 'c1'), batch('b2', 'c1'), batch('b3', 'c2')];
        expect(batchIdsFor(batches, '', '')).toBeUndefined();
        expect(batchIdsFor(batches, 'c1', '')).toEqual(['b1', 'b2']);
        expect(batchIdsFor(batches, 'c1', 'b2')).toEqual(['b2']);
    });

    it('keeps only the classes a teacher takes', () => {
        expect(isTaughtBy(item({ instructors: [{ user_id: 'me' }] }), 'me')).toBe(true);
        expect(isTaughtBy(item({ instructors: [{ user_id: 'other' }] }), 'me')).toBe(false);
    });

    it('lists each assigned person once and filters strictly by them', () => {
        const a = item({ instructors: [{ user_id: 'u2', full_name: 'Rahul' }] });
        const b = item({
            instructors: [
                { user_id: 'u1', full_name: null, email: 'anita@example.com' },
                { user_id: 'u2', full_name: 'Rahul' },
            ],
        });
        expect(teacherOptions([a, b])).toEqual([
            { value: 'u1', label: 'anita@example.com' },
            { value: 'u2', label: 'Rahul' },
        ]);
        expect(isAssignedTo(b, 'u1')).toBe(true);
        expect(isAssignedTo(a, 'u1')).toBe(false);
        expect(isAssignedTo(item({ instructors: null }), 'u1')).toBe(false);
    });

    it('asks for one day either side of the drawn month', () => {
        const range = monthRange(new Date(2026, 11, 8));
        expect(range.from).toBe('2026-11-28');
        expect(range.to).toBe('2027-01-03');
    });
});
