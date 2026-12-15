/**
 * Applications to an intake: who applied for which courses, the order of merit, and what was decided.
 * Everything asked of an applicant is a step of the intake's onboarding flow.
 */
import { useQuery, type QueryClient } from '@tanstack/react-query';
import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { programmeName } from '@/components/shared/intakes/intakes';

const BASE = `${BASE_URL}/admin-core-service/v1/admission-applications`;

export const APPLICATION_STATES = [
    'IN_PROGRESS',
    'OFFERED',
    'ACCEPTED',
    'ENROLLED',
    'WAITLISTED',
    'OFFER_EXPIRED',
    'DECLINED',
    'NOT_SELECTED',
    'COMPLETED',
    'CLOSED',
] as const;
export type ApplicationState = (typeof APPLICATION_STATES)[number];

/** What staff can decide; the rest is what follows from the family's answer. */
export type StaffDecision = 'PENDING' | 'OFFERED' | 'WAITLISTED' | 'NOT_SELECTED';
export type Decision = StaffDecision | 'ACCEPTED' | 'DECLINED' | 'RELEASED' | 'ENROLLED';

export type Tone = 'neutral' | 'warning' | 'success' | 'info' | 'danger';

export const STATE_TONE: Record<ApplicationState, Tone> = {
    IN_PROGRESS: 'neutral',
    OFFERED: 'info',
    ACCEPTED: 'success',
    ENROLLED: 'success',
    WAITLISTED: 'warning',
    OFFER_EXPIRED: 'danger',
    DECLINED: 'neutral',
    NOT_SELECTED: 'neutral',
    COMPLETED: 'success',
    CLOSED: 'neutral',
};

export const DECISION_TONE: Record<Decision, Tone> = {
    PENDING: 'neutral',
    OFFERED: 'info',
    WAITLISTED: 'warning',
    NOT_SELECTED: 'neutral',
    ACCEPTED: 'success',
    DECLINED: 'neutral',
    RELEASED: 'neutral',
    ENROLLED: 'success',
};

interface ProgrammeNames {
    programme_name: string | null;
    level_name: string | null;
}

export interface ApplicationIntake {
    id: string;
    name: string;
    status: 'ACTIVE' | 'ARCHIVED';
    flow_id: string | null;
    flow_name: string | null;
    max_choices: number;
    /** The flow has an offer step, so there is something to decide. */
    has_selection: boolean;
    can_decide: boolean;
    applications: number;
    programmes: Array<
        ProgrammeNames & {
            id: string;
            seats: number | null;
            applicants: number;
            offered: number;
            accepted: number;
            waitlisted: number;
            /** The department the course sits in, where the institute uses departments. */
            department_name?: string | null;
        }
    >;
}

export interface ApplicationChoice extends ProgrammeNames {
    id: string;
    programme_id: string;
    preference: number;
    decision: Decision;
    offer_expires_on: string | null;
    expired: boolean;
}

export interface Application {
    id: string;
    number: number;
    intake_id: string;
    intake_name: string;
    onboarding_instance_id: string;
    user_id: string;
    name: string | null;
    email: string | null;
    mobile: string | null;
    state: ApplicationState;
    current_step_name: string | null;
    created_at: string;
    choices: ApplicationChoice[];
}

export interface MeritRow {
    rank: number | null;
    score: number | null;
    application_id: string;
    number: number;
    onboarding_instance_id: string;
    user_id: string;
    name: string | null;
    preference: number;
    decision: Decision;
    offer_expires_on: string | null;
    expired: boolean;
    current_step_name: string | null;
    /** Their exams and interviews are over: they have reached the offer step. */
    ready: boolean;
    marks: Array<{ step_name: string; percent: number }>;
}

export interface Changed {
    changed: number;
    skipped: number;
}

export const courseName = (p: ProgrammeNames) =>
    programmeName({ package_name: p.programme_name, level_name: p.level_name });

/** "#12" on every screen. */
export const applicationNumber = (a: { number: number }) => `#${a.number}`;

/** Seats nobody has been offered or taken. Negative when more were offered than there are seats. */
/**
 * Courses in the order they are listed, with a heading wherever the department changes. No headings
 * at all when no course of the intake is in a department.
 */
export function byDepartment<T extends { department_name?: string | null }>(
    programmes: T[]
): Array<{ department: string | null; programmes: T[] }> {
    if (!programmes.some((p) => p.department_name)) return [{ department: null, programmes }];
    const groups = new Map<string, T[]>();
    for (const p of programmes) {
        const key = p.department_name ?? '';
        groups.set(key, [...(groups.get(key) ?? []), p]);
    }
    // Courses in no department go last, under their own heading.
    return [...groups.entries()]
        .sort(([a], [b]) => (a === '' ? 1 : b === '' ? -1 : a.localeCompare(b)))
        .map(([department, list]) => ({ department, programmes: list }));
}

export const seatsLeft = (p: { seats: number | null; offered: number; accepted: number }) =>
    p.seats === null ? null : p.seats - p.offered - p.accepted;

/** An answered or enrolled choice is not staff's to decide any more. */
export const canDecideOn = (row: { decision: Decision }) =>
    !['ACCEPTED', 'RELEASED', 'ENROLLED'].includes(row.decision);

export const canChangeCourses = (a: Application) =>
    !['ACCEPTED', 'ENROLLED', 'COMPLETED', 'CLOSED'].includes(a.state);

// ── Calls ───────────────────────────────────────────────────────────────────

const KEY = 'admission-applications';

interface SpringPage<T> {
    content?: T[];
    totalPages?: number;
    totalElements?: number;
    last?: boolean;
}

/** The shape MyTable reads. */
const tablePage = <T>(data: SpringPage<T>, pageNo: number, pageSize: number) => ({
    content: data.content ?? [],
    total_pages: data.totalPages ?? 0,
    page_no: pageNo,
    page_size: pageSize,
    total_elements: data.totalElements ?? 0,
    last: data.last ?? true,
});

const get = async <T>(url: string, params: Record<string, unknown>): Promise<T> =>
    (await authenticatedAxiosInstance.get(url, { params })).data;

export const refreshApplications = (queryClient: QueryClient) => {
    void queryClient.invalidateQueries({ queryKey: [KEY] });
    void queryClient.invalidateQueries({ queryKey: ['onboarding-side-view'] });
};

export const useApplicationIntakes = (instituteId: string) =>
    useQuery({
        queryKey: [KEY, 'intakes', instituteId],
        queryFn: () => get<ApplicationIntake[]>(`${BASE}/intakes`, { instituteId }),
        enabled: !!instituteId,
        staleTime: 30 * 1000,
        retry: 1,
    });

export const usePersonApplications = (instituteId: string, userId: string) =>
    useQuery({
        queryKey: [KEY, 'person', instituteId, userId],
        queryFn: () => get<Application[]>(`${BASE}/people/${userId}`, { instituteId }),
        enabled: !!instituteId && !!userId,
        staleTime: 30 * 1000,
        retry: 1,
    });

export interface ApplicationFilters {
    intakeId: string;
    programmeId?: string;
    state?: ApplicationState;
    search?: string;
    pageNo: number;
}

const APPLICANTS_PER_PAGE = 50;
export const MERIT_PER_PAGE = 50;

export const useApplications = (filters: ApplicationFilters) =>
    useQuery({
        queryKey: [KEY, 'list', filters],
        queryFn: async () =>
            tablePage(
                await get<SpringPage<Application>>(BASE, {
                    ...filters,
                    pageSize: APPLICANTS_PER_PAGE,
                }),
                filters.pageNo,
                APPLICANTS_PER_PAGE
            ),
        enabled: !!filters.intakeId,
        staleTime: 15 * 1000,
    });

export const useApplicationStates = (intakeId: string, programmeId?: string) =>
    useQuery({
        queryKey: [KEY, 'states', intakeId, programmeId],
        queryFn: () =>
            get<Partial<Record<ApplicationState, number>>>(`${BASE}/states`, {
                intakeId,
                programmeId,
            }),
        enabled: !!intakeId,
        staleTime: 15 * 1000,
    });

export const useMeritList = (programmeId: string, readyOnly: boolean, pageNo: number) =>
    useQuery({
        queryKey: [KEY, 'merit', programmeId, readyOnly, pageNo],
        queryFn: async () =>
            tablePage(
                await get<SpringPage<MeritRow>>(`${BASE}/merit`, {
                    programmeId,
                    readyOnly,
                    pageNo,
                    pageSize: MERIT_PER_PAGE,
                }),
                pageNo,
                MERIT_PER_PAGE
            ),
        enabled: !!programmeId,
        staleTime: 15 * 1000,
    });

export const startApplication = (body: {
    intake_id: string;
    user_id: string;
    programme_ids: string[];
}) => authenticatedAxiosInstance.post(BASE, body);

export interface ApplyLink {
    intake_id: string;
    intake_name: string;
    url: string;
}

/** Somebody's own links to apply with. Empty for a person who never enquired. */
export const getApplyLinks = async (instituteId: string, userId: string): Promise<ApplyLink[]> =>
    (
        await authenticatedAxiosInstance.post(`${BASE}/people/${userId}/links`, null, {
            params: { instituteId },
        })
    ).data;

export const changeCourses = (applicationId: string, programme_ids: string[]) =>
    authenticatedAxiosInstance.put(`${BASE}/${applicationId}/choices`, { programme_ids });

export const decide = async (body: {
    programme_id: string;
    application_ids: string[];
    decision: StaffDecision;
    offer_expires_on: string | null;
    tell_family: boolean;
}): Promise<Changed> => (await authenticatedAxiosInstance.post(`${BASE}/decide`, body)).data;

export const closeApplications = async (
    application_ids: string[],
    reason: string
): Promise<Changed> =>
    (await authenticatedAxiosInstance.post(`${BASE}/close`, { application_ids, reason })).data;
