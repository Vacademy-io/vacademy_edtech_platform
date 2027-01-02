import { createLazyFileRoute } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { ContentLibraryPage } from './-components/ContentLibraryPage';

export const Route = createLazyFileRoute('/assessment/question-library/')({
    component: () => (
        <LayoutContainer>
            <ContentLibraryPage />
        </LayoutContainer>
    ),
});
