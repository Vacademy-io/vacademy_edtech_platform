import { useTranslation } from 'react-i18next';
import { BarRow } from '@/components/design-system/bar-row';
import { SectionCard } from '@/components/design-system/section-card';
import { formatNumber } from '@/lib/formatters';

export interface CenterDistributionDatum {
    name: string;
    users: number;
    interactions: number;
    optedOut: number;
}

interface CenterDistributionChartsProps {
    data: CenterDistributionDatum[];
    /** The name of the primary count (e.g. "Enrolled" or "Leads"). */
    usersLabel?: string;
    /** The name of the interactions count (e.g. "Interactions" or "Messaged"). */
    interactionsLabel?: string;
}

/**
 * How the people are spread over the centres: a bar, the count and the share for each.
 * Shared by the Zoho and the Facebook view, so both look the same.
 */
export function CenterDistributionCharts({
    data,
    usersLabel,
    interactionsLabel,
}: CenterDistributionChartsProps) {
    const { t } = useTranslation('challengeAnalyticsCenterDistributionCharts');

    if (!data || data.length === 0) {
        return null;
    }

    const centers = [...data].sort((a, b) => b.users - a.users);
    const total = centers.reduce((sum, center) => sum + center.users, 0);
    const most = centers[0]?.users || 1;
    const users = usersLabel ?? t('usersLabelDefault');
    const interactions = interactionsLabel ?? t('interactionsLabelDefault');

    return (
        <SectionCard title={t('title')} description={t('subtitle')}>
            {/* Two columns on a wide screen: many schools have a dozen centres. */}
            <div className="grid gap-x-10 lg:grid-cols-2">
                {centers.map((center) => (
                    <div
                        key={center.name}
                        title={[
                            `${users}: ${formatNumber(center.users)}`,
                            `${interactions}: ${formatNumber(center.interactions)}`,
                            `${t('optOuts')}: ${formatNumber(center.optedOut)}`,
                        ].join('\n')}
                    >
                        <BarRow
                            label={center.name}
                            value={center.users}
                            max={most}
                            hint={total > 0 ? `${Math.round((center.users / total) * 100)}%` : null}
                        />
                    </div>
                ))}
            </div>
        </SectionCard>
    );
}
