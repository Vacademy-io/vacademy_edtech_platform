/**
 * Branch lectures — pure rules shared by every screen that lists or opens a
 * lecture (chapter). No React, no network: see content-scope.test.ts.
 *
 * THE GATE: everything here starts from a `ContentScope`. When the institute
 * setting is off, the lookup failed, or the answer is malformed, the scope is
 * `CONTENT_SCOPE_OFF` and every function below returns its "nothing changes"
 * value (`'default'` access, `null` tag, `null` batch options). Callers never
 * test the setting themselves, so a screen cannot show branch-lecture UI for
 * an institute that has not turned it on.
 */

export interface ContentScope {
    /** Institute setting CONTENT_OWNERSHIP_SETTING.branchLectures. */
    enabled: boolean;
    /** The signed-in user may edit only lectures that live entirely in `batchIds`. */
    restricted: boolean;
    /** Granted batch (package session) ids. Empty unless `restricted`. */
    batchIds: string[];
    /**
     * Restricted, and the user's role may change shared content
     * (CONTENT_OWNERSHIP_SETTING.sharedContentRoles): a lecture any granted
     * batch uses is editable, and so are subjects and modules. Lectures used
     * only by other batches stay read-only. Always false unless `restricted`.
     */
    sharedContent: boolean;
}

export const CONTENT_SCOPE_OFF: ContentScope = Object.freeze({
    enabled: false,
    restricted: false,
    batchIds: Object.freeze([]) as unknown as string[],
    sharedContent: false,
});

/**
 * Turns the server answer into a ContentScope. Anything that is not an explicit
 * `enabled: true` becomes CONTENT_SCOPE_OFF.
 */
export function normalizeContentScope(raw: unknown): ContentScope {
    if (!raw || typeof raw !== 'object') return CONTENT_SCOPE_OFF;
    const data = raw as {
        enabled?: unknown;
        restricted?: unknown;
        batch_ids?: unknown;
        shared_content?: unknown;
    };
    if (data.enabled !== true) return CONTENT_SCOPE_OFF;
    const restricted = data.restricted === true;
    const batchIds =
        restricted && Array.isArray(data.batch_ids)
            ? data.batch_ids.filter((id): id is string => typeof id === 'string' && id !== '')
            : [];
    return {
        enabled: true,
        restricted,
        batchIds,
        sharedContent: restricted && data.shared_content === true,
    };
}

/**
 * - `default`: no branch-lecture rule applies to this user — behave as before.
 * - `own`: every batch the lecture is in is one of the user's batches — editable.
 * - `shared`: the lecture is also in a batch outside the user's — read-only.
 *
 * With `sharedContent`, a lecture is `own` (editable) when ANY of its batches
 * is the user's, and `shared` only when it is used by other batches alone.
 */
export type LectureAccess = 'default' | 'own' | 'shared';

/**
 * `lectureBatchIds` is the lecture's `chapter_in_package_sessions`. When it is
 * unknown or empty a restricted user gets `shared` (read-only): the server
 * decides for real, and guessing "own" would show edit buttons that then fail.
 */
export function resolveLectureAccess(
    scope: ContentScope,
    lectureBatchIds: readonly string[] | null | undefined
): LectureAccess {
    if (!scope.enabled || !scope.restricted) return 'default';
    if (!lectureBatchIds || lectureBatchIds.length === 0) return 'shared';
    const granted = new Set(scope.batchIds);
    if (scope.sharedContent) {
        return lectureBatchIds.some((id) => granted.has(id)) ? 'own' : 'shared';
    }
    return lectureBatchIds.every((id) => granted.has(id)) ? 'own' : 'shared';
}

/** The per-role flags the course screens already consult, resolved for one lecture. */
export interface LectureFlags {
    /** Course-level read-only (teacher on a published course). */
    readOnly: boolean;
    /** Shows the lecture's action menu. */
    canEditStructure: boolean;
    /** Edit / rename. */
    canEditAllowed: boolean;
    /** Delete. */
    canDeleteAllowed: boolean;
    /** "Add slide" inside the lecture. */
    showAddSlide: boolean;
    /** Drag handle that moves the lecture among the others. */
    canReorder: boolean;
}

/**
 * `default` returns `base` itself, untouched. `own` opens the lecture up
 * (the role's "hide Add Slide" switch is still respected); `shared` closes it.
 * Moving a lecture among the others is not offered to restricted users: the
 * order is saved for the whole list, which includes lectures they cannot touch.
 */
export function applyLectureAccess(base: LectureFlags, access: LectureAccess): LectureFlags {
    if (access === 'default') return base;
    if (access === 'own') {
        return {
            readOnly: false,
            canEditStructure: true,
            canEditAllowed: true,
            canDeleteAllowed: true,
            showAddSlide: base.showAddSlide,
            canReorder: false,
        };
    }
    return {
        readOnly: true,
        canEditStructure: false,
        canEditAllowed: false,
        canDeleteAllowed: false,
        showAddSlide: false,
        canReorder: false,
    };
}

export type LectureScopeTag =
    | { kind: 'shared' }
    | { kind: 'only-this-batch' }
    | { kind: 'only-batches'; count: number };

/**
 * The small tag on a lecture card / row.
 *
 * Restricted viewer (their batch list is all they can see of the course):
 *   shared lecture → "Shared"; own lecture → "Only this batch" / "Only N batches".
 * Everyone else (sees every batch of the course):
 *   in the current batch only → "Only this batch" (no tag when the course has
 *   just that one batch); in every batch of the course → "Shared"; otherwise
 *   "Only N batches".
 */
export function lectureScopeTag(input: {
    scope: ContentScope;
    lectureBatchIds: readonly string[] | null | undefined;
    currentBatchId: string | null | undefined;
    /** Every batch of the course the viewer can see. */
    courseBatchIds: readonly string[];
}): LectureScopeTag | null {
    const { scope, currentBatchId, courseBatchIds } = input;
    if (!scope.enabled) return null;
    const linked = Array.from(new Set(input.lectureBatchIds ?? []));
    if (linked.length === 0) return null;

    const onlyHere = linked.length === 1 && (!currentBatchId || linked[0] === currentBatchId);

    if (scope.restricted) {
        // Used by any batch outside theirs: "Shared", even when they may edit it.
        const granted = new Set(scope.batchIds);
        if (linked.some((id) => !granted.has(id))) return { kind: 'shared' };
        return onlyHere
            ? { kind: 'only-this-batch' }
            : { kind: 'only-batches', count: linked.length };
    }

    if (onlyHere) {
        const courseHasOtherBatches = courseBatchIds.some((id) => id !== linked[0]);
        return courseHasOtherBatches ? { kind: 'only-this-batch' } : null;
    }
    const linkedSet = new Set(linked);
    const inEveryCourseBatch =
        courseBatchIds.length > 0 && courseBatchIds.every((id) => linkedSet.has(id));
    return inEveryCourseBatch ? { kind: 'shared' } : { kind: 'only-batches', count: linked.length };
}

export interface LectureBatchOptions {
    /** False when the batch that is open is not one of the user's batches. */
    canAdd: boolean;
    /** The batch that is open — the default home of a new lecture. */
    currentBatchId: string;
    /**
     * The user's batches in this course, offered as "All my batches". Null when
     * that would be the same single batch.
     */
    allMyBatchIds: string[] | null;
}

/**
 * Where a restricted user may put a new lecture. Null means "not restricted":
 * the add-lecture dialog keeps its usual batch selection. Never returns a
 * batch outside `scope.batchIds`.
 */
export function lectureBatchOptions(input: {
    scope: ContentScope;
    currentBatchId: string | null | undefined;
    /** Every batch of the course the viewer can see. */
    courseBatchIds: readonly string[];
}): LectureBatchOptions | null {
    const { scope } = input;
    if (!scope.enabled || !scope.restricted) return null;
    const currentBatchId = input.currentBatchId ?? '';
    const granted = new Set(scope.batchIds);
    const canAdd = currentBatchId !== '' && granted.has(currentBatchId);
    if (!canAdd) return { canAdd: false, currentBatchId, allMyBatchIds: null };
    const mine = Array.from(new Set(input.courseBatchIds)).filter((id) => granted.has(id));
    if (!mine.includes(currentBatchId)) mine.unshift(currentBatchId);
    return { canAdd: true, currentBatchId, allMyBatchIds: mine.length > 1 ? mine : null };
}

/**
 * Batch ids to send when a restricted user saves an existing (own) lecture:
 * it stays where it is. Only ids inside the grants are ever sent, except for a
 * `sharedContent` user saving a lecture that also has other batches: then
 * every batch it is in is kept, so a save never takes it away from them.
 */
export function keepLectureBatchIds(
    scope: ContentScope,
    lectureBatchIds: readonly string[] | null | undefined,
    currentBatchId: string | null | undefined
): string[] {
    const granted = new Set(scope.batchIds);
    const linked = Array.from(new Set(lectureBatchIds ?? [])).filter((id) => id !== '');
    if (scope.sharedContent && linked.some((id) => granted.has(id))) return linked;
    const kept = linked.filter((id) => granted.has(id));
    if (kept.length > 0) return kept;
    return currentBatchId && granted.has(currentBatchId) ? [currentBatchId] : [];
}
