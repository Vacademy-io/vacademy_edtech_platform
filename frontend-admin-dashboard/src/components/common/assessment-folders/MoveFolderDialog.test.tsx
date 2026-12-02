import { beforeEach, describe, expect, it, vi } from 'vitest';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';

import strings from '../../../../public/locales/en/assessmentFolders.json';
import type { AssessmentFolder } from '@/services/assessment-folders';

/** "Move folder": a folder goes inside another folder or back to the top level, never into itself. */

const resolve = (key: string, options?: Record<string, unknown>): string => {
    const node = key
        .split('.')
        .reduce<unknown>(
            (acc, part) => (acc as Record<string, unknown> | undefined)?.[part],
            strings
        );
    // Plural keys: pick _one / _other like i18next does for English.
    const value =
        typeof node === 'string'
            ? node
            : (
                  key
                      .split('.')
                      .slice(0, -1)
                      .reduce<unknown>(
                          (acc, part) => (acc as Record<string, unknown> | undefined)?.[part],
                          strings
                      ) as Record<string, string> | undefined
              )?.[`${key.split('.').pop()}_${options?.count === 1 ? 'one' : 'other'}`];
    if (typeof value !== 'string') throw new Error(`Missing translation: ${key}`);
    return value.replace(/\{\{(\w+)\}\}/g, (_, name: string) => String(options?.[name] ?? ''));
};
vi.mock('react-i18next', () => ({ useTranslation: () => ({ t: resolve }) }));
vi.mock('sonner', () => ({ toast: { success: vi.fn(), error: vi.fn(), info: vi.fn() } }));
vi.mock('@/lib/report-api-error', () => ({ reportApiError: vi.fn() }));
vi.mock('@/lib/auth/axiosInstance', () => ({ default: {} }));
vi.mock('@/services/assessment-settings', () => ({ getAssessmentSettings: vi.fn() }));
vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));

const moveMock = vi.fn((..._args: unknown[]) => Promise.resolve({}));
const invalidateMock = vi.fn(() => Promise.resolve());
vi.mock('@/services/assessment-folders', async (importOriginal) => ({
    ...(await importOriginal<typeof import('@/services/assessment-folders')>()),
    moveAssessmentFolder: (...args: unknown[]) => moveMock(...args),
    useInvalidateAssessmentFolders: () => invalidateMock,
}));

const { buildFolderTree } = await import('@/services/assessment-folders');
const { MoveFolderDialog } = await import('./MoveFolderDialog');

const folder = (id: string, name: string, parent_id: string | null = null): AssessmentFolder => ({
    id,
    name,
    description: null,
    image_url: null,
    display_order: 0,
    status: 'ACTIVE',
    parent_id,
    assessment_count: 0,
});

const all = [
    folder('eng', 'English'),
    folder('gram', 'Grammar', 'eng'),
    folder('tenses', 'Tenses', 'gram'),
    folder('maths', 'Maths'),
];

const optionNames = () =>
    screen.getAllByRole('radio').map((el) => el.querySelector('.font-medium')?.textContent);

describe('MoveFolderDialog', () => {
    beforeEach(() => {
        moveMock.mockClear();
        invalidateMock.mockClear();
    });

    it('hides the folder itself and its own subfolders, marks the current place', () => {
        const tree = buildFolderTree(all);
        render(
            <MoveFolderDialog folder={tree.byId.gram ?? null} tree={tree} onOpenChange={() => {}} />
        );
        expect(optionNames()).toEqual(['Top level', 'English', 'Maths']);
        const english = screen.getAllByRole('radio')[1] as HTMLElement;
        expect(english.getAttribute('aria-checked')).toBe('true');
        expect(english.textContent).toContain('Current');
        // Nothing changed yet: Move is disabled.
        expect(screen.getByRole('button', { name: 'Move' }).hasAttribute('disabled')).toBe(true);
    });

    it('moves a subfolder to the top level', async () => {
        const tree = buildFolderTree(all);
        const onOpenChange = vi.fn();
        render(
            <MoveFolderDialog
                folder={tree.byId.gram ?? null}
                tree={tree}
                onOpenChange={onOpenChange}
            />
        );
        fireEvent.click(screen.getByText('Top level'));
        fireEvent.click(screen.getByRole('button', { name: 'Move' }));
        await waitFor(() => expect(moveMock).toHaveBeenCalledWith('gram', null));
        expect(invalidateMock).toHaveBeenCalled();
        await waitFor(() => expect(onOpenChange).toHaveBeenCalledWith(false));
    });

    it('moves a top-level folder inside another folder', async () => {
        const tree = buildFolderTree(all);
        render(
            <MoveFolderDialog
                folder={tree.byId.maths ?? null}
                tree={tree}
                onOpenChange={() => {}}
            />
        );
        expect(optionNames()).toEqual(['Top level', 'English', 'Grammar', 'Tenses']);
        fireEvent.click(screen.getByText('Tenses'));
        fireEvent.click(screen.getByRole('button', { name: 'Move' }));
        await waitFor(() => expect(moveMock).toHaveBeenCalledWith('maths', 'tenses'));
    });
});
