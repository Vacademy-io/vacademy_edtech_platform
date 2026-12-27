import { describe, expect, it } from 'vitest';
import { collectSessionTeachers } from '../session-teacher-filter';

const teacher = (id: string, name: string) => ({ id, name, email: `${id}@example.com` });
const session = (id: string, levels: ReturnType<typeof teacher>[][]) => ({
    sessionDetails: { id },
    levelDetails: levels.map((instructors) => ({ instructors })),
});

describe('collectSessionTeachers', () => {
    it('lists each teacher once, sorted by name, with the sessions they hold', () => {
        const a = teacher('t-a', 'Asha');
        const b = teacher('t-b', 'Bina');
        const { teachers, sessionIdsByTeacher } = collectSessionTeachers([
            session('s1', [[b], [a]]),
            session('s2', [[b]]),
            session('s3', [[b, a], [b]]),
        ]);

        expect(teachers.map((t) => [t.name, t.sessionCount])).toEqual([
            ['Asha', 2],
            ['Bina', 3],
        ]);
        expect([...(sessionIdsByTeacher.get('t-a') ?? [])]).toEqual(['s1', 's3']);
    });

    it('skips empty instructor entries and falls back to the email for a blank name', () => {
        const { teachers } = collectSessionTeachers([
            {
                sessionDetails: { id: 's1' },
                levelDetails: [
                    // eslint-disable-next-line @typescript-eslint/no-explicit-any
                    { instructors: [null as any, { id: 't-c', name: '', email: 'c@example.com' }] },
                    {},
                ],
            },
        ]);

        expect(teachers).toEqual([
            { id: 't-c', name: 'c@example.com', email: 'c@example.com', sessionCount: 1 },
        ]);
    });

    it('returns nothing for a course with no assigned teachers', () => {
        expect(collectSessionTeachers([session('s1', [[]])]).teachers).toEqual([]);
    });
});
