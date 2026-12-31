import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { Helmet } from 'react-helmet';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { StudentSidebarProvider } from '@/routes/manage-students/students-list/-providers/student-sidebar-provider';
import { StudentFeesPage } from './-components/StudentFeesPage';

export const Route = createLazyFileRoute('/financial-management/student-fees/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { t } = useTranslation('studentFees');
    const { setNavHeading } = useNavHeadingStore();
    const search = Route.useSearch();

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    return (
        <LayoutContainer>
            <Helmet>
                <title>{t('title')}</title>
            </Helmet>
            <StudentSidebarProvider>
                <StudentFeesPage linkBatch={search.batch} linkCentre={search.centre} />
            </StudentSidebarProvider>
        </LayoutContainer>
    );
}
