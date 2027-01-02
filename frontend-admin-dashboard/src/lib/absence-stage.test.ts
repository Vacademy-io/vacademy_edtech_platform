import { describe, expect, it } from 'vitest';
import { parseStage, stageTone, stageWeight } from './absence-stage';

describe('absence stages', () => {
    it('reads UL and F labels', () => {
        expect(parseStage('UL3')).toEqual({ first: false, n: 3 });
        expect(parseStage('f2')).toEqual({ first: true, n: 2 });
        expect(parseStage('X1')).toBeNull();
        expect(parseStage(null)).toBeNull();
    });

    it('colours UL1 amber, UL2-3 deeper, UL4+ red and F stages apart', () => {
        expect(stageTone('UL1')).toBe('ul1');
        expect(stageTone('UL2')).toBe('ul2');
        expect(stageTone('UL3')).toBe('ul2');
        expect(stageTone('UL4')).toBe('ul4');
        expect(stageTone('UL9')).toBe('ul4');
        expect(stageTone('F1')).toBe('first');
    });

    it('ranks F stages above UL, then by number', () => {
        const sorted = ['UL1', 'F1', 'UL4', 'UL2', 'F3'].sort(
            (a, b) => stageWeight(b) - stageWeight(a)
        );
        expect(sorted).toEqual(['F3', 'F1', 'UL4', 'UL2', 'UL1']);
    });
});
