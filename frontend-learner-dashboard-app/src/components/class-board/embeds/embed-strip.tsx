import { useSyncExternalStore } from "react";
import { useTranslation } from "react-i18next";
import { CaretDown, CaretLeft, CaretRight, CaretUp, HandTap, Pause, Play } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { Slider } from "@/components/ui/slider";
import { cn } from "@/lib/utils";
import { embedCanInteract, embedControlGroup } from "../board-kinds";
import type { BoardEmbedKind } from "../board-scene";
import { formatClock, type BoardRuntime } from "../board-runtime";

interface EmbedStripProps {
  id: string;
  kind: BoardEmbedKind;
  title: string;
  runtime: BoardRuntime;
  /** "Use it": the item is above the drawing and takes taps itself. */
  interactive: boolean;
  onInteractive: (on: boolean) => void;
}

const ICON_BUTTON = "shrink-0 rounded-full hover:bg-neutral-50/10";

/**
 * The controls of one placed item, drawn above the ink (the players themselves
 * sit under it and never take the pointer): step a deck, turn a PDF's pages,
 * play / pause / seek a video or audio, scroll a page, move through a quiz,
 * and "use it" for an item with things to tap inside. Renders nothing until its player is ready.
 */
export function EmbedStrip({ id, kind, title, runtime, interactive, onInteractive }: EmbedStripProps) {
  const { t } = useTranslation("classBoard");
  const status = useSyncExternalStore(
    (listener) => runtime.subscribe(id, listener),
    () => runtime.getStatus(id),
    () => runtime.getStatus(id)
  );
  if (!status.ready || status.failed) return null;
  const controls = () => runtime.getControls(id);
  const group = embedControlGroup(kind);
  const label = title || t(`sections.kind.${kind}`);
  const useButton = embedCanInteract(kind) ? (
    <MyButton
      layoutVariant="icon"
      scale="large"
      buttonType="text"
      className={cn(ICON_BUTTON, interactive && "bg-primary-500 hover:bg-primary-500")}
      onClick={() => onInteractive(!interactive)}
      aria-pressed={interactive}
      aria-label={interactive ? t("embed.useDone") : t("embed.use")}
      title={interactive ? t("embed.useDone") : t("embed.use")}
    >
      <HandTap size={20} weight={interactive ? "fill" : "regular"} className="text-neutral-50" />
    </MyButton>
  ) : null;

  // A card, or an AI video: nothing to step — only "use it" where that applies.
  if (group === "none") {
    if (!useButton) return null;
    return (
      <div role="group" aria-label={label} className="flex items-center gap-1 rounded-full bg-neutral-900/80 p-1 shadow-lg backdrop-blur-sm">
        {useButton}
      </div>
    );
  }

  if (group === "scroll") {
    return (
      <div role="group" aria-label={label} className="flex items-center gap-1 rounded-full bg-neutral-900/80 p-1 shadow-lg backdrop-blur-sm">
        <MyButton
          layoutVariant="icon"
          scale="large"
          buttonType="text"
          className={ICON_BUTTON}
          onClick={() => controls()?.step(-1)}
          disable={!status.canScrollUp}
          aria-label={t("embed.scrollUp")}
        >
          <CaretUp size={20} className={status.canScrollUp ? "text-neutral-50" : "text-neutral-50/30"} />
        </MyButton>
        <MyButton
          layoutVariant="icon"
          scale="large"
          buttonType="text"
          className={ICON_BUTTON}
          onClick={() => controls()?.step(1)}
          disable={!status.canScrollDown}
          aria-label={t("embed.scrollDown")}
        >
          <CaretDown size={20} className={status.canScrollDown ? "text-neutral-50" : "text-neutral-50/30"} />
        </MyButton>
        {useButton}
      </div>
    );
  }

  if (group === "media") {
    const canPlay = !!controls()?.togglePlay;
    return (
      <div
        role="group"
        aria-label={label}
        className="flex w-full items-center gap-2 rounded-full bg-neutral-900/80 py-1 pe-4 ps-1 shadow-lg backdrop-blur-sm"
      >
        <MyButton
          layoutVariant="icon"
          scale="large"
          buttonType="text"
          className={ICON_BUTTON}
          onClick={() => controls()?.togglePlay?.()}
          disable={!canPlay}
          aria-label={status.playing ? t("embed.pause") : t("embed.play")}
        >
          {status.playing ? (
            <Pause size={20} weight="fill" className="text-neutral-50" />
          ) : (
            <Play size={20} weight="fill" className="text-neutral-50" />
          )}
        </MyButton>
        <Slider
          aria-label={t("embed.seek")}
          className="min-w-0 flex-1"
          min={0}
          max={Math.max(1, status.duration)}
          step={0.1}
          value={[Math.min(status.time, Math.max(1, status.duration))]}
          onValueChange={(value) => controls()?.seek?.(value[0] ?? 0)}
        />
        <span className="shrink-0 text-caption font-semibold tabular-nums text-neutral-50">
          {formatClock(status.time)} / {formatClock(status.duration)}
        </span>
        {useButton}
      </div>
    );
  }

  // A single question has nothing to step through.
  if (group === "question" && status.total <= 1) return null;
  const isDeck = kind === "deck";
  const isQuestion = group === "question";
  return (
    <div
      role="group"
      aria-label={label}
      className="flex items-center gap-1 rounded-full bg-neutral-900/80 p-1 shadow-lg backdrop-blur-sm"
    >
      <MyButton
        layoutVariant="icon"
        scale="large"
        buttonType="text"
        className={ICON_BUTTON}
        onClick={() => controls()?.step(-1)}
        disable={status.atStart}
        aria-label={t(isQuestion ? "embed.previousQuestion" : isDeck ? "embed.previousStep" : "embed.previousPage")}
      >
        <CaretLeft size={20} className={status.atStart ? "text-neutral-50/30" : "text-neutral-50"} />
      </MyButton>
      <span className="min-w-14 text-center text-caption font-semibold tabular-nums text-neutral-50">
        {t("embed.position", { current: status.current, total: status.total })}
      </span>
      <MyButton
        layoutVariant="icon"
        scale="large"
        buttonType="text"
        className={ICON_BUTTON}
        onClick={() => controls()?.step(1)}
        disable={status.atEnd}
        aria-label={t(isQuestion ? "embed.nextQuestion" : isDeck ? "embed.nextStep" : "embed.nextPage")}
      >
        <CaretRight size={20} className={status.atEnd ? "text-neutral-50/30" : "text-neutral-50"} />
      </MyButton>
    </div>
  );
}
