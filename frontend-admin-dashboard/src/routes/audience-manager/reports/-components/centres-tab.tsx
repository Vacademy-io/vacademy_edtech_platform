/**
 * Reports: one row per centre with its leads, enrolments and conversion rate, opening to the same
 * figures for each of its lead sources. From GET /v1/reports/centre-performance.
 */
import { Fragment, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { CaretDown, CaretRight } from '@phosphor-icons/react';
import { cn } from '@/lib/utils';
import { useInstituteCentres } from '@/routes/financial-management/manage-finances/-hooks/useInstituteCentres';
import {
    centrePerformanceQueryKey,
    fetchCentrePerformance,
    type CentrePerformanceRow,
    type CentreSourceRow,
} from '../-services/get-crm-reports';
import {
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    convRateClass,
    fmtNumber,
    fmtPct,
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
import { codeToWords } from '@/lib/formatters';

export function CentresTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
    audienceId,
    subOrgIds,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerSourcesTab');
    const { centreTerm } = useInstituteCentres();
    const centre = centreTerm.toLowerCase();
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
        queryKey: centrePerformanceQueryKey(params),
        queryFn: () => fetchCentrePerformance(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });
    const [toggled, setToggled] = useState<Set<string>>(new Set());

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError) {
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;
    }

    const rows = query.data?.rows ?? [];
    const totals = query.data?.totals ?? null;
    const nameOf = (r: CentrePerformanceRow) => r.centre_name ?? t('centres.noCentre', { centre });
    // A student added without an enquiry has no source to show.
    const sourceName = (s: CentreSourceRow) =>
        s.source_type !== 'UNKNOWN'
            ? codeToWords(s.source_type)
            : s.leads === 0
              ? t('centres.noEnquiry')
              : t('unknownSource');
    // With a single centre there is nothing to compare, so it starts open.
    const isOpen = (key: string) => toggled.has(key) !== (rows.length === 1);
    const toggle = (key: string) =>
        setToggled((prev) => {
            const next = new Set(prev);
            if (!next.delete(key)) next.add(key);
            return next;
        });

    return (
        <ReportSection
            title={t('centres.title', { centre })}
            actions={
                <ExportWithColumnPickerButton
                    filename={`by-${centre.replace(/\W+/g, '-')}_${fromDate}_${toDate}.csv`}
                    disabled={rows.length === 0}
                    getHeadersAndRows={() => ({
                        headers: [
                            centreTerm,
                            t('columns.source'),
                            t('columns.leads'),
                            t('centres.enrolments'),
                            t('columns.convRate'),
                        ],
                        rows: [
                            ...rows.flatMap((r) => [
                                [
                                    nameOf(r),
                                    t('csvTotalRow'),
                                    r.leads,
                                    r.enrolments,
                                    r.conversion_rate,
                                ],
                                ...(r.sources ?? []).map((s) => [
                                    nameOf(r),
                                    sourceName(s),
                                    s.leads,
                                    s.enrolments,
                                    s.conversion_rate,
                                ]),
                            ]),
                            ...(totals
                                ? [
                                      [
                                          t('csvTotalRow'),
                                          '',
                                          totals.leads,
                                          totals.enrolments,
                                          totals.conversion_rate,
                                      ],
                                  ]
                                : []),
                        ],
                    })}
                />
            }
        >
            {rows.length === 0 ? (
                <EmptyHint message={t('emptyMessage')} />
            ) : (
                <Table flush>
                    <TableHeader>
                        <TableRow className="whitespace-nowrap">
                            <TableHead>{centreTerm}</TableHead>
                            <TableHead className="text-end">{t('columns.leads')}</TableHead>
                            <TableHead className="text-end">{t('centres.enrolments')}</TableHead>
                            <TableHead className="text-end">{t('columns.convRate')}</TableHead>
                        </TableRow>
                    </TableHeader>
                    <TableBody>
                        {rows.map((r) => {
                            const key = r.centre_id ?? 'NONE';
                            const open = isOpen(key);
                            const sources = r.sources ?? [];
                            return (
                                <Fragment key={key}>
                                    <TableRow
                                        className="cursor-pointer"
                                        onClick={() => toggle(key)}
                                    >
                                        <TableCell>
                                            <button
                                                type="button"
                                                aria-expanded={open}
                                                aria-label={t('centres.showSources', {
                                                    name: nameOf(r),
                                                })}
                                                className="flex items-center gap-2 text-start font-medium text-neutral-900"
                                            >
                                                {open ? (
                                                    <CaretDown size={14} />
                                                ) : (
                                                    <CaretRight size={14} />
                                                )}
                                                {nameOf(r)}
                                            </button>
                                        </TableCell>
                                        <Figures row={r} />
                                    </TableRow>
                                    {open && sources.length === 0 && (
                                        <TableRow className="bg-neutral-50">
                                            <TableCell
                                                colSpan={4}
                                                className="ps-8 text-neutral-600"
                                            >
                                                {t('centres.noActivity')}
                                            </TableCell>
                                        </TableRow>
                                    )}
                                    {open &&
                                        sources.map((s) => (
                                            <TableRow key={s.source_type} className="bg-neutral-50">
                                                <TableCell className="ps-8">
                                                    {sourceName(s)}
                                                </TableCell>
                                                <Figures row={s} />
                                            </TableRow>
                                        ))}
                                </Fragment>
                            );
                        })}
                    </TableBody>
                    {totals && rows.length > 1 && (
                        <TableFooter>
                            <TableRow className="font-semibold">
                                <TableCell>{t('footerTotal')}</TableCell>
                                <Figures row={totals} />
                            </TableRow>
                        </TableFooter>
                    )}
                </Table>
            )}
            <p className="text-caption text-neutral-500">{t('centres.footnote', { centre })}</p>
        </ReportSection>
    );
}

function Figures({
    row,
}: {
    row: Pick<CentreSourceRow, 'leads' | 'enrolments' | 'conversion_rate'>;
}) {
    return (
        <>
            <TableCell className="text-end">{fmtNumber(row.leads)}</TableCell>
            <TableCell className="text-end">{fmtNumber(row.enrolments)}</TableCell>
            <TableCell className={cn('text-end', convRateClass(row.conversion_rate))}>
                {fmtPct(row.conversion_rate)}
            </TableCell>
        </>
    );
}
