/**
 * The sentence the server sent with a failed request, to show to the person: `ex` of the
 * platform's error body, else `message`. Undefined when the answer carries neither (a network
 * failure, an empty body, a body that is not JSON); the caller then shows its own text.
 */
export function serverErrorText(error: unknown): string | undefined {
    const data = (error as { response?: { data?: unknown } } | null | undefined)?.response?.data;
    if (!data || typeof data !== 'object') return undefined;
    const { ex, message } = data as { ex?: unknown; message?: unknown };
    for (const text of [ex, message]) {
        if (typeof text === 'string' && text.trim() !== '') return text;
    }
    return undefined;
}
