import { useState, type ReactNode } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { CaretDown, CaretUp, Lightbulb, X } from '@phosphor-icons/react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { Textarea } from '@/components/ui/textarea';
import { useToast } from '@/hooks/use-toast';
import { useCataloguePermissions } from '../../-hooks/use-catalogue-permissions';
import {
    createTopicAgent,
    getTopicAgent,
    listTopicSuggestions,
    rejectTopic,
    type BlogTopicSuggestion,
} from '../../-services/blog-topics-api';

/**
 * "Find topics" on the New post form (blog generator spec, "Suggested topics"):
 * 10–20 topic ideas from the blog topic researcher, each with its blog type,
 * target keyword and why it is timely. Picking one fills the form. A topic that
 * does not fit can be rejected with a one-line reason the researcher learns from.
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

const formatDate = (iso?: string | null) => {
    if (!iso) return null;
    const d = new Date(iso);
    return Number.isNaN(d.getTime())
        ? null
        : d.toLocaleDateString(undefined, { month: 'short', day: 'numeric' });
};

const difficultyLabel = (d: number | null) => {
    if (d == null) return '—';
    if (d < 35) return 'Easy';
    if (d < 65) return 'Medium';
    return 'Hard';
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

const Empty = ({ title, body, action }: { title: string; body: string; action?: ReactNode }) => (
    <div className="rounded-xl border border-dashed border-neutral-300 bg-white px-6 py-12 text-center">
        <Lightbulb className="mx-auto size-8 text-neutral-300" />
        <p className="mt-2 text-sm font-medium text-neutral-700">{title}</p>
        <p className="mx-auto mt-1 max-w-md text-xs text-neutral-500">{body}</p>
        {action && <div className="mt-4">{action}</div>}
    </div>
);

const TopicRow = ({
    topic,
    canWrite,
    onPick,
    onRejected,
}: {
    topic: BlogTopicSuggestion;
    canWrite: boolean;
    onPick: (t: BlogTopicSuggestion) => void;
    onRejected: () => void;
}) => {
    const { toast } = useToast();
    const [expanded, setExpanded] = useState(false);
    const [rejecting, setRejecting] = useState(false);
    const [reason, setReason] = useState('');
    const f = topic.form;
    const sources = Object.entries(topic.sources || {}).sort((a, b) => b[1] - a[1]);

    const reject = useMutation({
        mutationFn: () => rejectTopic(topic.id, reason.trim()),
        onSuccess: () => {
            toast({
                title: 'Topic removed',
                description: 'Topics like this one will not be suggested again.',
            });
            onRejected();
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: errorMessage(err, 'Could not remove the topic'),
                variant: 'destructive',
            }),
    });

    return (
        <div className="rounded-xl border border-neutral-200 bg-white px-4 py-3">
            <div className="flex items-start gap-3">
                <div className="min-w-0 flex-1">
                    <div className="flex flex-wrap items-center gap-2">
                        <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-xs font-medium text-neutral-600">
                            {topic.blog_type_label}
                        </span>
                        {topic.expires_at && (
                            <span className="rounded-full bg-rose-50 px-2 py-0.5 text-xs font-medium text-rose-700">
                                Trending until {formatDate(topic.expires_at)}
                            </span>
                        )}
                    </div>
                    <p className="mt-1.5 font-medium text-neutral-800">{topic.title}</p>
                    {topic.why_now && (
                        <p className="mt-0.5 text-sm text-neutral-500">{topic.why_now}</p>
                    )}
                    <div className="mt-1.5 flex flex-wrap gap-x-4 gap-y-1 text-xs text-neutral-500">
                        <span>
                            Keyword{' '}
                            <span className="font-medium text-neutral-700">
                                {topic.target_keyword}
                            </span>
                        </span>
                        {topic.monthly_searches != null && (
                            <span>
                                <span className="font-medium text-neutral-700">
                                    {topic.monthly_searches.toLocaleString()}
                                </span>{' '}
                                searches a month
                            </span>
                        )}
                        <span>
                            Ranking{' '}
                            <span className="font-medium text-neutral-700">
                                {difficultyLabel(topic.difficulty)}
                            </span>
                        </span>
                    </div>
                </div>
                <div className="flex shrink-0 items-center gap-1">
                    <MyButton buttonType="primary" scale="small" onClick={() => onPick(topic)}>
                        Use topic
                    </MyButton>
                    {canWrite && (
                        <button
                            type="button"
                            aria-label="Not relevant"
                            title="Not relevant"
                            onClick={() => setRejecting((r) => !r)}
                            className="rounded-md p-1.5 text-neutral-400 hover:bg-neutral-100 hover:text-neutral-600"
                        >
                            <X className="size-4" />
                        </button>
                    )}
                </div>
            </div>

            {rejecting && (
                <div className="mt-3 flex flex-col gap-2 border-t border-neutral-100 pt-3">
                    <Textarea
                        value={reason}
                        onChange={(e) => setReason(e.target.value)}
                        placeholder="Why doesn't this fit? e.g. We don't teach this subject"
                        maxLength={500}
                        rows={2}
                    />
                    <div className="flex justify-end gap-2">
                        <MyButton
                            buttonType="secondary"
                            scale="small"
                            onClick={() => setRejecting(false)}
                        >
                            Cancel
                        </MyButton>
                        <MyButton
                            buttonType="primary"
                            scale="small"
                            disable={reason.trim().length < 3 || reject.isPending}
                            onClick={() => reject.mutate()}
                        >
                            Remove topic
                        </MyButton>
                    </div>
                </div>
            )}

            <button
                type="button"
                onClick={() => setExpanded((e) => !e)}
                className="mt-2 flex items-center gap-1 text-xs font-medium text-primary-500 hover:underline"
            >
                {expanded ? <CaretUp className="size-3" /> : <CaretDown className="size-3" />}
                {expanded ? 'Hide details' : 'Details'}
            </button>
            {expanded && (
                <dl className="mt-2 grid gap-3 sm:grid-cols-2">
                    {sources.length > 0 && (
                        <Detail label="Seen in">
                            {sources.map(([s, n]) => `${SOURCE_LABELS[s] || s} (${n})`).join(', ')}
                        </Detail>
                    )}
                    {f.audience && <Detail label="Audience">{f.audience}</Detail>}
                    {f.competitors.length > 0 && (
                        <Detail label="Cover">{f.competitors.join(', ')}</Detail>
                    )}
                    {f.angle && (
                        <div className="sm:col-span-2">
                            <Detail label="Angle">{f.angle}</Detail>
                        </div>
                    )}
                </dl>
            )}
        </div>
    );
};

interface FindTopicsDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onPick: (topic: BlogTopicSuggestion) => void;
}

export const FindTopicsDialog = ({ open, onOpenChange, onPick }: FindTopicsDialogProps) => {
    const { toast } = useToast();
    const queryClient = useQueryClient();
    const { canWrite } = useCataloguePermissions();

    const agentQuery = useQuery({
        queryKey: ['blog-topics-agent'],
        queryFn: getTopicAgent,
        enabled: open,
        retry: false,
    });
    const agent = agentQuery.data?.agent ?? null;

    // New posts only: a topic an existing post already covers is an update, not a new post.
    const suggestionsQuery = useQuery({
        queryKey: ['blog-topics-suggestions', 'NEW'],
        queryFn: () => listTopicSuggestions('NEW'),
        enabled: open && !!agent,
    });

    const refresh = () => {
        queryClient.invalidateQueries({ queryKey: ['blog-topics-agent'] });
        queryClient.invalidateQueries({ queryKey: ['blog-topics-suggestions'] });
    };

    const setup = useMutation({
        mutationFn: createTopicAgent,
        onSuccess: () => {
            toast({
                title: 'Finding topics',
                description: 'The first topics appear within an hour.',
            });
            refresh();
        },
        onError: (err) =>
            toast({
                title: 'Error',
                description: errorMessage(err, 'Could not start finding topics'),
                variant: 'destructive',
            }),
    });

    const suggestions = suggestionsQuery.data?.suggestions ?? [];
    const updated = formatDate(agent?.last_daily_sweep);

    let body: ReactNode;
    if (agentQuery.isLoading || (agent && suggestionsQuery.isLoading)) {
        body = <p className="py-10 text-center text-sm text-neutral-500">Finding topics…</p>;
    } else if (agentQuery.isError || suggestionsQuery.isError) {
        body = <Empty title="Topics could not be loaded" body="Please try again in a moment." />;
    } else if (!agent) {
        body = (
            <Empty
                title="Find out what your learners search for"
                body="Topics come from Google searches, forums, news, competitors' blogs and the questions your leads ask, ranked by how likely they are to bring enquiries. They refresh every day."
                action={
                    canWrite && (
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={setup.isPending}
                            onClick={() => setup.mutate()}
                        >
                            Start finding topics
                        </MyButton>
                    )
                }
            />
        );
    } else if (suggestions.length === 0) {
        body = (
            <Empty
                title="No topics yet"
                body="Topics are being researched. The first ones appear within an hour, then refresh every day."
            />
        );
    } else {
        body = (
            <div className="space-y-2">
                {suggestions.map((t) => (
                    <TopicRow
                        key={t.id}
                        topic={t}
                        canWrite={canWrite}
                        onPick={(x) => {
                            onPick(x);
                            onOpenChange(false);
                        }}
                        onRejected={refresh}
                    />
                ))}
            </div>
        );
    }

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="flex max-h-[85vh] w-[94vw] max-w-3xl flex-col gap-4 overflow-hidden">
                <DialogHeader>
                    <DialogTitle>Suggested topics</DialogTitle>
                    <DialogDescription>
                        What your future learners are searching for now, best first.
                        {updated ? ` Updated ${updated}.` : ''}
                    </DialogDescription>
                </DialogHeader>
                <div className="min-h-0 flex-1 overflow-y-auto pr-1">{body}</div>
            </DialogContent>
        </Dialog>
    );
};
