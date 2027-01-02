import { useTranslation } from 'react-i18next';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';
import { useMembershipExpiryAnalytics } from '../-hooks/useMembershipExpiryAnalytics';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import type { MembershipStatus } from '@/types/membership-expiry';

interface Props {
    packageSessionIds: string[] | undefined;
    onCardClick?: (range: { start: Date; end: Date; status: MembershipStatus }) => void;
}

export function MembershipExpiryAnalytics({ packageSessionIds, onCardClick }: Props) {
    const { t } = useTranslation('membershipExpiryMembershipExpiryAnalytics');
    const { stats, dateRanges, isLoading } = useMembershipExpiryAnalytics(packageSessionIds);

    if (isLoading) {
        return <div className="flex h-32 items-center justify-center"><DashboardLoader /></div>;
    }

    return (
        <StatStrip columns={2}>
            <Stat
                label={t('recentlyExpired')}
                value={stats.recentlyExpired}
                hint={t('membershipsEnded')}
                tone={stats.recentlyExpired > 0 ? 'danger' : 'neutral'}
                onClick={onCardClick ? () => onCardClick(dateRanges.expired) : undefined}
            />
            <Stat
                label={t('expiringSoon')}
                value={stats.expiringSoon}
                hint={t('membershipsExpiring')}
                tone={stats.expiringSoon > 0 ? 'warning' : 'neutral'}
                onClick={onCardClick ? () => onCardClick(dateRanges.expiring) : undefined}
            />
        </StatStrip>
    );
}
