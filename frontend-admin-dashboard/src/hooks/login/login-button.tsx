import { noteServerTime } from '@/lib/auth/server-time';
import { clientRenewsHeaders } from '@/lib/auth/client-renews';
import {
    bodyMentionsUnsupportedClient,
    deviceTrustBody,
    isSecondStepChallenge,
    parseSignInAnswer,
    signInAnswerSchema,
    signInStepHeaders,
    type SignInAnswer,
} from '@/lib/auth/sign-in-step';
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

/** Tokens, or (when the account needs it) a request for the second sign-in step. */
const loginResponseSchema = signInAnswerSchema;

// Dummy login function
/** Too many wrong passwords: the server holds this username for a while, so retrying cannot work. */
export class SignInPausedError extends Error {
    constructor() {
        super('Too many attempts');
        this.name = 'SignInPausedError';
    }
}

/** Only an outdated build can get this: the server needs a client that can finish the second step. */
export class SignInUpdateNeededError extends Error {
    constructor() {
        super('This version cannot finish sign-in. Please refresh the page, or update the app.');
        this.name = 'SignInUpdateNeededError';
    }
}

async function loginUser(
    username: string,
    password: string
): Promise<SignInAnswer> {
    const INSTITUTE_ID = getCurrentInstituteId();
    const response = await fetch(LOGIN_URL, {
        method: 'POST',
        headers: {
            'Content-Type': 'application/json',
            ...clientRenewsHeaders(),
            ...signInStepHeaders(),
        },
        body: JSON.stringify({
            user_name: username,
            password: password,
            client_name: 'ADMIN_PORTAL',
            institute_id: INSTITUTE_ID,
            ...deviceTrustBody(),
        }),
    });

    if (response.status === 429) {
        throw new SignInPausedError();
    }
    if (!response.ok) {
        const body = await response.text().catch(() => '');
        if (bodyMentionsUnsupportedClient(body)) throw new SignInUpdateNeededError();
        throw new Error('Login failed');
    }

    const answer = parseSignInAnswer(await response.json()) as SignInAnswer;
    if (!isSecondStepChallenge(answer)) noteServerTime(answer?.accessToken);
    return answer;
}

export { loginUser, loginRequestSchema, loginResponseSchema };
