/**
 * Remembers which subjects, modules and chapters an admin opened or closed in a course
 * outline, so a reload or a refetch does not throw their choice away.
 *
 * Only explicit choices are stored (id -> open?). The course's default (expand all or
 * collapse all) still decides for everything the admin never touched, including items
 * added later.
 */
export type OpenOverrides = Record<string, boolean>;

const storageKey = (courseId: string) => `course-outline-open-${courseId}`;

export const readOpenOverrides = (courseId: string): OpenOverrides => {
    if (!courseId) return {};
    try {
        const raw = localStorage.getItem(storageKey(courseId));
        const parsed = raw ? JSON.parse(raw) : {};
        return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {};
    } catch {
        return {};
    }
};

export const writeOpenOverrides = (courseId: string, ids: Iterable<string>, open: boolean) => {
    if (!courseId) return;
    const overrides = readOpenOverrides(courseId);
    for (const id of ids) overrides[id] = open;
    try {
        localStorage.setItem(storageKey(courseId), JSON.stringify(overrides));
    } catch {
        // Storage full or blocked: the outline still works, it just forgets on reload.
    }
};

/** The default open set with the admin's own choices applied on top. */
export const applyOpenOverrides = (defaults: Set<string>, overrides: OpenOverrides): Set<string> => {
    const result = new Set(defaults);
    for (const [id, open] of Object.entries(overrides)) {
        if (open) result.add(id);
        else result.delete(id);
    }
    return result;
};
