import { useState } from "react";
import { ArrowClockwise, CircleNotch, DeviceMobile, Info, Microphone, Pause, SpeakerSlash, VideoCamera, WifiLow, WifiSlash } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import type { AiClassController } from "@/lib/ai-class/controller";
import { chooseDevices } from "@/lib/ai-class/devices";

import { pauseWaits } from "./moment";
import { useDeviceChoice } from "./use-devices";

const Strip: React.FC<{ icon: React.ReactNode; children: React.ReactNode; action?: React.ReactNode }> = ({ icon, children, action }) => (
  <div
    role="status"
    className="flex min-h-11 flex-wrap items-center justify-center gap-x-3 gap-y-1 border-b border-warning-200 bg-warning-50 px-4 py-1.5 text-body font-semibold text-foreground motion-safe:animate-in motion-safe:fade-in-0 motion-safe:slide-in-from-top-2"
  >
    <span className="flex items-center gap-2">
      {icon}
      {children}
    </span>
    {action}
  </div>
);

/** An assistant has this learner's camera open. `full`: drawn over a shared screen that fills the whole screen. */
export const SeenStrip: React.FC<{ full?: boolean }> = ({ full }) => {
  const { t } = useTranslation("aiClass");
  const icon = <VideoCamera size={18} weight="fill" className="text-warning-600" />;
  if (!full) return <Strip icon={icon}>{t("camera.seen")}</Strip>;
  return (
    <div className="pointer-events-none absolute inset-x-0 top-2 flex justify-center px-14">
      <p role="status" className="flex items-center gap-2 rounded-full border border-warning-200 bg-warning-50 px-4 py-2 text-body font-semibold text-foreground shadow-sm">
        {icon}
        {t("camera.seen")}
      </p>
    </div>
  );
};

/** A learner speaking aloud to the class: to that learner their own microphone, to everyone else who it is. */
const TurnStrip: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { state, ownTurn } = controller;
  const icon = <Microphone size={18} weight="fill" className="text-warning-600" />;
  if (ownTurn.status === "none") {
    // Whoever runs the class has it in their panel.
    return state.guest?.on && !state.assistant ? <Strip icon={icon}>{t("turn.other", { name: state.guest.name })}</Strip> : null;
  }
  const live = ownTurn.status === "live";
  return (
    <Strip
      icon={icon}
      action={
        <span className="flex flex-wrap items-center justify-center gap-2">
          {!live && (
            <MyButton type="button" disable={ownTurn.status === "opening"} onClick={() => void ownTurn.accept()} className="min-h-11">
              {t(ownTurn.status === "opening" ? "turn.opening" : ownTurn.problem ? "turn.again" : "turn.accept")}
            </MyButton>
          )}
          <MyButton type="button" buttonType="secondary" onClick={ownTurn.finish} className="min-h-11">
            {t(live ? "turn.done" : "turn.decline")}
          </MyButton>
        </span>
      }
    >
      {t(live ? "turn.live" : ownTurn.problem ? "turn.noMic" : "turn.asked")}
    </Strip>
  );
};

/**
 * The line has been weak for a while. Whoever is live is told what helps their voice; everyone else can take
 * the class in its light form. Said once: "not now" is kept for as long as the class is on the screen.
 */
const LineStrip: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { light } = useDeviceChoice();
  const [notNow, setNotNow] = useState(false);
  const { signal, assist } = controller;
  const icon = <WifiLow size={18} weight="bold" className="text-warning-600" />;
  if (signal === "speaker") return <Strip icon={icon}>{t("notice.weakSpeaker")}</Strip>;
  if (signal !== "weak") return null;
  if (assist.floor === "mine") {
    const { camera } = assist.publishing;
    return (
      <Strip
        icon={icon}
        action={
          camera && (
            <MyButton type="button" onClick={() => void assist.setCamera(false)} className="min-h-11">
              {t("assist.speak.cameraOff")}
            </MyButton>
          )
        }
      >
        {t(camera ? "notice.weakLiveCamera" : "notice.weakLive")}
      </Strip>
    );
  }
  if (light || notNow) return null;
  return (
    <Strip
      icon={icon}
      action={
        <span className="flex flex-wrap items-center justify-center gap-2">
          <MyButton type="button" onClick={() => chooseDevices({ light: true })} className="min-h-11">
            {t("notice.weakAction")}
          </MyButton>
          <MyButton type="button" buttonType="secondary" onClick={() => setNotNow(true)} className="min-h-11">
            {t("notice.notNow")}
          </MyButton>
        </span>
      }
    >
      {t("notice.weak")}
    </Strip>
  );
};

/**
 * Small things worth a line above the class. The board and the points stay
 * behind them: nothing is lost, and nobody is told the class was "paused" when
 * it only moves to another server.
 */
export const NoticeStrips: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { connection, state, soundBlocked, stage } = controller;
  const inClass = stage === "in";
  return (
    <>
      {inClass && state.snapshotSeen && connection === "reconnecting" ? (
        <Strip icon={<CircleNotch size={18} className="animate-spin text-warning-600" />}>{t("notice.reconnecting")}</Strip>
      ) : (
        inClass && state.oneMoment && connection !== "lost" && (
          <Strip icon={<CircleNotch size={18} className="animate-spin text-warning-600" />}>{t("notice.moment")}</Strip>
        )
      )}
      {/* Wherever the panel is, whoever has the room knows it, and can hand it back from here. */}
      {inClass && controller.assist.floor === "mine" && connection !== "lost" && (
        <Strip
          icon={<Microphone size={18} weight="fill" className="text-warning-600" />}
          action={
            <MyButton type="button" buttonType="secondary" onClick={controller.assist.giveBack} className="min-h-11">
              {t(state.led ? "assist.lead.micOff" : "notice.floorGiveBack")}
            </MyButton>
          }
        >
          {t(state.led ? "notice.floorMineLed" : "notice.floorMine")}
        </Strip>
      )}
      {controller.seen && <SeenStrip />}
      {inClass && connection === "connected" && <LineStrip controller={controller} />}
      {inClass && connection !== "lost" && <TurnStrip controller={controller} />}
      {state.paused && !state.oneMoment && connection !== "lost" && pauseWaits(state) && (
        <Strip icon={<Pause size={18} weight="fill" className="text-warning-600" />}>{t("notice.pausedSoon")}</Strip>
      )}
      {soundBlocked && (
        <Strip
          icon={<SpeakerSlash size={18} weight="fill" className="text-warning-600" />}
          action={
            <MyButton type="button" onClick={() => void controller.unblockSound()} className="min-h-11">
              {t("notice.soundAction")}
            </MyButton>
          }
        >
          {t("notice.sound")}
        </Strip>
      )}
      {state.voided && <Strip icon={<Info size={18} weight="fill" className="text-warning-600" />}>{t("question.voided")}</Strip>}
    </>
  );
};

const Cover: React.FC<{ icon: React.ReactNode; title: string; body: string; action?: React.ReactNode }> = ({ icon, title, body, action }) => (
  <div className="absolute inset-0 z-30 grid place-items-center bg-background/80 p-4 backdrop-blur-sm motion-safe:animate-in motion-safe:fade-in-0">
    <div role="status" className="flex max-w-md flex-col items-center gap-3 rounded-2xl border border-border bg-card p-6 text-center shadow-md">
      <span className="grid size-14 place-items-center rounded-full bg-muted text-foreground">{icon}</span>
      <h2 className="text-h3 font-semibold text-foreground">{title}</h2>
      <p className="text-body text-muted-foreground">{body}</p>
      {action}
    </div>
  </div>
);

/** Things that stop the class for this learner: paused by staff, or no line to it. */
export const StageCover: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { connection, problem, state } = controller;
  if (connection === "lost") {
    const elsewhere = problem === "elsewhere";
    return (
      <Cover
        icon={elsewhere ? <DeviceMobile size={28} /> : <WifiSlash size={28} />}
        title={t(elsewhere ? "notice.elsewhere" : "notice.lost")}
        body={t(elsewhere ? "notice.elsewhereBody" : "notice.lostBody")}
        action={
          <MyButton type="button" scale="large" onClick={controller.retry} className="mt-2 gap-2">
            <ArrowClockwise size={18} />
            {t(elsewhere ? "notice.useHere" : "retry")}
          </MyButton>
        }
      />
    );
  }
  // Whoever runs the class keeps the screen: the panel says it is paused, and has the way on.
  if (state.paused && !state.oneMoment && !pauseWaits(state) && !state.assistant) {
    return <Cover icon={<Pause size={28} weight="fill" />} title={t("notice.paused")} body={t("notice.pausedBody")} />;
  }
  return null;
};
