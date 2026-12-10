import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/**
 * Tutor feedback after a live class — staff API (admin_core_service live-class-feedback/v1).
 * Payloads are snake_case. A class opts in with the "Ask the tutor for feedback after class"
 * switch; once an occurrence has ended its instructors see it as pending.
 */
const BASE = `${BASE_URL}/admin-core-service/live-class-feedback/v1`;

export interface PendingFeedbackClass {
    schedule_id: string;
    session_id: string;
    title: string | null;
    subject: string | null;
    /** yyyy-MM-dd */
    class_date: string;
    start_time: string | null;
    ended_at: string;
}

export interface FeedbackStudent {
    user_id: string;
    name: string | null;
    /** PRESENT | BELOW_RULE | NOT_JOINED */
    attendance: string | null;
}

export interface FeedbackEntry {
    student_user_id: string;
    feedback?: string;
    topics_covered?: string;
    improvement_areas?: string;
    homework?: string;
    visible_to_learner?: boolean;
}

export const pendingFeedbackKey = (instituteId: string | undefined) => [
    'live-class-feedback-pending',
    instituteId,
];

/** The classes still owed feedback; with a scheduleId, just that class (even before its scheduled end). */
export async function fetchPendingFeedback(
    instituteId: string,
    scheduleId?: string
): Promise<PendingFeedbackClass[]> {
    const { data } = await authenticatedAxiosInstance.get<PendingFeedbackClass[]>(`${BASE}/pending`, {
        params: scheduleId ? { instituteId, scheduleId } : { instituteId },
    });
    return data ?? [];
}

export async function fetchFeedbackStudents(
    instituteId: string,
    scheduleId: string
): Promise<FeedbackStudent[]> {
    const { data } = await authenticatedAxiosInstance.get<FeedbackStudent[]>(`${BASE}/students`, {
        params: { instituteId, scheduleId },
    });
    return data ?? [];
}

export async function submitClassFeedback(
    instituteId: string,
    scheduleId: string,
    entries: FeedbackEntry[]
): Promise<{ saved: number }> {
    const { data } = await authenticatedAxiosInstance.post<{ saved: number }>(`${BASE}/submit`, {
        institute_id: instituteId,
        schedule_id: scheduleId,
        entries,
    });
    return data;
}

export async function skipClassFeedback(instituteId: string, scheduleId: string): Promise<void> {
    await authenticatedAxiosInstance.post(`${BASE}/skip`, {
        institute_id: instituteId,
        schedule_id: scheduleId,
    });
}

/** The latest remark on one learner of a class, as the attendance sheet shows it. */
export interface ScheduleRemark {
    student_user_id: string;
    feedback: string | null;
    topics_covered: string | null;
    improvement_areas: string | null;
    homework: string | null;
    visible_to_learner: boolean;
    teacher_name: string | null;
}

export const scheduleRemarksKey = (instituteId: string | undefined, scheduleId: string) => [
    'live-class-feedback-by-schedule',
    instituteId,
    scheduleId,
];

export async function fetchScheduleRemarks(
    instituteId: string,
    scheduleId: string
): Promise<ScheduleRemark[]> {
    const { data } = await authenticatedAxiosInstance.get<ScheduleRemark[]>(`${BASE}/by-schedule`, {
        params: { instituteId, scheduleId },
    });
    return data ?? [];
}
