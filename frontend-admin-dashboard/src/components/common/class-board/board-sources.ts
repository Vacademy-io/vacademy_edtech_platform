import type { ContentScope } from '@/lib/content-scope';
import type { BoardLibraryItem } from './board-library';
import { BOARD_EMBED_KINDS, readEmbedData } from './board-scene';

/**
 * Where the content drawer can take content from: every course + batch the
 * signed-in user can open, with the board's own batch first — and the short
 * "Recent" list of what they last placed. Pure — see the tests.
 *
 * Access: the list starts from the batches the institute screens already give
 * this user, and a user limited to their own batches (branch lectures) is
 * narrowed to those — the same rule the course list applies. Nothing here can
 * widen what a user sees.
 */

export interface SourceBatchLike {
    id: string;
    status?: string | null;
    name?: string | null;
    level?: { id?: string | null; level_name?: string | null } | null;
    session?: { id?: string | null; session_name?: string | null } | null;
    package_dto?: { id?: string | null; package_name?: string | null } | null;
}

export interface BoardSource {
    packageSessionId: string;
    courseId: string;
    levelId: string;
    sessionId: string;
    courseName: string;
    /** "Course · Level · Session (Batch name)", skipping placeholders. */
    label: string;
    /** The batch the open board belongs to. */
    own: boolean;
}

function clean(value: string | null | undefined): string {
    const text = (value ?? '').trim();
    return text.toLowerCase() === 'default' ? '' : text;
}

function labelOf(batch: SourceBatchLike): string {
    const path = [
        clean(batch.package_dto?.package_name),
        clean(batch.level?.level_name),
        clean(batch.session?.session_name),
    ]
        .filter(Boolean)
        .join(' · ');
    const name = (batch.name ?? '').trim();
    if (name && path) return `${path} (${name})`;
    return path || name || batch.id;
}

/**
 * The batch ids a restricted user is narrowed to, or null when no narrowing
 * applies — the course list's own rule (an empty grant list narrows nothing
 * there either; the server stays the judge).
 */
export function scopedSourceIds(scope: ContentScope): string[] | null {
    if (!scope.enabled || !scope.restricted) return null;
    if (scope.batchIds.length === 0) return null;
    return [...scope.batchIds];
}

export function boardSources(input: {
    batches: readonly SourceBatchLike[] | null | undefined;
    scope: ContentScope;
    boardBatchId: string;
}): BoardSource[] {
    const scoped = scopedSourceIds(input.scope);
    const allowed = scoped ? new Set(scoped) : null;
    const seen: Record<string, true> = {};
    const sources: BoardSource[] = [];
    (input.batches || []).forEach((batch) => {
        if (!batch || !batch.id || seen[batch.id]) return;
        if ((batch.status || '').toUpperCase() === 'DELETED') return;
        const courseId = batch.package_dto?.id || '';
        if (!courseId) return;
        const own = batch.id === input.boardBatchId;
        // The board's own batch is always there: the board is open for it.
        if (!own && allowed && !allowed.has(batch.id)) return;
        seen[batch.id] = true;
        sources.push({
            packageSessionId: batch.id,
            courseId,
            levelId: batch.level?.id || '',
            sessionId: batch.session?.id || '',
            courseName: clean(batch.package_dto?.package_name),
            label: labelOf(batch),
            own,
        });
    });
    return sources.sort((a, b) => {
        if (a.own !== b.own) return a.own ? -1 : 1;
        return a.label.localeCompare(b.label);
    });
}

/**
 * Whether this user can read the batch a placed item was taken from. An item
 * with no batch of its own is from the board's batch, which is always open.
 * Same rule as boardSources() above.
 */
export function sourceReachable(input: {
    sourceId: string | null | undefined;
    batches: readonly SourceBatchLike[] | null | undefined;
    scope: ContentScope;
    boardBatchId: string;
}): boolean {
    const { sourceId } = input;
    if (!sourceId || sourceId === input.boardBatchId) return true;
    return boardSources(input).some((source) => source.packageSessionId === sourceId);
}

/* ── Recent ────────────────────────────────────────────────────────────── */

export const RECENT_LIMIT = 6;

export interface RecentItem {
    item: BoardLibraryItem;
    /** The batch it was taken from. */
    packageSessionId: string;
}

export function recentKey(userId: string, instituteId: string): string {
    return `vboard.recent.${instituteId || 'none'}.${userId || 'anon'}`;
}

function sameRecent(a: RecentItem, b: RecentItem): boolean {
    return a.item.slideId === b.item.slideId && a.item.chapterId === b.item.chapterId;
}

/** `added` first, without its older copy, capped. */
export function pushRecent(list: readonly RecentItem[], added: RecentItem): RecentItem[] {
    return [added, ...list.filter((entry) => !sameRecent(entry, added))].slice(0, RECENT_LIMIT);
}

function isRecord(value: unknown): value is Record<string, unknown> {
    return !!value && typeof value === 'object' && !Array.isArray(value);
}

/**
 * Reads what was stored. Anything that is not a well-formed item (an older
 * shape, a hand-edited value) is dropped: the list is a convenience, never a
 * source of truth.
 */
export function readRecent(raw: string | null | undefined): RecentItem[] {
    if (!raw) return [];
    let parsed: unknown;
    try {
        parsed = JSON.parse(raw);
    } catch (e) {
        return [];
    }
    if (!Array.isArray(parsed)) return [];
    const list: RecentItem[] = [];
    parsed.forEach((entry) => {
        if (!isRecord(entry) || !isRecord(entry.item)) return;
        const item = entry.item;
        const packageSessionId =
            typeof entry.packageSessionId === 'string' ? entry.packageSessionId : '';
        if (typeof item.slideId !== 'string' || !item.slideId || !packageSessionId) return;
        if (typeof item.type !== 'string' || typeof item.filter !== 'string') return;
        const title = typeof item.title === 'string' ? item.title : '';
        const chapterId = typeof item.chapterId === 'string' ? item.chapterId : null;
        if (item.kind === 'presentation') {
            if (typeof item.drawingFileId !== 'string' || !item.drawingFileId) return;
            list.push({
                packageSessionId,
                item: {
                    slideId: item.slideId,
                    chapterId,
                    title,
                    kind: 'presentation',
                    type: 'presentation',
                    filter: 'other',
                    data: null,
                    drawingFileId: item.drawingFileId,
                },
            });
            return;
        }
        if (BOARD_EMBED_KINDS.indexOf(item.kind as never) < 0) return;
        const data = readEmbedData({
            id: 'recent',
            type: 'embeddable',
            customData: { vboard: item.data },
        });
        if (!data || data.kind !== item.kind) return;
        list.push({
            packageSessionId,
            item: {
                slideId: item.slideId,
                chapterId,
                title,
                kind: data.kind,
                type: item.type as BoardLibraryItem['type'],
                filter: item.filter as BoardLibraryItem['filter'],
                data,
            },
        });
    });
    return list.slice(0, RECENT_LIMIT);
}

/** A recent item always opens at the start, whatever position it was stored with. */
export function recentToStore(entry: RecentItem): RecentItem {
    const data = entry.item.data;
    if (!data) return entry;
    const fresh = boardItemResetState(entry.item);
    return { ...entry, item: fresh };
}

function boardItemResetState(item: BoardLibraryItem): BoardLibraryItem {
    const data = item.data;
    if (!data) return item;
    switch (data.kind) {
        case 'deck':
            return { ...item, data: { ...data, state: { index: 0 } } };
        case 'pdf':
            return { ...item, data: { ...data, state: { page: 0 } } };
        case 'video':
        case 'youtube':
        case 'audio':
            return { ...item, data: { ...data, state: { t: 0 } } };
        case 'html':
        case 'doc':
            return { ...item, data: { ...data, state: { y: 0 } } };
        case 'question':
        case 'quiz':
            return { ...item, data: { ...data, state: { index: 0, revealed: false } } };
        default:
            return item;
    }
}

/** The item as it is stored on the element: with the batch it was taken from. */
export function withSourceBatch(
    item: BoardLibraryItem,
    packageSessionId: string
): BoardLibraryItem {
    if (!item.data || !packageSessionId) return item;
    return { ...item, data: { ...item.data, package_session_id: packageSessionId } };
}
