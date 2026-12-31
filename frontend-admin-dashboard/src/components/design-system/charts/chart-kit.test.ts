import { describe, expect, it } from 'vitest';
import { axisWidthFor } from './chart-kit';

const grouped = (value: number) => value.toLocaleString('en-IN');

describe('axisWidthFor', () => {
    it('keeps the usual 36 px while the top number has up to four characters', () => {
        expect(axisWidthFor([{ a: 3 }, { a: 640 }], ['a'], grouped)).toBe(36);
        expect(axisWidthFor([], ['a'], grouped)).toBe(36);
        expect(axisWidthFor([{ a: null }, { a: undefined }], ['a'])).toBe(36);
    });

    it('gives a longer top number the room it needs', () => {
        // 12,000 on the busiest day: the scale goes up to 15,000, six characters.
        expect(axisWidthFor([{ a: 12000 }, { a: 80 }], ['a'], grouped)).toBe(50);
        // The same number without a separator is five characters.
        expect(axisWidthFor([{ a: 12000 }], ['a'])).toBe(43);
    });

    it('takes the largest of several lines, or the whole stack for stacked bars', () => {
        const rows = [{ a: 6000, b: 5000 }];
        expect(axisWidthFor(rows, ['a', 'b'])).toBe(36); // 7500
        expect(axisWidthFor(rows, ['a', 'b'], String, true)).toBe(43); // 13750
    });
});
