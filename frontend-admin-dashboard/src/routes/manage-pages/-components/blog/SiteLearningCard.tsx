import { useState } from 'react';
import { formatDistanceToNow } from 'date-fns';
import { ArrowClockwise, ArrowSquareOut, CaretDown, CaretUp, CircleNotch, Lightbulb } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import type { SiteLearning } from '../../-services/blog-topics-api';

/**
 * Blog engine → a website's tab: what the engine learned from the website by
 * reading its pages (no AI credits): the posts it already has, the pages that
 * sell, the selling pages no post leads to yet (picked first) and how its posts
 * are written (the writer follows it). Learned on adding the website, then
 * weekly; "Learn again" reads it now.
 */

const KIND: Record<string, string> = {
    compare: 'comparisons',
    industry: 'industries',
    use_case: 'use cases',
    pricing: 'pricing',
    demo: 'demo / contact',
    product: 'product pages',
};

const GAP_KIND: Record<string, string> = { compare: 'Comparison', industry: 'Industry', use_case: 'Use case' };

const yes = (share?: number) => (share ?? 0) >= 0.5;

const language = (code?: string | null) =>
    !code ? null : code.startsWith('en-in') ? 'Indian English' : code.startsWith('en') ? 'English' : code;

interface SiteLearningCardProps {
    site: SiteLearning;
    canManage: boolean;
    onLearnAgain: () => void;
    pending: boolean;
}

export const SiteLearningCard = ({ site, canManage, onLearnAgain, pending }: SiteLearningCardProps) => {
    const [showPosts, setShowPosts] = useState(false);
    const st = site.style;
    const learning = site.learning || pending;
    const when = site.learned_at ? formatDistanceToNow(new Date(site.learned_at), { addSuffix: true }) : null;
    const style = [
        st.median_words ? `about ${st.median_words.toLocaleString()} words` : null,
        st.avg_sections ? `about ${Math.round(st.avg_sections)} sections` : null,
        yes(st.takeaways) ? 'key takeaways' : null,
        yes(st.tables) ? 'tables' : null,
        yes(st.faq) ? 'FAQ' : null,
        yes(st.sources) ? 'sources' : null,
        language(st.language),
        st.money ? `prices in ${st.money}` : null,
    ].filter(Boolean);

    return (
        <section className="rounded-xl border border-neutral-200 bg-white p-4">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                    <p className="flex items-center gap-2 text-sm font-semibold text-neutral-800">
                        <Lightbulb className="size-4 text-primary-500" /> What we learned from your website
                    </p>
                    <p className="mt-0.5 text-xs text-neutral-500">
                        {learning
                            ? 'Reading your website now: its posts, the pages that sell and how it writes. About a minute or two.'
                            : when
                              ? `Read ${when} from ${site.sitemap_urls} pages. Read again every week, before the next post.`
                              : 'Not read yet. It is read before the next post, or now with Learn again.'}
                    </p>
                </div>
                {canManage && (
                    <MyButton buttonType="secondary" scale="small" disable={learning} onClick={onLearnAgain}>
                        {learning ? <CircleNotch className="size-4 animate-spin" /> : <ArrowClockwise className="size-4" />}
                        {learning ? 'Learning…' : 'Learn again'}
                    </MyButton>
                )}
            </div>

            {site.learned_at && (
                <div className="mt-4 grid gap-4 lg:grid-cols-2">
                    <div className="space-y-3">
                        <div>
                            <p className="text-sm font-medium text-neutral-800">
                                Selling pages with no post yet{' '}
                                <span className="font-normal text-neutral-500">· picked first</span>
                            </p>
                            {site.gaps.length === 0 ? (
                                <p className="mt-1 text-sm text-neutral-500">
                                    Every industry, use case and comparison page already has a post leading to it.
                                </p>
                            ) : (
                                <ul className="mt-1.5 space-y-1">
                                    {site.gaps.map((g) => (
                                        <li key={g.path} className="flex items-baseline gap-2 text-sm">
                                            <span className="shrink-0 rounded-full bg-warning-50 px-2 py-0.5 text-caption font-medium text-warning-700">
                                                {GAP_KIND[g.kind] ?? g.kind}
                                            </span>
                                            <a
                                                href={g.url}
                                                target="_blank"
                                                rel="noreferrer"
                                                className="min-w-0 text-neutral-700 hover:underline"
                                            >
                                                {g.title || g.path}
                                            </a>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </div>
                        <p className="text-xs text-neutral-500">
                            Pages read:{' '}
                            {Object.entries(site.pages)
                                .map(([k, n]) => `${n} ${KIND[k] ?? k}`)
                                .join(', ') || 'none'}
                            .
                        </p>
                    </div>

                    <div className="space-y-3">
                        <div>
                            <p className="text-sm font-medium text-neutral-800">How your posts are written</p>
                            <p className="mt-1 text-sm text-neutral-600">
                                {style.length ? style.join(' · ') : 'No posts to learn from yet.'}
                            </p>
                            {st.top_links && st.top_links.length > 0 && (
                                <p className="mt-1 text-xs text-neutral-500">
                                    They link most to {st.top_links.slice(0, 5).join(', ')}. New posts are written the
                                    same way.
                                </p>
                            )}
                        </div>
                        <div>
                            <button
                                type="button"
                                className="flex items-center gap-1 text-sm font-medium text-neutral-800"
                                aria-expanded={showPosts}
                                onClick={() => setShowPosts((v) => !v)}
                            >
                                {site.posts.length} posts already on your website
                                {showPosts ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                            </button>
                            <p className="text-xs text-neutral-500">New topics never repeat these.</p>
                            {showPosts && (
                                <ul className="mt-1.5 max-h-64 space-y-1 overflow-y-auto pr-1">
                                    {site.posts.map((p) => (
                                        <li key={p.url} className="text-sm">
                                            <a
                                                href={p.url}
                                                target="_blank"
                                                rel="noreferrer"
                                                className="inline-flex items-center gap-1 text-neutral-700 hover:underline"
                                            >
                                                {p.title} <ArrowSquareOut className="size-3 text-neutral-400" />
                                            </a>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </div>
                    </div>
                </div>
            )}
        </section>
    );
};
