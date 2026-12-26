/**
 * Reports: one row per centre with its leads, enrolments and conversion rate, opening to the same
 * figures for each of its lead sources. From GET /v1/reports/centre-performance.
 */
import { Fragment, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { Buildings, CaretDown, CaretRight } from '@phosphor-icons/react';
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
            ? s.source_type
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
            icon={<Buildings size={18} />}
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
                <div className="overflow-x-auto">
                    <table className="w-full text-sm">
                        <thead>
                            <tr className="whitespace-nowrap border-b border-neutral-200 text-xs font-semibold uppercase tracking-wide text-neutral-600">
                                <th className="py-2 pe-3 text-start">{centreTerm}</th>
                                <th className="py-2 pe-3 text-end">{t('columns.leads')}</th>
                                <th className="py-2 pe-3 text-end">{t('centres.enrolments')}</th>
                                <th className="py-2 pe-3 text-end">{t('columns.convRate')}</th>
                            </tr>
                        </thead>
                        <tbody>
                            {rows.map((r) => {
                                const key = r.centre_id ?? 'NONE';
                                const open = isOpen(key);
                                const sources = r.sources ?? [];
                                return (
                                    <Fragment key={key}>
                                        <tr
                                            className="cursor-pointer border-b border-neutral-100 hover:bg-neutral-50"
                                            onClick={() => toggle(key)}
                                        >
                                            <td className="py-3 pe-3">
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
                                            </td>
                                            <Figures row={r} />
                                        </tr>
                                        {open && sources.length === 0 && (
                                            <tr className="border-b border-neutral-100 bg-neutral-50">
                                                <td
                                                    colSpan={4}
                                                    className="py-2 ps-8 text-neutral-500"
                                                >
                                                    {t('centres.noActivity')}
                                                </td>
                                            </tr>
                                        )}
                                        {open &&
                                            sources.map((s) => (
                                                <tr
                                                    key={s.source_type}
                                                    className="border-b border-neutral-100 bg-neutral-50"
                                                >
                                                    <td className="py-2 pe-3 ps-8 text-neutral-700">
                                                        {sourceName(s)}
                                                    </td>
                                                    <Figures row={s} />
                                                </tr>
                                            ))}
                                    </Fragment>
                                );
                            })}
                        </tbody>
                        {totals && rows.length > 1 && (
                            <tfoot>
                                <tr className="border-t border-neutral-200 font-semibold text-neutral-900">
                                    <td className="py-3 pe-3">{t('footerTotal')}</td>
                                    <Figures row={totals} />
                                </tr>
                            </tfoot>
                        )}
                    </table>
                </div>
            )}
            <p className="text-xs text-neutral-500">{t('centres.footnote', { centre })}</p>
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
            <td className="py-2 pe-3 text-end tabular-nums">{fmtNumber(row.leads)}</td>
            <td className="py-2 pe-3 text-end tabular-nums">{fmtNumber(row.enrolments)}</td>
            <td
                className={cn(
                    'py-2 pe-3 text-end tabular-nums',
                    convRateClass(row.conversion_rate)
                )}
            >
                {fmtPct(row.conversion_rate)}
            </td>
        </>
    );
}
