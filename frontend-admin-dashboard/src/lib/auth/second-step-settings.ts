import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import {
    kindOfRefusal,
    SECOND_STEP_METHODS,
    SignInStepError,
    type SecondStepChannel,
    type SecondStepMethod,
} from '@/lib/auth/sign-in-step';

/** A signed-in person's own two-step sign-in settings. */
const SELF_BASE = `${BASE_URL}/auth-service/v1/second-step`;
/** Platform staff only; the server checks. */
const STAFF_BASE = `${BASE_URL}/auth-service/super-admin/v1`;

export type SecondStepMode = 'OFF' | 'LOG' | 'ENFORCE';

/** GET /second-step/status. */
export interface SecondStepStatus {
    /** The server's switch. OFF: nothing about the step is shown anywhere. */
    mode: SecondStepMode;
    /** True for staff (the only people ever asked). */
    applies: boolean;
    totp_enabled: boolean;
    recovery_codes_left: number;
    /** How many remembered devices; the list is GET /second-step/devices. */
    remembered_devices: number;
    /** The ways this person can prove a change (and meet the step), server order. */
    methods: SecondStepMethod[];
    email_hint: string | null;
    phone_hint: string | null;
    /** When the step starts for everyone it applies to (ISO instant); kept after that moment. */
    enforce_from: string | null;
    /** The address now on the account has been proved with a code. */
    email_confirmed: boolean;
    /** The same for the phone number (a WhatsApp code). */
    phone_confirmed: boolean;
    /** False when the server knows that mail to the address does not go out. */
    email_takes_mail: boolean;
    /** Whether this server says if an address is confirmed; without it no notice shows. */
    reports_confirmation: boolean;
}

/** GET /second-step/devices rows. */
export interface RememberedDevice {
    id: string;
    label: string | null;
    created_at: string | null;
    expires_at: string | null;
    last_used_at: string | null;
}

/** POST /second-step/totp/setup. The secret is shown once. */
export interface TotpSetup {
    secret: string;
    otpauth_uri: string;
    /** Seconds the set-up stays open. */
    expires_in: number | null;
}

/** A fresh code proving a change to one's own settings. */
export interface SecondStepProof {
    method: SecondStepMethod;
    code: string;
}

const MODES: readonly SecondStepMode[] = ['OFF', 'LOG', 'ENFORCE'];

const text = (value: unknown): string | null => (typeof value === 'string' && value ? value : null);

const instant = (value: unknown): string | null =>
    typeof value === 'string' && !Number.isNaN(Date.parse(value)) ? value : null;

/** Reads the status answer; anything unexpected reads as OFF, so nothing shows. */
export function readSecondStepStatus(data: unknown): SecondStepStatus {
    const body = (data && typeof data === 'object' ? data : {}) as Record<string, unknown>;
    const mode = MODES.includes(body.mode as SecondStepMode)
        ? (body.mode as SecondStepMode)
        : 'OFF';
    const methods = Array.isArray(body.methods)
        ? (body.methods.filter((m) =>
              (SECOND_STEP_METHODS as readonly unknown[]).includes(m)
          ) as SecondStepMethod[])
        : [];
    return {
        mode,
        applies: body.applies === true,
        totp_enabled: body.totp_enabled === true,
        recovery_codes_left: Number(body.recovery_codes_left ?? 0) || 0,
        remembered_devices: Number(body.remembered_devices ?? 0) || 0,
        methods,
        email_hint: text(body.email_hint),
        phone_hint: text(body.phone_hint),
        enforce_from: instant(body.enforce_from),
        email_confirmed: body.email_confirmed === true,
        phone_confirmed: body.phone_confirmed === true,
        email_takes_mail: body.email_takes_mail !== false,
        reports_confirmation:
            typeof body.email_confirmed === 'boolean' || typeof body.phone_confirmed === 'boolean',
    };
}

/** The profile panel shows only while the server has the step on (LOG or ENFORCE) for this person. */
export const showSignInSecurity = (status: SecondStepStatus | null | undefined): boolean =>
    !!status && status.mode !== 'OFF' && status.applies;

/** Platform staff tools show only while the server has the step on. */
export const showSecondStepStaffTools = (status: SecondStepStatus | null | undefined): boolean =>
    !!status && status.mode !== 'OFF';

/** An axios failure from these routes, as a SignInStepError (its `code` decides the kind). */
export function settingsError(failure: unknown): SignInStepError {
    const response = (failure as { response?: { status?: number; data?: unknown } })?.response;
    if (!response) return new SignInStepError('NETWORK');
    const body = response.data as Record<string, unknown> | null | undefined;
    return new SignInStepError(kindOfRefusal(body?.code, response.status ?? 0));
}

const call = async <T>(run: () => Promise<T>): Promise<T> => {
    try {
        return await run();
    } catch (failure) {
        throw settingsError(failure);
    }
};

export const getSecondStepStatus = async (): Promise<SecondStepStatus> => {
    const { data } = await authenticatedAxiosInstance.get(`${SELF_BASE}/status`);
    return readSecondStepStatus(data);
};

export const getRememberedDevices = async (): Promise<RememberedDevice[]> => {
    const { data } = await authenticatedAxiosInstance.get(`${SELF_BASE}/devices`);
    return Array.isArray(data)
        ? data
              .filter((row) => row && typeof row.id === 'string')
              .map((row) => ({
                  id: row.id,
                  label: text(row.label),
                  created_at: text(row.created_at),
                  expires_at: text(row.expires_at),
                  last_used_at: text(row.last_used_at),
              }))
        : [];
};

/** Sends a code to one's own email or WhatsApp, to prove a change. WhatsApp needs an institute. */
export const sendOwnCode = (channel: SecondStepChannel, instituteId?: string | null) =>
    call(async () => {
        const { data } = await authenticatedAxiosInstance.post(`${SELF_BASE}/code`, {
            channel,
            ...(instituteId ? { institute_id: instituteId } : {}),
        });
        return { sent: data?.sent === true, channel: (text(data?.channel) ?? channel) as string };
    });

/** Proves that codes reach the address on the account, with a code sent by sendOwnCode. */
export const confirmSecondStepAddress = (method: SecondStepChannel, code: string) =>
    call(async () => {
        const { data } = await authenticatedAxiosInstance.post(`${SELF_BASE}/confirm`, {
            method,
            code,
        });
        return {
            confirmed: data?.confirmed === true,
            method: (text(data?.method) ?? method) as string,
        };
    });

export const startTotpSetup = (proof: SecondStepProof) =>
    call(async (): Promise<TotpSetup> => {
        const { data } = await authenticatedAxiosInstance.post(`${SELF_BASE}/totp/setup`, proof);
        const expiresIn = Number(data?.expires_in);
        return {
            secret: String(data?.secret ?? ''),
            otpauth_uri: String(data?.otpauth_uri ?? ''),
            expires_in: Number.isFinite(expiresIn) ? expiresIn : null,
        };
    });

/** Finishes set-up with a code from the app. New recovery codes come back when there were none. */
export const confirmTotp = (code: string) =>
    call(async () => {
        const { data } = await authenticatedAxiosInstance.post(`${SELF_BASE}/totp/confirm`, {
            code,
        });
        return {
            totp_enabled: data?.totp_enabled === true,
            recovery_codes: Array.isArray(data?.recovery_codes)
                ? (data.recovery_codes as string[])
                : null,
        };
    });

export const removeTotp = (proof: SecondStepProof) =>
    call(async () => {
        await authenticatedAxiosInstance.delete(`${SELF_BASE}/totp`, { data: proof });
    });

/** New recovery codes; the old ones stop working. */
export const makeRecoveryCodes = (proof: SecondStepProof) =>
    call(async (): Promise<string[]> => {
        const { data } = await authenticatedAxiosInstance.post(
            `${SELF_BASE}/recovery-codes`,
            proof
        );
        return Array.isArray(data?.recovery_codes) ? data.recovery_codes : [];
    });

/** Returns how many were forgotten. */
export const forgetDevice = async (id: string): Promise<number> => {
    const { data } = await authenticatedAxiosInstance.delete(
        `${SELF_BASE}/devices/${encodeURIComponent(id)}`
    );
    return Number(data?.forgotten ?? 0) || 0;
};

export const forgetAllDevices = async (): Promise<number> => {
    const { data } = await authenticatedAxiosInstance.delete(`${SELF_BASE}/devices`);
    return Number(data?.forgotten ?? 0) || 0;
};

// ------------------------------------------------------------------ platform staff ---

/**
 * Whether the signed-in person is platform staff: a staff-only list answers them and
 * refuses everyone else. Used only to decide whether to show the staff actions.
 */
export const probePlatformStaff = async (): Promise<boolean> => {
    try {
        await authenticatedAxiosInstance.get(`${STAFF_BASE}/support-sign-ins?limit=1`);
        return true;
    } catch {
        return false;
    }
};

/** The server asks for a reason of 5 to 500 characters for a reset or a pause. */
export { REASON_MIN, REASON_MAX, reasonIsValid } from '@/lib/auth/sign-in-step';

/** Clears the person's authenticator, recovery codes and remembered devices. Not for oneself. */
export const resetUserSecondStep = async (
    userId: string,
    reason: string
): Promise<{ user_id: string; devices_forgotten: number }> => {
    const { data } = await authenticatedAxiosInstance.post(
        `${STAFF_BASE}/users/${encodeURIComponent(userId)}/second-step/reset`,
        { reason }
    );
    return {
        user_id: String(data?.user_id ?? userId),
        devices_forgotten: Number(data?.devices_forgotten ?? 0) || 0,
    };
};

export const MAX_PAUSE_HOURS = 72;

export const pauseInstituteSecondStep = async (
    instituteId: string,
    until: Date,
    reason: string
): Promise<{ institute_id: string; paused_until: string | null }> => {
    const { data } = await authenticatedAxiosInstance.put(
        `${STAFF_BASE}/institutes/${encodeURIComponent(instituteId)}/second-step-pause`,
        { until: until.toISOString(), reason }
    );
    return {
        institute_id: String(data?.institute_id ?? instituteId),
        paused_until: text(data?.paused_until),
    };
};

export interface SecondStepPauseState {
    paused: boolean;
    /** When the pause ends (ISO instant). */
    until: string | null;
    reason: string | null;
}

/** The institute's pause now; one whose time has passed reads as not paused. */
export const getInstituteSecondStepPause = async (
    instituteId: string
): Promise<SecondStepPauseState> => {
    const { data } = await authenticatedAxiosInstance.get(
        `${STAFF_BASE}/institutes/${encodeURIComponent(instituteId)}/second-step-pause`
    );
    return {
        paused: data?.paused === true,
        until: instant(data?.until),
        reason: text(data?.reason),
    };
};

/** Ends a pause. `was_paused` is false when there was none. */
export const endInstituteSecondStepPause = async (
    instituteId: string,
    reason: string
): Promise<{ institute_id: string; was_paused: boolean }> => {
    const { data } = await authenticatedAxiosInstance.delete(
        `${STAFF_BASE}/institutes/${encodeURIComponent(instituteId)}/second-step-pause`,
        { data: reason.trim() ? { reason } : {} }
    );
    return {
        institute_id: String(data?.institute_id ?? instituteId),
        was_paused: data?.was_paused === true,
    };
};

/** The latest allowed end of a pause, from now. */
export const latestPauseEnd = (now: Date = new Date()): Date =>
    new Date(now.getTime() + MAX_PAUSE_HOURS * 60 * 60 * 1000);

// ------------------------------------------------------------------ support sign-ins ---

/** One support sign-in, as recorded. */
export interface SupportSignIn {
    id: string | null;
    created_at: string | null;
    dev_email: string | null;
    /** The account that was opened. */
    user_id: string | null;
    username: string | null;
    full_name: string | null;
    institute_id: string | null;
    route: string | null;
    reason: string | null;
    ip: string | null;
    user_agent: string | null;
    /** STARTED, SIGNED_IN or NOT_FINISHED. */
    outcome: string | null;
    pass_id: string | null;
}

/** A pass that is still open. */
export interface SupportPass {
    id: string;
    dev_email: string | null;
    created_at: string | null;
    expires_at: string | null;
    /** How many accounts the pass may open. */
    accounts: number | null;
    accounts_used: number | null;
    /** False once its e-mail has left the support list: the pass no longer opens anything. */
    listed: boolean;
}

/**
 * The rows of a list answer, which come under a name. Anything else is a failure, so it never
 * reads as an empty list.
 */
const rowsOf = (data: unknown, name: string): Record<string, unknown>[] => {
    const rows = data && typeof data === 'object' ? (data as Record<string, unknown>)[name] : null;
    if (!Array.isArray(rows)) throw new Error('The list could not be read');
    return rows.filter((row) => row && typeof row === 'object');
};

const count = (value: unknown): number | null => (typeof value === 'number' ? value : null);

/** Newest first. Without an institute, every institute. */
export const getSupportSignIns = async (options: {
    instituteId?: string | null;
    limit: number;
}): Promise<SupportSignIn[]> => {
    const { data } = await authenticatedAxiosInstance.get(`${STAFF_BASE}/support-sign-ins`, {
        params: {
            limit: options.limit,
            ...(options.instituteId ? { institute_id: options.instituteId } : {}),
        },
    });
    return rowsOf(data, 'sign_ins').map((row) => ({
        id: text(row.id),
        created_at: instant(row.created_at),
        dev_email: text(row.dev_email),
        user_id: text(row.user_id),
        username: text(row.username),
        full_name: text(row.full_name),
        institute_id: text(row.institute_id),
        route: text(row.route),
        reason: text(row.reason),
        ip: text(row.ip),
        user_agent: text(row.user_agent),
        outcome: text(row.outcome),
        pass_id: text(row.pass_id),
    }));
};

export const getSupportPasses = async (): Promise<SupportPass[]> => {
    const { data } = await authenticatedAxiosInstance.get(`${STAFF_BASE}/support-passes`);
    return rowsOf(data, 'passes').map((row) => {
        const id = text(row.id);
        // A pass that cannot be ended must not look as if it could.
        if (!id) throw new Error('The list could not be read');
        return {
            id,
            dev_email: text(row.dev_email),
            created_at: instant(row.created_at),
            expires_at: instant(row.expires_at),
            accounts: count(row.accounts),
            accounts_used: count(row.accounts_used),
            listed: row.listed !== false,
        };
    });
};

/** Ends a pass and, if asked, the logins it opened. Gives how many logins were ended. */
export const endSupportPass = async (
    passId: string,
    reason: string,
    endLogins: boolean
): Promise<number> => {
    const { data } = await authenticatedAxiosInstance.post(
        `${STAFF_BASE}/support-passes/${encodeURIComponent(passId)}/revoke`,
        { reason, end_logins: endLogins }
    );
    return Number(data?.logins_ended ?? 0) || 0;
};
