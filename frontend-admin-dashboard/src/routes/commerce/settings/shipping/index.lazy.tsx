import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { ShippingSettingsPage } from '@/routes/commerce/settings/-components/ShippingSettingsPage';

/** Settings → Shipping and COD: delivery charge, cash on delivery, delivery promise, checkout hold. */
export const Route = createLazyFileRoute('/commerce/settings/shipping/')({
    component: () => (
        <LayoutContainer>
            <ShippingSettingsPage />
        </LayoutContainer>
    ),
});
