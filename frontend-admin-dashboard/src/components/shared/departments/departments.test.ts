import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/constants/urls', () => ({ BASE_URL: '' }));

import { collectingCentre, departmentTree, withDescendants, type Department } from './departments';

const d = (
    id: string,
    parent_id: string | null = null,
    centre_name: string | null = null
): Department => ({
    id,
    name: id,
    code: null,
    parent_id,
    course_ids: [],
    centre_id: centre_name ? `c-${id}` : null,
    centre_name,
});

describe('departments', () => {
    const list = [
        d('cs', 'eng'),
        d('eng', null, 'Engineering office'),
        d('arts'),
        d('ai', 'cs'),
        d('lost', 'gone'),
    ];

    it('lists each department under what it is part of', () => {
        expect(departmentTree(list).map((r) => `${r.depth}:${r.department.id}`)).toEqual([
            '0:eng',
            '1:cs',
            '2:ai',
            '0:arts',
            '0:lost',
        ]);
    });

    it('still shows departments that only point at each other', () => {
        const loop = [d('a', 'b'), d('b', 'a')];
        expect(
            departmentTree(loop)
                .map((r) => r.department.id)
                .sort()
        ).toEqual(['a', 'b']);
    });

    it('never offers a department, or anything under it, as its own parent', () => {
        expect([...withDescendants(list, 'eng')].sort()).toEqual(['ai', 'cs', 'eng']);
        expect([...withDescendants(list, 'arts')]).toEqual(['arts']);
    });

    it('collects fees through its own centre, else the nearest one above', () => {
        const byId = Object.fromEntries(list.map((x) => [x.id, x]));
        expect(collectingCentre(list, byId.ai!)).toBe('Engineering office');
        expect(collectingCentre(list, byId.arts!)).toBeNull();
    });
});
