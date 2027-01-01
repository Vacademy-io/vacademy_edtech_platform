import { BASE_URL, LESSON_VIDEO_SOURCE } from "@/constants/urls";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { getPublicUrl } from "@/services/upload_file";

const STREAM_MARK = "/lesson-video/v1/index.m3u8";

/** True for an address that plays from locked pieces rather than one file. */
export const isLockedStream = (url: string | null | undefined): boolean =>
    !!url && url.includes(STREAM_MARK);

/**
 * How to play an uploaded lesson video: locked pieces when the server has them
 * ready, else the ordinary expiring link. Any trouble with the new route (an
 * older server, a hiccup) falls back to the ordinary link, so a video that
 * played before still plays.
 */
export const getLessonVideoUrl = async (fileId: string): Promise<string> => {
    if (/^https?:\/\//i.test(fileId.trim())) return fileId.trim();
    try {
        const { data } = await authenticatedAxiosInstance.get<{
            url?: string;
            streamPath?: string;
        }>(LESSON_VIDEO_SOURCE, { params: { fileId } });
        if (data?.streamPath) return `${BASE_URL}${data.streamPath}`;
        if (data?.url) return data.url;
    } catch {
        // fall through to the ordinary link
    }
    return getPublicUrl(fileId);
};

/** The ordinary expiring link for a locked video that would not play on this device. */
export const plainLinkOf = (streamUrl: string): Promise<string> => {
    const pass = new URL(streamUrl).searchParams.get("t") ?? "";
    return getPublicUrl(pass.split(".")[0]);
};

/**
 * Plays locked pieces in a <video>. Uses hls.js wherever the browser allows it
 * (Chrome, Edge, Firefox, Android, desktop Safari) and the built-in player on
 * iPhones that do not. Returns the function that lets go of the video.
 */
export const attachLockedStream = async (
    video: HTMLVideoElement,
    url: string,
    onFatal: () => void
): Promise<() => void> => {
    const { default: HlsPlayer } = await import("hls.js/light");
    if (!HlsPlayer.isSupported()) {
        video.src = url;
        return () => {
            video.removeAttribute("src");
        };
    }
    const hls = new HlsPlayer({ maxBufferLength: 40, backBufferLength: 60 });
    let mediaRetries = 0;
    hls.on(HlsPlayer.Events.ERROR, (_event, data) => {
        if (!data.fatal) return;
        if (data.type === HlsPlayer.ErrorTypes.MEDIA_ERROR && mediaRetries < 2) {
            mediaRetries += 1;
            hls.recoverMediaError();
            return;
        }
        hls.destroy();
        onFatal();
    });
    hls.loadSource(url);
    hls.attachMedia(video);
    return () => hls.destroy();
};
