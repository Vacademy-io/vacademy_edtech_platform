import { describe, expect, it } from 'vitest';
import {
    INK_FORMAT_VERSION,
    appendPoint,
    buildInkPages,
    createStroke,
    eraseAt,
    hitTestStroke,
    parseStrokes,
    serializeStrokes,
    serializeStrokesWithinLimit,
    toNormalizedPoint,
} from '../ink-model';
import type { InkStroke } from '../ink-model';

const RED = '#dc2626'; // design-lint-ignore: canvas ink data in a test

describe('toNormalizedPoint', () => {
    const box = { left: 100, top: 50, width: 800, height: 450 };

    it('maps a client position to slide fractions, rounded to 4 decimals', () => {
        expect(toNormalizedPoint(500, 275, box)).toEqual([0.5, 0.5]);
        expect(toNormalizedPoint(100 + 800 / 3, 50, box)).toEqual([0.3333, 0]);
    });

    it('clamps positions outside the slide to its edge', () => {
        expect(toNormalizedPoint(0, 0, box)).toEqual([0, 0]);
        expect(toNormalizedPoint(5000, 5000, box)).toEqual([1, 1]);
    });

    it('does not divide by a zero-sized box', () => {
        expect(toNormalizedPoint(10, 10, { left: 0, top: 0, width: 0, height: 0 })).toEqual([0, 0]);
    });
});

describe('createStroke / appendPoint', () => {
    it('uses the default width for each tool and lower-cases the colour', () => {
        expect(createStroke('pen', RED.toUpperCase())).toEqual({
            t: 'pen',
            c: RED,
            w: 0.004,
            p: [],
        });
        expect(createStroke('hl', RED).w).toBeGreaterThan(0.004);
    });

    it('skips points that sit on top of the previous one', () => {
        const stroke = createStroke('pen', RED);
        expect(appendPoint(stroke, 0.1, 0.1)).toBe(true);
        expect(appendPoint(stroke, 0.1001, 0.1001)).toBe(false);
        expect(appendPoint(stroke, 0.2, 0.1)).toBe(true);
        expect(stroke.p).toEqual([0.1, 0.1, 0.2, 0.1]);
    });

    it('clamps and rounds what it stores', () => {
        const stroke = createStroke('pen', RED);
        appendPoint(stroke, 1.7, -0.2);
        appendPoint(stroke, 0.123456, 0.987654);
        expect(stroke.p).toEqual([1, 0, 0.1235, 0.9877]);
    });
});

describe('serializeStrokes / parseStrokes', () => {
    it('writes the exact shared format', () => {
        const strokes: InkStroke[] = [{ t: 'pen', c: RED, w: 0.004, p: [0.1, 0.2, 0.3, 0.4] }];
        expect(serializeStrokes(strokes)).toBe(
            `{"v":1,"strokes":[{"t":"pen","c":"${RED}","w":0.004,"p":[0.1,0.2,0.3,0.4]}]}`
        );
    });

    it('round-trips, rounding to 4 decimals and clamping to 0..1', () => {
        const strokes: InkStroke[] = [
            { t: 'hl', c: RED, w: 0.02222222, p: [0.123456, 1.5, -1, 0.5] },
        ];
        expect(parseStrokes(serializeStrokes(strokes))).toEqual([
            { t: 'hl', c: RED, w: 0.0222, p: [0.1235, 1, 0, 0.5] },
        ]);
    });

    it('drops strokes with no usable points', () => {
        const doc = JSON.parse(
            serializeStrokes([
                { t: 'pen', c: RED, w: 0.004, p: [] },
                { t: 'pen', c: RED, w: 0.004, p: [0.5, 0.5] },
            ])
        );
        expect(doc.v).toBe(INK_FORMAT_VERSION);
        expect(doc.strokes).toHaveLength(1);
    });

    it('never throws on bad input', () => {
        expect(parseStrokes(null)).toEqual([]);
        expect(parseStrokes('')).toEqual([]);
        expect(parseStrokes('{not json')).toEqual([]);
        expect(parseStrokes('{"v":2,"strokes":[]}')).toEqual([]);
        expect(
            parseStrokes('{"v":1,"strokes":[{"t":"brush","p":[0,0]},{"t":"pen","p":["a",1]},7]}')
        ).toEqual([]);
    });

    it('builds the page map from the API ink list', () => {
        const json = serializeStrokes([{ t: 'pen', c: RED, w: 0.004, p: [0.5, 0.5] }]);
        const pages = buildInkPages([
            { page_key: 2, strokes_json: json },
            { page_key: -1, strokes_json: json },
            { page_key: 3, strokes_json: 'broken' },
            null,
        ]);
        expect(Object.keys(pages)).toEqual(['2']);
        expect(pages[2]).toHaveLength(1);
    });
});

describe('serializeStrokesWithinLimit', () => {
    it('leaves small ink untouched', () => {
        const strokes: InkStroke[] = [{ t: 'pen', c: RED, w: 0.004, p: [0, 0, 1, 1] }];
        expect(serializeStrokesWithinLimit(strokes)).toEqual({
            json: serializeStrokes(strokes),
            fits: true,
        });
    });

    it('thins points (keeping every stroke and its ends) until it fits', () => {
        const p: number[] = [];
        for (let i = 0; i <= 400; i++) p.push(i / 400, (i % 7) / 7);
        const strokes: InkStroke[] = [
            { t: 'pen', c: RED, w: 0.004, p },
            { t: 'hl', c: RED, w: 0.02, p: p.slice() },
        ];
        const full = serializeStrokes(strokes);
        const result = serializeStrokesWithinLimit(strokes, Math.floor(full.length / 2));
        expect(result.fits).toBe(true);
        expect(result.json.length).toBeLessThanOrEqual(Math.floor(full.length / 2));
        const parsed = parseStrokes(result.json);
        expect(parsed).toHaveLength(2);
        expect(parsed[0]!.p.slice(0, 2)).toEqual([0, 0]);
        expect(parsed[0]!.p.slice(-2)).toEqual(p.slice(-2).map((n) => Math.round(n * 1e4) / 1e4));
    });

    it('reports when even thinning cannot fit', () => {
        const strokes: InkStroke[] = [{ t: 'pen', c: RED, w: 0.004, p: [0, 0, 1, 1] }];
        expect(serializeStrokesWithinLimit(strokes, 10).fits).toBe(false);
    });
});

describe('eraser hit-test', () => {
    const line: InkStroke = { t: 'pen', c: RED, w: 0.004, p: [0.2, 0.5, 0.8, 0.5] };
    const dot: InkStroke = { t: 'pen', c: RED, w: 0.004, p: [0.5, 0.2] };

    it('hits anywhere along a segment, not only at its points', () => {
        expect(hitTestStroke(line, 0.5, 0.5, 0.015, 16 / 9)).toBe(true);
        expect(hitTestStroke(line, 0.5, 0.51, 0.015, 16 / 9)).toBe(true);
    });

    it('misses when the eraser is clear of the stroke', () => {
        expect(hitTestStroke(line, 0.5, 0.6, 0.015, 16 / 9)).toBe(false);
        expect(hitTestStroke(line, 0.9, 0.5, 0.015, 16 / 9)).toBe(false);
    });

    it('accounts for the slide aspect: the same y gap is smaller on a wide slide', () => {
        // A 0.03 gap in y is 0.03 slide-widths on a square slide (a miss) but
        // only 0.0075 on a 4:1 slide (a hit).
        expect(hitTestStroke(line, 0.5, 0.53, 0.015, 1)).toBe(false);
        expect(hitTestStroke(line, 0.5, 0.53, 0.015, 4)).toBe(true);
    });

    it('counts the thickness of a wide highlighter stroke', () => {
        const wide: InkStroke = { ...line, t: 'hl', w: 0.06 };
        expect(hitTestStroke(line, 0.5, 0.54, 0.005, 1)).toBe(false);
        expect(hitTestStroke(wide, 0.5, 0.53, 0.005, 1)).toBe(true);
    });

    it('hits a single-point dot', () => {
        expect(hitTestStroke(dot, 0.505, 0.2, 0.015, 16 / 9)).toBe(true);
        expect(hitTestStroke(dot, 0.6, 0.2, 0.015, 16 / 9)).toBe(false);
    });

    it('eraseAt removes only the strokes it touches and keeps the array when it misses', () => {
        const strokes = [line, dot];
        expect(eraseAt(strokes, 0.5, 0.5, 0.015, 16 / 9)).toEqual([dot]);
        expect(eraseAt(strokes, 0.05, 0.95, 0.015, 16 / 9)).toBe(strokes);
    });
});
