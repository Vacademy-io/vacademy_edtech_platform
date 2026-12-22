import { useEffect, useState } from 'react';
import { ArrowSquareOut, CaretDown, CaretUp, CheckCircle, Circle, CircleNotch } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import type { EngineRun } from '../../-services/blog-topics-api';
import { TopicWhy } from './TopicWhy';

/**
 * Blog engine page: the progress of the post being written now, and each past
 * run with its post as it is now (published later, taken down, deleted) and
 * why its topic was picked.
 */

const STEP_LABEL: Record<string, string> = {
    find: 'Starting',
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
};

/** The steps a person sees: the engine's own "find" start and an unused context step are left out. */
export const visibleSteps = (steps: string[], hasContext: boolean, isWebsite: boolean) =>
    steps.filter((s) => s !== 'find' && (s !== 'context' || hasContext) && (s !== 'plan' || !isWebsite));

const elapsed = (since?: string | null, now = Date.now()) => {
    if (!since) return null;
    const t = new Date(since).getTime();
    if (Number.isNaN(t)) return null;
    const secs = Math.max(0, Math.round((now - t) / 1000));
    return secs < 60 ? `${secs}s` : `${Math.floor(secs / 60)} min ${secs % 60}s`;
};

interface RunProgressProps {
    steps: string[];
    current: string | null;
    since?: string | null;
    hasContext: boolean;
    isWebsite: boolean;
}

export const RunProgress = ({ steps, current, since, hasContext, isWebsite }: RunProgressProps) => {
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
                <p className="text-sm font-semibold text-neutral-800">Writing a post now</p>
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
                        {r.credits ? ` · ${r.credits} credits` : ''}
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
                        Why this topic {open ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                    </button>
                    {open && (
                        <div className="mt-3 space-y-3">
                            <p className="text-sm text-neutral-700">
                                <span className="font-medium text-neutral-800">Topic:</span> {r.topic_title}
                                {r.topic_keyword ? <span className="text-neutral-500"> · keyword “{r.topic_keyword}”</span> : null}
                            </p>
                            {r.why ? (
                                <TopicWhy why={r.why} />
                            ) : (
                                <p className="text-xs text-neutral-500">The reasons were not saved for this run.</p>
                            )}
                        </div>
                    )}
                </div>
            )}
        </div>
    );
};
