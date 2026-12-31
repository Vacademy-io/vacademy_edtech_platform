/**
 * Reports Center — Cohort Analysis tab.
 *
 * Leads grouped by ACQUISITION MONTH (GET /v1/reports/cohort-analysis), showing how each cohort
 * matured: how many converted, the revenue they produced, revenue per acquired lead, and how long
 * conversion took. Pick a wider date range (90d / custom) to see more cohorts.
 */
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { fetchCohortAnalysis, cohortQueryKey } from '../-services/get-revenue-reports';
import {
    EmptyHint,
    ExportWithColumnPickerButton,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    convRateClass,
    fmtCurrency,
    fmtDays,
    fmtNumber,
    fmtPct,
    type ReportTabProps,
} from './report-shared';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table';
import { Meter } from '@/components/design-system/meter';

/** "2026-06" → "Jun 2026" (locale-aware month/year formatting). */
function fmtCohortLabel(cohort: string): string {
    const [y, m] = cohort.split('-').map(Number);
    if (!y || !m) return cohort;
    const d = new Date(Date.UTC(y, m - 1, 1));
    return d.toLocaleDateString(undefined, { month: 'short', year: 'numeric', timeZone: 'UTC' });
}

export function CohortTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerCohortTab');
    const params = { instituteId, fromDate, toDate, teamId, counsellorUserId };
    const query = useQuery({
        queryKey: cohortQueryKey(params),
        queryFn: () => fetchCohortAnalysis(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError)
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;

    const currency = query.data?.currency ?? 'INR';
    const cohorts = query.data?.cohorts ?? [];
    const peakRevenue = Math.max(1, ...cohorts.map((c) => c.revenue));

    return (
        <ReportSection
            title={t('section.title')}
            actions={
                <ExportWithColumnPickerButton
                    filename={`cohort-analysis_${fromDate}_${toDate}.csv`}
                    disabled={cohorts.length === 0}
                    getHeadersAndRows={() => ({
                        headers: [
                            t('csv.headers.cohort'),
                            t('csv.headers.leads'),
                            t('csv.headers.converted'),
                            t('csv.headers.convPct'),
                            t('csv.headers.revenue'),
                            t('csv.headers.avgDealValue'),
                            t('csv.headers.revenuePerLead'),
                            t('csv.headers.medianDaysToConvert'),
                        ],
                        rows: cohorts.map((c) => [
                            c.cohort,
                            c.leads,
                            c.converted,
                            c.conversion_rate,
                            c.revenue,
                            c.avg_deal_value,
                            c.revenue_per_lead,
                            c.median_days_to_convert,
                        ]),
                    })}
                />
            }
        >
            {cohorts.length === 0 ? (
                <EmptyHint message={t('emptyHint')} />
            ) : (
                <Table flush>
                        <TableHeader>
                            <TableRow className="whitespace-nowrap">
                                <TableHead>{t('table.headers.cohort')}</TableHead>
                                <TableHead className="text-end">{t('table.headers.leads')}</TableHead>
                                <TableHead className="text-end">
                                    {t('table.headers.converted')}
                                </TableHead>
                                <TableHead className="text-end">
                                    {t('table.headers.convPct')}
                                </TableHead>
                                <TableHead className="text-end">
                                    {t('table.headers.revenue')}
                                </TableHead>
                                <TableHead className="text-end">
                                    {t('table.headers.avgDeal')}
                                </TableHead>
                                <TableHead className="text-end">
                                    {t('table.headers.revPerLead')}
                                </TableHead>
                                <TableHead className="text-end">
                                    {t('table.headers.medianDays')}
                                </TableHead>
                            </TableRow>
                        </TableHeader>
                        <TableBody>
                            {cohorts.map((c) => (
                                <TableRow
                                    key={c.cohort}
                                >
                                    <TableCell className="font-medium text-neutral-900">
                                        {fmtCohortLabel(c.cohort)}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {fmtNumber(c.leads)}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {fmtNumber(c.converted)}
                                    </TableCell>
                                    <TableCell
                                        className={cn(
                                            'text-end',
                                            convRateClass(c.conversion_rate)
                                        )}
                                    >
                                        {fmtPct(c.conversion_rate)}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        <div className="flex items-center justify-end gap-2">
                                            <Meter
                                                value={c.revenue}
                                                max={peakRevenue}
                                                className="hidden w-16 sm:block"
                                            />
                                            <span className="font-semibold text-neutral-900">
                                                {fmtCurrency(c.revenue, currency)}
                                            </span>
                                        </div>
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {fmtCurrency(c.avg_deal_value, currency)}
                                    </TableCell>
                                    <TableCell className="text-end">
                                        {fmtCurrency(c.revenue_per_lead, currency)}
                                    </TableCell>
                                    <TableCell className="text-end text-neutral-600">
                                        {fmtDays(c.median_days_to_convert)}
                                    </TableCell>
                                </TableRow>
                            ))}
                        </TableBody>
                    </Table>
            )}
            <p className="text-caption text-neutral-500">{t('footnote')}</p>
        </ReportSection>
    );
}
