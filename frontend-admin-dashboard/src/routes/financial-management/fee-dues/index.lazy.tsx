import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Helmet } from 'react-helmet';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import { FeeDuesPage } from './-components/FeeDuesPage';

export const Route = createLazyFileRoute('/financial-management/fee-dues/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { t } = useTranslation('feeDues');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('title')}</title>
            </Helmet>
            <StudentSidebarProvider>
                <FeeDuesPage />
            </StudentSidebarProvider>
        </LayoutContainer>
    );
}
