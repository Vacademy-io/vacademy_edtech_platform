import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { saveBlob } from '@/lib/save-blob';
import { getInstituteId } from '@/constants/helper';
import { asList, asRecord, instituteParams, num, str } from '@/routes/commerce/-shared/commerce-api';
import { COMMERCE_BASE } from '@/routes/commerce/-shared/commerce-urls';

/**
 * Client of the old-site redirects admin API (`/redirects`): a page of rows
 * with search and filters, the CSV import (validate, then commit with the
 * token the validation answered), undo of one commit, delete of one row and
 * the CSV export. Store manager with the catalogue module, as the server checks.
 */
export const COMMERCE_REDIRECTS = `${COMMERCE_BASE}/redirects`;
export const REDIRECTS_PAGE_SIZE = 50;
export const MATCH_TYPES = ['EXACT', 'PREFIX'] as const;
export const REDIRECT_STATUSES = [301, 302, 410] as const;
/** The server's limits for one file. */
export const MAX_REDIRECT_FILE_BYTES = 2 * 1024 * 1024;

export interface RedirectRow {
    id: string;
    from_path: string;
    /** Null for a 410 row. */
    to_path: string | null;
    status_code: number;
    match_type: string;
}

export interface RedirectPage {
    rows: RedirectRow[];
    page: number;
    page_size: number;
    total: number;
}

export interface RedirectIssue {
    /** 0 is the whole file. */
    row: number;
    severity: 'error' | 'warning';
    code: string;
    message: string;
}

export interface RedirectImportResult {
    mode: 'validate' | 'commit';
    committed: boolean;
    file_name: string | null;
    rows_total: number;
    rows_skipped: number;
    rows_ignored: number;
    to_create: number;
    to_update: number;
    unchanged: number;
    error_count: number;
    warning_count: number;
    issues: RedirectIssue[];
    issues_truncated: boolean;
    commit_token: string | null;
    commit_id: string | null;
}

export interface RedirectUndoResult {
    commit_id: string | null;
    removed: number;
    restored: number;
}

export interface RedirectFilters {
    q: string;
    matchType: string;
    statusCode: string;
    page: number;
}

export const redirectKeys = {
    list: (filters: RedirectFilters) => ['commerce', getInstituteId() ?? 'none', 'redirects', filters] as const,
    all: () => ['commerce', getInstituteId() ?? 'none', 'redirects'] as const,
};

const count = (value: unknown): number => num(value) ?? 0;

export function normalizeRedirectPage(data: unknown): RedirectPage {
    const r = asRecord(data) ?? {};
    return {
        rows: asList<unknown>(r.redirects)
            .map((entry): RedirectRow | null => {
                const row = asRecord(entry);
                const id = str(row?.id);
                const from = str(row?.from_path);
                if (!row || !id || !from) return null;
                return {
                    id,
                    from_path: from,
                    to_path: str(row.to_path),
                    status_code: count(row.status_code),
                    match_type: str(row.match_type) ?? 'EXACT',
                };
            })
            .filter((row): row is RedirectRow => row !== null),
        page: count(r.page),
        page_size: num(r.page_size) ?? REDIRECTS_PAGE_SIZE,
        total: count(r.total),
    };
}

export function normalizeImportResult(data: unknown): RedirectImportResult {
    const r = asRecord(data) ?? {};
    return {
        mode: r.mode === 'commit' ? 'commit' : 'validate',
        committed: r.committed === true,
        file_name: str(r.file_name),
        rows_total: count(r.rows_total),
        rows_skipped: count(r.rows_skipped),
        rows_ignored: count(r.rows_ignored),
        to_create: count(r.to_create),
        to_update: count(r.to_update),
        unchanged: count(r.unchanged),
        error_count: count(r.error_count),
        warning_count: count(r.warning_count),
        issues: asList<unknown>(r.issues)
            .map((entry): RedirectIssue | null => {
                const issue = asRecord(entry);
                if (!issue) return null;
                return {
                    row: count(issue.row),
                    severity: issue.severity === 'warning' ? 'warning' : 'error',
                    code: str(issue.code) ?? '',
                    message: str(issue.message) ?? '',
                };
            })
            .filter((issue): issue is RedirectIssue => issue !== null),
        issues_truncated: r.issues_truncated === true,
        commit_token: str(r.commit_token),
        commit_id: str(r.commit_id),
    };
}

const listParams = (filters: RedirectFilters) => ({
    ...instituteParams(),
    ...(filters.q.trim() ? { q: filters.q.trim() } : {}),
    ...(filters.matchType ? { matchType: filters.matchType } : {}),
    ...(filters.statusCode ? { statusCode: Number(filters.statusCode) } : {}),
    page: filters.page,
    size: REDIRECTS_PAGE_SIZE,
});

export async function fetchRedirects(filters: RedirectFilters): Promise<RedirectPage> {
    const { data } = await authenticatedAxiosInstance.get(COMMERCE_REDIRECTS, { params: listParams(filters) });
    return normalizeRedirectPage(data);
}

const fileForm = (file: File): FormData => {
    const form = new FormData();
    form.append('file', file);
    return form;
};

const MULTIPART = { 'Content-Type': 'multipart/form-data' };

/** Checks the file against the stored rows; writes nothing. */
export async function validateRedirects(file: File): Promise<RedirectImportResult> {
    const { data } = await authenticatedAxiosInstance.post(`${COMMERCE_REDIRECTS}/import`, fileForm(file), {
        params: { ...instituteParams(), mode: 'validate' },
        headers: MULTIPART,
    });
    return normalizeImportResult(data);
}

/** Writes the validated file in one go; the token stands for that file planned against the rows of then. */
export async function commitRedirects(file: File, commitToken: string): Promise<RedirectImportResult> {
    const { data } = await authenticatedAxiosInstance.post(`${COMMERCE_REDIRECTS}/import`, fileForm(file), {
        params: { ...instituteParams(), mode: 'commit', commitToken },
        headers: MULTIPART,
    });
    return normalizeImportResult(data);
}

export async function undoRedirectCommit(commitId: string): Promise<RedirectUndoResult> {
    const { data } = await authenticatedAxiosInstance.post(
        `${COMMERCE_REDIRECTS}/commits/${encodeURIComponent(commitId)}/undo`,
        null,
        { params: instituteParams() }
    );
    const r = asRecord(data) ?? {};
    return { commit_id: str(r.commit_id), removed: count(r.removed), restored: count(r.restored) };
}

export async function deleteRedirect(id: string): Promise<void> {
    await authenticatedAxiosInstance.delete(`${COMMERCE_REDIRECTS}/${encodeURIComponent(id)}`, {
        params: instituteParams(),
    });
}

export async function exportRedirects(): Promise<string> {
    const res = await authenticatedAxiosInstance.get<Blob>(`${COMMERCE_REDIRECTS}/export`, {
        params: instituteParams(),
        responseType: 'blob',
    });
    const disposition = String((res.headers as Record<string, unknown>)?.['content-disposition'] ?? '');
    const fileName = /filename="?([^";]+)"?/i.exec(disposition)?.[1] ?? 'redirects.csv';
    await saveBlob(res.data, fileName);
    return fileName;
}

/* ── the last upload of this browser, for "Undo last upload" ─────────── */

const lastCommitKey = () => `commerce.redirects.last-commit.${getInstituteId() ?? 'none'}`;

/** The commit id of the last upload made in this browser, or null (storage may be unavailable). */
export function readLastCommit(): string | null {
    try {
        return globalThis.localStorage?.getItem(lastCommitKey()) ?? null;
    } catch {
        return null;
    }
}

export function rememberLastCommit(commitId: string | null): void {
    try {
        if (commitId) globalThis.localStorage?.setItem(lastCommitKey(), commitId);
        else globalThis.localStorage?.removeItem(lastCommitKey());
    } catch {
        // A browser without storage only loses the undo button after a reload.
    }
}
