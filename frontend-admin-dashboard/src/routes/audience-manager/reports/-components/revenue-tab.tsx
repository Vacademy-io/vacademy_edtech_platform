/**
 * Reports Center — Revenue tab.
 *
 * Money received from CONVERTED leads in the range (GET /v1/reports/revenue): one revenue card, a
 * daily revenue trend, and revenue per source / per counsellor. Only cash in is shown here;
 * admissions and their fees live in the Admissions tab, so the two never mix on one screen.
 */
import { useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { X } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { CollectionsSection } from './collections-section';
import { ReportLeadName } from './report-lead-name';
import {
    fetchRevenue,
    fetchRevenuePayments,
    revenueQueryKey,
    revenuePaymentsQueryKey,
    type RevenueCounsellorRow,
    type RevenueSourceRow,
} from '../-services/get-revenue-reports';
import {
    csvDay,
    EmptyHint,
    ExportWithColumnPickerButton,
    fmtCurrency,
    fmtDay,
    fmtNumber,
    ReportErrorState,
    ReportSection,
    type ReportTabProps,
    ReportTabSkeleton,
    SortableHeader,
} from './report-shared';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { codeToWords } from '@/lib/formatters';

type SourceSortKey = 'source_type' | 'revenue' | 'payments';
type CounsellorSortKey = 'name' | 'revenue' | 'payments';

export function RevenueTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerRevenueTab');
    const params = { instituteId, fromDate, toDate, teamId, counsellorUserId };
    const query = useQuery({
        queryKey: revenueQueryKey(params),
        queryFn: () => fetchRevenue(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    const [srcSort, setSrcSort] = useState<SourceSortKey>('revenue');
    const [srcDir, setSrcDir] = useState<'asc' | 'desc'>('desc');
    const [cslSort, setCslSort] = useState<CounsellorSortKey>('revenue');
    const [cslDir, setCslDir] = useState<'asc' | 'desc'>('desc');
    const [selected, setSelected] = useState<SelectedCounsellor | null>(null);
    const paymentsRef = useRef<HTMLDivElement>(null);

    const selectCounsellor = (id: string, name: string) => {
        const selecting = selected?.id !== id;
        setSelected(selecting ? { id, name } : null);
        // The payments open below the table — take the admin straight to them.
        if (selecting)
            requestAnimationFrame(() =>
                paymentsRef.current?.scrollIntoView({ behavior: 'smooth', block: 'start' })
            );
    };

    const currency = query.data?.currency ?? 'INR';

    const sources = useMemo(
        () => sortRows(query.data?.by_source ?? [], srcSort, srcDir),
        [query.data, srcSort, srcDir]
    );
    const counsellors = useMemo(
        () => sortRows(query.data?.by_counsellor ?? [], cslSort, cslDir),
        [query.data, cslSort, cslDir]
    );

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError)
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;

    const totals = query.data?.totals ?? null;
    const trend = query.data?.trend ?? [];
    const peakRevenue = Math.max(1, ...trend.map((d) => d.revenue));
    // No money in this range: one card says so, not one per breakdown.
    const nothing = !totals?.revenue && sources.length === 0 && counsellors.length === 0;

    const toggleSrc = (k: SourceSortKey) => {
        if (srcSort === k) setSrcDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        else {
            setSrcSort(k);
            setSrcDir(k === 'source_type' ? 'asc' : 'desc');
        }
    };
    const toggleCsl = (k: CounsellorSortKey) => {
        if (cslSort === k) setCslDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        else {
            setCslSort(k);
            setCslDir(k === 'name' ? 'asc' : 'desc');
        }
    };


    return (
        <div className="flex flex-col gap-6">
            <StatStrip columns={3}>
                <Stat
                    label={t('column.revenue')}
                    value={fmtCurrency(totals?.revenue ?? 0, currency)}
                />
                <Stat label={t('column.payments')} value={fmtNumber(totals?.payments ?? 0)} />
                <Stat
                    label={t('collections.students')}
                    value={fmtNumber(totals?.paying_leads ?? 0)}
                />
            </StatStrip>

            {nothing && (
                <ReportSection title={t('dailyRevenue.title')}>
                    <EmptyHint message={t('empty.noRevenue')} />
                </ReportSection>
            )}

            {!nothing && (
                <ReportSection title={t('dailyRevenue.title')}>
                    {trend.every((d) => d.revenue === 0) ? (
                        <EmptyHint message={t('empty.noRevenue')} />
                    ) : (
                        <DailyRevenueChart trend={trend} peak={peakRevenue} currency={currency} />
                    )}
                    <p className="text-caption text-neutral-500">{t('dailyRevenue.footnote')}</p>
                </ReportSection>
            )}

            <CollectionsSection
                instituteId={instituteId}
                fromDate={fromDate}
                toDate={toDate}
                teamId={teamId}
                counsellorUserId={counsellorUserId}
                hideWhenEmpty={nothing}
            />

            {!nothing && (
            <>
            <ReportSection
                title={t('bySource.title')}
                actions={
                    <ExportWithColumnPickerButton
                        filename={`revenue-by-source_${fromDate}_${toDate}.csv`}
                        disabled={sources.length === 0}
                        getHeadersAndRows={() => ({
                            headers: [
                                t('column.source'),
                                t('column.revenue'),
                                t('column.payments'),
                            ],
                            rows: sources.map((r) => [r.source_type, r.revenue, r.payments]),
                        })}
                    />
                }
            >
                {sources.length === 0 ? (
                    <EmptyHint message={t('empty.noRevenue')} />
                ) : (
                    <Table flush>
                            <TableHeader>
                                <TableRow className="whitespace-nowrap">
                                    <SortableHeader
                                        label={t('column.source')}
                                        sortKey="source_type"
                                        current={srcSort}
                                        dir={srcDir}
                                        onClick={toggleSrc}
                                        align="left"
                                    />
                                    <SortableHeader
                                        label={t('column.revenue')}
                                        sortKey="revenue"
                                        current={srcSort}
                                        dir={srcDir}
                                        onClick={toggleSrc}
                                    />
                                    <SortableHeader
                                        label={t('column.payments')}
                                        sortKey="payments"
                                        current={srcSort}
                                        dir={srcDir}
                                        onClick={toggleSrc}
                                    />
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {sources.map((r) => (
                                    <TableRow
                                        key={r.source_type}
                                    >
                                        <TableCell className="font-medium text-neutral-900">
                                            {codeToWords(r.source_type)}
                                        </TableCell>
                                        <TableCell className="text-end font-semibold">
                                            {fmtCurrency(r.revenue, currency)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(r.payments)}
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                )}
            </ReportSection>

            <ReportSection
                title={t('byCounsellor.title')}
                actions={
                    <ExportWithColumnPickerButton
                        filename={`revenue-by-counsellor_${fromDate}_${toDate}.csv`}
                        disabled={counsellors.length === 0}
                        getHeadersAndRows={() => ({
                            headers: [
                                t('column.counsellor'),
                                t('column.revenue'),
                                t('column.payments'),
                            ],
                            rows: counsellors.map((r) => [
                                r.name ?? r.user_id,
                                r.revenue,
                                r.payments,
                            ]),
                        })}
                    />
                }
            >
                {counsellors.length === 0 ? (
                    <EmptyHint message={t('empty.noCounsellorRevenue')} />
                ) : (
                    <Table flush>
                            <TableHeader>
                                <TableRow className="whitespace-nowrap">
                                    <SortableHeader
                                        label={t('column.counsellor')}
                                        sortKey="name"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                        align="left"
                                    />
                                    <SortableHeader
                                        label={t('column.revenue')}
                                        sortKey="revenue"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                    />
                                    <SortableHeader
                                        label={t('column.payments')}
                                        sortKey="payments"
                                        current={cslSort}
                                        dir={cslDir}
                                        onClick={toggleCsl}
                                    />
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {counsellors.map((r) => (
                                    <TableRow
                                        key={r.user_id}
                                        onClick={() =>
                                            selectCounsellor(r.user_id, r.name ?? r.user_id)
                                        }
                                        aria-selected={selected?.id === r.user_id}
                                        title={t('payments.rowHint')}
                                        className={cn(
                                            'cursor-pointer',
                                            selected?.id === r.user_id &&
                                                'bg-primary-50'
                                        )}
                                    >
                                        <TableCell className="font-medium text-neutral-900">
                                            {r.name ?? r.user_id}
                                        </TableCell>
                                        <TableCell className="text-end font-semibold">
                                            {fmtCurrency(r.revenue, currency)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(r.payments)}
                                        </TableCell>
                                    </TableRow>
                                ))}
                            </TableBody>
                        </Table>
                )}
                <p className="text-caption text-neutral-500">
                    {t('byCounsellor.footnote')} {t('payments.rowHint')}
                </p>
            </ReportSection>
            </>
            )}

            <div ref={paymentsRef} className="scroll-mt-4">
                {selected && (
                    <CounsellorPayments
                        params={{ instituteId, fromDate, toDate, teamId }}
                        counsellor={selected}
                        onClose={() => setSelected(null)}
                    />
                )}
            </div>
        </div>
    );
}

// ── Payments behind the clicked counsellor's Collected ─────────────────

interface SelectedCounsellor {
    id: string;
    name: string;
}

interface CounsellorPaymentsProps {
    params: { instituteId: string; fromDate?: string; toDate?: string; teamId?: string };
    counsellor: SelectedCounsellor;
    onClose: () => void;
}

/** ONLINE_PAYMENT → Online Payment. */
function humanize(v: string | null | undefined): string {
    if (!v) return '';
    return v
        .replace(/_/g, ' ')
        .toLowerCase()
        .replace(/\b\w/g, (c) => c.toUpperCase());
}

function CounsellorPayments({ params, counsellor, onClose }: CounsellorPaymentsProps) {
    const { t } = useTranslation('audienceManagerRevenueTab');
    // Scoping to the clicked counsellor returns exactly the payments summed in that row.
    const p = { ...params, counsellorUserId: counsellor.id };
    const query = useQuery({
        queryKey: revenuePaymentsQueryKey(p),
        queryFn: () => fetchRevenuePayments(p),
        enabled: !!params.instituteId,
        staleTime: 60_000,
        retry: false,
    });
    const data = query.data;
    const rows = data?.payments ?? [];
    const currency = data?.currency ?? 'INR';
    const mode = (r: (typeof rows)[number]) =>
        [humanize(r.payment_mode), humanize(r.payment_sub_mode)].filter(Boolean).join(' / ');

    return (
        <ReportSection
            title={t('payments.title', { name: counsellor.name })}
            actions={
                <div className="flex items-center gap-3">
                    {data && (
                        <span className="text-xs text-neutral-500">
                            {t('payments.summary', {
                                count: data.count,
                                amount: fmtCurrency(data.total, currency),
                            })}
                        </span>
                    )}
                    <ExportWithColumnPickerButton
                        filename={`revenue-payments_${counsellor.name}_${params.fromDate}_${params.toDate}.csv`}
                        disabled={rows.length === 0}
                        getHeadersAndRows={() => ({
                            headers: [
                                t('payments.headers.date'),
                                t('payments.headers.student'),
                                t('payments.headers.phone'),
                                t('payments.headers.courses'),
                                t('payments.headers.amount'),
                                t('payments.headers.mode'),
                                t('payments.headers.reference'),
                                t('payments.headers.receipt'),
                                t('payments.headers.source'),
                                t('payments.headers.enteredOn'),
                            ],
                            rows: rows.map((r) => [
                                csvDay(r.payment_date),
                                r.student_name,
                                r.phone,
                                r.courses,
                                r.amount,
                                mode(r),
                                r.payment_reference,
                                r.receipt_number,
                                r.source_type,
                                csvDay(r.entered_on),
                            ]),
                        })}
                    />
                    <button
                        type="button"
                        onClick={onClose}
                        aria-label={t('payments.close')}
                        title={t('payments.close')}
                        className="rounded-md p-1 text-neutral-500 hover:bg-neutral-100 hover:text-neutral-700"
                    >
                        <X size={16} />
                    </button>
                </div>
            }
        >
            {query.isLoading ? (
                <div className="py-8 text-center text-sm text-neutral-500">
                    {t('payments.loading')}
                </div>
            ) : query.isError ? (
                <ReportErrorState error={query.error} onRetry={() => query.refetch()} />
            ) : rows.length === 0 ? (
                <EmptyHint message={t('payments.empty', { name: counsellor.name })} />
            ) : (
                <div className="overflow-x-auto">
                    <Table>
                        <TableHeader>
                            <TableRow className="whitespace-nowrap">
                                <TableHead>#</TableHead>
                                <TableHead>{t('payments.headers.date')}</TableHead>
                                <TableHead>{t('payments.headers.student')}</TableHead>
                                <TableHead>{t('payments.headers.courses')}</TableHead>
                                <TableHead className="text-end">
                                    {t('payments.headers.amount')}
                                </TableHead>
                                <TableHead>{t('payments.headers.mode')}</TableHead>
                                <TableHead>{t('payments.headers.receipt')}</TableHead>
                                <TableHead>{t('payments.headers.source')}</TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {rows.map((r, i) => (
                                <TableRow
                                    key={r.payment_id}
                                >
                                    <TableCell className="text-neutral-600">{i + 1}</TableCell>
                                    <TableCell className="whitespace-nowrap">
                                        {fmtDay(r.payment_date)}
                                        {r.entered_on && r.entered_on !== r.payment_date && (
                                            <div className="text-xs text-neutral-500">
                                                {t('payments.enteredOn', {
                                                    date: fmtDay(r.entered_on),
                                                })}
                                            </div>
                                        )}
                                    </TableCell>
                                    <TableCell className="min-w-48">
                                        <ReportLeadName
                                            lead={{
                                                userId: r.user_id,
                                                name: r.student_name,
                                                phone: r.phone,
                                            }}
                                            contact={r.phone}
                                        />
                                    </TableCell>
                                    <TableCell className="min-w-56">
                                        {r.courses ?? '—'}
                                    </TableCell>
                                    <TableCell className="whitespace-nowrap text-end font-semibold">
                                        {fmtCurrency(r.amount, currency)}
                                    </TableCell>
                                    <TableCell className="min-w-40">
                                        {mode(r) || '—'}
                                        {r.payment_reference && (
                                            <div className="text-xs text-neutral-500">
                                                {r.payment_reference}
                                            </div>
                                        )}
                                    </TableCell>
                                    <TableCell className="whitespace-nowrap">
                                        {r.receipt_number ?? '—'}
                                    </TableCell>
                                    <TableCell>
                                        {codeToWords(r.source_type) || '—'}
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                        <TableFooter>
                            <TableRow className="font-semibold">
                                <TableCell colSpan={4}>
                                    {t('payments.total')}
                                </TableCell>
                                <TableCell className="whitespace-nowrap text-end">
                                    {fmtCurrency(data?.total ?? 0, currency)}
                                </TableCell>
                                <TableCell colSpan={3} />
                            </TableRow>
                        </TableFooter>
                    </Table>
                    {data?.truncated && (
                        <p className="pt-2 text-xs text-neutral-500">
                            {t('payments.truncated', { shown: rows.length, count: data.count })}
                        </p>
                    )}
                </div>
            )}
        </ReportSection>
    );
}

/** Generic null-aware sort shared by both tables. */
function sortRows<T extends RevenueSourceRow | RevenueCounsellorRow, K extends keyof T>(
    rows: T[],
    key: K,
    dir: 'asc' | 'desc'
): T[] {
    const list = [...rows];
    list.sort((a, b) => {
        const av = a[key] as unknown;
        const bv = b[key] as unknown;
        if (av == null && bv == null) return 0;
        if (av == null) return 1;
        if (bv == null) return -1;
        if (typeof av === 'number' && typeof bv === 'number')
            return dir === 'asc' ? av - bv : bv - av;
        const s = String(av).localeCompare(String(bv));
        return dir === 'asc' ? s : -s;
    });
    return list;
}

/**
 * Daily revenue bars with an instant hover label. The native `title` tooltip waited about a
 * second and only fired on the bar itself, so a short bar was hard to read; here the whole day
 * column is the hover target and the date + amount show at once.
 */
function DailyRevenueChart({
    trend,
    peak,
    currency,
}: {
    trend: { date: string; revenue: number; payments: number }[];
    peak: number;
    currency: string;
}) {
    const { t } = useTranslation('audienceManagerRevenueTab');
    const [hovered, setHovered] = useState<number | null>(null);
    const n = trend.length;
    return (
        <div className="relative h-40" onMouseLeave={() => setHovered(null)}>
            <div className="flex h-full items-end gap-0.5 overflow-x-auto">
                {trend.map((d, i) => (
                    <div
                        key={d.date}
                        onMouseEnter={() => setHovered(i)}
                        aria-label={t('dailyRevenue.barTooltip', {
                            date: fmtDay(d.date),
                            amount: fmtCurrency(d.revenue, currency),
                            count: d.payments,
                        })}
                        className={cn(
                            'flex h-full flex-1 cursor-default items-end rounded-sm',
                            hovered === i && 'bg-neutral-100'
                        )}
                    >
                        {/* Height is data-driven; colour comes from a Tailwind utility class. */}
                        <div
                            className={cn(
                                'w-full rounded-t',
                                hovered === i ? 'bg-green-600' : 'bg-green-500/80'
                            )}
                            style={{ height: `${Math.max(2, (d.revenue / peak) * 100)}%` }}
                        />
                    </div>
                ))}
            </div>
            {hovered != null && trend[hovered] && (
                <div
                    className={cn(
                        'pointer-events-none absolute top-0 z-10 whitespace-nowrap rounded-md border border-neutral-200 bg-white px-2.5 py-1.5 text-xs shadow-md',
                        // Keep the label inside the card at both ends of the range.
                        hovered < n / 4
                            ? 'translate-x-0'
                            : hovered > (n * 3) / 4
                              ? '-translate-x-full'
                              : '-translate-x-1/2'
                    )}
                    // Horizontal position follows the hovered day — layout, not a colour/spacing token.
                    style={{ left: `${((hovered + 0.5) / n) * 100}%` }}
                >
                    <div className="font-semibold text-neutral-900">
                        {fmtDay(trend[hovered].date)}
                    </div>
                    <div className="tabular-nums text-neutral-700">
                        {t('dailyRevenue.hoverAmount', {
                            amount: fmtCurrency(trend[hovered].revenue, currency),
                            count: trend[hovered].payments,
                        })}
                    </div>
                </div>
            )}
        </div>
    );
}
