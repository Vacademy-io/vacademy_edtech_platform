import { jwtDecode } from 'jwt-decode';

const KEY = 'clock-skew-ms';
/** Small differences do not matter next to a token's lifetime. */
const IGNORED_MS = 5 * 60 * 1000;

/**
 * Notes how far this device's clock is from the server's, from a token the server has just made.
 * With a clock a day ahead every new token would look expired; a day behind, an expired one valid.
 */
export const noteServerTime = (freshToken: unknown): void => {
    if (typeof freshToken !== 'string') return;
    try {
        const issuedAt = jwtDecode(freshToken).iat;
        if (typeof issuedAt !== 'number') return;
        const skew = Date.now() - issuedAt * 1000;
        if (Math.abs(skew) > IGNORED_MS) localStorage.setItem(KEY, String(skew));
        else localStorage.removeItem(KEY);
    } catch {
        // Not a token, or no storage: keep using the device's clock.
    }
};

/** The time on the server, as far as this device knows. */
export const serverNow = (): number => {
    try {
        const skew = Number(localStorage.getItem(KEY));
        return Date.now() - (Number.isFinite(skew) ? skew : 0);
    } catch {
        return Date.now();
    }
};
