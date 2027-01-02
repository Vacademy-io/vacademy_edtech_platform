import { Skeleton } from '@/components/ui/skeleton';
import { getUserId } from '@/utils/userDetails';
import { stripHtml, formatAlertTimestamp } from '@/services/notifications/system-alerts';
import { useSystemAlertsPreview } from '../-hooks/useDashboardSources';
import SourceErrorNotice from './SourceErrorNotice';
import { useTranslation } from 'react-i18next';
import { CardLink } from '@/components/design-system/card-link';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';

export default function RecentNotificationsWidget({ onSeeAll }: { onSeeAll?: () => void }) {
    const { t } = useTranslation('dashboardRecentNotificationsWidget');
    const userId = getUserId();
    // useQuery, not useSuspenseQuery: no local Suspense boundary, so suspending blocked the
    // dashboard. Same key as the navbar bell, so this is served from its request.
    const { data, isLoading, refetch } = useSystemAlertsPreview(userId);
    const items = data?.content || [];
    // fetchSystemAlerts resolves to an empty page on failure; don't show that as "none".
    const failed = data?.fetchFailed === true;

    return (
        <SectionCard
            title={t('heading.title')}
            description={t('heading.description')}
            actions={onSeeAll && <CardLink onClick={onSeeAll}>{t('seeAll')}</CardLink>}
            className="h-full"
        >
            {isLoading ? (
                <ul className="flex flex-col gap-4">
                    {[0, 1, 2].map((i) => (
                        <li key={i} className="flex flex-col gap-1.5">
                            <Skeleton className="h-3.5 w-2/3" />
                            <Skeleton className="h-3 w-1/2" />
                        </li>
                    ))}
                </ul>
            ) : failed ? (
                <SourceErrorNotice onRetry={() => void refetch()} />
            ) : items.length === 0 ? (
                <EmptyState compact title={t('empty.title')} />
            ) : (
                <ul className="-my-3 flex flex-col divide-y divide-neutral-100">
                    {items.map((item) => (
                        <li key={item.messageId} className="flex flex-col gap-0.5 py-3">
                            <span className="line-clamp-1 text-body font-medium text-neutral-900">
                                {item.title}
                            </span>
                            <span className="line-clamp-2 text-caption text-neutral-600">
                                {item.content?.type === 'html'
                                    ? stripHtml(item.content?.content)
                                    : item.content?.content}
                            </span>
                            <span className="text-caption text-neutral-500">
                                {formatAlertTimestamp(item.createdAt)}
                            </span>
                        </li>
                    ))}
                </ul>
            )}
        </SectionCard>
    );
}
