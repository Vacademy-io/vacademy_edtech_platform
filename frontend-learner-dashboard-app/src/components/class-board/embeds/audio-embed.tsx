import { useCallback, useEffect, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { SpeakerHigh } from "@phosphor-icons/react";
import { getPublicUrl } from "@/services/upload_file";
import { initialVideoTime, type AudioEmbedData } from "../board-scene";
import type { BoardRuntime } from "../board-runtime";
import { EmbedLoading, UnavailableCard } from "./unavailable-card";

const STEP_SECONDS = 5;
/** One retry with a fresh link when playback fails (a signed link may have expired). */
const MAX_URL_RETRIES = 1;

/**
 * An audio slide on the board: a compact card with its title. Played, paused
 * and scrubbed from the item's strip; opens paused at the saved time.
 */
export function AudioEmbed({ id, data, runtime }: { id: string; data: AudioEmbedData; runtime: BoardRuntime }) {
  const { t } = useTranslation("classBoard");
  const audioRef = useRef<HTMLAudioElement>(null);
  const resumeAt = useRef(data.state.t);
  const restored = useRef(false);
  const retries = useRef(0);
  const [url, setUrl] = useState<string | null>(null);
  const [failed, setFailed] = useState(false);
  const [attempt, setAttempt] = useState(0);
  const source = data.source.url;

  const fail = useCallback(() => {
    setFailed(true);
    runtime.publish(id, { failed: true, ready: false, playing: false });
  }, [id, runtime]);

  useEffect(() => {
    let cancelled = false;
    setUrl(null);
    getPublicUrl(source).then(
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
  }, [source, attempt, fail]);

  const publish = useCallback(() => {
    const audio = audioRef.current;
    if (!audio || !restored.current) return;
    const duration = Number.isFinite(audio.duration) ? audio.duration : 0;
    const time = audio.currentTime || 0;
    resumeAt.current = time;
    runtime.publish(id, {
      ready: audio.readyState >= 1,
      failed: false,
      atStart: time <= 0,
      atEnd: duration > 0 && time >= duration,
      playing: !audio.paused && !audio.ended,
      time,
      duration,
    });
  }, [id, runtime]);

  useEffect(() => {
    const audio = audioRef.current;
    if (!audio || !url) return undefined;
    restored.current = false;
    const onMeta = () => {
      if (restored.current) return;
      const start = initialVideoTime({ t: resumeAt.current }, audio.duration);
      if (start > 0) audio.currentTime = start;
      restored.current = true;
      publish();
    };
    const events = ["durationchange", "timeupdate", "play", "pause", "seeked", "ended"] as const;
    audio.addEventListener("loadedmetadata", onMeta);
    events.forEach((name) => audio.addEventListener(name, publish));
    if (audio.readyState >= 1) onMeta();
    return () => {
      audio.removeEventListener("loadedmetadata", onMeta);
      events.forEach((name) => audio.removeEventListener(name, publish));
    };
  }, [url, publish]);

  useEffect(() => {
    const seek = (seconds: number) => {
      const audio = audioRef.current;
      if (!audio) return;
      const duration = Number.isFinite(audio.duration) ? audio.duration : 0;
      audio.currentTime = Math.min(duration || seconds, Math.max(0, seconds));
    };
    runtime.setControls(id, {
      step: (delta) => {
        const audio = audioRef.current;
        if (audio) seek(audio.currentTime + delta * STEP_SECONDS);
      },
      togglePlay: () => {
        const audio = audioRef.current;
        if (!audio) return;
        // A pause while play() is pending rejects with AbortError — harmless.
        if (audio.paused || audio.ended) audio.play().catch(() => undefined);
        else audio.pause();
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
    <div className="flex size-full items-center gap-4 overflow-hidden rounded-lg bg-neutral-900 p-4 text-neutral-50">
      <span className="flex size-14 shrink-0 items-center justify-center rounded-full bg-neutral-50/15">
        <SpeakerHigh size={30} aria-hidden />
      </span>
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        <span className="text-caption font-semibold uppercase text-neutral-400">{t("sections.kind.audio")}</span>
        <span className="line-clamp-2 break-words text-subtitle font-semibold">
          {data.title || t("sections.kind.audio")}
        </span>
      </span>
      {/* eslint-disable-next-line jsx-a11y/media-has-caption */}
      <audio
        key={url}
        ref={audioRef}
        src={url}
        preload="metadata"
        controlsList="nodownload noremoteplayback"
        onError={onError}
      />
    </div>
  );
}
