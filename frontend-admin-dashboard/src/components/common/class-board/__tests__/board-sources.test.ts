import { describe, expect, it } from 'vitest';
import { CONTENT_SCOPE_OFF } from '@/lib/content-scope';
import type { ContentScope } from '@/lib/content-scope';
import { boardItemForSlide } from '../board-library';
import type { BoardLibraryItem } from '../board-library';
import { readEmbedData } from '../board-scene';
import {
    RECENT_LIMIT,
    boardSources,
    pushRecent,
    readRecent,
    recentKey,
    recentToStore,
    scopedSourceIds,
    sourceReachable,
    withSourceBatch,
} from '../board-sources';

const batch = (id: string, course: string, name = '', extra: Record<string, unknown> = {}) => ({
    id,
    name,
    level: { id: `l-${id}`, level_name: 'DEFAULT' },
    session: { id: `s-${id}`, session_name: '2026' },
    package_dto: { id: `c-${course}`, package_name: course },
    ...extra,
});
const BATCHES = [
    batch('b2', 'Physics', 'Evening'),
    batch('b1', 'Maths'),
    batch('b3', 'Chemistry'),
    batch('gone', 'Old', '', { status: 'DELETED' }),
    batch('b1', 'Maths'),
    { id: 'broken' },
];
const restricted = (ids: string[]): ContentScope => ({
    enabled: true,
    restricted: true,
    batchIds: ids,
    sharedContent: false,
});

describe('where the drawer can take content from', () => {
    it('lists every batch the user has, the board one first, then by name', () => {
        const sources = boardSources({
            batches: BATCHES,
            scope: CONTENT_SCOPE_OFF,
            boardBatchId: 'b1',
        });
        expect(sources.map((source) => source.packageSessionId)).toEqual(['b1', 'b3', 'b2']);
        expect(sources[0]).toEqual({
            packageSessionId: 'b1',
            courseId: 'c-Maths',
            levelId: 'l-b1',
            sessionId: 's-b1',
            courseName: 'Maths',
            label: 'Maths · 2026',
            own: true,
        });
        expect(sources[2]?.label).toBe('Physics · 2026 (Evening)');
    });

    it('narrows a restricted user to their own batches, as the course list does', () => {
        const sources = boardSources({
            batches: BATCHES,
            scope: restricted(['b3']),
            boardBatchId: 'b1',
        });
        // Their batch, plus the board they already have open. Never b2.
        expect(sources.map((source) => source.packageSessionId)).toEqual(['b1', 'b3']);
        expect(scopedSourceIds(restricted(['b3']))).toEqual(['b3']);
    });

    it('narrows nothing when the rule is off, the user is not restricted, or no grant is listed', () => {
        expect(scopedSourceIds(CONTENT_SCOPE_OFF)).toBeNull();
        expect(scopedSourceIds({
                enabled: true,
                restricted: false,
                batchIds: [],
                sharedContent: false,
            })).toBeNull();
        expect(scopedSourceIds(restricted([]))).toBeNull();
        expect(
            boardSources({ batches: null, scope: CONTENT_SCOPE_OFF, boardBatchId: 'b1' })
        ).toEqual([]);
    });
});

describe('the source batch on a placed item', () => {
    const item = boardItemForSlide(
        {
            id: 's1',
            title: 'Deck',
            source_type: 'DOCUMENT',
            document_slide: { type: 'PPT_ANIM', data: 'u/' },
        },
        'c1'
    ) as BoardLibraryItem;

    it('is recorded on the element data and read back', () => {
        const placed = withSourceBatch(item, 'b2');
        expect(placed.data).toMatchObject({
            slide_id: 's1',
            chapter_id: 'c1',
            package_session_id: 'b2',
        });
        expect(
            readEmbedData({ id: 'e', type: 'embeddable', customData: { vboard: placed.data } })
        ).toEqual(placed.data);
        // Nothing to record: the item is left as it is.
        expect(withSourceBatch(item, '')).toBe(item);
    });

    it('is absent on items saved before, and stays absent', () => {
        const read = readEmbedData({
            id: 'e',
            type: 'embeddable',
            customData: { vboard: item.data },
        });
        expect(read && 'package_session_id' in read).toBe(false);
    });
});

describe('recent items', () => {
    const make = (id: string): BoardLibraryItem =>
        boardItemForSlide(
            {
                id,
                title: id,
                source_type: 'DOCUMENT',
                document_slide: { type: 'PDF', data: `f-${id}` },
            },
            'c1'
        ) as BoardLibraryItem;

    it('keeps the newest first, once each, capped', () => {
        let list = pushRecent([], { item: make('a'), packageSessionId: 'b1' });
        list = pushRecent(list, { item: make('b'), packageSessionId: 'b1' });
        list = pushRecent(list, { item: make('a'), packageSessionId: 'b2' });
        expect(list.map((entry) => entry.item.slideId)).toEqual(['a', 'b']);
        expect(list[0]?.packageSessionId).toBe('b2');
        for (let i = 0; i < 10; i += 1) {
            list = pushRecent(list, { item: make(`n${i}`), packageSessionId: 'b1' });
        }
        expect(list).toHaveLength(RECENT_LIMIT);
    });

    it('survives storage and drops anything malformed', () => {
        const drawing: BoardLibraryItem = {
            slideId: 'p',
            chapterId: null,
            title: 'Board work',
            kind: 'presentation',
            type: 'presentation',
            filter: 'other',
            data: null,
            drawingFileId: 'file-1',
        };
        const stored = JSON.stringify([
            { item: make('a'), packageSessionId: 'b1' },
            { item: drawing, packageSessionId: 'b2' },
            { item: make('x') },
            { item: { ...make('y'), kind: 'hologram' }, packageSessionId: 'b1' },
            { item: { ...make('z'), data: { kind: 'pdf' } }, packageSessionId: 'b1' },
            'junk',
        ]);
        const list = readRecent(stored);
        expect(list.map((entry) => entry.item.slideId)).toEqual(['a', 'p']);
        expect(list[0]?.item).toEqual(make('a'));
        expect(list[1]?.item).toEqual(drawing);
        expect(readRecent('{oops')).toEqual([]);
        expect(readRecent('{"a":1}')).toEqual([]);
        expect(readRecent(null)).toEqual([]);
    });

    it('stores an item at its start', () => {
        const moved = { ...make('a') };
        moved.data = {
            ...(moved.data as NonNullable<BoardLibraryItem['data']>),
            state: { page: 7 },
        } as never;
        expect(recentToStore({ item: moved, packageSessionId: 'b1' }).item.data?.state).toEqual({
            page: 0,
        });
    });

    it('is kept per user and institute', () => {
        expect(recentKey('u1', 'i1')).not.toBe(recentKey('u2', 'i1'));
        expect(recentKey('u1', 'i1')).not.toBe(recentKey('u1', 'i2'));
    });
});

describe('whether a placed item can be read where it came from', () => {
    const ask = (sourceId: string | undefined, scope: ContentScope) =>
        sourceReachable({ sourceId, batches: BATCHES, scope, boardBatchId: 'b1' });

    it('always can for the board own batch, and for any batch an unrestricted user sees', () => {
        expect(ask(undefined, restricted(['b1']))).toBe(true);
        expect(ask('b1', restricted(['b9']))).toBe(true);
        expect(ask('b2', CONTENT_SCOPE_OFF)).toBe(true);
    });

    it('cannot for a batch outside a restricted user own batches, or one they do not see', () => {
        expect(ask('b2', restricted(['b1']))).toBe(false);
        expect(ask('b2', restricted(['b1', 'b2']))).toBe(true);
        expect(ask('unknown', CONTENT_SCOPE_OFF)).toBe(false);
        expect(ask('gone', CONTENT_SCOPE_OFF)).toBe(false);
    });
});
