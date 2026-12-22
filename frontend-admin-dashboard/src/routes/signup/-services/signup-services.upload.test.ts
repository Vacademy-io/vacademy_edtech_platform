import { beforeEach, describe, expect, it, vi } from 'vitest';

const post = vi.hoisted(() =>
    vi.fn(async () => ({ data: { id: 'f1', url: 'https://upload.example/put' } }))
);
const put = vi.hoisted(() => vi.fn(async (_url: string, _data: unknown) => ({})));
const token = vi.hoisted(() => ({ value: null as string | null, expired: false }));

vi.mock('axios', () => {
    const axios = Object.assign(
        vi.fn(async (config: { method?: string; url: string; data: unknown }) =>
            put(config.url, config.data)
        ),
        { post }
    );
    return { default: axios };
});
vi.mock('@/constants/urls', () => ({
    GET_SIGNED_URL_PUBLIC: '/public/get-signed-url',
    SIGNUP_URL: '/signup',
}));
vi.mock('@/lib/auth/sessionUtility', () => ({
    getTokenFromCookie: vi.fn(() => token.value),
    isTokenExpired: vi.fn(() => token.expired),
}));
vi.mock('../-utils/helper', () => ({ convertedSignupData: vi.fn() }));
vi.mock('@/i18n', () => ({ default: { t: (key: string) => key } }));

import { SIGNUP_FORM_ID, UploadFileInS3Public } from './signup-services';

const lastPost = () => post.mock.calls.at(-1) as unknown as [string, Record<string, unknown>, { headers: Record<string, string> }];
const file = () => new File(['x'], 'Logo File.png', { type: 'image/png' });

describe('UploadFileInS3Public', () => {
    beforeEach(() => {
        post.mockClear();
        put.mockClear();
        token.value = null;
        token.expired = false;
    });

    it('names the sign-up form on a signed-out upload and sends no sign-in', async () => {
        token.value = 'stale-token';
        await expect(
            UploadFileInS3Public(file(), undefined, 'inst', 'STUDENTS', SIGNUP_FORM_ID)
        ).resolves.toBe('f1');
        const [, body, config] = lastPost();
        expect(body).toMatchObject({ source: 'inst', source_id: 'STUDENTS', form_id: 'institute-signup' });
        expect(config.headers).not.toHaveProperty('Authorization');
        expect(put).toHaveBeenCalledWith('https://upload.example/put', expect.any(File));
    });

    it('sends the live sign-in from a staff screen and no form id', async () => {
        token.value = 'live-token';
        await UploadFileInS3Public(file(), undefined, 'inst', 'STUDENTS');
        const [, body, config] = lastPost();
        expect(body).not.toHaveProperty('form_id');
        expect(config.headers).toEqual({ Authorization: 'Bearer live-token' });
    });

    it('does not send an expired sign-in', async () => {
        token.value = 'old-token';
        token.expired = true;
        await UploadFileInS3Public(file(), undefined, 'inst', 'STUDENTS');
        expect(lastPost()[2].headers).toEqual({});
    });

    it('goes out unsigned when nobody is signed in', async () => {
        await UploadFileInS3Public(file());
        const [, body, config] = lastPost();
        expect(body).toMatchObject({ source: 'FLOOR_DOCUMENTS', source_id: 'STUDENTS' });
        expect(body).not.toHaveProperty('form_id');
        expect(config.headers).toEqual({});
    });
});
