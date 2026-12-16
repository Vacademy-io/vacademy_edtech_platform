import { noteServerTime } from '@/lib/auth/server-time';
import { clientRenewsHeaders } from '@/lib/auth/client-renews';
import { z } from 'zod';
import { LOGIN_URL } from '@/constants/urls';
import { getTokenDecodedData, getTokenFromCookie } from '@/lib/auth/sessionUtility';
import { TokenKey } from '@/constants/auth/tokens';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

// Define the request and response schemas using Zod
const loginRequestSchema = z.object({
    user_name: z.string(),
    password: z.string(),
    client_name: z.literal('ADMIN_PORTAL'),
    institute_id: z.string().uuid(),
});

const loginResponseSchema = z.object({
    accessToken: z.string(),
    refreshToken: z.string(),
});

// Dummy login function
/** Too many wrong passwords: the server holds this username for a while, so retrying cannot work. */
export class SignInPausedError extends Error {
    constructor() {
        super('Too many attempts');
        this.name = 'SignInPausedError';
    }
}

async function loginUser(
    username: string,
    password: string
): Promise<z.infer<typeof loginResponseSchema>> {
    const INSTITUTE_ID = getCurrentInstituteId();
    const response = await fetch(LOGIN_URL, {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
            ...clientRenewsHeaders(),
        },
        body: JSON.stringify({
            user_name: username,
            password: password,
            client_name: 'ADMIN_PORTAL',
            institute_id: INSTITUTE_ID,
        }),
    });

    if (response.status === 429) {
        throw new SignInPausedError();
    }
    if (!response.ok) {
        throw new Error('Login failed');
    }

    const tokens = await response.json();
    noteServerTime(tokens?.accessToken);
    return tokens;
}

export { loginUser, loginRequestSchema, loginResponseSchema };
