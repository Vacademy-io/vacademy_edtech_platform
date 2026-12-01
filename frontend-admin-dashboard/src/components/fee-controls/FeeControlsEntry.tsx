/**
 * The way into the fee control screens from the fee pages: one button per screen that is
 * turned on, and a count on Approvals of what waits for this user. Renders nothing for an
 * institute that has turned nothing on.
 */
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { FEE_CONTROLS_NS } from './parts';
import { useFeeControls, usePendingApprovals } from './useFeeControls';

export type FeeControlsTab = 'approvals' | 'refunds' | 'day-close';

export function FeeControlsEntry({ className }: { className?: string }) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const { values, anyScreen } = useFeeControls();
    const { count, query, enabled, notAnApprover } = usePendingApprovals();

    if (!anyScreen) return null;
    // Offered only once the server has answered that this user decides requests.
    const showApprovals = enabled && query.isSuccess && !notAnApprover;
    if (!showApprovals && !values.refunds && !values.dayClose) return null;

    const entry = (tab: FeeControlsTab, label: string, badge?: number) => (
        <Link to="/financial-management/fee-controls" search={{ tab }}>
            <MyButton type="button" buttonType="secondary" scale="medium">
                {label}
                {!!badge && (
                    <span
                        className="rounded-full bg-danger-600 px-2 text-caption font-semibold text-white"
                        aria-label={t('entry.waiting', { count: badge })}
                    >
                        {badge > 99 ? '99+' : badge}
                    </span>
                )}
            </MyButton>
        </Link>
    );

    return (
        <div className={cn('flex flex-wrap items-center justify-end gap-2', className)}>
            {showApprovals && entry('approvals', t('tabs.approvals'), count)}
            {values.refunds && entry('refunds', t('tabs.refunds'))}
            {values.dayClose && entry('day-close', t('tabs.dayClose'))}
        </div>
    );
}
