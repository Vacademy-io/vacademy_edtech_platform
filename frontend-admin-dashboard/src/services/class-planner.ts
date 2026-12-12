import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/** The timetable planner (backend: features/class_timetable/planner). Admins only. */
const API = `${BASE_URL}/admin-core-service/class-timetable/v1/planner`;

export interface PlanPeriod {
    start: string;
    end: string;
}

export interface SlotRef {
    day: number;
    period: number;
}

/** `teacherIds` empty means any teacher who teaches the subject. */
export interface SubjectNeed {
    subject: string;
    perWeek: number;
    teacherIds: string[];
}

export interface PlanBatch {
    batchId: string;
    name: string;
    size?: number | null;
    branch?: string | null;
    needs: SubjectNeed[];
}

/** Limits count periods; empty or 0 means no limit. */
export interface PlanTeacher {
    userId: string;
    name: string;
    subjects: string[];
    maxPerWeek?: number | null;
    maxPerDay?: number | null;
    unavailable: SlotRef[];
}

/** `branch`: the room's branch id (the institute's id for head office); empty means any batch may use it. */
export interface PlanRoom {
    roomId: string;
    name: string;
    capacity?: number | null;
    branch?: string | null;
}

export interface Placement {
    batchId: string;
    subject: string;
    teacherId: string;
    roomId?: string | null;
    day: number;
    period: number;
    locked: boolean;
}

/** `days` are names such as MONDAY; days and periods in the rest are indexes into these lists. */
export interface PlanInput {
    days: string[];
    periods: PlanPeriod[];
    batches: PlanBatch[];
    teachers: PlanTeacher[];
    rooms: PlanRoom[];
    locks: Placement[];
    seconds?: number;
}

export type ProblemKind =
    | 'NO_TEACHER'
    | 'SUBJECT_SHORT'
    | 'TEACHERS_SHORT'
    | 'BATCH_OVERFULL'
    | 'TEACHER_OVERBOOKED'
    | 'ROOMS_SHORT'
    | 'NO_ROOM_BIG_ENOUGH'
    | 'LOCK_UNUSABLE'
    | 'NO_ROOM_AT_BRANCH'
    | 'ROOMS_SHORT_AT_BRANCH';

export interface Problem {
    kind: ProblemKind;
    subject?: string | null;
    batchId?: string | null;
    teacherId?: string | null;
    needed?: number | null;
    available?: number | null;
    branchId?: string | null;
}

export interface CheckResult {
    fits: boolean;
    problems: Problem[];
    subjects: { subject: string; needed: number; available: number; teachers: number }[];
    batches: { batchId: string; name: string; needed: number; periods: number }[];
}

export interface PlanResult {
    complete: boolean;
    placements: Placement[];
    leftOut: { batchId: string; subject: string; count: number }[];
    /** Rule name to count. Always empty in a plan with placements. */
    broken: Record<string, number>;
    quality: Record<string, number>;
    check: CheckResult;
    millis: number;
}

export interface SavedPlanSummary {
    id: string;
    name: string;
    status: 'DRAFT' | 'PUBLISHED';
    updatedAt: string;
    publishedAt?: string | null;
}

export interface SavedPlan extends SavedPlanSummary {
    input: PlanInput;
    result?: PlanResult | null;
    sessionIds?: string[] | null;
}

export const plansKey = (instituteId: string) => ['class-plans', instituteId];

/** What a teacher already teaches, from their classes and course assignments; most used first. */
export interface TeacherSubjects {
    userId: string;
    subjects: string[];
}

/** The branch most of a batch's current students joined at (the institute's id for head office). */
export interface BatchBranch {
    batchId: string;
    branchId: string;
}

export const batchBranchesKey = (instituteId: string) => ['class-plan-batch-branches', instituteId];

export const getBatchBranches = async (instituteId: string): Promise<BatchBranch[]> =>
    (
        await authenticatedAxiosInstance.get<BatchBranch[]>(`${API}/batch-branches`, {
            params: { instituteId },
        })
    ).data;

export const teacherSubjectsKey = (instituteId: string) => [
    'class-plan-teacher-subjects',
    instituteId,
];

export const getTeacherSubjects = async (instituteId: string): Promise<TeacherSubjects[]> =>
    (
        await authenticatedAxiosInstance.get<TeacherSubjects[]>(`${API}/teacher-subjects`, {
            params: { instituteId },
        })
    ).data;

export const checkPlan = async (instituteId: string, input: PlanInput): Promise<CheckResult> =>
    (
        await authenticatedAxiosInstance.post<CheckResult>(`${API}/check`, input, {
            params: { instituteId },
        })
    ).data;

export const solvePlan = async (instituteId: string, input: PlanInput): Promise<PlanResult> =>
    (
        await authenticatedAxiosInstance.post<PlanResult>(`${API}/solve`, input, {
            params: { instituteId },
            timeout: 120_000,
        })
    ).data;

export const listPlans = async (instituteId: string): Promise<SavedPlanSummary[]> =>
    (
        await authenticatedAxiosInstance.get<SavedPlanSummary[]>(`${API}/plans`, {
            params: { instituteId },
        })
    ).data;

export const getPlan = async (instituteId: string, planId: string): Promise<SavedPlan> =>
    (
        await authenticatedAxiosInstance.get<SavedPlan>(`${API}/plans/${planId}`, {
            params: { instituteId },
        })
    ).data;

export const savePlan = async (
    instituteId: string,
    planId: string | undefined,
    plan: { name: string; input: PlanInput; result?: PlanResult | null }
): Promise<SavedPlan> => {
    const body = { instituteId, ...plan };
    return planId
        ? (await authenticatedAxiosInstance.put<SavedPlan>(`${API}/plans/${planId}`, body)).data
        : (await authenticatedAxiosInstance.post<SavedPlan>(`${API}/plans`, body)).data;
};

export const deletePlan = async (instituteId: string, planId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${API}/plans/${planId}`, { params: { instituteId } });
};

export const markPlanPublished = async (
    instituteId: string,
    planId: string,
    sessionIds: string[]
): Promise<SavedPlan> =>
    (
        await authenticatedAxiosInstance.post<SavedPlan>(`${API}/plans/${planId}/published`, {
            instituteId,
            sessionIds,
        })
    ).data;
