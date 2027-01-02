import { useTranslation } from 'react-i18next';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

interface KPICardsProps {
    activeUsers: number;
    totalUsersReached: number;
    totalMessages: number;
    completionRate: number;
    responseRate: number;
    totalDays: number;
    isLoading?: boolean;
}

export function KPICards({
    activeUsers,
    totalUsersReached,
    totalMessages,
    completionRate,
    responseRate,
    totalDays,
    isLoading,
}: KPICardsProps) {
    const { t, i18n } = useTranslation('challengeAnalyticsKPICards');
    const activePercentage =
        totalUsersReached > 0 ? ((activeUsers / totalUsersReached) * 100).toFixed(1) : '0';

    return (
        <StatStrip columns={6}>
            <Stat
                label={t('activeUsers')}
                value={activeUsers}
                hint={`${activePercentage}% ${t('reachedSuffix', {
                    total: totalUsersReached.toLocaleString(i18n.language),
                })}`}
                loading={isLoading}
            />
            <Stat
                label={t('usersReached')}
                value={totalUsersReached}
                hint={t('totalUniqueUsers')}
                loading={isLoading}
            />
            <Stat
                label={t('totalMessages')}
                value={totalMessages}
                hint={t('sentAndReceived')}
                loading={isLoading}
            />
            <Stat
                label={t('responseRate')}
                value={`${responseRate.toFixed(1)}%`}
                hint={t('overallEngagement')}
                loading={isLoading}
            />
            <Stat
                label={t('completionRate')}
                value={`${completionRate.toFixed(1)}%`}
                hint={t('challengeCompleted')}
                loading={isLoading}
            />
            <Stat
                label={t('totalDays')}
                value={totalDays}
                hint={t('challengeDuration')}
                loading={isLoading}
            />
        </StatStrip>
    );
}
