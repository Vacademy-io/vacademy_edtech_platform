/**
 * Redirects panel on the existing admin API: rows and filters, validation problems shown by
 * row, Commit sends the validation's token, Undo last upload takes back that commit, delete asks
 * first.
 */
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { fireEvent, render, screen, waitFor } from '@testing-library/react';
import { beforeEach, describe, expect, it, vi } from 'vitest';

const api = vi.hoisted(() => ({
    fetchRedirects: vi.fn(),
    validateRedirects: vi.fn(),
    commitRedirects: vi.fn(),
    undoRedirectCommit: vi.fn(),
    deleteRedirect: vi.fn(),
    exportRedirects: vi.fn(),
}));
const store = vi.hoisted(() => new Map<string, string>());

vi.mock('@/constants/helper', () => ({ getInstituteId: () => 'inst-1' }));
vi.mock('@/lib/save-blob', () => ({ saveBlob: vi.fn() }));
vi.mock('react-i18next', async (importOriginal) => ({
    ...(await importOriginal<object>()),
    useTranslation: () => ({ t: (key: string) => key, i18n: { language: 'en' } }),
}));
vi.mock('./redirects-api', async (importOriginal) => ({ ...(await importOriginal<object>()), ...api }));

import { RedirectsPanel } from './RedirectsPanel';

const page = {
    rows: [
        { id: 'r-1', from_path: '/old/a', to_path: '/p/a', status_code: 301, match_type: 'EXACT' },
        { id: 'r-2', from_path: '/old/b', to_path: null, status_code: 410, match_type: 'PREFIX' },
    ],
    page: 0,
    page_size: 50,
    total: 2,
};

const validation = (over: Record<string, unknown> = {}) => ({
    mode: 'validate',
    committed: false,
    file_name: 'redirects.csv',
    rows_total: 3,
    rows_skipped: 0,
    rows_ignored: 0,
    to_create: 2,
    to_update: 1,
    unchanged: 0,
    error_count: 0,
    warning_count: 0,
    issues: [],
    issues_truncated: false,
    commit_token: 'token-1',
    commit_id: null,
    ...over,
});

const renderPanel = (editable = true) => {
    const client = new QueryClient({ defaultOptions: { queries: { retry: false } } });
    return render(
        <QueryClientProvider client={client}>
            <RedirectsPanel editable={editable} />
        </QueryClientProvider>
    );
};

const upload = (name = 'redirects.csv') => {
    const file = new File(['from_path,to_path,status_code,match_type\n'], name, { type: 'text/csv' });
    fireEvent.change(screen.getByTestId('redirects-file'), { target: { files: [file] } });
    return file;
};

describe('RedirectsPanel', () => {
    beforeEach(() => {
        Object.values(api).forEach((fn) => fn.mockReset());
        api.fetchRedirects.mockResolvedValue(page);
        store.clear();
        // jsdom on this Node has no localStorage: an in-memory one.
        vi.stubGlobal('localStorage', {
            getItem: (key: string) => store.get(key) ?? null,
            setItem: (key: string, value: string) => void store.set(key, value),
            removeItem: (key: string) => void store.delete(key),
        });
    });

    it('lists the rows, filters by status from the first page', async () => {
        renderPanel();
        expect(await screen.findAllByTestId('redirect-row')).toHaveLength(2);
        expect(screen.getByText('redirects.gone')).toBeTruthy();
        expect(api.fetchRedirects).toHaveBeenCalledWith({ q: '', matchType: '', statusCode: '', page: 0 });
        fireEvent.change(document.getElementById('redirects-search')!, { target: { value: '/old' } });
        fireEvent.keyDown(document.getElementById('redirects-search')!, { key: 'Enter' });
        await waitFor(() =>
            expect(api.fetchRedirects).toHaveBeenLastCalledWith({ q: '/old', matchType: '', statusCode: '', page: 0 })
        );
    });

    it('validation errors are shown by row and Commit stays off', async () => {
        api.validateRedirects.mockResolvedValue(
            validation({
                error_count: 1,
                warning_count: 1,
                commit_token: null,
                issues: [
                    { row: 4, severity: 'error', code: 'BAD_STATUS', message: 'status_code must be 301, 302 or 410' },
                    { row: 7, severity: 'warning', code: 'SELF', message: 'leads back to itself' },
                ],
            })
        );
        renderPanel();
        await screen.findAllByTestId('redirect-row');
        upload();
        const issues = await screen.findAllByTestId('redirect-issue');
        expect(issues[0]!.textContent).toContain('4');
        expect(issues[0]!.textContent).toContain('status_code must be 301, 302 or 410');
        expect(issues[1]!.textContent).toContain('redirects.severity.warning');
        expect((screen.getByText('redirects.commit').closest('button') as HTMLButtonElement).disabled).toBe(true);
    });

    it('Commit sends the token, then Undo last upload takes that commit back', async () => {
        api.validateRedirects.mockResolvedValue(validation());
        api.commitRedirects.mockResolvedValue(validation({ mode: 'commit', committed: true, commit_token: null, commit_id: 'commit-9' }));
        api.undoRedirectCommit.mockResolvedValue({ commit_id: 'commit-9', removed: 2, restored: 1 });
        renderPanel();
        await screen.findAllByTestId('redirect-row');
        const file = upload();
        fireEvent.click((await screen.findByText('redirects.commit')).closest('button')!);
        await waitFor(() => expect(api.commitRedirects).toHaveBeenCalledWith(file, 'token-1'));
        expect(await screen.findByText('redirects.undo')).toBeTruthy();
        expect(store.get('commerce.redirects.last-commit.inst-1')).toBe('commit-9');

        fireEvent.click(screen.getByText('redirects.undo').closest('button')!);
        fireEvent.click((await screen.findByText('redirects.undoConfirm')).closest('button')!);
        await waitFor(() => expect(api.undoRedirectCommit).toHaveBeenCalledWith('commit-9'));
        await waitFor(() => expect(screen.queryByText('redirects.undo')).toBeNull());
        expect(store.has('commerce.redirects.last-commit.inst-1')).toBe(false);
    });

    it('delete asks first; read-only staff get no upload, undo or delete', async () => {
        api.deleteRedirect.mockResolvedValue(undefined);
        const { unmount } = renderPanel();
        await screen.findAllByTestId('redirect-row');
        fireEvent.click(screen.getAllByLabelText('redirects.delete')[0]!);
        expect(api.deleteRedirect).not.toHaveBeenCalled();
        fireEvent.click((await screen.findByText('redirects.deleteConfirm')).closest('button')!);
        await waitFor(() => expect(api.deleteRedirect).toHaveBeenCalledWith('r-1'));
        unmount();

        store.set('commerce.redirects.last-commit.inst-1', 'commit-1');
        renderPanel(false);
        await screen.findAllByTestId('redirect-row');
        expect(screen.queryByText('redirects.upload')).toBeNull();
        expect(screen.queryByText('redirects.undo')).toBeNull();
        expect(screen.queryAllByLabelText('redirects.delete')).toHaveLength(0);
        expect(screen.getByText('redirects.export')).toBeTruthy();
    });
});
