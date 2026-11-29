import { describe, expect, it } from 'vitest';
import {
    BOARD_BACKGROUND,
    BOARD_SCENE_MAX_BYTES,
    BOARD_SCENE_WARN_BYTES,
    customDataWithEmbed,
    embedLink,
    embedSourceKey,
    isBoardEmbedLink,
    parseScene,
    readEmbedData,
    sameEmbedState,
    sceneSizeLevel,
    serializeScene,
    utf8Bytes,
    withEmbedState,
} from '../board-scene';
import type { BoardEmbedData, SceneElementLike } from '../board-scene';

const deck: BoardEmbedData = {
    kind: 'deck',
    slide_id: 's1',
    chapter_id: 'c1',
    title: 'Fractions',
    source: { base_url: 'https://cdn.test/decks/1/' },
    state: { index: 0 },
};

function embedElement(
    id: string,
    data: unknown,
    extra: Record<string, unknown> = {}
): SceneElementLike {
    return {
        id,
        type: 'embeddable',
        isDeleted: false,
        customData: { vboard: data, other: 1 },
        ...extra,
    } as SceneElementLike;
}

describe('embed reference', () => {
    it('reads each kind and normalises its position', () => {
        expect(readEmbedData(embedElement('a', deck))).toEqual(deck);
        expect(
            readEmbedData(
                embedElement('b', {
                    kind: 'pdf',
                    slide_id: 's2',
                    title: 'Notes',
                    source: { file_id: 'file-1' },
                    state: { page: 3.9 },
                })
            )
        ).toEqual({
            kind: 'pdf',
            slide_id: 's2',
            chapter_id: null,
            title: 'Notes',
            source: { file_id: 'file-1' },
            state: { page: 3 },
        });
        expect(
            readEmbedData(
                embedElement('c', {
                    kind: 'video',
                    slide_id: 's3',
                    chapter_id: 'c3',
                    title: 'Clip',
                    source: { url: 'file-2', source_type: 'FILE_ID' },
                    state: { t: 12.34 },
                })
            )?.state
        ).toEqual({ t: 12.3 });
    });

    it('treats a missing or bad position as the start', () => {
        expect(readEmbedData(embedElement('a', { ...deck, state: undefined }))?.state).toEqual({
            index: 0,
        });
        expect(readEmbedData(embedElement('a', { ...deck, state: { index: -4 } }))?.state).toEqual({
            index: 0,
        });
        expect(readEmbedData(embedElement('a', { ...deck, state: { index: 'x' } }))?.state).toEqual(
            { index: 0 }
        );
    });

    it('rejects anything that is not one of ours', () => {
        expect(readEmbedData(null)).toBeNull();
        expect(
            readEmbedData({ id: 'r', type: 'rectangle', customData: { vboard: deck } })
        ).toBeNull();
        expect(readEmbedData({ id: 'e', type: 'embeddable' })).toBeNull();
        expect(readEmbedData(embedElement('e', { kind: 'quiz' }))).toBeNull();
        expect(readEmbedData(embedElement('e', { ...deck, source: {} }))).toBeNull();
    });

    it('builds and recognises the element link', () => {
        expect(embedLink('abc 1')).toBe('https://board.vacademy.io/c/abc%201');
        expect(isBoardEmbedLink(embedLink('abc'))).toBe(true);
        expect(isBoardEmbedLink('https://youtube.com/watch?v=1')).toBe(false);
        expect(isBoardEmbedLink(null)).toBe(false);
    });

    it('changes the position without touching the reference', () => {
        const moved = withEmbedState(deck, { index: 7 });
        expect(moved.state).toEqual({ index: 7 });
        expect(embedSourceKey(moved)).toBe(embedSourceKey(deck));
        expect(sameEmbedState(moved, deck)).toBe(false);
        expect(sameEmbedState(withEmbedState(deck, { index: 0 }), deck)).toBe(true);
        expect(customDataWithEmbed({ keep: true }, moved)).toEqual({ keep: true, vboard: moved });
    });
});

describe('scene (de)serialisation', () => {
    const stroke: SceneElementLike = { id: 'ink', type: 'freedraw', isDeleted: false };
    const view = { scrollX: 12.5, scrollY: -40, zoom: 1.5 };

    it('writes the spec shape and nothing volatile', () => {
        const json = serializeScene({
            elements: [stroke, embedElement('a', deck)],
            files: {},
            view,
        });
        const scene = JSON.parse(json);
        expect(Object.keys(scene).sort()).toEqual(['app_state', 'elements', 'files', 'v']);
        expect(scene.v).toBe(1);
        expect(scene.app_state).toEqual({
            view_background_color: BOARD_BACKGROUND,
            scroll_x: 12.5,
            scroll_y: -40,
            zoom: 1.5,
        });
        expect(scene.elements.map((e: SceneElementLike) => e.id)).toEqual(['ink', 'a']);
    });

    it('drops deleted elements and files no image uses', () => {
        const json = serializeScene({
            elements: [
                { id: 'gone', type: 'freedraw', isDeleted: true },
                { id: 'img', type: 'image', fileId: 'f1' },
                { id: 'oldimg', type: 'image', fileId: 'f2', isDeleted: true },
            ],
            files: { f1: { dataURL: 'a' }, f2: { dataURL: 'b' }, f3: { dataURL: 'c' } },
            view,
        });
        const scene = JSON.parse(json);
        expect(scene.elements.map((e: SceneElementLike) => e.id)).toEqual(['img']);
        expect(Object.keys(scene.files)).toEqual(['f1']);
    });

    it('saves where a lecture is NOW, not the delayed copy in customData', () => {
        const element = embedElement('a', deck);
        const json = serializeScene({
            elements: [element],
            files: {},
            view,
            liveEmbeds: (id) => (id === 'a' ? withEmbedState(deck, { index: 5 }) : null),
        });
        const saved = JSON.parse(json).elements[0];
        expect(saved.customData.vboard.state).toEqual({ index: 5 });
        expect(saved.customData.other).toBe(1);
        // The live element is not mutated.
        expect((element.customData as { vboard: BoardEmbedData }).vboard.state).toEqual({
            index: 0,
        });
    });

    it('round-trips through parseScene', () => {
        const json = serializeScene({
            elements: [stroke, embedElement('a', withEmbedState(deck, { index: 3 }))],
            files: {},
            view,
            background: 'rgb(255, 251, 230)',
        });
        const parsed = parseScene(json);
        expect(parsed.unreadable).toBe(false);
        expect(parsed.view).toEqual(view);
        expect(parsed.background).toBe('rgb(255, 251, 230)');
        expect(parsed.elements).toHaveLength(2);
        expect(readEmbedData(parsed.elements[1])?.state).toEqual({ index: 3 });
    });

    it('opens a new board empty and a damaged one empty but flagged', () => {
        expect(parseScene(null)).toMatchObject({ elements: [], view: null, unreadable: false });
        expect(parseScene('  ')).toMatchObject({ elements: [], unreadable: false });
        expect(parseScene('{not json')).toMatchObject({ elements: [], unreadable: true });
        expect(parseScene('[1,2]')).toMatchObject({ elements: [], unreadable: true });
    });

    it('ignores broken parts of an otherwise readable scene', () => {
        const parsed = parseScene(
            JSON.stringify({
                v: 1,
                elements: [
                    null,
                    { id: 1 },
                    { id: 'ok', type: 'text' },
                    { id: 'd', type: 'text', isDeleted: true },
                ],
                app_state: { scroll_x: 'a', zoom: 0 },
                files: 'nope',
            })
        );
        expect(parsed.elements.map((e) => e.id)).toEqual(['ok']);
        expect(parsed.view).toBeNull();
        expect(parsed.files).toEqual({});
        expect(parsed.background).toBe(BOARD_BACKGROUND);
    });
});

describe('scene size', () => {
    it('counts UTF-8 bytes as the server does', () => {
        expect(utf8Bytes('abc')).toBe(3);
        expect(utf8Bytes('é')).toBe(2);
        expect(utf8Bytes('क')).toBe(3);
        expect(utf8Bytes('😀')).toBe(4);
    });

    it('warns near the limit and refuses over it', () => {
        expect(BOARD_SCENE_MAX_BYTES).toBe(4194304);
        expect(sceneSizeLevel(10)).toBe('ok');
        expect(sceneSizeLevel(BOARD_SCENE_WARN_BYTES)).toBe('near');
        expect(sceneSizeLevel(BOARD_SCENE_MAX_BYTES)).toBe('near');
        expect(sceneSizeLevel(BOARD_SCENE_MAX_BYTES + 1)).toBe('over');
    });
});
