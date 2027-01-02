import { useEffect } from 'react';
import { createLazyFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { ClaimsLoansMain } from './-components/ClaimsLoansMain';

export const Route = createLazyFileRoute('/erp/payroll/claims-loans/')({
    component: () => (
        <LayoutContainer>
            <ClaimsLoansPage />
        </LayoutContainer>
    ),
});

function ClaimsLoansPage() {
    const { t } = useTranslation('erpPayrollClaimsLoansIndex');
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
                <ClaimsLoansMain title={t('heading')} />
            </div>
        </>
    );
}
