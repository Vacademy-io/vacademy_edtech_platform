import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { LabelsSettingsPage } from '@/routes/commerce/settings/-components/LabelsSettingsPage';

export const Route = createLazyFileRoute('/commerce/settings/labels/')({
    component: () => (
        <LayoutContainer>
            <LabelsSettingsPage />
        </LayoutContainer>
    ),
});
