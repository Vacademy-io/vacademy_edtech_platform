import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { AudienceInvite } from './-components/audience-invite/audience-invite';
import { AudienceInviteFormProvider } from './-context/useAudienceInviteFormContext';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect } from 'react';
import { useTranslation } from 'react-i18next';
import { getTerminologyPlural } from '@/components/common/layout-container/sidebar/utils';
import { OtherTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';

export const Route = createLazyFileRoute('/audience-manager/list/')({
    component: AudienceManagerListPage,
});

/**
 * The lead lists themselves, with their filters. The figures that used to sit above them (new leads,
 * conversion by source, calls per day) are on the CRM dashboard.
 */
export function AudienceManagerListPage() {
    const { t } = useTranslation('audienceManagerListIndexLazy');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(
            t('navHeading', {
                term: getTerminologyPlural(OtherTerms.AudienceList, SystemTerms.AudienceList),
            })
        );
    }, [setNavHeading, t]);

    return (
        <AudienceInviteFormProvider>
            <LayoutContainer>
                <AudienceInvite />
            </LayoutContainer>
        </AudienceInviteFormProvider>
    );
}
