import { useNavigate } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { formatInstituteMoney, resolveInstituteCurrency } from '@/utils/institute-currency';
import { isAdjustmentPendingApproval, toFeeTotals } from '../-services/dashboard-sources';
import { useInstituteFeeCollection, usePendingAdjustments } from '../-hooks/useDashboardSources';
import SourceErrorNotice from './SourceErrorNotice';
import { CardLink } from '@/components/design-system/card-link';
import { SectionCard } from '@/components/design-system/section-card';
import { Stat, StatStrip } from '@/components/design-system/stat-strip';

/** Shown in place of a value whose source failed — never a misleading 0. */
const FAILED_VALUE = '—';

export default function FinanceSummaryWidget({ instituteId }: { instituteId: string }) {
    const { t } = useTranslation('dashboardFinanceSummaryWidget');
    const navigate = useNavigate();
    // Outstanding/overdue are institute-wide totals from the Collection Dashboard endpoint;
    // approvals are the adjustment-approval queue. Both queries are shared with the KPI band
    // and Pending Actions, so this widget adds no requests of its own.
    const feeQuery = useInstituteFeeCollection(instituteId);
    const adjustmentsQuery = usePendingAdjustments(instituteId);
    const instituteDetails = useInstituteDetailsStore((state) => state.instituteDetails);
    const currency = resolveInstituteCurrency(instituteDetails);

    const fees = feeQuery.data ? toFeeTotals(feeQuery.data) : null;
    const pendingApprovals = (adjustmentsQuery.data || []).filter(
        isAdjustmentPendingApproval
    ).length;
    const feeLoading = feeQuery.isPending && feeQuery.fetchStatus !== 'idle';
    const approvalsLoading = adjustmentsQuery.isPending && adjustmentsQuery.fetchStatus !== 'idle';

    const retryFailed = () => {
        if (feeQuery.isError) void feeQuery.refetch();
        if (adjustmentsQuery.isError) void adjustmentsQuery.refetch();
    };

    const go = () => navigate({ to: '/financial-management/collection-dashboard' });

    const amount = (value: number | undefined) =>
        feeQuery.isError || value === undefined
            ? FAILED_VALUE
            : formatInstituteMoney(value, currency, { compact: true });

    return (
        <SectionCard
            title={t('header.title')}
            description={t('header.description')}
            actions={
                <CardLink href="/financial-management/collection-dashboard">
                    {t('header.openButton')}
                </CardLink>
            }
            flush
            className="self-start"
        >
            <StatStrip columns={3} compact>
                <Stat
                    label={t('tiles.outstanding')}
                    value={amount(fees?.outstanding)}
                    loading={feeLoading}
                    onClick={go}
                />
                <Stat
                    label={t('tiles.overdue')}
                    value={amount(fees?.overdue)}
                    tone={fees && fees.overdue > 0 ? 'danger' : 'neutral'}
                    loading={feeLoading}
                    onClick={go}
                />
                <Stat
                    label={t('tiles.approvals')}
                    value={adjustmentsQuery.isError ? FAILED_VALUE : pendingApprovals}
                    tone={pendingApprovals > 0 ? 'warning' : 'neutral'}
                    loading={approvalsLoading}
                    onClick={go}
                />
            </StatStrip>
            {(feeQuery.isError || adjustmentsQuery.isError) && (
                <SourceErrorNotice className="px-4 py-3 md:px-5" onRetry={retryFailed} />
            )}
        </SectionCard>
    );
}
