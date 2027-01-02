import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, within } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';

import strings from '../../../../../../public/locales/en/assessmentFolders.json';
import type { AssessmentFolder } from '@/services/assessment-folders';

/**
 * The admin folder workspace with subfolders: the top level lists top-level folders only,
 * a folder shows its path, its subfolders and then its own tests, and a role without
 * "Manage assessment folders" can browse but not create or move.
 */

type Dict = Record<string, unknown>;
const lookup = (path: string[]) =>
    path.reduce<unknown>((node, part) => (node as Dict | undefined)?.[part], strings);
// Strict `t` with English plurals: a missing key throws instead of leaking a raw key.
const resolve = (key: string, options?: Dict): string => {
    const parts = key.split('.');
    let value = lookup(parts);
    if (typeof value !== 'string' && options && 'count' in options) {
        const last = parts[parts.length - 1];
        value = (lookup(parts.slice(0, -1)) as Dict | undefined)?.[
            `${last}_${options.count === 1 ? 'one' : 'other'}`
        ];
    }
    if (typeof value !== 'string') throw new Error(`Missing translation: ${key}`);
    return value.replace(/\{\{(\w+)\}\}/g, (_, name: string) => String(options?.[name] ?? ''));
};
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: resolve }) }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn(), info: vi.fn() } }));
vi.mock('@/lib/report-api-error', () => ({ reportApiError: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/services/assessment-settings', () => ({ getAssessmentSettings: vi.fn() }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@tanstack/react-router', () => ({ useNavigate: () => vi.fn() }));
vi.mock('../../-services/assessment-services', () => ({
    // "Not in a folder" count: one test is unfiled.
    getAssessmentListWithFilters: vi.fn(() => Promise.resolve({ total_elements: 1, content: [] })),
}));

let canManageFolders = true;
vi.mock('@/lib/display-settings/assessment-actions', () => ({
    useAssessmentActionVisibility: () => ({ canManageFolders }),
}));

let folders: AssessmentFolder[] = [];
vi.mock('@/services/assessment-folders', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/services/assessment-folders')>()),
    useAssessmentFolders: () => ({ data: folders, isLoading: false }),
    useInvalidateAssessmentFolders: () => () => Promise.resolve(),
    useMoveAssessmentsMutation: () => ({ mutateAsync: vi.fn() }),
    useAssessmentFolderLinks: () => ({ data: [], isLoading: false }),
}));

const { AssessmentFolderWorkspace } = await import('./AssessmentFolderWorkspace');

const folder = (
    id: string,
    name: string,
    parent_id: string | null,
    assessment_count: number
): AssessmentFolder => ({
    id,
    name,
    description: null,
    image_url: null,
    display_order: 0,
    status: 'ACTIVE',
    parent_id,
    assessment_count,
});

const NESTED = [
    folder('eng', 'English', null, 0),
    folder('gram', 'Grammar', 'eng', 1),
    folder('tenses', 'Tenses', 'gram', 3),
    folder('writing', 'Writing', 'eng', 2),
    folder('maths', 'Maths', null, 4),
];

const renderAt = (folderKey: string) => {
    const onSelectFolder = vi.fn();
    const listProps: { filter?: unknown; hideList?: boolean } = {};
    render(
        <QueryClientProvider client={new QueryClient()}>
            <AssessmentFolderWorkspace
                folderKey={folderKey}
                onSelectFolder={onSelectFolder}
                renderList={({ key, folderFilter, toolbar, hideList }) => {
                    listProps.filter = folderFilter;
                    listProps.hideList = hideList;
                    return (
                        <div key={key}>
                            {toolbar}
                            <div data-testid="list" />
                        </div>
                    );
                }}
            />
        </QueryClientProvider>
    );
    return { onSelectFolder, listProps };
};

const tileNames = () =>
    screen
        .queryAllByRole('button', { name: /^Drag to reorder/ })
        .map((grip) => grip.getAttribute('aria-label')?.replace('Drag to reorder ', ''));

describe('AssessmentFolderWorkspace with subfolders', () => {
    beforeEach(() => {
        canManageFolders = true;
        // Node 26 has no usable localStorage here; the workspace falls back to the Folders view.
        globalThis.localStorage?.clear?.();
    });

    it('existing one-level folders look exactly as before', () => {
        folders = [folder('eng', 'English', null, 2), folder('maths', 'Maths', null, 1)];
        const { listProps } = renderAt('all');
        expect(tileNames()).toEqual(['English', 'Maths']);
        expect(screen.getByText('2 tests')).toBeInTheDocument();
        // No subfolder count on the tiles.
        expect(screen.queryByText(/ · \d+ folders?$/)).toBeNull();
        expect(
            screen.getByRole('radiogroup', { name: 'How to show assessments' })
        ).toBeInTheDocument();
        expect(screen.getByText('New folder')).toBeInTheDocument();
        expect(listProps.filter).toEqual({ unfiled_only: true });
    });

    it('top level lists top-level folders only, with their subfolder count', () => {
        folders = NESTED;
        renderAt('all');
        expect(tileNames()).toEqual(['English', 'Maths']);
        expect(screen.getByText('0 tests · 2 folders')).toBeInTheDocument();
    });

    it('inside a folder: path, subfolders, then its own tests', () => {
        folders = NESTED;
        const { listProps, onSelectFolder } = renderAt('gram');
        const path = screen.getByRole('navigation', { name: 'Folder path' });
        expect(within(path).getByText('All folders')).toBeInTheDocument();
        expect(within(path).getByText('English')).toBeInTheDocument();
        expect(screen.getByRole('heading', { name: 'Grammar' })).toBeInTheDocument();
        expect(screen.getByText('Folders inside')).toBeInTheDocument();
        expect(tileNames()).toEqual(['Tenses']);
        expect(screen.getByText('Tests in Grammar')).toBeInTheDocument();
        expect(listProps.filter).toEqual({ folder_id: 'gram' });
        expect(listProps.hideList).toBe(false);

        fireEvent.click(screen.getByRole('button', { name: /Back to English/ }));
        expect(onSelectFolder).toHaveBeenCalledWith('eng');
        fireEvent.click(within(path).getByText('All folders'));
        expect(onSelectFolder).toHaveBeenCalledWith('all');
    });

    it('a folder holding only subfolders hides its empty test tabs', () => {
        folders = NESTED;
        const { listProps } = renderAt('eng');
        expect(tileNames()).toEqual(['Grammar', 'Writing']);
        expect(screen.queryByText('Tests in English')).toBeNull();
        expect(listProps.hideList).toBe(true);
        // A top-level folder keeps the old "All folders" back button.
        expect(screen.getByRole('button', { name: /All folders/ })).toBeInTheDocument();
    });

    it('a folder with no subfolders is unchanged: no subfolder grid, its tests listed', () => {
        folders = NESTED;
        const { listProps } = renderAt('maths');
        expect(screen.queryByText('Folders inside')).toBeNull();
        expect(listProps.filter).toEqual({ folder_id: 'maths' });
        expect(listProps.hideList).toBe(false);
    });

    it('admin can add a subfolder from inside a folder', () => {
        folders = NESTED;
        renderAt('gram');
        // Breadcrumb button + the dashed tile in the subfolder grid.
        expect(screen.getAllByText('New subfolder').length).toBeGreaterThanOrEqual(2);
    });

    it('a role without "Manage folders" browses subfolders but cannot create or move', () => {
        canManageFolders = false;
        folders = NESTED;
        renderAt('gram');
        expect(screen.getByText('Folders inside')).toBeInTheDocument();
        expect(screen.getByText('Tenses')).toBeInTheDocument();
        expect(screen.queryByText('New subfolder')).toBeNull();
        expect(screen.queryByText('Test order')).toBeNull();
        expect(screen.getByText('Copy link')).toBeInTheDocument();
        // No reorder grips either.
        expect(tileNames()).toEqual([]);
    });
});
