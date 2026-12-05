import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import PublicPagesAnalyticsWidget from '@/routes/dashboard/-components/PublicPagesAnalyticsWidget';

export const Route = createLazyFileRoute('/website-forms-performance/')({
    component: WebsiteFormsPerformancePage,
});

/**
 * Website & Forms Performance: visits, the funnel and enrolments of the
 * institute's invite links, product pages and audience forms. Its own CRM
 * sidebar tab, so Display Settings can show, hide or lock it per role.
 */
function WebsiteFormsPerformancePage() {
    const { t } = useTranslation('dashboardPublicPagesWidget');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => {
        setNavHeading(<h1 className="font-medium">{t('heading')}</h1>);
    }, [setNavHeading, t]);

    return (
        <LayoutContainer>
            <PublicPagesAnalyticsWidget showTitle={false} />
        </LayoutContainer>
    );
}
