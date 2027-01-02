/**
 * Another teacher for ONE date of a class. The series keeps its own teachers; the server writes
 * the difference for this date only, and an empty list sends the date back to the series.
 */

export interface TeacherChange {
    teacherUserIds: string[];
    reason?: string;
}

const sameIds = (a: string[], b: string[]) => a.length === b.length && a.every((id) => b.includes(id));

/** Null when there is nothing to send: nobody picked, or the same people as now. */
export function buildTeacherChange(
    current: string[],
    picked: string[],
    reason: string
): TeacherChange | null {
    if (picked.length === 0 || sameIds(current, picked)) return null;
    const text = reason.trim();
    return { teacherUserIds: picked, ...(text ? { reason: text } : {}) };
}

/** Sending an empty list puts the date back with the series' own teachers. */
export const backToSeriesTeachers = (): TeacherChange => ({ teacherUserIds: [] });
