/** An offer step for one person: what was decided on each course, and their answer when staff give it. */
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { MyButton } from '@/components/design-system/button';
import { DecisionBadge } from '@/components/shared/applications/application-badges';
import {
    applicationNumber,
    courseName,
    refreshApplications,
} from '@/components/shared/applications/applications';
import { completeStepInstance } from '@/routes/audience-manager/onboarding/-services/onboarding-service';
import { serverMessage } from '@/routes/audience-manager/onboarding/-services/step-types';
import {
    fetchOnboardingSelection,
    onboardingSelectionKey,
} from '@/routes/audience-manager/onboarding/-services/step-work-types';
import { StepDialogShell, type StepDialogProps } from './onboarding-step-dialog-parts';

export function OnboardingSelectionDialog({
    stepInstanceId,
    stepName,
    onClose,
    onChanged,
}: StepDialogProps) {
    const { t } = useTranslation('audienceManagerOnboardingStepTypes');
    const queryClient = useQueryClient();
    const { data: selection, ...query } = useQuery({
        queryKey: onboardingSelectionKey(stepInstanceId),
        queryFn: () => fetchOnboardingSelection(stepInstanceId),
        refetchOnWindowFocus: false,
    });

    const answer = useMutation({
        mutationFn: (payload: { choice_id?: string; accept?: boolean }) =>
            completeStepInstance(stepInstanceId, payload),
        onSuccess: (_, { accept }) => {
            toast.success(
                t(accept === false ? 'staffSelection.declined' : 'staffSelection.accepted')
            );
            void queryClient.invalidateQueries({
                queryKey: onboardingSelectionKey(stepInstanceId),
            });
            refreshApplications(queryClient);
            onChanged();
            if (accept !== false) onClose();
        },
        onError: (error) => toast.error(serverMessage(error, t('common.failed'))),
    });

    return (
        <StepDialogShell heading={stepName} onClose={onClose} query={query} loaded={!!selection}>
            {selection && !selection.has_application && (
                <>
                    <p className="text-body text-neutral-600">
                        {t('staffSelection.noApplication')}
                    </p>
                    {selection.can_respond && (
                        <div className="flex justify-end">
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={answer.isPending}
                                onClick={() => answer.mutate({})}
                            >
                                {t('staffSelection.moveOn')}
                            </MyButton>
                        </div>
                    )}
                </>
            )}
            {selection?.has_application && (
                <>
                    <p className="text-caption text-neutral-500">
                        {applicationNumber({ number: selection.number ?? 0 })} ·{' '}
                        {selection.intake_name}
                    </p>
                    <ul className="flex flex-col divide-y divide-neutral-100 rounded-lg border border-neutral-200">
                        {selection.choices.map((choice) => {
                            const taken = ['ACCEPTED', 'ENROLLED', 'RELEASED'].includes(
                                choice.decision
                            );
                            return (
                                <li key={choice.id} className="flex flex-col gap-2 p-3">
                                    <div className="flex items-start justify-between gap-2">
                                        <span className="min-w-0 text-body font-medium text-neutral-800">
                                            {courseName(choice)}
                                        </span>
                                        <DecisionBadge choice={choice} />
                                    </div>
                                    {selection.can_respond && !taken && (
                                        <div className="flex flex-wrap gap-2">
                                            <MyButton
                                                buttonType={
                                                    choice.decision === 'OFFERED'
                                                        ? 'primary'
                                                        : 'secondary'
                                                }
                                                scale="small"
                                                disable={answer.isPending}
                                                onClick={() =>
                                                    answer.mutate({
                                                        choice_id: choice.id,
                                                        accept: true,
                                                    })
                                                }
                                            >
                                                {t('staffSelection.accept')}
                                            </MyButton>
                                            {choice.decision === 'OFFERED' && !choice.expired && (
                                                <MyButton
                                                    buttonType="text"
                                                    scale="small"
                                                    disable={answer.isPending}
                                                    onClick={() =>
                                                        answer.mutate({
                                                            choice_id: choice.id,
                                                            accept: false,
                                                        })
                                                    }
                                                >
                                                    {t('staffSelection.decline')}
                                                </MyButton>
                                            )}
                                        </div>
                                    )}
                                </li>
                            );
                        })}
                        {selection.choices.length === 0 && (
                            <li className="p-3 text-body text-neutral-500">
                                {t('staffSelection.noCourses')}
                            </li>
                        )}
                    </ul>
                    {selection.can_respond && (
                        <p className="text-caption text-neutral-500">{t('staffSelection.hint')}</p>
                    )}
                </>
            )}
        </StepDialogShell>
    );
}
