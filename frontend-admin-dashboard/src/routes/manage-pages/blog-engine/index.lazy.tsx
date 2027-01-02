import { useCallback, useState } from 'react';
import { createLazyFileRoute, useNavigate } from '@tanstack/react-router';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { PageHeader } from '@/components/design-system/page-header';
import { BlogEnginePanel } from '../-components/blog/BlogEnginePanel';
import { BlogEnginesBar, engineLabel } from '../-components/blog/BlogEnginesBar';
import { WebsiteConnectionCard } from '../-components/blog/WebsiteConnectionCard';
import type { BlogEngineSummary } from '../-services/blog-topics-api';

/**
 * Website → Blog engine: every blog of the institute in one place. A tab per
 * blog (websites whose posts are live first, the institute's own last); the
 * first tab opens on its own. A tab starts with its results, then a website's
 * connection (connect, update now, edit, remove), then what its engine writes
 * and when. "Open" on a run takes the person to that draft in the blog
 * editor (Website Builder's blog manager).
 */
const BlogEnginePage = () => {
    const navigate = useNavigate();
    // undefined = not chosen yet; null = the institute's own engine; else a website's engine.
    const [engine, setEngine] = useState<BlogEngineSummary | null | undefined>(undefined);
    // a website added right now opens on "Connect your website"
    const [justAdded, setJustAdded] = useState<string | null>(null);
    const onSelect = useCallback((e: BlogEngineSummary | null, added?: boolean) => {
        setEngine(e);
        setJustAdded(added && e ? e.id : null);
    }, []);
    return (
        <div className="flex flex-col gap-6">
            <PageHeader
                title="Blog engine"
                description="Finds what people search for, writes the post on a schedule and saves it or publishes it. Each post uses AI credits."
            />
            <BlogEnginesBar
                selectedId={engine === undefined ? undefined : engine?.id ?? null}
                onSelect={onSelect}
            />
            {engine !== undefined && (
                <BlogEnginePanel
                    key={engine?.id ?? 'own'}
                    engineId={engine?.id ?? null}
                    websiteName={engine ? engineLabel(engine) : null}
                    websiteUrl={engine?.website?.blog_url ?? null}
                    onOpenPost={(postId) =>
                        navigate({ to: '/manage-pages', search: { blog: postId } })
                    }
                    afterResults={
                        engine?.destination_id ? (
                            <WebsiteConnectionCard
                                key={engine.id}
                                destinationId={engine.destination_id}
                                engineId={engine.id}
                                openGuide={justAdded === engine.id}
                                onGuideClosed={() => setJustAdded(null)}
                                onRemoved={() => setEngine(null)}
                            />
                        ) : null
                    }
                />
            )}
        </div>
    );
};

export const Route = createLazyFileRoute('/manage-pages/blog-engine/')({
    component: () => (
        <LayoutContainer>
            <BlogEnginePage />
        </LayoutContainer>
    ),
});
