import { describe, expect, it } from 'vitest';
import type { Placement, PlanInput } from '@/services/class-planner';
import { movePlacement } from './move';
import { emptyInput } from './plan-utils';

const input: PlanInput = {
    ...emptyInput(),
    teachers: [
        {
            userId: 'kul',
            name: 'Kuldeep',
            subjects: ['Physics'],
            unavailable: [{ day: 2, period: 0 }],
        },
        { userId: 'kam', name: 'Kamal', subjects: ['Physics'], maxPerDay: 2, unavailable: [] },
        { userId: 'anil', name: 'Anil', subjects: ['Chemistry'], unavailable: [] },
    ],
};
const at = (
    batchId: string,
    subject: string,
    teacherId: string,
    day: number,
    period: number,
    roomId = ''
): Placement => ({
    batchId,
    subject,
    teacherId,
    roomId: roomId || null,
    day,
    period,
    locked: false,
});
const week: Placement[] = [
    at('xi', 'Physics', 'kul', 0, 0, 'r1'), // 0
    at('xi', 'Chemistry', 'anil', 0, 1, 'r1'), // 1
    at('xii', 'Physics', 'kam', 0, 1, 'r2'), // 2
    at('xii', 'Physics', 'kul', 1, 0, 'r2'), // 3
    at('xii', 'Physics', 'kam', 1, 1, 'r2'), // 4
    at('xii', 'Physics', 'kam', 1, 2, 'r2'), // 5
];

describe('moving a period by hand', () => {
    it('moves to a free period and locks it', () => {
        const r = movePlacement(input, week, 0, { day: 0, period: 3 }, 'BATCH');
        expect(r.ok).toBe(true);
        if (!r.ok) return;
        expect(r.placements[0]).toMatchObject({ day: 0, period: 3, locked: true });
        expect(r.moved).toEqual([0]);
    });

    it('swaps with the period already there in the same grid', () => {
        const r = movePlacement(input, week, 0, { day: 0, period: 1 }, 'BATCH');
        expect(r.ok).toBe(true);
        if (!r.ok) return;
        expect(r.placements[0]).toMatchObject({
            subject: 'Physics',
            day: 0,
            period: 1,
            locked: true,
        });
        expect(r.placements[1]).toMatchObject({
            subject: 'Chemistry',
            day: 0,
            period: 0,
            locked: true,
        });
    });

    it('refuses a teacher in two places', () => {
        // Kuldeep teaches XII on Tuesday period 1; moving his XI period there clashes.
        const r = movePlacement(input, week, 0, { day: 1, period: 0 }, 'BATCH');
        expect(r.ok).toBe(false);
        if (r.ok) return;
        expect(r.problems).toContainEqual(
            expect.objectContaining({ kind: 'TEACHER_BUSY', id: 'kul' })
        );
    });

    it('refuses a room used twice', () => {
        // Room r2 is taken on Thursday period 1 by another batch and teacher.
        const extra = [...week, at('xiii', 'Chemistry', 'anil', 3, 0, 'r2')];
        const r = movePlacement(input, extra, 2, { day: 3, period: 0 }, 'TEACHER');
        expect(r.ok).toBe(false);
        if (r.ok) return;
        expect(r.problems).toContainEqual(expect.objectContaining({ kind: 'ROOM_BUSY', id: 'r2' }));
    });

    it('refuses a period when the teacher is not free', () => {
        const r = movePlacement(input, week, 0, { day: 2, period: 0 }, 'BATCH');
        expect(r.ok).toBe(false);
        if (r.ok) return;
        expect(r.problems).toEqual([{ kind: 'TEACHER_NOT_FREE', id: 'kul' }]);
    });

    it('refuses going over a teacher’s daily limit', () => {
        // Kamal already has 2 on Tuesday; a third is over his limit of 2.
        const r = movePlacement(input, week, 2, { day: 1, period: 3 }, 'TEACHER');
        expect(r.ok).toBe(false);
        if (r.ok) return;
        expect(r.problems).toContainEqual({ kind: 'TEACHER_DAY_LIMIT', id: 'kam', limit: 2 });
    });

    it('checks the period that swaps back too', () => {
        // Swapping Kuldeep's XII Tuesday period with Kamal's XII Wednesday... Kamal's goes to Tue p0 fine,
        // but moving Kuldeep onto Wed p0 is not allowed: he is not free.
        const extra = [...week, at('xii', 'Physics', 'kam', 2, 0, 'r2')];
        const r = movePlacement(input, extra, 3, { day: 2, period: 0 }, 'BATCH');
        expect(r.ok).toBe(false);
        if (r.ok) return;
        expect(r.problems.map((p) => p.kind)).toContain('TEACHER_NOT_FREE');
    });
});
