import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { BlogEnginePanel } from '../-components/blog/BlogEnginePanel';

/**
 * Website → Blog engine, a page of its own. "Open" on a run takes the person
 * to that draft in the blog editor (Website Builder's blog manager).
 */
const BlogEnginePage = () => {
    const navigate = useNavigate();
    return (
        <BlogEnginePanel
            onOpenPost={(postId) => navigate({ to: '/manage-pages', search: { blog: postId } })}
        />
    );
};

export const Route = createLazyFileRoute('/manage-pages/blog-engine/')({
    component: () => (
        <LayoutContainer>
            <BlogEnginePage />
        </LayoutContainer>
    ),
});
