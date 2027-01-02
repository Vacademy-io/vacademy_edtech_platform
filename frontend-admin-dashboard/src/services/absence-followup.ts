/**
 * Absence follow-up: learners who miss live classes without telling the institute.
 * Backend: admin_core_service `features/absence_followup` (ABSENCE_FOLLOWUP_SETTING).
 *
 * Each learner-in-batch gets a run of classes missed in a row: UL1, UL2 … (uninformed leave),
 * or F1, F2 … for a learner who never attended since their first class. A Reminder hold or Pause
 * (Settings → Breaks and holds) covering the class date counts as informed leave.
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ABSENCE_FOLLOWUP_BASE, GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export const ABSENCE_SETTING_KEY = 'ABSENCE_FOLLOWUP_SETTING';
const SAVE_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

export const ABSENCE_MESSAGE_KEYS = [
    'STUDENT_MISSED',
    'STUDENT_REMINDER',
    'STAFF_ALERT',
    'STAFF_RISK',
] as const;
export type AbsenceMessageKey = (typeof ABSENCE_MESSAGE_KEYS)[number];

export type RiskAction = 'ALERT' | 'AUTO';

/** ABSENCE_FOLLOWUP_SETTING.data, snake_case as saved. Unknown keys (pilot_user_ids) ride along. */
export interface AbsenceSettings {
    enabled: boolean;
    /** yyyy-MM-dd; classes before this day never count. */
    count_from: string | null;
    max_stage: number;
    student_message_stages: number[];
    student_reminder_stages: number[];
    staff_alert_stages: number[];
    first_class_alert: boolean;
    minutes_before: number;
    /** 0 = off. */
    risk_after_days: number;
    risk_action: RiskAction;
    staff: { batch_teachers: boolean; user_ids: string[]; roles: string[] };
    channels: { bell: boolean; push: boolean; email: boolean };
    messages: Record<string, string>;
    [key: string]: unknown;
}

export const ABSENCE_DEFAULTS: AbsenceSettings = {
    enabled: false,
    count_from: null,
    max_stage: 4,
    student_message_stages: [1],
    student_reminder_stages: [1],
    staff_alert_stages: [2, 3, 4],
    first_class_alert: true,
    minutes_before: 30,
    risk_after_days: 14,
    risk_action: 'ALERT',
    staff: { batch_teachers: true, user_ids: [], roles: [] },
    channels: { bell: true, push: true, email: false },
    messages: {},
};

const arr = <T>(v: unknown, fallback: T[]): T[] => (Array.isArray(v) ? (v as T[]) : fallback);

/** The saved data over the defaults; every key the screen does not know is kept as it was. */
export function mergeAbsenceSettings(saved: Record<string, unknown> | null): AbsenceSettings {
    const s = saved ?? {};
    const staff = (s.staff ?? {}) as Partial<AbsenceSettings['staff']>;
    const channels = (s.channels ?? {}) as Partial<AbsenceSettings['channels']>;
    return {
        ...ABSENCE_DEFAULTS,
        ...s,
        count_from:
            typeof s.count_from === 'string' && s.count_from ? s.count_from.slice(0, 10) : null,
        student_message_stages: arr(
            s.student_message_stages,
            ABSENCE_DEFAULTS.student_message_stages
        ),
        student_reminder_stages: arr(
            s.student_reminder_stages,
            ABSENCE_DEFAULTS.student_reminder_stages
        ),
        staff_alert_stages: arr(s.staff_alert_stages, ABSENCE_DEFAULTS.staff_alert_stages),
        staff: {
            ...staff,
            batch_teachers: staff.batch_teachers ?? true,
            user_ids: arr(staff.user_ids, []),
            roles: arr(staff.roles, []),
        },
        channels: {
            ...channels,
            bell: channels.bell ?? true,
            push: channels.push ?? true,
            email: channels.email ?? false,
        },
        messages: (s.messages && typeof s.messages === 'object' ? s.messages : {}) as Record<
            string,
            string
        >,
    } as AbsenceSettings;
}

export const fetchAbsenceSettings = async (): Promise<AbsenceSettings> => {
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId: getCurrentInstituteId(), settingKey: ABSENCE_SETTING_KEY },
    });
    return mergeAbsenceSettings((res.data?.data ?? null) as Record<string, unknown> | null);
};

export const saveAbsenceSettings = (data: AbsenceSettings) =>
    authenticatedAxiosInstance.post(
        SAVE_URL,
        { setting_name: 'Absence follow-up', setting_data: data },
        { params: { instituteId: getCurrentInstituteId(), settingKey: ABSENCE_SETTING_KEY } }
    );

export const absenceKeys = {
    settings: ['absence-followup-settings'] as const,
    messages: ['absence-followup-messages'] as const,
    list: (status: string) => ['absence-followup-list', status] as const,
    forUsers: (ids: string[]) => ['absence-followup-for-users', ...ids] as const,
    preview: (from: string) => ['absence-followup-preview', from] as const,
};

/** Nav gate: the Absence follow-ups page shows only while the feature is on. Fails closed. */
export const useAbsenceFollowupGate = () => {
    const query = useQuery({
        queryKey: absenceKeys.settings,
        queryFn: fetchAbsenceSettings,
        staleTime: 5 * 60_000,
        refetchOnWindowFocus: false,
    });
    return { enabled: Boolean(query.data?.enabled), isLoading: query.isLoading };
};

// ── Wording ──────────────────────────────────────────────────────────────────

export interface AbsenceWhatsAppTemplate {
    key: string;
    name: string;
    body: string;
    params: string[];
}

export interface AbsenceMessagesResponse {
    defaults: Record<string, string>;
    current: Record<string, string>;
    whatsapp: AbsenceWhatsAppTemplate[];
    /** placeholder → what it stands for (English, from the server). */
    placeholders: Record<string, string>;
    student_automation: boolean;
    staff_automation: boolean;
}

export const fetchAbsenceMessages = async (): Promise<AbsenceMessagesResponse> => {
    const res = await authenticatedAxiosInstance.get(`${ABSENCE_FOLLOWUP_BASE}/messages`, {
        params: { instituteId: getCurrentInstituteId() },
    });
    const d = (res.data ?? {}) as Partial<AbsenceMessagesResponse>;
    return {
        defaults: d.defaults ?? {},
        current: d.current ?? {},
        whatsapp: d.whatsapp ?? [],
        placeholders:
            d.placeholders && typeof d.placeholders === 'object' && !Array.isArray(d.placeholders)
                ? d.placeholders
                : {},
        student_automation: Boolean(d.student_automation),
        staff_automation: Boolean(d.staff_automation),
    };
};

// ── Follow-ups ───────────────────────────────────────────────────────────────

export type FollowupStatus = 'OPEN' | 'DONE' | 'CLOSED';
export type FollowupListStatus = 'open' | 'done' | 'closed' | 'all';

export interface FeedbackEntry {
    at: string;
    by: string | null;
    stage: string | null;
    text: string | null;
    done: boolean;
}

export interface AbsenceFollowup {
    id: string;
    user_id: string;
    learner_name: string | null;
    mobile: string | null;
    email: string | null;
    package_session_id: string;
    batch: string | null;
    /** UL1…, F1… */
    stage: string;
    first_class: boolean;
    missed_count: number;
    /** yyyy-MM-dd, oldest first. */
    missed_dates: string[];
    started_on: string | null;
    days: number;
    status: FollowupStatus;
    closed_reason: string | null;
    last_feedback: string | null;
    last_feedback_at: string | null;
    last_feedback_by: string | null;
    feedback_log: FeedbackEntry[];
    risk_flagged: boolean;
    /** ISO instant, or null when no class is scheduled. */
    next_class_at: string | null;
    next_class_on_leave?: boolean;
    teachers: string[];
}

export interface AbsenceFollowupList {
    enabled: boolean;
    count_from: string | null;
    items: AbsenceFollowup[];
}

export const fetchAbsenceFollowups = async (
    status: FollowupListStatus = 'all'
): Promise<AbsenceFollowupList> => {
    const { data } = await authenticatedAxiosInstance.get<AbsenceFollowupList>(
        `${ABSENCE_FOLLOWUP_BASE}/list`,
        { params: { instituteId: getCurrentInstituteId(), status } }
    );
    return {
        enabled: Boolean(data?.enabled),
        count_from: data?.count_from ?? null,
        items: (data?.items ?? []).map((item) => ({
            ...item,
            missed_dates: item.missed_dates ?? [],
            feedback_log: item.feedback_log ?? [],
            teachers: item.teachers ?? [],
        })),
    };
};

export const saveFollowupFeedback = async (
    id: string,
    body: { text: string; done: boolean }
): Promise<{ id: string; status: FollowupStatus; feedback_log: FeedbackEntry[] }> => {
    const { data } = await authenticatedAxiosInstance.post(
        `${ABSENCE_FOLLOWUP_BASE}/${encodeURIComponent(id)}/feedback`,
        body,
        { params: { instituteId: getCurrentInstituteId() } }
    );
    return data;
};

export interface UserStage {
    package_session_id: string;
    stage: string;
    missed_count: number;
    status: FollowupStatus;
}

export const fetchStagesForUsers = async (
    userIds: string[]
): Promise<{ enabled: boolean; stages: Record<string, UserStage[]> }> => {
    if (userIds.length === 0) return { enabled: false, stages: {} };
    const { data } = await authenticatedAxiosInstance.post(
        `${ABSENCE_FOLLOWUP_BASE}/for-users`,
        { user_ids: userIds },
        { params: { instituteId: getCurrentInstituteId() } }
    );
    return { enabled: Boolean(data?.enabled), stages: data?.stages ?? {} };
};

/** One call for the given learners; badges only while the feature is on. */
export const useAbsenceStages = (userIds: string[]) => {
    const ids = Array.from(new Set(userIds.filter(Boolean))).sort();
    return useQuery({
        queryKey: absenceKeys.forUsers(ids),
        queryFn: () => fetchStagesForUsers(ids),
        enabled: ids.length > 0,
        staleTime: 60_000,
        retry: false,
    });
};

export interface AbsencePreview {
    opened: number;
    moved: number;
    closed: number;
    studentMessages: number;
    riskFlags: number;
    byStage: Record<string, number>;
}

export const fetchAbsencePreview = async (from: string): Promise<AbsencePreview> => {
    const { data } = await authenticatedAxiosInstance.get<AbsencePreview>(
        `${ABSENCE_FOLLOWUP_BASE}/preview`,
        { params: { instituteId: getCurrentInstituteId(), from: from || undefined } }
    );
    return {
        opened: data?.opened ?? 0,
        moved: data?.moved ?? 0,
        closed: data?.closed ?? 0,
        studentMessages: data?.studentMessages ?? 0,
        riskFlags: data?.riskFlags ?? 0,
        byStage: data?.byStage ?? {},
    };
};
