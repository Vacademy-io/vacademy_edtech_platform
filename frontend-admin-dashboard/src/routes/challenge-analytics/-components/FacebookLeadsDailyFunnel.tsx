import { useMemo } from 'react';
import { useTranslation } from 'react-i18next';
import { LeadJourneyFunnelResponse } from '@/types/challenge-analytics';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { ChartHeading, DayBars, RateTrend } from './day-charts';

/**
 * Daily message funnel for Facebook leads — the same "Daily Participation"
 * view as the Overview tab, but driven by the lead-journey funnel (per-day
 * sends/replies for the FB-lead drip).
 */

export function FacebookLeadsDailyFunnel({
    funnel,
    loading,
}: {
    funnel?: LeadJourneyFunnelResponse;
    loading?: boolean;
}) {
    const { t } = useTranslation('challengeAnalyticsFacebookLeadsDailyFunnel');
    const chartData = useMemo(
        () =>
            (funnel?.days ?? []).map((d) => ({
                name: `Day ${d.day_number}`,
                sent: d.total_sends,
                received: d.replied,
                rate: d.reply_rate,
            })),
        [funnel]
    );

    const summary = funnel?.summary;
    const hasData = chartData.length > 0 && (summary?.total_sends ?? 0) > 0;

    return (
        <SectionCard title={t('title')} description={t('subtitle')} flush>
            <StatStrip columns={4} compact className="border-y border-neutral-200">
                <Stat label={t('kpis.days')} value={funnel?.days?.length ?? 0} />
                <Stat label={t('kpis.sent')} value={summary?.total_sends ?? 0} />
                <Stat label={t('kpis.replied')} value={summary?.replied_recipients ?? 0} />
                <Stat label={t('kpis.response')} value={`${summary?.reply_rate ?? 0}%`} />
            </StatStrip>
            {loading ? (
                <div className="flex h-72 items-center justify-center text-body text-neutral-600">
                    {t('loading')}
                </div>
            ) : !hasData ? (
                <EmptyState
                    title={t('emptyTitle')}
                    description={t('emptyDescription')}
                    className="py-12"
                />
            ) : (
                <div className="grid grid-cols-1 gap-8 p-5 lg:grid-cols-2">
                    <div className="min-w-0">
                        <ChartHeading>{t('messagesByDayHeading')}</ChartHeading>
                        <DayBars
                            data={chartData}
                            sent={t('kpis.sent')}
                            received={t('kpis.replied')}
                            label={t('messagesByDayHeading')}
                        />
                    </div>
                    <div className="min-w-0">
                        <ChartHeading>{t('responseRateTrendHeading')}</ChartHeading>
                        <RateTrend data={chartData} label={t('responseRateTrendHeading')} />
                    </div>
                </div>
            )}
        </SectionCard>
    );
}
