import { describe, expect, it } from 'vitest';
import { toDateInputValue } from './installment-dates';

describe('toDateInputValue', () => {
    it('gives the local calendar date, not the UTC one', () => {
        // Local midnight on 1 April: toISOString() would say 31 March anywhere east of UTC.
        expect(toDateInputValue(new Date(2026, 3, 1))).toBe('2026-04-01');
        expect(toDateInputValue(new Date(2026, 11, 31, 23, 59))).toBe('2026-12-31');
    });

    it('pads month and day', () => {
        expect(toDateInputValue(new Date(2027, 0, 7))).toBe('2027-01-07');
    });
});
