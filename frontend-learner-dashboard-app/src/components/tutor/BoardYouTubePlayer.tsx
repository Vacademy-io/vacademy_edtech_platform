import { useCallback, useEffect, useRef, useState } from "react";
import YouTube, { type YouTubeEvent, type YouTubePlayer } from "react-youtube";
import {
  ArrowClockwise, ArrowCounterClockwise, ArrowsIn, ArrowsOut, CircleNotch, Pause, Play,
} from "@phosphor-icons/react";
import { Slider } from "@/components/ui/slider";
import { cn } from "@/lib/utils";
import { getYouTubeBridgeHost, getYouTubeEmbedOrigin } from "@/utils/youtube-embed";
import { CHROME_PAD, WIDE, fetchVideoRatio, fitInside, formatClock } from "./board-youtube";

const SPEEDS = [1, 1.25, 1.5, 1.75, 2, 0.75];
const SKIP_SECONDS = 10;
/** A play that has not started by now was refused (phones do this): offer the button again. */
const PLAY_TIMEOUT_MS = 10_000;

const UNSTARTED = -1;
const ENDED = 0;
const PLAYING = 1;
const PAUSED = 2;
const BUFFERING = 3;

type Phase = "idle" | "loading" | "playing" | "paused" | "ended" | "error";

/** No focus inside, by Tab or by screen reader. Set by hand: the app's React types do not know `inert`. */
const shutOut = (el: HTMLElement | null) => void el?.setAttribute("inert", "");

/** The shared Slider keeps its label on the wrapper; the part that takes focus needs it. */
const nameSlider = (el: HTMLElement | null) =>
  void el?.querySelector('[role="slider"]')?.setAttribute("aria-label", "Position in the video");

/**
 * A YouTube lesson on the tutor's board, without a way out to YouTube.
 *
 * Institutes teach with unlisted videos, so the learner must not be handed the
 * title, the channel or "Watch on YouTube". YouTube has no option for that:
 *  - the frame takes no clicks, no focus and no right-click; the buttons are ours;
 *  - the frame is taller than the window it shows through, so the title bar and
 *    the logo, which YouTube pins to the frame's edges, fall outside it;
 *  - our own cover is on top whenever YouTube shows its start, end or error page.
 *
 * This keeps the link out of sight. It is not copy protection: the video id is
 * still in the page for anyone who opens the browser's developer tools.
 */
export const BoardYouTubePlayer: React.FC<{ videoId: string }> = ({ videoId }) => {
  const rootRef = useRef<HTMLDivElement>(null);
  const stageRef = useRef<HTMLDivElement>(null);
  const playerRef = useRef<YouTubePlayer | null>(null);
  const wantsPlayRef = useRef(false);
  const seekingRef = useRef(false);

  const [phase, setPhase] = useState<Phase>("idle");
  const [ratio, setRatio] = useState<number | null>(null);
  const [stage, setStage] = useState({ width: 0, height: 0 });
  const [time, setTime] = useState(0);
  const [duration, setDuration] = useState(0);
  const [speed, setSpeed] = useState(1);
  const [nativeFull, setNativeFull] = useState(false);
  const [pseudoFull, setPseudoFull] = useState(false);
  const full = nativeFull || pseudoFull;

  useEffect(() => {
    let gone = false;
    void fetchVideoRatio(videoId).then((r) => {
      if (!gone) setRatio(r);
    });
    return () => {
      gone = true;
    };
  }, [videoId]);

  useEffect(() => {
    const el = stageRef.current;
    if (!el) return;
    const measure = () => setStage({ width: el.clientWidth, height: el.clientHeight });
    measure();
    const observer = new ResizeObserver(measure);
    observer.observe(el);
    return () => observer.disconnect();
  }, []);

  useEffect(() => {
    if (phase !== "playing") return;
    const timer = window.setInterval(() => {
      const p = playerRef.current;
      if (!p || seekingRef.current) return;
      void Promise.resolve(p.getCurrentTime())
        .then((s) => {
          if (typeof s === "number" && !seekingRef.current) setTime(s);
        })
        .catch(() => undefined);
    }, 250);
    return () => window.clearInterval(timer);
  }, [phase]);

  useEffect(() => {
    if (phase !== "loading") return;
    const timer = window.setTimeout(() => {
      wantsPlayRef.current = false;
      setPhase("idle");
    }, PLAY_TIMEOUT_MS);
    return () => window.clearTimeout(timer);
  }, [phase]);

  useEffect(() => {
    const onChange = () => setNativeFull(!!rootRef.current && document.fullscreenElement === rootRef.current);
    document.addEventListener("fullscreenchange", onChange);
    return () => document.removeEventListener("fullscreenchange", onChange);
  }, []);

  useEffect(() => {
    if (!pseudoFull) return;
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") setPseudoFull(false);
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [pseudoFull]);

  const readDuration = useCallback((p: YouTubePlayer) => {
    void Promise.resolve(p.getDuration())
      .then((s) => {
        if (typeof s === "number" && s > 0) setDuration(s);
      })
      .catch(() => undefined);
  }, []);

  const onReady = (e: YouTubeEvent) => {
    playerRef.current = e.target;
    readDuration(e.target);
    const frame = e.target.getIframe() as unknown as HTMLIFrameElement | Promise<HTMLIFrameElement>;
    void Promise.resolve(frame).then((f) => f?.setAttribute("tabindex", "-1")).catch(() => undefined);
    if (wantsPlayRef.current) void e.target.playVideo();
  };

  const onStateChange = (e: YouTubeEvent<number>) => {
    switch (e.data) {
      case PLAYING:
        wantsPlayRef.current = false;
        readDuration(e.target);
        setPhase("playing");
        break;
      case PAUSED:
        setPhase((p) => (p === "ended" ? p : "paused"));
        break;
      case ENDED:
        setPhase("ended");
        break;
      case BUFFERING:
      case UNSTARTED:
      default:
        break;
    }
  };

  const play = () => {
    // The cover stays until YouTube says it is playing; a paused picture has no cover.
    if (phase !== "paused") setPhase("loading");
    if (phase === "ended") setTime(0);
    wantsPlayRef.current = true;
    void playerRef.current?.playVideo();
  };

  const toggle = () => {
    if (phase === "loading" || phase === "error") return;
    if (phase === "playing") void playerRef.current?.pauseVideo();
    else play();
  };

  const seekTo = (seconds: number) => {
    const target = Math.max(0, Math.min(duration || 0, seconds));
    setTime(target);
    void playerRef.current?.seekTo(target, true);
  };

  const nextSpeed = () => {
    const next = SPEEDS[(SPEEDS.indexOf(speed) + 1) % SPEEDS.length] ?? 1;
    setSpeed(next);
    void playerRef.current?.setPlaybackRate(next);
  };

  const toggleFull = async () => {
    if (pseudoFull) return setPseudoFull(false);
    if (document.fullscreenElement) return void document.exitFullscreen();
    const el = rootRef.current;
    // iPhones have no full screen for page elements: fill the window instead.
    if (!el?.requestFullscreen) return setPseudoFull(true);
    try {
      await el.requestFullscreen();
    } catch {
      setPseudoFull(true);
    }
  };

  const picture = fitInside(stage, ratio ?? WIDE);
  // Without the video's real shape the extra height could cut into the picture.
  const pad = ratio ? CHROME_PAD : 0;
  const covered = phase === "idle" || phase === "loading" || phase === "ended" || phase === "error";
  const canSeek = duration > 0 && (phase === "playing" || phase === "paused");
  const control = "flex size-9 shrink-0 items-center justify-center rounded-full text-white hover:bg-white/20 disabled:opacity-40";

  return (
    <div
      ref={rootRef}
      // The board is a live region: a ticking clock must not be read out.
      aria-live="off"
      role="group"
      aria-label="Lesson video"
      onContextMenu={(e) => e.preventDefault()}
      className={cn("flex w-full flex-col bg-black font-sans text-white", pseudoFull && "fixed inset-0 z-50", full && "h-full")}
    >
      <div ref={stageRef} className={cn("relative w-full overflow-hidden", full ? "min-h-0 flex-1" : "tb-video-stage")}>
        <div
          ref={shutOut}
          className="pointer-events-none absolute left-1/2 top-1/2 -translate-x-1/2 -translate-y-1/2 overflow-hidden"
          // Measured sizes, not design values: the video's own shape inside the stage.
          style={{ width: picture.width, height: picture.height }}
        >
          <div className="absolute inset-x-0" style={{ top: -pad, height: picture.height + pad * 2 }}>
            <YouTube
              videoId={videoId}
              title="Lesson video"
              className="size-full"
              iframeClassName="size-full"
              opts={{
                host: getYouTubeBridgeHost() ?? "https://www.youtube-nocookie.com",
                width: "100%",
                height: "100%",
                playerVars: {
                  controls: 0,
                  disablekb: 1,
                  fs: 0,
                  iv_load_policy: 3,
                  rel: 0,
                  playsinline: 1,
                  origin: getYouTubeEmbedOrigin(),
                },
              }}
              onReady={onReady}
              onStateChange={onStateChange}
              onError={() => setPhase("error")}
            />
          </div>
        </div>

        {covered && (
          <img
            src={`https://i.ytimg.com/vi/${videoId}/hqdefault.jpg`}
            alt=""
            className="absolute inset-0 size-full bg-black object-cover"
          />
        )}

        {phase === "error" ? (
          <p className="absolute inset-0 flex items-center justify-center bg-black/80 p-4 text-center text-sm">
            This video cannot be played here. Please tell your teacher.
          </p>
        ) : (
          <button
            type="button"
            onClick={toggle}
            aria-label={phase === "playing" ? "Pause the video" : phase === "ended" ? "Watch again" : "Play the video"}
            className="absolute inset-0 flex size-full items-center justify-center"
          >
            {phase !== "playing" && (
              <span className="flex size-16 items-center justify-center rounded-full bg-primary-500 text-white shadow-lg">
                {phase === "loading" ? (
                  <CircleNotch size={32} className="animate-spin" />
                ) : phase === "ended" ? (
                  <ArrowClockwise size={32} weight="bold" />
                ) : (
                  <Play size={32} weight="fill" />
                )}
              </span>
            )}
          </button>
        )}
      </div>

      <div className="flex flex-col gap-1 px-3 pb-2 pt-3">
        <Slider
          ref={nameSlider}
          min={0}
          max={Math.max(1, Math.floor(duration))}
          step={1}
          value={[Math.min(time, Math.max(1, duration))]}
          disabled={!canSeek}
          onValueChange={([s]) => {
            seekingRef.current = true;
            setTime(s ?? 0);
          }}
          onValueCommit={([s]) => {
            seekingRef.current = false;
            seekTo(s ?? 0);
          }}
        />
        <div className="flex items-center gap-1">
          <button type="button" className={control} onClick={toggle} disabled={phase === "loading" || phase === "error"} aria-label={phase === "playing" ? "Pause" : "Play"}>
            {phase === "playing" ? <Pause size={20} weight="fill" /> : <Play size={20} weight="fill" />}
          </button>
          <button type="button" className={control} onClick={() => seekTo(time - SKIP_SECONDS)} disabled={!canSeek} aria-label="Back 10 seconds">
            <ArrowCounterClockwise size={20} />
          </button>
          <button type="button" className={control} onClick={() => seekTo(time + SKIP_SECONDS)} disabled={!canSeek} aria-label="Forward 10 seconds">
            <ArrowClockwise size={20} />
          </button>
          <span className="whitespace-nowrap px-1 text-xs tabular-nums">
            {formatClock(time)} / {formatClock(duration)}
          </span>
          <span className="flex-1" />
          <button type="button" className={cn(control, "text-xs font-semibold")} onClick={nextSpeed} disabled={!canSeek} aria-label={`Speed ${speed}x`}>
            {speed}x
          </button>
          <button type="button" className={control} onClick={() => void toggleFull()} aria-label={full ? "Exit full screen" : "Full screen"}>
            {full ? <ArrowsIn size={20} /> : <ArrowsOut size={20} />}
          </button>
        </div>
      </div>
    </div>
  );
};
