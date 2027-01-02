import { useEffect, useRef, useState } from "react";
import { CornersIn, CornersOut, Screencast } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { useSpeakerName } from "./SpeakerTile";
import { SeenStrip } from "./Strip";

/** A screen is being shared with the class: by this person ("mine"), or by whoever is speaking to it ("theirs"). */
export function screenShared(controller: Pick<AiClassController, "speakerView" | "assist">): "mine" | "theirs" | null {
  const { floor, publishing } = controller.assist;
  if (floor === "mine") return publishing.screen ? "mine" : null;
  return controller.speakerView.screen ? "theirs" : null;
}

/** Others may be looking at this very screen: it is shared from here, or in the meeting the class is given in. */
export const othersMaySee = (controller: Pick<AiClassController, "speakerView" | "assist" | "meeting">): boolean =>
  screenShared(controller) === "mine" || controller.meeting?.sharing === true;

interface ScreenStageProps {
  controller: Pick<AiClassController, "state" | "speakerView" | "assist" | "seen">;
  shared: "mine" | "theirs";
  /** The stage has corners (it does not fill the window from edge to edge). */
  rounded?: boolean;
}

/**
 * The speaker's shared screen, in the board's place. Whoever shares it is not
 * shown their own screen again (a picture inside a picture, without end): they
 * are told it is on, and can stop it from here.
 */
export const ScreenStage: React.FC<ScreenStageProps> = ({ controller, shared, rounded }) => {
  const { t } = useTranslation("aiClass");
  const name = useSpeakerName(controller);
  const { mountScreen } = controller.speakerView;
  const frame = useRef<HTMLDivElement>(null);
  const box = useRef<HTMLDivElement>(null);
  const [full, setFull] = useState(false);
  const canFill = typeof document !== "undefined" && Boolean(document.fullscreenEnabled);

  useEffect(() => {
    if (shared !== "theirs") return;
    mountScreen(box.current);
    return () => mountScreen(null);
  }, [shared, mountScreen]);
  useEffect(() => {
    const changed = () => setFull(document.fullscreenElement !== null && document.fullscreenElement === frame.current);
    document.addEventListener("fullscreenchange", changed);
    return () => document.removeEventListener("fullscreenchange", changed);
  }, []);

  if (shared === "mine") {
    return (
      <div className={cn("absolute inset-0 grid place-items-center bg-primary-50 p-4 sm:p-6", rounded && "rounded-2xl")}>
        <div role="status" className="flex max-w-md flex-col items-center gap-3 text-center">
          <Screencast size={48} weight="duotone" className="text-primary-500" aria-hidden="true" />
          <h2 className="text-h3 font-semibold text-foreground">{t("screen.mineTitle")}</h2>
          <p className="text-body text-muted-foreground">{t("screen.mineBody")}</p>
          <MyButton type="button" buttonType="secondary" onClick={() => void controller.assist.setScreen(false)} className="min-h-11 gap-2">
            {t("screen.stop")}
          </MyButton>
        </div>
      </div>
    );
  }

  const toggleFull = () => {
    if (document.fullscreenElement) void document.exitFullscreen().catch(() => undefined);
    else void frame.current?.requestFullscreen?.().catch(() => undefined);
  };
  return (
    <div ref={frame} className={cn("absolute inset-0 overflow-hidden bg-muted", rounded && !full && "rounded-2xl")}>
      <div ref={box} role="img" aria-label={t("screen.label", { name: name ?? t("speaker.fallbackName") })} className="size-full" />
      {canFill && (
        <MyButton
          type="button"
          buttonType="secondary"
          layoutVariant="icon"
          scale="large"
          onClick={toggleFull}
          aria-label={t(full ? "screen.leaveFull" : "screen.full")}
          title={t(full ? "screen.leaveFull" : "screen.full")}
          className="absolute end-2 top-2 size-11 shadow-sm"
        >
          {full ? <CornersIn size={20} aria-hidden="true" /> : <CornersOut size={20} aria-hidden="true" />}
        </MyButton>
      )}
      {/* Nothing else of the class is on the screen now, its notices included. */}
      {full && controller.seen && <SeenStrip full />}
    </div>
  );
};
