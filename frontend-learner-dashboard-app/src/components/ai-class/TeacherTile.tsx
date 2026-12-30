import { useEffect, useRef } from "react";
import { useTranslation } from "react-i18next";

import { TeacherAvatar } from "@/components/tutor/TeacherAvatar";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

/** A quiet sign of her voice: three small bars that move while she speaks. */
export const SpeakingBars: React.FC<{ on: boolean }> = ({ on }) => (
  <span aria-hidden="true" className="inline-flex h-3 items-end gap-0.5">
    {["h-1.5", "h-3", "h-2"].map((height, i) => (
      <span
        key={i}
        className={cn("w-0.5 rounded-full", on ? "bg-success-600 motion-safe:animate-pulse" : "bg-neutral-300", on ? height : "h-1")}
      />
    ))}
  </span>
);

/**
 * Her moving face when there is one, and what stands in for it until it is
 * drawn or when it is not. The face gets its place as soon as it is on its way
 * (it is only made once it has a place with a size).
 */
export const TeacherFace: React.FC<{ face: AiClassController["face"]; children: React.ReactNode }> = ({ face, children }) => {
  const { mount, status } = face;
  const box = useRef<HTMLDivElement>(null);
  const wanted = status === "loading" || status === "drawn";
  const drawn = status === "drawn";
  useEffect(() => {
    if (!wanted) return;
    mount(box.current);
    return () => mount(null);
  }, [wanted, mount]);
  return (
    <>
      <div ref={box} className={cn("absolute inset-0 transition-opacity duration-slow", drawn ? "opacity-100" : "opacity-0")} aria-hidden="true" />
      {!drawn && <div className="absolute inset-0 grid place-items-center">{children}</div>}
    </>
  );
};

interface TeacherTileProps {
  controller: Pick<AiClassController, "face" | "details" | "teacherSpeaking">;
  teacherName: string;
  /** wide = the side column's tile; small = beside the caption on a phone; tiny = there, while a question is open. */
  size: "wide" | "small" | "tiny";
  className?: string;
}

/** The teacher in the class's own screen: her face or her picture, with a green edge while she speaks. */
export const TeacherTile: React.FC<TeacherTileProps> = ({ controller, teacherName, size, className }) => {
  const { t } = useTranslation("aiClass");
  const { face, details, teacherSpeaking } = controller;
  const wide = size === "wide";
  return (
    <div
      className={cn(
        "relative shrink-0 overflow-hidden border-2 bg-primary-50 transition-colors duration-base",
        wide ? "aspect-video w-full rounded-2xl" : size === "tiny" ? "size-10 rounded-lg" : "size-16 rounded-xl sm:size-20",
        teacherSpeaking ? "border-success-500" : "border-border",
        className,
      )}
    >
      <TeacherFace face={face}>
        <TeacherAvatar
          fileId={details?.teacherAvatarFileId}
          name={teacherName}
          className={wide ? "size-24" : size === "tiny" ? "size-8" : "size-12 sm:size-16"}
        />
      </TeacherFace>
      {wide && (
        <p className="absolute bottom-2 start-2 flex max-w-pct-90 items-center gap-2 rounded-full bg-card px-3 py-1 text-caption font-semibold text-foreground shadow-sm">
          <SpeakingBars on={teacherSpeaking} />
          <span className="truncate">{teacherName}</span>
          {teacherSpeaking && <span className="sr-only">{t("teacherTile.speaking")}</span>}
        </p>
      )}
    </div>
  );
};
