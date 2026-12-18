import { useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import {
    ArrowClockwise,
    CaretDown,
    CaretUp,
    Lightbulb,
    PencilSimple,
    X,
} from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { Textarea } from '@/components/ui/textarea';
import { useToast } from '@/hooks/use-toast';
import {
    AlertDialog,
    AlertDialogAction,
    AlertDialogCancel,
    AlertDialogContent,
    AlertDialogDescription,
    AlertDialogFooter,
    AlertDialogHeader,
    AlertDialogTitle,
} from '@/components/ui/alert-dialog';
import { useCataloguePermissions } from '../../-hooks/use-catalogue-permissions';
import {
    createTopicAgent,
    getTopicAgent,
    isNotAvailable,
    listTopicSuggestions,
    rejectTopic,
    runTopicAgent,
    type BlogTopicSuggestion,
} from '../../-services/blog-topics-api';
import type { BlogDraftPrefill } from '../../-stores/blog-manager-store';

/**
 * Website Builder → Blog → Topics: what the institute's future learners search
 * for, ranked by the blog topic researcher (ai_service /blog-topics/v1).
 *
 * Each suggestion carries the Create blog form's fields (`form`). "Write post"
 * opens the editor with the title, category, layout and target keyword filled
 * in; the topic leaves the list once that draft is saved. An update topic
 * opens the existing post instead. "Reject" asks for a reason, which the AI
 * reads next time.
 */

const SOURCE_LABELS: Record<string, string> = {
    autocomplete: 'Google suggestions',
    paa: 'People also ask',
    related: 'Related searches',
    forum: 'Forums',
    news: 'News',
    competitor: 'Competitor posts',
    call: 'Sales calls',
    chat: 'Website chat',
    ai_answer: 'AI answers',
    planner: 'Keyword Planner',
};

const LENGTH_LABELS: Record<string, string> = {
    SHORT: 'Short (about 800 words)',
    STANDARD: 'Standard (about 1,500 words)',
    LONG: 'Long guide (2,500+ words)',
};

const formatNumber = (n: number | null | undefined) => (n == null ? '—' : n.toLocaleString());

const formatDate = (iso?: string | null) => {
    if (!iso) return null;
    const d = new Date(iso);
    return Number.isNaN(d.getTime())
        ? null
        : d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
};

const difficultyLabel = (d: number | null) => {
    if (d == null) return '—';
    if (d < 35) return `Easy (${d})`;
    if (d < 65) return `Medium (${d})`;
    return `Hard (${d})`;
};

const errorMessage = (err: unknown, fallback: string) =>
    (err as { response?: { data?: { detail?: { message?: string } } } })?.response?.data?.detail
        ?.message || fallback;

const Detail = ({ label, children }: { label: string; children: ReactNode }) => (
    <div>
        <dt className="text-xs font-medium text-neutral-500">{label}</dt>
        <dd className="mt-0.5 whitespace-pre-line text-sm text-neutral-700">{children}</dd>
    </div>
);

const TopicCard = ({
    topic,
    canWrite,
    onWrite,
    onReject,
}: {
    topic: BlogTopicSuggestion;
    canWrite: boolean;
    onWrite: (t: BlogTopicSuggestion) => void;
    onReject: (t: BlogTopicSuggestion) => void;
}) => {
    const [expanded, setExpanded] = useState(false);
    const f = topic.form;
    const sources = Object.entries(topic.sources || {}).sort((a, b) => b[1] - a[1]);
    return (
        <div className="rounded-xl border border-neutral-200 bg-white px-5 py-4">
            <div className="flex items-start gap-4">
                <div className="flex size-12 shrink-0 flex-col items-center justify-center rounded-lg bg-primary-50 text-primary-500">
                    <span className="text-base font-semibold leading-none">
                        {Math.round(topic.score ?? 0)}
                    </span>
                    <span className="mt-0.5 text-[10px] uppercase tracking-wide">score</span>
                </div>
                <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-xs font-medium text-neutral-600">
                            {topic.blog_type_label}
                        </span>
                        {topic.kind === 'REFRESH' && (
                            <span className="rounded-full bg-amber-50 px-2 py-0.5 text-xs font-medium text-amber-700">
                                Update existing post
                            </span>
                        )}
                        {topic.expires_at && (
                            <span className="rounded-full bg-rose-50 px-2 py-0.5 text-xs font-medium text-rose-700">
                                Trending until {formatDate(topic.expires_at)}
                            </span>
                        )}
                    </div>
                    <p className="mt-1.5 font-medium text-neutral-800">{topic.title}</p>
                    {topic.why_now && (
                        <p className="mt-1 text-sm text-neutral-500">{topic.why_now}</p>
                    )}
                    <div className="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-xs text-neutral-500">
                        <span>
                            Keyword{' '}
                            <span className="font-medium text-neutral-700">
                                {topic.target_keyword}
                            </span>
                        </span>
                        <span>
                            Searches a month{' '}
                            <span className="font-medium text-neutral-700">
                                {formatNumber(topic.monthly_searches)}
                            </span>
                        </span>
                        <span>
                            Ranking{' '}
                            <span className="font-medium text-neutral-700">
                                {difficultyLabel(topic.difficulty)}
                            </span>
                        </span>
                        {topic.own_rank != null && (
                            <span>
                                You rank{' '}
                                <span className="font-medium text-neutral-700">
                                    #{topic.own_rank}
                                </span>
                            </span>
                        )}
                    </div>
                </div>
                <div className="flex shrink-0 items-center gap-2">
                    {canWrite && (
                        <MyButton buttonType="primary" scale="small" onClick={() => onWrite(topic)}>
                            <PencilSimple className="size-4" />{' '}
                            {topic.kind === 'REFRESH' ? 'Update post' : 'Write post'}
                        </MyButton>
                    )}
                    {canWrite && (
                        <button
                            type="button"
                            aria-label="Reject topic"
                            onClick={() => onReject(topic)}
                            className="rounded-md p-1.5 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-600"
                        >
                            <X className="size-4" />
                        </button>
                    )}
                </div>
            </div>

            <button
                type="button"
                onClick={() => setExpanded((e) => !e)}
                className="mt-3 flex items-center gap-1 text-xs font-medium text-primary-500 hover:underline"
            >
                {expanded ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                {expanded ? 'Hide details' : 'Why this topic, and what to write'}
            </button>

            {expanded && (
                <dl className="mt-3 grid gap-4 border-t border-neutral-100 pt-3 sm:grid-cols-2">
                    {sources.length > 0 && (
                        <Detail label="Seen in">
                            {sources.map(([s, n]) => `${SOURCE_LABELS[s] || s} (${n})`).join(', ')}
                        </Detail>
                    )}
                    {f.audience && <Detail label="Audience">{f.audience}</Detail>}
                    {f.competitors.length > 0 && (
                        <Detail label="Cover">{f.competitors.join(', ')}</Detail>
                    )}
                    <Detail label="Length">{LENGTH_LABELS[f.length] || f.length}</Detail>
                    {f.angle && (
                        <div className="sm:col-span-2">
                            <Detail label="Angle">{f.angle}</Detail>
                        </div>
                    )}
                    {f.sources.length > 0 && (
                        <div className="sm:col-span-2">
                            <dt className="text-xs font-medium text-neutral-500">
                                Sources to start from
                            </dt>
                            <dd className="mt-0.5 space-y-0.5">
                                {f.sources.map((s) => (
                                    <a
                                        key={s.url}
                                        href={s.url}
                                        target="_blank"
                                        rel="noopener noreferrer nofollow"
                                        className="block truncate text-sm text-primary-500 hover:underline"
                                    >
                                        {s.title || s.url}
                                    </a>
                                ))}
                            </dd>
                        </div>
                    )}
                </dl>
            )}
        </div>
    );
};

const Empty = ({ title, body, action }: { title: string; body: string; action?: ReactNode }) => (
    <div className="rounded-xl border border-dashed border-neutral-300 bg-white px-6 py-14 text-center">
        <Lightbulb className="mx-auto size-8 text-neutral-300" />
        <p className="mt-2 text-sm font-medium text-neutral-700">{title}</p>
        <p className="mx-auto mt-1 max-w-md text-xs text-neutral-500">{body}</p>
        {action && <div className="mt-4">{action}</div>}
    </div>
);

interface BlogTopicsPanelProps {
    /** Opens the editor: 'new' with a prefill, or an existing post to update. */
    onOpenPost: (postId: string, prefill?: BlogDraftPrefill | null) => void;
}

export const BlogTopicsPanel = ({ onOpenPost }: BlogTopicsPanelProps) => {
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const { canWrite } = useCataloguePermissions();
    const [kind, setKind] = useState<'ALL' | 'NEW' | 'REFRESH'>('ALL');
    const [rejectTarget, setRejectTarget] = useState<BlogTopicSuggestion | null>(null);
    const [reason, setReason] = useState('');

    const agentQuery = useQuery({
        queryKey: ['blog-topics-agent'],
        queryFn: getTopicAgent,
        retry: (count, err) => !isNotAvailable(err) && count < 2,
    });
    const agent = agentQuery.data?.agent ?? null;

    const suggestionsQuery = useQuery({
        queryKey: ['blog-topics-suggestions', kind],
        queryFn: () => listTopicSuggestions(kind === 'ALL' ? undefined : kind),
        enabled: !!agent,
        placeholderData: (prev) => prev,
    });

    const invalidate = () => {
        queryClient.invalidateQueries({ queryKey: ['blog-topics-agent'] });
        queryClient.invalidateQueries({ queryKey: ['blog-topics-suggestions'] });
    };

    const setupMutation = useMutation({
        mutationFn: createTopicAgent,
        onSuccess: () => {
            toast({
                title: 'Topic research started',
                description: 'The first topics appear within an hour.',
            });
            invalidate();
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: errorMessage(err, 'Could not start topic research'),
                variant: 'destructive',
            }),
    });

    const runMutation = useMutation({
        mutationFn: runTopicAgent,
        onSuccess: () =>
            toast({
                title: 'Research queued',
                description: 'New topics appear within the next few minutes.',
            }),
        onError: (err) =>
            toast({
                title: 'Error',
                description: errorMessage(err, 'Could not run the research'),
                variant: 'destructive',
            }),
    });

    const rejectMutation = useMutation({
        mutationFn: ({ id, why }: { id: string; why: string }) => rejectTopic(id, why),
        onSuccess: () => {
            toast({
                title: 'Topic rejected',
                description: 'Topics like this one will not be suggested again.',
            });
            setRejectTarget(null);
            setReason('');
            invalidate();
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: errorMessage(err, 'Could not reject the topic'),
                variant: 'destructive',
            }),
    });

    const write = (t: BlogTopicSuggestion) => {
        const f = t.form;
        if (f.refresh_post_id) {
            onOpenPost(f.refresh_post_id);
            return;
        }
        onOpenPost('new', {
            title: f.title,
            category: f.category,
            template: f.layout,
            tags: [f.target_keyword],
            topicId: t.id,
        });
    };

    if (agentQuery.isLoading) {
        return <div className="p-6 text-sm text-neutral-500">Loading topics…</div>;
    }
    if (agentQuery.isError) {
        return (
            <div className="p-6 lg:p-8">
                {isNotAvailable(agentQuery.error) ? (
                    <Empty
                        title="Topic research is not switched on"
                        body="Ask Vacademy to switch on the blog topic researcher for your institute."
                    />
                ) : (
                    <Empty
                        title="Topics could not be loaded"
                        body="Please try again in a moment."
                    />
                )}
            </div>
        );
    }

    if (!agent) {
        return (
            <div className="p-6 lg:p-8">
                <Empty
                    title="Find out what your learners search for"
                    body="The researcher reads Google searches, forums, news, competitors' blogs and the questions your leads ask, then suggests blog topics ranked by how likely they are to bring enquiries."
                    action={
                        canWrite && (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={setupMutation.isPending}
                                onClick={() => setupMutation.mutate()}
                            >
                                Start topic research
                            </MyButton>
                        )
                    }
                />
            </div>
        );
    }

    const suggestions = suggestionsQuery.data?.suggestions ?? [];
    const lastSweep = formatDate(agent.last_daily_sweep);

    return (
        <div className="animate-fadeIn flex flex-col gap-6 p-6 lg:p-8">
            <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
                <div>
                    <h1 className="text-xl font-semibold text-neutral-800">Suggested topics</h1>
                    <p className="mt-0.5 text-sm text-neutral-500">
                        Ranked by buyer intent, searches, how easy they are to rank for and how fast
                        they are rising.{lastSweep ? ` Updated ${lastSweep}.` : ''}
                        {agent.status === 'PAUSED' ? ' Research is paused.' : ''}
                    </p>
                </div>
                {canWrite && agent.status === 'ACTIVE' && (
                    <MyButton
                        buttonType="secondary"
                        scale="medium"
                        disable={runMutation.isPending}
                        onClick={() => runMutation.mutate()}
                    >
                        <ArrowClockwise className="size-4" /> Refresh now
                    </MyButton>
                )}
            </div>

            <div className="flex flex-wrap gap-1 self-start rounded-lg border border-neutral-200 bg-white p-1">
                {(
                    [
                        { key: 'ALL', label: 'All' },
                        { key: 'NEW', label: 'New posts' },
                        { key: 'REFRESH', label: 'Updates' },
                    ] as const
                ).map((k) => (
                    <button
                        key={k.key}
                        type="button"
                        onClick={() => setKind(k.key)}
                        className={`rounded-md px-3 py-1.5 text-xs font-medium transition ${
                            kind === k.key
                                ? 'bg-primary-500 text-white'
                                : 'text-neutral-600 hover:bg-neutral-100'
                        }`}
                    >
                        {k.label}
                    </button>
                ))}
            </div>

            {suggestionsQuery.isLoading ? (
                <div className="text-sm text-neutral-500">Loading topics…</div>
            ) : suggestions.length === 0 ? (
                <Empty
                    title="No topics yet"
                    body="The researcher runs every night and every few hours for news. The first topics appear within an hour of starting."
                />
            ) : (
                <div className={`space-y-3 ${suggestionsQuery.isFetching ? 'opacity-70' : ''}`}>
                    {suggestions.map((t) => (
                        <TopicCard
                            key={t.id}
                            topic={t}
                            canWrite={canWrite}
                            onWrite={write}
                            onReject={(x) => {
                                setRejectTarget(x);
                                setReason('');
                            }}
                        />
                    ))}
                </div>
            )}

            <AlertDialog open={!!rejectTarget} onOpenChange={(o) => !o && setRejectTarget(null)}>
                <AlertDialogContent>
                    <AlertDialogHeader>
                        <AlertDialogTitle>Reject this topic?</AlertDialogTitle>
                        <AlertDialogDescription>
                            Say why in one line. The researcher reads it and stops suggesting topics
                            like “{rejectTarget?.title}”.
                        </AlertDialogDescription>
                    </AlertDialogHeader>
                    <Textarea
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                        placeholder="e.g. We don't teach this subject"
                        maxLength={500}
                        rows={3}
                    />
                    <AlertDialogFooter>
                        <AlertDialogCancel>Cancel</AlertDialogCancel>
                        <AlertDialogAction
                            disabled={reason.trim().length < 3 || rejectMutation.isPending}
                            onClick={(e) => {
                                e.preventDefault();
                                if (rejectTarget)
                                    rejectMutation.mutate({
                                        id: rejectTarget.id,
                                        why: reason.trim(),
                                    });
                            }}
                        >
                            Reject
                        </AlertDialogAction>
                    </AlertDialogFooter>
                </AlertDialogContent>
            </AlertDialog>
        </div>
    );
};
