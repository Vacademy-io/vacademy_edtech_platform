import { useEffect, useRef, useState } from 'react';
import {
    BookOpen,
    CheckCircle,
    CircleNotch,
    FilePdf,
    Globe,
    MicrophoneStage,
    NotePencil,
    Trash,
    WarningCircle,
    YoutubeLogo,
} from '@phosphor-icons/react';
import {
    Dialog,
    DialogContent,
    DialogDescription,
    DialogHeader,
    DialogTitle,
} from '@/components/ui/dialog';
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { cn } from '@/lib/utils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { AI_SERVICE_BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getPublicUrl, UploadFileInS3 } from '@/services/upload_file';
import { getUserId } from '@/utils/userDetails';
import {
    apiError,
    estimateContext,
    getContext,
    startContext,
    type ContextEstimate,
    type ContextJob,
    type ContextKind,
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

const MAX = 5;
const POLL_MS = 2500;
const KINDS: Array<{ kind: ContextKind; label: string; Icon: typeof Globe }> = [
    { kind: 'URL', label: 'Web page', Icon: Globe },
    { kind: 'YOUTUBE', label: 'YouTube', Icon: YoutubeLogo },
    { kind: 'FILE', label: 'PDF / text file', Icon: FilePdf },
    { kind: 'MEDIA', label: 'Video / audio', Icon: MicrophoneStage },
    { kind: 'KB', label: 'Knowledge Base', Icon: BookOpen },
    { kind: 'NOTE', label: 'Note', Icon: NotePencil },
];

interface KbItem {
    id: string;
    title: string;
    content: string;
}

const kbBase = () =>
    `${AI_SERVICE_BASE_URL}/knowledge-base/v1/institute/${getCurrentInstituteId()}/items`;

const upload = async (file: File): Promise<string> => {
    const fileId = await UploadFileInS3(
        file,
        undefined,
        getUserId(),
        'CATALOGUE_IMAGES',
        'ADMIN',
        true
    );
    return fileId ? getPublicUrl(fileId) : '';
};

/** A recording's length in minutes, read in the browser (for the estimate); null when unknown. */
const mediaMinutes = (file: File): Promise<number | null> =>
    new Promise((resolve) => {
        const el = document.createElement(file.type.startsWith('audio') ? 'audio' : 'video');
        el.preload = 'metadata';
        el.onloadedmetadata = () => {
            URL.revokeObjectURL(el.src);
            resolve(Number.isFinite(el.duration) ? Math.ceil(el.duration / 60) : null);
        };
        el.onerror = () => resolve(null);
        el.src = URL.createObjectURL(file);
    });

interface AddContextDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    onDone: (ctx: ChosenContext) => void;
}

export const AddContextDialog = ({ open, onOpenChange, onDone }: AddContextDialogProps) => {
    const [sources, setSources] = useState<ContextSourceIn[]>([]);
    const [adding, setAdding] = useState<ContextKind | null>(null);
    const [draftValue, setDraftValue] = useState('');
    const [busy, setBusy] = useState(false);
    const [mode, setMode] = useState<ContextMode>('WITH_INSTITUTE');
    const [saveToKb, setSaveToKb] = useState(false);
    const [kbItems, setKbItems] = useState<KbItem[] | null>(null);
    const [estimate, setEstimate] = useState<ContextEstimate | null>(null);
    const [job, setJob] = useState<ContextJob | null>(null);
    const [error, setError] = useState<string | null>(null);
    const fileRef = useRef<HTMLInputElement>(null);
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

    useEffect(() => {
        if (adding !== 'KB' || kbItems) return;
        authenticatedAxiosInstance
            .get<KbItem[]>(kbBase())
            .then((r) => setKbItems(r.data || []))
            .catch(() => setKbItems([]));
    }, [adding, kbItems]);

    const add = (s: ContextSourceIn) => {
        setSources((prev) => [...prev, s].slice(0, MAX));
        setAdding(null);
        setDraftValue('');
    };

    const addLink = () => {
        const v = draftValue.trim();
        if (!/^https?:\/\//i.test(v)) {
            setError('Paste a full link starting with https://');
            return;
        }
        setError(null);
        add({
            kind: adding as ContextKind,
            value: v,
            title: v.replace(/^https?:\/\//, '').slice(0, 80),
        });
    };

    const onFile = async (file: File | undefined) => {
        if (!file || !adding) return;
        setBusy(true);
        setError(null);
        try {
            const minutes = adding === 'MEDIA' ? await mediaMinutes(file) : null;
            const url = await upload(file);
            if (!url) throw new Error('upload');
            add({ kind: adding, value: url, title: file.name, minutes });
        } catch {
            setError('The file could not be uploaded. Please try again.');
        } finally {
            setBusy(false);
            if (fileRef.current) fileRef.current.value = '';
        }
    };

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
                    {sources.length > 0 && (
                        <ul className="space-y-2">
                            {sources.map((s, i) => {
                                const r = job?.sources?.[i];
                                const Icon = KINDS.find((k) => k.kind === s.kind)?.Icon ?? Globe;
                                return (
                                    <li
                                        key={`${s.kind}-${i}`}
                                        className="flex items-center gap-3 rounded-lg border border-neutral-200 px-3 py-2"
                                    >
                                        <Icon className="size-5 shrink-0 text-neutral-500" />
                                        <div className="min-w-0 flex-1">
                                            <p className="truncate text-sm text-neutral-800">
                                                {s.title ||
                                                    (s.kind === 'NOTE'
                                                        ? s.value.slice(0, 80)
                                                        : s.value)}
                                            </p>
                                            {r && r.ok === false && (
                                                <p className="text-xs text-rose-600">{r.error}</p>
                                            )}
                                        </div>
                                        {r?.ok === true && (
                                            <CheckCircle
                                                weight="fill"
                                                className="size-5 text-emerald-500"
                                            />
                                        )}
                                        {r?.ok === false && (
                                            <WarningCircle
                                                weight="fill"
                                                className="size-5 text-rose-500"
                                            />
                                        )}
                                        {editable && (
                                            <button
                                                type="button"
                                                aria-label="Remove"
                                                onClick={() =>
                                                    setSources((p) => p.filter((_, j) => j !== i))
                                                }
                                                className="rounded p-1 text-neutral-400 hover:text-neutral-600"
                                            >
                                                <Trash className="size-4" />
                                            </button>
                                        )}
                                    </li>
                                );
                            })}
                        </ul>
                    )}

                    {editable && sources.length < MAX && (
                        <div className="space-y-3">
                            <div className="flex flex-wrap gap-2">
                                {KINDS.map(({ kind, label, Icon }) => (
                                    <button
                                        key={kind}
                                        type="button"
                                        onClick={() => {
                                            setAdding(kind);
                                            setError(null);
                                            setDraftValue('');
                                        }}
                                        className={cn(
                                            'flex items-center gap-1.5 rounded-lg border px-3 py-1.5 text-sm transition-colors',
                                            adding === kind
                                                ? 'border-primary-400 bg-primary-50 text-primary-600'
                                                : 'border-neutral-200 text-neutral-600 hover:bg-neutral-50'
                                        )}
                                    >
                                        <Icon className="size-4" /> {label}
                                    </button>
                                ))}
                            </div>
                            {(adding === 'URL' || adding === 'YOUTUBE') && (
                                <div className="flex gap-2">
                                    <Input
                                        autoFocus
                                        aria-label="Link"
                                        placeholder={
                                            adding === 'YOUTUBE'
                                                ? 'https://www.youtube.com/watch?v=…'
                                                : 'https://… (an article, a notice, a page)'
                                        }
                                        value={draftValue}
                                        onChange={(e) => setDraftValue(e.target.value)}
                                    />
                                    <MyButton
                                        buttonType="secondary"
                                        scale="medium"
                                        onClick={addLink}
                                    >
                                        Add
                                    </MyButton>
                                </div>
                            )}
                            {(adding === 'FILE' || adding === 'MEDIA') && (
                                <div className="flex items-center gap-3">
                                    <input
                                        ref={fileRef}
                                        type="file"
                                        aria-label="File"
                                        accept={
                                            adding === 'FILE'
                                                ? '.pdf,.txt,.md,.csv'
                                                : 'audio/*,video/*'
                                        }
                                        onChange={(e) => onFile(e.target.files?.[0])}
                                        className="text-sm"
                                    />
                                    {busy && (
                                        <CircleNotch className="size-4 animate-spin text-primary-500" />
                                    )}
                                </div>
                            )}
                            {adding === 'MEDIA' && (
                                <p className="text-xs text-neutral-500">
                                    Up to 30 minutes; transcribed for credits per minute.
                                </p>
                            )}
                            {adding === 'NOTE' && (
                                <div className="space-y-2">
                                    <Textarea
                                        autoFocus
                                        aria-label="Note"
                                        rows={3}
                                        placeholder="e.g. We are launching a weekend batch for working professionals in January"
                                        value={draftValue}
                                        onChange={(e) => setDraftValue(e.target.value)}
                                    />
                                    <MyButton
                                        buttonType="secondary"
                                        scale="small"
                                        disable={draftValue.trim().length < 3}
                                        onClick={() =>
                                            add({
                                                kind: 'NOTE',
                                                value: draftValue.trim(),
                                                title: 'Note',
                                            })
                                        }
                                    >
                                        Add note
                                    </MyButton>
                                </div>
                            )}
                            {adding === 'KB' && (
                                <div className="max-h-48 space-y-1 overflow-y-auto">
                                    {kbItems === null && (
                                        <p className="text-sm text-neutral-500">Loading…</p>
                                    )}
                                    {kbItems?.length === 0 && (
                                        <p className="text-sm text-neutral-500">
                                            Your Knowledge Base has no notes yet.
                                        </p>
                                    )}
                                    {kbItems?.map((k) => (
                                        <button
                                            key={k.id}
                                            type="button"
                                            onClick={() =>
                                                add({
                                                    kind: 'KB',
                                                    value: k.content || k.title,
                                                    title: k.title,
                                                })
                                            }
                                            className="block w-full truncate rounded-md px-2 py-1.5 text-left text-sm text-neutral-700 hover:bg-neutral-50"
                                        >
                                            {k.title}
                                        </button>
                                    ))}
                                </div>
                            )}
                        </div>
                    )}

                    {sources.length > 0 && (
                        <div className="space-y-2">
                            <span className="text-sm font-medium text-neutral-800">
                                Topics should be
                            </span>
                            <div
                                className="grid gap-2 sm:grid-cols-2"
                                role="radiogroup"
                                aria-label="Focus"
                            >
                                {(
                                    [
                                        [
                                            'WITH_INSTITUTE',
                                            'About this, for my institute',
                                            'Connects it to what you sell',
                                        ],
                                        [
                                            'ONLY',
                                            'Only about this context',
                                            'For posts that do not sell a course',
                                        ],
                                    ] as const
                                ).map(([key, label, hint]) => (
                                    <button
                                        key={key}
                                        type="button"
                                        role="radio"
                                        aria-checked={mode === key}
                                        onClick={() => setMode(key)}
                                        className={cn(
                                            'rounded-lg border p-2.5 text-left transition-colors',
                                            mode === key
                                                ? 'border-primary-400 bg-primary-50'
                                                : 'border-neutral-200 hover:bg-neutral-50'
                                        )}
                                    >
                                        <span className="block text-sm font-medium text-neutral-800">
                                            {label}
                                        </span>
                                        <span className="block text-xs text-neutral-500">
                                            {hint}
                                        </span>
                                    </button>
                                ))}
                            </div>
                        </div>
                    )}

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
