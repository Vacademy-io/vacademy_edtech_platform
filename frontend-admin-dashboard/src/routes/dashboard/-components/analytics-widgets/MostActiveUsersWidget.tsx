import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { EmptyState } from '@/components/design-system/empty-state';
import { Initials } from '@/components/design-system/initials';
import { SectionCard } from '@/components/design-system/section-card';
import { StatusPill, type StatusTone } from '@/components/design-system/status-chips';
import { formatDate } from '@/lib/formatters';
import { fetchAnalyticsMostActiveUsers } from '../../-services/dashboard-services';
import { DEVICE_LABEL, PeopleSkeleton, deviceOf, serviceLabel, spentTime } from './activity-parts';

interface MostActiveUsersWidgetProps {
    instituteId: string;
}

interface MostActiveUser {
    user_id: string;
    full_name: string;
    username: string;
    current_status?: string;
    preferred_device_type?: string;
    total_sessions: number;
    total_api_calls: number;
    total_activity_time_minutes: number;
    last_activity: string;
    frequent_services?: string[];
}

const STATUS: Record<string, { label: string; tone: StatusTone }> = {
    ONLINE: { label: 'status.online', tone: 'success' },
    RECENTLY_ACTIVE: { label: 'status.recent', tone: 'warning' },
    OFFLINE: { label: 'status.offline', tone: 'neutral' },
};
const UNKNOWN_STATUS = { label: 'status.unknown', tone: 'neutral' as StatusTone };

/** The ten people who used the platform most, longest time first. */
export default function MostActiveUsersWidget({ instituteId }: MostActiveUsersWidgetProps) {
    const { t } = useTranslation('dashboardMostActiveUsersWidget');
    const { data, isLoading, error } = useQuery({
        queryKey: ['analytics-most-active-users', instituteId],
        queryFn: () => fetchAnalyticsMostActiveUsers(instituteId, undefined, 10, 0),
        staleTime: 300000, // 5 minutes - data considered fresh
        gcTime: 600000, // 10 minutes - keep in cache after becoming unused
    });

    const people: MostActiveUser[] = data?.most_active_users || [];

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.subtitle')}
            className="h-full"
            flush
        >
            {isLoading ? (
                <PeopleSkeleton rows={5} />
            ) : error ? (
                <EmptyState compact tone="danger" title={t('error.message')} />
            ) : people.length === 0 ? (
                <EmptyState compact title={t('empty.message')} />
            ) : (
                <ol className="max-h-96 divide-y divide-neutral-100 overflow-y-auto">
                    {people.map((person, index) => {
                        const status =
                            STATUS[person.current_status?.toUpperCase() ?? ''] ?? UNKNOWN_STATUS;
                        const device = deviceOf(person.preferred_device_type);
                        const about = [
                            `@${person.username}`,
                            device ? t(DEVICE_LABEL[device]) : person.preferred_device_type,
                        ].filter(Boolean);
                        const used = [
                            t('stats.sessions', { count: person.total_sessions }),
                            t('stats.calls', { count: person.total_api_calls }),
                            ...(person.frequent_services ?? []).slice(0, 3).map(serviceLabel),
                        ];
                        return (
                            <li
                                key={person.user_id}
                                className="flex items-start gap-3 px-4 py-3 md:px-5"
                            >
                                <span className="w-5 shrink-0 pt-2 text-end text-caption tabular-nums text-neutral-500">
                                    {index + 1}
                                </span>
                                <Initials name={person.full_name} />
                                <div className="min-w-0 flex-1">
                                    <div className="flex items-center gap-2">
                                        <p className="truncate text-body font-medium text-neutral-900">
                                            {person.full_name}
                                        </p>
                                        <StatusPill tone={status.tone} className="shrink-0">
                                            {t(status.label)}
                                        </StatusPill>
                                    </div>
                                    <p className="truncate text-caption text-neutral-500">
                                        {about.join(' · ')}
                                    </p>
                                    <p className="text-pretty text-caption text-neutral-500">
                                        {used.join(' · ')}
                                    </p>
                                </div>
                                <div className="shrink-0 text-end">
                                    <p
                                        className="text-body font-semibold tabular-nums text-neutral-900"
                                        title={t('stats.totalTime')}
                                    >
                                        {spentTime(person.total_activity_time_minutes)}
                                    </p>
                                    <p className="text-caption text-neutral-500">
                                        {t('stats.last', {
                                            date: formatDate(person.last_activity),
                                        })}
                                    </p>
                                </div>
                            </li>
                        );
                    })}
                </ol>
            )}
        </SectionCard>
    );
}
