import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/** A signed-in person's own two-step sign-in settings. */
const SELF_BASE = `${BASE_URL}/auth-service/v1/second-step`;
/** Platform staff only; the server checks. */
const STAFF_BASE = `${BASE_URL}/auth-service/super-admin/v1`;

export interface RememberedDevice {
    id: string;
    label: string | null;
    created_at: string | null;
    last_used_at: string | null;
    expires_at: string | null;
}

export interface SecondStepStatus {
    totp_enrolled: boolean;
    recovery_codes_left: number;
    devices: RememberedDevice[];
}

export interface TotpSetup {
    otpauth_url: string;
    secret: string;
}

export const getSecondStepStatus = async (): Promise<SecondStepStatus> => {
    const { data } = await authenticatedAxiosInstance.get<SecondStepStatus>(`${SELF_BASE}/status`);
    return {
        totp_enrolled: !!data?.totp_enrolled,
        recovery_codes_left: Number(data?.recovery_codes_left ?? 0),
        devices: Array.isArray(data?.devices) ? data.devices : [],
    };
};

export const startTotpSetup = async (): Promise<TotpSetup> =>
    (await authenticatedAxiosInstance.post<TotpSetup>(`${SELF_BASE}/totp/setup`)).data;

export const confirmTotp = async (code: string): Promise<void> => {
    await authenticatedAxiosInstance.post(`${SELF_BASE}/totp/confirm`, { code });
};

export const removeTotp = async (): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${SELF_BASE}/totp`);
};

export const makeRecoveryCodes = async (): Promise<string[]> => {
    const { data } = await authenticatedAxiosInstance.post<{ codes?: string[] }>(
        `${SELF_BASE}/recovery-codes`
    );
    return Array.isArray(data?.codes) ? data.codes : [];
};

export const forgetDevice = async (id: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${SELF_BASE}/devices/${encodeURIComponent(id)}`);
};

export const forgetAllDevices = async (): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${SELF_BASE}/devices`);
};

// ------------------------------------------------------------------ platform staff ---

/**
 * Whether the signed-in person is platform staff: a staff-only list answers them and
 * refuses everyone else. Used only to decide whether to show the staff actions.
 */
export const probePlatformStaff = async (): Promise<boolean> => {
    try {
        await authenticatedAxiosInstance.get(`${STAFF_BASE}/panel/releases`);
        return true;
    } catch {
        return false;
    }
};

export const resetUserSecondStep = async (userId: string, reason: string): Promise<void> => {
    await authenticatedAxiosInstance.post(
        `${STAFF_BASE}/users/${encodeURIComponent(userId)}/second-step/reset`,
        { reason }
    );
};

export const MAX_PAUSE_HOURS = 72;

export const pauseInstituteSecondStep = async (
    instituteId: string,
    until: Date,
    reason: string
): Promise<void> => {
    await authenticatedAxiosInstance.put(
        `${STAFF_BASE}/institutes/${encodeURIComponent(instituteId)}/second-step-pause`,
        { until: until.toISOString(), reason }
    );
};

export const endInstituteSecondStepPause = async (
    instituteId: string,
    reason: string
): Promise<void> => {
    await authenticatedAxiosInstance.delete(
        `${STAFF_BASE}/institutes/${encodeURIComponent(instituteId)}/second-step-pause`,
        { data: { reason } }
    );
};

/** The latest allowed end of a pause, from now. */
export const latestPauseEnd = (now: Date = new Date()): Date =>
    new Date(now.getTime() + MAX_PAUSE_HOURS * 60 * 60 * 1000);
