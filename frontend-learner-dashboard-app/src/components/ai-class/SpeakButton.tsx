import { CircleNotch, Microphone, Stop } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { cn } from "@/lib/utils";

import { countdown } from "./format";
import { speechSupported, type SpokenText } from "./use-spoken-text";

/** Five small bars that follow the voice, so the learner sees they are heard. */
export const VoiceLevel: React.FC<{ level: number; className?: string }> = ({ level, className }) => (
  <span aria-hidden="true" className={cn("inline-flex h-4 items-end gap-0.5", className)}>
    {["h-1.5", "h-2.5", "h-4", "h-2.5", "h-1.5"].map((height, i) => (
      <span
        key={i}
        className={cn("w-1 rounded-full transition-colors duration-fast", height, level > i ? "bg-danger-600" : "bg-danger-300")}
      />
    ))}
  </span>
);

interface SpeakButtonProps {
  speech: SpokenText;
  disabled?: boolean;
  className?: string;
}

/** Speak instead of typing: tap to start, tap to stop. Nothing is shown where the device cannot record. */
export const SpeakButton: React.FC<SpeakButtonProps> = ({ speech, disabled, className }) => {
  const { t } = useTranslation("aiClass");
  if (!speechSupported()) return null;
  const { status } = speech;
  if (status === "recording") {
    return (
      <MyButton
        type="button"
        buttonType="secondary"
        onClick={speech.stop}
        className={cn("min-h-11 min-w-0 gap-2 border-danger-600", className)}
      >
        <Stop size={18} weight="fill" className="text-danger-600" />
        {t("speech.stop")}
        <VoiceLevel level={speech.level} />
        <span className="tabular-nums">{countdown(speech.seconds * 1000)}</span>
      </MyButton>
    );
  }
  const busy = status === "starting" || status === "reading";
  return (
    <MyButton
      type="button"
      buttonType="secondary"
      disable={disabled || busy}
      onClick={() => void speech.start()}
      className={cn("min-h-11 min-w-0 gap-2", className)}
    >
      {busy ? <CircleNotch size={18} className="animate-spin" /> : <Microphone size={18} weight="fill" className="text-primary-500" />}
      {status === "reading" ? t("speech.reading") : status === "starting" ? t("speech.starting") : t("speech.speak")}
    </MyButton>
  );
};

/** What went wrong with the recording, in words; empty most of the time. */
export const SpeechProblem: React.FC<{ speech: SpokenText; className?: string }> = ({ speech, className }) => {
  const { t } = useTranslation("aiClass");
  if (!speech.problem) return null;
  return (
    <p role="alert" className={cn("text-body text-foreground", className)}>
      {speech.sentence ?? t(`speech.${speech.problem}`)}
    </p>
  );
};
