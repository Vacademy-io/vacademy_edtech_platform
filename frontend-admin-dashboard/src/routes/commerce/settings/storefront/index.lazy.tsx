import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { StorefrontSettingsPage } from '@/routes/commerce/settings/-components/StorefrontSettingsPage';

export const Route = createLazyFileRoute('/commerce/settings/storefront/')({
    component: () => (
        <LayoutContainer>
            <StorefrontSettingsPage />
        </LayoutContainer>
    ),
});
