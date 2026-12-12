/**
 * Task, exam, interview, offer and enrolment steps: what each one asks for, the calls staff use to work one, and
 * the to-do list every kind of step appears on.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ONBOARDING_STEP_INSTANCES_BASE } from '@/constants/urls';
import type { ApplicationChoice } from '@/components/shared/applications/applications';
import { newKey } from './step-types';

// ── Step settings (onboarding_step.step_type_config) ────────────────────────

export interface TaskStepConfig {
    instructions: string;
    checklist: { key: string; label: string }[];
}

export interface ExamStepConfig {
    mode: 'ONLINE' | 'IN_PERSON';
    assessment_id: string;
    assessment_name: string;
    pass_percent: string;
    max_marks: string;
    instructions: string;
}

export interface InterviewStepConfig {
    /** Empty = staff set the time by hand. */
    booking_page_id: string;
    place: string;
    max_score: string;
    instructions: string;
}

export interface SelectionStepConfig {
    /** Empty = an offer stays open until staff withdraw it. */
    offer_valid_days: string;
    offer_message: string;
}

export interface EnrolStepConfig {
    /** Enrols by itself when the course they took has exactly one batch. */
    auto: boolean;
}

const text = (value: unknown) => (value === null || value === undefined ? '' : String(value));
const isNumber = (value: string) => /^\d+(\.\d{1,2})?$/.test(value.trim());
const numberOrNull = (value: string) => (value.trim() ? Number(value) : null);

export const readTaskConfig = (raw?: Record<string, unknown> | null): TaskStepConfig => ({
    instructions: text(raw?.instructions),
    checklist: (Array.isArray(raw?.checklist)
        ? (raw.checklist as { key?: string; label?: string }[])
        : []
    ).map((item) => ({ key: item.key || newKey(), label: text(item.label) })),
});

export const readExamConfig = (raw?: Record<string, unknown> | null): ExamStepConfig => ({
    mode: raw?.mode === 'IN_PERSON' ? 'IN_PERSON' : 'ONLINE',
    assessment_id: text(raw?.assessment_id),
    assessment_name: text(raw?.assessment_name),
    pass_percent: text(raw?.pass_percent),
    max_marks: text(raw?.max_marks),
    instructions: text(raw?.instructions),
});

export const readInterviewConfig = (raw?: Record<string, unknown> | null): InterviewStepConfig => ({
    booking_page_id: text(raw?.booking_page_id),
    place: text(raw?.place),
    max_score: text(raw?.max_score),
    instructions: text(raw?.instructions),
});

export const readSelectionConfig = (raw?: Record<string, unknown> | null): SelectionStepConfig => ({
    offer_valid_days: raw ? text(raw.offer_valid_days) : '7',
    offer_message: text(raw?.offer_message),
});

export const readEnrolConfig = (raw?: Record<string, unknown> | null): EnrolStepConfig => ({
    auto: raw?.auto !== false,
});

/** Translation key of what is wrong with the settings, or null when they can be saved. */
export const taskConfigProblem = (config: TaskStepConfig) =>
    config.checklist.some((item) => !item.label.trim()) ? 'task.problems.item' : null;

export function examConfigProblem(config: ExamStepConfig): string | null {
    if (config.mode === 'ONLINE' && !config.assessment_id) return 'exam.problems.assessment';
    const pass = config.pass_percent.trim();
    if (pass && (!isNumber(pass) || Number(pass) > 100)) return 'exam.problems.pass';
    const max = config.max_marks.trim();
    if (config.mode === 'IN_PERSON' && max && (!isNumber(max) || Number(max) <= 0))
        return 'exam.problems.max';
    return null;
}

export function interviewConfigProblem(config: InterviewStepConfig): string | null {
    const max = config.max_score.trim();
    return max && (!isNumber(max) || Number(max) <= 0 || Number(max) > 1000)
        ? 'interview.problems.score'
        : null;
}

export function selectionConfigProblem(config: SelectionStepConfig): string | null {
    const days = config.offer_valid_days.trim();
    return days && (!/^\d+$/.test(days) || Number(days) < 1 || Number(days) > 365)
        ? 'selection.problems.days'
        : null;
}

export const taskConfigPayload = (config: TaskStepConfig): Record<string, unknown> => ({
    instructions: config.instructions.trim(),
    checklist: config.checklist.map((item) => ({ key: item.key, label: item.label.trim() })),
});

export const examConfigPayload = (config: ExamStepConfig): Record<string, unknown> => ({
    mode: config.mode,
    assessment_id: config.mode === 'ONLINE' ? config.assessment_id : null,
    assessment_name: config.mode === 'ONLINE' ? config.assessment_name : null,
    pass_percent: numberOrNull(config.pass_percent),
    max_marks: config.mode === 'IN_PERSON' ? numberOrNull(config.max_marks) : null,
    instructions: config.instructions.trim(),
});

export const interviewConfigPayload = (config: InterviewStepConfig): Record<string, unknown> => ({
    booking_page_id: config.booking_page_id || null,
    place: config.place.trim(),
    max_score: numberOrNull(config.max_score),
    instructions: config.instructions.trim(),
});

export const selectionConfigPayload = (config: SelectionStepConfig): Record<string, unknown> => ({
    offer_valid_days: numberOrNull(config.offer_valid_days),
    offer_message: config.offer_message.trim(),
});

export const enrolConfigPayload = (config: EnrolStepConfig): Record<string, unknown> => ({
    auto: config.auto,
});

// ── Working a step for one person ───────────────────────────────────────────

export interface OnboardingTask {
    step_instance_id: string;
    title: string;
    status: string;
    instructions: string | null;
    checklist: { key: string; label: string; done: boolean }[];
    note: string | null;
    can_edit: boolean;
}

export interface OnboardingExam {
    step_instance_id: string;
    title: string;
    mode: 'ONLINE' | 'IN_PERSON';
    state: 'PREPARING' | 'NOT_TAKEN' | 'MARKING' | 'BELOW_PASS' | 'PASSED' | 'LET_THROUGH';
    instructions: string | null;
    assessment_id: string | null;
    assessment_name: string | null;
    opens_at: string | null;
    closes_at: string | null;
    marks?: number;
    max_marks?: number;
    percent?: number;
    pass_percent?: number;
    let_through_reason?: string;
    registration_failed?: boolean;
    can_edit: boolean;
}

export interface OnboardingInterview {
    step_instance_id: string;
    title: string;
    state: 'TO_BOOK' | 'SCHEDULED' | 'AWAITING_DECISION' | 'DECIDED';
    instructions: string | null;
    can_pick_time: boolean;
    duration_minutes: number | null;
    timezone: string | null;
    starts_at: string | null;
    ends_at: string | null;
    awaiting_approval: boolean;
    place: string | null;
    link: string | null;
    host_name: string | null;
    score?: number;
    max_score?: number;
    note?: string;
    can_edit: boolean;
}

export interface OnboardingSelection {
    /** False when the flow was started without an application. */
    has_application: boolean;
    intake_name: string | null;
    number: number | null;
    message: string | null;
    choices: ApplicationChoice[];
    can_respond: boolean;
}

export interface OnboardingEnrol {
    has_application: boolean;
    programmes: Array<{
        id: string;
        programme_name: string | null;
        level_name: string | null;
        /** The course they took. */
        chosen: boolean;
        batches: Array<{ id: string; name: string }>;
    }>;
    automatic: boolean;
    enrolled_batch_name: string | null;
}

const base = (stepInstanceId: string) => `${ONBOARDING_STEP_INSTANCES_BASE}/${stepInstanceId}`;
const get = async <T>(url: string, params?: Record<string, unknown>): Promise<T> =>
    (await authenticatedAxiosInstance.get(url, { params })).data;
const post = async <T>(url: string, body: unknown = {}): Promise<T> =>
    (await authenticatedAxiosInstance.post(url, body)).data;

export const onboardingTaskKey = (id: string) => ['onboarding-step-task', id] as const;
export const onboardingExamKey = (id: string) => ['onboarding-step-exam', id] as const;
export const onboardingInterviewKey = (id: string) => ['onboarding-step-interview', id] as const;

export const onboardingSelectionKey = (id: string) => ['onboarding-step-selection', id] as const;
export const onboardingEnrolKey = (id: string) => ['onboarding-step-enrol', id] as const;

export const fetchOnboardingSelection = (id: string) =>
    get<OnboardingSelection>(`${base(id)}/selection`);
export const fetchOnboardingEnrol = (id: string) => get<OnboardingEnrol>(`${base(id)}/enrol`);

/** A fee plan a batch is offered on, with everything it adds up to. */
export interface EnrolFeePlan {
    id: string;
    name: string;
    /** What everybody on the plan pays. */
    total: number | null;
    /** Parts only some students take, such as transport or hostel. */
    options?: Array<{ id: string; name: string; total: number | null }> | null;
}

/** What this student will be billed: the plan, plus the optional parts ticked for them. */
export function feeTotal(plan: EnrolFeePlan | undefined, taken: string[]): number {
    if (!plan) return 0;
    return (
        (plan.total ?? 0) +
        (plan.options ?? [])
            .filter((option) => taken.includes(option.id))
            .reduce((sum, option) => sum + (option.total ?? 0), 0)
    );
}
export const enrolFeePlansKey = (id: string, batchId: string) =>
    ['onboarding-step-enrol-fee-plans', id, batchId] as const;
export const fetchEnrolFeePlans = async (id: string, batchId: string): Promise<EnrolFeePlan[]> =>
    (await authenticatedAxiosInstance.get(`${base(id)}/enrol/fee-plans`, { params: { batchId } }))
        .data;

/** One plan on the batch is theirs without asking; with several somebody has to say which. */
export function feePlanToUse(plans: EnrolFeePlan[] | undefined, picked: string): string | null {
    if (!plans || plans.length === 0) return null;
    if (plans.length === 1) return plans[0]!.id;
    return plans.some((plan) => plan.id === picked) ? picked : null;
}

export const fetchOnboardingTask = (id: string) => get<OnboardingTask>(`${base(id)}/task`);

export const fetchOnboardingExam = (id: string) => get<OnboardingExam>(`${base(id)}/exam`);
export const recordExamMarks = (id: string, body: { marks: number; max_marks: number }) =>
    post<OnboardingExam>(`${base(id)}/exam/marks`, body);
export const giveAnotherAttempt = (id: string) =>
    post<OnboardingExam>(`${base(id)}/exam/another-attempt`);

export const fetchOnboardingInterview = (id: string) =>
    get<OnboardingInterview>(`${base(id)}/interview`);
export const fetchInterviewSlots = (
    id: string,
    range: { from: string; to: string; tz: string }
): Promise<{ slots: string[]; timezone?: string }> => get(`${base(id)}/interview/slots`, range);
export const bookInterview = (id: string, body: { start_time: string; timezone: string }) =>
    post<OnboardingInterview>(`${base(id)}/interview/book`, body);
export const setInterviewTime = (
    id: string,
    body: { start_time: string; timezone: string; place: string; link: string }
) => post<OnboardingInterview>(`${base(id)}/interview/time`, body);
export const cancelInterviewTime = (id: string) =>
    post<OnboardingInterview>(`${base(id)}/interview/cancel`);

export const assignStep = (
    id: string,
    body: { owner_user_id: string | null; due_at: string | null }
) => post(`${base(id)}/assign`, body);
export const stopOnboarding = (id: string, reason: string) => post(`${base(id)}/stop`, { reason });

// ── To-do list ──────────────────────────────────────────────────────────────

export type TodoScope = 'ALL' | 'MINE' | 'NO_OWNER' | 'OVERDUE';

export interface OnboardingTodo {
    step_instance_id: string;
    onboarding_instance_id: string;
    step_id: string;
    step_name: string;
    step_type: string;
    is_optional: boolean;
    flow_id: string;
    flow_name: string | null;
    person_user_id: string;
    person_name: string | null;
    owner_user_id: string | null;
    owner_name: string | null;
    entered_at: string | null;
    due_at: string | null;
    overdue: boolean;
    waiting_on: 'STAFF' | 'FAMILY';
    can_edit: boolean;
}

export const ONBOARDING_TODO_KEY = 'onboarding-todo';

export async function fetchOnboardingTodo(params: {
    instituteId: string;
    scope: TodoScope;
    flowId?: string;
    pageNo: number;
}) {
    const data = await get<{
        content?: OnboardingTodo[];
        totalPages?: number;
        totalElements?: number;
        last?: boolean;
    }>(`${ONBOARDING_STEP_INSTANCES_BASE}/todo`, { ...params, pageSize: 20 });
    return {
        content: data.content ?? [],
        total_pages: data.totalPages ?? 0,
        page_no: params.pageNo,
        page_size: 20,
        total_elements: data.totalElements ?? 0,
        last: data.last ?? true,
    };
}

export const fetchOnboardingTodoCounts = (instituteId: string, flowId?: string) =>
    get<{ all: number; mine: number; no_owner: number; overdue: number }>(
        `${ONBOARDING_STEP_INSTANCES_BASE}/todo/counts`,
        { instituteId, flowId }
    );
