import { z } from 'zod';
import { BACKEND_BASE_URL } from '@/config/baseUrl';

/**
 * Two-step sign-in, client side.
 *
 * Every sign-in request says this build can finish a second step, so auth-service may answer a
 * password (or social) sign-in with a challenge instead of tokens. Until the server asks, the
 * answer is the usual tokens and nothing here shows.
 *
 * No axios here: the classroom phone page uses this file and keeps its bundle small. The axios
 * requests carry only the remembered-device header (client-renews.ts).
 */
export const SIGN_IN_STEP_HEADER = 'X-Client-Sign-In-Step';

/** The server reads a remembered device from this header (never from the body). */
export const SIGN_IN_DEVICE_HEADER = 'X-Sign-In-Device';

/**
 * Headers for a sign-in whose screen can show the second step: the step marker, and the
 * remembered-device mark when there is one. Only add these where a challenge answer is handled.
 */
export const signInStepHeaders = (): Record<string, string> => ({
    [SIGN_IN_STEP_HEADER]: '1',
    ...signInDeviceHeaders(),
});

/**
 * The remembered-device mark alone. Safe on any auth request: a remembered device lets the
 * sign-in through without a challenge, and without the step marker the server never answers
 * with one.
 */
export const signInDeviceHeaders = (): Record<string, string> => {
    const trust = getDeviceTrust();
    return trust ? { [SIGN_IN_DEVICE_HEADER]: trust } : {};
};

export const SECOND_STEP_METHODS = ['EMAIL', 'WHATSAPP', 'TOTP', 'RECOVERY'] as const;
export type SecondStepMethod = (typeof SECOND_STEP_METHODS)[number];
export type SecondStepChannel = Extract<SecondStepMethod, 'EMAIL' | 'WHATSAPP'>;

const isMethod = (value: unknown): value is SecondStepMethod =>
    typeof value === 'string' && (SECOND_STEP_METHODS as readonly string[]).includes(value);

export const secondStepChallengeSchema = z.object({
    second_step_required: z.literal(true),
    challenge: z.string().min(1),
    methods: z
        .array(z.string())
        .nullish()
        .transform((list) => (list ?? []).filter(isMethod)),
    email_hint: z.string().nullish(),
    phone_hint: z.string().nullish(),
    expires_in: z.number().nullish(),
    /** True when the support team may meet this step with a code to their own e-mail. */
    support_sign_in: z.boolean().nullish(),
});
export type SecondStepChallenge = z.infer<typeof secondStepChallengeSchema>;

/** What a support sign-in opened. `value` comes only with a new pass. Never blocks the tokens. */
const supportPassSchema = z
    .object({
        value: z.string().nullish(),
        expires_in: z.number(),
        accounts_left: z.number(),
        accounts: z.number(),
    })
    .nullish()
    .catch(null);

export const signInTokensSchema = z
    .object({
        accessToken: z.string(),
        refreshToken: z.string(),
        /** Sent once, after a passed step with remember_device. */
        device_trust: z.string().nullish(),
        support_pass: supportPassSchema,
    })
    .passthrough();
export type SignInTokens = z.infer<typeof signInTokensSchema>;

/** What a sign-in may answer: the tokens, or a request for the second step. */
export const signInAnswerSchema = z.union([secondStepChallengeSchema, signInTokensSchema]);
export type SignInAnswer = z.infer<typeof signInAnswerSchema>;

export const isSecondStepChallenge = (answer: unknown): answer is SecondStepChallenge =>
    secondStepChallengeSchema.safeParse(answer).success;

/**
 * Reads a sign-in answer. A challenge comes back parsed; anything else is returned as it came,
 * so the token path keeps its old behaviour exactly.
 */
export function parseSignInAnswer<T>(body: T): SecondStepChallenge | T {
    const parsed = secondStepChallengeSchema.safeParse(body);
    return parsed.success ? parsed.data : body;
}

// ---------------------------------------------------------------- remembered device ---

export const DEVICE_TRUST_PREFIX = 'vac_device_trust_';

const deviceTrustKey = (): string =>
    `${DEVICE_TRUST_PREFIX}${typeof window === 'undefined' ? '' : window.location.host}`;

export function getDeviceTrust(): string | null {
    try {
        return localStorage.getItem(deviceTrustKey());
    } catch {
        return null;
    }
}

export function setDeviceTrust(value: string | null | undefined): void {
    try {
        if (value) localStorage.setItem(deviceTrustKey(), value);
    } catch {
        /* private mode: the device is simply not remembered */
    }
}

export function clearDeviceTrust(): void {
    try {
        localStorage.removeItem(deviceTrustKey());
    } catch {
        /* nothing stored */
    }
}

// ----------------------------------------------------------------------- requests ---

/**
 * The `code` field of a refusal from the second-step routes ({code, message}). Other failures
 * (validation, server errors) carry no code and read as FAILED.
 */
export const SIGN_IN_STEP_CODES = {
    WRONG_CODE: 'SIGN_IN_STEP_WRONG_CODE',
    INVALID_CHALLENGE: 'SIGN_IN_STEP_INVALID_CHALLENGE',
    TOO_MANY_SENDS: 'SIGN_IN_STEP_TOO_MANY_SENDS',
    HELD: 'SIGN_IN_STEP_HELD',
    METHOD_UNAVAILABLE: 'SIGN_IN_STEP_METHOD_UNAVAILABLE',
    CANNOT_DELIVER: 'SIGN_IN_STEP_CANNOT_DELIVER',
    NOT_SENT: 'SIGN_IN_STEP_NOT_SENT',
    FRESH_CODE_REQUIRED: 'SIGN_IN_STEP_FRESH_CODE_REQUIRED',
    UNSUPPORTED_CLIENT: 'SIGN_IN_STEP_UNSUPPORTED_CLIENT',
    SUPPORT_DETAILS: 'SIGN_IN_STEP_SUPPORT_DETAILS',
    SUPPORT_REFUSED: 'SIGN_IN_STEP_SUPPORT_REFUSED',
    SUPPORT_PASS_ENDED: 'SIGN_IN_STEP_SUPPORT_PASS_ENDED',
    SUPPORT_PASS_FULL: 'SIGN_IN_STEP_SUPPORT_PASS_FULL',
} as const;

export const UNSUPPORTED_CLIENT_CODE = SIGN_IN_STEP_CODES.UNSUPPORTED_CLIENT;

export type SignInStepErrorKind =
    /** The code was not right; the challenge is still open. */
    | 'WRONG_CODE'
    /** The challenge is used, timed out, or had too many wrong codes: sign in again. */
    | 'EXPIRED'
    /** A new code was asked for too soon, or too many were sent. */
    | 'TOO_SOON'
    /** The account is held after too many wrong codes. */
    | 'HELD'
    /** That way is not available, or (email / WhatsApp) no code was sent for it yet. */
    | 'METHOD_UNAVAILABLE'
    /** No code can reach the person that way: the address does not take mail, or WhatsApp is not set up. */
    | 'CANNOT_DELIVER'
    /** The code did not go out this time; asking again may work. */
    | 'NOT_SENT'
    /** A settings change needs a fresh code, and the one given was not right. */
    | 'FRESH_CODE_REQUIRED'
    | 'UNSUPPORTED_CLIENT'
    /** The code was right, but the account is signed in on too many devices: no tokens yet. */
    | 'SESSION_LIMIT'
    /** Support sign-in: the e-mail or the reason is not in the form the server takes. */
    | 'SUPPORT_DETAILS'
    /** Support sign-in cannot open this account. */
    | 'SUPPORT_REFUSED'
    /** The support pass is over; a new code opens another. */
    | 'SUPPORT_PASS_ENDED'
    /** Every account of the support pass is used; those accounts still open. */
    | 'SUPPORT_PASS_FULL'
    | 'NETWORK'
    | 'FAILED';

export class SignInStepError extends Error {
    constructor(
        public readonly kind: SignInStepErrorKind,
        /** Seconds to wait, when the server sent a Retry-After header. */
        public readonly retryAfter: number | null = null,
        /** The active sessions, for SESSION_LIMIT. */
        public readonly activeSessions: unknown[] = []
    ) {
        super(kind);
        this.name = 'SignInStepError';
    }
}

type ErrorBody = Record<string, unknown> | null;

export const bodyMentionsUnsupportedClient = (body: unknown): boolean => {
    if (!body) return false;
    try {
        return (typeof body === 'string' ? body : JSON.stringify(body)).includes(
            UNSUPPORTED_CLIENT_CODE
        );
    } catch {
        return false;
    }
};

const retryAfterOf = (response: Response): number | null => {
    const header = response.headers.get('Retry-After');
    const seconds = header ? Number(header) : NaN;
    return Number.isFinite(seconds) && seconds > 0 ? seconds : null;
};

async function readBody(response: Response): Promise<ErrorBody> {
    try {
        const text = await response.text();
        if (!text) return null;
        const parsed: unknown = JSON.parse(text);
        return parsed && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : null;
    } catch {
        return null;
    }
}

/** The kind of a refusal, from its `code`. Without a code only a 429 says anything. */
export function kindOfRefusal(code: unknown, status: number): SignInStepErrorKind {
    switch (code) {
        case SIGN_IN_STEP_CODES.WRONG_CODE:
            return 'WRONG_CODE';
        case SIGN_IN_STEP_CODES.INVALID_CHALLENGE:
            return 'EXPIRED';
        case SIGN_IN_STEP_CODES.TOO_MANY_SENDS:
            return 'TOO_SOON';
        case SIGN_IN_STEP_CODES.HELD:
            return 'HELD';
        case SIGN_IN_STEP_CODES.METHOD_UNAVAILABLE:
            return 'METHOD_UNAVAILABLE';
        case SIGN_IN_STEP_CODES.CANNOT_DELIVER:
            return 'CANNOT_DELIVER';
        case SIGN_IN_STEP_CODES.NOT_SENT:
            return 'NOT_SENT';
        case SIGN_IN_STEP_CODES.FRESH_CODE_REQUIRED:
            return 'FRESH_CODE_REQUIRED';
        case SIGN_IN_STEP_CODES.UNSUPPORTED_CLIENT:
            return 'UNSUPPORTED_CLIENT';
        case SIGN_IN_STEP_CODES.SUPPORT_DETAILS:
            return 'SUPPORT_DETAILS';
        case SIGN_IN_STEP_CODES.SUPPORT_REFUSED:
            return 'SUPPORT_REFUSED';
        case SIGN_IN_STEP_CODES.SUPPORT_PASS_ENDED:
            return 'SUPPORT_PASS_ENDED';
        case SIGN_IN_STEP_CODES.SUPPORT_PASS_FULL:
            return 'SUPPORT_PASS_FULL';
        default:
            return status === 429 ? 'HELD' : 'FAILED';
    }
}

export function errorFromResponse(response: Response, body: ErrorBody): SignInStepError {
    return new SignInStepError(kindOfRefusal(body?.code, response.status), retryAfterOf(response));
}

const STEP_BASE = '/auth-service/v1/sign-in-step';

async function post(path: string, body: unknown, baseUrl: string): Promise<Response> {
    try {
        return await fetch(`${baseUrl}${path}`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json', ...signInStepHeaders() },
            body: JSON.stringify(body),
            cache: 'no-store',
        });
    } catch {
        throw new SignInStepError('NETWORK');
    }
}

/** What /send answers: where the code went, and when another may be asked for. */
export interface SentCode {
    channel: SecondStepChannel;
    /** Seconds before another code may be asked for. */
    resendAfter: number | null;
    emailHint: string | null;
    phoneHint: string | null;
}

/**
 * Sends (or sends again) an email or WhatsApp code for the challenge. The sign-in answer never
 * sends one by itself: a code by email or WhatsApp must be asked for before it can be verified.
 */
export async function sendSignInCode(
    challenge: string,
    channel: SecondStepChannel,
    baseUrl: string = BACKEND_BASE_URL
): Promise<SentCode> {
    const response = await post(`${STEP_BASE}/send`, { challenge, channel }, baseUrl);
    const body = await readBody(response);
    if (!response.ok) throw errorFromResponse(response, body);
    const resendAfter = Number(body?.resend_after);
    const text = (value: unknown) => (typeof value === 'string' && value ? value : null);
    return {
        channel: body?.channel === 'WHATSAPP' || body?.channel === 'EMAIL' ? body.channel : channel,
        resendAfter: Number.isFinite(resendAfter) && resendAfter > 0 ? resendAfter : null,
        emailHint: text(body?.email_hint),
        phoneHint: text(body?.phone_hint),
    };
}

export interface VerifySignInStep {
    challenge: string;
    method: SecondStepMethod;
    code: string;
    rememberDevice: boolean;
}

/** A short name for this browser, shown in the remembered-devices list ("Chrome on Windows"). */
export function deviceLabel(userAgent: string = globalThis.navigator?.userAgent ?? ''): string {
    const browser = /Edg\//.test(userAgent)
        ? 'Edge'
        : /OPR\//.test(userAgent)
          ? 'Opera'
          : /Firefox\//.test(userAgent)
            ? 'Firefox'
            : /Chrome\//.test(userAgent)
              ? 'Chrome'
              : /Safari\//.test(userAgent)
                ? 'Safari'
                : 'Browser';
    const system = /Android/.test(userAgent)
        ? 'Android'
        : /iPhone|iPad|iPod/.test(userAgent)
          ? 'iOS'
          : /Windows/.test(userAgent)
            ? 'Windows'
            : /Mac OS X|Macintosh/.test(userAgent)
              ? 'macOS'
              : /CrOS/.test(userAgent)
                ? 'ChromeOS'
                : /Linux/.test(userAgent)
                  ? 'Linux'
                  : null;
    return system ? `${browser} on ${system}` : browser;
}

/** Finishes the sign-in. Returns the usual tokens and keeps the remembered-device mark. */
export async function verifySignInStep(
    request: VerifySignInStep,
    baseUrl: string = BACKEND_BASE_URL
): Promise<SignInTokens> {
    const response = await post(
        `${STEP_BASE}/verify`,
        {
            challenge: request.challenge,
            method: request.method,
            code: request.code,
            remember_device: request.rememberDevice,
            ...(request.rememberDevice ? { device_label: deviceLabel() } : {}),
        },
        baseUrl
    );
    const body = await readBody(response);
    if (!response.ok) throw errorFromResponse(response, body);
    if (body?.session_limit_exceeded === true) {
        const sessions = Array.isArray(body.active_sessions) ? body.active_sessions : [];
        throw new SignInStepError('SESSION_LIMIT', null, sessions);
    }
    const tokens = signInTokensSchema.safeParse(body);
    if (!tokens.success) throw new SignInStepError('FAILED');
    setDeviceTrust(tokens.data.device_trust);
    return tokens.data;
}

// --------------------------------------------------------------------- support sign-in ---

/** The server asks for a reason of 5 to 500 characters. */
export const REASON_MIN = 5;
export const REASON_MAX = 500;
export const reasonIsValid = (reason: string): boolean => {
    const trimmed = reason.trim();
    return trimmed.length >= REASON_MIN && reason.length <= REASON_MAX;
};

/** Used when the server does not say how long to wait before another support code. */
export const SUPPORT_RESEND_SECONDS = 30;

export const SUPPORT_SIGN_IN_PREFIX = 'vac_support_sign_in_';

/** What this browser keeps of support sign-in. Without a pass only the e-mail is there. */
export interface SupportRecord {
    email: string;
    value: string | null;
    /** Milliseconds, by the clock of this browser. */
    endsAt: number;
    accountsLeft: number;
    accounts: number;
}

const supportKey = (): string =>
    `${SUPPORT_SIGN_IN_PREFIX}${typeof window === 'undefined' ? '' : window.location.host}`;

const supportRecordSchema = z.object({
    email: z.string().min(1),
    value: z.string().min(1).nullable(),
    endsAt: z.number(),
    accountsLeft: z.number(),
    accounts: z.number(),
});

export function getSupportRecord(): SupportRecord | null {
    try {
        const parsed = supportRecordSchema.safeParse(
            JSON.parse(localStorage.getItem(supportKey()) ?? 'null')
        );
        return parsed.success ? parsed.data : null;
    } catch {
        return null;
    }
}

function saveSupportRecord(record: SupportRecord): void {
    try {
        localStorage.setItem(supportKey(), JSON.stringify(record));
    } catch {
        /* private mode: the next account asks for a code again */
    }
}

/** Drops the pass and keeps the e-mail. */
export function clearSupportPass(): void {
    const record = getSupportRecord();
    if (record) {
        saveSupportRecord({
            email: record.email,
            value: null,
            endsAt: 0,
            accountsLeft: 0,
            accounts: 0,
        });
    }
}

/** Removes everything support sign-in keeps in this browser. */
export function forgetSupport(): void {
    try {
        localStorage.removeItem(supportKey());
    } catch {
        /* nothing stored */
    }
}

/** Asks for a code to a support e-mail. The answer is the same whether or not it may be used. */
export async function sendSupportCode(
    challenge: string,
    email: string,
    baseUrl: string = BACKEND_BASE_URL
): Promise<{ resendAfter: number }> {
    const response = await post(`${STEP_BASE}/support/send`, { challenge, email }, baseUrl);
    const body = await readBody(response);
    if (!response.ok) throw errorFromResponse(response, body);
    const resendAfter = Number(body?.resend_after);
    return { resendAfter: resendAfter > 0 ? resendAfter : SUPPORT_RESEND_SECONDS };
}

/**
 * Reads a support answer: keeps the pass (also when the device limit holds the tokens back),
 * then gives the tokens without it. A support sign-in never marks the device as remembered.
 */
async function finishSupportSignIn(
    response: Response,
    email: string,
    heldValue: string | null
): Promise<SignInTokens> {
    const body = await readBody(response);
    if (!response.ok) throw errorFromResponse(response, body);
    const pass = supportPassSchema.parse(body?.support_pass);
    const value = pass?.value || heldValue;
    if (pass && value) {
        saveSupportRecord({
            email,
            value,
            endsAt: Date.now() + pass.expires_in * 1000,
            accountsLeft: pass.accounts_left,
            accounts: pass.accounts,
        });
    }
    if (body?.session_limit_exceeded === true) {
        const sessions = Array.isArray(body.active_sessions) ? body.active_sessions : [];
        throw new SignInStepError('SESSION_LIMIT', null, sessions);
    }
    const tokens = signInTokensSchema.safeParse(body);
    if (!tokens.success) throw new SignInStepError('FAILED');
    const answer: SignInTokens = { ...tokens.data };
    delete answer.support_pass;
    return answer;
}

/** Finishes the sign-in with the code sent to `email`, and opens a pass in this browser. */
export async function verifySupportCode(
    request: { challenge: string; email: string; code: string; reason: string },
    baseUrl: string = BACKEND_BASE_URL
): Promise<SignInTokens> {
    const { challenge, email, code, reason } = request;
    const response = await post(
        `${STEP_BASE}/support/verify`,
        { challenge, code, reason },
        baseUrl
    );
    return finishSupportSignIn(response, email, null);
}

/** Finishes the sign-in with the pass this browser holds. */
export async function continueWithSupportPass(
    request: { challenge: string; reason: string },
    baseUrl: string = BACKEND_BASE_URL
): Promise<SignInTokens> {
    const record = getSupportRecord();
    if (!record?.value) throw new SignInStepError('SUPPORT_PASS_ENDED');
    const response = await post(
        `${STEP_BASE}/support/continue`,
        { challenge: request.challenge, support_pass: record.value, reason: request.reason },
        baseUrl
    );
    return finishSupportSignIn(response, record.email, record.value);
}

// --------------------------------------------------------------- social sign-in return ---

/** Put in the OAuth state: this portal can show the second step (a redirect carries no headers). */
export const SIGN_IN_STEP_OAUTH_STATE = { sign_in_step: 1 } as const;

type Address = Pick<Location, 'search' | 'hash'>;

const CHALLENGE_PARAMS = [
    'second_step_required',
    'challenge',
    'methods',
    'expires_in',
    'email_hint',
    'phone_hint',
] as const;

/**
 * Where the challenge is on a return address. The server puts it in the fragment
 * (`#second_step_required=true&challenge=…`); when the return address already had a fragment it
 * is appended after a `?` or `&` inside it, and an address may also carry it in the query.
 */
function challengeParams(address: Address): URLSearchParams | null {
    const hash = address.hash.replace(/^#/, '');
    const candidates = [
        new URLSearchParams(hash),
        new URLSearchParams(hash.includes('?') ? hash.slice(hash.indexOf('?') + 1) : ''),
        new URLSearchParams(address.search),
    ];
    return (
        candidates.find(
            (params) => params.get('second_step_required') === 'true' && !!params.get('challenge')
        ) ?? null
    );
}

/**
 * A social sign-in that needs the second step comes back with the challenge, the methods, the
 * hints and expires_in on the address (no tokens). Null when it did not.
 */
export function challengeFromAddress(address: Address): SecondStepChallenge | null {
    const params = challengeParams(address);
    if (!params) return null;
    const listed = (params.get('methods') ?? '').split(',').filter(isMethod);
    const expiresIn = Number(params.get('expires_in'));
    return {
        second_step_required: true,
        challenge: params.get('challenge') as string,
        methods: listed.length ? listed : ['EMAIL'],
        email_hint: params.get('email_hint'),
        phone_hint: params.get('phone_hint'),
        expires_in: Number.isFinite(expiresIn) && expiresIn > 0 ? expiresIn : null,
    };
}

/** The same address without the challenge, so it stays out of history and a reload. */
export function addressWithoutChallenge(address: Pick<Location, 'pathname' | 'search' | 'hash'>) {
    const strip = (value: string): string => {
        const params = new URLSearchParams(value);
        CHALLENGE_PARAMS.forEach((name) => params.delete(name));
        return params.toString();
    };
    const search = strip(address.search);
    let hash = address.hash.replace(/^#/, '');
    const cut = hash.indexOf('?');
    if (cut >= 0) {
        const rest = strip(hash.slice(cut + 1));
        hash = rest ? `${hash.slice(0, cut)}?${rest}` : hash.slice(0, cut);
    } else if (hash.includes('=')) {
        hash = strip(hash);
    }
    return `${address.pathname}${search ? `?${search}` : ''}${hash ? `#${hash}` : ''}`;
}
