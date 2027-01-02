/**
 * With auth_service's security.auth.uniform-responses switched on, a sign-in code or
 * forgot-password request is answered with the same sentence (HTTP 200) whether or not the
 * account exists. This returns that sentence so the page can show it instead of claiming
 * the code or email was sent; null for every other answer, so nothing changes when the
 * switch is off. Keep the prefix in step with UniformAuthResponses.PREFIX in auth_service.
 */
const UNIFORM_AUTH_ANSWER_PREFIX = 'If an account exists for these details, ';

export function uniformAuthAnswer(data: unknown): string | null {
    if (typeof data !== 'string') return null;
    const text = data.trim();
    return text.startsWith(UNIFORM_AUTH_ANSWER_PREFIX) ? text : null;
}
