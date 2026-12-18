import { z } from "zod";
import { LOGIN_URL } from "@/constants/urls";
import { Storage } from "@capacitor/storage";
import { TokenKey } from "@/constants/auth/tokens";
import {
    bodyMentionsUnsupportedClient,
    deviceTrustBody,
    parseSignInAnswer,
    secondStepChallengeSchema,
    signInStepHeaders,
    signInTokensSchema,
    type SecondStepChallenge,
    type SignInTokens,
} from "@/lib/auth/sign-in-step";
// import { INSTITUTE_ID } from "@/constants/urls";

// Define the request and response schemas using Zod
const loginRequestSchema = z.object({
    user_name: z.string(),
    password: z.string(),
    client_name: z.literal("ADMIN_PORTAL"),
    institute_id: z.string().uuid(),
});

const loginTokensSchema = z.object({
    accessToken: z.string(),
    refreshToken: z.string(),
    instituteId: z.string(),
});

export type LoginTokens = z.infer<typeof loginTokensSchema>;

/** Tokens, or (staff only, when the account needs it) a request for the second sign-in step. */
const loginResponseSchema = z.union([secondStepChallengeSchema, loginTokensSchema]);

/** The server wants the second sign-in step before it gives tokens. */
export class SecondStepRequiredError extends Error {
    constructor(public readonly challenge: SecondStepChallenge) {
        super("Second sign-in step required");
        this.name = "SecondStepRequiredError";
    }
}

/** Only an outdated build can get this: the server needs a client that can finish the second step. */
export class SignInUpdateNeededError extends Error {
    constructor() {
        super("This version cannot finish sign-in. Please refresh the page, or update the app.");
        this.name = "SignInUpdateNeededError";
    }
}

// Custom error for session limit exceeded
export class SessionLimitError extends Error {
    activeSessions: any[];
    constructor(activeSessions: any[]) {
        super("Session limit exceeded");
        this.name = "SessionLimitError";
        this.activeSessions = activeSessions;
    }
}

// The credentials were right, but the account belongs to another institute than the
// portal being signed into. Not a credentials failure: retrying other casings of the
// same password cannot help.
export class PortalAccessError extends Error {
    constructor(message: string) {
        super(message);
        this.name = "PortalAccessError";
    }
}

// Too many wrong passwords: the server holds this username for a while, so another try now,
// even with the right password, cannot work.
export class SignInPausedError extends Error {
    constructor() {
        super("Too many attempts");
        this.name = "SignInPausedError";
    }
}

const NOT_A_PORTAL_MEMBER_MARKER = "not registered with this institute";

// Single credential attempt against the login endpoint. Returns the parsed
// token payload, or throws (SessionLimitError for a valid-but-capped account,
// a plain Error for any other failure).
async function attemptLogin(
    userName: string,
    password: string,
    portalInstituteId?: string | null,
): Promise<z.infer<typeof loginTokensSchema>> {
    const response = await fetch(LOGIN_URL, {
        method: "POST",
        headers: {
            "Content-Type": "application/json",
            ...signInStepHeaders(),
        },
        body: JSON.stringify({
            user_name: userName,
            password: password,
            client_name: "ADMIN_PORTAL",
            // institute_id: INSTITUTE_ID,
            // Login pages only: lets the server keep a white-label portal to its own learners.
            ...(portalInstituteId && { portal_institute_id: portalInstituteId }),
            ...deviceTrustBody(),
        }),
    });

    if (response.status === 429) {
        throw new SignInPausedError();
    }
    if (!response.ok) {
        const body = await response.json().catch(() => null);
        if (bodyMentionsUnsupportedClient(body)) {
            throw new SignInUpdateNeededError();
        }
        const serverMessage: unknown = body?.ex;
        if (
            typeof serverMessage === "string" &&
            serverMessage.includes(NOT_A_PORTAL_MEMBER_MARKER)
        ) {
            throw new PortalAccessError(serverMessage);
        }
        throw new Error("Login failed");
    }

    const tokenData = parseSignInAnswer(await response.json());
    if (secondStepChallengeSchema.safeParse(tokenData).success) {
        throw new SecondStepRequiredError(tokenData as SecondStepChallenge);
    }

    // Check for session limit exceeded BEFORE storing tokens
    if (tokenData.session_limit_exceeded === true) {
        throw new SessionLimitError(tokenData.active_sessions || []);
    }

    return tokenData;
}

// Dummy login function
async function loginUser(
    username: string,
    password: string,
    convertToLowercase?: boolean | null,
    portalInstituteId?: string | null,
): Promise<z.infer<typeof loginTokensSchema>> {
    let tokenData: z.infer<typeof loginTokensSchema>;

    if (convertToLowercase === true) {
        // Try the lowercased credentials first (per institute config), but if
        // that is rejected, fall back to the values exactly as the user typed
        // them — some accounts were created with mixed-case usernames/passwords.
        try {
            tokenData = await attemptLogin(
                username.toLowerCase(),
                password.toLowerCase(),
                portalInstituteId,
            );
        } catch (error) {
            // A capped-but-valid account isn't a credentials failure — don't
            // retry, surface the session-limit dialog instead.
            if (
                error instanceof SessionLimitError ||
                error instanceof SecondStepRequiredError ||
                error instanceof SignInUpdateNeededError ||
                error instanceof PortalAccessError ||
                error instanceof SignInPausedError
            ) {
                throw error;
            }
            tokenData = await attemptLogin(username, password, portalInstituteId);
        }
    } else {
        tokenData = await attemptLogin(username, password, portalInstituteId);
    }

    await saveLoginTokens(tokenData);
    return tokenData;
}

// --- BUG FIX: Save tokens and instituteId to storage ---
async function saveLoginTokens(tokenData: {
    accessToken: string;
    refreshToken: string;
    instituteId?: unknown;
}): Promise<void> {
    try {
        await Storage.set({ key: TokenKey.accessToken, value: tokenData.accessToken });
        await Storage.set({ key: TokenKey.refreshToken, value: tokenData.refreshToken });
        if (typeof tokenData.instituteId === "string") {
            await Storage.set({ key: "instituteId", value: tokenData.instituteId });
        }
    } catch (error) {
        console.error("Error saving tokens to storage", error);
        // If we can't save tokens, the login is effectively failed.
        throw new Error("Failed to save session.");
    }
}

/** After the second step: keep the tokens the same way a password sign-in does. */
async function completeSecondStep(tokens: SignInTokens) {
    const parsed = signInTokensSchema.parse(tokens);
    await saveLoginTokens(parsed);
    return {
        ...parsed,
        instituteId: typeof parsed.instituteId === "string" ? parsed.instituteId : "",
    };
}

export { loginUser, completeSecondStep, loginRequestSchema, loginResponseSchema };
