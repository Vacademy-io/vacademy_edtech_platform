/**
 * Reports Center — Sources tab.
 *
 * Per-source lead quality table from GET /v1/reports/source-performance:
 * Source · Leads · Connected · Interested · Won · Conv % plus the Wave-2/3
 * Spend / CPL / ROI columns (rendered as an em-dash with a "coming with spend
 * tracking" tooltip while the backend returns null). Rows drill through to
 * Recent Leads pre-filtered by ?source=<type>.
 */
import { useMemo, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { CaretRight } from '@phosphor-icons/react';
import { Tooltip, TooltipContent, TooltipProvider, TooltipTrigger } from '@/components/ui/tooltip';
import { cn } from '@/lib/utils';
import {
    fetchSourcePerformance,
    sourcePerformanceQueryKey,
    type SourcePerformanceRow,
} from '../-services/get-crm-reports';
import {
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    SortableHeader,
    convRateClass,
    fmtCurrency,
    fmtNumber,
    fmtPct,
    sourceDrillSearch,
    type ReportTabProps,
} from './report-shared';
import { Table, TableBody, TableCell, TableFooter, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { codeToWords, formatNumber } from '@/lib/formatters';

/** Where the row drill-through lands. */
const RECENT_LEADS_ROUTE = '/audience-manager/recent-leads' as const;

type SortKey =
    | 'source_type'
    | 'leads'
    | 'connected_leads'
    | 'interested'
    | 'won'
    | 'conversion_rate'
    | 'revenue';

export function SourcesTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
    subOrgIds,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerSourcesTab');
    const navigate = useNavigate();
    const params = {
        instituteId,
        fromDate,
        toDate,
        teamId,
        counsellorUserId,
        audienceId,
        subOrgIds,
    };

    const query = useQuery({
        queryKey: sourcePerformanceQueryKey(params),
        queryFn: () => fetchSourcePerformance(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    const [sortKey, setSortKey] = useState<SortKey>('leads');
    const [sortDir, setSortDir] = useState<'asc' | 'desc'>('desc');

    const rows = useMemo(() => {
        const list = [...(query.data?.rows ?? [])];
        list.sort((a, b) => {
            const av = a[sortKey];
            const bv = b[sortKey];
            // Nulls sink to the bottom regardless of direction.
            if (av == null && bv == null) return 0;
            if (av == null) return 1;
            if (bv == null) return -1;
            if (typeof av === 'number' && typeof bv === 'number') {
                return sortDir === 'asc' ? av - bv : bv - av;
            }
            const s = String(av).localeCompare(String(bv));
            return sortDir === 'asc' ? s : -s;
        });
        return list;
    }, [query.data, sortKey, sortDir]);

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError) {
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    }

    const totals = query.data?.totals ?? null;
    // Money spent arrives with ad accounts: until a source has any, its columns stay away.
    const hasSpend = rows.some((r) => r.spend != null || r.cpl != null || r.roi != null);

    const toggleSort = (k: SortKey) => {
        if (sortKey === k) {
            setSortDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        } else {
            setSortKey(k);
            setSortDir(k === 'source_type' ? 'asc' : 'desc');
        }
    };


    return (
        <ReportSection
            title={t('title')}
            actions={
                <ExportWithColumnPickerButton
                    filename={`source-performance_${fromDate}_${toDate}.csv`}
                    disabled={rows.length === 0}
                    getHeadersAndRows={() => {
                        const exportable = totals ? [...rows, totals] : rows;
                        return {
                            headers: [
                                t('columns.source'),
                                t('columns.leads'),
                                t('columns.connected'),
                                t('columns.interested'),
                                t('columns.won'),
                                t('columns.convRate'),
                                t('columns.revenue'),
                                t('columns.spend'),
                                t('columns.cpl'),
                                t('columns.roi'),
                            ],
                            rows: exportable.map((r) => [
                                r.source_type ?? t('csvTotalRow'),
                                r.leads,
                                r.connected_leads,
                                r.interested,
                                r.won,
                                r.conversion_rate,
                                r.revenue,
                                r.spend,
                                r.cpl,
                                r.roi,
                            ]),
                        };
                    }}
                />
            }
        >
            {rows.length === 0 ? (
                <EmptyHint message={t('emptyMessage')} />
            ) : (
                <TooltipProvider delayDuration={150}>
                    <Table flush>
                            <TableHeader>
                                <TableRow className="whitespace-nowrap">
                                    <SortableHeader
                                        label={t('columns.source')}
                                        sortKey="source_type"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                        align="left"
                                    />
                                    <SortableHeader
                                        label={t('columns.leads')}
                                        sortKey="leads"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                    />
                                    <SortableHeader
                                        label={t('columns.connected')}
                                        sortKey="connected_leads"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                    />
                                    <SortableHeader
                                        label={t('columns.interested')}
                                        sortKey="interested"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                    />
                                    <SortableHeader
                                        label={t('columns.won')}
                                        sortKey="won"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                    />
                                    <SortableHeader
                                        label={t('columns.convRate')}
                                        sortKey="conversion_rate"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                    />
                                    <SortableHeader
                                        label={t('columns.revenue')}
                                        sortKey="revenue"
                                        current={sortKey}
                                        dir={sortDir}
                                        onClick={toggleSort}
                                    />
                                    {hasSpend && (
                                        <>
                                            <TableHead className="text-end">{t('columns.spend')}</TableHead>
                                            <TableHead className="text-end">{t('columns.cpl')}</TableHead>
                                            <TableHead className="text-end">{t('columns.roi')}</TableHead>
                                        </>
                                    )}
                                </TableRow>
                            </TableHeader>
                            <TableBody>
                                {rows.map((r) => (
                                    <TableRow
                                        key={r.source_type ?? 'UNKNOWN'}
                                        className="group cursor-pointer"
                                        onClick={() =>
                                            navigate({
                                                to: RECENT_LEADS_ROUTE,
                                                search: sourceDrillSearch(r),
                                            })
                                        }
                                    >
                                        <TableCell>
                                            <span className="flex items-center gap-1 font-medium text-neutral-900">
                                                {codeToWords(r.source_type) || t('unknownSource')}
                                                <CaretRight
                                                    size={12}
                                                    className="text-neutral-300 transition-colors group-hover:text-neutral-500"
                                                />
                                            </span>
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(r.leads)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(r.connected_leads)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(r.interested)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(r.won)}
                                        </TableCell>
                                        <TableCell
                                            className={cn(
                                                'text-end',
                                                convRateClass(r.conversion_rate)
                                            )}
                                        >
                                            {fmtPct(r.conversion_rate)}
                                        </TableCell>
                                        <TableCell className="text-end font-medium">
                                            {r.revenue ? fmtCurrency(r.revenue) : '—'}
                                        </TableCell>
                                        {hasSpend && (
                                            <>
                                                <WaveTwoCell value={r.spend} />
                                                <WaveTwoCell value={r.cpl} />
                                                <WaveTwoCell value={r.roi} />
                                            </>
                                        )}
                                    </TableRow>
                                ))}
                            </TableBody>
                            {totals && (
                                <TableFooter>
                                    <TableRow>
                                        <TableCell>{t('footerTotal')}</TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(totals.leads)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(totals.connected_leads)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(totals.interested)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {fmtNumber(totals.won)}
                                        </TableCell>
                                        <TableCell
                                            className={cn(
                                                'text-end',
                                                convRateClass(totals.conversion_rate)
                                            )}
                                        >
                                            {fmtPct(totals.conversion_rate)}
                                        </TableCell>
                                        <TableCell className="text-end">
                                            {totals.revenue ? fmtCurrency(totals.revenue) : '—'}
                                        </TableCell>
                                        {hasSpend && (
                                            <>
                                                <WaveTwoCell value={totals.spend} />
                                                <WaveTwoCell value={totals.cpl} />
                                                <WaveTwoCell value={totals.roi} />
                                            </>
                                        )}
                                    </TableRow>
                                </TableFooter>
                            )}
                        </Table>
                </TooltipProvider>
            )}
            <p className="text-caption text-neutral-500">
                {t('footnote.connected')} {t('footnote.interested')}{' '}
                {t('footnote.won')}
            </p>
        </ReportSection>
    );
}

/**
 * Spend / CPL / ROI cell — these arrive once ad-spend tracking ships (Wave 2/3).
 * Until then the backend sends null and we render a subtle em-dash + tooltip.
 */
function WaveTwoCell({ value }: { value: SourcePerformanceRow['spend'] }) {
    const { t } = useTranslation('audienceManagerSourcesTab');
    if (value != null) {
        return (
            <TableCell className="text-end">{formatNumber(value)}</TableCell>
        );
    }
    return (
        <TableCell className="text-end">
            <Tooltip>
                <TooltipTrigger asChild>
                    <span className="cursor-default text-neutral-300">—</span>
                </TooltipTrigger>
                <TooltipContent side="top" className="text-xs">
                    {t('waveTwoCell.comingSoon')}
                </TooltipContent>
            </Tooltip>
        </TableCell>
    );
}
