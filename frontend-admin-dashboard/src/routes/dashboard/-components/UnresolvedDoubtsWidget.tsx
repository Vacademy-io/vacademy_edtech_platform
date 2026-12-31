import { useQuery } from '@tanstack/react-query';
import { Skeleton } from '@/components/ui/skeleton';
import { useRouter } from '@tanstack/react-router';
import { Trans, useTranslation } from 'react-i18next';
import { getUnresolvedDoubtsCount } from '../-services/dashboard-services';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import SourceErrorNotice from './SourceErrorNotice';
import { Highlights } from '@/components/design-system/highlights';

interface UnresolvedDoubtsWidgetProps {
    instituteId: string;
}

export const UnresolvedDoubtsWidget = ({ instituteId }: UnresolvedDoubtsWidgetProps) => {
    const { t } = useTranslation('dashboardUnresolvedDoubtsWidget');
    const router = useRouter();
    const { instituteDetails } = useInstituteDetailsStore();

    // Get all batch IDs from institute details
    const batchIds = instituteDetails?.batches_for_sessions.map((batch) => batch.id) || [];

    // useQuery, not useSuspenseQuery: this widget has no Suspense boundary of its own, so
    // suspending held up the whole dashboard on one count. It also honours `enabled` (no
    // batches → nothing to count), which useSuspenseQuery ignores.
    const {
        data: doubtsData,
        isPending,
        isError,
        fetchStatus,
        refetch,
    } = useQuery(getUnresolvedDoubtsCount(instituteId, batchIds));
    const isLoading = isPending && fetchStatus !== 'idle';

    const handleNavigateToDoubts = () => {
        router.navigate({
            to: '/study-library/doubt-management',
        });
    };

    // Always render the widget, but with different content based on doubt status
    const hasDoubts = !isError && !!doubtsData?.hasUnresolvedDoubts;

    return (
        <Highlights
            items={[
                {
                    key: 'doubts',
                    tone: hasDoubts ? 'warning' : 'neutral',
                    title: t('card.heading'),
                    text: isLoading ? (
                        <Skeleton className="mt-1 h-3.5 w-64" />
                    ) : isError ? (
                        <SourceErrorNotice onRetry={() => void refetch()} />
                    ) : hasDoubts ? (
                        <Trans
                            i18nKey="dashboardUnresolvedDoubtsWidget:message.unresolved"
                            count={doubtsData?.count}
                        >
                            You have{' '}
                            <span className="font-semibold text-neutral-900">
                                {doubtsData?.count}
                            </span>{' '}
                            unresolved doubts from the last 7 days that need attention.
                        </Trans>
                    ) : (
                        t('message.allResolved')
                    ),
                    onSelect: hasDoubts ? handleNavigateToDoubts : undefined,
                },
            ]}
        />
    );
};
