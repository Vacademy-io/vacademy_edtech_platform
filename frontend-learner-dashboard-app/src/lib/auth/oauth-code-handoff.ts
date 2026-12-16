// Social sign-in hand-off by one-time code.
//
// A sign-in that lands on an app route (/login/oauth/learner, or the native
// apps' deep link) asks for it by putting `handoff: "code"` in the OAuth state
// (OAUTH_CODE_HANDOFF). When auth-service is set to honour it, the return URL
// carries `?oauthCode=<code>` instead of the tokens; the code is single use and
// expires within a minute or two. Sign-ins that return to the static
// oauth-popup-handler.html do not ask for it (that page cannot reach the API).

import { holdArrivalTokens } from "./arrival-tokens";

export const OAUTH_CODE_PARAM = "oauthCode";
export const OAUTH_CODE_HANDOFF = { handoff: "code", renews: 1 } as const;
const REDEEM_PATH = "/auth-service/public/v1/oauth/redeem";
const REDEEM_TIMEOUT_MS = 10_000;

export type HandoffTokens = { accessToken: string; refreshToken: string };

type Address = Pick<Location, "pathname" | "search" | "hash">;
type Page = {
  location: Address;
  history: { state: unknown; replaceState: (data: unknown, unused: string, url?: string) => void };
};

/** The code in the query (or fragment), and the address without it. */
export function takeOAuthCode(address: Address): { code: string | null; rest: string } {
  const query = new URLSearchParams(address.search);
  const fragment = new URLSearchParams(address.hash.replace(/^#/, ""));
  let code = query.get(OAUTH_CODE_PARAM);
  let hash = address.hash;
  if (code) {
    query.delete(OAUTH_CODE_PARAM);
  } else {
    code = fragment.get(OAUTH_CODE_PARAM);
    if (code) {
      fragment.delete(OAUTH_CODE_PARAM);
      const kept = fragment.toString();
      hash = kept ? `#${kept}` : "";
    }
  }
  const search = query.toString();
  return { code, rest: `${address.pathname}${search ? `?${search}` : ""}${hash}` };
}

export async function redeemOAuthCode(
  baseUrl: string,
  code: string,
  fetchImpl: typeof fetch = fetch,
): Promise<HandoffTokens | null> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), REDEEM_TIMEOUT_MS);
  try {
    const res = await fetchImpl(`${baseUrl}${REDEEM_PATH}`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ code }),
      credentials: "omit",
      cache: "no-store",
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
 * Runs before the app renders. With an `oauthCode` on the address: takes it off
 * the address, redeems it and hands the tokens to arrival-tokens.ts, where the
 * sign-in route reads them. A code that cannot be redeemed leaves the route
 * without tokens, which it already reports as a failed sign-in.
 */
export async function completeOAuthCodeHandoff(
  baseUrl: string,
  fetchImpl: typeof fetch = fetch,
  page: Page | undefined = typeof window === "undefined" ? undefined : window,
  hold: (tokens: HandoffTokens) => void = holdArrivalTokens,
): Promise<boolean> {
  if (!page) return false;
  const { code, rest } = takeOAuthCode(page.location);
  if (!code) return false;
  page.history.replaceState(page.history.state, "", rest);
  const tokens = await redeemOAuthCode(baseUrl, code, fetchImpl);
  if (!tokens) return false;
  hold(tokens);
  return true;
}
