import { useTranslation } from 'react-i18next';
import { StatusChip, type StatusType } from '@/components/design-system/status-chips';
import type { FeeRefund } from '@/services/fee-controls';
import { FEE_CONTROLS_NS } from './parts';

const STATUS_TONE: Record<string, StatusType> = {
    REQUESTED: 'WARNING',
    APPROVED: 'INFO',
    REJECTED: 'DANGER',
    COMPLETED: 'SUCCESS',
};

/**
 * Where a refund stands. A returned payment has no steps, so it shows as "Returned"; a request
 * its requester took back shows as "Withdrawn".
 */
export function RefundStatusChip({
    refund,
}: {
    refund: Pick<FeeRefund, 'kind' | 'status' | 'withdrawn'>;
}) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const kind = (refund.kind ?? '').toUpperCase();
    const status = (refund.status ?? '').toUpperCase();
    if (kind === 'BOUNCE') {
        return (
            <StatusChip
                text={t('refunds.status.RETURNED')}
                textSize="text-caption"
                status="DANGER"
                showIcon={false}
            />
        );
    }
    // Taken back by whoever raised it: stored as rejected, but nobody rejected it.
    if (refund.withdrawn) {
        return (
            <StatusChip
                text={t('refunds.status.WITHDRAWN')}
                textSize="text-caption"
                status="INFO"
                showIcon={false}
            />
        );
    }
    return (
        <StatusChip
            text={t(`refunds.status.${status}`, { defaultValue: status })}
            textSize="text-caption"
            status={STATUS_TONE[status] ?? 'INFO'}
            showIcon={false}
        />
    );
}
