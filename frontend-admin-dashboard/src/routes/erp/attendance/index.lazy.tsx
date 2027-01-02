import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { DailyBoardMain } from './-components/DailyBoardMain';

export const Route = createLazyFileRoute('/erp/attendance/')({
    component: () => (
        <LayoutContainer>
            <AttendanceDailyPage />
        </LayoutContainer>
    ),
});

function AttendanceDailyPage() {
    const { t } = useTranslation('erpAttendanceIndex');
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
                <DailyBoardMain title={t('title')} />
            </div>
        </>
    );
}
