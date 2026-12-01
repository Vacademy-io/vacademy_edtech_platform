import { useCallback, useEffect, useRef, useState } from 'react';
import { SpeakerHigh } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { getPublicUrl } from '@/services/upload_file';
import type { AudioEmbedData } from '@/components/common/class-board/board-scene';
import { EmbedFailed, EmbedLoading } from './embed-states';
import { useMediaElementRuntime } from './media-runtime';

/** One retry with a fresh signed URL when playback fails (the URL may have expired). */
const MAX_URL_RETRIES = 1;

/**
 * An audio slide on the board: a compact card with the title. The sound is
 * played, paused and scrubbed from the item's strip; it opens paused at the
 * saved time.
 */
export function AudioEmbed({ id, data }: { id: string; data: AudioEmbedData }) {
    const { t } = useTranslation('classBoard');
    const audioRef = useRef<HTMLAudioElement>(null);
    const retries = useRef(0);
    const [url, setUrl] = useState<string | null>(null);
    const [failed, setFailed] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const source = data.source.url;

    useEffect(() => {
        let cancelled = false;
        setUrl(null);
        // A link is used as it is; a file id becomes a signed URL.
        getPublicUrl(source).then(
            (resolved) => {
                if (cancelled) return;
                if (resolved) setUrl(resolved);
                else setFailed(true);
            },
            () => {
                if (!cancelled) setFailed(true);
            }
        );
        return () => {
            cancelled = true;
        };
    }, [source, attempt]);

    useMediaElementRuntime(id, data, audioRef, url);

    const onError = useCallback(() => {
        if (retries.current < MAX_URL_RETRIES) {
            retries.current += 1;
            setAttempt((n) => n + 1);
        } else {
            setFailed(true);
        }
    }, []);

    if (failed) return <EmbedFailed message={t('embed.audioFailed')} title={data.title} />;
    if (!url) return <EmbedLoading />;
    return (
        <div className="flex size-full items-center gap-4 overflow-hidden rounded-lg bg-neutral-900 p-4 text-neutral-50">
            <span className="flex size-14 shrink-0 items-center justify-center rounded-full bg-neutral-50/15">
                <SpeakerHigh size={30} aria-hidden />
            </span>
            <span className="flex min-w-0 flex-1 flex-col gap-1">
                <span className="text-caption font-semibold uppercase text-neutral-400">
                    {t('kind.audio')}
                </span>
                <span className="line-clamp-2 break-words text-subtitle font-semibold">
                    {data.title || t('kind.audio')}
                </span>
            </span>
            {/* eslint-disable-next-line jsx-a11y/media-has-caption */}
            <audio key={url} ref={audioRef} src={url} preload="metadata" onError={onError} />
        </div>
    );
}
