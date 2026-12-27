import {
  ArrowLeft, CalendarX, ChatCircleDots, DoorOpen, EyeSlash, Faders, Info, Lightning, Microphone, Play, Presentation, Record, VideoCamera,
} from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { ErrorState } from "@/components/design-system/states";
import { TeacherAvatar } from "@/components/tutor/TeacherAvatar";
import { Skeleton } from "@/components/ui/skeleton";
import type { AiClassController } from "@/lib/ai-class/controller";

import { DeviceCheck, DeviceParts } from "./DeviceCheck";
import { countdown } from "./format";
import { useNumbers } from "./use-numbers";
import type { OwnCamera } from "./use-own-camera";
import { useServerClock } from "./use-server-clock";

/** Refusals that staff can put right in a moment: worth asking again. */
const MAY_CHANGE = new Set<string>(["off", "no_lesson", "credits"]);

const DAY_MS = 86_400_000;
const MINUTE_MS = 60_000;

/** A page with one calm card in the middle and a way back above it. */
const DoorPage: React.FC<{ onExit(): void; exitLabel: string; children: React.ReactNode }> = ({ onExit, exitLabel, children }) => {
  return (
    <div className="flex h-full flex-col overflow-y-auto bg-canvas pt-safe pb-safe">
      <div className="p-3 sm:p-5">
        <MyButton type="button" buttonType="text" onClick={onExit} className="min-h-11 min-w-0 gap-2 px-2">
          <ArrowLeft size={18} className="rtl:rotate-180" />
          {exitLabel}
        </MyButton>
      </div>
      <main className="flex flex-1 items-center justify-center px-4 pb-10">
        <div className="flex w-full max-w-lg flex-col items-center gap-6 rounded-2xl border border-border bg-card p-6 text-center shadow-md sm:p-10">
          {children}
        </div>
      </main>
    </div>
  );
};

const Message: React.FC<{ icon: React.ReactNode; title: string; body?: string; children?: React.ReactNode }> = ({ icon, title, body, children }) => (
  <>
    <span className="grid size-16 place-items-center rounded-full bg-muted text-foreground">{icon}</span>
    <div className="flex flex-col gap-2">
      <h1 className="text-balance text-h2 text-foreground">{title}</h1>
      {body && <p className="text-subtitle text-muted-foreground">{body}</p>}
    </div>
    {children && <div className="flex flex-col gap-2">{children}</div>}
  </>
);

/** Who teaches, what, for how long. */
const ClassIntro: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { dateTime } = useNumbers();
  const { details, door } = controller;
  const startsAt = door?.startsAtMs ?? details?.startsAtMs ?? null;
  const by = [
    details?.teacherName ? t("door.with", { name: details.teacherName }) : null,
    details?.minutes ? t("door.about", { count: details.minutes }) : null,
  ].filter(Boolean);
  return (
    <>
      <TeacherAvatar fileId={details?.teacherAvatarFileId} name={details?.teacherName ?? undefined} className="size-28" />
      <div className="flex flex-col gap-2">
        <h1 className="text-balance break-words text-h2 text-foreground sm:text-h1">{details?.title}</h1>
        {by.length > 0 && <p className="text-subtitle text-foreground">{by.join(" · ")}</p>}
        {startsAt !== null && <p className="text-body text-muted-foreground">{dateTime(startsAt)}</p>}
      </div>
    </>
  );
};

const Expect: React.FC<{ runs: boolean; names: boolean; cameras: boolean }> = ({ runs, names, cameras }) => {
  const { t } = useTranslation("aiClass");
  // Staff who run the class are told what they can do, not what a learner can.
  const lines = runs
    ? [
        { icon: Play, text: t("door.expectRun.start") },
        { icon: Microphone, text: t("door.expectRun.speak") },
        { icon: Faders, text: t("door.expectRun.steer") },
        { icon: EyeSlash, text: t(cameras ? "door.expectRun.sees" : "door.expectRun.private") },
      ]
    : [
        { icon: Presentation, text: t("door.expect.watch") },
        { icon: Lightning, text: t("door.expect.answer") },
        { icon: ChatCircleDots, text: t("door.expect.ask") },
        { icon: EyeSlash, text: t(names ? "door.expect.names" : "door.expect.private") },
      ];
  return (
    <ul className="grid w-full gap-3 border-t border-border pt-6 text-start sm:grid-cols-2">
      {lines.map(({ icon: IconCmp, text }) => (
        <li key={text} className="flex items-start gap-2 text-body text-foreground">
          <IconCmp size={20} weight="duotone" className="mt-0.5 shrink-0 text-primary-500" aria-hidden="true" />
          {text}
        </li>
      ))}
    </ul>
  );
};

const StartsIn: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const now = useServerClock(controller.serverNow);
  const startsAt = controller.door?.startsAtMs ?? controller.details?.startsAtMs ?? null;
  if (startsAt === null) return null;
  const msLeft = startsAt - now;
  if (msLeft <= 0) {
    return <p className="text-subtitle text-foreground">{t(controller.stage === "waiting" ? "door.starting" : "door.running")}</p>;
  }
  return (
    <div role="timer" className="flex flex-col items-center gap-1">
      <p className="text-body text-muted-foreground">{t("door.startsIn")}</p>
      <p className="text-display font-bold tabular-nums text-foreground">
        {msLeft >= DAY_MS ? t("door.days", { count: Math.floor(msLeft / DAY_MS) }) : countdown(msLeft)}
      </p>
    </div>
  );
};

interface DoorScreenProps {
  controller: AiClassController;
  onExit(): void;
  exitLabel?: string;
  /** This person's own camera, as it goes with them into the class. */
  camera: OwnCamera;
  /** Trying sound, microphone and camera, the last step before the class. */
  checking: boolean;
  onChecking(on: boolean): void;
  /** Come in, from the first page or from the check. Straight from the tap: it unlocks sound. */
  onJoin(): void;
}

/** Sound, microphone and camera, tried once before coming in. Nothing but a camera the class needs holds anyone up. */
const CheckPage: React.FC<DoorScreenProps> = ({ controller, camera, onChecking, onJoin }) => {
  const { t } = useTranslation("aiClass");
  const joining = controller.stage === "joining";
  const learner = controller.role !== "assistant";
  const missing = learner && camera.locked && !camera.stream;
  const cannot = camera.failed || !camera.supported;
  return (
    <DoorPage onExit={() => onChecking(false)} exitLabel={t("check.back")}>
      <div className="flex flex-col gap-2">
        <h1 className="text-balance text-h2 text-foreground">{t("check.title")}</h1>
        <p className="text-subtitle text-muted-foreground">{t("check.body")}</p>
      </div>
      <div className="w-full text-start">
        <DeviceParts controller={controller} own={learner ? camera : undefined} />
      </div>
      <div className="flex w-full flex-col gap-3">
        {missing && (
          <p role="status" className="rounded-xl bg-warning-50 px-4 py-3 text-start text-body text-foreground">
            {t(cannot ? "check.cameraCannot" : "check.cameraNeeded")}
          </p>
        )}
        {controller.problem === "unreachable" && <ErrorState variant="inline" message={t("door.joinFailed")} className="text-start" />}
        {/* The same tap that comes in lets the browser play her voice. */}
        <MyButton
          type="button"
          scale="large"
          disable={joining || (missing && !cannot)}
          onClick={onJoin}
          className="h-14 w-full rounded-xl text-title"
        >
          {t(joining ? "door.joining" : missing && cannot ? "check.askIn" : "door.join")}
        </MyButton>
      </div>
    </DoorPage>
  );
};

/** Every moment outside the class itself: waiting for the doors, coming in, and not being able to. */
export const DoorScreen: React.FC<DoorScreenProps> = (props) => {
  const { controller, onExit, exitLabel, checking, onJoin } = props;
  const { t } = useTranslation("aiClass");
  const { stage, door, refusal, problem } = controller;
  const back = exitLabel ?? t("back");

  if (stage === "loading") {
    return (
      <DoorPage onExit={onExit} exitLabel={back}>
        <span role="status" className="sr-only">
          {t("loading")}
        </span>
        <Skeleton className="size-28 rounded-full" />
        <Skeleton className="h-8 w-3/4" />
        <Skeleton className="h-5 w-1/2" />
        <Skeleton className="h-12 w-full rounded-xl" />
      </DoorPage>
    );
  }

  if (stage === "error") {
    return (
      <DoorPage onExit={onExit} exitLabel={back}>
        <ErrorState title={t("error.title")} message={t("error.body")} onRetry={controller.retry} className="py-0" />
      </DoorPage>
    );
  }

  if (stage === "refused") {
    const reason = refusal?.reason;
    const known = reason === "cancelled" || reason === "no_lesson" || reason === "off";
    return (
      <DoorPage onExit={onExit} exitLabel={back}>
        <Message
          icon={reason === "cancelled" ? <CalendarX size={30} /> : <Info size={30} />}
          title={t(known ? `refused.${reason}` : "refused.title")}
          // The server's own sentence comes first; ours are for when it sent none.
          body={refusal?.message ?? t(known ? `refused.${reason}Body` : "refused.fallback")}
        >
          {reason && MAY_CHANGE.has(reason) ? (
            <MyButton type="button" scale="large" onClick={controller.retry}>
              {t("retry")}
            </MyButton>
          ) : (
            <MyButton type="button" scale="large" onClick={onExit}>
              {back}
            </MyButton>
          )}
        </Message>
      </DoorPage>
    );
  }

  if (stage === "left") {
    return (
      <DoorPage onExit={onExit} exitLabel={back}>
        <Message icon={<DoorOpen size={30} />} title={t("left.title")} body={t("left.body")}>
          <MyButton type="button" scale="large" onClick={() => void controller.join()}>
            {t("left.again")}
          </MyButton>
          <MyButton type="button" buttonType="text" className="min-h-11" onClick={onExit}>
            {back}
          </MyButton>
        </Message>
      </DoorPage>
    );
  }

  if (checking && (stage === "ready" || stage === "joining")) return <CheckPage {...props} />;

  // The class asks for cameras: whoever runs it sees the learners, who are told so before they come in.
  const cameras = (controller.details?.camera ?? "off") !== "off";
  const opensBefore = door?.opensAtMs && door.startsAtMs ? Math.round((door.startsAtMs - door.opensAtMs) / MINUTE_MS) : 0;
  return (
    <DoorPage onExit={onExit} exitLabel={back}>
      <ClassIntro controller={controller} />
      <StartsIn controller={controller} />
      {stage === "waiting" ? (
        opensBefore > 0 && (
          <p className="rounded-xl bg-muted px-4 py-3 text-body text-foreground">{t("door.opens", { count: opensBefore })}</p>
        )
      ) : (
        <div className="flex w-full flex-col gap-3">
          {problem === "unreachable" && <ErrorState variant="inline" message={t("door.joinFailed")} className="text-start" />}
          {/* The same tap that comes in lets the browser play her voice. */}
          <MyButton
            type="button"
            scale="large"
            disable={stage === "joining"}
            onClick={onJoin}
            className="h-14 w-full rounded-xl text-title"
          >
            {t(stage === "joining" ? "door.joining" : "door.join")}
          </MyButton>
        </div>
      )}
      {stage !== "joining" && <DeviceCheck controller={controller} />}
      {controller.details?.recorded && (
        <p className="flex w-full items-start gap-2 rounded-xl bg-muted px-4 py-3 text-start text-body text-foreground">
          <Record size={20} weight="fill" className="mt-0.5 shrink-0 text-danger-500" aria-hidden="true" />
          {t("replay.notice")}
        </p>
      )}
      {cameras && controller.role === "learner" && (
        <p className="flex w-full items-start gap-2 rounded-xl bg-muted px-4 py-3 text-start text-body text-foreground">
          <VideoCamera size={20} weight="fill" className="mt-0.5 shrink-0 text-primary-500" aria-hidden="true" />
          {t("door.seen")}
        </p>
      )}
      <Expect runs={controller.role === "assistant"} names={controller.details?.showNames === true} cameras={cameras} />
    </DoorPage>
  );
};
