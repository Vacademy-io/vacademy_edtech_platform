import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { useMutation } from '@tanstack/react-query';
import { toast } from 'sonner';
import { Eye, EyeSlash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { reportApiError } from '@/lib/report-api-error';
import { cn } from '@/lib/utils';
import { setAssessmentLearnerVisibility } from '../../../-services/assessment-services';

export type LearnerVisibilityStatus = 'PUBLISHED' | 'HIDDEN';

/** The hide / show control applies only to a published assessment, or one already hidden. */
export const isLearnerVisibilityStatus = (status: unknown): status is LearnerVisibilityStatus =>
    status === 'PUBLISHED' || status === 'HIDDEN';

/**
 * Step 1 "Visibility for learners": hide a published assessment from learners, or make it
 * visible again. Saved at once by its own call, not by the step's Update button.
 */
export const LearnerVisibilityControl = ({
    assessmentId,
    instituteId,
    initialStatus,
}: {
    assessmentId: string;
    instituteId: string;
    initialStatus: LearnerVisibilityStatus;
}) => {
    const { t } = useTranslation('assessmentStep1BasicInfo');
    const [hidden, setHidden] = useState(initialStatus === 'HIDDEN');

    const visibilityMutation = useMutation({
        mutationFn: (nextHidden: boolean) =>
            setAssessmentLearnerVisibility({ assessmentId, instituteId, hidden: nextHidden }),
        onSuccess: (data, nextHidden) => {
            const nowHidden = data?.assessment_status
                ? data.assessment_status === 'HIDDEN'
                : nextHidden;
            setHidden(nowHidden);
            toast.success(
                nowHidden ? t('learnerVisibility.hiddenToast') : t('learnerVisibility.shownToast')
            );
        },
        onError: (error: unknown) => {
            reportApiError(error, {
                feature: 'assessment-learner-visibility',
                extra: { assessmentId, instituteId },
                fallbackMessage: t('learnerVisibility.failed'),
            });
        },
    });

    return (
        <div
            className={cn(
                'flex flex-col gap-3 rounded-md border p-4 sm:flex-row sm:items-center sm:justify-between',
                hidden ? 'border-warning-200 bg-warning-50' : 'border-neutral-200 bg-neutral-50'
            )}
            id="learner-visibility"
        >
            <div className="flex items-start gap-3">
                {hidden ? (
                    <EyeSlash className="mt-0.5 size-5 shrink-0 text-warning-600" />
                ) : (
                    <Eye className="mt-0.5 size-5 shrink-0 text-success-600" />
                )}
                <div className="flex flex-col gap-1">
                    <p className="text-sm font-medium text-neutral-800">
                        {hidden
                            ? t('learnerVisibility.descriptionHidden')
                            : t('learnerVisibility.descriptionVisible')}
                    </p>
                    <p className="text-xs text-neutral-500">{t('learnerVisibility.appliesNow')}</p>
                </div>
            </div>
            <MyButton
                type="button"
                scale="medium"
                buttonType={hidden ? 'primary' : 'secondary'}
                disable={visibilityMutation.isPending}
                onClick={() => visibilityMutation.mutate(!hidden)}
                className="shrink-0"
            >
                {hidden ? t('learnerVisibility.showButton') : t('learnerVisibility.hideButton')}
            </MyButton>
        </div>
    );
};
