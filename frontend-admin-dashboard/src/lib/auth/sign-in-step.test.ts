import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));

import {
    challengeFromAddress,
    getDeviceTrust,
    isSecondStepChallenge,
    parseSignInAnswer,
    sendSignInCode,
    signInAnswerSchema,
    SignInStepError,
    verifySignInStep,
} from './sign-in-step';

/** In-memory localStorage: the test runner's own may be missing. */
const memoryStorage = (): Storage => {
    const items = new Map<string, string>();
    return {
        get length() {
            return items.size;
        },
        clear: () => items.clear(),
        getItem: (key: string) => items.get(key) ?? null,
        key: (index: number) => Array.from(items.keys())[index] ?? null,
        removeItem: (key: string) => void items.delete(key),
        setItem: (key: string, value: string) => void items.set(key, String(value)),
    };
};

const json = (status: number, body: unknown, headers: Record<string, string> = {}) =>
    new Response(body === undefined ? '' : JSON.stringify(body), {
        status,
        headers: { 'Content-Type': 'application/json', ...headers },
    });

describe('sign-in answer', () => {
    it('reads a second-step challenge', () => {
        const answer = parseSignInAnswer({
            second_step_required: true,
            challenge: 'c-1',
            methods: ['EMAIL', 'TOTP', 'SMOKE_SIGNAL'],
            email_hint: 'a•••@x.com',
            phone_hint: null,
            expires_in: 300,
        });
        expect(isSecondStepChallenge(answer)).toBe(true);
        expect(answer).toMatchObject({
            challenge: 'c-1',
            methods: ['EMAIL', 'TOTP'],
            email_hint: 'a•••@x.com',
        });
    });

    it('passes the old token answer through unchanged', () => {
        const tokens = { accessToken: 'a', refreshToken: 'r', extra: 1 };
        const answer = parseSignInAnswer(tokens);
        expect(answer).toBe(tokens);
        expect(isSecondStepChallenge(answer)).toBe(false);
    });

    it('accepts both shapes in the union schema', () => {
        expect(signInAnswerSchema.safeParse({ accessToken: 'a', refreshToken: 'r' }).success).toBe(
            true
        );
        expect(
            signInAnswerSchema.safeParse({ second_step_required: true, challenge: 'c' }).success
        ).toBe(true);
        expect(signInAnswerSchema.safeParse({ second_step_required: true }).success).toBe(false);
    });

    it('does not take second_step_required=false for a challenge', () => {
        expect(
            isSecondStepChallenge({
                second_step_required: false,
                accessToken: 'a',
                refreshToken: 'r',
            })
        ).toBe(false);
    });
});

describe('social sign-in return', () => {
    it('reads signInStep from the address', () => {
        const challenge = challengeFromAddress('?signInStep=abc&methods=TOTP,EMAIL&email_hint=x');
        expect(challenge).toMatchObject({
            challenge: 'abc',
            methods: ['TOTP', 'EMAIL'],
            email_hint: 'x',
        });
    });

    it('defaults the methods when none are given', () => {
        expect(challengeFromAddress('?signInStep=abc')?.methods).toEqual([
            'EMAIL',
            'TOTP',
            'RECOVERY',
        ]);
    });

    it('is null without the parameter', () => {
        expect(challengeFromAddress('?accessToken=a')).toBeNull();
    });
});

describe('sign-in step requests', () => {
    const fetchMock = vi.fn();
    beforeEach(() => {
        fetchMock.mockReset();
        vi.stubGlobal('fetch', fetchMock);
        vi.stubGlobal('localStorage', memoryStorage());
    });
    afterEach(() => {
        vi.unstubAllGlobals();
    });

    it('verifies with the header and keeps the device mark', async () => {
        fetchMock.mockResolvedValue(
            json(200, { accessToken: 'a', refreshToken: 'r', device_trust: 'dt-1' })
        );
        const tokens = await verifySignInStep({
            challenge: 'c',
            method: 'EMAIL',
            code: '123456',
            rememberDevice: true,
        });
        expect(tokens.accessToken).toBe('a');
        const [url, init] = fetchMock.mock.calls[0];
        expect(url).toBe('https://api.test/auth-service/v1/sign-in-step/verify');
        expect(init.headers['X-Client-Sign-In-Step']).toBe('1');
        expect(JSON.parse(init.body)).toEqual({
            challenge: 'c',
            method: 'EMAIL',
            code: '123456',
            remember_device: true,
        });
        expect(getDeviceTrust()).toBe('dt-1');
    });

    it.each([
        [400, 'WRONG_CODE'],
        [401, 'WRONG_CODE'],
        [410, 'EXPIRED'],
        [429, 'HELD'],
        [500, 'FAILED'],
    ])('maps %s to %s', async (status, kind) => {
        fetchMock.mockResolvedValue(json(status, { attempts_left: 2, retry_after: 90 }));
        const failure = await verifySignInStep({
            challenge: 'c',
            method: 'TOTP',
            code: '000000',
            rememberDevice: false,
        }).catch((e) => e);
        expect(failure).toBeInstanceOf(SignInStepError);
        expect(failure.kind).toBe(kind);
        if (kind === 'WRONG_CODE') expect(failure.attemptsLeft).toBe(2);
        if (kind === 'HELD') expect(failure.retryAfter).toBe(90);
    });

    it('reads the old-client refusal', async () => {
        fetchMock.mockResolvedValue(json(401, { code: 'SIGN_IN_STEP_UNSUPPORTED_CLIENT' }));
        const failure = await verifySignInStep({
            challenge: 'c',
            method: 'EMAIL',
            code: '1',
            rememberDevice: false,
        }).catch((e) => e);
        expect(failure.kind).toBe('UNSUPPORTED_CLIENT');
    });

    it('says too soon on a 429 resend, with the wait', async () => {
        fetchMock.mockResolvedValue(json(429, undefined, { 'Retry-After': '17' }));
        const failure = await sendSignInCode('c', 'WHATSAPP').catch((e) => e);
        expect(failure.kind).toBe('TOO_SOON');
        expect(failure.retryAfter).toBe(17);
        expect(JSON.parse(fetchMock.mock.calls[0][1].body)).toEqual({
            challenge: 'c',
            channel: 'WHATSAPP',
        });
    });
});
