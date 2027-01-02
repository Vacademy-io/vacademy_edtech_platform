import { describe, expect, it, vi } from 'vitest';
import { completeOAuthCodeHandoff, takeOAuthCode } from './oauth-code-handoff';

const ok = (body: unknown) =>
    vi.fn(async () => new Response(JSON.stringify(body), { status: 200 })) as unknown as typeof fetch;

function fakePage(address: string) {
    const page = {
        location: new URL(address, 'https://dash.example') as URL,
        history: {
            state: null,
            replaceState: (_d: unknown, _u: string, url?: string) => {
                page.location = new URL(url ?? '', 'https://dash.example');
            },
        },
    };
    return page;
}

describe('one-time sign-in code hand-off', () => {

    it('takes the code from the query or the fragment and leaves the rest', () => {
        expect(
            takeOAuthCode({ pathname: '/login/oauth/redirect', search: '?assess=false&oauthCode=C1', hash: '' })
        ).toEqual({ code: 'C1', rest: '/login/oauth/redirect?assess=false' });
        expect(takeOAuthCode({ pathname: '/x', search: '', hash: '#oauthCode=C2&k=1' })).toEqual({
            code: 'C2',
            rest: '/x#k=1',
        });
        expect(takeOAuthCode({ pathname: '/x', search: '?a=1', hash: '' }).code).toBeNull();
    });

    it('swaps the code for the tokens in the query, where the sign-in pages read them', async () => {
        const page = fakePage('/login/oauth/redirect?lms=false&oauthCode=C1');
        const fetchImpl = ok({ accessToken: 'A1', refreshToken: 'R1' });

        await completeOAuthCodeHandoff('https://api.example', fetchImpl, page);

        expect(fetchImpl).toHaveBeenCalledWith(
            'https://api.example/auth-service/public/v1/oauth/redeem',
            expect.objectContaining({ method: 'POST', body: JSON.stringify({ code: 'C1' }), credentials: 'omit' })
        );
        const q = new URLSearchParams(page.location.search);
        expect(q.get('oauthCode')).toBeNull();
        expect(q.get('accessToken')).toBe('A1');
        expect(q.get('refreshToken')).toBe('R1');
        expect(q.get('lms')).toBe('false');
    });

    it('turns a refused code into the failed sign-in the pages already show', async () => {
        const page = fakePage('/login/oauth/redirect?oauthCode=used');
        const refused = vi.fn(async () => new Response('{}', { status: 400 })) as unknown as typeof fetch;

        await completeOAuthCodeHandoff('https://api.example', refused, page);

        const q = new URLSearchParams(page.location.search);
        expect(q.get('error')).toBe('true');
        expect(q.get('message')).toBeTruthy();
        expect(q.get('accessToken')).toBeNull();
    });

    it('does nothing without a code', async () => {
        const page = fakePage('/dashboard?x=1');
        const fetchImpl = ok({});
        await completeOAuthCodeHandoff('https://api.example', fetchImpl, page);
        expect(fetchImpl).not.toHaveBeenCalled();
        expect(page.location.search).toBe('?x=1');
    });
});
