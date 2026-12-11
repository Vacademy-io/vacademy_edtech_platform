import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { ApplicationsPage } from './-components/applications-page';

export const Route = createLazyFileRoute('/admissions/applications/')({
    component: ApplicationsRoute,
});

function ApplicationsRoute() {
    const search = Route.useSearch();
    const navigate = Route.useNavigate();
    return (
        <LayoutContainer>
            <ApplicationsPage
                search={search}
                onSearchChange={(next) => void navigate({ search: next, replace: true })}
            />
        </LayoutContainer>
    );
}
