import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/config/baseUrl', () => ({ BACKEND_BASE_URL: 'https://api.test' }));

import {
    addressWithoutChallenge,
    challengeFromAddress,
    deviceLabel,
    getDeviceTrust,
    isSecondStepChallenge,
    parseSignInAnswer,
    sendSignInCode,
    setDeviceTrust,
    signInAnswerSchema,
    signInDeviceHeaders,
    signInStepHeaders,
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
    const at = (search: string, hash = '') => ({ pathname: '/login/oauth/redirect', search, hash });

    it('reads the challenge the server puts in the fragment', () => {
        const challenge = challengeFromAddress(
            at(
                '?assess=false&lms=false',
                '#second_step_required=true&challenge=abc%2B1&methods=TOTP%2CEMAIL%2CRECOVERY&expires_in=600&email_hint=ad***%40e***.com'
            )
        );
        expect(challenge).toEqual({
            second_step_required: true,
            challenge: 'abc+1',
            methods: ['TOTP', 'EMAIL', 'RECOVERY'],
            email_hint: 'ad***@e***.com',
            phone_hint: null,
            expires_in: 600,
        });
    });

    it('reads it after a fragment the return address already had', () => {
        expect(
            challengeFromAddress(at('', '#/x?second_step_required=true&challenge=c&methods=EMAIL'))
                ?.challenge
        ).toBe('c');
    });

    it('defaults the methods to email when none are given', () => {
        expect(
            challengeFromAddress(at('?second_step_required=true&challenge=abc'))?.methods
        ).toEqual(['EMAIL']);
    });

    it('is null without a challenge', () => {
        expect(challengeFromAddress(at('?accessToken=a'))).toBeNull();
        expect(challengeFromAddress(at('', '#challenge=c'))).toBeNull();
    });

    it('takes the challenge off the address and keeps the rest', () => {
        expect(
            addressWithoutChallenge(
                at(
                    '?assess=false&lms=true',
                    '#second_step_required=true&challenge=c&methods=EMAIL&expires_in=600&email_hint=x'
                )
            )
        ).toBe('/login/oauth/redirect?assess=false&lms=true');
    });
});

describe('device label', () => {
    it('names the browser and system', () => {
        expect(
            deviceLabel(
                'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36'
            )
        ).toBe('Chrome on Windows');
        expect(
            deviceLabel(
                'Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1'
            )
        ).toBe('Safari on iOS');
        expect(deviceLabel('')).toBe('Browser');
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

    it('sends the step marker only where asked, and the device mark everywhere', () => {
        expect(signInStepHeaders()).toEqual({ 'X-Client-Sign-In-Step': '1' });
        expect(signInDeviceHeaders()).toEqual({});
        setDeviceTrust('dt-1');
        expect(signInStepHeaders()).toEqual({
            'X-Client-Sign-In-Step': '1',
            'X-Sign-In-Device': 'dt-1',
        });
        expect(signInDeviceHeaders()).toEqual({ 'X-Sign-In-Device': 'dt-1' });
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
        const [url, init] = fetchMock.mock.calls[0]!;
        expect(url).toBe('https://api.test/auth-service/v1/sign-in-step/verify');
        expect(init.headers['X-Client-Sign-In-Step']).toBe('1');
        const body = JSON.parse(init.body);
        expect(body).toMatchObject({
            challenge: 'c',
            method: 'EMAIL',
            code: '123456',
            remember_device: true,
        });
        expect(typeof body.device_label).toBe('string');
        expect(getDeviceTrust()).toBe('dt-1');
    });

    it('sends no device label when the device is not remembered', async () => {
        fetchMock.mockResolvedValue(json(200, { accessToken: 'a', refreshToken: 'r' }));
        await verifySignInStep({
            challenge: 'c',
            method: 'TOTP',
            code: '1',
            rememberDevice: false,
        });
        expect(JSON.parse(fetchMock.mock.calls[0]![1].body)).toEqual({
            challenge: 'c',
            method: 'TOTP',
            code: '1',
            remember_device: false,
        });
        expect(getDeviceTrust()).toBeNull();
    });

    it.each([
        [401, 'SIGN_IN_STEP_WRONG_CODE', 'WRONG_CODE'],
        [401, 'SIGN_IN_STEP_INVALID_CHALLENGE', 'EXPIRED'],
        [429, 'SIGN_IN_STEP_HELD', 'HELD'],
        [429, 'SIGN_IN_STEP_TOO_MANY_SENDS', 'TOO_SOON'],
        [400, 'SIGN_IN_STEP_METHOD_UNAVAILABLE', 'METHOD_UNAVAILABLE'],
        [401, 'SIGN_IN_STEP_UNSUPPORTED_CLIENT', 'UNSUPPORTED_CLIENT'],
        [401, undefined, 'FAILED'],
        [500, undefined, 'FAILED'],
    ])('maps %s %s to %s', async (status, code, kind) => {
        fetchMock.mockResolvedValue(json(status, { code, message: 'x' }));
        const failure = await verifySignInStep({
            challenge: 'c',
            method: 'TOTP',
            code: '000000',
            rememberDevice: false,
        }).catch((e) => e);
        expect(failure).toBeInstanceOf(SignInStepError);
        expect(failure.kind).toBe(kind);
    });

    it('reports a session limit instead of tokens', async () => {
        fetchMock.mockResolvedValue(
            json(200, { session_limit_exceeded: true, active_sessions: [{ session_id: 's1' }] })
        );
        const failure = await verifySignInStep({
            challenge: 'c',
            method: 'TOTP',
            code: '123456',
            rememberDevice: true,
        }).catch((e) => e);
        expect(failure.kind).toBe('SESSION_LIMIT');
        expect(failure.activeSessions).toEqual([{ session_id: 's1' }]);
        expect(getDeviceTrust()).toBeNull();
    });

    it('reads where the code went and when another may be asked for', async () => {
        fetchMock.mockResolvedValue(
            json(200, {
                sent: true,
                channel: 'WHATSAPP',
                resend_after: 30,
                phone_hint: '******1234',
            })
        );
        const sent = await sendSignInCode('c', 'WHATSAPP');
        expect(sent).toEqual({
            channel: 'WHATSAPP',
            resendAfter: 30,
            emailHint: null,
            phoneHint: '******1234',
        });
        expect(JSON.parse(fetchMock.mock.calls[0]![1].body)).toEqual({
            challenge: 'c',
            channel: 'WHATSAPP',
        });
    });

    it('says too soon when codes are asked for too often', async () => {
        fetchMock.mockResolvedValue(
            json(429, { code: 'SIGN_IN_STEP_TOO_MANY_SENDS' }, { 'Retry-After': '17' })
        );
        const failure = await sendSignInCode('c', 'EMAIL').catch((e) => e);
        expect(failure.kind).toBe('TOO_SOON');
        expect(failure.retryAfter).toBe(17);
    });

    it.each([
        [400, 'SIGN_IN_STEP_CANNOT_DELIVER', 'CANNOT_DELIVER'],
        [503, 'SIGN_IN_STEP_NOT_SENT', 'NOT_SENT'],
        [503, undefined, 'FAILED'],
    ])('reads a code that did not go out (%s %s)', async (status, code, kind) => {
        fetchMock.mockResolvedValue(json(status, { code }));
        const failure = await sendSignInCode('c', 'EMAIL').catch((e) => e);
        expect(failure.kind).toBe(kind);
    });
});
