import { useEffect, useState, type RefObject } from "react";
import { createPortal } from "react-dom";
import { useTranslation } from "react-i18next";
import { CaretLeft, CaretRight, CircleNotch, Pause, Play, SpeakerHigh, X } from "@phosphor-icons/react";
import { toast } from "sonner";
import { cn } from "@/lib/utils";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import { slideSource, textSource } from "@/lib/read-aloud/sources";
import {
  changeRate,
  pauseReading,
  resumeReading,
  skipReading,
  startReading,
  stopReading,
  useReadAloud,
  type ReadAloudVoice,
} from "@/lib/read-aloud/player";

let voiceCache: ReadAloudVoice | null = null;

/** The institute's read-aloud voice; null while it is off (the default). */
export function useReadAloudVoice(): ReadAloudVoice | null {
  const [voice, setVoice] = useState(voiceCache);
  useEffect(() => {
    getStudentDisplaySettings(false)
      .then((settings) => {
        const saved = settings?.readAloud;
        voiceCache = saved?.enabled === true ? (saved.voice ?? "FREE") : null;
        setVoice(voiceCache);
      })
      .catch(() => {});
  }, []);
  return voice;
}

const ROUND =
  "inline-flex size-9 items-center justify-center rounded-full text-foreground transition-colors hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-40";

/** "Listen" beside a selection, in the selection pill. */
export function ListenToSelection({
  text,
  voice,
  slideId,
  onDone,
}: {
  text: string;
  voice: ReadAloudVoice;
  slideId?: string;
  onDone: () => void;
}) {
  const { t, i18n } = useTranslation("studyContent");
  return (
    <button
      type="button"
      onClick={() => {
        void startReading({
          what: "selection",
          load: () => textSource(text),
          voice,
          slideId,
          uiLanguage: i18n.language,
        });
        onDone();
      }}
      className="inline-flex h-8 items-center gap-1 whitespace-nowrap rounded-full px-2 text-caption font-medium text-foreground transition-colors hover:bg-muted focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
    >
      <SpeakerHigh aria-hidden className="size-3.5" />
      {t("readAloud.listen")}
    </button>
  );
}

/** "Listen" for the whole slide, in the viewer's header. */
export function ListenButton({
  contentRef,
  voice,
  slideId,
  isPdf,
}: {
  contentRef: RefObject<HTMLElement | null>;
  voice: ReadAloudVoice;
  slideId?: string;
  isPdf: boolean;
}) {
  const { t, i18n } = useTranslation("studyContent");
  const active = useReadAloud((s) => s.status !== "idle" && s.what === "slide");
  return (
    <button
      type="button"
      aria-pressed={active}
      onClick={() => {
        if (active) {
          stopReading();
          return;
        }
        void startReading({
          what: "slide",
          load: async () => (contentRef.current ? slideSource(contentRef.current, isPdf) : null),
          voice,
          slideId,
          uiLanguage: i18n.language,
        });
      }}
      className={cn(
        "inline-flex items-center gap-1 rounded-md border px-2 py-1 text-xs font-medium transition-colors",
        active
          ? "border-primary-300 bg-primary-50 text-primary-500"
          : "border-neutral-200 bg-white text-neutral-600 hover:border-neutral-300 hover:bg-neutral-50",
      )}
    >
      <SpeakerHigh size={12} aria-hidden />
      <span>{active ? t("readAloud.stop") : t("readAloud.listen")}</span>
    </button>
  );
}

/** The player. Shown while something is being read; ends when the slide changes. */
export function ReadAloudPlayer({ slideId }: { slideId?: string }) {
  const { t } = useTranslation("studyContent");
  const { status, index, total, page, openEnded, rate, problem } = useReadAloud();

  useEffect(() => stopReading, [slideId]);

  useEffect(() => {
    if (!problem) return;
    toast.error(t(problem === "empty" ? "readAloud.nothing" : "readAloud.failed"));
    useReadAloud.setState({ problem: null });
  }, [problem, t]);

  if (status === "idle") return null;
  const paused = status === "paused";
  return createPortal(
    <div
      role="region"
      aria-label={t("readAloud.player")}
      data-no-read
      className="fixed inset-x-0 bottom-32 z-50 mx-auto flex w-fit items-center gap-1 rounded-full border border-border bg-card p-1 text-card-foreground shadow-lg motion-safe:animate-in motion-safe:fade-in sm:bottom-6"
    >
      <button
        type="button"
        className={ROUND}
        aria-label={t("readAloud.back")}
        disabled={index === 0}
        onClick={() => skipReading(-1)}
      >
        <CaretLeft size={18} className="rtl:rotate-180" />
      </button>
      <button
        type="button"
        aria-label={paused ? t("readAloud.play") : t("readAloud.pause")}
        onClick={paused ? resumeReading : pauseReading}
        className="inline-flex size-10 items-center justify-center rounded-full bg-primary-500 text-white transition-colors hover:bg-primary-400 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        {status === "loading" ? (
          <CircleNotch size={18} className="motion-safe:animate-spin" />
        ) : paused ? (
          <Play size={18} weight="fill" />
        ) : (
          <Pause size={18} weight="fill" />
        )}
      </button>
      <button
        type="button"
        className={ROUND}
        aria-label={t("readAloud.forward")}
        disabled={!openEnded && index >= total - 1}
        onClick={() => skipReading(1)}
      >
        <CaretRight size={18} className="rtl:rotate-180" />
      </button>
      <span className="min-w-16 px-1 text-center text-caption tabular-nums text-muted-foreground">
        {page !== null
          ? t("readAloud.page", { page: page + 1 })
          : total > 0
            ? `${index + 1} / ${total}`
            : "…"}
      </span>
      <button
        type="button"
        onClick={changeRate}
        aria-label={t("readAloud.speed", { rate })}
        className={cn(ROUND, "w-12 text-caption font-semibold tabular-nums")}
      >
        {rate}×
      </button>
      <button type="button" className={ROUND} aria-label={t("readAloud.stop")} onClick={stopReading}>
        <X size={18} />
      </button>
    </div>,
    document.body,
  );
}
