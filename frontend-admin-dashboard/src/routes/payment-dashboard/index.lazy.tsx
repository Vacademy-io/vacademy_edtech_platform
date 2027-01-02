import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { useEffect } from 'react';
import { Helmet } from 'react-helmet';
import { PaymentDashboardView } from './-components/PaymentDashboardView';

export const Route = createLazyFileRoute('/payment-dashboard/')({
    component: () => (
        <LayoutContainer>
            <PaymentDashboardPage />
        </LayoutContainer>
    ),
});

function PaymentDashboardPage() {
    const { setNavHeading } = useNavHeadingStore();

    useEffect(() => {
        setNavHeading('Payment Dashboard');
    }, [setNavHeading]);

    return (
        <>
            <Helmet>
                <title>Payment Dashboard</title>
                <meta
                    name="description"
                    content="Collections and outstanding analytics for your institute"
                />
            </Helmet>

            <div className="flex flex-col gap-5 pb-6">
                <PaymentDashboardView />
            </div>
        </>
    );
}
