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
import { Bank } from '@phosphor-icons/react';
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

export function CollectionsSection(params: Params) {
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

    return (
        <ReportSection
            title={t('collections.title', { field: fieldName })}
            icon={<Bank size={18} />}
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
                <div className="overflow-x-auto">
                    <table className="w-full text-sm">
                        <thead>
                            <tr className="border-b border-neutral-200 text-right text-xs font-semibold uppercase tracking-wide text-neutral-600">
                                <th className="py-2 pr-3 text-left">{fieldName}</th>
                                {matrix.accounts.map((a) => (
                                    <th key={a} className="min-w-32 py-2 pr-3">
                                        {accountOf(a)}
                                    </th>
                                ))}
                                <th className="py-2 pr-3">{t('payments.total')}</th>
                                <th className="py-2 pr-3">{t('column.payments')}</th>
                            </tr>
                        </thead>
                        <tbody>
                            {matrix.branches.map((b) => (
                                <tr
                                    key={b.branch}
                                    className="border-b border-neutral-100 text-right text-neutral-800"
                                >
                                    <td className="py-3 pr-3 text-left font-medium text-neutral-900">
                                        {branchOf(b.branch)}
                                    </td>
                                    {matrix.accounts.map((a) => (
                                        <td key={a} className="whitespace-nowrap py-3 pr-3">
                                            {b.byAccount[a]
                                                ? fmtCurrency(b.byAccount[a] ?? 0, currency)
                                                : '—'}
                                        </td>
                                    ))}
                                    <td className="whitespace-nowrap py-3 pr-3 font-semibold">
                                        {fmtCurrency(b.total, currency)}
                                    </td>
                                    <td className="py-3 pr-3">{fmtNumber(b.payments)}</td>
                                </tr>
                            ))}
                        </tbody>
                        <tfoot>
                            <tr className="text-right font-semibold text-neutral-900">
                                <td className="py-3 pr-3 text-left">{t('payments.total')}</td>
                                {matrix.accounts.map((a) => (
                                    <td key={a} className="whitespace-nowrap py-3 pr-3">
                                        {fmtCurrency(matrix.totals[a] ?? 0, currency)}
                                    </td>
                                ))}
                                <td className="whitespace-nowrap py-3 pr-3">
                                    {fmtCurrency(matrix.total, currency)}
                                </td>
                                <td className="py-3 pr-3">{fmtNumber(matrix.payments)}</td>
                            </tr>
                        </tfoot>
                    </table>
                </div>
            )}
            <p className="text-xs text-neutral-400">{t('collections.footnote')}</p>
        </ReportSection>
    );
}
