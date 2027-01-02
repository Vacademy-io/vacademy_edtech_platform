import React, { useEffect, useRef } from "react";
import YouTube, { type YouTubePlayer } from "react-youtube";
import VimeoPlayer, { type VimeoUrl } from "@vimeo/player";
import { previewVideoOf } from "../../$courseId/-utils/course-page-content";

/**
 * A free lesson's video, stopped at the institute's limit.
 *
 * The limit lives in the player only: YouTube, Vimeo and the file host serve
 * the whole video to anyone who has its address. The admin is told so.
 */
export const FreeLessonVideo: React.FC<{
  url: string;
  title: string;
  limitSeconds: number | null;
  /** The limit was reached, or the video ended. */
  onFinished: () => void;
}> = ({ url, title, limitSeconds, onFinished }) => {
  const youtube = useRef<YouTubePlayer | null>(null);
  const vimeoHost = useRef<HTMLDivElement>(null);
  const finished = useRef(onFinished);
  finished.current = onFinished;
  const video = previewVideoOf(url);
  const kind = video?.kind;
  const id = video && "id" in video ? video.id : "";

  // YouTube has no time event: look twice a second while it is on screen.
  useEffect(() => {
    if (kind !== "youtube" || !limitSeconds) return;
    const timer = window.setInterval(() => {
      const player = youtube.current;
      if (!player) return;
      void Promise.resolve(player.getCurrentTime())
        .then((seconds) => {
          if (typeof seconds !== "number" || seconds < limitSeconds) return;
          window.clearInterval(timer);
          void player.pauseVideo();
          finished.current();
        })
        .catch(() => {
          /* the player went away */
        });
    }, 500);
    return () => window.clearInterval(timer);
  }, [kind, limitSeconds, id]);

  useEffect(() => {
    if (kind !== "vimeo" || !vimeoHost.current) return;
    let over = false;
    const finish = () => {
      if (over) return;
      over = true;
      void player.pause().catch(() => undefined);
      finished.current();
    };
    const player = new VimeoPlayer(vimeoHost.current, { url: url as VimeoUrl, responsive: true, autoplay: true });
    player.on("timeupdate", ({ seconds }: { seconds: number }) => {
      if (limitSeconds && seconds >= limitSeconds) finish();
    });
    player.on("ended", finish);
    return () => {
      void player.destroy().catch(() => undefined);
    };
  }, [kind, url, limitSeconds]);

  if (kind === "youtube") {
    return (
      <YouTube
        videoId={id}
        title={title}
        className="absolute inset-0"
        iframeClassName="size-full"
        opts={{
          host: "https://www.youtube-nocookie.com",
          width: "100%",
          height: "100%",
          playerVars: { autoplay: 1, rel: 0, playsinline: 1 },
        }}
        onReady={(e) => {
          youtube.current = e.target;
        }}
        onEnd={() => finished.current()}
      />
    );
  }
  if (kind === "vimeo") return <div ref={vimeoHost} title={title} className="absolute inset-0 flex items-center [&>div]:w-full" />;
  return (
    <video
      src={url}
      title={title}
      controls
      autoPlay
      playsInline
      controlsList="nodownload"
      className="absolute inset-0 size-full"
      onTimeUpdate={(e) => {
        const el = e.currentTarget;
        if (!limitSeconds || el.currentTime < limitSeconds) return;
        el.pause();
        finished.current();
      }}
      onEnded={() => finished.current()}
    />
  );
};
