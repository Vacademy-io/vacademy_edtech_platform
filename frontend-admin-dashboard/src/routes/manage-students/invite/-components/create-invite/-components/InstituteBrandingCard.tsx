import { UseFormReturn } from 'react-hook-form';
import { InviteLinkFormValues } from '../GenerateInviteLinkSchema';
import { FormField, FormItem, FormControl } from '@/components/ui/form';
import { Switch } from '@/components/ui/switch';
import { useTranslation } from 'react-i18next';
import { SectionCard } from '@/components/design-system/section-card';

interface DiscountSettingsDialogProps {
    form: UseFormReturn<InviteLinkFormValues>;
}

const InstituteBrandingCard = ({ form }: DiscountSettingsDialogProps) => {
    const { t } = useTranslation('manageStudentsInstituteBrandingCard');
    return (
        <SectionCard
            title={
                <>
                    <span className="text-2xl font-semibold">{t('title')}</span>
                </>
            }
            bodyClassName="flex flex-col gap-4"
        >
            <FormField
                control={form.control}
                name="includeInstituteLogo"
                render={({ field }) => (
                    <FormItem>
                        <FormControl>
                            <div className="flex items-center gap-2">
                                <Switch
                                    id="institute-logo-switch"
                                    checked={field.value}
                                    onCheckedChange={field.onChange}
                                />
                                <span>{t('includeLogo.label')}</span>
                            </div>
                        </FormControl>
                    </FormItem>
                )}
            />
            <FormField
                control={form.control}
                name="blendHeaderWithBackground"
                render={({ field }) => (
                    <FormItem>
                        <FormControl>
                            <div className="flex flex-col gap-1">
                                <div className="flex items-center gap-2">
                                    <Switch
                                        id="blend-header-switch"
                                        checked={field.value}
                                        onCheckedChange={field.onChange}
                                    />
                                    <span>{t('blendHeader.label')}</span>
                                </div>
                                <span className="text-caption text-neutral-500">
                                    {t('blendHeader.description')}
                                </span>
                            </div>
                        </FormControl>
                    </FormItem>
                )}
            />
        </SectionCard>
    );
};

export default InstituteBrandingCard;
