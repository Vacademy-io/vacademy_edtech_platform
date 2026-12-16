// Social sign-in hand-off by one-time code.
//
// The portal asks for it by putting `handoff: 'code'` in the OAuth state
// (OAUTH_CODE_HANDOFF below). When auth-service is set to honour it, the return
// URL carries `?oauthCode=<code>` instead of the tokens; the code is single use
// and expires within a minute or two, and this file swaps it for the tokens
// before the app starts. Until then (or when the server answers the old way)
// the tokens arrive on the URL as before and nothing here runs.

export const OAUTH_CODE_PARAM = 'oauthCode';
export const OAUTH_CODE_HANDOFF = { handoff: 'code', renews: 1 } as const;
const REDEEM_PATH = '/auth-service/public/v1/oauth/redeem';
const REDEEM_TIMEOUT_MS = 10_000;

export type HandoffTokens = { accessToken: string; refreshToken: string };

type Address = Pick<Location, 'pathname' | 'search' | 'hash'>;

/** The code in the query (or fragment), and the address without it. */
export function takeOAuthCode(address: Address): { code: string | null; rest: string } {
    const query = new URLSearchParams(address.search);
    const fragment = new URLSearchParams(address.hash.replace(/^#/, ''));
    let code = query.get(OAUTH_CODE_PARAM);
    let hash = address.hash;
    if (code) {
        query.delete(OAUTH_CODE_PARAM);
    } else {
        code = fragment.get(OAUTH_CODE_PARAM);
        if (code) {
            fragment.delete(OAUTH_CODE_PARAM);
            const kept = fragment.toString();
            hash = kept ? `#${kept}` : '';
        }
    }
    const search = query.toString();
    return { code, rest: `${address.pathname}${search ? `?${search}` : ''}${hash}` };
}

export async function redeemOAuthCode(
    baseUrl: string,
    code: string,
    fetchImpl: typeof fetch = fetch
): Promise<HandoffTokens | null> {
    const ctrl = new AbortController();
    const timer = setTimeout(() => ctrl.abort(), REDEEM_TIMEOUT_MS);
    try {
        const res = await fetchImpl(`${baseUrl}${REDEEM_PATH}`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ code }),
            credentials: 'omit',
            cache: 'no-store',
            signal: ctrl.signal,
        });
        if (!res.ok) return null;
        const body = (await res.json()) as Partial<HandoffTokens>;
        return body.accessToken && body.refreshToken
            ? { accessToken: body.accessToken, refreshToken: body.refreshToken }
            : null;
    } catch {
        return null;
    } finally {
        clearTimeout(timer);
    }
}

/**
 * Runs before the app renders. With an `oauthCode` on the address: redeems it
 * and puts the tokens in the query, where the sign-in pages already read them
 * (the same place the fragment hand-off in index.html puts them); on failure,
 * `error=true&message=...`, which those pages show as a failed sign-in.
 */
type Page = {
    location: Address;
    history: { state: unknown; replaceState: (data: unknown, unused: string, url?: string) => void };
};

export async function completeOAuthCodeHandoff(
    baseUrl: string,
    fetchImpl: typeof fetch = fetch,
    page: Page | undefined = typeof window === 'undefined' ? undefined : window
): Promise<void> {
    if (!page) return;
    const { code, rest } = takeOAuthCode(page.location);
    if (!code) return;
    // The code leaves the address before anything else can read or log it.
    page.history.replaceState(page.history.state, '', rest);
    const tokens = await redeemOAuthCode(baseUrl, code, fetchImpl);
    const url = new URL(rest, 'https://placeholder.invalid');
    if (tokens) {
        url.searchParams.set('accessToken', tokens.accessToken);
        url.searchParams.set('refreshToken', tokens.refreshToken);
    } else {
        url.searchParams.set('error', 'true');
        url.searchParams.set(
            'message',
            'The sign-in took too long or was already used. Please sign in again.'
        );
    }
    page.history.replaceState(page.history.state, '', `${url.pathname}${url.search}${url.hash}`);
}
