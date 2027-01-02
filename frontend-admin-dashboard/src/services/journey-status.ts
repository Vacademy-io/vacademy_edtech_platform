/**
 * Journey status: where a learner stands in each batch (Learning, Temporary Break, At Risk, ...).
 *
 * The institute's status list and rules are JOURNEY_STATUS_SETTING (Settings → Journey status,
 * off by default). Every rule works on a status's `kind`, never its name, so labels can change.
 * While the setting is off no journey UI appears anywhere: `useJourneyStatusSettings` is the gate.
 * Nothing here sends a message; statuses are for staff.
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    GET_INSITITUTE_SETTINGS,
    JOURNEY_STATUS_BASE,
    JOURNEY_STATUS_COUNTS,
    JOURNEY_STATUS_FOR_LEARNER,
    JOURNEY_STATUS_FOR_USERS,
    JOURNEY_STATUS_REENTRY,
    JOURNEY_STATUS_SET,
    JOURNEY_STATUS_SETTINGS,
} from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export type JourneyKind = 'ACTIVE' | 'BREAK' | 'RISK' | 'STOPPED' | 'REENTRY';

export const JOURNEY_KINDS: JourneyKind[] = ['ACTIVE', 'BREAK', 'RISK', 'STOPPED', 'REENTRY'];

/** Most severe first: which of a learner's batches the list badge shows. */
export const JOURNEY_SEVERITY: JourneyKind[] = ['STOPPED', 'RISK', 'BREAK', 'REENTRY', 'ACTIVE'];

export interface JourneyStatusDef {
    key: string;
    label: string;
    color: string;
    kind: JourneyKind;
}

export interface JourneyAutoRisk {
    enabled: boolean;
    status: string | null;
    /** Missed each of the batch's last N held classes. 0 = rule off. */
    missed_classes: number;
    /** Membership due date more than X days past. 0 = rule off. */
    fee_overdue_days: number;
    /** Back to the default status once neither rule holds (only for statuses the check set). */
    auto_return: boolean;
}

/** How much of the course a learner keeps on a status. */
export type JourneyContentAccess = 'ALL' | 'RECEIVED' | 'NONE';

export const JOURNEY_CONTENT_ACCESS: JourneyContentAccess[] = ['ALL', 'RECEIVED', 'NONE'];

/** "What each status keeps" for one status (JourneyStatusRules on the server). */
export interface JourneyStatusRule {
    fee_reminders: boolean;
    class_reminders: boolean;
    materials: JourneyContentAccess;
    recordings: JourneyContentAccess;
}

export const JOURNEY_RULE_ALL_ON: JourneyStatusRule = {
    fee_reminders: true,
    class_reminders: true,
    materials: 'ALL',
    recordings: 'ALL',
};

/** What a rule does through Breaks and holds: nothing, a hold (reminders only) or a pause (billing pauses too). */
export const journeyRuleEffect = (
    rule: JourneyStatusRule | null | undefined
): 'NONE' | 'HOLD' | 'PAUSE' => {
    if (!rule) return 'NONE';
    if (rule.materials !== 'ALL' || rule.recordings !== 'ALL') return 'PAUSE';
    if (!rule.fee_reminders || !rule.class_reminders) return 'HOLD';
    return 'NONE';
};

/** Same suggestion the server makes (JourneyStatusRules.suggested): Nrithya's table. */
export const suggestedJourneyRule = (s: JourneyStatusDef): JourneyStatusRule => {
    if (s.key.includes('journey_pause') || s.key === 'pause') {
        return {
            fee_reminders: false,
            class_reminders: false,
            materials: 'RECEIVED',
            recordings: 'RECEIVED',
        };
    }
    if (s.kind === 'BREAK' || s.kind === 'RISK') {
        return { fee_reminders: true, class_reminders: false, materials: 'ALL', recordings: 'ALL' };
    }
    if (s.kind === 'STOPPED') {
        return {
            fee_reminders: false,
            class_reminders: false,
            materials: 'NONE',
            recordings: 'NONE',
        };
    }
    return { ...JOURNEY_RULE_ALL_ON };
};

/** The rule of a status; null while the institute has not saved the rules (nothing enforced). */
export const journeyRuleFor = (
    settings: JourneyStatusSettings,
    key?: string | null
): JourneyStatusRule | null => {
    if (!settings.status_rules) return null;
    return (key && settings.status_rules[key]) || JOURNEY_RULE_ALL_ON;
};

export interface JourneyStatusReasons {
    options: string[];
    /** Staff must choose one when they move a learner to this status. */
    required: boolean;
}

/** Automatic changes that can store a reason from the list. */
export type JourneyAutoReasonTrigger = 'missed_classes' | 'fee_overdue' | 'absence' | 'long_break';

/** The reason list of a status, or null when it has none. */
export const reasonsForStatus = (
    settings: Pick<JourneyStatusSettings, 'status_reasons'> | null | undefined,
    key?: string | null
): JourneyStatusReasons | null => {
    const r = key ? settings?.status_reasons?.[key] : undefined;
    return r && r.options?.length ? r : null;
};

/**
 * Every reason on the statuses' lists, once each, for the student-list filter. A reason on more
 * than one list names those statuses.
 */
export const journeyReasonFilterOptions = (
    settings: Pick<JourneyStatusSettings, 'statuses' | 'status_reasons'>
): { id: string; label: string }[] => {
    const byReason = new Map<string, string[]>();
    settings.statuses.forEach((s) => {
        reasonsForStatus(settings, s.key)?.options.forEach((o) => {
            byReason.set(o, [...(byReason.get(o) ?? []), s.label]);
        });
    });
    return [...byReason.entries()].map(([reason, statuses]) => ({
        id: reason,
        label: `${reason} · ${statuses.join(', ')}`,
    }));
};

export interface JourneyStatusSettings {
    enabled: boolean;
    statuses: JourneyStatusDef[];
    default_status: string;
    status_on_pause: string | null;
    status_on_resume: string | null;
    auto_risk: JourneyAutoRisk;
    /** A learner the re-entry flow put on Re-entry goes back to the default status after its date. */
    reentry_auto_return: boolean;
    /** What each status keeps; null/absent = not set, nothing is enforced. */
    status_rules?: Record<string, JourneyStatusRule> | null;
    /** A pause longer than this many days sets status_on_long_break instead. Null = off. */
    long_break_days?: number | null;
    status_on_long_break?: string | null;
    /** Statuses the long-break rule moves; null/absent = plain break statuses (kind BREAK keeping content). */
    long_break_from?: string[] | null;
    /** Reasons staff choose from per status key (absent = free-text reason only). */
    status_reasons?: Record<string, JourneyStatusReasons> | null;
    /** The reason (from the target status's list) automatic changes store. */
    auto_reasons?: Partial<Record<JourneyAutoReasonTrigger, string>> | null;
    /** Where staff can move a learner next, per current status. A status not listed can move to any. */
    next_statuses?: Record<string, string[]> | null;
    /** Statuses that never ask for a next action date. */
    no_next_action_date?: string[] | null;
    /** Not saved (from the journey settings endpoint): Breaks and holds on for the institute. */
    breaks_enabled?: boolean;
    /** Not saved: true when the institute has ever saved this setting (on or off). */
    configured?: boolean;
    /** Reminder before a learner's return from a break (off by default). */
    return_reminder?: JourneyReturnReminder;
}

export interface JourneyReturnReminder {
    enabled: boolean;
    /** Remind this many days before the return date (1–30). */
    days_before: number;
    /** Fire the LEARNER_RETURN_REMINDER workflow (the institute's own workflow sends it). */
    notify_learner: boolean;
    /** One bell alert to admins listing who returns. */
    notify_staff: boolean;
}

export const RETURN_REMINDER_DEFAULTS: JourneyReturnReminder = {
    enabled: false,
    days_before: 2,
    notify_learner: true,
    notify_staff: true,
};

export const JOURNEY_STATUS_SETTING_KEY = 'JOURNEY_STATUS_SETTING';
export const JOURNEY_STATUS_SETTINGS_QUERY_KEY = 'journey-status-settings';
export const JOURNEY_STATUS_QUERY_KEY = 'journey-status';
const SAVE_SETTING_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

/** Same list the server falls back to (JourneyStatusConfig.defaultStatuses). */
export const DEFAULT_JOURNEY_STATUSES: JourneyStatusDef[] = [
    { key: 'learning', label: 'Learning', color: '#16a34a', kind: 'ACTIVE' }, // design-lint-ignore: user-editable status colour
    { key: 'break_plan', label: 'Break Plan', color: '#0ea5e9', kind: 'BREAK' }, // design-lint-ignore: user-editable status colour
    { key: 'temporary_break', label: 'Temporary Break', color: '#f59e0b', kind: 'BREAK' }, // design-lint-ignore: user-editable status colour
    { key: 'at_risk', label: 'At Risk', color: '#dc2626', kind: 'RISK' }, // design-lint-ignore: user-editable status colour
    { key: 'suspended', label: 'Suspended', color: '#6b7280', kind: 'STOPPED' }, // design-lint-ignore: user-editable status colour
    { key: 'journey_pause', label: 'Journey Pause', color: '#8b5cf6', kind: 'BREAK' }, // design-lint-ignore: user-editable status colour
    { key: 're_entry', label: 'Re-entry', color: '#14b8a6', kind: 'REENTRY' }, // design-lint-ignore: user-editable status colour
];

export const JOURNEY_STATUS_SETTINGS_DEFAULTS: JourneyStatusSettings = {
    enabled: false,
    statuses: DEFAULT_JOURNEY_STATUSES,
    default_status: 'learning',
    status_on_pause: 'temporary_break',
    status_on_resume: 'learning',
    auto_risk: {
        enabled: false,
        status: 'at_risk',
        missed_classes: 3,
        fee_overdue_days: 15,
        auto_return: true,
    },
    reentry_auto_return: true,
    status_rules: null,
    long_break_days: null,
    status_on_long_break: 'suspended',
};

/** "Temporary Break" → "temporary_break" (the server normalises keys the same way). */
export const toJourneyKey = (label: string): string =>
    label
        .trim()
        .toLowerCase()
        .replace(/[^a-z0-9]+/g, '_')
        .replace(/^_+|_+$/g, '')
        .slice(0, 64);

const withDefaults = (data?: Partial<JourneyStatusSettings> | null): JourneyStatusSettings => {
    const d = JOURNEY_STATUS_SETTINGS_DEFAULTS;
    const statuses = data?.statuses?.length ? data.statuses : d.statuses;
    return {
        ...d,
        ...(data ?? {}),
        statuses,
        auto_risk: { ...d.auto_risk, ...(data?.auto_risk ?? {}) },
        return_reminder: { ...RETURN_REMINDER_DEFAULTS, ...(data?.return_reminder ?? {}) },
    };
};

/** Throws on failure: the Settings page must show an error, not a false "off". */
export const fetchJourneyStatusSettingsStrict = async (): Promise<JourneyStatusSettings> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return JOURNEY_STATUS_SETTINGS_DEFAULTS;
    const res = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
        params: { instituteId, settingKey: JOURNEY_STATUS_SETTING_KEY },
    });
    const data = res.data?.data as Partial<JourneyStatusSettings> | undefined;
    return { ...withDefaults(data), configured: Boolean(data) };
};

/** Trimmed, blank and repeated reasons dropped, statuses with no reasons left out. */
const cleanStatusReasons = (
    reasons?: Record<string, JourneyStatusReasons> | null
): Record<string, JourneyStatusReasons> => {
    const out: Record<string, JourneyStatusReasons> = {};
    Object.entries(reasons ?? {}).forEach(([key, r]) => {
        const seen = new Set<string>();
        const options = (r?.options ?? [])
            .map((o) => o.trim().replace(/\s+/g, ' '))
            .filter((o) => o && !seen.has(o.toLowerCase()) && seen.add(o.toLowerCase()));
        if (options.length) out[key] = { options, required: Boolean(r.required) };
    });
    return out;
};

/** Only statuses that exist; a status with nothing chosen is left out (it can move to any). */
const cleanNextStatuses = (data: JourneyStatusSettings): Record<string, string[]> => {
    const keys = new Set(data.statuses.map((s) => s.key));
    return Object.fromEntries(
        Object.entries(data.next_statuses ?? {})
            .map(([from, to]) => [from, to.filter((k) => keys.has(k) && k !== from)] as const)
            .filter(([from, to]) => keys.has(from) && to.length > 0)
    );
};

/** Same rule as the server (JourneyStatusConfig.canMove): the same status is always allowed. */
export const canMoveJourneyStatus = (
    settings: Pick<JourneyStatusSettings, 'next_statuses'>,
    from: string,
    to: string
): boolean => {
    const next = settings.next_statuses?.[from];
    return from === to || !next || next.length === 0 || next.includes(to);
};

export interface FillJourneyReasonsResult {
    dry_run: boolean;
    filled: number;
    /** Per status key. */
    by_status: Record<string, number>;
}

/**
 * Gives stored statuses the reason from the list their written reason matches (imported cases,
 * changes made before the list). dryRun only counts. Uses the saved lists; sends nothing.
 */
export const fillJourneyReasons = async (dryRun: boolean): Promise<FillJourneyReasonsResult> => {
    const res = await authenticatedAxiosInstance.post(`${JOURNEY_STATUS_BASE}/fill-reasons`, null, {
        params: { instituteId: getCurrentInstituteId(), dryRun },
    });
    return res.data;
};

export const saveJourneyStatusSettings = async (data: JourneyStatusSettings): Promise<void> => {
    const instituteId = getCurrentInstituteId();
    await authenticatedAxiosInstance.post(
        SAVE_SETTING_URL,
        {
            setting_name: 'Journey status',
            setting_data: {
                enabled: data.enabled,
                statuses: data.statuses,
                default_status: data.default_status,
                status_on_pause: data.status_on_pause,
                status_on_resume: data.status_on_resume,
                auto_risk: data.auto_risk,
                reentry_auto_return: data.reentry_auto_return,
                return_reminder: data.return_reminder ?? RETURN_REMINDER_DEFAULTS,
                // Only saved once staff have set them: absent = old behaviour (nothing enforced).
                ...(data.status_rules ? { status_rules: data.status_rules } : {}),
                long_break_days: data.long_break_days ?? null,
                status_on_long_break: data.status_on_long_break ?? null,
                long_break_from: data.long_break_from ?? null,
                status_reasons: cleanStatusReasons(data.status_reasons),
                auto_reasons: data.auto_reasons ?? {},
                next_statuses: cleanNextStatuses(data),
                no_next_action_date: (data.no_next_action_date ?? []).filter((k) =>
                    data.statuses.some((s) => s.key === k)
                ),
            },
        },
        { params: { instituteId, settingKey: JOURNEY_STATUS_SETTING_KEY } }
    );
};

/**
 * The gate, read from the server (defaults and invalid entries already resolved there). Any
 * failure reads as "off", so a broken lookup never shows the feature.
 */
export const useJourneyStatusSettings = () => {
    const instituteId = getCurrentInstituteId() || '';
    const query = useQuery({
        queryKey: [JOURNEY_STATUS_SETTINGS_QUERY_KEY, 'gate', instituteId],
        queryFn: async (): Promise<JourneyStatusSettings> => {
            try {
                const res = await authenticatedAxiosInstance.get(JOURNEY_STATUS_SETTINGS, {
                    params: { instituteId },
                });
                return withDefaults(res.data);
            } catch {
                return JOURNEY_STATUS_SETTINGS_DEFAULTS;
            }
        },
        enabled: Boolean(instituteId),
        staleTime: 5 * 60_000,
    });
    const settings = query.data ?? JOURNEY_STATUS_SETTINGS_DEFAULTS;
    return { enabled: Boolean(query.data?.enabled), settings, isLoading: query.isLoading };
};

export const findJourneyStatus = (
    settings: JourneyStatusSettings,
    key?: string | null
): JourneyStatusDef | undefined => settings.statuses.find((s) => s.key === key);

// ── One learner ──────────────────────────────────────────────────────────────

export interface JourneyEnrolment {
    package_session_id: string;
    course_label: string | null;
    access_status: string;
    status_key: string;
    is_default: boolean;
    reason: string | null;
    /** The reason chosen from the status's list, if any. */
    reason_category?: string | null;
    next_action_date: string | null;
    since: string | null;
    source: string | null;
    updated_by_name: string | null;
    /** A running pause covers this batch (Breaks and holds). */
    on_pause?: boolean;
    /** This row is a temporary extra-class link, not an enrolment of its own. */
    extra_class?: boolean;
    /** The running break the journey status rules made for this batch, if any. */
    journey_break?: JourneyBreakSummary | null;
    /** A break set by staff covers this batch (its own settings apply; the rules add nothing). */
    staff_break?: boolean;
}

export interface JourneyBreakSummary {
    id: string;
    kind: 'HOLD' | 'PAUSE';
    stop_class_reminders: boolean;
    stop_fee_reminders: boolean;
    materials: JourneyContentAccess;
    recordings: JourneyContentAccess;
    stop_billing: boolean;
    starts_on: string | null;
}

export interface JourneyHistoryEntry {
    id: string;
    action_type: string;
    actor_name: string | null;
    title: string;
    description: string | null;
    created_at: string;
    from_status: string | null;
    to_status: string | null;
    reason: string | null;
    reason_category?: string | null;
    next_action_date: string | null;
    case_status: string | null;
    source: string;
    package_session_id: string | null;
}

export interface LearnerJourney {
    enabled: boolean;
    breaks_enabled?: boolean;
    enrolments: JourneyEnrolment[];
    history: JourneyHistoryEntry[];
}

export const useLearnerJourney = (userId: string, instituteId: string, enabled: boolean) =>
    useQuery({
        queryKey: [JOURNEY_STATUS_QUERY_KEY, 'learner', userId, instituteId],
        queryFn: async (): Promise<LearnerJourney> => {
            const res = await authenticatedAxiosInstance.get(JOURNEY_STATUS_FOR_LEARNER(userId), {
                params: { instituteId },
            });
            return res.data;
        },
        enabled: enabled && Boolean(userId) && Boolean(instituteId),
        staleTime: 30_000,
    });

export interface SetJourneyStatusRequest {
    /** Learner + batch pairs. A pair without a batch changes every current batch of that learner. */
    items?: { user_id: string; package_session_id?: string | null }[];
    /** Learners: every current batch, or only those in package_session_ids when given. */
    user_ids?: string[];
    package_session_ids?: string[];
    status_key: string;
    reason?: string | null;
    /** One of the status's reasons (status_reasons); required when its list says so. */
    reason_category?: string | null;
    next_action_date?: string | null;
}

export const setJourneyStatus = async (
    instituteId: string,
    body: SetJourneyStatusRequest
): Promise<{
    updated: number;
    rules?: Record<string, number>;
    /** Left as they were, per current status: it cannot move to the chosen one (next_statuses). */
    not_allowed?: Record<string, number>;
}> => {
    const res = await authenticatedAxiosInstance.post(JOURNEY_STATUS_SET, body, {
        params: { instituteId },
    });
    return res.data;
};

/** The first status of kind REENTRY: what the re-entry flow sets. */
export const findReentryStatus = (settings: JourneyStatusSettings): JourneyStatusDef | undefined =>
    settings.statuses.find((s) => s.kind === 'REENTRY');

export interface ReentryLink {
    package_session_id: string;
    from: string;
    to: string;
}

/** One live session: date (YYYY-MM-DD) and start time (HH:MM) in the institute's time zone. */
export interface ReentrySlot {
    date: string;
    start_time: string;
    duration_minutes: number;
}

export interface ReentryOneOnOne {
    teacher_user_id: string;
    title?: string | null;
    sessions: ReentrySlot[];
    /** Extra payment for the one-on-one class (only once the dues service is live). */
    payment?: { amount: number; due_date: string; note?: string | null } | null;
}

export interface ReentryAssessment extends ReentrySlot {
    teacher_user_id: string;
}

export interface StartReentryRequest {
    user_id: string;
    /** The enrolment the learner is coming back to. */
    package_session_id: string;
    reason: string;
    /** Sit in other ongoing batches for a while to catch up (each with its own dates). */
    extra_classes?: ReentryLink[];
    /** Older clients: a single extra class. */
    extra_class?: ReentryLink | null;
    /** Older clients: a bridge course as a batch link. Still accepted, no longer offered. */
    bridge_course?: ReentryLink | null;
    /** One-on-one bridge class(es) with a teacher. */
    one_on_one?: ReentryOneOnOne | null;
    /** Null = assessment skipped. */
    assessment?: ReentryAssessment | null;
    /** Back to the default status after this date. Default: the latest link last day / one-on-one date. */
    return_on?: string | null;
    /** Resume a running pause on that batch in the same step: fees and access restart. */
    resume_pause?: boolean;
}

export interface StartReentryResponse {
    status_key: string;
    return_on: string | null;
    reentry_id: string;
    links: { kind: 'EXTRA_CLASS' | 'BRIDGE_COURSE'; access_id: string; batch: string | null }[];
    sessions: {
        kind: 'ONE_ON_ONE' | 'ASSESSMENT';
        session_id: string;
        date: string;
        start_time: string;
        duration_minutes: number;
    }[];
    access_ids: string[];
    session_ids: string[];
    due_id: string | null;
    resumed_pauses: number;
}

/** Re-entry in one step: status, fees restart, extra classes, one-on-one, assessment. Sends no message. */
export const startReentry = async (
    instituteId: string,
    body: StartReentryRequest
): Promise<StartReentryResponse> => {
    const res = await authenticatedAxiosInstance.post(JOURNEY_STATUS_REENTRY, body, {
        params: { instituteId },
    });
    return res.data;
};

// ── Student list ─────────────────────────────────────────────────────────────

export interface JourneyListEntry {
    package_session_id: string;
    status_key: string;
    since: string | null;
    source: string | null;
    reason: string | null;
    reason_category?: string | null;
}

/** Statuses for the learners on the current page: one small query by their user ids. */
export const useJourneyStatusesForUsers = (userIds: string[], enabled: boolean) => {
    const instituteId = getCurrentInstituteId() || '';
    return useQuery({
        queryKey: [JOURNEY_STATUS_QUERY_KEY, 'users', instituteId, userIds],
        queryFn: async (): Promise<Record<string, JourneyListEntry[]>> => {
            const res = await authenticatedAxiosInstance.post(
                JOURNEY_STATUS_FOR_USERS,
                { user_ids: userIds },
                { params: { instituteId } }
            );
            return res.data?.statuses ?? {};
        },
        enabled: enabled && Boolean(instituteId) && userIds.length > 0,
        staleTime: 30_000,
    });
};

/** Current enrolments per status, for the filter chip. */
export const useJourneyStatusCounts = (enabled: boolean) => {
    const instituteId = getCurrentInstituteId() || '';
    return useQuery({
        queryKey: [JOURNEY_STATUS_QUERY_KEY, 'counts', instituteId],
        queryFn: async (): Promise<Record<string, number>> => {
            const res = await authenticatedAxiosInstance.get(JOURNEY_STATUS_COUNTS, {
                params: { instituteId },
            });
            return res.data?.counts ?? {};
        },
        enabled: enabled && Boolean(instituteId),
        staleTime: 60_000,
    });
};

/**
 * The one status the list shows for a learner: the filtered batch's when the list is filtered by
 * batch, else the most severe of their batches. `others` counts the rest, for the tooltip.
 */
export const pickListStatus = (
    entries: JourneyListEntry[] | undefined,
    settings: JourneyStatusSettings,
    filteredBatchIds?: string[]
): {
    entry: JourneyListEntry;
    def: JourneyStatusDef | undefined;
    all: JourneyListEntry[];
} | null => {
    if (!entries || entries.length === 0) return null;
    const scoped =
        filteredBatchIds && filteredBatchIds.length > 0
            ? entries.filter((e) => filteredBatchIds.includes(e.package_session_id))
            : entries;
    const pool = scoped.length > 0 ? scoped : entries;
    const rank = (e: JourneyListEntry) => {
        const kind = findJourneyStatus(settings, e.status_key)?.kind ?? 'ACTIVE';
        return JOURNEY_SEVERITY.indexOf(kind);
    };
    const entry = [...pool].sort((a, b) => rank(a) - rank(b))[0]!;
    return { entry, def: findJourneyStatus(settings, entry.status_key), all: entries };
};
