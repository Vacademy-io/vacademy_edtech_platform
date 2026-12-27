import { useEffect, useRef } from "react";
import { EyeSlash, VideoCamera, X } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { looksAway } from "@/lib/ai-class/devices";
import { cn } from "@/lib/utils";

import type { OwnCamera } from "./use-own-camera";

/** The learner's own picture, for their eyes only. `quiet`: while it is off, one line is enough. */
export const OwnCameraTile: React.FC<{ camera: OwnCamera; quiet?: boolean; className?: string }> = ({ camera, quiet, className }) => {
  const { t } = useTranslation("aiClass");
  const video = useRef<HTMLVideoElement>(null);
  const { stream } = camera;
  useEffect(() => {
    if (video.current) video.current.srcObject = stream;
  }, [stream]);
  if (!camera.supported) return null;
  if (!camera.on && quiet && !camera.failed) {
    return (
      <MyButton type="button" buttonType="text" onClick={camera.turnOn} title={t("camera.private")} className={cn("min-h-11 min-w-0 gap-2", className)}>
        <VideoCamera size={18} />
        {t("camera.show")}
      </MyButton>
    );
  }
  if (!camera.on) {
    return (
      <div className={cn("flex flex-col gap-1", className)}>
        <MyButton type="button" buttonType="secondary" onClick={camera.turnOn} className="min-h-11 w-full gap-2">
          <VideoCamera size={18} />
          {t(camera.failed ? "camera.again" : "camera.show")}
        </MyButton>
        <p className="flex items-center justify-center gap-1 text-caption text-muted-foreground">
          <EyeSlash size={14} aria-hidden="true" />
          {t(camera.failed ? (camera.locked ? "devices.cameraNone" : "camera.failed") : "camera.private")}
        </p>
      </div>
    );
  }
  return (
    <div className={cn("relative aspect-video w-full shrink-0 overflow-hidden rounded-2xl border border-border bg-muted", className)}>
      <video ref={video} autoPlay muted playsInline aria-label={t("camera.private")} className={cn("size-full object-cover", !looksAway(stream?.getVideoTracks()[0]) && "-scale-x-100")} />
      <p className="absolute bottom-2 start-2 flex items-center gap-1 rounded-full bg-card px-3 py-1 text-caption text-foreground shadow-sm">
        <EyeSlash size={14} aria-hidden="true" />
        {t("camera.private")}
      </p>
      {!camera.locked && (
        <MyButton
          type="button"
          buttonType="secondary"
          layoutVariant="icon"
          aria-label={t("camera.hide")}
          title={t("camera.hide")}
          onClick={camera.turnOff}
          className="absolute end-2 top-2 size-11 rounded-full"
        >
          <X size={16} />
        </MyButton>
      )}
    </div>
  );
};

/** The same picture, small, for a phone's top row. */
export const OwnCameraThumb: React.FC<{ camera: OwnCamera }> = ({ camera }) => {
  const { t } = useTranslation("aiClass");
  const video = useRef<HTMLVideoElement>(null);
  const { stream } = camera;
  useEffect(() => {
    if (video.current) video.current.srcObject = stream;
  }, [stream]);
  if (!camera.on) return null;
  return (
    <div className="relative size-16 shrink-0 overflow-hidden rounded-xl border border-border bg-muted sm:size-20">
      <video ref={video} autoPlay muted playsInline aria-label={t("camera.private")} className={cn("size-full object-cover", !looksAway(stream?.getVideoTracks()[0]) && "-scale-x-100")} />
      <span className="absolute bottom-1 end-1 grid size-5 place-items-center rounded-full bg-card text-foreground shadow-sm" title={t("camera.private")}>
        <EyeSlash size={12} aria-hidden="true" />
      </span>
    </div>
  );
};
