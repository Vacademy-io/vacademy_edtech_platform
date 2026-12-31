import { useTranslation } from 'react-i18next';
import type { AdPerformanceTotals } from '../../-marketing/types';
import { formatCount, formatMoney } from './ad-performance-utils';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

export function KpiCards({
    totals,
    currency,
    accountCount,
}: {
    totals: AdPerformanceTotals;
    currency: string;
    accountCount: number;
}) {
    const { t } = useTranslation('marketingAds');
    return (
        <StatStrip>
            <Stat
                label={t('ads.kpi.spend')}
                value={formatMoney(totals.spend, currency)}
                hint={t('ads.kpi.spendCaption', { count: accountCount })}
            />
            <Stat
                label={t('ads.kpi.enquiries')}
                value={formatCount(totals.enquiries)}
                hint={t('ads.kpi.enquiriesCaption')}
            />
            <Stat
                label={t('ads.kpi.costPerEnquiry')}
                value={formatMoney(totals.cost_per_enquiry, currency)}
                hint={t('ads.kpi.costPerEnquiryCaption')}
            />
            <Stat
                label={t('ads.kpi.admissions')}
                value={formatCount(totals.admissions)}
                hint={
                    totals.cost_per_admission !== null
                        ? t('ads.kpi.admissionsCaption', {
                              amount: formatMoney(totals.cost_per_admission, currency),
                          })
                        : t('ads.kpi.admissionsCaptionEmpty')
                }
            />
        </StatStrip>
    );
}
