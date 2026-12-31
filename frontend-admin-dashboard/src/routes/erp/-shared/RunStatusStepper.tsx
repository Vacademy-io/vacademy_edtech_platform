import { Prohibit } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { cn } from '@/lib/utils';
import { Steps, stepStates } from '@/components/design-system/steps';
import { RUN_STEPS, type PayrollRunStatus } from '@/routes/erp/-shared/payroll-status';

interface RunStatusStepperProps {
    status: string | null | undefined;
    className?: string;
}

/**
 * Where a payroll run stands, as a four-step rail: Draft → Processed → Approved → Paid.
 *
 * A run is a sequence of irreversible-ish money events, and the single most
 * common question in front of it is "what has already happened and what is next".
 * PROCESSING renders as Draft-in-progress (it is a transient server state, not a
 * milestone); CANCELLED replaces the rail entirely, because a cancelled run has
 * no position on the happy path.
 */
const STEP_LABEL_KEYS: Record<PayrollRunStatus, string> = {
    DRAFT: 'steps.draft',
    PROCESSING: 'steps.processing',
    PROCESSED: 'steps.processed',
    APPROVED: 'steps.approved',
    PAID: 'steps.paid',
    CANCELLED: 'steps.cancelled',
};

export const RunStatusStepper = ({ status, className }: RunStatusStepperProps) => {
    const { t } = useTranslation('erpRunStatusStepper');
    const current = (status ?? '').toUpperCase();

    if (current === 'CANCELLED') {
        return (
            <div
                className={cn(
                    'flex items-center gap-2 rounded-md bg-danger-50 px-3 py-2 text-body text-danger-600',
                    className
                )}
            >
                <Prohibit size={18} />
                <span>{t('cancelledMessage')}</span>
            </div>
        );
    }

    // PROCESSING sits between Draft and Processed: Draft is done, nothing else is.
    const effective = current === 'PROCESSING' ? 'DRAFT' : current;
    const activeIndex = RUN_STEPS.indexOf(effective as PayrollRunStatus);

    const states = stepStates(RUN_STEPS.length, activeIndex);

    return (
        <Steps
            className={className}
            steps={RUN_STEPS.map((step, index) => ({
                key: step,
                label:
                    index === activeIndex && current === 'PROCESSING'
                        ? t('processing')
                        : t(STEP_LABEL_KEYS[step]),
                // Paid is the end of the road: nothing is still under way.
                state: current === 'PAID' ? 'done' : states[index]!,
            }))}
        />
    );
};
