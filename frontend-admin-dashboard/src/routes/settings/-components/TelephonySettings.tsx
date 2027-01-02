import { useTranslation } from 'react-i18next';
import { useNavigate } from '@tanstack/react-router';
import { Phone } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { TelephonyProviderCards } from '@/routes/settings/telephony/-components/telephony-provider-cards';
import { PageHeader } from '@/components/design-system/page-header';

/**
 * Settings → Calling tab. Thin shell around the provider-aware tabbed cards that
 * live under routes/settings/telephony/-components — same components, just
 * rendered inside the unified Settings page tab framework instead of as a
 * standalone route. Which tabs show depends on the active provider's
 * capabilities (see TelephonyProviderCards).
 */
export default function TelephonySettings() {
    const { t } = useTranslation('settingsTelephony');
    const navigate = useNavigate();
    return (
        <div className="flex w-full flex-col gap-5">
            <PageHeader
                title={t('title')}
                description={t('description')}
                actions={
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        onClick={() => navigate({ to: '/audience-manager/call-log' })}
                    >
                        <Phone /> {t('openCallLog')}
                    </MyButton>
                }
            />
            <TelephonyProviderCards />
        </div>
    );
}
