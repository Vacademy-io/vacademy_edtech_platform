import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { IntakesPage } from './-components/intakes-page';

export const Route = createLazyFileRoute('/admissions/intakes/')({
    component: () => (
        <LayoutContainer>
            <IntakesPage />
        </LayoutContainer>
    ),
});
