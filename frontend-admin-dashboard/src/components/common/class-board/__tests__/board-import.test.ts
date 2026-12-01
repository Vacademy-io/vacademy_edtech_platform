import { describe, expect, it } from 'vitest';
import { drawingBounds, importDrawing, readDrawingFile } from '../board-import';

function ids() {
    let n = 0;
    return () => `new-${++n}`;
}

const file = {
    isExcalidraw: true,
    elements: [
        {
            id: 'box',
            type: 'rectangle',
            x: 100,
            y: 100,
            width: 200,
            height: 100,
            index: 'a0',
            groupIds: ['g1'],
            boundElements: [
                { id: 'label', type: 'text' },
                { id: 'arrow', type: 'arrow' },
                { id: 'missing', type: 'arrow' },
            ],
            locked: true,
        },
        { id: 'label', type: 'text', x: 150, y: 130, width: 50, height: 20, containerId: 'box' },
        {
            id: 'arrow',
            type: 'arrow',
            x: 300,
            y: 150,
            width: 100,
            height: 0,
            groupIds: ['g1'],
            startBinding: { elementId: 'box', focus: 0, gap: 1 },
            endBinding: { elementId: 'nowhere', focus: 0, gap: 1 },
        },
        { id: 'pic', type: 'image', x: 0, y: 0, width: 50, height: 50, fileId: 'f1' },
        { id: 'gone', type: 'ellipse', x: 0, y: 0, width: 5, height: 5, isDeleted: true },
        {
            id: 'embed',
            type: 'embeddable',
            x: 0,
            y: 0,
            width: 900,
            height: 900,
            customData: { vboard: { kind: 'deck' } },
        },
        'junk',
    ],
    files: { f1: { id: 'f1', mimeType: 'image/png', dataURL: 'data:x' }, unused: { id: 'unused' } },
};

describe('a whiteboard slide added as drawing', () => {
    it('reads the slide editor file and drops what is deleted or damaged', () => {
        const drawing = readDrawingFile(file);
        expect(drawing?.elements.map((element) => element.id)).toEqual([
            'box',
            'label',
            'arrow',
            'pic',
            'embed',
        ]);
        expect(readDrawingFile(null)).toBeNull();
        expect(readDrawingFile({ elements: 'no' })).toBeNull();
        expect(readDrawingFile({ elements: [] })).toEqual({ elements: [], files: {} });
    });

    it('measures what it is centring', () => {
        expect(
            drawingBounds([
                { id: 'a', type: 'rectangle', x: 0, y: 0, width: 10, height: 10 },
                { id: 'b', type: 'line', x: 40, y: 30, width: -20, height: 5 },
            ])
        ).toEqual({ x: 0, y: 0, width: 40, height: 35 });
        expect(drawingBounds([])).toBeNull();
    });

    it('gives every element a new id and re-points what refers to another', () => {
        const drawing = readDrawingFile(file);
        if (!drawing) throw new Error('no drawing');
        const imported = importDrawing(drawing, { x: 0, y: 0 }, ids(), 1000);
        const byType = (type: string) => imported.elements.find((element) => element.type === type);
        const box = byType('rectangle');
        const label = byType('text');
        const arrow = byType('arrow');
        const pic = byType('image');

        // The board's own lecture embeds never come along.
        expect(imported.elements.map((element) => element.type)).toEqual([
            'rectangle',
            'text',
            'arrow',
            'image',
        ]);
        const oldIds = ['box', 'label', 'arrow', 'pic'];
        imported.elements.forEach((element) => expect(oldIds).not.toContain(element.id));
        expect(new Set(imported.ids).size).toBe(4);

        expect(label?.containerId).toBe(box?.id);
        expect(box?.boundElements).toEqual([
            { id: label?.id, type: 'text' },
            { id: arrow?.id, type: 'arrow' },
        ]);
        expect(arrow?.startBinding).toMatchObject({ elementId: box?.id });
        // A binding to something that is not part of the drawing is dropped.
        expect(arrow?.endBinding).toBeNull();
        expect(box?.locked).toBe(false);
        expect(box && 'index' in box).toBe(false);
    });

    it('groups the whole drawing, keeping its inner groups together', () => {
        const drawing = readDrawingFile(file);
        if (!drawing) throw new Error('no drawing');
        const imported = importDrawing(drawing, { x: 0, y: 0 }, ids(), 1000);
        imported.elements.forEach((element) => {
            const groups = element.groupIds as string[];
            expect(groups[groups.length - 1]).toBe(imported.groupId);
        });
        const [box, , arrow, pic] = imported.elements;
        expect((box?.groupIds as string[])[0]).toBe((arrow?.groupIds as string[])[0]);
        expect((box?.groupIds as string[])[0]).not.toBe('g1');
        expect(pic?.groupIds).toEqual([imported.groupId]);
    });

    it('centres the drawing on the given point', () => {
        const drawing = readDrawingFile(file);
        if (!drawing) throw new Error('no drawing');
        const imported = importDrawing(drawing, { x: 1000, y: 500 }, ids(), 1000);
        const bounds = drawingBounds(imported.elements);
        expect(bounds && bounds.x + bounds.width / 2).toBeCloseTo(1000);
        expect(bounds && bounds.y + bounds.height / 2).toBeCloseTo(500);
    });

    it('brings only the image files in use, under new ids', () => {
        const drawing = readDrawingFile(file);
        if (!drawing) throw new Error('no drawing');
        const imported = importDrawing(drawing, { x: 0, y: 0 }, ids(), 1000);
        const pic = imported.elements.find((element) => element.type === 'image');
        const fileIds = Object.keys(imported.files);
        expect(fileIds).toEqual([pic?.fileId]);
        expect(fileIds[0]).not.toBe('f1');
        expect(imported.files[fileIds[0] as string]).toMatchObject({
            id: fileIds[0],
            dataURL: 'data:x',
        });
    });
});
