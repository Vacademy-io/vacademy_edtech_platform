import { useCallback, useEffect, useRef, useState } from 'react';
import { CheckCircle, CircleNotch, Circle, Lightbulb, Sparkle } from '@phosphor-icons/react';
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
import { WriteOptionsFields, EstimateLine } from './WriteOptionsFields';
import {
    DEFAULT_WRITE_OPTIONS,
    estimateWrite,
    type WriteEstimate,
    type WriteOptions,
    apiError,
    getFind,
    rejectTopic,
    startFind,
    type FindJob,
    type ContextMode,
    type FindStep,
    type FindValue,
    type FoundTopic,
} from '../../-services/blog-topics-api';

/**
 * Find topics on Blog -> New post (blog generator spec, "Suggested topics").
 *
 * One press = one research run, charged to the institute's AI credits: the
 * dialog shows each step while it runs, then ONE topic with why it beat the
 * runners-up. "Find another" runs again without the topics already shown;
 * "Not relevant" tells the researcher why (it learns from it) and finds
 * another. Closing and reopening shows the last topic again without a new run.
 */

const STEP_LABELS: Record<FindStep, string> = {
    brief: 'Understanding your institute',
    plan: 'Working out which courses make you money',
    collect: "Reading Google searches, rivals near you, forums, news and your leads' questions",
    group: 'Grouping what people ask into topics',
    measure: 'Checking search volume and who ranks today',
    rank: 'Picking the best topic for you',
};
const POLL_MS = 2000;

const money = (v: number, currency?: string | null) => {
    const cur = (currency || 'INR').toUpperCase();
    try {
        return new Intl.NumberFormat(cur === 'INR' ? 'en-IN' : undefined, {
            style: 'currency',
            currency: cur,
            maximumFractionDigits: 0,
        }).format(v);
    } catch {
        return `${cur} ${Math.round(v).toLocaleString()}`;
    }
};

const ValueBox = ({ value }: { value: FindValue }) => (
    <div className="rounded-xl border border-emerald-100 bg-emerald-50/50 p-4">
        <p className="text-xs font-medium uppercase tracking-wide text-emerald-700">Worth to you</p>
        {value.monthly != null ? (
            <>
                <p className="mt-1 text-xl font-semibold text-neutral-800">
                    About {money(value.monthly, value.currency)} a month
                </p>
                <p className="mt-0.5 text-sm text-neutral-600">
                    About {value.leads} enquiries a month for {value.course}, about {value.students}{' '}
                    of them becoming students
                </p>
            </>
        ) : (
            <p className="mt-1 text-xl font-semibold text-neutral-800">
                About {money(value.per_lead, value.currency)} per enquiry
            </p>
        )}
        <p className="mt-1 text-xs text-neutral-500">
            From your own numbers: one student{' '}
            {value.value_from === 'paid' ? 'pays' : 'is priced at'}{' '}
            {money(value.student_value, value.currency)}, and about 1 in{' '}
            {Math.round(1 / value.rate)}{' '}
            {value.rate_from === 'course'
                ? `enquiries for ${value.course}`
                : 'of all your enquiries'}{' '}
            becomes a student. Enquiry rates are estimates.
        </p>
    </div>
);

const ease = (d?: number | null) =>
    d == null ? null : d < 35 ? 'Easy' : d < 65 ? 'Medium' : 'Hard';

const Steps = ({ job }: { job: FindJob }) => {
    const current = Math.max(0, job.steps.indexOf(job.step ?? job.steps[0]!));
    return (
        <div className="py-4">
            <ul className="space-y-3">
                {job.steps.map((s, i) => (
                    <li key={s} className="flex items-center gap-3 text-sm">
                        {i < current ? (
                            <CheckCircle weight="fill" className="size-5 text-emerald-500" />
                        ) : i === current ? (
                            <CircleNotch className="size-5 animate-spin text-primary-500" />
                        ) : (
                            <Circle className="size-5 text-neutral-300" />
                        )}
                        <span className={i <= current ? 'text-neutral-800' : 'text-neutral-400'}>
                            {STEP_LABELS[s]}
                        </span>
                    </li>
                ))}
            </ul>
            <p className="mt-5 text-xs text-neutral-500">
                This takes about a minute. It uses AI credits.
            </p>
        </div>
    );
};

const Result = ({ job }: { job: FindJob }) => {
    const t = job.topic as FoundTopic;
    const why = job.why;
    const volume = t.metrics?.volume;
    const rank = ease(t.metrics?.difficulty);
    return (
        <div className="space-y-4">
            <div className="rounded-xl border border-neutral-200 bg-white p-4">
                <span className="rounded-full bg-neutral-100 px-2 py-0.5 text-xs font-medium text-neutral-600">
                    {t.blog_type_label}
                </span>
                <p className="mt-2 text-lg font-semibold text-neutral-800">{t.title}</p>
                <div className="mt-2 flex flex-wrap gap-x-5 gap-y-1 text-xs text-neutral-500">
                    <span>
                        Keyword{' '}
                        <span className="font-medium text-neutral-700">{t.primary_keyword}</span>
                    </span>
                    {volume != null && (
                        <span>
                            <span className="font-medium text-neutral-700">
                                {volume.toLocaleString()}
                            </span>{' '}
                            searches a month
                        </span>
                    )}
                    {rank && (
                        <span>
                            Ranking <span className="font-medium text-neutral-700">{rank}</span>
                        </span>
                    )}
                </div>
            </div>

            {why?.value && <ValueBox value={why.value} />}

            {why && why.reasons.length > 0 && (
                <div>
                    <p className="text-sm font-medium text-neutral-800">Why this topic</p>
                    <ul className="mt-1.5 space-y-1">
                        {why.reasons.map((r) => (
                            <li key={r} className="flex gap-2 text-sm text-neutral-700">
                                <CheckCircle
                                    weight="fill"
                                    className="mt-0.5 size-4 shrink-0 text-emerald-500"
                                />
                                {r}
                            </li>
                        ))}
                    </ul>
                </div>
            )}

            {why && (why.competing_with ?? []).length > 0 && (
                <div>
                    <p className="text-sm font-medium text-neutral-800">Competing with</p>
                    <ul className="mt-1.5 space-y-1">
                        {(why.competing_with ?? []).map((r) => (
                            <li key={r.name} className="text-sm text-neutral-700">
                                {r.name}
                                {r.rating != null && (
                                    <span className="text-neutral-500">
                                        {' '}
                                        · {r.rating}★ ({(r.reviews ?? 0).toLocaleString()} reviews)
                                    </span>
                                )}
                                {r.rank != null && (
                                    <span className="text-neutral-500">
                                        {' '}
                                        · ranks #{r.rank} for this today
                                    </span>
                                )}
                                {r.source === 'leads' && (
                                    <span className="text-neutral-500">
                                        {' '}
                                        · your leads mention them
                                    </span>
                                )}
                            </li>
                        ))}
                    </ul>
                </div>
            )}

            {why && why.versus.length > 0 && (
                <div>
                    <p className="text-sm font-medium text-neutral-800">Chosen over</p>
                    <ul className="mt-1.5 space-y-1">
                        {why.versus.map((v) => (
                            <li key={v.id} className="text-sm text-neutral-600">
                                <span className="text-neutral-800">{v.title}</span>
                                <span className="text-neutral-500"> · {v.lost_on}</span>
                            </li>
                        ))}
                    </ul>
                </div>
            )}

            {why?.context && (
                <p className="rounded-lg bg-primary-50/50 p-3 text-xs text-neutral-700">
                    <span className="font-medium text-neutral-800">From your context: </span>
                    {why.context}
                </p>
            )}

            {why?.plan && (
                <p className="rounded-lg bg-neutral-50 p-3 text-xs text-neutral-600">
                    <span className="font-medium text-neutral-700">Your growth plan: </span>
                    {why.plan}
                </p>
            )}

            {job.credits != null && job.credits > 0 && (
                <p className="text-xs text-neutral-500">Used {job.credits} AI credits.</p>
            )}
        </div>
    );
};

interface FindTopicsDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    /** Use this topic, with how to write it (length, cover, images inside). */
    onPick: (topic: FoundTopic, options: WriteOptions) => void;
    /** A context added next to Find topics: the search is about it. */
    context?: { id: string; mode: ContextMode } | null;
}

export const FindTopicsDialog = ({
    open,
    onOpenChange,
    onPick,
    context,
}: FindTopicsDialogProps) => {
    const { toast } = useToast();
    const [job, setJob] = useState<FindJob | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [shown, setShown] = useState<string[]>([]);
    const [rejecting, setRejecting] = useState(false);
    const [reason, setReason] = useState('');
    // Use this topic opens the write options (with what they will cost) before anything is written.
    const [choosing, setChoosing] = useState(false);
    const [options, setOptions] = useState<WriteOptions>(DEFAULT_WRITE_OPTIONS);
    const [estimate, setEstimate] = useState<WriteEstimate | null>(null);
    const [estimating, setEstimating] = useState(false);
    const timer = useRef<ReturnType<typeof setTimeout>>();
    const alive = useRef(true);

    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
            clearTimeout(timer.current);
        };
    }, []);

    const poll = useCallback((id: string) => {
        timer.current = setTimeout(async () => {
            try {
                const next = await getFind(id);
                if (!alive.current) return;
                setJob(next);
                if (next.status === 'running') poll(id);
            } catch (err) {
                if (alive.current)
                    setError(apiError(err).message || 'Could not check on the search.');
            }
        }, POLL_MS);
    }, []);

    const find = useCallback(
        async (exclude: string[]) => {
            clearTimeout(timer.current);
            setError(null);
            setRejecting(false);
            setReason('');
            setJob(null);
            try {
                const started = await startFind(exclude, context);
                if (!alive.current) return;
                setJob(started);
                if (started.status === 'running') poll(started.id);
            } catch (err) {
                if (alive.current) {
                    setError(
                        apiError(err).message || 'Could not start finding topics. Please try again.'
                    );
                }
            }
        },
        [poll, context]
    );

    // A different context is a different search: forget the last topic and what was shown.
    const contextKey = context ? `${context.id}:${context.mode}` : '';
    const firstContext = useRef(true);
    useEffect(() => {
        if (firstContext.current) {
            firstContext.current = false;
            return;
        }
        clearTimeout(timer.current);
        setJob(null);
        setShown([]);
        setError(null);
        setChoosing(false);
    }, [contextKey]);

    // Opening the dialog finds a topic, unless one is already on screen.
    useEffect(() => {
        if (open && !job && !error) void find(shown);
        // eslint-disable-next-line react-hooks/exhaustive-deps
    }, [open]);

    const findAnother = () => {
        setChoosing(false);
        const ids = job?.topic ? Array.from(new Set([...shown, job.topic.id])) : shown;
        setShown(ids);
        void find(ids);
    };

    const notRelevant = async () => {
        if (!job?.topic) return;
        try {
            await rejectTopic(job.topic.id, reason.trim());
            toast({
                title: 'Noted',
                description: 'Topics like this one will not be suggested again.',
            });
            findAnother();
        } catch (err) {
            toast({
                title: 'Error',
                description: apiError(err).message || 'Could not save that',
                variant: 'destructive',
            });
        }
    };

    const topicId = job?.topic?.id;
    useEffect(() => {
        if (!choosing || !topicId) return;
        let live = true;
        setEstimating(true);
        const t = setTimeout(() => {
            estimateWrite(topicId, options)
                .then((e) => live && setEstimate(e))
                .catch(() => live && setEstimate(null))
                .finally(() => live && setEstimating(false));
        }, 250);
        return () => {
            live = false;
            clearTimeout(t);
        };
    }, [choosing, topicId, options]);

    const running = !error && (!job || job.status === 'running');
    const failed =
        error || (job?.status === 'failed' ? job.error || 'Finding topics failed.' : null);
    const done = !error && job?.status === 'done';

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="flex max-h-[85vh] w-[94vw] max-w-xl flex-col gap-4 overflow-hidden">
                <DialogHeader>
                    <DialogTitle className="flex items-center gap-2">
                        <Lightbulb className="size-5 text-primary-500" /> Find a topic
                    </DialogTitle>
                    <DialogDescription>
                        The topic your future learners are searching for now that is most likely to
                        bring enquiries.
                    </DialogDescription>
                </DialogHeader>

                <div className="min-h-0 flex-1 overflow-y-auto pr-1">
                    {running && job && <Steps job={job} />}
                    {running && !job && (
                        <p className="py-10 text-center text-sm text-neutral-500">Starting…</p>
                    )}
                    {failed && (
                        <div className="rounded-xl border border-dashed border-neutral-300 bg-white px-6 py-10 text-center">
                            <p className="text-sm font-medium text-neutral-700">{failed}</p>
                        </div>
                    )}
                    {done && !job?.topic && (
                        <div className="rounded-xl border border-dashed border-neutral-300 bg-white px-6 py-10 text-center">
                            <p className="text-sm font-medium text-neutral-700">
                                {job?.shown ? 'No new topic this time' : 'No topic found this time'}
                            </p>
                            <p className="mt-1 text-xs text-neutral-500">
                                {job?.shown
                                    ? 'Everything found was already shown to you. Try again later.'
                                    : 'Search results refresh once a day. Try again tomorrow, or add more context.'}
                            </p>
                        </div>
                    )}
                    {done && job?.topic && !choosing && <Result job={job} />}
                    {done && job?.topic && choosing && (
                        <div className="space-y-4">
                            <div>
                                <p className="text-xs font-medium uppercase tracking-wide text-neutral-500">
                                    How to write it
                                </p>
                                <p className="mt-1 font-semibold text-neutral-800">
                                    {job.topic.title}
                                </p>
                            </div>
                            <WriteOptionsFields
                                value={options}
                                onChange={setOptions}
                                idPrefix="use-topic"
                            />
                            <EstimateLine estimate={estimate} loading={estimating} />
                        </div>
                    )}

                    {done && job?.topic && rejecting && (
                        <div className="mt-4 space-y-2 border-t border-neutral-100 pt-4">
                            <Textarea
                                value={reason}
                                onChange={(e) => setReason(e.target.value)}
                                placeholder="Why doesn't it fit? e.g. We don't teach this subject"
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
                                    disable={reason.trim().length < 3}
                                    onClick={notRelevant}
                                >
                                    Save and find another
                                </MyButton>
                            </div>
                        </div>
                    )}
                </div>

                {!running && (
                    <div className="flex flex-wrap items-center justify-between gap-2 border-t border-neutral-100 pt-3">
                        {done && job?.topic && choosing ? (
                            <button
                                type="button"
                                onClick={() => setChoosing(false)}
                                className="text-sm text-neutral-500 hover:text-neutral-700 hover:underline"
                            >
                                Back
                            </button>
                        ) : done && job?.topic && !rejecting ? (
                            <button
                                type="button"
                                onClick={() => setRejecting(true)}
                                className="text-sm text-neutral-500 hover:text-neutral-700 hover:underline"
                            >
                                Not relevant
                            </button>
                        ) : (
                            <span />
                        )}
                        {done && job?.topic && choosing ? (
                            <MyButton
                                buttonType="primary"
                                scale="medium"
                                disable={
                                    estimate?.balance != null &&
                                    estimate.balance < estimate.total_credits
                                }
                                onClick={() => {
                                    onPick(job.topic as FoundTopic, {
                                        ...options,
                                        context_id: context?.id ?? null,
                                    });
                                    setChoosing(false);
                                    onOpenChange(false);
                                }}
                            >
                                Write the post
                            </MyButton>
                        ) : (
                            <div className="flex gap-2">
                                <MyButton
                                    buttonType="secondary"
                                    scale="medium"
                                    onClick={findAnother}
                                >
                                    <Sparkle className="size-4" />{' '}
                                    {failed ? 'Try again' : 'Find another'}
                                </MyButton>
                                {done && job?.topic && (
                                    <MyButton
                                        buttonType="primary"
                                        scale="medium"
                                        onClick={() => setChoosing(true)}
                                    >
                                        Use this topic
                                    </MyButton>
                                )}
                            </div>
                        )}
                    </div>
                )}
            </DialogContent>
        </Dialog>
    );
};
