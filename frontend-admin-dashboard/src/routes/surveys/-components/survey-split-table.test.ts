import { describe, expect, it } from 'vitest';
import { STRONG_FROM, WEAK_BELOW, toneFor } from './survey-split-table';

describe('toneFor', () => {
    it('marks strengths and concerns, and leaves the middle plain', () => {
        expect(toneFor(STRONG_FROM)).toBe('strong');
        expect(toneFor(92)).toBe('strong');
        expect(toneFor(WEAK_BELOW - 0.1)).toBe('weak');
        expect(toneFor(0)).toBe('weak');
        expect(toneFor(WEAK_BELOW)).toBe('middle');
        expect(toneFor(55)).toBe('middle');
    });

    it('has no tone when there is no score', () => {
        expect(toneFor(null)).toBe('none');
        expect(toneFor(undefined)).toBe('none');
    });
});
