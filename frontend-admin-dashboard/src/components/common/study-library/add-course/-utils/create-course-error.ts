/**
 * The message to show when add-course fails. A 409 carries the server's own reason (a course
 * of that name already exists), which the admin needs in order to fix it; anything else keeps
 * the caller's generic wording.
 */
export function createCourseErrorMessage(error: unknown, fallback: string): string {
    const response = (error as { response?: { status?: number; data?: { ex?: unknown } } } | null)
        ?.response;
    const reason = response?.data?.ex;
    return response?.status === 409 && typeof reason === 'string' && reason.trim()
        ? reason
        : fallback;
}
