/** Opens the right dialog for a step that is not a form, plus the actions every open step has. */
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { DotsThreeVertical } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    DropdownMenu,
    DropdownMenuContent,
    DropdownMenuItem,
    DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu';
import { OnboardingDocumentsDialog } from './onboarding-documents-dialog';
import { OnboardingEnrolDialog } from './onboarding-enrol-dialog';
import { OnboardingExamDialog } from './onboarding-exam-dialog';
import { OnboardingInterviewDialog } from './onboarding-interview-dialog';
import { OnboardingPaymentDialog } from './onboarding-payment-dialog';
import { OnboardingSelectionDialog } from './onboarding-selection-dialog';
import {
    AssignStepDialog,
    StopOnboardingDialog,
    type StepDialogProps,
} from './onboarding-step-dialog-parts';
import { OnboardingTaskDialog } from './onboarding-task-dialog';

export function OnboardingStepDialog({
    stepType,
    ...props
}: StepDialogProps & { stepType: string }) {
    switch (stepType) {
        case 'PAYMENT':
            return <OnboardingPaymentDialog {...props} />;
        case 'DOCUMENTS':
            return <OnboardingDocumentsDialog {...props} />;
        case 'EXAM':
            return <OnboardingExamDialog {...props} />;
        case 'INTERVIEW':
            return <OnboardingInterviewDialog {...props} />;
        case 'SELECTION':
            return <OnboardingSelectionDialog {...props} />;
        case 'ENROL':
            return <OnboardingEnrolDialog {...props} />;
        case 'TASK':
            return <OnboardingTaskDialog {...props} />;
        default:
            return null;
    }
}

/** "…" on an open step: who looks after it, and ending the onboarding here. */
export function OnboardingStepMenu({
    instituteId,
    step,
    onSkip,
    onChanged,
}: {
    instituteId: string;
    step: {
        id: string;
        step_name: string;
        owner_user_id?: string | null;
        due_at?: string | null;
    };
    /** Only for a step that may be skipped. */
    onSkip?: () => void;
    onChanged: () => void;
}) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const [dialog, setDialog] = useState<'assign' | 'stop' | null>(null);
    const props = {
        stepInstanceId: step.id,
        stepName: step.step_name,
        onClose: () => setDialog(null),
        onChanged,
    };
    return (
        <>
            <DropdownMenu>
                <DropdownMenuTrigger asChild>
                    <MyButton
                        buttonType="text"
                        scale="small"
                        layoutVariant="icon"
                        aria-label={t('menu.label', { step: step.step_name })}
                    >
                        <DotsThreeVertical size={16} weight="bold" />
                    </MyButton>
                </DropdownMenuTrigger>
                <DropdownMenuContent align="end">
                    <DropdownMenuItem onSelect={() => setDialog('assign')}>
                        {t('assign.action')}
                    </DropdownMenuItem>
                    {onSkip && (
                        <DropdownMenuItem onSelect={onSkip}>{t('menu.skip')}</DropdownMenuItem>
                    )}
                    <DropdownMenuItem onSelect={() => setDialog('stop')}>
                        {t('stop.action')}
                    </DropdownMenuItem>
                </DropdownMenuContent>
            </DropdownMenu>
            {dialog === 'assign' && (
                <AssignStepDialog
                    {...props}
                    instituteId={instituteId}
                    ownerUserId={step.owner_user_id}
                    dueAt={step.due_at}
                />
            )}
            {dialog === 'stop' && <StopOnboardingDialog {...props} />}
        </>
    );
}
