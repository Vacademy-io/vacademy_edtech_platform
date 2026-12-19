/**
 * Syllabus tracking: a course level's syllabus, each batch's plan on its calendar, and what each
 * batch was taught. Replaces the old Planning and Activity tabs.
 *
 * Off per institute until Settings → Syllabus tracking is switched on
 * (SYLLABUS_TRACKING_SETTING.enabled); `useSyllabusTrackingGate` is the gate for the course tab.
 * Every call is staff-only on the server; teachers limited to their batches get 403 elsewhere.
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL, GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getBackendErrorBody } from '@/lib/report-api-error';

const API = `${BASE_URL}/admin-core-service/syllabus/v1`;

// ── Types ────────────────────────────────────────────────────────────────────

export type Pacing = 'WEEKS' | 'CLASSES';
export type CoverageMode = 'FROM_ATTENDANCE' | 'TEACHER_MARKS';

export interface PortionNode {
    id: string | null;
    text: string;
    taught_batches?: number;
}

export interface UnitNode {
    id: string | null;
    title: string;
    length: number | null;
    children: UnitNode[];
    portions: PortionNode[];
}

export interface SyllabusView {
    id: string;
    package_id: string;
    level_id: string;
    name: string;
    pacing: Pacing;
    coverage_mode: CoverageMode;
    labels: [string, string, string];
    alert_depth: 'TOP' | 'ALL';
    units: UnitNode[];
}

export interface PlanUnit {
    id: string;
    parent_id: string | null;
    depth: number;
    title: string;
    length: number | null;
    start: string | null;
    end: string | null;
    first: number | null;
    last: number | null;
    pinned_start: string | null;
    portions_total: number;
    portions_taught: number;
}

export interface PlanPortion {
    id: string;
    unit_id: string;
    text: string;
    due: string | null;
    slot: number | null;
    taught_on: string | null;
    taught_by: string | null;
    source: string | null;
    session_schedule_id: string | null;
}

export interface BatchStatus {
    state: 'NOT_STARTED' | 'ON_SCHEDULE' | 'BEHIND' | 'AHEAD';
    behind_portions: number;
    ahead_portions: number;
    behind_slots: number;
    slot_unit: 'WEEKS' | 'CLASSES';
    due_portions: number;
    taught_portions: number;
    total_portions: number;
    current_slot: number | null;
}

export interface BatchBreak {
    id: string;
    from_date: string;
    to_date: string;
    reason: string | null;
}

export interface BatchOverview {
    today: string;
    batch: {
        package_session_id: string;
        package_id: string;
        level_id: string;
        course_name: string;
        level_name: string | null;
        batch_name: string | null;
    };
    can_edit_syllabus: boolean;
    syllabus: {
        id: string;
        name: string;
        pacing: Pacing;
        coverage_mode: CoverageMode;
        labels: [string, string, string];
    } | null;
    plan: {
        id: string;
        start_date: string;
        end_date: string | null;
        week_offset: number;
        last_date: string | null;
        spare_weeks: number;
        missing_classes: number;
        past_end: boolean;
    } | null;
    units?: PlanUnit[];
    portions?: PlanPortion[];
    status?: BatchStatus | null;
    breaks?: BatchBreak[];
    holidays?: { date: string; name: string }[];
}

export interface SuggestedPortion {
    id: string;
    text: string;
    unit: string;
    due: string | null;
}

export interface CoveredToday {
    date: string;
    period_start: string;
    period_end: string;
    this_class: SuggestedPortion[];
    planned: SuggestedPortion[];
    earlier: SuggestedPortion[];
    next: SuggestedPortion[];
    note?: string | null;
    marked?: boolean;
}

export interface BatchClass {
    schedule_id: string;
    session_id: string;
    title: string | null;
    date: string;
    start_time: string;
    end_time: string | null;
    teacher_ids: string | null;
    batch_count: number;
    present?: number;
    covered?: string[];
    marked?: boolean;
    note?: string | null;
    marked_by?: string | null;
}

export interface ClassLog {
    classes: BatchClass[];
    without_class: {
        taught_on: string;
        marked_by_name: string | null;
        covered: string;
        portions: number;
        source: string;
    }[];
    days: number;
}

export interface RowError {
    row: number;
    message: string;
}

export interface LevelSummary {
    level_id: string;
    level_name: string;
    units: number;
    lowest_units: number;
    portions: number;
    total_length: number;
    replaces_existing: boolean;
}

export interface ImportResult {
    dry_run: boolean;
    levels: LevelSummary[];
    errors: RowError[];
    created_ids: string[];
}

export interface ImportRow {
    level: string;
    path: string;
    length: string;
    portion: string;
}

export interface StartDateRow {
    batch: string;
    start_date: string;
    end_date: string;
    week_offset: string;
}

export interface StartDatesResult {
    dry_run: boolean;
    creates: number;
    updates: number;
    errors: RowError[];
    rows: {
        row: number;
        package_session_id: string;
        batch_name: string;
        start_date: string;
        end_date: string | null;
        week_offset: number;
        action: 'CREATE' | 'UPDATE';
    }[];
}

export interface CourseLevelSyllabus {
    level_id: string;
    level_name: string;
    batches: number;
    syllabus: {
        id: string;
        name: string;
        pacing: Pacing;
        units: number;
        portions: number;
        total_length: number;
        plans: number;
    } | null;
}

// ── Calls ────────────────────────────────────────────────────────────────────

const inst = () => {
    const id = getCurrentInstituteId();
    if (!id) throw new Error('No institute selected');
    return id;
};

export const syllabusKeys = {
    all: ['syllabus-tracking'] as const,
    settings: (where: string) => ['syllabus-tracking', 'settings', where] as const,
    batch: (psId: string) => ['syllabus-tracking', 'batch', psId] as const,
    course: (packageId: string) => ['syllabus-tracking', 'course', packageId] as const,
    syllabus: (id: string) => ['syllabus-tracking', 'syllabus', id] as const,
    classLog: (psId: string) => ['syllabus-tracking', 'class-log', psId] as const,
    toMark: (psId: string) => ['syllabus-tracking', 'to-mark', psId] as const,
    covered: (psId: string, date: string, scheduleId: string) =>
        ['syllabus-tracking', 'covered', psId, date, scheduleId] as const,
    students: (psId: string) => ['syllabus-tracking', 'students', psId] as const,
    student: (psId: string, userId: string) => ['syllabus-tracking', 'student', psId, userId] as const,
    classSheet: (scheduleId: string) => ['syllabus-tracking', 'class-sheet', scheduleId] as const,
    reportCompletion: (instituteId: string) => ['syllabus-tracking', 'report-completion', instituteId] as const,
    reportBehind: (instituteId: string) => ['syllabus-tracking', 'report-behind', instituteId] as const,
    reportPlan: (psId: string) => ['syllabus-tracking', 'report-plan', psId] as const,
    lessonNotes: (psId: string) => ['syllabus-tracking', 'lesson-notes', psId] as const,
    lessonNotesToReview: (instituteId: string) => ['syllabus-tracking', 'lesson-notes-to-review', instituteId] as const,
};

export const fetchBatchOverview = async (psId: string): Promise<BatchOverview> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch`, {
            params: { instituteId: inst(), packageSessionId: psId },
        })
    ).data;

export const fetchCourseSyllabi = async (
    packageId: string
): Promise<{ levels: CourseLevelSyllabus[]; can_edit: boolean }> =>
    (await authenticatedAxiosInstance.get(`${API}/course`, { params: { instituteId: inst(), packageId } }))
        .data;

export const fetchSyllabus = async (syllabusId: string): Promise<SyllabusView> =>
    (await authenticatedAxiosInstance.get(`${API}/syllabus`, { params: { instituteId: inst(), syllabusId } }))
        .data;

export const createSyllabus = async (body: {
    package_id: string;
    level_id: string;
    name: string;
    pacing: Pacing;
    coverage_mode?: CoverageMode;
    labels: string[];
}): Promise<SyllabusView> =>
    (await authenticatedAxiosInstance.post(`${API}/syllabus`, body, { params: { instituteId: inst() } })).data;

export const saveSyllabus = async (
    syllabusId: string,
    body: Omit<SyllabusView, 'id' | 'package_id' | 'level_id'>
): Promise<SyllabusView> =>
    (
        await authenticatedAxiosInstance.put(`${API}/syllabus`, body, {
            params: { instituteId: inst(), syllabusId },
        })
    ).data;

export const deleteSyllabus = async (syllabusId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${API}/syllabus`, { params: { instituteId: inst(), syllabusId } });
};

export const importSyllabusSheet = async (
    packageId: string,
    body: { pacing: Pacing; coverage_mode?: CoverageMode; labels: string[]; rows: ImportRow[] },
    dryRun: boolean
): Promise<ImportResult> =>
    (
        await authenticatedAxiosInstance.post(`${API}/import`, body, {
            params: { instituteId: inst(), packageId, dryRun },
        })
    ).data;

export const buildFromChapters = async (psId: string, dryRun: boolean): Promise<ImportResult> =>
    (
        await authenticatedAxiosInstance.post(`${API}/from-chapters`, null, {
            params: { instituteId: inst(), packageSessionId: psId, dryRun },
        })
    ).data;

export const setBatchPlan = async (body: {
    package_session_id: string;
    start_date: string;
    end_date: string | null;
    week_offset: number;
}): Promise<BatchOverview> =>
    (await authenticatedAxiosInstance.put(`${API}/batch/plan`, body, { params: { instituteId: inst() } })).data;

export const pinUnit = async (body: {
    package_session_id: string;
    unit_id: string;
    date: string | null;
}): Promise<BatchOverview> =>
    (await authenticatedAxiosInstance.post(`${API}/batch/pin`, body, { params: { instituteId: inst() } })).data;

export const addBatchBreak = async (body: {
    package_session_id: string;
    from_date: string;
    to_date: string;
    reason: string;
}): Promise<BatchOverview> =>
    (await authenticatedAxiosInstance.post(`${API}/batch/break`, body, { params: { instituteId: inst() } })).data;

export const deleteBatchBreak = async (psId: string, breakId: string): Promise<BatchOverview> =>
    (
        await authenticatedAxiosInstance.delete(`${API}/batch/break`, {
            params: { instituteId: inst(), packageSessionId: psId, breakId },
        })
    ).data;

export const importStartDates = async (
    body: { package_id: string | null; rows: StartDateRow[] },
    dryRun: boolean
): Promise<StartDatesResult> =>
    (
        await authenticatedAxiosInstance.post(`${API}/batch/start-dates`, body, {
            params: { instituteId: inst(), dryRun },
        })
    ).data;

export const fetchCoveredToday = async (
    psId: string,
    date: string,
    scheduleId?: string
): Promise<CoveredToday> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch/covered-today`, {
            params: { instituteId: inst(), packageSessionId: psId, date, scheduleId: scheduleId || undefined },
        })
    ).data;

export const markTaught = async (body: {
    package_session_id: string;
    session_schedule_id: string | null;
    taught_on: string | null;
    portion_ids: string[];
    note: string | null;
}): Promise<{ added: number; removed: number; already_taught: number }> =>
    (await authenticatedAxiosInstance.post(`${API}/batch/taught`, body, { params: { instituteId: inst() } })).data;

export const unmarkTaught = async (psId: string, portionIds: string[]): Promise<{ removed: number }> =>
    (
        await authenticatedAxiosInstance.post(
            `${API}/batch/untaught`,
            { package_session_id: psId, portion_ids: portionIds },
            { params: { instituteId: inst() } }
        )
    ).data;

export const fetchClassLog = async (psId: string): Promise<ClassLog> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch/class-log`, {
            params: { instituteId: inst(), packageSessionId: psId },
        })
    ).data;

export interface OverdueUnit {
    unit_id: string;
    title: string;
    planned_end: string;
    portions_left: number;
    days_late: number;
}

export const fetchToMark = async (
    psId: string
): Promise<{ classes: BatchClass[]; overdue_units?: OverdueUnit[] }> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch/to-mark`, {
            params: { instituteId: inst(), packageSessionId: psId },
        })
    ).data;

// ── Students (phase 2) ───────────────────────────────────────────────────────

export type StudentState = 'ON_TRACK' | 'BEHIND' | 'AHEAD' | 'NOT_STARTED';

export interface StudentStatusRow {
    user_id: string;
    full_name: string;
    joined_on: string | null;
    state: StudentState;
    behind: number;
    behind_slots: number;
    ahead: number;
    covered: number;
    total: number;
    /** "key|kind|label" when not on the default journey status. */
    journey_status: string | null;
    return_check_open: boolean;
}

export interface BatchStudents {
    students: StudentStatusRow[];
    coverage_mode: CoverageMode;
    slot_unit: 'WEEKS' | 'CLASSES';
}

export interface CatchUpGroup {
    unit_id: string;
    unit: string;
    portions: { id: string; text: string; due: string | null; taught_to_batch: boolean }[];
}

export interface StudentSyllabus extends Omit<StudentStatusRow, 'return_check_open'> {
    coverage_mode: CoverageMode;
    slot_unit: 'WEEKS' | 'CLASSES';
    batch: { package_session_id: string; course_name: string; level_name: string; batch_name: string };
    catch_up: CatchUpGroup[];
    return_check: { id: string; opened_on: string } | null;
}

export interface SheetStudent {
    user_id: string;
    full_name: string;
    present: boolean;
    marks: Record<string, 'DONE' | 'NOT_DONE'>;
}

export interface SheetBatch {
    package_session_id: string;
    course_name: string;
    level_name: string;
    batch_name: string;
    ready: boolean;
    reason?: string;
    syllabus_id?: string;
    coverage_mode?: CoverageMode;
    covered?: CoveredToday;
    students?: SheetStudent[];
}

export interface ClassSheet {
    schedule_id: string;
    session_id: string;
    title: string | null;
    date: string;
    start_time: string | null;
    end_time: string | null;
    attendance_taken: boolean;
    batches: SheetBatch[];
}

export const fetchBatchStudents = async (psId: string): Promise<BatchStudents> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch/students`, {
            params: { instituteId: inst(), packageSessionId: psId },
        })
    ).data;

export const fetchStudentSyllabus = async (psId: string, userId: string): Promise<StudentSyllabus> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch/student`, {
            params: { instituteId: inst(), packageSessionId: psId, userId },
        })
    ).data;

export const markLearners = async (
    body: {
        package_session_id: string;
        session_schedule_id?: string | null;
        portion_ids: string[];
        done_user_ids: string[];
        not_done_user_ids: string[];
    },
    source: 'CATCH_UP' | 'GRID' = 'CATCH_UP'
): Promise<{ saved: number }> =>
    (
        await authenticatedAxiosInstance.post(`${API}/batch/learner-marks`, body, {
            params: { instituteId: inst(), source },
        })
    ).data;

export const recordReturnCheck = async (body: {
    package_session_id: string;
    id: string;
    outcome: 'READY' | 'NEEDS_SUPPORT';
    note: string | null;
}): Promise<void> => {
    await authenticatedAxiosInstance.post(`${API}/batch/return-check`, body, { params: { instituteId: inst() } });
};

export const fetchClassSheet = async (scheduleId: string): Promise<ClassSheet> =>
    (await authenticatedAxiosInstance.get(`${API}/class/sheet`, { params: { instituteId: inst(), scheduleId } })).data;

export const saveClassSheet = async (body: {
    session_schedule_id: string;
    note: string | null;
    batches: {
        package_session_id: string;
        portion_ids: string[];
        done_user_ids?: string[] | null;
        not_done_user_ids?: string[] | null;
    }[];
}): Promise<{ added: number; removed: number; student_marks: number }> =>
    (await authenticatedAxiosInstance.post(`${API}/class/save`, body, { params: { instituteId: inst() } })).data;

/** The server's sentence for a failed call (`message`, else ErrorInfo `ex`), else the fallback. */
export const syllabusError = (error: unknown, fallback: string): string => {
    const body = getBackendErrorBody(error);
    return body?.message?.trim() || body?.ex?.trim() || fallback;
};

// ── Institute switch ─────────────────────────────────────────────────────────

export const SYLLABUS_TRACKING_SETTING_KEY = 'SYLLABUS_TRACKING_SETTING';
const SAVE_SETTING_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

export interface SyllabusTrackingSettings {
    enabled: boolean;
    show_covered_to_students: boolean;
    default_coverage_mode: CoverageMode;
    admin_alert_after_days: number;
    show_covered_to_parents: boolean;
    lesson_notes: boolean;
    lesson_note_approval: boolean;
}

export const SYLLABUS_TRACKING_DEFAULTS: SyllabusTrackingSettings = {
    enabled: false,
    show_covered_to_students: false,
    default_coverage_mode: 'FROM_ATTENDANCE',
    admin_alert_after_days: 14,
    show_covered_to_parents: false,
    lesson_notes: false,
    lesson_note_approval: true,
};

const fetchRawSetting = async (instituteId: string): Promise<Record<string, unknown> | null> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: SYLLABUS_TRACKING_SETTING_KEY },
    });
    const data = res.data?.data;
    return data && typeof data === 'object' ? (data as Record<string, unknown>) : null;
};

/** Throws on failure: the Settings page must show an error, not a false "off". */
export const fetchSyllabusTrackingSettingsStrict = async (): Promise<SyllabusTrackingSettings> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return SYLLABUS_TRACKING_DEFAULTS;
    const d = (await fetchRawSetting(instituteId)) ?? {};
    const days = Number(d.admin_alert_after_days);
    return {
        enabled: d.enabled === true,
        show_covered_to_students: d.show_covered_to_students === true,
        default_coverage_mode: d.default_coverage_mode === 'TEACHER_MARKS' ? 'TEACHER_MARKS' : 'FROM_ATTENDANCE',
        admin_alert_after_days: Number.isFinite(days) && days >= 1 ? Math.round(days) : 14,
        show_covered_to_parents: d.show_covered_to_parents === true,
        lesson_notes: d.lesson_notes === true,
        lesson_note_approval: d.lesson_note_approval !== false,
    };
};

/** Read-before-save: fields written by other screens (or a newer app) are kept. */
export const saveSyllabusTrackingSettings = async (data: SyllabusTrackingSettings): Promise<void> => {
    const instituteId = inst();
    const current = await fetchRawSetting(instituteId);
    await authenticatedAxiosInstance.post(
        SAVE_SETTING_URL,
        { setting_name: 'Syllabus tracking', setting_data: { ...(current ?? {}), ...data } },
        { params: { instituteId, settingKey: SYLLABUS_TRACKING_SETTING_KEY } }
    );
};

/** The gate for the course page's Syllabus tab: any failure reads as off. */
export const useSyllabusTrackingGate = (active = true) => {
    const query = useQuery({
        queryKey: syllabusKeys.settings('gate'),
        queryFn: async () => {
            try {
                return await fetchSyllabusTrackingSettingsStrict();
            } catch {
                return SYLLABUS_TRACKING_DEFAULTS;
            }
        },
        staleTime: 5 * 60_000,
        refetchOnWindowFocus: false,
        enabled: active,
    });
    return { enabled: Boolean(query.data?.enabled), isLoading: active && query.isLoading };
};

// ── Reports (phase 3) ────────────────────────────────────────────────────────

export interface CompletionRow {
    package_session_id: string;
    course: string;
    level: string;
    batch: string;
    syllabus: string;
    start_date: string;
    total: number;
    taught: number;
    planned_by_today: number;
    taught_pct: number;
    planned_pct: number;
    state: 'NOT_STARTED' | 'ON_SCHEDULE' | 'BEHIND' | 'AHEAD';
    behind_portions: number;
    teacher_ids: string | null;
}

export interface BehindRow {
    user_id: string;
    student: string;
    package_session_id: string;
    batch: string;
    behind: number;
    behind_slots: number;
    slot_unit: 'WEEKS' | 'CLASSES';
    oldest_missing: string | null;
    last_attended: string | null;
}

export type PlanRowStatus = 'TAUGHT' | 'OVERDUE' | 'PLANNED';

export interface PlanVsDeliveredRow {
    unit: string;
    portion: string;
    planned: string | null;
    taught: string | null;
    taught_by: string | null;
    days_late: number | null;
    status: PlanRowStatus;
}

export interface PlanVsDelivered {
    ready: boolean;
    rows: PlanVsDeliveredRow[];
    batch?: string;
    syllabus?: string;
}

export const fetchCompletionReport = async (): Promise<CompletionRow[]> =>
    (await authenticatedAxiosInstance.get(`${API}/reports/completion`, { params: { instituteId: inst() } })).data
        .rows;

export const fetchStudentsBehindReport = async (): Promise<BehindRow[]> =>
    (await authenticatedAxiosInstance.get(`${API}/reports/students-behind`, { params: { instituteId: inst() } }))
        .data.rows;

export const fetchPlanVsDelivered = async (psId: string): Promise<PlanVsDelivered> =>
    (
        await authenticatedAxiosInstance.get(`${API}/reports/plan-vs-delivered`, {
            params: { instituteId: inst(), packageSessionId: psId },
        })
    ).data;

// ── AI draft and lesson notes (phase 4) ──────────────────────────────────────

export interface AiSyllabusDraft {
    labels: string[];
    pacing: Pacing;
    rows: ImportRow[];
    units: number;
    portions: number;
    trimmed: boolean;
}

/** Draft a syllabus for one level from a document. Nothing is saved; the rows go through the sheet import. */
export const draftSyllabusWithAi = async (
    packageId: string,
    levelId: string,
    pacing: Pacing,
    file: File
): Promise<AiSyllabusDraft> => {
    const form = new FormData();
    form.append('file', file);
    return (
        await authenticatedAxiosInstance.post(`${API}/ai-draft`, form, {
            params: { instituteId: inst(), packageId, levelId, pacing },
            headers: { 'Content-Type': 'multipart/form-data' },
            timeout: 200_000,
        })
    ).data;
};

export type LessonNoteStatus = 'DRAFT' | 'SUBMITTED' | 'APPROVED' | 'CHANGES_REQUESTED';

export interface LessonNote {
    unit_id: string;
    body: string;
    status: LessonNoteStatus;
    author_user_id: string | null;
    author_name: string | null;
    submitted_at: string | null;
    reviewer_name: string | null;
    reviewed_at: string | null;
    review_comment: string | null;
    updated_at: string;
}

export interface BatchLessonNotes {
    enabled: boolean;
    approval: boolean;
    can_review: boolean;
    notes: LessonNote[];
}

export interface LessonNoteToReview {
    package_session_id: string;
    unit_id: string;
    unit: string;
    author_name: string | null;
    submitted_at: string;
    body: string;
    package_id: string;
    course: string;
    level: string | null;
    batch: string | null;
}

export const fetchLessonNotes = async (psId: string): Promise<BatchLessonNotes> =>
    (
        await authenticatedAxiosInstance.get(`${API}/batch/lesson-notes`, {
            params: { instituteId: inst(), packageSessionId: psId },
        })
    ).data;

export const saveLessonNote = async (body: {
    package_session_id: string;
    unit_id: string;
    body: string;
    submit: boolean;
}): Promise<LessonNote> =>
    (await authenticatedAxiosInstance.post(`${API}/batch/lesson-note`, body, { params: { instituteId: inst() } }))
        .data;

export const deleteLessonNote = async (psId: string, unitId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${API}/batch/lesson-note`, {
        params: { instituteId: inst(), packageSessionId: psId, unitId },
    });
};

export const reviewLessonNote = async (body: {
    package_session_id: string;
    unit_id: string;
    approve: boolean;
    comment?: string;
}): Promise<LessonNote> =>
    (
        await authenticatedAxiosInstance.post(`${API}/batch/lesson-note/review`, body, {
            params: { instituteId: inst() },
        })
    ).data;

export const fetchLessonNotesToReview = async (): Promise<LessonNoteToReview[]> =>
    (await authenticatedAxiosInstance.get(`${API}/lesson-notes/to-review`, { params: { instituteId: inst() } })).data
        .notes;

/** Full settings, shared cache with the gate (same query key). */
export const useSyllabusSettings = () =>
    useQuery({
        queryKey: syllabusKeys.settings('gate'),
        queryFn: async () => {
            try {
                return await fetchSyllabusTrackingSettingsStrict();
            } catch {
                return SYLLABUS_TRACKING_DEFAULTS;
            }
        },
        staleTime: 5 * 60_000,
        refetchOnWindowFocus: false,
    });
