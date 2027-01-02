import type { Placement, PlanInput, PlanPeriod, PlanResult } from '@/services/class-planner';
import type { Day } from '../upload/read-timetable';
import type { PlannedClass } from '../upload/plan-classes';

export const ALL_DAYS: Day[] = [
    'MONDAY',
    'TUESDAY',
    'WEDNESDAY',
    'THURSDAY',
    'FRIDAY',
    'SATURDAY',
    'SUNDAY',
];

const pad = (n: number) => String(n).padStart(2, '0');
const minutes = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
const clock = (m: number) => `${pad(Math.floor(m / 60) % 24)}:${pad(m % 60)}`;

/** The period after the last one: same length, starting when the last ends. */
export const nextPeriod = (periods: PlanPeriod[]): PlanPeriod => {
    const last = periods[periods.length - 1];
    if (!last) return { start: '09:00', end: '10:00' };
    const length = Math.max(15, minutes(last.end) - minutes(last.start));
    return { start: last.end, end: clock(Math.min(minutes(last.end) + length, 23 * 60 + 59)) };
};

export const emptyInput = (): PlanInput => {
    const periods: PlanPeriod[] = [];
    for (let i = 0; i < 6; i++) periods.push(nextPeriod(periods));
    return { days: ALL_DAYS.slice(0, 6), periods, batches: [], teachers: [], rooms: [], locks: [] };
};

export const isPeriodOk = (p: PlanPeriod) => !!p.start && !!p.end && p.start < p.end;

/** Periods overlapping each other would put one batch in two places. */
export const periodsOverlap = (periods: PlanPeriod[]) =>
    periods.some((a, i) => periods.some((b, j) => i < j && a.start < b.end && b.start < a.end));

/** Every subject named in the batches, as typed first, in the order first seen. */
export const subjectsOf = (input: PlanInput): string[] => {
    const seen = new Map<string, string>();
    input.batches.forEach((b) =>
        b.needs.forEach((n) => {
            const name = n.subject.trim();
            if (name && !seen.has(name.toLowerCase())) seen.set(name.toLowerCase(), name);
        })
    );
    return [...seen.values()];
};

export const sameSubject = (a: string, b: string) =>
    a.trim().toLowerCase() === b.trim().toLowerCase();

/**
 * The batches' subjects a teacher is known to teach, spelt as the batches spell them. Subjects the batches do not
 * need are left out, so an old "Admission interview" class does not end up in the plan.
 */
export const knownSubjects = (input: PlanInput, known: string[] | undefined): string[] =>
    subjectsOf(input).filter((s) => (known ?? []).some((k) => sameSubject(k, s)));

/** What stops the planner running, as message keys; empty when it can run. */
export const inputGaps = (input: PlanInput): string[] => {
    const gaps: string[] = [];
    if (!input.days.length) gaps.push('noDays');
    if (!input.periods.length || !input.periods.every(isPeriodOk) || periodsOverlap(input.periods))
        gaps.push('badPeriods');
    if (!input.batches.length) gaps.push('noBatches');
    if (input.batches.some((b) => !b.needs.some((n) => n.subject.trim() && n.perWeek > 0)))
        gaps.push('batchWithoutSubjects');
    if (!input.teachers.length) gaps.push('noTeachers');
    return gaps;
};

/** The input sent to the server: blank subject rows dropped, days in week order. */
export const cleanInput = (input: PlanInput, locks: Placement[]): PlanInput => ({
    ...input,
    days: ALL_DAYS.filter((d) => input.days.includes(d)),
    batches: input.batches.map((b) => ({
        ...b,
        needs: b.needs
            .filter((n) => n.subject.trim() && n.perWeek > 0)
            .map((n) => ({ ...n, subject: n.subject.trim() })),
    })),
    locks,
});

export const placementKey = (p: Pick<Placement, 'batchId' | 'day' | 'period'>) =>
    `${p.batchId}|${p.day}|${p.period}`;

/**
 * Weekly classes to publish: one per batch, subject, teacher and room, meeting at every period the plan gave it.
 * The class's key doubles as the room map key, so publishing starts with the planned room.
 */
export const classesOf = (
    input: PlanInput,
    result: PlanResult,
    batchName: (id: string) => string
): { classes: PlannedClass[]; rooms: Record<string, string> } => {
    const byKey = new Map<string, PlannedClass>();
    const rooms: Record<string, string> = {};
    result.placements.forEach((p) => {
        const day = input.days[p.day] as Day | undefined;
        const period = input.periods[p.period];
        if (!day || !period) return;
        const key = [p.batchId, p.subject.toLowerCase(), p.teacherId, p.roomId ?? ''].join('|');
        const entry = byKey.get(key) ?? {
            key,
            title: `${p.subject}: ${batchName(p.batchId)}`,
            subject: p.subject,
            teacherId: p.teacherId,
            batchIds: [p.batchId],
            slots: [],
        };
        entry.slots.push({ day, start: period.start, end: period.end });
        byKey.set(key, entry);
        if (p.roomId) rooms[key] = p.roomId;
    });
    const order = (d: Day) => ALL_DAYS.indexOf(d);
    const classes = [...byKey.values()].map((c) => ({
        ...c,
        slots: c.slots.sort(
            (a, b) => order(a.day) - order(b.day) || a.start.localeCompare(b.start)
        ),
    }));
    return { classes, rooms };
};

/** Copies of a batch's subject list for other batches, keeping each batch's own size and name. */
export const copyNeeds = (input: PlanInput, fromBatchId: string): PlanInput => {
    const source = input.batches.find((b) => b.batchId === fromBatchId);
    if (!source) return input;
    return {
        ...input,
        batches: input.batches.map((b) =>
            b.batchId === fromBatchId
                ? b
                : {
                      ...b,
                      needs: source.needs.map((n) => ({ ...n, teacherIds: [...n.teacherIds] })),
                  }
        ),
    };
};
