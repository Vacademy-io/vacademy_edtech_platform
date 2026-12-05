import { describe, expect, it } from 'vitest';

import { unnamedBatchLabel } from './unnamed-batch-label';

describe('unnamedBatchLabel', () => {
    it('adds the creation date', () => {
        expect(unnamedBatchLabel('default', 2, '2026-03-15T12:00:00.000Z', 'en-GB')).toBe(
            'default (2) · 15 Mar 2026'
        );
    });

    it('keeps the plain label when there is no usable date', () => {
        expect(unnamedBatchLabel('default', 1)).toBe('default (1)');
        expect(unnamedBatchLabel('default', 1, null)).toBe('default (1)');
        expect(unnamedBatchLabel('default', 1, 'not a date')).toBe('default (1)');
    });
});
