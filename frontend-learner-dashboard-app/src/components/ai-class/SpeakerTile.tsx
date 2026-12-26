import { useEffect, useRef } from "react";
import { useTranslation } from "react-i18next";

import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { SpeakingBars, TeacherTile } from "./TeacherTile";

/** The name the room uses for whoever speaks to it. */
export function useSpeakerName(controller: Pick<AiClassController, "state">): string | null {
  const { t } = useTranslation("aiClass");
  const { speaker } = controller.state;
  if (!speaker) return null;
  return speaker.name.trim() || t("speaker.fallbackName");
}

/**
 * There is a picture of the speaker to show on this device: somebody else's camera as it arrives, or
 * this person's own while they are the one speaking to the class.
 */
export function speakerSeen(controller: Pick<AiClassController, "speakerView" | "assist">): boolean {
  const { floor, publishing } = controller.assist;
  return floor === "mine" ? publishing.camera : controller.speakerView.video;
}

interface SpeakerTileProps {
  controller: Pick<AiClassController, "state" | "speakerView" | "assist">;
  /**
   * Their picture goes here (there is one place for it at a time). Without it,
   * or when they chose not to be seen, the tile shows their initial.
   */
  picture?: boolean;
  /** Name and "speaking to the class" written on the tile. */
  label?: boolean;
  /** For a tile too small for a round initial of the usual size. */
  compact?: boolean;
  className?: string;
}

/**
 * The member of staff who is speaking to the class in place of the AI teacher:
 * their camera when they show it, their initial when they do not. Nobody else
 * in the room is ever shown.
 */
export const SpeakerTile: React.FC<SpeakerTileProps> = ({ controller, picture = true, label, compact, className }) => {
  const { t } = useTranslation("aiClass");
  const name = useSpeakerName(controller);
  // Whoever is speaking sees their own camera here, as the class sees it: nothing shows more plainly who has the room.
  const mine = controller.assist.floor === "mine";
  const mount = mine ? controller.assist.mountOwn : controller.speakerView.mount;
  const video = speakerSeen(controller);
  const box = useRef<HTMLDivElement>(null);
  const speaking = name !== null;
  useEffect(() => {
    if (!picture || !speaking) return;
    mount(box.current);
    return () => mount(null);
  }, [picture, speaking, mount]);
  if (name === null) return null;
  const seen = picture && video;
  return (
    <div className={cn("overflow-hidden border-2 border-success-500 bg-card", className)}>
      <div ref={box} aria-hidden="true" className={cn("absolute inset-0 transition-opacity duration-slow", seen ? "opacity-100" : "opacity-0")} />
      {!seen && (
        <div className="absolute inset-0 grid place-items-center bg-primary-50">
          <Avatar className={compact ? "size-8" : "size-12 sm:size-16"}>
            <AvatarFallback className={cn("bg-card font-semibold text-foreground", compact ? "text-body" : "text-title")}>
              {name.charAt(0).toUpperCase()}
            </AvatarFallback>
          </Avatar>
        </div>
      )}
      {label ? (
        <p className="absolute bottom-2 start-2 flex max-w-pct-90 items-center gap-2 rounded-full bg-card px-3 py-1 text-caption font-semibold text-foreground shadow-sm">
          {mine ? <span aria-hidden="true" className="size-2 shrink-0 rounded-full bg-danger-500 motion-safe:animate-pulse" /> : <SpeakingBars on />}
          <span className="truncate">{mine ? t("speaker.youLive") : name}</span>
          {!mine && <span className="sr-only">{t("speaker.label")}</span>}
        </p>
      ) : (
        <span className="sr-only">{t("speaker.speaking", { name })}</span>
      )}
    </div>
  );
};

interface TeacherSpotProps {
  controller: AiClassController;
  teacherName: string;
  size: "wide" | "small" | "tiny";
  /** false when the speaker's picture is shown somewhere larger. */
  picture?: boolean;
}

/**
 * Where the class looks for its teacher: the AI teacher, and over her whoever
 * of the staff is speaking to the class right now. Her tile stays underneath,
 * so her face is there the moment she takes over again.
 */
export const TeacherSpot: React.FC<TeacherSpotProps> = ({ controller, teacherName, size, picture = true }) => {
  const wide = size === "wide";
  return (
    <div className={cn("relative shrink-0", wide && "w-full")}>
      <TeacherTile controller={controller} teacherName={teacherName} size={size} />
      <SpeakerTile
        controller={controller}
        picture={picture}
        label={wide}
        compact={size === "tiny"}
        className={cn("absolute inset-0", wide ? "rounded-2xl" : size === "tiny" ? "rounded-lg" : "rounded-xl")}
      />
    </div>
  );
};
