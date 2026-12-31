/**
 * Reports Center — Revenue Forecast tab.
 *
 * Projected revenue for the next 30 / 60 / 90 days (GET /v1/reports/revenue-forecast). Leads carry
 * no stored deal value, so each horizon blends two transparent signals — a trailing run-rate and a
 * pipeline-weighted estimate (open leads × historical conversion rate × avg deal value). The
 * assumptions panel shows every input. This tab ignores the page date filter: it always uses a
 * fixed trailing-history window.
 */
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { fetchRevenueForecast, forecastQueryKey } from '../-services/get-revenue-reports';
import {
    EmptyHint,
    ReportErrorState,
    ReportSection,
    ReportTabSkeleton,
    fmtCurrency,
    fmtNumber,
    fmtPct,
    type ReportTabProps,
} from './report-shared';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

export function ForecastTab({
    instituteId,
    fromDate,
    toDate,
    teamId,
    counsellorUserId,
}: ReportTabProps) {
    const { t } = useTranslation('audienceManagerForecastTab');
    // fromDate/toDate are part of the shared key but the forecast endpoint ignores them.
    const params = { instituteId, fromDate, toDate, teamId, counsellorUserId };
    const query = useQuery({
        queryKey: forecastQueryKey(params),
        queryFn: () => fetchRevenueForecast(params),
        enabled: !!instituteId,
        staleTime: 60_000,
        retry: false,
    });

    if (query.isLoading) return <ReportTabSkeleton />;
    if (query.isError)
        return <ReportErrorState error={query.error} onRetry={() => query.refetch()} />;

    const currency = query.data?.currency ?? 'INR';
    const horizons = query.data?.horizons ?? [];
    const a = query.data?.assumptions ?? null;

    return (
        <div className="flex flex-col gap-6">
            {horizons.length === 0 ? (
                <ReportSection title={t('title')}>
                    <EmptyHint message={t('empty.noHistory')} />
                </ReportSection>
            ) : (
                <StatStrip columns={3}>
                    {horizons.map((h) => (
                        <Stat
                            key={h.days}
                            label={`${t('horizon.label', { count: h.days })} · ${t('horizon.blendedEstimate')}`}
                            value={fmtCurrency(h.blended_revenue, currency)}
                            hint={
                                <>
                                    {t('horizon.runRate')}{' '}
                                    {fmtCurrency(h.run_rate_revenue, currency)} ·{' '}
                                    {t('horizon.pipelineWeighted')}{' '}
                                    {fmtCurrency(h.pipeline_revenue, currency)}
                                </>
                            }
                        />
                    ))}
                </StatStrip>
            )}

            {a && (
                <ReportSection title={t('calculationTitle')}>
                    <dl className="grid gap-x-10 sm:grid-cols-2">
                        <Assumption
                            label={t('assumptions.revenueLastDays', { days: a.trailing_days })}
                            value={fmtCurrency(a.trailing_revenue, currency)}
                        />
                        <Assumption
                            label={t('assumptions.avgDailyRevenue')}
                            value={fmtCurrency(a.avg_daily_revenue, currency)}
                        />
                        <Assumption
                            label={t('assumptions.leadsLastDays', { days: a.trailing_days })}
                            value={fmtNumber(a.trailing_leads)}
                        />
                        <Assumption
                            label={t('assumptions.conversionsLastDays', {
                                days: a.trailing_days,
                            })}
                            value={fmtNumber(a.trailing_conversions)}
                        />
                        <Assumption
                            label={t('assumptions.historicalConvRate')}
                            value={fmtPct(a.historical_conversion_rate)}
                        />
                        <Assumption
                            label={t('assumptions.avgDealValue')}
                            value={fmtCurrency(a.avg_deal_value, currency)}
                        />
                        <Assumption
                            label={t('assumptions.openPipelineLeads')}
                            value={fmtNumber(a.open_pipeline_leads)}
                        />
                    </dl>
                    <p className="max-w-3xl text-caption text-neutral-500">
                        {t('assumptions.footnote')}
                    </p>
                </ReportSection>
            )}
        </div>
    );
}

function Assumption({ label, value }: { label: string; value: string }) {
    return (
        <div className="flex items-baseline justify-between gap-4 border-b border-neutral-100 py-2.5">
            <dt className="text-body text-neutral-600">{label}</dt>
            <dd className="text-body font-medium tabular-nums text-neutral-900">{value}</dd>
        </div>
    );
}
