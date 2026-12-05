/**
 * Length of a video, read when its slide is created. Learner progress is worked
 * out against this length, so a slide should not be saved without it if it can
 * be read. The `…OrZero` readers are for flows that must not stop when it cannot:
 * the server fills a length of 0 in once a learner plays the video.
 */
import { extractYouTubeVideoId } from '@/utils/youtube';

const FILE_TIMEOUT_MS = 15000;
const YOUTUBE_TIMEOUT_MS = 8000;
const API_POLL_MS = 100;
const YOUTUBE_API_SRC = 'https://www.youtube.com/iframe_api';

const toMillis = (seconds: number) =>
    Number.isFinite(seconds) && seconds > 0 ? Math.round(seconds * 1000) : 0;

/** Reads a local video file's own duration. Rejects if it cannot be read. */
export const readVideoDurationMillis = (file: File): Promise<number> =>
    new Promise((resolve, reject) => {
        const video = document.createElement('video');
        video.preload = 'metadata';
        const objectUrl = URL.createObjectURL(file);
        const finish = (millis: number) => {
            clearTimeout(timer);
            video.onloadedmetadata = null;
            video.onerror = null;
            URL.revokeObjectURL(objectUrl);
            if (millis > 0) resolve(millis);
            else reject(new Error('Could not determine video duration'));
        };
        const timer = setTimeout(() => finish(0), FILE_TIMEOUT_MS);
        video.onloadedmetadata = () => finish(toMillis(video.duration));
        video.onerror = () => finish(0);
        video.src = objectUrl;
    });

export const videoFileDurationOrZero = (file: File): Promise<number> =>
    readVideoDurationMillis(file).catch(() => 0);

// The API script announces itself through a single global callback that other
// screens already assign, so wait for the constructor instead.
const waitForYouTubeApi = (deadline: number): Promise<boolean> => {
    if (!document.querySelector(`script[src="${YOUTUBE_API_SRC}"]`)) {
        const script = document.createElement('script');
        script.src = YOUTUBE_API_SRC;
        document.head.appendChild(script);
    }
    return new Promise((resolve) => {
        const check = () => {
            if (typeof window.YT?.Player === 'function') resolve(true);
            else if (Date.now() >= deadline) resolve(false);
            else setTimeout(check, API_POLL_MS);
        };
        check();
    });
};

/** Length of a YouTube video in millis; 0 for other links, live broadcasts and failures. */
export const youTubeDurationOrZero = async (url: string): Promise<number> => {
    const videoId = extractYouTubeVideoId(url);
    if (!videoId) return 0;

    const deadline = Date.now() + YOUTUBE_TIMEOUT_MS;
    if (!(await waitForYouTubeApi(deadline))) return 0;

    return new Promise((resolve) => {
        const holder = document.createElement('div');
        holder.className = 'sr-only';
        holder.setAttribute('aria-hidden', 'true');
        const target = document.createElement('div');
        holder.appendChild(target);
        document.body.appendChild(holder);

        let done = false;
        let player: { destroy?: () => void } | undefined;
        const finish = (millis: number) => {
            if (done) return;
            done = true;
            clearTimeout(timer);
            player?.destroy?.();
            holder.remove();
            resolve(millis);
        };
        const timer = setTimeout(() => finish(0), Math.max(0, deadline - Date.now()));

        try {
            player = new window.YT.Player(target, {
                height: '0',
                width: '0',
                videoId,
                playerVars: { autoplay: 0, controls: 0 },
                events: {
                    onReady: (event) => {
                        const ready = event.target as unknown as {
                            getDuration: () => number;
                            getVideoData?: () => { isLive?: boolean };
                        };
                        // A broadcast on air only knows the time elapsed so far.
                        finish(ready.getVideoData?.()?.isLive ? 0 : toMillis(ready.getDuration()));
                    },
                    onError: () => finish(0),
                },
            }) as unknown as { destroy?: () => void };
        } catch {
            finish(0);
        }
    });
};
