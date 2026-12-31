import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { AdjustmentsMain } from './-components/AdjustmentsMain';

export const Route = createLazyFileRoute('/erp/payroll/adjustments/')({
    component: () => (
        <LayoutContainer>
            <VariablePayPage />
        </LayoutContainer>
    ),
});

function VariablePayPage() {
    const { t } = useTranslation('erpPayrollAdjustmentsIndex');
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('title'));
    }, [setNavHeading, t]);

    return (
        <>
            <Helmet>
                <title>{t('title')}</title>
            </Helmet>
            <div className="flex w-full flex-1 flex-col gap-6">
                <AdjustmentsMain title={t('title')} />
            </div>
        </>
    );
}
