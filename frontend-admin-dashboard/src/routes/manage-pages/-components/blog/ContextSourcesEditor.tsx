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
import { MyButton } from '@/components/design-system/button';
import { Input } from '@/components/ui/input';
import { Textarea } from '@/components/ui/textarea';
import { cn } from '@/lib/utils';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { AI_SERVICE_BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { getPublicUrl, UploadFileInS3 } from '@/services/upload_file';
import { getUserId } from '@/utils/userDetails';
import type {
    ContextKind,
    ContextMode,
    ContextSourceIn,
    ContextSourceRead,
} from '../../-services/blog-topics-api';

/**
 * The sources of a context (a web page, a PDF or text file, a YouTube video, a
 * recording, a Knowledge Base item or a note) and how topics use them. Shared
 * by "+ Add context" on New post and the Blog engine page.
 */

export const MAX_CONTEXT_SOURCES = 5;
const MAX = MAX_CONTEXT_SOURCES;
export const CONTEXT_KINDS: Array<{ kind: ContextKind; label: string; Icon: typeof Globe }> = [
    { kind: 'URL', label: 'Web page', Icon: Globe },
    { kind: 'YOUTUBE', label: 'YouTube', Icon: YoutubeLogo },
    { kind: 'FILE', label: 'PDF / text file', Icon: FilePdf },
    { kind: 'MEDIA', label: 'Video / audio', Icon: MicrophoneStage },
    { kind: 'KB', label: 'Knowledge Base', Icon: BookOpen },
    { kind: 'NOTE', label: 'Note', Icon: NotePencil },
];
const KINDS = CONTEXT_KINDS;

interface KbItem {
    id: string;
    title: string;
    content: string;
}

export const kbBase = () =>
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

interface ContextSourcesEditorProps {
    sources: ContextSourceIn[];
    onChange: (sources: ContextSourceIn[]) => void;
    /** What reading each source gave (same order), when it has been read. */
    results?: ContextSourceRead[] | null;
    /** False while reading or after: no adding or removing. */
    editable?: boolean;
    /** The editor reports its own errors here (bad link, failed upload). */
    onError?: (message: string | null) => void;
    /** True while a file uploads. */
    onBusy?: (busy: boolean) => void;
}

export const ContextSourcesEditor = ({
    sources,
    onChange,
    results,
    editable = true,
    onError,
    onBusy,
}: ContextSourcesEditorProps) => {
    const job = results ? { sources: results } : null;
    const [adding, setAdding] = useState<ContextKind | null>(null);
    const [draftValue, setDraftValue] = useState('');
    const [busy, setBusyState] = useState(false);
    const [kbItems, setKbItems] = useState<KbItem[] | null>(null);
    const fileRef = useRef<HTMLInputElement>(null);
    const setError = (m: string | null) => onError?.(m);
    const setBusy = (b: boolean) => {
        setBusyState(b);
        onBusy?.(b);
    };
    const setSources = (fn: (prev: ContextSourceIn[]) => ContextSourceIn[]) =>
        onChange(fn(sources));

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

    return (
        <div className="space-y-4">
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
                                            (s.kind === 'NOTE' ? s.value.slice(0, 80) : s.value)}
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
                                    <WarningCircle weight="fill" className="size-5 text-rose-500" />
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
                            <MyButton buttonType="secondary" scale="medium" onClick={addLink}>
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
                                    adding === 'FILE' ? '.pdf,.txt,.md,.csv' : 'audio/*,video/*'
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
        </div>
    );
};

export const CONTEXT_MODES = [
    ['WITH_INSTITUTE', 'About this, for my institute', 'Connects it to what you sell'],
    ['ONLY', 'Only about this context', 'For posts that do not sell a course'],
] as const;

/** The same choice for a website's engine, in its words. */
export const WEBSITE_CONTEXT_MODES = [
    ['WITH_INSTITUTE', 'About this website', 'Topics buyers of what it sells search for'],
    ['ONLY', 'Only about these sources', 'Narrow topics to exactly what you added'],
] as const;

/** "Topics should be": connected to what the institute sells, or only the context. */
export const ContextModePicker = ({
    mode,
    setMode,
    disabled,
    forWebsite = false,
}: {
    mode: ContextMode;
    setMode: (m: ContextMode) => void;
    disabled?: boolean;
    /** A website's engine: website wording. */
    forWebsite?: boolean;
}) => (
    <div className="space-y-2">
        <span className="text-sm font-medium text-neutral-800">Topics should be</span>
        <div className="grid gap-2 sm:grid-cols-2" role="radiogroup" aria-label="Focus">
            {(forWebsite ? WEBSITE_CONTEXT_MODES : CONTEXT_MODES).map(([key, label, hint]) => (
                <button
                    key={key}
                    type="button"
                    role="radio"
                    aria-checked={mode === key}
                    disabled={disabled}
                    onClick={() => setMode(key)}
                    className={cn(
                        'rounded-lg border p-2.5 text-left transition-colors disabled:opacity-60',
                        mode === key
                            ? 'border-primary-400 bg-primary-50'
                            : 'border-neutral-200 hover:bg-neutral-50'
                    )}
                >
                    <span className="block text-sm font-medium text-neutral-800">{label}</span>
                    <span className="block text-xs text-neutral-500">{hint}</span>
                </button>
            ))}
        </div>
    </div>
);
