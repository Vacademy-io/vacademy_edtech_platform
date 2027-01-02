import { beforeEach, describe, expect, it, vi } from 'vitest';
import Cookies from 'js-cookie';
import axios from 'axios';

// This runner has no localStorage.
const store = new Map<string, string>();
vi.stubGlobal('localStorage', {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, v),
    removeItem: (k: string) => void store.delete(k),
    clear: () => store.clear(),
});

const b64 = (o: object) => btoa(JSON.stringify(o)).replace(/=+$/, '');
const token = (issuedSecondsAgo: number, lifeSeconds: number) => {
    const iat = Math.floor(Date.now() / 1000) - issuedSecondsAgo;
    return `${b64({ alg: 'HS256' })}.${b64({ iat, exp: iat + lifeSeconds })}.x`;
};
const DAY = 86400;

const load = async () => {
    vi.resetModules();
    return import('@/lib/auth/sessionUtility');
};

describe('opening a page with an access token that ran out', () => {
    beforeEach(() => {
        vi.restoreAllMocks();
        localStorage.clear();
        Cookies.set('accessToken', token(2 * DAY, DAY));
        Cookies.set('refreshToken', 'r1');
    });

    it('renews once for several callers and keeps the new tokens', async () => {
        const s = await load();
        const fresh = token(0, DAY);
        const call = vi.fn(async (config) => ({
            status: 200,
            statusText: 'OK',
            headers: {},
            config,
            data: { accessToken: fresh, refreshToken: 'r2' },
        }));
        axios.defaults.adapter = call as never;
        await Promise.all([s.renewExpiredSession(), s.renewExpiredSession()]);
        expect(call).toHaveBeenCalledTimes(1);
        expect(Cookies.get('accessToken')).toBe(fresh);
        expect(Cookies.get('refreshToken')).toBe('r2');
        expect(s.hasLiveSession()).toBe(true);
    });

    it('asks to sign in again only when the server refuses', async () => {
        const s = await load();
        const fail = vi.fn();
        axios.defaults.adapter = fail as never;
        fail.mockRejectedValue(new axios.AxiosError('offline'));
        await s.renewExpiredSession();
        expect(s.hasLiveSession()).toBe(true);
        fail.mockRejectedValue(
            new axios.AxiosError('no', undefined, undefined, undefined, { status: 403 } as never)
        );
        await s.renewExpiredSession();
        expect(s.hasLiveSession()).toBe(false);
    });
});

describe('a device with the wrong date', () => {
    it.each([-2 * DAY, 2 * DAY])('judges tokens by the server clock (%i s)', async (behind) => {
        localStorage.clear();
        const { isTokenExpired } = await load();
        const { noteServerTime } = await import('@/lib/auth/server-time');
        noteServerTime(token(behind, DAY));
        expect(isTokenExpired(token(behind, DAY))).toBe(false);
        expect(isTokenExpired(token(behind + 2 * DAY, DAY))).toBe(true);
    });
});
