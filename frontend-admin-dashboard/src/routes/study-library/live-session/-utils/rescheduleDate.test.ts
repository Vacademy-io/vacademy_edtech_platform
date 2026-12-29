import { describe, expect, it } from 'vitest';
import {
    buildMoveBody,
    cancelledDefaultsFor,
    clashingClasses,
    checkMove,
    clockOf,
    defaultsFor,
} from './rescheduleDate';

const slot = { meeting_date: '2026-12-16', start_time: '09:00:00', last_entry_time: '09:45:00' };

describe('clockOf', () => {
    it('reads the clock out of the formats the list returns', () => {
        expect(clockOf('09:00:00')).toBe('09:00');
        expect(clockOf('09:05')).toBe('09:05');
        expect(clockOf('2026-12-16T09:30:00+05:30')).toBe('09:30');
        expect(clockOf(undefined)).toBe('');
    });
});

describe('defaultsFor', () => {
    it('starts from the class as it is now, notifying nobody', () => {
        expect(defaultsFor(slot)).toEqual({ date: '2026-12-16', time: '09:00', minutes: '45', notify: false });
    });

    it('falls back to 30 minutes when the length is unknown', () => {
        expect(defaultsFor({ ...slot, last_entry_time: '' }).minutes).toBe('30');
    });
});

describe('checkMove', () => {
    const base = defaultsFor(slot);

    it('refuses an empty form, a bad length and no change at all', () => {
        expect(checkMove({ ...base, date: '' }, slot)).toBe('missing');
        expect(checkMove({ ...base, time: '' }, slot)).toBe('missing');
        expect(checkMove({ ...base, minutes: '0' }, slot)).toBe('length');
        expect(checkMove({ ...base, minutes: 'abc' }, slot)).toBe('length');
        expect(checkMove(base, slot)).toBe('same');
    });

    it('lets a new date, a new time or a new length through', () => {
        expect(checkMove({ ...base, date: '2026-12-18' }, slot)).toBeNull();
        expect(checkMove({ ...base, time: '15:30' }, slot)).toBeNull();
        expect(checkMove({ ...base, minutes: '60' }, slot)).toBeNull();
    });
});

describe('cancelled date', () => {
    it('may come back at its own date and time', () => {
        const base = defaultsFor(slot);
        expect(checkMove(base, slot, { allowSame: true })).toBeNull();
        expect(checkMove({ ...base, minutes: '0' }, slot, { allowSame: true })).toBe('length');
    });

    it('starts empty when its date has gone by, so a new date gets picked', () => {
        expect(cancelledDefaultsFor(slot, true)).toEqual({
            date: '',
            time: '09:00',
            minutes: '45',
            notify: false,
        });
        expect(cancelledDefaultsFor(slot, false).date).toBe('2026-12-16');
        expect(checkMove(cancelledDefaultsFor(slot, true), slot, { allowSame: true })).toBe(
            'missing'
        );
    });
});

describe('buildMoveBody', () => {
    it('is the snake_case body the endpoint reads', () => {
        expect(buildMoveBody('sch-1', { date: '2026-12-18', time: '15:30', minutes: '45', notify: true })).toEqual({
            schedule_id: 'sch-1',
            meeting_date: '2026-12-18',
            start_time: '15:30',
            duration_minutes: 45,
            notify_learners: true,
        });
    });
});

describe('buildMoveBody with a clash choice', () => {
    const form = { date: '2026-12-29', time: '15:00', minutes: '60', notify: false };

    it('sends nothing extra when nothing was asked, as before', () => {
        expect(Object.keys(buildMoveBody('sch-1', form))).toEqual([
            'schedule_id',
            'meeting_date',
            'start_time',
            'duration_minutes',
            'notify_learners',
        ]);
    });

    it('names the class whose room the date uses', () => {
        expect(buildMoveBody('sch-1', form, { joinScheduleId: 'other-1' })).toMatchObject({
            join_schedule_id: 'other-1',
        });
    });

    it('sends a trimmed reason, and no reason when it is blank', () => {
        expect(buildMoveBody('sch-1', form, { clashOverrideReason: '  combined batch ' })).toMatchObject({
            clash_override_reason: 'combined batch',
        });
        expect(buildMoveBody('sch-1', form, { clashOverrideReason: '   ' })).not.toHaveProperty(
            'clash_override_reason'
        );
    });
});

describe('clashingClasses', () => {
    const clash = (otherScheduleId: string, name: string) => ({
        resource: { name },
        otherScheduleId,
        otherTitle: `Class ${otherScheduleId}`,
        otherStartTime: '15:00',
        otherEndTime: '16:00:00',
    });

    it('lists each other class once, with the teachers and batches it shares', () => {
        const list = clashingClasses(
            [clash('a', 'Prabitha'), clash('a', 'Batch X'), clash('b', 'Prabitha'), clash('a', 'Prabitha')],
            ['a']
        );
        expect(list).toEqual([
            {
                scheduleId: 'a',
                title: 'Class a',
                start: '15:00',
                end: '16:00',
                shared: ['Prabitha', 'Batch X'],
                canShareRoom: true,
            },
            {
                scheduleId: 'b',
                title: 'Class b',
                start: '15:00',
                end: '16:00',
                shared: ['Prabitha'],
                canShareRoom: false,
            },
        ]);
    });

    it('offers no room when an older server sends no shareable list', () => {
        expect(clashingClasses([clash('a', 'Prabitha')]).every((c) => !c.canShareRoom)).toBe(true);
    });
});
