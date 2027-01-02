import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Helmet } from 'react-helmet';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { CoursePricingPage } from './-components/CoursePricingPage';

export const Route = createLazyFileRoute('/financial-management/course-pricing/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { t } = useTranslation('coursePricing');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('title')}</title>
            </Helmet>
            <CoursePricingPage />
        </LayoutContainer>
    );
}
