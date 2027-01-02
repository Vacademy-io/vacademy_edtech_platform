import { createLazyFileRoute, Link } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect } from 'react';
import { FeeControlsEntry } from '@/components/fee-controls/FeeControlsEntry';
import { useTranslation } from 'react-i18next';
import { Helmet } from 'react-helmet';
import { Percent } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { instituteTerms } from '@/components/shared/crm-enhance/institute-terms';
import { PayInstallmentsMain } from './-components/PayInstallmentsMain';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/financial-management/pay-installments/')({
    component: () => (
        <LayoutContainer>
            <PayInstallmentsPage />
        </LayoutContainer>
    ),
});

function PayInstallmentsPage() {
    const { t } = useTranslation('financialManagementPayInstallmentsIndex');
    const terms = instituteTerms();
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading(t('pageTitle'));
    }, [setNavHeading, t]);

    return (
        <>
            <Helmet>
                <title>{t('pageTitle')}</title>
            </Helmet>
            <div className="flex size-full min-h-0 flex-1 flex-col gap-6 duration-300 animate-in fade-in">
                <PageHeader
                    title={t('pageTitle')}
                    description={t('redesign.subtitle', { learner: terms.learner.toLowerCase() })}
                    actions={
                        <>
                            <FeeControlsEntry />
                            <Link to="/financial-management/adjustment-approvals">
                                <MyButton buttonType="secondary" scale="medium">
                                    <Percent className="size-4" />
                                    {t('redesign.adjustments')}
                                </MyButton>
                            </Link>
                        </>
                    }
                />
                <PayInstallmentsMain />
            </div>
        </>
    );
}
