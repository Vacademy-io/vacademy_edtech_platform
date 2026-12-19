import { getInstituteId } from '@/constants/helper';
import { TokenKey } from '@/constants/auth/tokens';
import { getTokenFromCookie, isTokenExpired, refreshTokens } from './sessionUtility';

/**
 * Sign-in headers for a plain `fetch` (streamed answers, which axios cannot read in the
 * browser). Renews an expired sign-in first; if that fails the request goes out as it is and
 * the server answers.
 */
export const signedInHeaders = async (): Promise<Record<string, string>> => {
    let token = getTokenFromCookie(TokenKey.accessToken);
    const refreshToken = getTokenFromCookie(TokenKey.refreshToken);
    if (token && refreshToken && isTokenExpired(token)) {
        try {
            await refreshTokens(refreshToken);
            token = getTokenFromCookie(TokenKey.accessToken);
        } catch {
            // Sent as it is.
        }
    }
    const instituteId = getInstituteId();
    return {
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...(instituteId ? { clientId: instituteId } : {}),
    };
};
