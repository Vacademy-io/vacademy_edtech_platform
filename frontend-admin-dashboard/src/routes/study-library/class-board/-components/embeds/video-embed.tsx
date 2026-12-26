import { useCallback, useEffect, useRef, useState } from 'react';
import { Spinner, WarningCircle } from '@phosphor-icons/react';
import { useTranslation } from 'react-i18next';
import { getPublicUrl } from '@/services/upload_file';
import { FileVideoPlayer } from '@/routes/study-library/courses/course-details/subjects/modules/chapters/slides/-components/file-video-player';
import { withEmbedState } from '@/components/common/class-board/board-scene';
import type { VideoEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';

/** A step from the keyboard / strip arrows. */
export const VIDEO_STEP_SECONDS = 5;
/** One retry with a fresh signed URL when playback fails (the URL may have expired). */
const MAX_URL_RETRIES = 1;

/**
 * An uploaded video on the board: the app's file video player with its own
 * chrome off (`bare`), driven through the shared <video> ref from the board's
 * strip. Opens paused at the saved time.
 */
export function VideoEmbed({ id, data }: { id: string; data: VideoEmbedData }) {
    const { t } = useTranslation('classBoard');
    const runtime = useBoardRuntime();
    const videoRef = useRef<HTMLVideoElement>(null);
    const dataRef = useRef(data);
    dataRef.current = data;
    // Where to resume: the saved time, then wherever the video got to (URL refresh).
    const resumeAt = useRef(data.state.t);
    // False until the saved time has been applied to a freshly loaded <video>:
    // until then its own "0:00" must not be reported (or saved) as the position.
    const restored = useRef(false);
    const retries = useRef(0);
    const [url, setUrl] = useState<string | null>(null);
    const [failed, setFailed] = useState(false);
    const [attempt, setAttempt] = useState(0);
    const fileId = data.source.url;

    useEffect(() => {
        let cancelled = false;
        setUrl(null);
        getPublicUrl(fileId).then(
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
    }, [fileId, attempt]);

    const publish = useCallback(
        (persist: boolean) => {
            const video = videoRef.current;
            if (!video || !restored.current) return;
            const duration = isFinite(video.duration) ? video.duration : 0;
            const time = video.currentTime || 0;
            resumeAt.current = time;
            runtime.publish(
                id,
                {
                    kind: 'video',
                    ready: video.readyState >= 1,
                    failed: false,
                    current: 0,
                    total: 0,
                    atStart: time <= 0,
                    atEnd: duration > 0 && time >= duration,
                    playing: !video.paused && !video.ended,
                    time,
                    duration,
                },
                withEmbedState(dataRef.current, { t: time }),
                persist
            );
        },
        [id, runtime]
    );

    // Follow the <video> element the player renders.
    useEffect(() => {
        const video = videoRef.current;
        if (!video || !url) return undefined;
        const settle = () => publish(true);
        const tick = () => publish(false);
        restored.current = false;
        const onMeta = () => {
            if (restored.current) return;
            const start = resumeAt.current;
            if (start > 0 && isFinite(video.duration)) {
                video.currentTime = Math.min(start, Math.max(0, video.duration - 0.05));
            }
            restored.current = true;
            publish(false);
        };
        video.addEventListener('loadedmetadata', onMeta);
        video.addEventListener('durationchange', tick);
        video.addEventListener('timeupdate', tick);
        video.addEventListener('play', tick);
        video.addEventListener('pause', settle);
        video.addEventListener('seeked', settle);
        video.addEventListener('ended', settle);
        if (video.readyState >= 1) onMeta();
        return () => {
            video.removeEventListener('loadedmetadata', onMeta);
            video.removeEventListener('durationchange', tick);
            video.removeEventListener('timeupdate', tick);
            video.removeEventListener('play', tick);
            video.removeEventListener('pause', settle);
            video.removeEventListener('seeked', settle);
            video.removeEventListener('ended', settle);
        };
    }, [url, publish]);

    useEffect(() => {
        const seek = (seconds: number) => {
            const video = videoRef.current;
            if (!video) return;
            const duration = isFinite(video.duration) ? video.duration : 0;
            video.currentTime = Math.min(duration || seconds, Math.max(0, seconds));
        };
        runtime.setControls(id, {
            step: (delta) => {
                const video = videoRef.current;
                if (video) seek(video.currentTime + delta * VIDEO_STEP_SECONDS);
            },
            togglePlay: () => {
                const video = videoRef.current;
                if (!video) return;
                if (video.paused || video.ended) {
                    // A pause while play() is pending rejects with AbortError — harmless.
                    video.play().catch(() => undefined);
                } else {
                    video.pause();
                }
            },
            seek,
        });
        return () => runtime.setControls(id, null);
    }, [id, runtime]);

    const onError = useCallback(() => {
        if (retries.current < MAX_URL_RETRIES) {
            retries.current += 1;
            setAttempt((n) => n + 1);
        } else {
            setFailed(true);
        }
    }, []);

    if (failed) {
        return (
            <div className="flex size-full flex-col items-center justify-center gap-2 bg-neutral-900 p-4 text-center text-neutral-300">
                <WarningCircle size={32} className="text-danger-500" />
                <p className="text-body">{t('embed.videoFailed')}</p>
            </div>
        );
    }
    if (!url) {
        return (
            <div
                className="flex size-full items-center justify-center bg-neutral-900 text-neutral-400"
                role="status"
                aria-label={t('embed.loading')}
            >
                <Spinner size={28} className="animate-spin" />
            </div>
        );
    }
    return (
        <div className="size-full overflow-hidden bg-neutral-900">
            <FileVideoPlayer key={url} src={url} videoRef={videoRef} onError={onError} bare />
        </div>
    );
}
