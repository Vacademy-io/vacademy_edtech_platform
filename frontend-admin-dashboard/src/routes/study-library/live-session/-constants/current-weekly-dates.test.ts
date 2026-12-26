import { describe, expect, it } from 'vitest';
import { currentWeeklyDates } from './helper';

const WEEKDAYS = ['sunday', 'monday', 'tuesday', 'wednesday', 'thursday', 'friday', 'saturday'];
const on = (meetingDate: string, startTime = '12:00', rescheduled = false) => ({
    meetingDate,
    startTime,
    rescheduled,
    day: WEEKDAYS[new Date(`${meetingDate}T00:00:00Z`).getUTCDay()] as string,
});
const slots = (dates: ReturnType<typeof on>[], today: string) =>
    [...new Set(currentWeeklyDates(dates, today).map((d) => `${d.day} ${d.startTime}`))].sort();

describe('weekly days pre-ticked when editing a class', () => {
    it('leaves out days the class only met on in the past', () => {
        const dates = [
            on('2026-10-27'), // Tue, one extra class
            on('2026-10-30'), // Fri, one extra class
            on('2026-11-15'), // Sun, since moved to another class
            on('2026-11-21'),
            on('2026-12-26'),
            on('2027-06-05'),
        ];
        expect(slots(dates, '2026-12-19')).toEqual(['saturday 12:00']);
    });

    it('leaves out an old time on a day that still runs', () => {
        const dates = [on('2026-11-21', '09:00'), on('2026-12-26'), on('2027-01-30')];
        expect(slots(dates, '2026-12-19')).toEqual(['saturday 12:00']);
    });

    it('keeps the past dates of a day that still runs', () => {
        const dates = [on('2026-11-21'), on('2026-12-26'), on('2027-01-30')];
        expect(currentWeeklyDates(dates, '2026-12-19')).toHaveLength(3);
    });

    it('keeps every day when the class is in its last week, so it can be extended', () => {
        const dates = [on('2026-10-27'), on('2026-12-12'), on('2026-12-19'), on('2026-12-20')];
        expect(slots(dates, '2026-12-20')).toEqual(['saturday 12:00', 'sunday 12:00']);
    });

    it('keeps the last pattern of a class that has finished', () => {
        const dates = [on('2026-10-27'), on('2026-11-14'), on('2026-11-15')];
        expect(slots(dates, '2026-12-19')).toEqual(['saturday 12:00', 'sunday 12:00']);
    });

    it('never drops a day that still has an upcoming date', () => {
        const dates = [on('2026-12-22'), on('2027-06-05')];
        expect(slots(dates, '2026-12-19')).toEqual(['saturday 12:00', 'tuesday 12:00']);
    });

    it('ignores single dates that were moved, and keeps all when dates are missing', () => {
        expect(slots([on('2026-12-22', '12:00', true), on('2026-12-26')], '2026-12-19')).toEqual([
            'saturday 12:00',
        ]);
        const undated = [{ day: 'monday', startTime: '12:00' }];
        expect(currentWeeklyDates(undated, '2026-12-19')).toEqual(undated);
    });
});
