/**
 * Records the global search looks up as you type: learners, leads, courses and
 * staff. Each uses the API its own list page already uses, so the backend's
 * permission checks apply unchanged, and each is only asked for when the role
 * can open that list page (see recordAccessFromRoutes). A failing source just
 * returns nothing; search never errors because one list is unavailable.
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import {
    ADMIN_SEARCH_LOG,
    AUTOSUGGEST_USERS,
    COURSE_CATALOG_URL,
    GET_CAMPAIGN_USERS,
    GET_USER_ROLES_COUNT,
} from '@/constants/urls';

export const RECORD_LIMIT = 5;
export const MIN_RECORD_QUERY = 2;

export interface RecordHit {
    id: string;
    title: string;
    /** Email / phone / extra line under the name. */
    detail?: string;
    /** What to type into the list page's own search to find this record. */
    lookup?: string;
}

export interface RecordAccess {
    learners: boolean;
    leads: boolean;
    courses: boolean;
    staff: boolean;
}

/** Which record types the role may look up, from the pages it can open. */
export function recordAccessFromRoutes(routes: string[]): RecordAccess {
    const has = (prefix: string) => routes.some((r) => r.startsWith(prefix));
    return {
        learners: has('/manage-students'),
        leads: has('/audience-manager'),
        courses: has('/study-library/courses'),
        staff: has('/manage-institute'),
    };
}

const detailOf = (...parts: (string | null | undefined)[]) =>
    parts.filter((p) => p && String(p).trim()).join(' · ') || undefined;

interface AutosuggestUser {
    id: string;
    username?: string | null;
    email?: string | null;
    full_name?: string | null;
    mobile_number?: string | null;
}

async function autosuggest(instituteId: string, query: string, roles: string[]) {
    const params = new URLSearchParams({ instituteId, query });
    roles.forEach((r) => params.append('roles', r));
    const { data } = await authenticatedAxiosInstance.get<AutosuggestUser[]>(
        `${AUTOSUGGEST_USERS}?${params.toString()}`
    );
    return (Array.isArray(data) ? data : []).slice(0, RECORD_LIMIT).map(
        (u): RecordHit => ({
            id: u.id,
            title: u.full_name || u.username || u.email || '—',
            detail: detailOf(u.email, u.mobile_number),
            lookup: u.email || u.mobile_number || u.full_name || u.username || undefined,
        })
    );
}

async function searchLearners(instituteId: string, query: string) {
    return autosuggest(instituteId, query, ['STUDENT']);
}

async function staffRoles(instituteId: string): Promise<string[]> {
    const { data } = await authenticatedAxiosInstance.get<{ role_name: string }[]>(
        GET_USER_ROLES_COUNT,
        { params: { instituteId } }
    );
    return (data ?? [])
        .map((r) => r.role_name)
        .filter((name): name is string => !!name && name !== 'STUDENT');
}

interface LeadRow {
    response_id?: string;
    user_id?: string;
    parent_name?: string | null;
    parent_email?: string | null;
    parent_mobile?: string | null;
    campaign_name?: string | null;
    user?: { full_name?: string | null; email?: string | null; mobile_number?: string | null };
}

async function searchLeads(instituteId: string, query: string) {
    const { data } = await authenticatedAxiosInstance.post<{ content?: LeadRow[] }>(
        GET_CAMPAIGN_USERS,
        { institute_id: instituteId, search_query: query, page: 0, size: RECORD_LIMIT }
    );
    return (data?.content ?? []).map(
        (l, i): RecordHit => ({
            id: l.response_id || l.user_id || String(i),
            title: l.parent_name || l.user?.full_name || l.parent_email || l.parent_mobile || '—',
            detail: detailOf(
                l.parent_mobile || l.user?.mobile_number,
                l.parent_email || l.user?.email,
                l.campaign_name
            ),
            lookup:
                l.parent_mobile || l.parent_email || l.parent_name || l.user?.full_name || undefined,
        })
    );
}

interface CourseRow {
    id: string;
    package_name?: string | null;
    package_session_name?: string | null;
}

async function searchCourses(instituteId: string, query: string) {
    const { data } = await authenticatedAxiosInstance.post<{ content?: CourseRow[] }>(
        COURSE_CATALOG_URL,
        {
            search_by_name: query,
            status: ['ACTIVE'],
            level_ids: [],
            faculty_ids: [],
            package_types: [],
            tag: [],
            sort_columns: {},
            package_ids: [],
            package_session_ids: [],
            session_ids: [],
            package_view: true,
            min_percentage_completed: 0,
            max_percentage_completed: 100,
        },
        { params: { instituteId, page: 0, size: RECORD_LIMIT * 2 } }
    );
    // package_view can return one row per batch of the same course.
    const seen = new Set<string>();
    const hits: RecordHit[] = [];
    for (const c of data?.content ?? []) {
        if (!c.id || seen.has(c.id)) continue;
        seen.add(c.id);
        hits.push({ id: c.id, title: c.package_name || '—' });
        if (hits.length >= RECORD_LIMIT) break;
    }
    return hits;
}

export type SearchPick =
    | 'page'
    | 'setting'
    | 'recent'
    | 'learner'
    | 'lead'
    | 'course'
    | 'staff'
    | 'assistant'
    | 'none';

/**
 * Log one search (what was typed, how much came back, what was picked) so the
 * team can see what people look for. Fire-and-forget: never blocks or breaks search.
 */
export function logSearch(entry: {
    query: string;
    pickedType: SearchPick;
    pickedLabel?: string;
    pageHits: number;
    recordHits: number;
}): void {
    const instituteId = getCurrentInstituteId();
    const query = entry.query.trim();
    if (!instituteId || query.length < MIN_RECORD_QUERY) return;
    authenticatedAxiosInstance
        .post(ADMIN_SEARCH_LOG(instituteId), {
            query: query.slice(0, 200),
            picked_type: entry.pickedType,
            picked_label: entry.pickedLabel?.slice(0, 200),
            page_hits: entry.pageHits,
            record_hits: entry.recordHits,
            page_path: typeof window !== 'undefined' ? window.location.pathname : undefined,
        })
        .catch(() => undefined);
}

const safe = async (fn: () => Promise<RecordHit[]>) => {
    try {
        return await fn();
    } catch {
        return [];
    }
};

export interface RecordResults {
    learners: RecordHit[];
    leads: RecordHit[];
    courses: RecordHit[];
    staff: RecordHit[];
    loading: boolean;
}

/** Look up records for `query` (already debounced by the caller). */
export function useRecordSearch(query: string, access: RecordAccess, enabled: boolean): RecordResults {
    const instituteId = getCurrentInstituteId() ?? '';
    const q = query.trim();
    const on = enabled && !!instituteId && q.length >= MIN_RECORD_QUERY;
    const opts = { staleTime: 30_000, retry: false } as const;

    const roles = useQuery({
        queryKey: ['global-search', 'staff-roles', instituteId],
        queryFn: () => staffRoles(instituteId).catch(() => [] as string[]),
        enabled: on && access.staff,
        staleTime: 10 * 60_000,
        retry: false,
    });
    const learners = useQuery({
        queryKey: ['global-search', 'learners', instituteId, q],
        queryFn: () => safe(() => searchLearners(instituteId, q)),
        enabled: on && access.learners,
        ...opts,
    });
    const leads = useQuery({
        queryKey: ['global-search', 'leads', instituteId, q],
        queryFn: () => safe(() => searchLeads(instituteId, q)),
        enabled: on && access.leads,
        ...opts,
    });
    const courses = useQuery({
        queryKey: ['global-search', 'courses', instituteId, q],
        queryFn: () => safe(() => searchCourses(instituteId, q)),
        enabled: on && access.courses,
        ...opts,
    });
    const staffRoleList = roles.data ?? [];
    const staff = useQuery({
        queryKey: ['global-search', 'staff', instituteId, q, staffRoleList.join()],
        queryFn: () => safe(() => autosuggest(instituteId, q, staffRoleList)),
        enabled: on && access.staff && staffRoleList.length > 0,
        ...opts,
    });

    const list = (r: { data?: RecordHit[] }, allowed: boolean) => (on && allowed ? r.data ?? [] : []);
    return {
        learners: list(learners, access.learners),
        leads: list(leads, access.leads),
        courses: list(courses, access.courses),
        staff: list(staff, access.staff),
        loading:
            on &&
            [learners, leads, courses, staff, roles].some((r) => r.isFetching),
    };
}
