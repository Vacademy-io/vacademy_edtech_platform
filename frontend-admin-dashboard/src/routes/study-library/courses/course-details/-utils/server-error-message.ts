/** The backend's own sentence for a refused request (its `ex` / `message` field), else the fallback. */
export const getServerErrorMessage = (error: unknown, fallback: string): string => {
    const data = (error as { response?: { data?: { ex?: unknown; message?: unknown } } })?.response?.data;
    const text = data?.ex ?? data?.message;
    return typeof text === 'string' && text.trim() && text.length < 300 ? text.trim() : fallback;
};
