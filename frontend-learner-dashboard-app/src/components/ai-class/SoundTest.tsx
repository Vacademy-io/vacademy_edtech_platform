import { useState } from "react";
import { SpeakerHigh } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { playChime } from "./chime";
import { PanelButton } from "./PanelButton";

/** Before the class there is time to try the sound: two notes, and what to do when they were not heard. */
export const SoundTest: React.FC<{ controller: Pick<AiClassController, "unblockSound">; className?: string }> = ({ controller, className }) => {
  const { t } = useTranslation("aiClass");
  const [played, setPlayed] = useState(false);
  return (
    <>
      <PanelButton
        type="button"
        buttonType="secondary"
        className={cn("min-h-11 gap-2", className)}
        onClick={() => {
          void controller.unblockSound();
          void playChime().then(setPlayed);
        }}
      >
        <SpeakerHigh size={18} />
        {t("lobby.testSound")}
      </PanelButton>
      {played && (
        <p role="status" className="max-w-xs text-caption text-muted-foreground">
          {t("lobby.soundPlayed")}
        </p>
      )}
    </>
  );
};
