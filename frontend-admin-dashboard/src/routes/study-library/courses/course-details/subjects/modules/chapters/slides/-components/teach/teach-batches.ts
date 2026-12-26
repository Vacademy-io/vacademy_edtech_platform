/**
 * Which batch (package session) is a teacher teaching? Teach mode saves ink and
 * progress per batch, so it needs exactly one. Pure helpers — see the tests.
 */

export interface TeachBatch {
    id: string;
    status?: string | null;
    name?: string | null;
    is_parent?: boolean | null;
    level: { id: string; level_name: string };
    session: { id: string; session_name: string };
    package_dto: { id: string; package_name: string };
}

export interface TeachBatchChoice {
    /** Set when the page context already pins down one batch — no picker needed. */
    auto: TeachBatch | null;
    /** What to offer in the picker when `auto` is null (may be empty). */
    options: TeachBatch[];
}

function clean(value: string | null | undefined): string {
    const text = (value ?? '').trim();
    return text.toLowerCase() === 'default' ? '' : text;
}

/** "Batch name (Course · Level · Session)", skipping blanks and DEFAULT placeholders. */
export function teachBatchLabel(batch: TeachBatch): string {
    const name = (batch.name ?? '').trim();
    const parts = [
        clean(batch.package_dto?.package_name),
        clean(batch.level?.level_name),
        clean(batch.session?.session_name),
    ].filter(Boolean);
    const path = parts.join(' · ');
    if (name && path) return `${name} (${path})`;
    return name || path || batch.id;
}

/**
 * - `batches` are the batches the user can access (institute details).
 * - If the page's course + level + session matches exactly one of them, use it.
 * - If it matches several (a parent batch and its named subgroups), offer those.
 * - If it matches none, offer the batches this chapter is in that the user can access.
 */
export function resolveTeachBatches(input: {
    batches: TeachBatch[];
    courseId: string;
    levelId: string;
    sessionId: string;
    chapterPackageSessionIds: string[];
}): TeachBatchChoice {
    const accessible = input.batches.filter((b) => b.status !== 'DELETED');
    const chapterIds = new Set(input.chapterPackageSessionIds);
    const inChapter = accessible.filter((b) => chapterIds.has(b.id));

    let inContext = accessible.filter(
        (b) =>
            b.package_dto?.id === input.courseId &&
            b.level?.id === input.levelId &&
            b.session?.id === input.sessionId
    );
    // When we know which batches the chapter is in, prefer the context batches among them.
    if (inChapter.length) {
        const narrowed = inContext.filter((b) => chapterIds.has(b.id));
        if (narrowed.length) inContext = narrowed;
    }
    // Unnamed child rows are internal (invite/default) rows, not real subgroups.
    if (inContext.length > 1) {
        const real = inContext.filter((b) => b.is_parent !== false || (b.name ?? '').trim());
        if (real.length) inContext = real;
    }

    if (inContext.length === 1) return { auto: inContext[0] ?? null, options: inContext };
    if (inContext.length > 1) return { auto: null, options: inContext };
    return { auto: null, options: inChapter };
}
