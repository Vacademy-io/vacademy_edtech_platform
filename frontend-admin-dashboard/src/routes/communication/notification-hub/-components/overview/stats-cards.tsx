import { useTranslation } from 'react-i18next';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, statColumns, StatStrip, type StatTone } from '@/components/design-system/stat-strip';
import { Skeleton } from '@/components/ui/skeleton';
import { cn } from '@/lib/utils';
import { formatPercent } from '@/routes/dashboard/-utils/crm-dashboard';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import type { HubOverview, HubEmailEventType } from '../../-services/hub-api';

interface Props {
    overview: HubOverview | null;
    loading: boolean;
    /** Opens the drill-down list for an email stat (delivered/opened/clicked/bounced/complaints). */
    onEmailStatClick?: (eventType: HubEmailEventType) => void;
}

interface HubStat {
    label: string;
    value: number;
    /** Small line under the number (a rate or the time window). */
    detail?: string;
    tone?: StatTone;
    onClick?: () => void;
}

export function StatsCards({ overview, loading, onEmailStatClick }: Props) {
    const { t } = useTranslation('communicationStatsCards');

    if (loading && !overview) {
        return (
            <div className="space-y-4">
                <Skeleton className="h-60 rounded-xl" />
                <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                    <Skeleton className="h-36 rounded-xl" />
                    <Skeleton className="h-36 rounded-xl" />
                </div>
            </div>
        );
    }

    if (!overview) {
        return <EmptyState compact tone="danger" title={t('couldNotLoad')} />;
    }

    const email = overview.email;
    const wa = overview.whatsapp;
    const batches = overview.batches;
    const windowLabel = t('windowLabel', { count: overview.windowDays });

    const drill = (eventType: HubEmailEventType) =>
        onEmailStatClick ? () => onEmailStatClick(eventType) : undefined;

    const emailStats: HubStat[] = [
        {
            label: t('emailStats.sent'),
            value: email.sent,
            detail: windowLabel,
        },
        {
            label: t('emailStats.delivered'),
            value: email.delivered,
            detail: t('rates.ofSent', { rate: formatPercent(email.delivered, email.sent) }),
            onClick: drill('DELIVERY'),
        },
        {
            label: t('emailStats.opened'),
            value: email.opened,
            detail: t('rates.open', { rate: formatPercent(email.opened, email.delivered) }),
            onClick: drill('OPEN'),
        },
        {
            label: t('emailStats.clicked'),
            value: email.clicked,
            detail: t('rates.click', { rate: formatPercent(email.clicked, email.delivered) }),
            onClick: drill('CLICK'),
        },
        {
            label: t('emailStats.bounced'),
            value: email.bounced,
            tone: 'danger',
            detail: t('rates.bounce', { rate: formatPercent(email.bounced, email.sent) }),
            onClick: drill('BOUNCE'),
        },
        {
            label: t('emailStats.complaints'),
            value: email.complained ?? 0,
            detail: t('rates.complaints'),
            onClick: drill('COMPLAINT'),
        },
        {
            label: t('emailStats.inbound'),
            value: email.inbound,
            detail: windowLabel,
        },
    ];

    const waStats: HubStat[] = [
        { label: t('waStats.out'), value: wa.outgoing, detail: windowLabel },
        { label: t('waStats.in'), value: wa.incoming, detail: windowLabel },
    ];

    const batchStats: HubStat[] = [
        {
            label: t('activeBatches'),
            value: batches.active,
        },
        {
            label: t('batchesCompleted', { count: overview.windowDays }),
            value: batches.completedInWindow,
        },
    ];

    return (
        <div className="space-y-4">
            <SectionCard
                flush
                title={t('sections.email')}
                description={
                    !email.configured
                        ? t('emailSubtitle.notConfigured')
                        : email.inboundConfigured
                          ? t('emailSubtitle.fullyConfigured')
                          : t('emailSubtitle.senderOnly')
                }
                className={cn(!email.configured && 'opacity-70')}
            >
                <StatRow stats={emailStats} />
            </SectionCard>

            <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                <SectionCard
                    flush
                    title={t('sections.whatsapp')}
                    description={
                        wa.configured ? t('waSubtitle.connected') : t('waSubtitle.notConfigured')
                    }
                    className={cn(!wa.configured && 'opacity-70')}
                >
                    <StatRow stats={waStats} />
                </SectionCard>
                <SectionCard
                    flush
                    title={getTerminologyPlural(ContentTerms.Batch, SystemTerms.Batch)}
                >
                    <StatRow stats={batchStats} />
                </SectionCard>
            </div>
        </div>
    );
}

const StatRow = ({ stats }: { stats: HubStat[] }) => (
    <StatStrip columns={statColumns(stats.length)}>
        {stats.map((s) => (
            <Stat
                key={s.label}
                label={s.label}
                value={s.value}
                hint={s.detail}
                tone={s.tone}
                onClick={s.onClick}
            />
        ))}
    </StatStrip>
);
