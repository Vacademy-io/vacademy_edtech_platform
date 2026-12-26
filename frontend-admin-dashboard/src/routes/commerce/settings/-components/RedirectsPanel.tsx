import { useRef, useState } from 'react';
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { ArrowCounterClockwise, DownloadSimple, Trash, UploadSimple } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Skeleton } from '@/components/ui/skeleton';
import { PlainSelect, SectionCard } from '@/routes/commerce/-components/CatalogueBits';
import { CommerceErrorState } from '@/routes/commerce/-components/CommerceStates';
import { ConfirmDialog } from '@/routes/commerce/inventory/-components/inventory-ui';
import { Field, OrderErrorAlert, OrderNotice, inputClass, useOrderErrorText } from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import {
    MATCH_TYPES,
    MAX_REDIRECT_FILE_BYTES,
    REDIRECTS_PAGE_SIZE,
    REDIRECT_STATUSES,
    type RedirectFilters,
    type RedirectImportResult,
    type RedirectRow,
    commitRedirects,
    deleteRedirect,
    exportRedirects,
    fetchRedirects,
    readLastCommit,
    redirectKeys,
    rememberLastCommit,
    undoRedirectCommit,
    validateRedirects,
} from './redirects-api';

const NS = 'commerceSettingsStorefront';

/**
 * Old-site redirects on the existing admin API: search and filters, a page of
 * 50, "Upload CSV" → the validation by row → Commit (with the token the
 * validation answered), "Undo last upload", delete one row, Export.
 */
export function RedirectsPanel({ editable }: { editable: boolean }) {
    const { t: tsf } = useTranslation(NS);
    const errorText = useOrderErrorText();
    const queryClient = useQueryClient();
    const fileInput = useRef<HTMLInputElement>(null);
    const [filters, setFilters] = useState<RedirectFilters>({ q: '', matchType: '', statusCode: '', page: 0 });
    const [search, setSearch] = useState('');
    const [file, setFile] = useState<File | null>(null);
    const [validation, setValidation] = useState<RedirectImportResult | null>(null);
    const [lastCommit, setLastCommit] = useState<string | null>(() => readLastCommit());
    const [error, setError] = useState<OrderError | null>(null);
    const [fileProblem, setFileProblem] = useState<string | null>(null);
    const [deleting, setDeleting] = useState<RedirectRow | null>(null);
    const [undoing, setUndoing] = useState(false);

    const query = useQuery({
        queryKey: redirectKeys.list(filters),
        queryFn: () => fetchRedirects(filters),
        placeholderData: keepPreviousData,
        staleTime: 15 * 1000,
    });

    const refresh = () => queryClient.invalidateQueries({ queryKey: redirectKeys.all() });
    const setFilter = (patch: Partial<RedirectFilters>) => setFilters((current) => ({ ...current, ...patch, page: 0 }));

    const pickFile = async (picked: File | null) => {
        setError(null);
        setFileProblem(null);
        setValidation(null);
        setFile(picked);
        if (!picked) return;
        if (picked.size > MAX_REDIRECT_FILE_BYTES) {
            setFileProblem(tsf('redirects.fileTooBig'));
            return;
        }
        try {
            setValidation(await validateRedirects(picked));
        } catch (failure) {
            setError(readOrderError(failure));
        }
    };

    const commit = async () => {
        if (!file || !validation?.commit_token) return;
        setError(null);
        try {
            const result = await commitRedirects(file, validation.commit_token);
            rememberLastCommit(result.commit_id);
            setLastCommit(result.commit_id);
            setValidation(null);
            setFile(null);
            toast.success(tsf('redirects.committed', { created: result.to_create, updated: result.to_update }));
            await refresh();
        } catch (failure) {
            setError(readOrderError(failure));
        }
    };

    const undo = async () => {
        if (!lastCommit) return;
        const result = await undoRedirectCommit(lastCommit);
        rememberLastCommit(null);
        setLastCommit(null);
        toast.success(tsf('redirects.undone', { removed: result.removed, restored: result.restored }));
        await refresh();
    };

    const remove = async () => {
        if (!deleting) return;
        await deleteRedirect(deleting.id);
        toast.success(tsf('redirects.deleted'));
        await refresh();
    };

    const exportAll = async () => {
        setError(null);
        try {
            await exportRedirects();
        } catch (failure) {
            setError(readOrderError(failure));
        }
    };

    const page = query.data;
    const pages = page ? Math.max(1, Math.ceil(page.total / REDIRECTS_PAGE_SIZE)) : 1;

    return (
        <SectionCard
            title={tsf('redirects.title')}
            description={tsf('redirects.description')}
            actions={
                <>
                    <MyButton type="button" buttonType="secondary" scale="small" onAsyncClick={exportAll}>
                        <DownloadSimple size={14} />
                        {tsf('redirects.export')}
                    </MyButton>
                    {editable && lastCommit && (
                        <MyButton type="button" buttonType="secondary" scale="small" onClick={() => setUndoing(true)}>
                            <ArrowCounterClockwise size={14} />
                            {tsf('redirects.undo')}
                        </MyButton>
                    )}
                    {editable && (
                        <MyButton
                            type="button"
                            buttonType="primary"
                            scale="small"
                            onClick={() => fileInput.current?.click()}
                        >
                            <UploadSimple size={14} />
                            {tsf('redirects.upload')}
                        </MyButton>
                    )}
                </>
            }
        >
            <input
                ref={fileInput}
                type="file"
                accept=".csv,text/csv"
                className="hidden"
                data-testid="redirects-file"
                onChange={(event) => {
                    const picked = event.target.files?.[0] ?? null;
                    event.target.value = '';
                    void pickFile(picked);
                }}
            />
            <p className="text-caption text-muted-foreground">{tsf('redirects.format')}</p>
            <OrderErrorAlert error={error} />
            {fileProblem && (
                <OrderNotice tone="danger">
                    <p>{fileProblem}</p>
                </OrderNotice>
            )}

            {validation && <ValidationResult result={validation} onCommit={commit} onCancel={() => setValidation(null)} />}

            <div className="flex flex-col gap-3 sm:flex-row sm:items-end">
                <Field label={tsf('redirects.search')} htmlFor="redirects-search" className="sm:flex-1">
                    <input
                        id="redirects-search"
                        type="search"
                        className={inputClass}
                        value={search}
                        placeholder={tsf('redirects.searchPlaceholder')}
                        onChange={(event) => setSearch(event.target.value)}
                        onKeyDown={(event) => {
                            if (event.key === 'Enter') setFilter({ q: search });
                        }}
                        onBlur={() => search !== filters.q && setFilter({ q: search })}
                    />
                </Field>
                <PlainSelect
                    label={tsf('redirects.matchType')}
                    value={filters.matchType}
                    noneLabel={tsf('redirects.any')}
                    options={MATCH_TYPES.map((value) => ({ value, label: tsf(`redirects.match.${value}`) }))}
                    onChange={(value) => setFilter({ matchType: value })}
                    className="sm:w-44"
                />
                <PlainSelect
                    label={tsf('redirects.status')}
                    value={filters.statusCode}
                    noneLabel={tsf('redirects.any')}
                    options={REDIRECT_STATUSES.map((value) => ({
                        value: String(value),
                        label: tsf(`redirects.statuses.${value}`),
                    }))}
                    onChange={(value) => setFilter({ statusCode: value })}
                    className="sm:w-44"
                />
            </div>

            {query.isLoading ? (
                <Skeleton className="h-40 w-full" />
            ) : query.isError || !page ? (
                <CommerceErrorState message={errorText(readOrderError(query.error))} onRetry={() => void query.refetch()} />
            ) : page.rows.length === 0 ? (
                <p className="text-body text-muted-foreground" data-testid="redirects-empty">
                    {tsf('redirects.empty')}
                </p>
            ) : (
                <div className="overflow-x-auto rounded-lg border border-border">
                    <table className="w-full text-caption">
                        <thead className="bg-neutral-50 text-muted-foreground">
                            <tr>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.from')}</th>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.to')}</th>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.status')}</th>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.match')}</th>
                                {editable && <th className="p-2" aria-label={tsf('redirects.columns.actions')} />}
                            </tr>
                        </thead>
                        <tbody>
                            {page.rows.map((row) => (
                                <tr key={row.id} className="border-t border-border" data-testid="redirect-row">
                                    <td className="break-all p-2 font-mono text-foreground">{row.from_path}</td>
                                    <td className="break-all p-2 font-mono text-foreground">
                                        {row.to_path ?? tsf('redirects.gone')}
                                    </td>
                                    <td className="p-2 text-foreground">{row.status_code}</td>
                                    <td className="p-2 text-foreground">{tsf(`redirects.match.${row.match_type}`)}</td>
                                    {editable && (
                                        <td className="p-2 text-end">
                                            <MyButton
                                                type="button"
                                                buttonType="text"
                                                scale="small"
                                                aria-label={tsf('redirects.delete', { path: row.from_path })}
                                                onClick={() => setDeleting(row)}
                                            >
                                                <Trash size={14} />
                                            </MyButton>
                                        </td>
                                    )}
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
            {page && page.total > 0 && (
                <div className="flex flex-wrap items-center justify-between gap-2 text-caption text-muted-foreground">
                    <span>{tsf('redirects.pageOf', { page: filters.page + 1, pages, total: page.total })}</span>
                    <div className="flex gap-2">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={filters.page === 0}
                            onClick={() => setFilters((current) => ({ ...current, page: current.page - 1 }))}
                        >
                            {tsf('redirects.previous')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            disable={filters.page + 1 >= pages}
                            onClick={() => setFilters((current) => ({ ...current, page: current.page + 1 }))}
                        >
                            {tsf('redirects.next')}
                        </MyButton>
                    </div>
                </div>
            )}
            <p className="text-caption text-muted-foreground">{tsf('withinAMinute')}</p>

            <ConfirmDialog
                open={!!deleting}
                onOpenChange={(open) => !open && setDeleting(null)}
                heading={tsf('redirects.deleteTitle')}
                confirmLabel={tsf('redirects.deleteConfirm')}
                onConfirm={remove}
                danger
            >
                <p className="break-all">{tsf('redirects.deleteBody', { path: deleting?.from_path ?? '' })}</p>
            </ConfirmDialog>
            <ConfirmDialog
                open={undoing}
                onOpenChange={setUndoing}
                heading={tsf('redirects.undoTitle')}
                confirmLabel={tsf('redirects.undoConfirm')}
                onConfirm={undo}
                danger
            >
                <p>{tsf('redirects.undoBody')}</p>
            </ConfirmDialog>
        </SectionCard>
    );
}

function ValidationResult({
    result,
    onCommit,
    onCancel,
}: {
    result: RedirectImportResult;
    onCommit: () => Promise<void>;
    onCancel: () => void;
}) {
    const { t } = useTranslation('commerce');
    const { t: tsf } = useTranslation(NS);
    const canCommit = result.error_count === 0 && !!result.commit_token;
    return (
        <div className="flex flex-col gap-3 rounded-lg border border-border p-3" data-testid="redirects-validation">
            <OrderNotice tone={canCommit ? 'success' : 'danger'}>
                <p>
                    {tsf('redirects.plan', {
                        file: result.file_name ?? '',
                        total: result.rows_total,
                        create: result.to_create,
                        update: result.to_update,
                        unchanged: result.unchanged,
                    })}
                </p>
                <p>{tsf('redirects.issueCounts', { errors: result.error_count, warnings: result.warning_count })}</p>
            </OrderNotice>
            {result.issues.length > 0 && (
                <div className="max-h-64 overflow-auto rounded-lg border border-border">
                    <table className="w-full text-caption">
                        <thead className="bg-neutral-50 text-muted-foreground">
                            <tr>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.row')}</th>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.severity')}</th>
                                <th className="p-2 text-start font-medium">{tsf('redirects.columns.problem')}</th>
                            </tr>
                        </thead>
                        <tbody>
                            {result.issues.map((issue, index) => (
                                <tr key={index} className="border-t border-border" data-testid="redirect-issue">
                                    <td className="p-2 text-foreground">
                                        {issue.row === 0 ? tsf('redirects.wholeFile') : issue.row}
                                    </td>
                                    <td
                                        className={
                                            issue.severity === 'error' ? 'p-2 text-danger-600' : 'p-2 text-warning-600'
                                        }
                                    >
                                        {tsf(`redirects.severity.${issue.severity}`)}
                                    </td>
                                    <td className="p-2 text-foreground">{issue.message || issue.code}</td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            )}
            {result.issues_truncated && (
                <p className="text-caption text-muted-foreground">{tsf('redirects.issuesTruncated')}</p>
            )}
            <div className="flex flex-wrap justify-end gap-2">
                <MyButton type="button" buttonType="secondary" scale="small" onClick={onCancel}>
                    {t('common.cancel')}
                </MyButton>
                <MyButton type="button" buttonType="primary" scale="small" disable={!canCommit} onAsyncClick={onCommit}>
                    {tsf('redirects.commit')}
                </MyButton>
            </div>
        </div>
    );
}
