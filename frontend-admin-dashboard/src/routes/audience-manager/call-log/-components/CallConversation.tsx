import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { toast } from 'sonner';
import { useTranslation } from 'react-i18next';
import { User, Play, Copy, DownloadSimple } from '@phosphor-icons/react';
import { AiMark } from '@/components/design-system/ai-mark';
import { cn } from '@/lib/utils';
import { fetchCallConversation, fetchRecordingUrl } from '../-services/call-log-service';
import {
    activeTurnIndex,
    estimateOffset,
    formatClock,
    placeTurns,
    speechBlocks,
    type Block,
    type PlacedTurn,
} from '../-utils/conversation-timing';

/** Decoded at 16 kHz: plenty for speech/silence, a fraction of the memory of 48 kHz. */
const DECODE_RATE = 16000;

/** Channel 0 = caller, channel 1 = bot. Null when the audio cannot be read
 *  (mono, or the browser refuses it) — times then fall back to the bot's stamps. */
async function channelBlocks(url: string): Promise<{ caller: Block[]; agent: Block[] } | null> {
    try {
        const res = await fetch(url);
        if (!res.ok) return null;
        const buf = await res.arrayBuffer();
        const ctx = new OfflineAudioContext(2, DECODE_RATE, DECODE_RATE);
        const audio = await ctx.decodeAudioData(buf);
        if (audio.numberOfChannels < 2) return null;
        return {
            caller: speechBlocks(audio.getChannelData(0), audio.sampleRate, 0.35),
            // The bot pauses ~0.66 s between sentences: keep one reply together.
            agent: speechBlocks(audio.getChannelData(1), audio.sampleRate, 0.9),
        };
    } catch {
        return null;
    }
}

/**
 * An AI call as a chat: AI agent on the left, caller on the right, with the
 * recording on top. On calls whose lines carry times, the line being spoken is
 * highlighted and followed, and clicking a line plays from there.
 */
export function CallConversation({
    instituteId,
    callLogId,
    hasRecording,
    textOnly = false,
}: {
    instituteId: string;
    callLogId: string;
    hasRecording: boolean;
    /** Reading view: no player, with the text available to copy or download. */
    textOnly?: boolean;
}) {
    const { t } = useTranslation('audienceManagerCallLogTab');
    const audioRef = useRef<HTMLAudioElement | null>(null);
    const listRef = useRef<HTMLDivElement | null>(null);
    const [now, setNow] = useState(0);
    const [playing, setPlaying] = useState(false);

    const convo = useQuery({
        queryKey: ['call-conversation', instituteId, callLogId],
        queryFn: () => fetchCallConversation(instituteId, callLogId),
        staleTime: 5 * 60 * 1000,
    });
    const recording = useQuery({
        queryKey: ['call-recording-url', instituteId, callLogId],
        queryFn: () => fetchRecordingUrl(instituteId, callLogId),
        enabled: hasRecording && !textOnly,
        staleTime: 4 * 60 * 1000,
    });
    const timed = Boolean(convo.data?.timed);
    const blocks = useQuery({
        queryKey: ['call-recording-blocks', callLogId],
        queryFn: () => channelBlocks(recording.data as string),
        enabled: timed && Boolean(recording.data),
        staleTime: Infinity,
        retry: false,
    });

    const placed: PlacedTurn[] = useMemo(() => {
        const turns = convo.data?.turns ?? [];
        if (!timed) return turns.map((x) => ({ ...x, start: null, end: null }));
        const b = blocks.data ?? null;
        return placeTurns(turns, b, b ? estimateOffset(turns, b.agent) : 0);
    }, [convo.data, timed, blocks.data]);

    // Follow playback smoothly (timeupdate alone fires only ~4×/s).
    useEffect(() => {
        if (!playing) return;
        let raf = 0;
        const tick = () => {
            if (audioRef.current) setNow(audioRef.current.currentTime);
            raf = requestAnimationFrame(tick);
        };
        raf = requestAnimationFrame(tick);
        return () => cancelAnimationFrame(raf);
    }, [playing]);

    const active = timed ? activeTurnIndex(placed, now) : -1;

    // Keep the active line in view inside the list, without scrolling the page.
    useEffect(() => {
        if (active < 0 || !listRef.current) return;
        const list = listRef.current;
        const el = list.querySelector<HTMLElement>(`[data-turn="${active}"]`);
        if (!el) return;
        const top = el.offsetTop - list.offsetTop;
        if (top < list.scrollTop || top + el.offsetHeight > list.scrollTop + list.clientHeight) {
            list.scrollTo({ top: Math.max(0, top - list.clientHeight / 3), behavior: 'smooth' });
        }
    }, [active]);

    const seek = (p: PlacedTurn) => {
        const a = audioRef.current;
        if (!a || p.start === null) return;
        a.currentTime = Math.max(0, p.start - 0.15);
        setNow(a.currentTime);
        void a.play().catch(() => undefined);
    };

    if (convo.isLoading) {
        return <p className="text-sm text-neutral-500">{t('conversation.loading')}</p>;
    }
    if (convo.isError) {
        return <p className="text-sm text-danger-600">{t('conversation.error')}</p>;
    }
    if (!convo.data || convo.data.turns.length === 0) {
        return <p className="text-sm text-neutral-500">{t('conversation.empty')}</p>;
    }

    const canSeek = !textOnly && timed && Boolean(recording.data);

    const asText = () =>
        placed
            .map((p) => {
                const who = t(p.role === 'agent' ? 'conversation.agent' : 'conversation.caller');
                const at = p.start === null ? '' : `[${formatClock(p.start)}] `;
                return `${at}${who}: ${p.text}`;
            })
            .join('\n');

    const copyText = () => {
        void navigator.clipboard
            .writeText(asText())
            .then(() => toast.success(t('conversation.copied')))
            .catch(() => toast.error(t('conversation.copyFailed')));
    };

    const downloadText = () => {
        // The BOM keeps Hindi readable in editors that would otherwise guess ANSI.
        const blob = new Blob(['\uFEFF', asText()], { type: 'text/plain;charset=utf-8' });
        const url = URL.createObjectURL(blob);
        const link = document.createElement('a');
        link.href = url;
        link.download = `call-transcript-${callLogId}.txt`;
        link.click();
        URL.revokeObjectURL(url);
    };

    return (
        <div className="flex flex-col gap-2">
            <div className="flex items-center justify-between gap-2">
                <p className="text-sm font-semibold text-neutral-800">{t('conversation.title')}</p>
                <div className="flex items-center gap-3 text-xs text-neutral-500">
                    <span className="inline-flex items-center gap-1">
                        <span className="size-2 rounded-full bg-primary-400" />
                        {t('conversation.agent')}
                    </span>
                    <span className="inline-flex items-center gap-1">
                        <span className="size-2 rounded-full bg-neutral-400" />
                        {t('conversation.caller')}
                    </span>
                </div>
            </div>

            {textOnly ? (
                <div className="flex items-center gap-3">
                    <button
                        type="button"
                        onClick={copyText}
                        className="inline-flex items-center gap-1 text-xs text-primary-600 hover:underline"
                    >
                        <Copy className="size-4" />
                        {t('conversation.copy')}
                    </button>
                    <button
                        type="button"
                        onClick={downloadText}
                        className="inline-flex items-center gap-1 text-xs text-primary-600 hover:underline"
                    >
                        <DownloadSimple className="size-4" />
                        {t('conversation.download')}
                    </button>
                </div>
            ) : hasRecording ? (
                recording.data ? (
                    <audio
                        ref={audioRef}
                        controls
                        src={recording.data}
                        className="h-9 w-full"
                        onPlay={() => setPlaying(true)}
                        onPause={() => setPlaying(false)}
                        onEnded={() => setPlaying(false)}
                        onSeeked={(e) => setNow(e.currentTarget.currentTime)}
                    />
                ) : (
                    <div className="h-9 w-full animate-pulse rounded-md bg-neutral-100" />
                )
            ) : (
                <p className="text-xs text-neutral-500">{t('conversation.noRecording')}</p>
            )}

            <p className={cn('text-xs text-neutral-500', textOnly && 'hidden')}>
                {!timed
                    ? t('conversation.untimed')
                    : blocks.isFetching
                      ? t('conversation.aligning')
                      : canSeek
                        ? t('conversation.follow')
                        : null}
            </p>

            <div
                ref={listRef}
                className="relative flex max-h-96 flex-col gap-2 overflow-y-auto rounded-md border border-neutral-200 bg-neutral-50 p-3"
            >
                {placed.map((p, i) => {
                    const agent = p.role === 'agent';
                    const isActive = i === active;
                    const Bubble = canSeek && p.start !== null ? 'button' : 'div';
                    return (
                        <div
                            key={i}
                            data-turn={i}
                            className={cn(
                                'flex items-end gap-2',
                                agent ? 'justify-start' : 'justify-end'
                            )}
                        >
                            {agent && (
                                <span className="mb-1 flex size-6 shrink-0 items-center justify-center rounded-full bg-neutral-100 text-neutral-600">
                                    <AiMark size={14} />
                                </span>
                            )}
                            <Bubble
                                {...(Bubble === 'button'
                                    ? { type: 'button' as const, onClick: () => seek(p) }
                                    : {})}
                                className={cn(
                                    'group max-w-md rounded-lg px-3 py-2 text-left text-sm transition-colors',
                                    agent
                                        ? 'rounded-bl-sm bg-primary-50 text-neutral-800'
                                        : 'rounded-br-sm border border-neutral-200 bg-white text-neutral-800',
                                    Bubble === 'button' && 'hover:ring-1 hover:ring-primary-200',
                                    isActive && 'ring-2 ring-primary-400'
                                )}
                            >
                                <span className="block whitespace-pre-wrap break-words">
                                    {p.text}
                                </span>
                                {p.start !== null && (
                                    <span
                                        className={cn(
                                            'mt-1 flex items-center gap-1 text-xs',
                                            isActive ? 'text-primary-600' : 'text-neutral-500'
                                        )}
                                    >
                                        {Bubble === 'button' && (
                                            <Play size={10} weight="fill" className="opacity-60" />
                                        )}
                                        {formatClock(p.start)}
                                    </span>
                                )}
                            </Bubble>
                            {!agent && (
                                <span className="mb-1 flex size-6 shrink-0 items-center justify-center rounded-full bg-neutral-100 text-neutral-600">
                                    <User size={14} />
                                </span>
                            )}
                        </div>
                    );
                })}
            </div>
        </div>
    );
}
