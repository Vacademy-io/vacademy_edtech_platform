import { Doubt as DoubtType } from '../../-types/get-doubts-type';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { Doubt } from './doubt';
import { useTranslation } from 'react-i18next';
import { EmptyState } from '@/components/design-system/empty-state';

export const DoubtList = ({
    allDoubts,
    isLoading,
    lastDoubtElementRef,
    refetch,
    isFetchingNextPage,
    status,
}: {
    allDoubts: DoubtType[];
    isLoading: boolean;
    lastDoubtElementRef: (node: HTMLDivElement) => void;
    refetch: () => void;
    isFetchingNextPage: boolean;
    status: string;
}) => {
    const { t } = useTranslation('studyLibraryDoubtList');
    const showInitialLoader = isLoading && allDoubts.length === 0;
    const showEmptyState = !isLoading && !isFetchingNextPage && allDoubts.length === 0;

    return (
        <div className="flex flex-col gap-4 py-1">
            {showInitialLoader && <DashboardLoader />}

            {!showInitialLoader && allDoubts.length > 0 && (
                <div className="flex flex-col gap-3">
                    {allDoubts.map((doubt, index) => (
                        <div
                            key={doubt.id || index}
                            ref={index === allDoubts.length - 1 ? lastDoubtElementRef : undefined}
                        >
                            <Doubt doubt={doubt} refetch={refetch} />
                        </div>
                    ))}
                </div>
            )}

            {showEmptyState && (
                <EmptyState
                    title={t('noDoubtsHere')}
                    description={
                        status === 'ALL'
                            ? t('emptyState.all')
                            : status === 'RESOLVED'
                              ? t('emptyState.resolved')
                              : t('emptyState.other')
                    }
                    className="min-h-[50vh]"
                />
            )}

            {isFetchingNextPage && (
                <div className="py-4">
                    <DashboardLoader />
                </div>
            )}
        </div>
    );
};
