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
 * header is added in client-renews.ts.
 */
export const SIGN_IN_STEP_HEADER = 'X-Client-Sign-In-Step';

/** The server reads a remembered device from this header (never from the body). */
export const SIGN_IN_DEVICE_HEADER = 'X-Sign-In-Device';

/** Headers a sign-in adds: the step marker, and the remembered-device mark when there is one. */
export const signInStepHeaders = (): Record<string, string> => {
    const trust = getDeviceTrust();
    return trust
        ? { [SIGN_IN_STEP_HEADER]: '1', [SIGN_IN_DEVICE_HEADER]: trust }
        : { [SIGN_IN_STEP_HEADER]: '1' };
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
});
export type SecondStepChallenge = z.infer<typeof secondStepChallengeSchema>;

export const signInTokensSchema = z
    .object({
        accessToken: z.string(),
        refreshToken: z.string(),
        device_trust: z.string().nullish(),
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

export type SignInStepErrorKind =
    | 'WRONG_CODE'
    | 'EXPIRED'
    | 'TOO_SOON'
    | 'HELD'
    | 'UNSUPPORTED_CLIENT'
    | 'NETWORK'
    | 'FAILED';

export class SignInStepError extends Error {
    constructor(
        public readonly kind: SignInStepErrorKind,
        /** Seconds to wait, when the server said. */
        public readonly retryAfter: number | null = null,
        /** Tries left on this challenge, when the server said. */
        public readonly attemptsLeft: number | null = null
    ) {
        super(kind);
        this.name = 'SignInStepError';
    }
}

export const UNSUPPORTED_CLIENT_CODE = 'SIGN_IN_STEP_UNSUPPORTED_CLIENT';

type ErrorBody = Record<string, unknown> | null;

const numberField = (body: ErrorBody, ...names: string[]): number | null => {
    for (const name of names) {
        const value = body?.[name];
        if (typeof value === 'number' && Number.isFinite(value)) return value;
        if (typeof value === 'string' && value.trim() && Number.isFinite(Number(value))) {
            return Number(value);
        }
    }
    return null;
};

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

const retryAfterOf = (response: Response, body: ErrorBody): number | null => {
    const fromBody = numberField(body, 'retry_after', 'retry_after_s', 'retryAfter');
    if (fromBody !== null) return fromBody;
    const header = response.headers.get('Retry-After');
    const seconds = header ? Number(header) : NaN;
    return Number.isFinite(seconds) ? seconds : null;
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

export function errorFromResponse(response: Response, body: ErrorBody): SignInStepError {
    const attempts = numberField(body, 'attempts_left', 'attemptsLeft');
    if (bodyMentionsUnsupportedClient(body)) return new SignInStepError('UNSUPPORTED_CLIENT');
    switch (response.status) {
        case 400:
        case 401:
            return new SignInStepError('WRONG_CODE', null, attempts);
        case 410:
            return new SignInStepError('EXPIRED');
        case 429:
            return new SignInStepError('HELD', retryAfterOf(response, body), attempts);
        default:
            return new SignInStepError('FAILED');
    }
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

/** Sends (or sends again) the code. A 429 means "too soon": retryAfter says how long. */
export async function sendSignInCode(
    challenge: string,
    channel: SecondStepChannel,
    baseUrl: string = BACKEND_BASE_URL
): Promise<void> {
    const response = await post(`${STEP_BASE}/send`, { challenge, channel }, baseUrl);
    if (response.ok) return;
    const body = await readBody(response);
    if (response.status === 429) {
        throw new SignInStepError('TOO_SOON', retryAfterOf(response, body));
    }
    throw errorFromResponse(response, body);
}

export interface VerifySignInStep {
    challenge: string;
    method: SecondStepMethod;
    code: string;
    rememberDevice: boolean;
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
        },
        baseUrl
    );
    const body = await readBody(response);
    if (!response.ok) throw errorFromResponse(response, body);
    const tokens = signInTokensSchema.safeParse(body);
    if (!tokens.success) throw new SignInStepError('FAILED');
    setDeviceTrust(tokens.data.device_trust);
    return tokens.data;
}

// --------------------------------------------------------------- social sign-in return ---

export const SIGN_IN_STEP_PARAM = 'signInStep';

/**
 * A social sign-in that needs the second step comes back with `signInStep=<challenge>` on the
 * address. The methods and hints may come along too; without them the code goes by email.
 */
export function challengeFromAddress(search: string): SecondStepChallenge | null {
    const params = new URLSearchParams(search);
    const challenge = params.get(SIGN_IN_STEP_PARAM);
    if (!challenge) return null;
    const listed = (params.get('methods') ?? '').split(',').filter(isMethod);
    return {
        second_step_required: true,
        challenge,
        methods: listed.length ? listed : ['EMAIL', 'TOTP', 'RECOVERY'],
        email_hint: params.get('email_hint'),
        phone_hint: params.get('phone_hint'),
        expires_in: null,
    };
}
