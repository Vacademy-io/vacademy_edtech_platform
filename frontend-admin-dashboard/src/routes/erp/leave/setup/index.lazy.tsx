import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { LeaveSetupMain } from '@/routes/erp/leave/-components/LeaveSetupMain';

export const Route = createLazyFileRoute('/erp/leave/setup/')({
    component: () => (
        <LayoutContainer>
            <LeaveSetupPage />
        </LayoutContainer>
    ),
});

function LeaveSetupPage() {
    const { t } = useTranslation('erpLeaveSetupIndex');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    return (
        <>
            <Helmet>
                <title>{t('title')}</title>
                <meta name="description" content={t('description')} />
            </Helmet>
            <LeaveSetupMain title={t('title')} />
        </>
    );
}
