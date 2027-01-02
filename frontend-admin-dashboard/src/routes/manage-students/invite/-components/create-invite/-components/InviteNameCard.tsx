import { UseFormReturn } from 'react-hook-form';
import { InviteLinkFormValues } from '../GenerateInviteLinkSchema';
import { FormField, FormItem, FormControl } from '@/components/ui/form';
import { MyInput } from '@/components/design-system/input';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';

interface DiscountSettingsDialogProps {
    form: UseFormReturn<InviteLinkFormValues>;
}

const InviteNameCard = ({ form }: DiscountSettingsDialogProps) => {
    const { t } = useTranslation('manageStudentsInviteNameCard');
    return (
        <SectionCard
            title={
                <>
                    <span className="text-2xl font-semibold">
                        {t('title', {
                            term: getTerminology(OtherTerms.Invite, SystemTerms.Invite),
                        })}
                    </span>
                </>
            }
            bodyClassName="-mt-1"
        >
            <FormField
                control={form.control}
                name="name"
                render={({ field: { onChange, value, ...field } }) => (
                    <FormItem>
                        <FormControl>
                            <MyInput
                                inputType="text"
                                label={t('title', {
                                    term: getTerminology(OtherTerms.Invite, SystemTerms.Invite),
                                })}
                                inputPlaceholder={t('placeholder', {
                                    term: getTerminology(
                                        OtherTerms.Invite,
                                        SystemTerms.Invite
                                    ).toLowerCase(),
                                })}
                                input={value}
                                onChangeFunction={onChange}
                                required={false}
                                size="large"
                                className="w-full"
                                {...field}
                            />
                        </FormControl>
                    </FormItem>
                )}
            />
        </SectionCard>
    );
};

export default InviteNameCard;
