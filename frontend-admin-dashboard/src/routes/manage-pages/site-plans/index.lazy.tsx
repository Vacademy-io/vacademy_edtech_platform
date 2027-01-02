import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { SitePlanPage } from '../-components/site-plan/SitePlanPage';

const SitePlansRoute = () => {
    const { plan } = Route.useSearch();
    return (
        <LayoutContainer>
            <SitePlanPage planId={plan} />
        </LayoutContainer>
    );
};

export const Route = createLazyFileRoute('/manage-pages/site-plans/')({
    component: SitePlansRoute,
});
