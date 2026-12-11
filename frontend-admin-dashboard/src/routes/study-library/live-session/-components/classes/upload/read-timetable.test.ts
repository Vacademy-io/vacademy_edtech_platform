import { describe, expect, it } from 'vitest';
import { clashesInPlan, datesOf, guess, planClasses, toRequest } from './plan-classes';
import { readGrid, readTimes } from './read-timetable';

/** The shape of a real coaching timetable: one table per teacher, title above, merged title row. */
const SHEET = [
    ['Kuldeep Sir', 'Kuldeep Sir', 'Kuldeep Sir', 'Kuldeep Sir'],
    ['Time', 'Monday', 'Tuesday', 'Wednesday'],
    ['09:00 - 10:00 am', '', 'XI JEE (Techno Mix)', 'XI JEE (Techno Mix)'],
    ['11:30 - 12:30 pm', 'XII JEE (Techno Mix)', '', 'Lunch'],
    ['12:40 - 01:40 pm', 'XII NEET (Techno Mix)', '', ''],
    ['', '', '', ''],
    ['Kamal Sir', 'Kamal Sir', 'Kamal Sir', 'Kamal Sir'],
    ['Time', 'Monday', 'Tuesday', 'Wednesday'],
    ['09:00 - 10:00 am', 'XI JEE (Techno Mix)', '', ''],
];

describe('reading a timetable sheet', () => {
    it('reads twelve-hour ranges the way people write them', () => {
        expect(readTimes('09:00 - 10:00 am')).toEqual({ start: '09:00', end: '10:00' });
        expect(readTimes('11:30 - 12:30 pm')).toEqual({ start: '11:30', end: '12:30' });
        expect(readTimes('12:40 - 01:40 pm')).toEqual({ start: '12:40', end: '13:40' });
        expect(readTimes('2 - 3:30')).toEqual({ start: '14:00', end: '15:30' });
        expect(readTimes('Period 1')).toBeUndefined();
    });

    it('finds one table per teacher with its periods', () => {
        const sheet = readGrid('Sheet1', SHEET);
        expect(sheet.tables.map((x) => x.title)).toEqual(['Kuldeep Sir', 'Kamal Sir']);
        expect(sheet.tables[0]?.cells).toHaveLength(5);
        expect(sheet.periods.map((p) => p.start)).toEqual(['09:00', '11:30', '12:40']);
    });

    it('reads days down the side too', () => {
        const sheet = readGrid('Batch A', [
            ['XI JEE'],
            ['Day', '9:00 - 10:00', '10:10 - 11:10'],
            ['Mon', 'Physics - Kuldeep', 'Maths'],
            ['Tue', '', 'Physics - Kuldeep'],
        ]);
        expect(sheet.tables).toHaveLength(1);
        expect(sheet.tables[0]?.title).toBe('XI JEE');
        expect(sheet.tables[0]?.cells.map((c) => `${c.day} ${c.period}`)).toEqual([
            'MONDAY 9:00 - 10:00',
            'MONDAY 10:10 - 11:10',
            'TUESDAY 10:10 - 11:10',
        ]);
    });
});

describe('turning it into classes', () => {
    const teachers = [
        { value: 't1', label: 'Kuldeep Sharma' },
        { value: 't2', label: 'Kamal Jain' },
    ];
    const batches = [
        { value: 'b1', label: 'XI JEE · 2026-27' },
        { value: 'b2', label: 'XII JEE · 2026-27' },
        { value: 'b3', label: 'XII NEET · 2026-27' },
    ];

    it('matches names that point at one person or batch only', () => {
        expect(guess('Kuldeep Sir', teachers)).toBe('t1');
        expect(guess('XI JEE (Techno Mix)', batches)).toBe('b1');
        expect(guess('JEE', batches)).toBeUndefined();
    });

    it('makes one weekly class per teacher and batch, and finds clashes inside the sheet', () => {
        const sheet = readGrid('Sheet1', SHEET);
        const tables = {
            'Kuldeep Sir': { teacherId: 't1', subject: 'Physics' },
            'Kamal Sir': { teacherId: 't2' },
        };
        const cells = {
            'XI JEE (Techno Mix)': { batchIds: ['b1'] },
            'XII JEE (Techno Mix)': { batchIds: ['b2'] },
            'XII NEET (Techno Mix)': { batchIds: ['b3'] },
            Lunch: { skip: true },
        };
        const classes = planClasses(sheet, 'TEACHER', tables, cells);
        expect(classes.map((c) => `${c.title}: ${c.slots.length}`)).toEqual([
            'Physics: XI JEE (Techno Mix): 2',
            'Physics: XII JEE (Techno Mix): 1',
            'Physics: XII NEET (Techno Mix): 1',
            'XI JEE (Techno Mix): 1',
        ]);
        expect(clashesInPlan(classes, {})).toEqual([]);
        // Two classes of one batch at the same time.
        expect(
            clashesInPlan(
                [
                    { ...classes[0]!, slots: [{ day: 'MONDAY', start: '09:00', end: '10:00' }] },
                    classes[3]!,
                ],
                {}
            ).map((x) => x.kind)
        ).toEqual(['BATCH']);
    });

    it('lists the dates and builds the same request as a class made by hand', () => {
        const slots = [{ day: 'MONDAY' as const, start: '09:00', end: '10:00' }];
        expect(datesOf(slots, '2027-01-01', '2027-01-15').map((d) => d.date)).toEqual([
            '2027-01-04',
            '2027-01-11',
        ]);
        const r = toRequest(
            {
                key: 'k',
                title: 'Physics',
                subject: 'Physics',
                teacherId: 't1',
                batchIds: ['b1'],
                slots,
            },
            {
                instituteId: 'i',
                from: '2027-01-01',
                to: '2027-01-15',
                timeZone: 'Asia/Kolkata',
                joinLink: 'x',
                skipHolidays: true,
            }
        );
        expect(r?.step1.start_time).toBe('2027-01-04T09:00:00.000Z');
        expect(r?.step1.added_schedules).toEqual([
            { day: 'MONDAY', start_time: '09:00:00', duration: '60', link: '' },
        ]);
        expect(r?.step1.delivery_mode).toBe('IN_PERSON');
        expect(r?.step1.skip_holidays).toBe(true);
        expect(r?.step2.instructor_user_ids).toEqual(['t1']);
    });
});
