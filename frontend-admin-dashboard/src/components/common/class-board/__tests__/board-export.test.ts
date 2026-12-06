import { describe, expect, it } from 'vitest';
import {
    EXPORT_IMAGE_MAX_SIDE,
    containRect,
    exportEmbedIds,
    exportFileId,
    exportImageSize,
    isStockScene,
    presentationFile,
    presentationSlidePayload,
    selectExportElements,
    toStockScene,
} from '../board-export';
import type { SceneElementLike } from '../board-scene';

const deckData = {
    kind: 'deck',
    slide_id: 's1',
    chapter_id: 'c1',
    title: 'Forces',
    source: { base_url: 'https://cdn.test/d/' },
    state: { index: 2 },
};

function el(id: string, type: string, extra: Record<string, unknown> = {}): SceneElementLike {
    return { id, type, isDeleted: false, ...extra } as SceneElementLike;
}

const embed = el('deck', 'embeddable', {
    x: 10,
    y: 20,
    width: 400,
    height: 300,
    angle: 0.25,
    index: 'a0',
    groupIds: ['g1'],
    frameId: null,
    version: 7,
    link: 'https://board.vacademy.io/c/s1',
    customData: { vboard: deckData },
    strokeColor: 'transparent',
});
const ink = el('ink', 'freedraw', { index: 'a2', x: 0, y: 0 });
const image = { dataURL: 'data:image/png;base64,AAAA', mimeType: 'image/png' };

describe('export selection', () => {
    const shape = el('shape', 'rectangle', { boundElements: [{ id: 'label', type: 'text' }] });
    const label = el('label', 'text', { containerId: 'shape' });
    const g1 = el('g1a', 'ellipse', { groupIds: ['grp'] });
    const g2 = el('g1b', 'ellipse', { groupIds: ['grp'] });
    const all = [embed, shape, label, g1, g2, ink, el('gone', 'freedraw', { isDeleted: true })];

    it('takes everything live when nothing is selected', () => {
        expect(selectExportElements(all, []).map((e) => e.id)).toEqual([
            'deck',
            'shape',
            'label',
            'g1a',
            'g1b',
            'ink',
        ]);
        expect(selectExportElements(all, null)).toHaveLength(6);
    });

    it('takes only the selection, keeping the board order', () => {
        expect(selectExportElements(all, ['ink', 'deck']).map((e) => e.id)).toEqual([
            'deck',
            'ink',
        ]);
    });

    it('brings the text inside a selected shape and the rest of a selected group', () => {
        expect(selectExportElements(all, ['shape']).map((e) => e.id)).toEqual(['shape', 'label']);
        expect(selectExportElements(all, ['g1a']).map((e) => e.id)).toEqual(['g1a', 'g1b']);
    });

    it('never takes deleted elements', () => {
        expect(selectExportElements(all, ['gone'])).toEqual([]);
    });

    it('lists the lectures that need a picture', () => {
        expect(exportEmbedIds(all)).toEqual(['deck']);
    });
});

describe('embeds become images', () => {
    it('keeps id, geometry, angle, order key, groups and frame; drops everything of ours', () => {
        const scene = toStockScene({
            elements: [embed, ink],
            files: {},
            images: { deck: image },
            now: 1000,
        });
        expect(scene.elements.map((e) => e.id)).toEqual(['deck', 'ink']);
        const out = scene.elements[0] as unknown as Record<string, unknown>;
        expect(out).toMatchObject({
            id: 'deck',
            type: 'image',
            x: 10,
            y: 20,
            width: 400,
            height: 300,
            angle: 0.25,
            index: 'a0',
            groupIds: ['g1'],
            frameId: null,
            fileId: exportFileId('deck'),
            status: 'saved',
            scale: [1, 1],
            crop: null,
            link: null,
            version: 8,
        });
        expect('customData' in out).toBe(false);
        expect(scene.files[exportFileId('deck')]).toMatchObject({
            id: exportFileId('deck'),
            mimeType: 'image/png',
            dataURL: image.dataURL,
            created: 1000,
        });
        expect(isStockScene(scene.elements)).toBe(true);
        // The ink above it is passed through untouched (same object).
        expect(scene.elements[1]).toBe(ink);
    });

    it('does not modify the board elements', () => {
        const before = JSON.stringify(embed);
        toStockScene({ elements: [embed], files: {}, images: { deck: image }, now: 1 });
        expect(JSON.stringify(embed)).toBe(before);
        expect(isStockScene([embed])).toBe(false);
    });

    it('keeps several lectures in their stacking order with ink between and above', () => {
        const second = el('pdf', 'embeddable', {
            index: 'a1',
            customData: {
                vboard: { ...deckData, kind: 'pdf', source: { file_id: 'f' }, state: { page: 1 } },
            },
        });
        const scene = toStockScene({
            elements: [embed, second, ink],
            files: {},
            images: { deck: image, pdf: image },
            now: 1,
        });
        expect(scene.elements.map((e) => `${e.id}:${e.type}`)).toEqual([
            'deck:image',
            'pdf:image',
            'ink:freedraw',
        ]);
        expect(Object.keys(scene.files).sort()).toEqual(['vboard-deck', 'vboard-pdf']);
    });

    it('still exports stock content when a picture is missing', () => {
        const scene = toStockScene({ elements: [embed], files: {}, images: {}, now: 1 });
        expect(scene.elements[0]).toMatchObject({
            id: 'deck',
            type: 'rectangle',
            x: 10,
            width: 400,
        });
        expect(isStockScene(scene.elements)).toBe(true);
        expect(scene.files).toEqual({});
    });

    it('carries only the pictures the exported images use', () => {
        const picture = el('img', 'image', { fileId: 'f1' });
        const scene = toStockScene({
            elements: [picture],
            files: { f1: { dataURL: 'a' }, f2: { dataURL: 'b' } },
            images: {},
            now: 1,
        });
        expect(Object.keys(scene.files)).toEqual(['f1']);
    });

    it('cuts links to elements that were left out of a selection export', () => {
        const label = el('label', 'text', { containerId: 'shape', frameId: 'frame' });
        const arrowTarget = el('box', 'rectangle', {
            boundElements: [
                { id: 'arrow', type: 'arrow' },
                { id: 'kept', type: 'text' },
            ],
        });
        const kept = el('kept', 'text', { containerId: 'box' });
        const scene = toStockScene({
            elements: [label, arrowTarget, kept],
            files: {},
            images: {},
            now: 1,
        });
        expect(scene.elements[0]).toMatchObject({ containerId: null, frameId: null });
        expect(
            (scene.elements[1] as unknown as { boundElements: unknown[] }).boundElements
        ).toEqual([{ id: 'kept', type: 'text' }]);
        expect(scene.elements[2]).toBe(kept);
    });
});

describe('the uploaded file and the slide payload', () => {
    it('is the file the slide editor reads', () => {
        const file = presentationFile({ elements: [ink], files: {} }, 'white', 42);
        expect(file).toEqual({
            isExcalidraw: true,
            elements: [ink],
            files: {},
            appState: { viewBackgroundColor: 'white' },
            lastModified: 42,
        });
    });

    it('creates a draft with no published file', () => {
        expect(
            presentationSlidePayload({
                slideId: 'slide',
                documentId: 'doc',
                title: 'Monday board',
                fileId: 'file-1',
                publish: false,
            })
        ).toEqual({
            id: 'slide',
            title: 'Monday board',
            image_file_id: '',
            description: '',
            slide_order: null,
            document_slide: {
                id: 'doc',
                type: 'PRESENTATION',
                data: 'file-1',
                title: 'Monday board',
                cover_file_id: '',
                total_pages: 1,
                published_data: null,
                published_document_total_pages: 1,
            },
            status: 'DRAFT',
            new_slide: true,
            notify: false,
        });
    });

    it('"publish now" points data and published_data at the same file', () => {
        const payload = presentationSlidePayload({
            slideId: 's',
            documentId: 'd',
            title: 't',
            fileId: 'f',
            publish: true,
        });
        expect(payload.status).toBe('PUBLISHED');
        expect(payload.document_slide.data).toBe('f');
        expect(payload.document_slide.published_data).toBe('f');
    });
});

describe('picture sizing', () => {
    it('caps the long side and keeps the proportions', () => {
        expect(exportImageSize(400, 300)).toEqual({ width: EXPORT_IMAGE_MAX_SIDE, height: 1200 });
        expect(exportImageSize(300, 600)).toEqual({ width: 800, height: 1600 });
        expect(exportImageSize(0, NaN)).toEqual({ width: 1600, height: 900 });
    });

    it('fits content whole inside the picture', () => {
        expect(containRect({ width: 1600, height: 900 }, 4 / 3)).toEqual({
            x: 200,
            y: 0,
            width: 1200,
            height: 900,
        });
        expect(containRect({ width: 900, height: 1600 }, 16 / 9)).toMatchObject({
            x: 0,
            width: 900,
            height: 506,
        });
    });
});

describe('export of the kinds added later', () => {
    const placed = (id: string, vboard: Record<string, unknown>) =>
        el(id, 'embeddable', {
            x: 0,
            y: 0,
            width: 320,
            height: 240,
            link: `https://board.vacademy.io/c/${id}`,
            customData: { vboard },
        });
    const question = placed('q', {
        kind: 'question',
        slide_id: 's5',
        chapter_id: 'c1',
        title: 'Q1',
        source: {},
        state: { index: 0, revealed: false },
    });
    const card = placed('card', {
        kind: 'card',
        slide_id: 's6',
        chapter_id: 'c1',
        title: 'Homework',
        source: { slide_type: 'ASSIGNMENT', doc_type: '' },
        state: {},
    });
    const future = placed('future', { kind: 'hologram', title: 'From a newer app' });

    it('asks for a picture of every placed item, known kind or not', () => {
        expect(exportEmbedIds([question, ink, card, future])).toEqual(['q', 'card', 'future']);
    });

    it('never leaves a board item in the exported slide', () => {
        const scene = toStockScene({
            elements: [question, card, future, ink],
            files: {},
            images: { q: image, card: image },
            now: 5,
        });
        expect(isStockScene(scene.elements)).toBe(true);
        expect(scene.elements.map((element) => element.type)).toEqual([
            'image',
            'image',
            // No picture was made for it: a plain box, never a failure.
            'rectangle',
            'freedraw',
        ]);
        expect(Object.keys(scene.files)).toEqual([exportFileId('q'), exportFileId('card')]);
    });
});
