/**
 * Settings → Push notifications. Backend: notification_service `firebase_notifications/rules`.
 * The list of pushes comes from there, so a new one shows up without a release of this site.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export interface PushUseCase {
    key: string;
    audience: 'LEARNER' | 'STAFF';
    group: string;
    on: boolean;
    default_on: boolean;
    ignores_quiet_hours: boolean;
}

export interface PushSettings {
    /** false: nothing saved yet, every push goes out and these values are only a suggestion. */
    saved: boolean;
    /** Whether the institute can send push at all. */
    ready: boolean;
    enabled: boolean;
    quiet_enabled: boolean;
    /** HH:mm in `timezone`. */
    quiet_start: string;
    quiet_end: string;
    timezone: string;
    use_cases: PushUseCase[];
}

export type PushTestOutcome = 'SENT' | 'NO_KEY' | 'NO_DEVICE' | 'FAILED';

const url = () =>
    `${BASE_URL}/notification-service/v1/push-settings/institute/${getCurrentInstituteId()}`;

export const pushSettingsKeys = {
    settings: () => ['push-settings', getCurrentInstituteId()] as const,
    ready: () => ['push-settings-ready', getCurrentInstituteId()] as const,
};

export const fetchPushSettings = async () =>
    (await authenticatedAxiosInstance.get<PushSettings>(url())).data;

export const fetchPushReady = async () =>
    (await authenticatedAxiosInstance.get<{ ready: boolean }>(`${url()}/ready`)).data.ready;

export const savePushSettings = async (s: PushSettings) =>
    (
        await authenticatedAxiosInstance.post<PushSettings>(url(), {
            enabled: s.enabled,
            quiet_enabled: s.quiet_enabled,
            quiet_start: s.quiet_start,
            quiet_end: s.quiet_end,
            timezone: s.timezone,
            switches: Object.fromEntries(s.use_cases.map((u) => [u.key, u.on])),
        })
    ).data;

export const sendTestPush = async () =>
    (await authenticatedAxiosInstance.post<{ outcome: PushTestOutcome }>(`${url()}/test`)).data
        .outcome;
