import { useNavigate } from '@tanstack/react-router';
import { Skeleton } from '@/components/ui/skeleton';
import { Bell, CaretRight, Stamp, Wallet, type Icon } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import {
    buildPendingActions,
    type PendingAction,
    type PendingActionType,
} from '../-services/pending-actions-service';
import { toSourceState } from '../-services/dashboard-sources';
import {
    useInstituteFeeCollection,
    usePendingAdjustments,
    useSystemAlertsPreview,
} from '../-hooks/useDashboardSources';
import SourceErrorNotice from './SourceErrorNotice';
import { EmptyState } from '@/components/design-system/empty-state';
import { SectionCard } from '@/components/design-system/section-card';

interface MyPendingActionsWidgetProps {
    instituteId: string;
    userId: string;
    /** Admin of the CURRENT institute — only admins get the institute-wide overdue-fees row. */
    isAdmin: boolean;
    onOpenAllAlerts?: () => void;
}

// Translated factory (instead of a static module-level constant) so icon labels update with
// the active locale. Not exported — nothing outside this file references the metadata.
const buildTypeMeta = (
    t: TFunction
): Record<PendingActionType, { Icon: Icon; label: string }> => ({
    OVERDUE_PAYMENT: { Icon: Wallet, label: t('actionType.overduePayment') },
    PENDING_APPROVAL: { Icon: Stamp, label: t('actionType.pendingApproval') },
    UNREAD_ALERT: { Icon: Bell, label: t('actionType.unreadAlert') },
});

const buildFormatAge =
    (t: TFunction) =>
    (hours: number): string => {
        if (hours <= 0) return t('age.now');
        if (hours < 1) return t('age.lessThanHour');
        if (hours < 24) return t('age.hoursFormat', { hours });
        const days = Math.round(hours / 24);
        return t('age.daysFormat', { days });
    };

export default function MyPendingActionsWidget({
    instituteId,
    userId,
    isAdmin,
    onOpenAllAlerts,
}: MyPendingActionsWidgetProps) {
    const { t } = useTranslation([
        'dashboardMyPendingActionsWidget',
        'dashboardPendingActionsService',
    ]);
    const navigate = useNavigate();
    // Shared hooks — the KPI band, Finance snapshot and navbar bell read the same queries.
    const adjustmentsQuery = usePendingAdjustments(instituteId);
    const alertsQuery = useSystemAlertsPreview(userId);
    const feeQuery = useInstituteFeeCollection(instituteId, isAdmin);
    const {
        actions: data,
        isLoading,
        hasFailedSource,
    } = buildPendingActions(
        {
            adjustments: toSourceState(adjustmentsQuery),
            alerts: toSourceState(alertsQuery),
            feeCollection: isAdmin ? toSourceState(feeQuery) : undefined,
        },
        t
    );
    const retryFailed = () => {
        if (adjustmentsQuery.isError) void adjustmentsQuery.refetch();
        if (alertsQuery.isError || alertsQuery.data?.fetchFailed) void alertsQuery.refetch();
        if (isAdmin && feeQuery.isError) void feeQuery.refetch();
    };
    const typeMeta = buildTypeMeta(t);
    const formatAge = buildFormatAge(t);

    const handleClick = (action: PendingAction) => {
        if (action.type === 'UNREAD_ALERT' && onOpenAllAlerts) {
            onOpenAllAlerts();
            return;
        }
        navigate({ to: action.deepLink });
    };

    return (
        <SectionCard
            title={
                <>
                    {t('heading.title')}
                    {!isLoading && data.length > 0 && (
                        <span className="ms-2 font-normal text-neutral-500">{data.length}</span>
                    )}
                </>
            }
            description={t('heading.description')}
            className="grow"
        >
                {isLoading && data.length === 0 ? (
                    <ul className="space-y-1">
                        {[0, 1, 2].map((i) => (
                            <li key={i} className="flex items-center gap-2 rounded p-2">
                                <Skeleton className="size-7 rounded-full" />
                                <div className="flex-1 space-y-1">
                                    <Skeleton className="h-3 w-3/4" />
                                    <Skeleton className="h-2.5 w-1/2" />
                                </div>
                            </li>
                        ))}
                    </ul>
                ) : data.length === 0 && hasFailedSource ? (
                    // Never "All clear" when a source failed: an empty list proves nothing.
                    <SourceErrorNotice
                        className="py-3"
                        message={t('error')}
                        onRetry={retryFailed}
                    />
                ) : data.length === 0 ? (
                    <EmptyState
                        compact
                        title={t('empty.title')}
                        description={t('empty.description')}
                    />
                ) : (
                    <ul className="-mx-2">
                        {data.map((action) => {
                            const { Icon, label } = typeMeta[action.type];
                            return (
                                <li key={action.id}>
                                    <button
                                        type="button"
                                        onClick={() => handleClick(action)}
                                        className="flex w-full items-center gap-3 rounded-md p-2 text-start transition-colors hover:bg-neutral-50 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                                    >
                                        <Icon
                                            size={18}
                                            aria-label={label}
                                            className="shrink-0 text-neutral-500"
                                        />
                                        <span className="min-w-0 flex-1">
                                            <span className="line-clamp-1 text-body font-medium text-neutral-900">
                                                {action.title}
                                            </span>
                                            {action.subtitle && (
                                                <span className="line-clamp-1 text-caption text-neutral-600">
                                                    {action.subtitle}
                                                </span>
                                            )}
                                        </span>
                                        <span className="shrink-0 text-caption tabular-nums text-neutral-500">
                                            {formatAge(action.ageHours)}
                                        </span>
                                        <CaretRight
                                            size={14}
                                            className="shrink-0 text-neutral-400 rtl:-scale-x-100"
                                        />
                                    </button>
                                </li>
                            );
                        })}
                    </ul>
                )}
                {data.length > 0 && hasFailedSource && (
                    <SourceErrorNotice
                        className="pt-2"
                        message={t('partialError')}
                        onRetry={retryFailed}
                    />
                )}
            </SectionCard>
    );
}
