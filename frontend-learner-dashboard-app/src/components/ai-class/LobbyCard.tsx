import { useState } from "react";
import { HourglassMedium, Play, SpeakerHigh, UsersThree } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import type { AiClassController } from "@/lib/ai-class/controller";

import { playChime } from "./chime";
import { countdown } from "./format";
import { startClass } from "./go-live";
import { NamesHere } from "./NamesHere";
import { OwnCameraTile } from "./OwnCameraTile";
import { useNumbers } from "./use-numbers";
import type { OwnCamera } from "./use-own-camera";
import { useServerClock } from "./use-server-clock";

/** In the class, before the bell: how long still, who is here, and time to try the sound. */
export const LobbyCard: React.FC<{
  controller: AiClassController;
  camera: OwnCamera | null;
  /** The camera of whoever runs the class, as their panel has it. */
  runCamera?: OwnCamera | null;
}> = ({ controller, camera, runCamera = null }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { state, details, serverNow } = controller;
  const [played, setPlayed] = useState(false);
  const now = useServerClock(serverNow);
  const msLeft = state.startsAtMs === null ? 0 : state.startsAtMs - now;
  return (
    <section className="mx-auto flex w-full max-w-xl flex-col items-center gap-6 text-center motion-safe:animate-in motion-safe:fade-in-0">
      <h2 className="text-balance text-h3 font-semibold text-foreground sm:text-h2">{details?.title ?? state.info?.title}</h2>
      {state.waiting ? (
        // The bell has rung: the class begins when its teacher says so, not by the clock.
        <div className="flex flex-col items-center gap-2" role="status">
          <HourglassMedium size={40} weight="duotone" className="text-primary-500" aria-hidden="true" />
          <p className="text-balance text-title font-semibold text-foreground">
            {t(!state.assistant ? "lobby.waitingTeacher" : state.desk?.no_learner ? "meet.noLearner" : "lobby.yoursToStart")}
          </p>
          {!state.assistant && <p className="text-body text-muted-foreground">{t("lobby.waitingTeacherBody")}</p>}
        </div>
      ) : (
        <div className="flex flex-col items-center gap-1" role="timer">
          <p className="text-subtitle text-muted-foreground">{t(msLeft > 0 ? "lobby.startsIn" : "lobby.soon")}</p>
          <p className="text-display font-bold tabular-nums text-foreground">{countdown(msLeft)}</p>
        </div>
      )}
      <p className="inline-flex items-center gap-2 rounded-full bg-card px-4 py-2 text-subtitle font-semibold text-foreground">
        <UsersThree size={22} weight="fill" className="text-primary-500" aria-hidden="true" />
        {t("lobby.waiting", { count: state.people, formattedCount: number(state.people) })}
      </p>
      <div className="flex w-full max-w-xs flex-col gap-3">
        {state.assistant && (
          <MyButton type="button" scale="large" onClick={() => startClass(controller, runCamera)} className="min-h-12 w-full gap-2">
            <Play size={18} weight="fill" />
            {t(state.led && !controller.meeting ? "assist.lead.start" : "assist.start")}
          </MyButton>
        )}
        <MyButton
          type="button"
          buttonType="secondary"
          className="min-h-11 w-full gap-2"
          onClick={() => {
            void controller.unblockSound();
            void playChime().then(setPlayed);
          }}
        >
          <SpeakerHigh size={18} />
          {t("lobby.testSound")}
        </MyButton>
        {played && (
          <p role="status" className="text-caption text-muted-foreground">
            {t("lobby.soundPlayed")}
          </p>
        )}
        {camera && <OwnCameraTile camera={camera} />}
      </div>
      {!state.assistant && <NamesHere controller={controller} className="w-full" />}
    </section>
  );
};
