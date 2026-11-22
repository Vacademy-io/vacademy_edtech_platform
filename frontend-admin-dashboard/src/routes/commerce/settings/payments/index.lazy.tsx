import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { PaymentsSettingsPage } from '@/routes/commerce/settings/-components/PaymentsSettingsPage';

export const Route = createLazyFileRoute('/commerce/settings/payments/')({
    component: () => (
        <LayoutContainer>
            <PaymentsSettingsPage />
        </LayoutContainer>
    ),
});
