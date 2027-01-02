/**
 * What each lead list is for: the session it collects for and the courses its leads asked about.
 * Read once for the whole lead lists page. An institute with no intake gets an empty map, and the
 * page then shows no session or course anywhere.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { type Department, withDescendants } from '@/components/shared/departments/departments';
import { type Intake, programmeName } from './intakes';

export interface LeadListOverview {
    audience_id: string;
    /** The intake the list collects for. Null = none chosen. */
    intake_id: string | null;
    ask_visitor: boolean;
    /** Courses every lead of the list gets, when the form does not ask. */
    programme_ids: string[];
    /** Empty when the caller may not see every lead. programme_id null = only the intake is known. */
    asked: Array<{ intake_id: string; programme_id: string | null; people: number }>;
}

export interface ScopeSession {
    /** The session id, or `intake:<id>` for an intake with no session. */
    key: string;
    name: string;
}

export interface ScopeCourse {
    /** `<package id>/<level id>`: the same course in two sessions is one filter choice. */
    key: string;
    package_id: string;
    name: string;
    /** Leads of this list who asked for it. Null = not counted (fixed by the list, or hidden from the caller). */
    people: number | null;
}

export interface ListScope {
    sessions: ScopeSession[];
    courses: ScopeCourse[];
    /** True when the list's form asks each lead which course. */
    asks: boolean;
}

export interface ScopeFilter {
    sessions: string[];
    courses: string[];
    departments: string[];
}

export const leadListOverviewKey = (instituteId: string) => ['lead-list-overview', instituteId];

const sessionOf = (intake: Intake): ScopeSession =>
    intake.session_id
        ? { key: intake.session_id, name: intake.session_name?.trim() || intake.name }
        : { key: `intake:${intake.id}`, name: intake.name };

/** One scope per lead list that has an intake or leads who asked about one. Biggest course first. */
export function buildListScopes(overview: LeadListOverview[], intakes: Intake[]): Map<string, ListScope> {
    const intakeById = new Map(intakes.map((i) => [i.id, i]));
    const programmeById = new Map(
        intakes.flatMap((i) => i.programmes.map((p) => [p.id, p] as const))
    );
    const out = new Map<string, ListScope>();
    for (const row of overview) {
        const sessions = new Map<string, ScopeSession>();
        const courses = new Map<string, ScopeCourse>();
        const addSession = (intakeId: string | null) => {
            const intake = intakeId ? intakeById.get(intakeId) : undefined;
            if (!intake) return;
            const s = sessionOf(intake);
            sessions.set(s.key, s);
        };
        const addCourse = (programmeId: string | null, people: number | null) => {
            const p = programmeId ? programmeById.get(programmeId) : undefined;
            if (!p) return;
            const key = `${p.package_id}/${p.level_id}`;
            const had = courses.get(key);
            const total = people === null ? had?.people ?? null : (had?.people ?? 0) + people;
            courses.set(key, { key, package_id: p.package_id, name: programmeName(p), people: total });
        };
        addSession(row.intake_id);
        if (!row.ask_visitor) row.programme_ids.forEach((id) => addCourse(id, null));
        for (const a of row.asked) {
            addSession(a.intake_id);
            addCourse(a.programme_id, a.people);
        }
        if (sessions.size === 0 && courses.size === 0) continue;
        out.set(row.audience_id, {
            sessions: [...sessions.values()],
            courses: [...courses.values()].sort(
                (a, b) => (b.people ?? 0) - (a.people ?? 0) || a.name.localeCompare(b.name)
            ),
            asks: !!row.intake_id && row.ask_visitor,
        });
    }
    return out;
}

/** Departments picked in the filter, each with everything under it, as the courses they hold. */
function coursesOfDepartments(picked: string[], departments: Department[]): Set<string> {
    const ids = new Set<string>();
    picked.forEach((id) => withDescendants(departments, id).forEach((d) => ids.add(d)));
    return new Set(departments.filter((d) => ids.has(d.id)).flatMap((d) => d.course_ids));
}

/** A list with no scope matches only when nothing is picked. Each filter is "any of". */
export function matchesScope(
    scope: ListScope | undefined,
    filter: ScopeFilter,
    departments: Department[]
): boolean {
    const active =
        filter.sessions.length > 0 || filter.courses.length > 0 || filter.departments.length > 0;
    if (!active) return true;
    if (!scope) return false;
    if (filter.sessions.length > 0 && !scope.sessions.some((s) => filter.sessions.includes(s.key)))
        return false;
    if (filter.courses.length > 0 && !scope.courses.some((c) => filter.courses.includes(c.key)))
        return false;
    if (filter.departments.length > 0) {
        const held = coursesOfDepartments(filter.departments, departments);
        if (!scope.courses.some((c) => held.has(c.package_id))) return false;
    }
    return true;
}

/** Every session and course that appears on at least one list, for the filter menus. */
export function scopeOptions(scopes: Map<string, ListScope>): {
    sessions: ScopeSession[];
    courses: Array<{ key: string; name: string }>;
} {
    const sessions = new Map<string, ScopeSession>();
    const courses = new Map<string, { key: string; name: string }>();
    scopes.forEach((scope) => {
        scope.sessions.forEach((s) => sessions.set(s.key, s));
        scope.courses.forEach((c) => courses.set(c.key, { key: c.key, name: c.name }));
    });
    const byName = <T extends { name: string }>(a: T, b: T) =>
        a.name.localeCompare(b.name, undefined, { numeric: true });
    return {
        sessions: [...sessions.values()].sort(byName),
        courses: [...courses.values()].sort(byName),
    };
}

/** Skipped entirely where the institute has no intake. */
export function useListScopes(instituteId: string | undefined, intakes: Intake[]) {
    const query = useQuery({
        queryKey: leadListOverviewKey(instituteId ?? ''),
        queryFn: async (): Promise<LeadListOverview[]> =>
            (
                await authenticatedAxiosInstance.get(
                    `${BASE_URL}/admin-core-service/v1/intakes/lead-lists`,
                    { params: { instituteId } }
                )
            ).data,
        enabled: !!instituteId && intakes.length > 0,
        staleTime: 60 * 1000,
        retry: 1,
    });
    const scopes = useMemo(
        () => buildListScopes(query.data ?? [], intakes),
        [query.data, intakes]
    );
    return { scopes, isLoading: query.isLoading };
}
