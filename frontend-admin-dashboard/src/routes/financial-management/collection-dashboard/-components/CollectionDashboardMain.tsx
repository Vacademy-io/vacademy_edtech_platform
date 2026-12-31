import { useTranslation } from 'react-i18next';
import { Link } from '@tanstack/react-router';
import { MyButton } from '@/components/design-system/button';
import { ErrorState } from '@/components/design-system/empty-state';
import { PageHeader } from '@/components/design-system/page-header';
import { StatStripSkeleton } from '@/components/design-system/stat-strip';
import { Skeleton } from '@/components/ui/skeleton';
import { useCollectionDashboard } from '../-hooks/useCollectionDashboard';
import { ClassWiseCollectionTable } from './ClassWiseCollectionTable';
import { CollectionDashboardFilters } from './CollectionDashboardFilters';
import { CollectionEnhanced } from './CollectionEnhanced';
import { CollectionProgress } from './CollectionProgress';
import { PaymentModeInsights } from './PaymentModeInsights';
import { CollectionSummaryCards } from './SummaryCards';

/** Fees collected against fees expected, for the whole school and class by class. */
export default function CollectionDashboardMain() {
    const { t } = useTranslation('financialManagementCollectionDashboardMain');
    const { t: tFilters } = useTranslation('financialManagementCollectionDashboardFilters');
    const { t: tCentre } = useTranslation('centreCollections');
    const {
        sessionId,
        setSessionId,
        availableSessions,
        selectedFeeTypeIds,
        setSelectedFeeTypeIds,
        feeTypeOptions,
        isLoading,
        isFetching,
        isError,
        summaryCards,
        classRows,
        paymentModes,
        collectionRate,
        dashboardData,
        refetch,
    } = useCollectionDashboard();

    return (
        <div className="flex w-full flex-col gap-6">
            <PageHeader
                title={tFilters('heading')}
                actions={
                    <MyButton asChild buttonType="secondary">
                        <Link to="/financial-management/centre-collections">{tCentre('title')}</Link>
                    </MyButton>
                }
            />
            <CollectionDashboardFilters
                sessionId={sessionId}
                setSessionId={setSessionId}
                availableSessions={availableSessions}
                feeTypeOptions={feeTypeOptions}
                selectedFeeTypeIds={selectedFeeTypeIds}
                onFeeTypesChange={setSelectedFeeTypeIds}
            />

            {isError ? (
                <ErrorState
                    title={t('errorTitle')}
                    message={t('errorMessage')}
                    onRetry={() => void refetch()}
                    retrying={isFetching}
                />
            ) : isLoading || !dashboardData ? (
                <div className="flex flex-col gap-6" role="status" aria-label={t('analyzingData')}>
                    <StatStripSkeleton count={5} />
                    <Skeleton className="h-36 w-full rounded-xl" />
                    <Skeleton className="h-72 w-full rounded-xl" />
                </div>
            ) : (
                <>
                    <CollectionSummaryCards cards={summaryCards} />
                    <CollectionProgress data={dashboardData} collectionRate={collectionRate} />
                    <CollectionEnhanced data={dashboardData} />
                    <div className="grid grid-cols-1 gap-6 lg:grid-cols-3">
                        <div className="min-w-0 lg:col-span-2">
                            <ClassWiseCollectionTable rows={classRows} />
                        </div>
                        <PaymentModeInsights modes={paymentModes} />
                    </div>
                </>
            )}
        </div>
    );
}
