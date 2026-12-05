/**
 * The way into the fee control screens from the fee pages: one button per screen that is
 * turned on and that the signed-in user may use, and a count on Approvals of what waits for
 * them. Renders nothing for an institute that has turned nothing on, or for staff who may use
 * none of the screens.
 */
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { FEE_CONTROLS_NS } from './parts';
import { canCloseSomewhere } from '@/services/fee-controls';
import { useFeeControlMe, useFeeControls, usePendingApprovals } from './useFeeControls';

export type FeeControlsTab = 'approvals' | 'refunds' | 'day-close';

export function FeeControlsEntry({ className }: { className?: string }) {
    const { t } = useTranslation(FEE_CONTROLS_NS);
    const { values, anyScreen } = useFeeControls();
    const { me } = useFeeControlMe();
    const { count, enabled } = usePendingApprovals();

    if (!anyScreen) return null;
    // Each way in is offered only once the server has said this user may use that screen.
    const showApprovals = enabled;
    const showRefunds = values.refunds && me.can_view_refunds;
    const showDayClose = values.dayClose && canCloseSomewhere(me);
    if (!showApprovals && !showRefunds && !showDayClose) return null;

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
            {showRefunds && entry('refunds', t('tabs.refunds'))}
            {showDayClose && entry('day-close', t('tabs.dayClose'))}
        </div>
    );
}
