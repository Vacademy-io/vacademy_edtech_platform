import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('@/constants/urls', () => ({ LOGIN_URL: 'https://api.test/auth-service/v1/login-root' }));
vi.mock('@/lib/auth/instituteUtils', () => ({ getCurrentInstituteId: () => 'inst-1' }));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenDecodedData: vi.fn(),
    getTokenFromCookie: vi.fn(),
}));
vi.mock('@/lib/auth/server-time', () => ({ noteServerTime: vi.fn() }));
vi.mock('@/native/platform', () => ({ isNative: () => false }));

import { loginUser, SignInUpdateNeededError } from '@/hooks/login/login-button';
import { isSecondStepChallenge, setDeviceTrust } from './sign-in-step';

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

const fetchMock = vi.fn();

beforeEach(() => {
    fetchMock.mockReset();
    vi.stubGlobal('fetch', fetchMock);
    vi.stubGlobal('localStorage', memoryStorage());
});
afterEach(() => {
    vi.unstubAllGlobals();
});

const reply = (status: number, body: unknown) =>
    new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

describe('admin password sign-in', () => {
    it('always says it can finish the second step', async () => {
        fetchMock.mockResolvedValue(reply(200, { accessToken: 'a', refreshToken: 'r' }));
        const answer = await loginUser('u', 'p');
        const init = fetchMock.mock.calls[0]![1];
        expect(init.headers['X-Client-Sign-In-Step']).toBe('1');
        expect(JSON.parse(init.body)).not.toHaveProperty('device_trust');
        expect(answer).toEqual({ accessToken: 'a', refreshToken: 'r' });
    });

    it('sends the remembered-device mark', async () => {
        setDeviceTrust('dt-9');
        fetchMock.mockResolvedValue(reply(200, { accessToken: 'a', refreshToken: 'r' }));
        await loginUser('u', 'p');
        expect(fetchMock.mock.calls[0]![1].headers['X-Sign-In-Device']).toBe('dt-9');
        expect(JSON.parse(fetchMock.mock.calls[0]![1].body)).not.toHaveProperty('device_trust');
    });

    it('returns a challenge instead of tokens when asked', async () => {
        fetchMock.mockResolvedValue(
            reply(200, { second_step_required: true, challenge: 'c', methods: ['EMAIL'] })
        );
        const answer = await loginUser('u', 'p');
        expect(isSecondStepChallenge(answer)).toBe(true);
    });

    it('explains the old-client refusal', async () => {
        fetchMock.mockResolvedValue(reply(401, { code: 'SIGN_IN_STEP_UNSUPPORTED_CLIENT' }));
        await expect(loginUser('u', 'p')).rejects.toBeInstanceOf(SignInUpdateNeededError);
    });
});
