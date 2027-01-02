/**
 * The batch (package_session) the admin picked on the course page, per course + session + level.
 *
 * A course can have several batches for one session + level (subgroups, or a second batch made
 * with Create Batch). Many screens resolve "the" batch from course + session + level and used to
 * take the first match, so content added on the slides page could land in another batch than the
 * one open on the course page. The course page records its pick here; the session + level lookups
 * (`getPackageSessionId` in the study-library and institute stores) return it when it is one of
 * the candidates, and fall back to the first match otherwise. Kept in sessionStorage so a reload of
 * the slides page stays on the same batch.
 */
const STORAGE_KEY = 'vacademy-active-batch';

const memory = new Map<string, string>();
let loaded = false;

const key = (courseId: string, sessionId: string, levelId: string) =>
    `${courseId}|${sessionId}|${levelId}`;

const load = () => {
    if (loaded) return;
    loaded = true;
    try {
        const raw = window.sessionStorage.getItem(STORAGE_KEY);
        if (!raw) return;
        const parsed = JSON.parse(raw) as Record<string, string>;
        Object.entries(parsed).forEach(([k, v]) => {
            if (typeof v === 'string' && v) memory.set(k, v);
        });
    } catch {
        // Storage blocked or corrupt: in-memory only.
    }
};

const persist = () => {
    try {
        window.sessionStorage.setItem(STORAGE_KEY, JSON.stringify(Object.fromEntries(memory)));
    } catch {
        // Storage blocked: in-memory only.
    }
};

export const setActiveBatch = (
    courseId: string,
    sessionId: string,
    levelId: string,
    packageSessionId: string | null | undefined
) => {
    if (!courseId || !sessionId || !levelId) return;
    load();
    const k = key(courseId, sessionId, levelId);
    if (packageSessionId) {
        if (memory.get(k) === packageSessionId) return;
        memory.set(k, packageSessionId);
    } else {
        if (!memory.has(k)) return;
        memory.delete(k);
    }
    persist();
};

export const getActiveBatch = (
    courseId: string,
    sessionId: string,
    levelId: string
): string | null => {
    if (!courseId || !sessionId || !levelId) return null;
    load();
    return memory.get(key(courseId, sessionId, levelId)) ?? null;
};

/**
 * Among the batches matching course + session + level, the picked one if it is there,
 * else the first (the old behaviour; identical when there is only one batch).
 */
export const pickBatch = <T extends { id: string }>(
    candidates: T[],
    courseId: string,
    sessionId: string,
    levelId: string
): T | undefined => {
    if (candidates.length > 1) {
        const active = getActiveBatch(courseId, sessionId, levelId);
        const picked = active ? candidates.find((c) => c.id === active) : undefined;
        if (picked) return picked;
    }
    return candidates[0];
};
