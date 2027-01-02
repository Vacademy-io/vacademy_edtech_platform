import { describe, expect, it } from 'vitest';
import { clampPageIndex, fitPageRect, pageBackingSize } from '../pdf/pdf-fit';
import { pdfSlideIdsOf } from '@/services/class-notes';

describe('fitPageRect', () => {
    it('fits a landscape page to the stage width and centres it vertically', () => {
        expect(fitPageRect({ width: 1200, height: 800 }, { width: 800, height: 400 })).toEqual({
            left: 0,
            top: 100,
            width: 1200,
            height: 600,
        });
    });

    it('fits a portrait page to the stage height and centres it horizontally', () => {
        expect(fitPageRect({ width: 1200, height: 800 }, { width: 600, height: 800 })).toEqual({
            left: 300,
            top: 0,
            width: 600,
            height: 800,
        });
    });

    it('keeps the page proportions and whole pixels for odd sizes', () => {
        const rect = fitPageRect({ width: 1001, height: 701 }, { width: 595.28, height: 841.89 });
        expect(rect).not.toBeNull();
        const r = rect!;
        expect(Number.isInteger(r.left) && Number.isInteger(r.top)).toBe(true);
        expect(Number.isInteger(r.width) && Number.isInteger(r.height)).toBe(true);
        expect(r.height).toBe(701);
        expect(Math.abs(r.width / r.height - 595.28 / 841.89)).toBeLessThan(0.002);
        expect(r.left + r.width).toBeLessThanOrEqual(1001);
    });

    it('returns null for unusable sizes', () => {
        expect(fitPageRect({ width: 0, height: 800 }, { width: 600, height: 800 })).toBeNull();
        expect(fitPageRect({ width: 1200, height: 800 }, { width: 0, height: 0 })).toBeNull();
    });
});

describe('pageBackingSize', () => {
    it('renders at device pixels', () => {
        expect(pageBackingSize({ width: 600, height: 800 }, 2)).toEqual({
            width: 1200,
            height: 1600,
        });
    });

    it('falls back to 1 for a bad ratio', () => {
        expect(pageBackingSize({ width: 600, height: 800 }, 0)).toEqual({
            width: 600,
            height: 800,
        });
        expect(pageBackingSize({ width: 600, height: 800 }, NaN)).toEqual({
            width: 600,
            height: 800,
        });
    });

    it('scales down evenly when the canvas would be too large', () => {
        const size = pageBackingSize({ width: 4000, height: 3000 }, 3, 16000000);
        expect(size.width * size.height).toBeLessThanOrEqual(16000000);
        expect(Math.abs(size.width / size.height - 4 / 3)).toBeLessThan(0.001);
    });
});

describe('clampPageIndex', () => {
    it('keeps the index inside the document', () => {
        expect(clampPageIndex(3, 10)).toBe(3);
        expect(clampPageIndex(-2, 10)).toBe(0);
        expect(clampPageIndex(42, 10)).toBe(9);
        expect(clampPageIndex(2.7, 10)).toBe(2);
        expect(clampPageIndex(NaN, 10)).toBe(0);
        expect(clampPageIndex(5, 0)).toBe(0);
    });
});

describe('pdfSlideIdsOf', () => {
    it('picks only PDF document slides', () => {
        expect(
            pdfSlideIdsOf([
                { id: 'a', source_type: 'DOCUMENT', document_slide: { type: 'PDF' } },
                { id: 'b', source_type: 'DOCUMENT', document_slide: { type: 'PPT_ANIM' } },
                { id: 'c', source_type: 'VIDEO', document_slide: null },
                { source_type: 'DOCUMENT', document_slide: { type: 'PDF' } },
            ])
        ).toEqual(['a']);
    });
});
