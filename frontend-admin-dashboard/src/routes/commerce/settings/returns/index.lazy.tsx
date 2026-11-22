import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { ReturnsSettingsPage } from '@/routes/commerce/settings/-components/ReturnsSettingsPage';

export const Route = createLazyFileRoute('/commerce/settings/returns/')({
    component: () => (
        <LayoutContainer>
            <ReturnsSettingsPage />
        </LayoutContainer>
    ),
});
