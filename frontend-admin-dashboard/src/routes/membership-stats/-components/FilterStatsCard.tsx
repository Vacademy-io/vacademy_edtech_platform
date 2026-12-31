import { useTranslation } from 'react-i18next';
import { useQueries } from '@tanstack/react-query';
import { fetchMembershipStats, getMembershipStatsQueryKey } from '@/services/membership-stats';
import type { StudentStatsFilter } from '@/types/membership-stats';
import { SectionCard } from '@/components/design-system/section-card';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';

interface FilterStatsCardProps {
    requestFilters: Omit<StudentStatsFilter, 'institute_id'>;
    onViewMembers: () => void;
}

export function FilterStatsCard({ requestFilters, onViewMembers }: FilterStatsCardProps) {
    const { t, i18n } = useTranslation('membershipStatsFilterStatsCard');
    // Fetch total, NEW_USER, and RETAINER counts in parallel
    const results = useQueries({
        queries: [
            {
                queryKey: getMembershipStatsQueryKey(0, 1, requestFilters),
                queryFn: () => fetchMembershipStats(0, 1, requestFilters),
                staleTime: 30000,
            },
            {
                queryKey: getMembershipStatsQueryKey(0, 1, { ...requestFilters, user_types: ['NEW_USER' as const] }),
                queryFn: () => fetchMembershipStats(0, 1, { ...requestFilters, user_types: ['NEW_USER'] }),
                staleTime: 30000,
            },
            {
                queryKey: getMembershipStatsQueryKey(0, 1, { ...requestFilters, user_types: ['RETAINER' as const] }),
                queryFn: () => fetchMembershipStats(0, 1, { ...requestFilters, user_types: ['RETAINER'] }),
                staleTime: 30000,
            },
        ],
    });

    const isLoading = results.some((r) => r.isLoading);
    const total = results[0]?.data?.total_elements || 0;
    const newUsers = results[1]?.data?.total_elements || 0;
    const retainers = results[2]?.data?.total_elements || 0;

    const number = (value: number) => value.toLocaleString(i18n.language);

    return (
        <SectionCard
            title={t('usersFound', { count: total })}
            description={`${number(newUsers)} ${t('new')} · ${number(retainers)} ${t('retainer')}`}
            actions={
                <MyButton buttonType="secondary" onClick={onViewMembers} disable={isLoading}>
                    {t('viewMembers')}
                </MyButton>
            }
            className={cn('pb-4', isLoading && 'animate-pulse')}
            bodyClassName="hidden"
        />
    );
}
