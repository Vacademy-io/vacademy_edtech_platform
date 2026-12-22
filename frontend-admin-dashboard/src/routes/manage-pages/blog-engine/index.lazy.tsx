import { useState } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { BlogEnginePanel } from '../-components/blog/BlogEnginePanel';
import { BlogEnginesBar, engineLabel } from '../-components/blog/BlogEnginesBar';
import { WebsiteConnectionCard } from '../-components/blog/WebsiteConnectionCard';
import type { BlogEngineSummary } from '../-services/blog-topics-api';

/**
 * Website → Blog engine: every blog of the institute in one place. A tab per
 * blog (your institute's own, then each website); a website's tab starts with
 * its connection (connect, update now, edit, remove), then what its engine
 * writes and when. "Open" on a run takes the person to that draft in the blog
 * editor (Website Builder's blog manager).
 */
const BlogEnginePage = () => {
    const navigate = useNavigate();
    // null = the institute's own engine; else a website's engine.
    const [engine, setEngine] = useState<BlogEngineSummary | null>(null);
    // a website added right now opens on "Connect your website"
    const [justAdded, setJustAdded] = useState<string | null>(null);
    return (
        <>
            <BlogEnginesBar
                selectedId={engine?.id ?? null}
                onSelect={(e, added) => {
                    setEngine(e);
                    setJustAdded(added && e ? e.id : null);
                }}
            />
            {engine?.destination_id && (
                <div className="px-6 pt-4 lg:px-8">
                    <WebsiteConnectionCard
                        key={engine.id}
                        destinationId={engine.destination_id}
                        engineId={engine.id}
                        openGuide={justAdded === engine.id}
                        onGuideClosed={() => setJustAdded(null)}
                        onRemoved={() => setEngine(null)}
                    />
                </div>
            )}
            <BlogEnginePanel
                key={engine?.id ?? 'own'}
                engineId={engine?.id ?? null}
                websiteName={engine ? engineLabel(engine) : null}
                websiteUrl={engine?.website?.blog_url ?? null}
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
