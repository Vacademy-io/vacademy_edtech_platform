import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Helmet } from 'react-helmet';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { AbsenceFollowupsPage } from './-components/AbsenceFollowupsPage';

export const Route = createLazyFileRoute('/study-library/live-session/absence-follow-up/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { t } = useTranslation('absenceFollowups');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('title')}</title>
            </Helmet>
            <AbsenceFollowupsPage />
        </LayoutContainer>
    );
}
