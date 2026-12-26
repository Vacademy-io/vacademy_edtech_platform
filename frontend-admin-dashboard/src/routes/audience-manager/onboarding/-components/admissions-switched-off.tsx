import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { GraduationCap } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

const SAVE_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

/** Same setting as Settings, Onboarding: switched on here so nobody has to go and find it. */
const switchOn = () =>
    authenticatedAxiosInstance.post(
        SAVE_URL,
        { setting_name: 'Onboarding Settings', setting_data: { enabled: true } },
        { params: { instituteId: getCurrentInstituteId(), settingKey: 'ONBOARDING_SETTING' } }
    );

export function AdmissionsSwitchedOff({ canSwitchOn }: { canSwitchOn: boolean }) {
    const { t } = useTranslation('audienceManagerOnboardingIndexLazy');
    const queryClient = useQueryClient();
    const { mutate, isPending } = useMutation({
        mutationFn: switchOn,
        onSuccess: () => {
            toast.success(t('off.done'));
            void queryClient.invalidateQueries({ queryKey: ['onboarding-settings-config'] });
        },
        onError: () => toast.error(t('off.failed')),
    });

    return (
        <div className="mx-auto flex max-w-lg flex-col items-center gap-3 px-6 py-16 text-center">
            <span className="flex size-14 items-center justify-center rounded-full bg-primary-50 text-primary-500">
                <GraduationCap size={28} weight="duotone" />
            </span>
            <h1 className="text-h3 font-semibold text-neutral-900">{t('off.title')}</h1>
            <p className="text-body text-neutral-600">{t('off.text')}</p>
            {canSwitchOn ? (
                <MyButton
                    type="button"
                    buttonType="primary"
                    scale="large"
                    disable={isPending}
                    onClick={() => mutate()}
                >
                    {t('off.button')}
                </MyButton>
            ) : (
                <p className="text-body text-neutral-500">{t('off.askAdmin')}</p>
            )}
        </div>
    );
}
