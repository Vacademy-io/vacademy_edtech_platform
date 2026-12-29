import { useEffect, useRef, useState } from "react";
import { ChalkboardTeacher, HourglassMedium, Info, type Icon } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { ErrorState } from "@/components/design-system/states";
import { TeacherAvatar } from "@/components/tutor/TeacherAvatar";
import { Skeleton } from "@/components/ui/skeleton";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { MeetingNews } from "@/lib/ai-class/meeting";

import { AssistantPanel } from "./AssistantPanel";
import { ClassAnnouncer } from "./ClassAnnouncer";
import { ClassStage, StageAct } from "./ClassStage";
import { DoubtsPanel } from "./Doubts";
import { EndReport } from "./EndReport";
import { countdown } from "./format";
import { Caption, LiveClass } from "./LiveClass";
import { stageMoment } from "./moment";
import { NoticeStrips, StageCover } from "./Notices";
import type { LookAt } from "./OwnQuestions";
import { Scores } from "./Scores";
import { TeacherTile } from "./TeacherTile";
import { useDeskWork } from "./use-desk-work";
import { useDoubtDraft } from "./use-doubt-draft";
import type { OwnCamera } from "./use-own-camera";
import { useServerClock } from "./use-server-clock";

/** In a meeting nobody's camera is opened here: they have the meeting's own. */
const nothing = (): void => undefined;
const NO_CAMERA: OwnCamera = {
  supported: false, on: false, stream: null, failed: false, opened: false, locked: false, shared: false, turnOn: nothing, turnOff: nothing,
};

/** The class could not be reached: the next try comes by itself. */
const AGAIN_MS = 10_000;
/** The class says no for good: there is nothing to show in the meeting. */
const NOTHING_HERE = new Set(["off", "not_found", "not_yours", "cancelled", "closed", "bad_ticket"]);

const Plain: React.FC<{ icon: Icon; title: string; body?: string; children?: React.ReactNode }> = ({ icon: IconCmp, title, body, children }) => (
  <main className="flex h-full flex-col items-center justify-center gap-3 overflow-y-auto p-6 text-center">
    <span className="grid size-14 place-items-center rounded-full bg-muted text-foreground">
      <IconCmp size={28} aria-hidden="true" />
    </span>
    <h1 className="text-balance text-h3 font-semibold text-foreground">{title}</h1>
    {body && <p className="max-w-md text-body text-muted-foreground">{body}</p>}
    {children}
  </main>
);

/** Too early: how long still. */
const Early: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const now = useServerClock(controller.serverNow);
  const { door, details } = controller;
  const at = door?.startsAtMs ?? null;
  return (
    <Plain icon={HourglassMedium} title={details?.title ?? t("meet.title")}>
      {at !== null && (
        <div role="timer" className="flex flex-col gap-1">
          <p className="text-subtitle text-muted-foreground">{t("lobby.startsIn")}</p>
          <p className="text-h1 font-bold tabular-nums text-foreground">{countdown(at - now)}</p>
        </div>
      )}
    </Plain>
  );
};

/** What waits for this person: for whoever runs the class learners' questions, for a learner answers they have not read. */
function waitingFor({ state }: AiClassController): number {
  if (state.assistant) return state.desk?.doubts_open ?? 0;
  return state.doubts.own.filter((q) => q.unread && !q.closed).length;
}

/** How this page stands, for the meeting around it. */
export function newsOf(controller: AiClassController): MeetingNews {
  const { stage, state, refusal } = controller;
  const moment = stageMoment(state);
  // The person who leads put the question themselves, and called the AI teacher themselves.
  const wanted = stage === "in" && !state.staff && (moment === "question" || moment === "my_turn" || state.call?.on === true);
  const news = (at: MeetingNews["stage"]): MeetingNews => ({ stage: at, wanted, waiting: stage === "in" ? waitingFor(controller) : 0 });
  if (stage === "in") return news("in");
  if (stage === "over") return news("over");
  if (stage === "waiting") return news("waiting");
  if (stage === "refused") {
    // Not prepared yet: staff are told what is missing, learners are shown nothing.
    const none = NOTHING_HERE.has(refusal?.reason ?? "") || !(controller.role === "assistant" || controller.role === "staff");
    return news(none ? "off" : "waiting");
  }
  return news("loading");
}

/**
 * Beside a class a person teaches: ask the AI teacher, answer the questions
 * put to the class, and see and hear her when she is called. For whoever
 * teaches, the whole of what she can do for them.
 */
const SidePanel: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const [draft, setDraft] = useDoubtDraft();
  const [privateText, setPrivateText] = useState("");
  const [look, setLook] = useState<LookAt | null>(null);
  const work = useDeskWork(controller);
  const { state, details } = controller;
  const teacherName = details?.teacherName ?? state.info?.teacher_name ?? t("teacher");
  const runs = state.assistant;
  const moment = stageMoment(state);
  const called = state.call?.on === true;
  const act = moment !== "board" && moment !== "lobby" && moment !== "settling";
  const lookAt = (id: string) => {
    const { own } = state.doubts;
    if (own.some((q) => q.id === id && q.state === "care" && q.unread)) controller.openPrivate();
    const next: LookAt = { id, used: () => setLook((now) => (now === next ? null : now)) };
    setLook(next);
  };
  // What has just begun is on top, wherever they had scrolled to.
  const top = useRef<HTMLElement>(null);
  const begins = act || called ? `${moment}-${state.question?.round.round_id ?? ""}-${called}` : null;
  useEffect(() => {
    if (begins && top.current) top.current.scrollTop = 0;
  }, [begins]);
  return (
    <div className="flex h-full flex-col bg-canvas">
      <header className="flex shrink-0 items-center gap-3 border-b border-border bg-card px-4 py-2">
        <TeacherAvatar fileId={details?.teacherAvatarFileId} name={teacherName} className="size-10 shrink-0" />
        <div className="min-w-0">
          <h1 className="truncate text-subtitle font-semibold text-foreground">{teacherName}</h1>
          <p className="text-caption text-muted-foreground">{t(runs ? "meet.helpsYou" : "meet.helper")}</p>
        </div>
      </header>
      <NoticeStrips controller={controller} onLook={lookAt} work={work} />
      <main ref={top} tabIndex={-1} className="relative flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-4 focus:outline-none">
        {called && (
          <section aria-label={teacherName} className="flex shrink-0 flex-col gap-3">
            <div className="flex items-center gap-3">
              <TeacherTile controller={controller} teacherName={teacherName} size="small" />
              <Caption controller={controller} teacherName={teacherName} className="h-20 min-w-0 flex-1 text-body" />
            </div>
            {!act && (
              <div className="flex h-80 flex-col">
                <ClassStage controller={controller} teacherName={teacherName} camera={null} />
              </div>
            )}
          </section>
        )}
        {act && (
          <section className="shrink-0 rounded-2xl bg-primary-50 p-4">
            <StageAct controller={controller} teacherName={teacherName} camera={null} />
          </section>
        )}
        {runs ? (
          <AssistantPanel controller={controller} camera={NO_CAMERA} work={work} look={look} className="shrink-0" />
        ) : (
          <>
            <section className="flex shrink-0 flex-col gap-3 rounded-2xl border border-border bg-card p-4">
              <h2 className="text-subtitle font-semibold text-foreground">{t("meet.ask", { name: teacherName })}</h2>
              <DoubtsPanel
                controller={controller} teacherName={teacherName} draft={draft} setDraft={setDraft}
                write={{ text: privateText, setText: setPrivateText }} look={look}
              />
            </section>
            {state.leaderboard.top.length > 0 && (
              <section className="flex shrink-0 flex-col gap-2 rounded-2xl border border-border bg-card p-4">
                <h2 className="text-subtitle font-semibold text-foreground">{t("scores.title")}</h2>
                <Scores state={state} myName={controller.myName} />
              </section>
            )}
          </>
        )}
      </main>
      {/* Lost, open somewhere else, or paused: over everything here. */}
      <StageCover controller={controller} />
    </div>
  );
};

/**
 * An AI class inside a meeting: no door and no way out of its own. Everyone
 * the meeting let in comes in by themselves, and what this page cannot show is
 * the meeting's to take away (`onNews`).
 */
export const MeetScreen: React.FC<{ controller: AiClassController; onNews(news: MeetingNews): void }> = ({ controller, onNews }) => {
  const { t } = useTranslation("aiClass");
  const { stage, problem, join, retry, details, state, refusal } = controller;
  const { stage: told, wanted, waiting } = newsOf(controller);
  useEffect(() => onNews({ stage: told, wanted, waiting }), [onNews, told, wanted, waiting]);

  const failed = stage === "error" || (stage === "ready" && problem !== null);
  useEffect(() => {
    if (stage === "ready" && problem === null) {
      void join();
      return;
    }
    if (!failed) return;
    const timer = window.setTimeout(() => (stage === "error" ? retry() : void join()), AGAIN_MS);
    return () => window.clearTimeout(timer);
  }, [stage, problem, failed, join, retry]);

  // Set up to be led by a person: the class is in the meeting, and this is the panel beside it.
  const beside = details?.led === true;
  return (
    <div className="fixed inset-0 z-40 bg-canvas text-foreground">
      {stage === "in" && !state.snapshotSeen && beside ? (
        <div role="status" className="flex flex-col gap-3 p-4">
          <span className="sr-only">{t("settling.title")}</span>
          <Skeleton className="h-10 w-1/2" />
          <Skeleton className="h-24 w-full rounded-2xl" />
        </div>
      ) : stage === "in" ? (
        <>
          {beside ? <SidePanel controller={controller} /> : <LiveClass controller={controller} camera={NO_CAMERA} />}
          <ClassAnnouncer controller={controller} />
        </>
      ) : stage === "over" ? (
        <EndReport controller={controller} title={t(beside ? "meet.overBeside" : "meet.over")} />
      ) : stage === "waiting" ? (
        <Early controller={controller} />
      ) : stage === "refused" ? (
        <Plain
          icon={refusal?.reason === "no_lesson" ? ChalkboardTeacher : Info}
          title={t(refusal?.reason === "no_lesson" ? "meet.nothing" : "meet.off")}
          body={t(refusal?.reason === "no_lesson" ? "meet.nothingBody" : refusal?.reason === "credits" ? "meet.credits" : "meet.offBody")}
        />
      ) : failed ? (
        <ErrorState title={t("error.title")} onRetry={() => (stage === "error" ? retry() : void join())} className="h-full p-6" />
      ) : (
        <div role="status" className="flex flex-col gap-3 p-4">
          <span className="sr-only">{t("settling.title")}</span>
          <Skeleton className="h-10 w-1/2" />
          <Skeleton className="h-24 w-full rounded-2xl" />
        </div>
      )}
    </div>
  );
};
