import { Microphone, MicrophoneSlash, Record } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { DefaultTeacherFace, useTeacherPhotoUrl } from "@/components/tutor/TeacherAvatar";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { TeacherFace } from "./TeacherTile";

/** The one sign of what she is, wherever a learner in a meeting reads her name. */
export const AiMark: React.FC<{ className?: string }> = ({ className }) => {
  const { t } = useTranslation("aiClass");
  return (
    <span className={cn("shrink-0 rounded px-1 text-3xs font-semibold", className)}>
      <span aria-hidden="true">{t("meet.ai")}</span>
      <span className="sr-only">{t("meet.title")}</span>
    </span>
  );
};

interface CameraTileProps {
  controller: Pick<AiClassController, "face" | "details" | "teacherSpeaking" | "state">;
  teacherName: string;
  /** No room for her name on it: only the sign of what she is. */
  small?: boolean;
  /** Her name and that sign are right beside it. */
  named?: boolean;
  /** Its size. */
  className?: string;
}

/**
 * The AI teacher the way a meeting shows anybody whose camera is on: the
 * picture fills the tile, the name is in one corner and the microphone in the
 * other, and the edge lights up while she speaks.
 */
export const CameraTile: React.FC<CameraTileProps> = ({ controller, teacherName, small, named, className }) => {
  const { t } = useTranslation("aiClass");
  const { face, details, teacherSpeaking, state } = controller;
  const photo = useTeacherPhotoUrl(details?.teacherAvatarFileId);
  const live = state.snapshotSeen && state.phase !== "lobby" && state.phase !== "ended" && !state.paused;
  const recorded = details?.recorded === true;
  const Mic = live ? Microphone : MicrophoneSlash;
  const corner = "absolute flex items-center rounded-lg bg-black/60 text-caption text-white";
  return (
    <div role="group" aria-label={teacherName} className={cn("relative aspect-[4/3] shrink-0 overflow-hidden rounded-xl bg-neutral-900", className)}>
      <TeacherFace face={face}>
        {photo ? <img src={photo} alt="" className="size-full object-cover object-top" /> : <DefaultTeacherFace className="size-full p-3" />}
      </TeacherFace>
      <span
        aria-hidden="true"
        className={cn(
          "pointer-events-none absolute inset-0 rounded-xl border-2 transition-colors duration-base",
          teacherSpeaking ? "border-primary-500" : "border-white/20",
        )}
      />
      {recorded && (
        <span title={t("replay.notice")} className={cn(corner, "start-1.5 top-1.5 gap-1", small ? "p-1" : "px-2")}>
          <Record size={12} weight="fill" className="text-danger-500" aria-hidden="true" />
          <span className={small ? "sr-only" : undefined}>{t("replay.on")}</span>
        </span>
      )}
      {!named && (
        <span className={cn(corner, small ? "bottom-1 start-1" : "bottom-1.5 start-1.5 max-w-pct-80 gap-1.5 px-2")}>
          {!small && <span className="truncate">{teacherName}</span>}
          <AiMark className={small ? undefined : "bg-white/20"} />
        </span>
      )}
      <span
        className={cn(
          "absolute grid place-items-center rounded-full text-white",
          small ? "bottom-1 end-1 size-4" : "bottom-1.5 end-1.5 size-5",
          live ? "bg-success-600" : "bg-danger-600",
        )}
      >
        <Mic size={small ? 10 : 12} weight="fill" aria-hidden="true" />
        {teacherSpeaking && <span className="sr-only">{t("teacherTile.speaking")}</span>}
      </span>
    </div>
  );
};
