import { useCallback, useEffect, useRef, useState } from "react";
import { getPublicUrl } from "@/services/upload_file";
import { initialVideoTime, isPlayableVideoSource, type VideoEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { EmbedLoading, UnavailableCard } from "./unavailable-card";

/** A step from the strip's arrows. */
export const VIDEO_STEP_SECONDS = 5;
/** One retry with a fresh link when playback fails (a signed link may have expired). */
const MAX_URL_RETRIES = 1;

/**
 * An uploaded video on the board: a bare <video> with no chrome of its own,
 * driven from the board's strip. Opens paused at the saved time. No native
 * controls, so there is no download or picture-in-picture entry.
 */
export function VideoEmbed({ id, data, runtime }: { id: string; data: VideoEmbedData; runtime: BoardRuntime }) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const resumeAt = useRef(data.state.t);
  const restored = useRef(false);
  const retries = useRef(0);
  const [url, setUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(!isPlayableVideoSource(data.source));
  const [attempt, setAttempt] = useState(0);
  const fileId = data.source.url;

  const fail = useCallback(() => {
    setFailed(true);
    runtime.publish(id, { failed: true, ready: false, playing: false });
  }, [id, runtime]);

  useEffect(() => {
    if (!isPlayableVideoSource(data.source)) return;
    let cancelled = false;
    setUrl(null);
    getPublicUrl(fileId).then(
      (resolved) => {
        if (cancelled) return;
        if (resolved && typeof resolved === "string") setUrl(resolved);
        else fail();
      },
      () => {
        if (!cancelled) fail();
      }
    );
    return () => {
      cancelled = true;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [fileId, attempt, fail]);

  const publish = useCallback(() => {
    const video = videoRef.current;
    if (!video || !restored.current) return;
    const duration = Number.isFinite(video.duration) ? video.duration : 0;
    const time = video.currentTime || 0;
    resumeAt.current = time;
    runtime.publish(id, {
      ready: video.readyState >= 1,
      failed: false,
      atStart: time <= 0,
      atEnd: duration > 0 && time >= duration,
      playing: !video.paused && !video.ended,
      time,
      duration,
    });
  }, [id, runtime]);

  // Follow the <video> element.
  useEffect(() => {
    const video = videoRef.current;
    if (!video || !url) return undefined;
    restored.current = false;
    const onMeta = () => {
      if (restored.current) return;
      const start = initialVideoTime({ t: resumeAt.current }, video.duration);
      if (start > 0) video.currentTime = start;
      restored.current = true;
      publish();
    };
    const events = ["durationchange", "timeupdate", "play", "pause", "seeked", "ended"] as const;
    video.addEventListener("loadedmetadata", onMeta);
    events.forEach((name) => video.addEventListener(name, publish));
    if (video.readyState >= 1) onMeta();
    return () => {
      video.removeEventListener("loadedmetadata", onMeta);
      events.forEach((name) => video.removeEventListener(name, publish));
    };
  }, [url, publish]);

  useEffect(() => {
    const seek = (seconds: number) => {
      const video = videoRef.current;
      if (!video) return;
      const duration = Number.isFinite(video.duration) ? video.duration : 0;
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
        // A pause while play() is pending rejects with AbortError — harmless.
        if (video.paused || video.ended) video.play().catch(() => undefined);
        else video.pause();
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
      fail();
    }
  }, [fail]);

  if (failed) return <UnavailableCard title={data.title} />;
  if (!url) return <EmbedLoading />;
  return (
    <div className="size-full overflow-hidden bg-black">
      <video
        key={url}
        ref={videoRef}
        src={url}
        className="block size-full object-contain"
        playsInline
        preload="metadata"
        controlsList="nodownload noremoteplayback"
        disablePictureInPicture
        onError={onError}
      />
    </div>
  );
}
