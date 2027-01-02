import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect } from 'react';
import { FeeControlsEntry } from '@/components/fee-controls/FeeControlsEntry';
import { Helmet } from 'react-helmet';
import { SettingsQuickAccessButton } from '@/components/settings/quick-access/SettingsQuickAccessButton';
import { SettingsTabs } from '@/routes/settings/-constants/terms';
import { TransactionsView } from './-components/TransactionsView';
import { PageHeader } from '@/components/design-system/page-header';

export const Route = createLazyFileRoute('/manage-payments/')({
    component: () => (
        <LayoutContainer>
            <ManagePaymentsLayoutPage />
        </LayoutContainer>
    ),
});

function ManagePaymentsLayoutPage() {
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading('Manage Payments');
    }, [setNavHeading]);

    return (
        <>
            <Helmet>
                <title>Manage Payments</title>
                <meta name="description" content="Manage payments and billing for your institute" />
            </Helmet>

            <div className="space-y-5 pb-6">
                <PageHeader
                    title="Manage Payments"
                    actions={
                        <SettingsQuickAccessButton
                            settingsKey={SettingsTabs.PaymentGateways}
                            label="Payment settings"
                        />
                    }
                />
                {/* Day close, refunds, approvals: only the ones the institute turned on. */}
                <FeeControlsEntry />
                <TransactionsView />
            </div>
        </>
    );
}
