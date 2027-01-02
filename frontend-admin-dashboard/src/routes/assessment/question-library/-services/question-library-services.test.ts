import { describe, expect, it, vi } from 'vitest';
import {
    buildTree,
    collectMatchingIds,
    isPartlyLoaded,
    mergeTree,
    nodePath,
    pageTotals,
    subtreeHeight,
    subtreeIds,
    type LibraryNode,
} from './question-library-services';

const node = (
    id: string,
    parent: string | null,
    name: string,
    order = 0,
    depth = 1
): LibraryNode => ({
    id,
    parent_id: parent,
    name,
    display_order: order,
    depth,
    question_count: 0,
    easy_count: 0,
    medium_count: 0,
    hard_count: 0,
});

// physics(1) > mechanics(2) > friction(3); chemistry sorts before physics by display_order
const NODES: LibraryNode[] = [
    node('friction', 'mechanics', 'Friction', 0, 3),
    node('physics', null, 'Physics', 1, 1),
    node('mechanics', 'physics', 'Mechanics', 0, 2),
    node('chemistry', null, 'Chemistry', 0, 1),
];

describe('question library tree helpers', () => {
    it('builds a tree ordered by display_order, whatever order the API sends', () => {
        const roots = buildTree(NODES);
        expect(roots.map((r) => r.id)).toEqual(['chemistry', 'physics']);
        expect(roots[1]!.children[0]!.children[0]!.id).toBe('friction');
    });

    it('puts an opened course in place of its part of the outline', () => {
        const outline = [
            node('class-10', 'goa', 'Class 10', 0, 2),
            node('goa', null, 'Goa Board', 1),
            node('old', 'goa', 'Deleted since', 1, 2),
            node('ncert', null, 'NCERT', 0),
        ];
        const goa = [
            node('goa', null, 'Goa Board', 1),
            node('class-10', 'goa', 'Class 10', 0, 2),
            node('science', 'class-10', 'Science', 0, 3),
        ];
        expect(mergeTree(outline, [goa]).map((n) => n.id)).toEqual([
            'ncert',
            'goa',
            'class-10',
            'science',
        ]);
        // A course that is gone from the outline does not come back.
        expect(mergeTree([node('ncert', null, 'NCERT')], [goa]).map((n) => n.id)).toEqual([
            'ncert',
        ]);
    });

    it('knows when a topic still has topics to load', () => {
        const outline = [{ ...node('class-10', null, 'Class 10'), child_count: 2 }];
        expect(isPartlyLoaded('class-10', outline)).toBe(true);
        expect(
            isPartlyLoaded('class-10', [...outline, node('science', 'class-10', 'Science', 0, 2)])
        ).toBe(false);
        expect(isPartlyLoaded('missing', outline)).toBe(false);
    });

    it('names a topic by its full path', () => {
        expect(nodePath('friction', NODES)).toBe('Physics › Mechanics › Friction');
        expect(nodePath('missing', NODES)).toBe('');
    });

    it('finds a subtree and its height', () => {
        expect([...subtreeIds('physics', NODES)].sort()).toEqual([
            'friction',
            'mechanics',
            'physics',
        ]);
        expect(subtreeHeight('physics', NODES)).toBe(3);
        expect(subtreeHeight('chemistry', NODES)).toBe(1);
    });

    it('treats a node whose parent is missing as a root instead of dropping it', () => {
        const roots = buildTree([node('orphan', 'gone', 'Orphan')]);
        expect(roots.map((r) => r.id)).toEqual(['orphan']);
    });
});

describe('pageTotals', () => {
    it('reads either spelling of the page envelope', () => {
        expect(pageTotals({ content: [], total_elements: 3, total_pages: 1 })).toEqual({
            elements: 3,
            pages: 1,
        });
        expect(pageTotals({ content: [], totalElements: 30, totalPages: 2 })).toEqual({
            elements: 30,
            pages: 2,
        });
        expect(pageTotals(undefined)).toEqual({ elements: 0, pages: 0 });
    });
});

describe('collectMatchingIds', () => {
    const page = (ids: string[]) => ({
        content: ids.map((id) => ({ question: { id }, node_ids: [], assessment_count: 0 })),
    });

    it('reads pages until one comes back short', async () => {
        const fetchPage = vi
            .fn()
            .mockResolvedValueOnce(page(['a', 'b']))
            .mockResolvedValueOnce(page(['c']));
        expect(await collectMatchingIds(fetchPage, 10, 2)).toEqual(['a', 'b', 'c']);
        expect(fetchPage).toHaveBeenNthCalledWith(1, 0, 2);
        expect(fetchPage).toHaveBeenNthCalledWith(2, 1, 2);
    });

    it('stops at the cap', async () => {
        const fetchPage = vi.fn().mockResolvedValue(page(['a', 'b']));
        expect(await collectMatchingIds(fetchPage, 3, 2)).toEqual(['a', 'b', 'a']);
        expect(fetchPage).toHaveBeenCalledTimes(2);
    });
});
