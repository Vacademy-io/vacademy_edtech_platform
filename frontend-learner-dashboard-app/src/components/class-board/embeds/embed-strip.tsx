import { useSyncExternalStore } from "react";
import { useTranslation } from "react-i18next";
import { CaretLeft, CaretRight, Pause, Play } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { Slider } from "@/components/ui/slider";
import type { BoardEmbedKind } from "../board-scene";
import { formatClock, type BoardRuntime } from "../board-runtime";

interface EmbedStripProps {
  id: string;
  kind: BoardEmbedKind;
  title: string;
  runtime: BoardRuntime;
}

const ICON_BUTTON = "shrink-0 rounded-full hover:bg-neutral-50/10";

/**
 * The controls of one placed item, drawn above the ink (the players themselves
 * sit under it and never take the pointer): step a deck, turn a PDF's pages,
 * play / pause / seek a video. Renders nothing until its player is ready.
 */
export function EmbedStrip({ id, kind, title, runtime }: EmbedStripProps) {
  const { t } = useTranslation("classBoard");
  const status = useSyncExternalStore(
    (listener) => runtime.subscribe(id, listener),
    () => runtime.getStatus(id),
    () => runtime.getStatus(id)
  );
  if (!status.ready || status.failed) return null;
  const controls = () => runtime.getControls(id);

  if (kind === "video") {
    return (
      <div
        role="group"
        aria-label={title || t("sections.kind.video")}
        className="flex w-full items-center gap-2 rounded-full bg-neutral-900/80 py-1 pe-4 ps-1 shadow-lg backdrop-blur-sm"
      >
        <MyButton
          layoutVariant="icon"
          scale="large"
          buttonType="text"
          className={ICON_BUTTON}
          onClick={() => controls()?.togglePlay?.()}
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
      </div>
    );
  }

  const isDeck = kind === "deck";
  return (
    <div
      role="group"
      aria-label={title || t(isDeck ? "sections.kind.deck" : "sections.kind.pdf")}
      className="flex items-center gap-1 rounded-full bg-neutral-900/80 p-1 shadow-lg backdrop-blur-sm"
    >
      <MyButton
        layoutVariant="icon"
        scale="large"
        buttonType="text"
        className={ICON_BUTTON}
        onClick={() => controls()?.step(-1)}
        disable={status.atStart}
        aria-label={isDeck ? t("embed.previousStep") : t("embed.previousPage")}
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
        aria-label={isDeck ? t("embed.nextStep") : t("embed.nextPage")}
      >
        <CaretRight size={20} className={status.atEnd ? "text-neutral-50/30" : "text-neutral-50"} />
      </MyButton>
    </div>
  );
}
