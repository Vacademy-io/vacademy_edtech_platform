import { useCallback, useEffect, useRef } from 'react';
import type { RefObject } from 'react';
import { withEmbedState } from '@/components/common/class-board/board-scene';
import type { BoardEmbedData } from '@/components/common/class-board/board-scene';
import { useBoardRuntime } from '../board-context';

/** A step from the keyboard / strip arrows. */
export const MEDIA_STEP_SECONDS = 5;

/**
 * Wires a media element (the <audio> of an audio item) to the board: it
 * publishes where it is, opens paused at the saved time and is driven from
 * the strip. `sourceKey` changes when the element is given a new file.
 */
export function useMediaElementRuntime(
    id: string,
    data: BoardEmbedData,
    mediaRef: RefObject<HTMLMediaElement>,
    sourceKey: string | null
) {
    const runtime = useBoardRuntime();
    const dataRef = useRef(data);
    dataRef.current = data;
    const resumeAt = useRef((data.state as { t?: number }).t ?? 0);
    // False until the saved time has been applied: until then the element's
    // own "0:00" must not be reported (or saved) as the position.
    const restored = useRef(false);

    const publish = useCallback(
        (persist: boolean) => {
            const media = mediaRef.current;
            if (!media || !restored.current) return;
            const duration = isFinite(media.duration) ? media.duration : 0;
            const time = media.currentTime || 0;
            resumeAt.current = time;
            runtime.publish(
                id,
                {
                    kind: dataRef.current.kind,
                    ready: media.readyState >= 1,
                    failed: false,
                    current: 0,
                    total: 0,
                    atStart: time <= 0,
                    atEnd: duration > 0 && time >= duration,
                    playing: !media.paused && !media.ended,
                    time,
                    duration,
                },
                withEmbedState(dataRef.current, { t: time }),
                persist
            );
        },
        [id, runtime, mediaRef]
    );

    useEffect(() => {
        const media = mediaRef.current;
        if (!media || !sourceKey) return undefined;
        const settle = () => publish(true);
        const tick = () => publish(false);
        restored.current = false;
        const onMeta = () => {
            if (restored.current) return;
            const start = resumeAt.current;
            if (start > 0 && isFinite(media.duration)) {
                media.currentTime = Math.min(start, Math.max(0, media.duration - 0.05));
            }
            restored.current = true;
            publish(false);
        };
        media.addEventListener('loadedmetadata', onMeta);
        media.addEventListener('durationchange', tick);
        media.addEventListener('timeupdate', tick);
        media.addEventListener('play', tick);
        media.addEventListener('pause', settle);
        media.addEventListener('seeked', settle);
        media.addEventListener('ended', settle);
        if (media.readyState >= 1) onMeta();
        return () => {
            media.removeEventListener('loadedmetadata', onMeta);
            media.removeEventListener('durationchange', tick);
            media.removeEventListener('timeupdate', tick);
            media.removeEventListener('play', tick);
            media.removeEventListener('pause', settle);
            media.removeEventListener('seeked', settle);
            media.removeEventListener('ended', settle);
        };
    }, [sourceKey, publish, mediaRef]);

    useEffect(() => {
        const seek = (seconds: number) => {
            const media = mediaRef.current;
            if (!media) return;
            const duration = isFinite(media.duration) ? media.duration : 0;
            media.currentTime = Math.min(duration || seconds, Math.max(0, seconds));
        };
        runtime.setControls(id, {
            step: (delta) => {
                const media = mediaRef.current;
                if (media) seek(media.currentTime + delta * MEDIA_STEP_SECONDS);
            },
            togglePlay: () => {
                const media = mediaRef.current;
                if (!media) return;
                // A pause while play() is pending rejects with AbortError — harmless.
                if (media.paused || media.ended) media.play().catch(() => undefined);
                else media.pause();
            },
            seek,
        });
        return () => runtime.setControls(id, null);
    }, [id, runtime, mediaRef]);
}
