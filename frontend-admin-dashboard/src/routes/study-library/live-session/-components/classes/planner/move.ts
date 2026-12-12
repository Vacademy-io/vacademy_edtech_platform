import type { Placement, PlanInput } from '@/services/class-planner';

export type GridBy = 'BATCH' | 'TEACHER' | 'ROOM';

export const ownerOf = (p: Placement, by: GridBy): string =>
    by === 'BATCH' ? p.batchId : by === 'TEACHER' ? p.teacherId : p.roomId ?? '';

/** Why a move is refused. `id` names the teacher, batch or room; `other` the placement it collides with. */
export type MoveProblem =
    | { kind: 'TEACHER_BUSY' | 'BATCH_BUSY' | 'ROOM_BUSY'; id: string; other: Placement }
    | { kind: 'TEACHER_NOT_FREE'; id: string }
    | { kind: 'TEACHER_DAY_LIMIT'; id: string; limit: number };

export type MoveResult =
    | { ok: true; placements: Placement[]; moved: number[] }
    | { ok: false; problems: MoveProblem[] };

const sameSlot = (a: Placement, b: Placement) => a.day === b.day && a.period === b.period;

/**
 * Moves the placement at `from` to `to` in the grid of `by` / `owner`. A period already there in the same grid
 * swaps into the place left free. Both moved periods come back locked: staff put them there. Refused when the
 * result would put a teacher, batch or room in two places, or a teacher outside their free periods or daily
 * limit. Weekly limits and room sizes cannot change by moving.
 */
export const movePlacement = (
    input: PlanInput,
    placements: Placement[],
    from: number,
    to: { day: number; period: number },
    by: GridBy
): MoveResult => {
    const source = placements[from];
    if (!source) return { ok: false, problems: [] };
    if (source.day === to.day && source.period === to.period)
        return { ok: true, placements, moved: [] };
    const owner = ownerOf(source, by);
    const swapWith = placements.findIndex(
        (p, i) =>
            i !== from && ownerOf(p, by) === owner && p.day === to.day && p.period === to.period
    );
    const next = placements.map((p, i) => {
        if (i === from) return { ...p, day: to.day, period: to.period, locked: true };
        if (i === swapWith) return { ...p, day: source.day, period: source.period, locked: true };
        return p;
    });
    const moved = swapWith >= 0 ? [from, swapWith] : [from];

    const problems: MoveProblem[] = [];
    const teachers = new Map(input.teachers.map((t) => [t.userId, t]));
    moved.forEach((i) => {
        const p = next[i]!;
        next.forEach((o, j) => {
            if (j === i || !sameSlot(p, o)) return;
            // A pair of moved periods is reported once.
            if (moved.includes(j) && j < i) return;
            if (o.teacherId === p.teacherId)
                problems.push({ kind: 'TEACHER_BUSY', id: p.teacherId, other: o });
            if (o.batchId === p.batchId)
                problems.push({ kind: 'BATCH_BUSY', id: p.batchId, other: o });
            if (p.roomId && o.roomId === p.roomId)
                problems.push({ kind: 'ROOM_BUSY', id: p.roomId, other: o });
        });
        const teacher = teachers.get(p.teacherId);
        if (!teacher) return;
        if (teacher.unavailable.some((s) => s.day === p.day && s.period === p.period))
            problems.push({ kind: 'TEACHER_NOT_FREE', id: p.teacherId });
        const limit = teacher.maxPerDay ?? 0;
        if (
            limit > 0 &&
            next.filter((o) => o.teacherId === p.teacherId && o.day === p.day).length > limit
        )
            problems.push({ kind: 'TEACHER_DAY_LIMIT', id: p.teacherId, limit });
    });
    const unique = problems.filter(
        (x, i) => problems.findIndex((y) => y.kind === x.kind && y.id === x.id) === i
    );
    return unique.length ? { ok: false, problems: unique } : { ok: true, placements: next, moved };
};
