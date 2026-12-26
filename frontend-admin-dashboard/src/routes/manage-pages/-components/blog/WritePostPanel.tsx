import { useEffect, useRef, useState } from 'react';
import { CheckCircle, Circle, CircleNotch, PencilLine } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import {
    apiError,
    getWrite,
    startWrite,
    type WriteJob,
    type WriteOptions,
    type WriteStep,
    type WrittenPost,
} from '../../-services/blog-topics-api';

/**
 * "Use this topic" on New post: the AI writes the article (research, outline,
 * draft, fact check, SEO) while this panel shows each step, then hands the
 * post's fields to the editor. Nothing is saved until the person presses
 * Save draft or Publish. It uses AI credits.
 */

const STEP_LABELS: Record<WriteStep, string> = {
    research: 'Reading the top Google results and your rivals’ pages',
    outline: 'Planning the post around what they miss',
    write: 'Writing it in your institute’s voice',
    check: 'Checking every claim against the sources',
    images: 'Adding the cover and images',
    seo: 'Adding the SEO title, FAQ, links and sources',
};
const POLL_MS = 2500;

interface WritePostPanelProps {
    topicId: string;
    topicTitle: string;
    /** Length and images, chosen before writing; the defaults when not given. */
    options?: WriteOptions;
    onDone: (post: WrittenPost, credits: number | null) => void;
    onCancel: () => void;
}

export const WritePostPanel = ({
    topicId,
    topicTitle,
    options,
    onDone,
    onCancel,
}: WritePostPanelProps) => {
    const [job, setJob] = useState<WriteJob | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [attempt, setAttempt] = useState(0);
    const timer = useRef<ReturnType<typeof setTimeout>>();
    const doneRef = useRef(onDone);
    doneRef.current = onDone;

    useEffect(() => {
        let alive = true;
        const poll = (id: string) => {
            timer.current = setTimeout(async () => {
                try {
                    const next = await getWrite(id);
                    if (!alive) return;
                    setJob(next);
                    if (next.status === 'running') poll(id);
                    else if (next.status === 'done' && next.post)
                        doneRef.current(next.post, next.credits);
                } catch (err) {
                    if (alive)
                        setError(
                            apiError(err).message || 'Could not check on the post being written.'
                        );
                }
            }, POLL_MS);
        };
        setJob(null);
        setError(null);
        startWrite(topicId, options)
            .then((started) => {
                if (!alive) return;
                setJob(started);
                if (started.status === 'running') poll(started.id);
                else if (started.status === 'done' && started.post)
                    doneRef.current(started.post, started.credits);
            })
            .catch((err) => {
                if (alive)
                    setError(apiError(err).message || 'Could not start writing. Please try again.');
            });
        return () => {
            alive = false;
            clearTimeout(timer.current);
        };
        // eslint-disable-next-line react-hooks/exhaustive-deps -- options are fixed once writing starts
    }, [topicId, attempt]);

    const failed = error || (job?.status === 'failed' ? job.error || 'Writing failed.' : null);
    const steps = job?.steps ?? (Object.keys(STEP_LABELS) as WriteStep[]);
    const current = job?.step ? steps.indexOf(job.step) : 0;

    return (
        <div className="rounded-xl border border-primary-100 bg-white p-5">
            <div className="flex items-center gap-2">
                <PencilLine className="size-5 text-primary-500" />
                <p className="font-medium text-neutral-800">Writing: {topicTitle}</p>
            </div>
            {failed ? (
                <div className="mt-4 space-y-3">
                    <p className="text-sm text-neutral-700">{failed}</p>
                    <div className="flex gap-2">
                        <MyButton
                            buttonType="primary"
                            scale="small"
                            onClick={() => setAttempt((a) => a + 1)}
                        >
                            Try again
                        </MyButton>
                        <MyButton buttonType="secondary" scale="small" onClick={onCancel}>
                            Write it myself
                        </MyButton>
                    </div>
                </div>
            ) : (
                <>
                    <ul className="mt-4 space-y-2.5">
                        {steps.map((s, i) => (
                            <li key={s} className="flex items-center gap-3 text-sm">
                                {i < current ? (
                                    <CheckCircle
                                        weight="fill"
                                        className="size-5 text-emerald-500"
                                    />
                                ) : i === current ? (
                                    <CircleNotch className="size-5 animate-spin text-primary-500" />
                                ) : (
                                    <Circle className="size-5 text-neutral-300" />
                                )}
                                <span
                                    className={
                                        i <= current ? 'text-neutral-800' : 'text-neutral-400'
                                    }
                                >
                                    {STEP_LABELS[s]}
                                </span>
                            </li>
                        ))}
                    </ul>
                    <p className="mt-4 text-xs text-neutral-500">
                        This takes 1–2 minutes and uses AI credits. The post opens here as a draft
                        for you to check; nothing is published.
                    </p>
                </>
            )}
        </div>
    );
};
