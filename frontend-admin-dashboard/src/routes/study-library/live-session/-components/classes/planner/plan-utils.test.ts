import { describe, expect, it } from 'vitest';
import type { PlanInput, PlanResult } from '@/services/class-planner';
import {
    classesOf,
    cleanInput,
    knownSubjects,
    copyNeeds,
    emptyInput,
    inputGaps,
    nextPeriod,
    periodsOverlap,
} from './plan-utils';

const input = (): PlanInput => ({
    ...emptyInput(),
    batches: [
        {
            batchId: 'b1',
            name: 'XI JEE',
            needs: [{ subject: ' Physics ', perWeek: 2, teacherIds: [] }],
        },
        { batchId: 'b2', name: 'XI NEET', needs: [{ subject: '', perWeek: 0, teacherIds: [] }] },
    ],
    teachers: [{ userId: 't1', name: 'Kuldeep', subjects: ['Physics'], unavailable: [] }],
});

describe('planner input', () => {
    it('starts with Monday to Saturday and six hour-long periods from 9', () => {
        const e = emptyInput();
        expect(e.days).toEqual([
            'MONDAY',
            'TUESDAY',
            'WEDNESDAY',
            'THURSDAY',
            'FRIDAY',
            'SATURDAY',
        ]);
        expect(e.periods[0]).toEqual({ start: '09:00', end: '10:00' });
        expect(e.periods[5]).toEqual({ start: '14:00', end: '15:00' });
    });

    it('adds a period of the same length after the last', () => {
        expect(nextPeriod([{ start: '09:00', end: '09:40' }])).toEqual({
            start: '09:40',
            end: '10:20',
        });
    });

    it('says what is missing, and catches overlapping periods', () => {
        expect(inputGaps(input())).toEqual(['batchWithoutSubjects']);
        expect(
            periodsOverlap([
                { start: '09:00', end: '10:00' },
                { start: '09:30', end: '10:30' },
            ])
        ).toBe(true);
    });

    it('drops blank subject rows and trims names before sending', () => {
        const clean = cleanInput(input(), []);
        expect(clean.batches[0]?.needs).toEqual([
            { subject: 'Physics', perWeek: 2, teacherIds: [] },
        ]);
        expect(clean.batches[1]?.needs).toEqual([]);
    });

    it('copies one batch’s subjects to the others', () => {
        const copied = copyNeeds(input(), 'b1');
        expect(copied.batches[1]?.needs[0]?.subject).toBe(' Physics ');
        expect(copied.batches[1]?.name).toBe('XI NEET');
    });
});

describe('publishing a plan', () => {
    it('makes one weekly class per batch, subject, teacher and room', () => {
        const base = input();
        const result: PlanResult = {
            complete: true,
            placements: [
                {
                    batchId: 'b1',
                    subject: 'Physics',
                    teacherId: 't1',
                    roomId: 'r1',
                    day: 2,
                    period: 1,
                    locked: false,
                },
                {
                    batchId: 'b1',
                    subject: 'Physics',
                    teacherId: 't1',
                    roomId: 'r1',
                    day: 0,
                    period: 0,
                    locked: true,
                },
                {
                    batchId: 'b1',
                    subject: 'Physics',
                    teacherId: 't1',
                    roomId: 'r2',
                    day: 1,
                    period: 0,
                    locked: false,
                },
            ],
            leftOut: [],
            broken: {},
            quality: {},
            check: { fits: true, problems: [], subjects: [], batches: [] },
            millis: 1,
        };
        const { classes, rooms } = classesOf(base, result, () => 'XI JEE');
        expect(classes).toHaveLength(2);
        const first = classes.find((c) => rooms[c.key] === 'r1');
        expect(first?.title).toBe('Physics: XI JEE');
        expect(first?.slots).toEqual([
            { day: 'MONDAY', start: '09:00', end: '10:00' },
            { day: 'WEDNESDAY', start: '10:00', end: '11:00' },
        ]);
    });
});

describe('subjects a teacher is known to teach', () => {
    it('keeps only the batches’ subjects, spelt as the batches spell them', () => {
        const input = {
            ...emptyInput(),
            batches: [
                {
                    batchId: 'b',
                    name: 'B',
                    needs: [
                        { subject: 'Physics', perWeek: 4, teacherIds: [] },
                        { subject: 'Maths', perWeek: 4, teacherIds: [] },
                    ],
                },
            ],
        };
        expect(knownSubjects(input, ['physics ', 'TEST - admission interview'])).toEqual([
            'Physics',
        ]);
        expect(knownSubjects(input, undefined)).toEqual([]);
    });
});
