import { UseFormReturn } from 'react-hook-form';
import { InviteLinkFormValues } from '../GenerateInviteLinkSchema';
import { X } from '@phosphor-icons/react';
import { Input } from '@/components/ui/input';
import { MyButton } from '@/components/design-system/button';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';
import { actionName } from '@/lib/action-names';

interface InviteViaEmailCardProps {
    form: UseFormReturn<InviteLinkFormValues>;
    isValidEmail: (email: string) => boolean;
    handleAddInviteeEmail: () => void;
    handleRemoveInviteeEmail: (email: string) => void;
}

const InviteViaEmailCard = ({
    form,
    isValidEmail,
    handleAddInviteeEmail,
    handleRemoveInviteeEmail,
}: InviteViaEmailCardProps) => {
    const { t } = useTranslation('manageStudentsInviteViaEmailCard');
    return (
        <SectionCard
            title={t('title', {
                term: getTerminology(OtherTerms.Invite, SystemTerms.Invite),
            })}
            className="mb-4"
        >
                <div className="flex w-full items-end gap-2">
                    <div className="flex-1">
                        <label
                            htmlFor="invitee-email-input"
                            className="mb-1 block text-sm font-medium"
                        >
                            {t('emailInput.label')}
                        </label>
                        <Input
                            id="invitee-email-input"
                            type="email"
                            value={form.watch('inviteeEmail')}
                            onChange={(e) => {
                                form.setValue('inviteeEmail', e.target.value);
                            }}
                            placeholder={t('emailInput.placeholder')}
                            className="w-full"
                        />
                    </div>
                    <MyButton
                        type="button"
                        scale="medium"
                        buttonType="primary"
                        className="mb-0"
                        disable={
                            !isValidEmail(form.watch('inviteeEmail')) ||
                            form.watch('inviteeEmails').includes(form.watch('inviteeEmail'))
                        }
                        onClick={handleAddInviteeEmail}
                    >
                        {t('addButton')}
                    </MyButton>
                </div>
                {form.watch('inviteeEmails').length > 0 && (
                    <div className="mt-4 flex flex-wrap gap-2">
                        {form.watch('inviteeEmails').map((email) => (
                            <span
                                key={email}
                                className="text-primary-700 flex items-center gap-1 rounded-full border border-primary-200 bg-primary-50 px-3 py-1 text-sm"
                            >
                                {email}
                                <button title={actionName('remove')}
                                    type="button"
                                    className="ml-1 text-primary-500 hover:text-danger-600"
                                    onClick={() => {
                                        handleRemoveInviteeEmail(email);
                                    }}
                                >
                                    <X size={16} />
                                </button>
                            </span>
                        ))}
                    </div>
                )}
            </SectionCard>
    );
};

export default InviteViaEmailCard;
