import { useEffect, useRef, useState } from 'react';
import { CircleNotch } from '@phosphor-icons/react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import {
    ContextModePicker,
    ContextSourcesEditor,
    kbBase,
    MAX_CONTEXT_SOURCES as MAX,
} from './ContextSourcesEditor';
import {
    apiError,
    estimateContext,
    getContext,
    startContext,
    type ContextEstimate,
    type ContextJob,
    type ContextMode,
    type ContextSourceIn,
} from '../../-services/blog-topics-api';

/**
 * "+ Add context" next to Find topics: material the topics (and the writing)
 * should be about, not only the institute's courses — a web page, a PDF or
 * text file, a YouTube video, a video or audio recording, a Knowledge Base
 * item, or a note. It is read (PDFs, captions, transcripts) and summarised
 * once, for AI credits shown before reading; the summary can be saved to the
 * Knowledge Base.
 */

export interface ChosenContext {
    id: string;
    mode: ContextMode;
    summary: string;
    count: number;
}

const POLL_MS = 2500;

interface AddContextDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onDone: (ctx: ChosenContext) => void;
}

export const AddContextDialog = ({ open, onOpenChange, onDone }: AddContextDialogProps) => {
    const [sources, setSources] = useState<ContextSourceIn[]>([]);
    const [busy, setBusy] = useState(false);
    const [mode, setMode] = useState<ContextMode>('WITH_INSTITUTE');
    const [saveToKb, setSaveToKb] = useState(false);
    const [estimate, setEstimate] = useState<ContextEstimate | null>(null);
    const [job, setJob] = useState<ContextJob | null>(null);
    const [error, setError] = useState<string | null>(null);
    const timer = useRef<ReturnType<typeof setTimeout>>();

    useEffect(() => () => clearTimeout(timer.current), []);

    useEffect(() => {
        if (!sources.length) {
            setEstimate(null);
            return;
        }
        let live = true;
        estimateContext(sources)
            .then((e) => live && setEstimate(e))
            .catch(() => live && setEstimate(null));
        return () => {
            live = false;
        };
    }, [sources]);

    const poll = (id: string) => {
        timer.current = setTimeout(async () => {
            try {
                const next = await getContext(id);
                setJob(next);
                if (next.status === 'running') poll(id);
            } catch (err) {
                setError(apiError(err).message || 'Could not check on the context.');
            }
        }, POLL_MS);
    };

    const read = async () => {
        setError(null);
        setJob(null);
        try {
            const started = await startContext(sources);
            setJob(started);
            if (started.status === 'running') poll(started.id);
        } catch (err) {
            setError(apiError(err).message || 'The context could not be read. Please try again.');
        }
    };

    const use = async () => {
        if (!job?.brief) return;
        if (saveToKb) {
            const facts = job.brief.facts
                .map((f) => `- ${f.fact} (${f.url || f.source})`)
                .join('\n');
            await authenticatedAxiosInstance
                .post(kbBase(), {
                    title: `Blog context: ${(sources[0]?.title || 'notes').slice(0, 80)}`,
                    content: `${job.brief.summary}\n\n${facts}`.trim(),
                    category: 'blog_context',
                    tags: ['blog'],
                })
                .catch(() => undefined);
        }
        onDone({ id: job.id, mode, summary: job.brief.summary, count: sources.length });
        onOpenChange(false);
    };

    const reading = job?.status === 'running';
    const editable = !job || job.status === 'failed';
    const read_ = job?.status === 'done' && job.brief;
    const low = estimate?.balance != null && estimate.balance < estimate.total_credits;

    return (
        <Dialog open={open} onOpenChange={onOpenChange}>
            <DialogContent className="flex max-h-[88vh] w-[94vw] max-w-2xl flex-col gap-4 overflow-hidden">
                <DialogHeader>
                    <DialogTitle>Add context</DialogTitle>
                    <DialogDescription>
                        What the topics should be about: a page, a document, a video, your notes. Up
                        to {MAX}.
                    </DialogDescription>
                </DialogHeader>

                <div className="min-h-0 flex-1 space-y-4 overflow-y-auto pr-1">
                    <ContextSourcesEditor
                        sources={sources}
                        onChange={setSources}
                        results={job?.sources}
                        editable={editable}
                        onError={setError}
                        onBusy={setBusy}
                    />

                    {sources.length > 0 && <ContextModePicker mode={mode} setMode={setMode} />}

                    {read_ && job?.brief && (
                        <div className="rounded-lg bg-neutral-50 p-3 text-sm text-neutral-700">
                            <p className="font-medium text-neutral-800">What we read</p>
                            <p className="mt-1">{job.brief.summary}</p>
                            {job.brief.subjects.length > 0 && (
                                <p className="mt-1 text-xs text-neutral-500">
                                    About: {job.brief.subjects.join(', ')}
                                </p>
                            )}
                        </div>
                    )}

                    {editable && estimate && (
                        <p
                            className={cn(
                                'rounded-lg p-3 text-sm',
                                low ? 'bg-rose-50 text-rose-800' : 'bg-neutral-50 text-neutral-700'
                            )}
                        >
                            Reading this uses about{' '}
                            <span className="font-semibold">
                                {estimate.total_credits} AI credits
                            </span>
                            {estimate.media_credits > 0 &&
                                ` (${estimate.media_minutes} min of recording × ${estimate.credits_per_media_minute})`}
                            .{estimate.balance != null && ` You have ${estimate.balance}.`}
                        </p>
                    )}
                    {reading && (
                        <p className="flex items-center gap-2 text-sm text-neutral-600">
                            <CircleNotch className="size-4 animate-spin text-primary-500" />
                            {job?.step === 'digest'
                                ? 'Summarising what was read…'
                                : 'Reading the sources…'}
                        </p>
                    )}
                    {(error || job?.status === 'failed') && (
                        <p className="text-sm text-rose-600">{error || job?.error}</p>
                    )}
                </div>

                <div className="flex flex-wrap items-center justify-between gap-2 border-t border-neutral-100 pt-3">
                    {read_ ? (
                        <label className="flex items-center gap-2 text-sm text-neutral-700">
                            <input
                                type="checkbox"
                                checked={saveToKb}
                                onChange={(e) => setSaveToKb(e.target.checked)}
                            />
                            Save to Knowledge Base
                        </label>
                    ) : (
                        <span />
                    )}
                    {read_ ? (
                        <MyButton buttonType="primary" scale="medium" onClick={use}>
                            Use this context
                        </MyButton>
                    ) : (
                        <MyButton
                            buttonType="primary"
                            scale="medium"
                            disable={!sources.length || busy || reading || low}
                            onClick={read}
                        >
                            {job?.status === 'failed' ? 'Try again' : 'Read context'}
                        </MyButton>
                    )}
                </div>
            </DialogContent>
        </Dialog>
    );
};
