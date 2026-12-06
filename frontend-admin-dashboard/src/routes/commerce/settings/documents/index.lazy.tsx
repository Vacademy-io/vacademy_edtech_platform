import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { DocumentsSettingsPage } from '@/routes/commerce/settings/-components/DocumentsSettingsPage';

/** Settings → Documents and numbering: invoice and credit-note series, readiness, invoice timing. */
export const Route = createLazyFileRoute('/commerce/settings/documents/')({
    component: () => (
        <LayoutContainer>
            <DocumentsSettingsPage />
        </LayoutContainer>
    ),
});
