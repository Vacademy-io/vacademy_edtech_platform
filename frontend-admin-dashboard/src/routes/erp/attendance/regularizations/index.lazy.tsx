import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { RegularizationsMain } from '@/routes/erp/attendance/-components/RegularizationsMain';

export const Route = createLazyFileRoute('/erp/attendance/regularizations/')({
    component: () => (
        <LayoutContainer>
            <RegularizationsPage />
        </LayoutContainer>
    ),
});

function RegularizationsPage() {
    const { t } = useTranslation('erpAttendanceRegularizationsIndex');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('heading'));
    }, [setNavHeading, t]);

    return (
        <>
            <Helmet>
                <title>{t('title')}</title>
                <meta name="description" content={t('description')} />
            </Helmet>
            <div className="flex w-full flex-1 flex-col gap-6">
                <RegularizationsMain title={t('heading')} />
            </div>
        </>
    );
}
