import { describe, expect, it } from 'vitest';
import {
    blankUnit,
    droppedTaught,
    matchPortions,
    moveUnit,
    toEdit,
    toSave,
    treeProblem,
} from './editor-tree';

const original = [
    { id: 'p1', text: 'Tatta adavu', taught_batches: 2 },
    { id: 'p2', text: 'Natta adavu', taught_batches: 0 },
];

describe('syllabus editor tree', () => {
    it('keeps ids for unchanged lines even when reordered', () => {
        expect(matchPortions('Natta adavu\nTatta adavu', original)).toEqual([
            { id: 'p2', text: 'Natta adavu' },
            { id: 'p1', text: 'Tatta adavu' },
        ]);
    });

    it('keeps the id when a line is edited in place', () => {
        expect(matchPortions('Tatta adavu 1-8\nNatta adavu', original)).toEqual([
            { id: 'p1', text: 'Tatta adavu 1-8' },
            { id: 'p2', text: 'Natta adavu' },
        ]);
    });

    it('gives new lines no id and drops blank lines', () => {
        expect(matchPortions('Tatta adavu\n\nNatta adavu\nKuditta mettu', original)).toEqual([
            { id: 'p1', text: 'Tatta adavu' },
            { id: 'p2', text: 'Natta adavu' },
            { id: null, text: 'Kuditta mettu' },
        ]);
    });

    it('round-trips a tree and lists taught portions that would be archived', () => {
        const before = [
            { id: 'u1', title: 'Trimester 1', length: null, portions: [], children: [
                { id: 'u2', title: 'Weeks 1-2', length: 2, children: [], portions: original },
            ] },
        ];
        const edit = toEdit(before);
        expect(toSave(edit)).toEqual([
            { id: 'u1', title: 'Trimester 1', length: null, portions: [], children: [
                { id: 'u2', title: 'Weeks 1-2', length: 2, children: [], portions: [
                    { id: 'p1', text: 'Tatta adavu' }, { id: 'p2', text: 'Natta adavu' },
                ] },
            ] },
        ]);
        const child = edit[0]!.children[0]!;
        child.portionsText = 'Natta adavu';
        expect(droppedTaught(before, toSave(edit))).toEqual(['Tatta adavu']);
    });

    it('reports problems and moves units', () => {
        const a = { ...blankUnit('A'), length: '0' };
        expect(treeProblem([a])).toBe('"A" needs a length from 1 to 520');
        expect(treeProblem([blankUnit('')])).toBe('Every unit needs a name');
        const b = blankUnit('B');
        expect(moveUnit([a, b], b.key, -1).map((u) => u.title)).toEqual(['B', 'A']);
    });
});
