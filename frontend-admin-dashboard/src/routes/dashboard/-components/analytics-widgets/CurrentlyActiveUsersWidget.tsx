import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SectionCard } from '@/components/design-system/section-card';
import { formatNumber, formatTime } from '@/lib/formatters';
import { fetchAnalyticsCurrentlyActiveUsers } from '../../-services/dashboard-services';
import { DEVICE_LABEL, PeopleSkeleton, deviceOf, serviceLabel, spentTime } from './activity-parts';

interface CurrentlyActiveUsersWidgetProps {
    instituteId: string;
}

interface ActiveUser {
    user_id: string;
    full_name: string;
    username: string;
    device_type?: string;
    current_service?: string;
    session_duration_minutes: number;
    login_time: string;
}

/** Shown at once; the rest are counted in a last line. */
const SHOWN = 10;

/** Who is signed in now, on what, and since when. */
export default function CurrentlyActiveUsersWidget({
    instituteId,
}: CurrentlyActiveUsersWidgetProps) {
    const { t } = useTranslation('dashboardCurrentlyActiveUsersWidget');
    const { data, isLoading, error } = useQuery({
        queryKey: ['analytics-currently-active-users', instituteId],
        queryFn: () => fetchAnalyticsCurrentlyActiveUsers(instituteId),
        staleTime: 30000, // 30 seconds - data considered fresh
        gcTime: 60000, // 1 minute - keep in cache after becoming unused
        refetchInterval: 30000, // Refresh every 30 seconds
    });

    const people: ActiveUser[] =
        data?.activeUsersList || data?.active_users_list || data?.currently_active_users_list || [];
    const online: number = data?.total_active_users || people.length;

    const about = (person: ActiveUser) => {
        const device = deviceOf(person.device_type);
        return [
            `@${person.username}`,
            device ? t(DEVICE_LABEL[device]) : person.device_type,
            serviceLabel(person.current_service),
        ]
            .filter(Boolean)
            .join(' · ');
    };

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            actions={
                !isLoading &&
                !error && (
                    <span className="flex items-baseline gap-1.5 text-caption text-neutral-600">
                        <span className="text-title tabular-nums text-neutral-900">
                            {formatNumber(online)}
                        </span>
                        {t('stats.onlineNow')}
                    </span>
                )
            }
            className="h-full"
            flush
        >
            {isLoading ? (
                <PeopleSkeleton />
            ) : error ? (
                <EmptyState compact tone="danger" title={t('error.message')} />
            ) : people.length === 0 ? (
                <EmptyState compact title={t('empty.message')} />
            ) : (
                <ul className="max-h-96 divide-y divide-neutral-100 overflow-y-auto">
                    {people.slice(0, SHOWN).map((person) => (
                        <li
                            key={person.user_id}
                            className="flex items-center gap-3 px-4 py-2.5 md:px-5"
                        >
                            <Initials name={person.full_name} />
                            <div className="min-w-0 flex-1">
                                <p className="truncate text-body font-medium text-neutral-900">
                                    {person.full_name}
                                </p>
                                <p className="truncate text-caption text-neutral-500">
                                    {about(person)}
                                </p>
                            </div>
                            <div className="shrink-0 text-end">
                                <p className="text-body tabular-nums text-neutral-900">
                                    {spentTime(person.session_duration_minutes)}
                                </p>
                                <p className="text-caption tabular-nums text-neutral-500">
                                    {t('stats.since', { time: formatTime(person.login_time) })}
                                </p>
                            </div>
                        </li>
                    ))}
                    {people.length > SHOWN && (
                        <li className="px-4 py-2.5 text-caption text-neutral-500 md:px-5">
                            {t('stats.moreUsers', { count: people.length - SHOWN })}
                        </li>
                    )}
                </ul>
            )}
        </SectionCard>
    );
}
