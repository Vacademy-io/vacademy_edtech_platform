import { useEffect, useState } from 'react';
import { ArrowSquareOut, CaretDown, CaretUp, CheckCircle, Circle, CircleNotch } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import type { EngineRun, ResearchTrail } from '../../-services/blog-topics-api';
import { TopicWhy } from './TopicWhy';

/**
 * Blog engine page: the progress of the post being written now, and each past
 * run with its post as it is now (published later, taken down, deleted) and
 * why its topic was picked.
 */

const STEP_LABEL: Record<string, string> = {
    find: 'Starting',
    learn: 'Learning your website: its posts, pages and style',
    context: 'Reading what you asked it to write about',
    brief: 'Understanding your business',
    plan: 'Working out what makes you money',
    collect: 'Reading Google searches, forums and news',
    group: 'Grouping what people ask into topics',
    measure: 'Checking search volume and who ranks today',
    rank: 'Picking the best topic',
    research: 'Reading the top results for this topic',
    outline: 'Planning the article',
    write: 'Writing the article',
    check: 'Fact-checking it',
    images: 'Adding images',
    seo: 'Title, description and links for Google',
    save: 'Saving the draft',
    next_topics: 'Picking the next topics',
};

/** The steps a person sees: the engine's own "find" start and an unused context step are left out. */
export const visibleSteps = (steps: string[], hasContext: boolean, isWebsite: boolean) =>
    steps.filter(
        (s) =>
            s !== 'find' &&
            (s !== 'context' || hasContext) &&
            (s !== 'plan' || !isWebsite) &&
            (s !== 'learn' || isWebsite)
    );

const elapsed = (since?: string | null, now = Date.now()) => {
    if (!since) return null;
    const t = new Date(since).getTime();
    if (Number.isNaN(t)) return null;
    const secs = Math.max(0, Math.round((now - t) / 1000));
    return secs < 60 ? `${secs}s` : `${Math.floor(secs / 60)} min ${secs % 60}s`;
};

interface RunProgressProps {
    steps: string[];
    /** With several posts per run: which post, of how many. */
    post?: number | null;
    posts?: number | null;
    current: string | null;
    since?: string | null;
    hasContext: boolean;
    isWebsite: boolean;
}

export const RunProgress = ({ steps, post, posts, current, since, hasContext, isWebsite }: RunProgressProps) => {
    const [now, setNow] = useState(Date.now());
    useEffect(() => {
        const t = setInterval(() => setNow(Date.now()), 1000);
        return () => clearInterval(t);
    }, []);
    const shown = visibleSteps(steps, hasContext, isWebsite);
    const at = current ? shown.indexOf(current) : -1;
    return (
        <section className="rounded-xl border border-primary-200 bg-primary-50/40 p-4" aria-live="polite">
            <div className="flex flex-wrap items-baseline justify-between gap-2">
                <p className="text-sm font-semibold text-neutral-800">
                    {posts && posts > 1 ? `Writing post ${post ?? 1} of ${posts}` : 'Writing a post now'}
                </p>
                <p className="text-xs text-neutral-500">
                    {elapsed(since, now) ? `${elapsed(since, now)} so far · ` : ''}usually 3 to 8 minutes. You can leave
                    this page: you get an email when the draft is ready.
                </p>
            </div>
            <ol className="mt-3 grid gap-1.5 sm:grid-cols-2">
                {shown.map((s, i) => {
                    const done = at >= 0 && i < at;
                    const doing = i === at;
                    return (
                        <li
                            key={s}
                            className={cn(
                                'flex items-center gap-2 text-sm',
                                doing ? 'font-medium text-neutral-800' : done ? 'text-neutral-600' : 'text-neutral-400'
                            )}
                        >
                            {done ? (
                                <CheckCircle weight="fill" className="size-4 shrink-0 text-emerald-500" />
                            ) : doing ? (
                                <CircleNotch className="size-4 shrink-0 animate-spin text-primary-500" />
                            ) : (
                                <Circle className="size-4 shrink-0" />
                            )}
                            {STEP_LABEL[s] ?? s}
                        </li>
                    );
                })}
            </ol>
        </section>
    );
};

/** What was researched, how many topics were in the running and every check the topic passed. */
export const ResearchTrailView = ({ trail }: { trail: ResearchTrail }) => {
    const found = trail.sources.reduce((n, src) => n + src.count, 0);
    return (
        <div className="space-y-4">
            <div>
                <p className="text-sm font-medium text-neutral-800">What it researched</p>
                <ul className="mt-1.5 grid gap-x-6 gap-y-1 text-sm sm:grid-cols-2">
                    {trail.sources.map((src) => (
                        <li key={src.key} className="flex justify-between gap-3 text-neutral-700">
                            <span>{src.label}</span>
                            <span className={src.count ? 'text-neutral-800' : 'text-neutral-400'}>{src.count}</span>
                        </li>
                    ))}
                </ul>
                <p className="mt-1.5 text-xs text-neutral-500">
                    {found} searches and questions read, {trail.new_signals} of them new. {trail.considered} topic
                    {trail.considered === 1 ? '' : 's'} in the running. Checked against {trail.posts_checked} existing post
                    {trail.posts_checked === 1 ? '' : 's'} so it is not a repeat.
                </p>
            </div>
            {trail.target_page && (
                <p className="rounded-lg bg-emerald-50 px-3 py-2 text-sm text-emerald-800">
                    Leads readers to <span className="font-medium">{trail.target_page}</span>
                    {trail.fills_gap ? ': no post on your website led there before.' : '.'}
                </p>
            )}
            {trail.competitors_covering && trail.competitors_covering.length > 0 && (
                <p className="rounded-lg bg-amber-50 px-3 py-2 text-sm text-amber-900">
                    Competitors already writing about it:{' '}
                    <span className="font-medium">{trail.competitors_covering.join(', ')}</span>. A better post can
                    win those readers.
                </p>
            )}
            <div>
                <p className="text-sm font-medium text-neutral-800">
                    What it checked <span className="font-normal text-neutral-500">· score {Math.round(trail.score)} of 100</span>
                </p>
                <ul className="mt-1.5 space-y-1.5">
                    {trail.checks.map((c) => (
                        <li key={c.key} className="grid grid-cols-[minmax(0,1fr)_6rem] items-center gap-3 text-sm">
                            <span className="min-w-0 text-neutral-700">
                                {c.label}
                                {c.result && <span className="text-neutral-500"> · {c.result}</span>}
                            </span>
                            <span className="flex items-center gap-2" aria-label={`${c.points} of ${c.max}`}>
                                <span className="h-1.5 flex-1 overflow-hidden rounded-full bg-neutral-100">
                                    <span
                                        className="block h-full rounded-full bg-primary-400"
                                        style={{ width: `${c.max ? Math.min(100, (c.points / c.max) * 100) : 0}%` }}
                                    />
                                </span>
                                <span className="w-10 text-right text-xs text-neutral-500">
                                    {c.points}/{c.max}
                                </span>
                            </span>
                        </li>
                    ))}
                </ul>
            </div>
            {trail.top_results.length > 0 && (
                <div>
                    <p className="text-sm font-medium text-neutral-800">On Google today for “{trail.keyword}”</p>
                    <ol className="mt-1.5 space-y-1 text-sm text-neutral-700">
                        {trail.top_results.map((t, i) => (
                            <li key={i}>
                                <span className="text-neutral-500">#{t.position ?? i + 1}</span> {t.title || t.domain}
                                {t.domain && t.title ? <span className="text-neutral-500"> · {t.domain}</span> : null}
                            </li>
                        ))}
                    </ol>
                </div>
            )}
            {trail.questions.length > 0 && (
                <div>
                    <p className="text-sm font-medium text-neutral-800">Questions people ask</p>
                    <ul className="mt-1.5 list-disc space-y-0.5 pl-5 text-sm text-neutral-700">
                        {trail.questions.map((q) => (
                            <li key={q}>{q}</li>
                        ))}
                    </ul>
                </div>
            )}
        </div>
    );
};

const LIVE: Record<NonNullable<EngineRun['post_status']>, { label: string; cls: string }> = {
    published: { label: 'Published', cls: 'bg-emerald-50 text-emerald-700' },
    drafted: { label: 'Draft to review', cls: 'bg-amber-50 text-amber-700' },
    archived: { label: 'Taken down', cls: 'bg-neutral-100 text-neutral-600' },
    deleted: { label: 'Deleted', cls: 'bg-neutral-100 text-neutral-500' },
};

const RUN: Record<EngineRun['status'], { label: string; cls: string }> = {
    drafted: { label: 'Draft to review', cls: 'bg-amber-50 text-amber-700' },
    published: { label: 'Published', cls: 'bg-emerald-50 text-emerald-700' },
    skipped: { label: 'Skipped', cls: 'bg-neutral-100 text-neutral-600' },
    failed: { label: 'Failed', cls: 'bg-rose-50 text-rose-700' },
};

/** The label a run shows: its post as it is now, else what the run did. */
export const runStatus = (r: EngineRun) => (r.post_status ? LIVE[r.post_status] : RUN[r.status]);

const when = (iso: string) => {
    const d = new Date(iso);
    return Number.isNaN(d.getTime())
        ? ''
        : d.toLocaleString(undefined, { month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' });
};

interface RunRowProps {
    run: EngineRun;
    onOpenPost: (postId: string) => void;
}

export const RunRow = ({ run: r, onOpenPost }: RunRowProps) => {
    const [open, setOpen] = useState(false);
    const status = runStatus(r);
    return (
        <div className="rounded-xl border border-neutral-200 bg-white px-4 py-3">
            <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="min-w-0">
                    <p className="truncate text-sm font-medium text-neutral-800">{r.post_title || r.topic_title || 'No post'}</p>
                    <p className="text-xs text-neutral-500">
                        {when(r.at)} · {r.by === 'schedule' ? 'on schedule' : 'run now'}
                        {r.posts && r.posts > 1 ? ` · post ${r.post_no} of ${r.posts}` : ''}
                        {r.credits ? ` · ${r.credits} credits` : ''}
                        {r.traffic
                            ? ` · ${r.traffic.visitors.toLocaleString('en-IN')} readers in 30 days` +
                              (r.traffic.from_search ? ` (${r.traffic.from_search.toLocaleString('en-IN')} from search)` : '') +
                              (r.traffic.google ? ` · Google: ${r.traffic.google.clicks} clicks` : '')
                            : ''}
                        {r.reason ? ` · ${r.reason}` : ''}
                        {r.needs_review && r.post_status !== 'published' ? ' · the fact check flagged a few things' : ''}
                    </p>
                </div>
                <div className="flex items-center gap-2">
                    <span className={cn('rounded-full px-2 py-0.5 text-xs font-medium', status.cls)}>{status.label}</span>
                    {r.post_url && (
                        <a
                            href={r.post_url}
                            target="_blank"
                            rel="noreferrer"
                            className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-xs font-medium text-primary-600 hover:bg-primary-50"
                        >
                            View on website <ArrowSquareOut className="size-3.5" />
                        </a>
                    )}
                    {r.post_id && r.post_status !== 'deleted' && (
                        <MyButton buttonType="secondary" scale="small" onClick={() => onOpenPost(r.post_id as string)}>
                            Open
                        </MyButton>
                    )}
                </div>
            </div>
            {r.topic_title && (
                <div className="mt-2 border-t border-neutral-100 pt-2">
                    <button
                        type="button"
                        className="flex items-center gap-1 text-xs font-medium text-primary-600"
                        aria-expanded={open}
                        onClick={() => setOpen((v) => !v)}
                    >
                        How this topic was chosen {open ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                    </button>
                    {open && (
                        <div className="mt-3 space-y-3">
                            <p className="text-sm text-neutral-700">
                                <span className="font-medium text-neutral-800">Topic:</span> {r.topic_title}
                                {r.topic_keyword ? <span className="text-neutral-500"> · keyword “{r.topic_keyword}”</span> : null}
                            </p>
                            {r.research && <ResearchTrailView trail={r.research} />}
                            {r.why ? (
                                <TopicWhy why={r.why} />
                            ) : (
                                !r.research && (
                                    <p className="text-xs text-neutral-500">The research was not saved for this run.</p>
                                )
                            )}
                        </div>
                    )}
                </div>
            )}
        </div>
    );
};
