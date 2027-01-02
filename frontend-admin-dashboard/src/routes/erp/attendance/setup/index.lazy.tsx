import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { AttendanceSetupMain } from '@/routes/erp/attendance/-components/AttendanceSetupMain';

export const Route = createLazyFileRoute('/erp/attendance/setup/')({
    component: () => (
        <LayoutContainer>
            <AttendanceSetupPage />
        </LayoutContainer>
    ),
});

function AttendanceSetupPage() {
    const { t } = useTranslation('erpAttendanceSetupIndex');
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
            <div className="flex w-full flex-1 flex-col gap-6">
                <AttendanceSetupMain title={t('title')} />
            </div>
        </>
    );
}
