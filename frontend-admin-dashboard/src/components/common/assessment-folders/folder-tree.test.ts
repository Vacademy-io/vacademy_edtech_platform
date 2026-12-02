import { describe, expect, it, vi } from 'vitest';

vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/services/assessment-settings', () => ({ getAssessmentSettings: vi.fn() }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));

const { buildFolderTree, folderPathLabel } = await import('@/services/assessment-folders');
type Folder = import('@/services/assessment-folders').AssessmentFolder;

const folder = (id: string, parent_id: string | null = null): Folder => ({
    id,
    name: id.toUpperCase(),
    description: null,
    image_url: null,
    display_order: 0,
    status: 'ACTIVE',
    parent_id,
    assessment_count: 0,
});

const ids = (list: { id: string }[]) => list.map((f) => f.id);

describe('buildFolderTree', () => {
    it('keeps folders made before subfolders (no parent) as one flat top level, in list order', () => {
        const tree = buildFolderTree([folder('eng'), folder('maths'), folder('sci')]);
        expect(ids(tree.childrenOf(null))).toEqual(['eng', 'maths', 'sci']);
        expect(tree.flat.map((item) => [item.folder.id, item.depth])).toEqual([
            ['eng', 0],
            ['maths', 0],
            ['sci', 0],
        ]);
        expect(folderPathLabel(tree, 'maths')).toBe('MATHS');
    });

    it('nests subfolders under their parent, parents first', () => {
        const tree = buildFolderTree([
            folder('tenses', 'gram'),
            folder('eng'),
            folder('gram', 'eng'),
            folder('maths'),
        ]);
        expect(ids(tree.childrenOf(null))).toEqual(['eng', 'maths']);
        expect(ids(tree.childrenOf('eng'))).toEqual(['gram']);
        expect(tree.flat.map((item) => [item.folder.id, item.depth])).toEqual([
            ['eng', 0],
            ['gram', 1],
            ['tenses', 2],
            ['maths', 0],
        ]);
        expect(ids(tree.pathOf('tenses'))).toEqual(['eng', 'gram', 'tenses']);
        expect(folderPathLabel(tree, 'tenses')).toBe('ENG › GRAM › TENSES');
        expect([...tree.descendantsOf('eng')].sort()).toEqual(['gram', 'tenses']);
        expect(tree.parentOf('gram')).toBe('eng');
    });

    it('puts a folder whose parent is missing at the top level, so it is never lost', () => {
        const tree = buildFolderTree([folder('orphan', 'deleted'), folder('eng')]);
        expect(ids(tree.childrenOf(null))).toEqual(['orphan', 'eng']);
        expect(tree.parentOf('orphan')).toBeNull();
    });

    it('breaks a parent loop at the top level and lists every folder once', () => {
        const tree = buildFolderTree([folder('a', 'b'), folder('b', 'a'), folder('self', 'self')]);
        expect(tree.flat).toHaveLength(3);
        expect(ids(tree.childrenOf(null)).sort()).toEqual(['a', 'b', 'self']);
        expect(ids(tree.pathOf('a'))).toEqual(['a']);
    });

    it('returns empty results for unknown ids', () => {
        const tree = buildFolderTree([folder('eng')]);
        expect(tree.pathOf('nope')).toEqual([]);
        expect(tree.childrenOf('nope')).toEqual([]);
        expect(tree.descendantsOf('nope').size).toBe(0);
    });
});
