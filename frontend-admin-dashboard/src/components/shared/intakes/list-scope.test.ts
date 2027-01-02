import { describe, expect, it } from 'vitest';
import type { Department } from '@/components/shared/departments/departments';
import type { Intake } from './intakes';
import { buildListScopes, matchesScope, scopeOptions, type LeadListOverview } from './list-scope';

const programme = (id: string, pkg: string, name: string) => ({
    id,
    package_id: pkg,
    package_name: name,
    level_id: 'L',
    level_name: 'DEFAULT',
    seats: null,
    people: null,
});
const intake = (id: string, session: string | null, programmes: ReturnType<typeof programme>[]): Intake => ({
    id,
    name: `Intake ${id}`,
    session_id: session,
    session_name: session ? `Session ${session}` : null,
    sub_org_id: null,
    opens_on: null,
    closes_on: null,
    status: 'ACTIVE',
    people: null,
    undecided: null,
    programmes,
    lead_lists: [],
    applications: null,
});
const INTAKES = [
    intake('i27', '2027', [programme('p6', 'c6', 'Class 6'), programme('p9', 'c9', 'Class 9')]),
    intake('i28', '2028', [programme('q6', 'c6', 'Class 6')]),
    intake('loose', null, []),
];
const row = (over: Partial<LeadListOverview>): LeadListOverview => ({
    audience_id: 'a',
    intake_id: null,
    ask_visitor: false,
    programme_ids: [],
    asked: [],
    ...over,
});
const dept = (id: string, parent: string | null, courses: string[]): Department => ({
    id,
    name: id,
    code: null,
    parent_id: parent,
    course_ids: courses,
    centre_id: null,
    centre_name: null,
});
const NONE = { sessions: [], courses: [], departments: [] };

describe('buildListScopes', () => {
    it('leaves out a list with no intake and no leads who asked', () => {
        expect(buildListScopes([row({})], INTAKES).size).toBe(0);
    });

    it('takes the session from the intake and the fixed courses without a count', () => {
        const scope = buildListScopes([row({ intake_id: 'i27', programme_ids: ['p9'] })], INTAKES).get('a');
        expect(scope?.sessions).toEqual([{ key: '2027', name: 'Session 2027' }]);
        expect(scope?.courses).toEqual([{ key: 'c9/L', package_id: 'c9', name: 'Class 9', people: null }]);
        expect(scope?.asks).toBe(false);
    });

    it('counts what leads asked, adds the same course across sessions, biggest first', () => {
        const scope = buildListScopes(
            [
                row({
                    intake_id: 'i27',
                    ask_visitor: true,
                    programme_ids: ['p6', 'p9'],
                    asked: [
                        { intake_id: 'i27', programme_id: 'p9', people: 2 },
                        { intake_id: 'i27', programme_id: 'p6', people: 3 },
                        { intake_id: 'i28', programme_id: 'q6', people: 4 },
                        { intake_id: 'i27', programme_id: null, people: 5 },
                    ],
                }),
            ],
            INTAKES
        ).get('a');
        expect(scope?.asks).toBe(true);
        expect(scope?.sessions.map((s) => s.key)).toEqual(['2027', '2028']);
        expect(scope?.courses.map((c) => [c.name, c.people])).toEqual([
            ['Class 6', 7],
            ['Class 9', 2],
        ]);
    });

    it('names an intake with no session by the intake', () => {
        const scope = buildListScopes([row({ intake_id: 'loose' })], INTAKES).get('a');
        expect(scope?.sessions).toEqual([{ key: 'intake:loose', name: 'Intake loose' }]);
    });

    it('ignores an intake or course that is no longer there', () => {
        const scopes = buildListScopes(
            [row({ intake_id: 'gone', asked: [{ intake_id: 'gone', programme_id: 'x', people: 1 }] })],
            INTAKES
        );
        expect(scopes.size).toBe(0);
    });
});

describe('matchesScope', () => {
    const scope = buildListScopes(
        [row({ intake_id: 'i27', asked: [{ intake_id: 'i27', programme_id: 'p6', people: 1 }] })],
        INTAKES
    ).get('a');
    const departments = [dept('school', null, []), dept('middle', 'school', ['c6']), dept('senior', null, ['c9'])];

    it('lets every list through when nothing is picked, even one with no scope', () => {
        expect(matchesScope(undefined, NONE, [])).toBe(true);
    });

    it('drops a list with no scope once anything is picked', () => {
        expect(matchesScope(undefined, { ...NONE, sessions: ['2027'] }, [])).toBe(false);
    });

    it('matches on session and on course', () => {
        expect(matchesScope(scope, { ...NONE, sessions: ['2027'] }, [])).toBe(true);
        expect(matchesScope(scope, { ...NONE, sessions: ['2028'] }, [])).toBe(false);
        expect(matchesScope(scope, { ...NONE, courses: ['c6/L'] }, [])).toBe(true);
        expect(matchesScope(scope, { ...NONE, courses: ['c9/L'] }, [])).toBe(false);
    });

    it('matches a department through the departments under it', () => {
        expect(matchesScope(scope, { ...NONE, departments: ['school'] }, departments)).toBe(true);
        expect(matchesScope(scope, { ...NONE, departments: ['senior'] }, departments)).toBe(false);
    });
});

describe('scopeOptions', () => {
    it('lists each session and course once, by name', () => {
        const scopes = buildListScopes(
            [
                row({ audience_id: 'a', intake_id: 'i27', programme_ids: ['p9'] }),
                row({ audience_id: 'b', intake_id: 'i28', programme_ids: ['q6'] }),
                row({ audience_id: 'c', intake_id: 'i27', programme_ids: ['p6'] }),
            ],
            INTAKES
        );
        const options = scopeOptions(scopes);
        expect(options.sessions.map((s) => s.name)).toEqual(['Session 2027', 'Session 2028']);
        expect(options.courses.map((c) => c.name)).toEqual(['Class 6', 'Class 9']);
    });
});
