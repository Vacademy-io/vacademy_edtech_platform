import { useTranslation } from 'react-i18next';
import { UseFormReturn } from 'react-hook-form';
import { InviteLinkFormValues } from '../GenerateInviteLinkSchema';
import { Input } from '@/components/ui/input';
import { SectionCard } from '@/components/design-system/section-card';

interface CustomInviteFormCardProps {
    form: UseFormReturn<InviteLinkFormValues>;
}

/**
 * Plan types whose access window comes from the payment plan's validity, not from the
 * invite. For these the field below is a fallback the backend never reaches, so we say so
 * rather than letting an admin type a number that quietly does nothing.
 */
const PLAN_CONTROLLED_TYPES = ['subscription', 'one_time'];

const LearnerAccessDurationCard = ({ form }: CustomInviteFormCardProps) => {
    const { t } = useTranslation('manageStudentsLearnerAccessDurationCard');
    const planType = form.watch('selectedPlan')?.type?.toLowerCase() ?? '';
    const planControlsAccess = PLAN_CONTROLLED_TYPES.includes(planType);

    return (
        <SectionCard title={t('title')} className="mb-4">
            <div className="flex flex-col gap-1">
                <label
                    htmlFor="access-duration-days"
                    className="text-body font-medium text-neutral-800"
                >
                    {t('durationLabel')}
                </label>
                <Input
                    id="access-duration-days"
                    type="number"
                    min={1}
                    value={form.watch('accessDurationDays')}
                    onChange={(e) => form.setValue('accessDurationDays', e.target.value)}
                    placeholder={t('durationPlaceholder')}
                    className="w-48"
                />
                <p className="text-xs text-neutral-500">
                    {planControlsAccess ? t('planControlledHelpText') : t('freeFormHelpText')}
                </p>
            </div>
        </SectionCard>
    );
};

export default LearnerAccessDurationCard;
