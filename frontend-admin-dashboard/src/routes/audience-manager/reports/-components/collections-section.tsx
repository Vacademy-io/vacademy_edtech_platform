/**
 * Reports Center — Revenue tab, money received by branch and account.
 *
 * The branch is the institute's report field (Settings → Reports), the account is what staff picked
 * under the payment mode when they recorded the payment. Covers every paid payment in the range, so
 * a column can be checked against that account's bank statement.
 */
import { useMemo } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import {
    collectionsQueryKey,
    fetchCollections,
    type CollectionRow,
} from '../-services/get-revenue-reports';
import {
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    fmtCurrency,
    fmtNumber,
    type ReportTabProps,
} from './report-shared';
import {
    Table,
    TableBody,
    TableCell,
    TableFooter,
    TableHead,
    TableHeader,
    TableRow,
} from '@/components/ui/table';

type Params = Pick<
    ReportTabProps,
    'instituteId' | 'fromDate' | 'toDate' | 'teamId' | 'counsellorUserId'
>;

export interface CollectionMatrix {
    /** Accounts, most money first; "" = no account recorded. */
    accounts: string[];
    branches: {
        branch: string;
        byAccount: Record<string, number>;
        total: number;
        payments: number;
    }[];
    totals: Record<string, number>;
    total: number;
    payments: number;
}

/** One line per branch and one column per account, across every payment mode. */
export function toMatrix(rows: CollectionRow[]): CollectionMatrix {
    const totals: Record<string, number> = {};
    const lines = new Map<string, CollectionMatrix['branches'][number]>();
    for (const r of rows) {
        const account = r.account ?? '';
        const branch = r.field_value ?? '';
        const line = lines.get(branch) ?? { branch, byAccount: {}, total: 0, payments: 0 };
        line.byAccount[account] = (line.byAccount[account] ?? 0) + r.amount;
        line.total += r.amount;
        line.payments += r.payments;
        lines.set(branch, line);
        totals[account] = (totals[account] ?? 0) + r.amount;
    }
    const branches = [...lines.values()].sort((a, b) => b.total - a.total);
    return {
        accounts: Object.keys(totals).sort((a, b) => (totals[b] ?? 0) - (totals[a] ?? 0)),
        branches,
        totals,
        total: branches.reduce((sum, b) => sum + b.total, 0),
        payments: branches.reduce((sum, b) => sum + b.payments, 0),
    };
}

/** ICICI_BANK_PUNE → Icici Bank Pune; a name typed in Settings is left as it is. */
const readable = (v: string): string =>
    /^[A-Z0-9_]+$/.test(v) && v.includes('_')
        ? v
              .replace(/_/g, ' ')
              .toLowerCase()
              .replace(/\b\w/g, (c) => c.toUpperCase())
        : v;

export function CollectionsSection({
    hideWhenEmpty = false,
    ...params
}: Params & { hideWhenEmpty?: boolean }) {
    const { t } = useTranslation('audienceManagerRevenueTab');
    const query = useQuery({
        queryKey: collectionsQueryKey(params),
        queryFn: () => fetchCollections(params),
        enabled: !!params.instituteId,
        staleTime: 60_000,
        retry: false,
    });
    const rows = useMemo(() => query.data?.rows ?? [], [query.data]);
    const matrix = useMemo(() => toMatrix(rows), [rows]);
    const currency = query.data?.currency ?? 'INR';
    const fieldName = query.data?.field_name ?? t('collections.branch');
    const branchOf = (v: string | null) => v || t('collections.noBranch');
    const accountOf = (v: string | null) => (v ? readable(v) : t('collections.noAccount'));

    if (hideWhenEmpty && query.isSuccess && rows.length === 0) return null;

    return (
        <ReportSection
            title={t('collections.title', { field: fieldName })}
            actions={
                <ExportWithColumnPickerButton
                    filename={`collections_${params.fromDate}_${params.toDate}.csv`}
                    disabled={rows.length === 0}
                    getHeadersAndRows={() => ({
                        headers: [
                            fieldName,
                            t('collections.account'),
                            t('payments.headers.mode'),
                            t('payments.headers.amount'),
                            t('column.payments'),
                            t('collections.students'),
                        ],
                        rows: rows.map((r) => [
                            branchOf(r.field_value),
                            accountOf(r.account),
                            r.mode ? readable(r.mode) : '',
                            r.amount,
                            r.payments,
                            r.students,
                        ]),
                    })}
                />
            }
        >
            {query.isLoading ? (
                <div className="h-24 animate-pulse rounded-md bg-neutral-100" aria-busy="true" />
            ) : query.isError ? (
                <ReportErrorState error={query.error} onRetry={() => query.refetch()} />
            ) : rows.length === 0 ? (
                <EmptyHint message={t('empty.noRevenue')} />
            ) : (
                <Table flush>
                    <TableHeader>
                        <TableRow>
                            <TableHead>{fieldName}</TableHead>
                            {matrix.accounts.map((a) => (
                                <TableHead key={a} className="min-w-32 text-end">
                                    {accountOf(a)}
                                </TableHead>
                            ))}
                            <TableHead className="text-end">{t('payments.total')}</TableHead>
                            <TableHead className="text-end">{t('column.payments')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {matrix.branches.map((b) => (
                            <TableRow key={b.branch}>
                                <TableCell className="font-medium text-neutral-900">
                                    {branchOf(b.branch)}
                                </TableCell>
                                {matrix.accounts.map((a) => (
                                    <TableCell key={a} className="whitespace-nowrap text-end">
                                        {b.byAccount[a]
                                            ? fmtCurrency(b.byAccount[a] ?? 0, currency)
                                            : '—'}
                                    </TableCell>
                                ))}
                                <TableCell className="whitespace-nowrap text-end font-semibold">
                                    {fmtCurrency(b.total, currency)}
                                </TableCell>
                                <TableCell className="text-end">{fmtNumber(b.payments)}</TableCell>
                            </TableRow>
                        ))}
                    </TableBody>
                    <TableFooter>
                        <TableRow>
                            <TableCell>{t('payments.total')}</TableCell>
                            {matrix.accounts.map((a) => (
                                <TableCell key={a} className="whitespace-nowrap text-end">
                                    {fmtCurrency(matrix.totals[a] ?? 0, currency)}
                                </TableCell>
                            ))}
                            <TableCell className="whitespace-nowrap text-end">
                                {fmtCurrency(matrix.total, currency)}
                            </TableCell>
                            <TableCell className="text-end">{fmtNumber(matrix.payments)}</TableCell>
                        </TableRow>
                    </TableFooter>
                </Table>
            )}
            <p className="text-xs text-neutral-500">{t('collections.footnote')}</p>
        </ReportSection>
    );
}
