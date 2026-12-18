import axios from 'axios';
import { isNative } from '@/native/platform';
import { noteServerTime } from './server-time';
import { signInDeviceHeaders } from './sign-in-step';

/**
 * Tells auth-service that this build renews its access token by itself, so it can be given a
 * short one. Only an installed app has to say so: an older installed version cannot renew when it
 * is opened, while the website is always the current build.
 */
export const clientRenewsHeaders = (): Record<string, string> =>
    isNative() ? { 'X-Client-Renews': '1' } : {};

axios.interceptors.request.use((config) => {
    if (String(config.url ?? '').includes('/auth-service/')) {
        Object.entries({ ...clientRenewsHeaders(), ...signInDeviceHeaders() }).forEach(
            ([name, value]) => config.headers.set(name, value)
        );
    }
    return config;
});

// Every token auth-service answers with was made just now.
axios.interceptors.response.use((response) => {
    if (String(response.config?.url ?? '').includes('/auth-service/')) {
        noteServerTime((response.data as { accessToken?: unknown } | null)?.accessToken);
    }
    return response;
});
