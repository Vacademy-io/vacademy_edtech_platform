import { useState } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { BlogEnginePanel } from '../-components/blog/BlogEnginePanel';
import { BlogEnginesBar, engineLabel } from '../-components/blog/BlogEnginesBar';
import type { BlogEngineSummary } from '../-services/blog-topics-api';

/**
 * Website → Blog engine, a page of its own. "Open" on a run takes the person
 * to that draft in the blog editor (Website Builder's blog manager).
 */
const BlogEnginePage = () => {
    const navigate = useNavigate();
    // null = the institute's own engine; else a website's engine (Blog → Websites).
    const [engine, setEngine] = useState<BlogEngineSummary | null>(null);
    return (
        <>
            <BlogEnginesBar selectedId={engine?.id ?? null} onSelect={setEngine} />
            <BlogEnginePanel
                key={engine?.id ?? 'own'}
                engineId={engine?.id ?? null}
                websiteName={engine ? engineLabel(engine) : null}
                onOpenPost={(postId) => navigate({ to: '/manage-pages', search: { blog: postId } })}
            />
        </>
    );
};

export const Route = createLazyFileRoute('/manage-pages/blog-engine/')({
    component: () => (
        <LayoutContainer>
            <BlogEnginePage />
        </LayoutContainer>
    ),
});
