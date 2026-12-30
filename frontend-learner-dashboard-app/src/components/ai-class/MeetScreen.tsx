import { useCallback, useEffect, useRef, useState } from "react";
import { ArrowUUpLeft, ChalkboardTeacher, HourglassMedium, Info, MicrophoneSlash, type Icon } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { ErrorState } from "@/components/design-system/states";
import { TeacherAvatar } from "@/components/tutor/TeacherAvatar";
import { Skeleton } from "@/components/ui/skeleton";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { MeetingNews } from "@/lib/ai-class/meeting";
import type { ClassRecording } from "@/lib/ai-class/replay/plan";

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
import { ReplayScreen } from "./ReplayScreen";
import { Scores } from "./Scores";
import { Strip } from "./Strip";
import { TeacherTile } from "./TeacherTile";
import { useInHand, type InHand } from "./use-in-hand";
import type { OwnCamera } from "./use-own-camera";
import { useServerClock } from "./use-server-clock";

/** In a meeting nobody's camera is opened here: they have the meeting's own. */
const nothing = (): void => undefined;
const NO_CAMERA: OwnCamera = {
  supported: false, on: false, stream: null, failed: false, opened: false, locked: false, shared: false, turnOn: nothing, turnOff: nothing,
};

/** The class could not be reached: the next try comes by itself. */
const AGAIN_MS = 10_000;
/** There is nothing to show in the meeting. */
const NOTHING_HERE = new Set(["off", "not_found", "not_yours", "cancelled", "closed", "bad_ticket"]);
/** Over, her page gives the meeting's main part back after so many seconds: sooner when she was sent away, as the meeting goes on. */
const BACK_AFTER_S = 60;
const SENT_AWAY_BACK_AFTER_S = 15;
const SENT_AWAY = new Set(["ended_by_staff", "ended_by_leader"]);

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

const isStaff = ({ role, state }: Pick<AiClassController, "role" | "state">): boolean => role === "staff" || role === "assistant" || state.staff;

/** A person has the class now: they lead it, or took it over for a while. The AI teacher only comes when called. */
const personHas = ({ led, speaker }: AiClassController["state"]): boolean => led || speaker !== null;

/** Beside a person who teaches: she speaks to the class now, called for something or given the rest of the lesson. */
export function atWork({ state, details }: Pick<AiClassController, "state" | "details">): boolean {
  if (state.call?.on) return true;
  return details?.led === true && state.snapshotSeen && !state.led && state.phase !== "lobby" && state.phase !== "ended";
}

/** Where this page is in the meeting, for this person. */
export interface MeetPlace {
  /** Beside the meeting, not over its main part. */
  aside: boolean;
  /** This page was in the class: what is said once it is over is news here. */
  been: boolean;
}

/**
 * What needs this person now. Whoever leads put the question themselves, and called the AI teacher themselves; in a
 * class she was to give, they need this page to give it back to her, and to read how it went.
 */
function wantedNow({ stage, state, details, connection }: AiClassController, { been }: MeetPlace, staff: boolean): string | null {
  const hers = details?.led !== true;
  if (stage === "over") return staff && hers && been ? "report" : null;
  if (stage === "refused") return "notice";
  if (stage !== "in") return null;
  // She gives the class, and they are cut off from her.
  if (connection === "lost") return hers && !personHas(state) ? "line" : null;
  if (state.staff) return state.assistant && hers && personHas(state) ? "class" : null;
  const moment = stageMoment(state);
  if (moment === "question") return `question ${state.question?.round.round_id ?? ""}`;
  if (moment === "my_turn") return "turn";
  return atWork({ state, details }) ? "teacher" : null;
}

/** How this page stands, for the meeting around it. */
export function newsOf(controller: AiClassController, place: MeetPlace): MeetingNews {
  const { stage, refusal, role, state } = controller;
  const staff = isStaff(controller);
  const news = (at: MeetingNews["stage"]): MeetingNews => ({
    stage: at, aside: place.aside, wanted: wantedNow(controller, place, staff), waiting: stage === "in" ? waitingFor(controller) : 0,
  });
  const nothing: MeetingNews = { stage: "off", aside: place.aside, wanted: null, waiting: 0 };
  switch (stage) {
    case "in":
      // Who has the class now is known with its first word: until then the page is not put over anything. When that
      // word never comes, the page is where they are told, and where they can try again.
      return state.snapshotSeen || state.oneMoment || controller.connection === "lost" ? news("in") : { ...nothing, stage: "loading" };
    case "over":
      return news("over");
    case "waiting":
      return news("waiting");
    case "refused":
      // Not prepared yet: staff are told what is missing, learners are shown nothing.
      return NOTHING_HERE.has(refusal?.reason ?? "") || !(role === "assistant" || role === "staff") ? nothing : news("waiting");
    default:
      return { ...nothing, stage: "loading" };
  }
}

/** In a class she was to give, learners' microphones are off in the meeting: a person who teaches instead has to know. */
const MicsOff: React.FC = () => {
  const { t } = useTranslation("aiClass");
  const [open, setOpen] = useState(false);
  return (
    <div className="shrink-0">
      <Strip
        icon={<MicrophoneSlash size={18} className="shrink-0 text-warning-600" aria-hidden="true" />}
        action={
          <MyButton type="button" buttonType="text" aria-expanded={open} onClick={() => setOpen(!open)} className="min-h-11 min-w-0 px-1">
            {t("meet.micsHow")}
          </MyButton>
        }
      >
        {t("meet.micsOff")}
      </Strip>
      {open && <p className="border-b border-warning-200 bg-warning-50 px-4 py-2 text-body text-foreground">{t("meet.micsSteps")}</p>}
    </div>
  );
};

/**
 * Beside a class a person teaches: ask the AI teacher, answer the questions
 * put to the class, and see and hear her when she is called. For whoever
 * teaches, the whole of what she can do for them.
 */
const SidePanel: React.FC<{ controller: AiClassController; hand: InHand }> = ({ controller, hand }) => {
  const { t } = useTranslation("aiClass");
  const { draft, setDraft, write, work } = hand;
  const [look, setLook] = useState<LookAt | null>(null);
  const { state, details } = controller;
  const teacherName = details?.teacherName ?? state.info?.teacher_name ?? t("teacher");
  const runs = state.assistant;
  const moment = stageMoment(state);
  const called = atWork(controller);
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
      {state.staff && details?.led !== true && <MicsOff />}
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
              <DoubtsPanel controller={controller} teacherName={teacherName} draft={draft} setDraft={setDraft} write={write} look={look} />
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
 * Her class is over, and this page still lies over the meeting's main part: the way back to the whiteboard under it. It
 * comes by itself after a while, for a class whose teacher goes on there; not for somebody who said that they stay, and
 * not while there is something here for them alone (`holds`).
 */
const BackToMeeting: React.FC<{ seconds: number; holds: boolean; onBack(): void }> = ({ seconds, holds, onBack }) => {
  const { t } = useTranslation("aiClass");
  // Why the class is over may be known only a moment after it is: the time that is left follows it.
  const [gone, setGone] = useState(0);
  const left = Math.max(seconds - gone, 0);
  const [stays, setStays] = useState(false);
  const still = stays || holds;
  const go = useRef(onBack);
  useEffect(() => {
    go.current = onBack;
  });
  useEffect(() => {
    if (still) return;
    if (left <= 0) {
      go.current();
      return;
    }
    const timer = window.setTimeout(() => setGone((s) => s + 1), 1_000);
    return () => window.clearTimeout(timer);
  }, [left, still]);
  return (
    <Strip
      tone="news"
      icon={<ArrowUUpLeft size={18} className="shrink-0 text-primary-500 rtl:-scale-x-100" aria-hidden="true" />}
      action={
        <span className="flex flex-wrap items-center justify-center gap-2">
          <MyButton type="button" onClick={onBack} className="min-h-11">
            {t("meet.back")}
          </MyButton>
          {!still && (
            <MyButton type="button" buttonType="secondary" onClick={() => setStays(true)} className="min-h-11">
              {t("meet.stay")}
            </MyButton>
          )}
        </span>
      }
    >
      {t("meet.goesOn")}
      {/* The seconds are for the eye: said aloud each one would drown everything else. */}
      {!still && <span aria-hidden="true">{t("meet.backIn", { time: countdown(left * 1_000) })}</span>}
    </Strip>
  );
};

/** Asked again by itself while there is nothing for her to do here: what was said stays on the page meanwhile. */
function useSteadyRefusal(now: AiClassController): AiClassController {
  const [kept, setKept] = useState<AiClassController | null>(null);
  const { stage, problem } = now;
  const between = stage === "loading" || stage === "joining" || (stage === "ready" && problem === null);
  const next = stage === "refused" ? now : between ? kept : null;
  if (next !== kept) setKept(next);
  return next ?? now;
}

/**
 * Whether this page lies over the meeting's main part. It does while the AI teacher gives the class, and only then: the
 * meeting draws no whiteboard under it, so whenever a person has the class it goes to the side. Once it is over staff
 * have the whiteboard back at once; a learner keeps what they are looking at there until they go (`goAside`).
 */
function useMeetPlace(controller: AiClassController): MeetPlace & { goAside(): void } {
  const { stage, state, details, connection } = controller;
  const [on, setOn] = useState({ stage: false, been: false, placed: false });
  const inside = stage === "in" && state.snapshotSeen;
  // Cut off for good it does not know who has the class: it is not in anybody's way then.
  const lost = stage === "in" && connection === "lost";
  // As the class ends or goes to another server nobody has it for a moment, and after a break it is not known who has it
  // now: the page stays where it is.
  const told = inside && connection === "connected" && !state.snapshotNeeded;
  const known = told && !state.oneMoment && !state.ending && state.phase !== "ended";
  const onStage = known ? details?.led !== true && !personHas(state) : on.stage && !lost && !(stage === "over" && isStaff(controller));
  const been = on.been || known;
  const placed = stage !== "waiting" && (on.placed || inside || lost || stage === "over" || stage === "refused");
  if (onStage !== on.stage || been !== on.been || placed !== on.placed) setOn({ stage: onStage, been, placed });
  const goAside = useCallback(() => setOn((now) => ({ ...now, stage: false })), []);
  return { aside: details?.led === true || (placed && (stage === "refused" || !onStage)), been, goAside };
}

interface MeetScreenProps {
  controller: AiClassController;
  onNews(news: MeetingNews): void;
  /** Fetches the recording of the class once it is over. Keep the same function between renders. */
  loadReplay?: () => Promise<ClassRecording>;
}

/**
 * An AI class inside a meeting: no door and no way out of its own. Everyone
 * the meeting let in comes in by themselves, and what this page cannot show is
 * the meeting's to take away (`onNews`).
 */
export const MeetScreen: React.FC<MeetScreenProps> = ({ controller: now, onNews, loadReplay }) => {
  const { t } = useTranslation("aiClass");
  const { stage: standing, problem, join, retry } = now;
  const controller = useSteadyRefusal(now);
  const { stage, details, state, refusal } = controller;
  const { aside, been, goAside } = useMeetPlace(controller);
  const hand = useInHand(controller);
  const [watching, setWatching] = useState(false);
  const [watched, setWatched] = useState(false);
  const { stage: told, wanted, waiting } = newsOf(controller, { aside, been });
  useEffect(() => onNews({ stage: told, aside, wanted, waiting }), [onNews, told, aside, wanted, waiting]);

  const failed = standing === "error" || (standing === "ready" && problem !== null);
  useEffect(() => {
    if (standing === "ready" && problem === null) {
      void join();
      return;
    }
    if (!failed) return;
    const timer = window.setTimeout(() => (standing === "error" ? retry() : void join()), AGAIN_MS);
    return () => window.clearTimeout(timer);
  }, [standing, problem, failed, join, retry]);

  // Set up to be led by a person: the class is in the meeting, and this is the panel beside it.
  const beside = details?.led === true;
  const staff = isStaff(controller);
  const canWatch = !beside && loadReplay !== undefined && Boolean(details?.replay || details?.recorded);
  const settling = (
    <div role="status" className="flex flex-col gap-3 p-4">
      <span className="sr-only">{t("settling.title")}</span>
      <Skeleton className="h-10 w-1/2" />
      <Skeleton className="h-24 w-full rounded-2xl" />
    </div>
  );
  return (
    <div className="fixed inset-0 z-40 bg-canvas text-foreground">
      {stage === "in" ? (
        <>
          {!aside ? (
            <LiveClass controller={controller} camera={NO_CAMERA} hand={hand} />
          ) : state.snapshotSeen ? (
            <SidePanel controller={controller} hand={hand} />
          ) : (
            <>
              {settling}
              <StageCover controller={controller} />
            </>
          )}
          <ClassAnnouncer controller={controller} />
        </>
      ) : stage === "over" && watching && loadReplay ? (
        <ReplayScreen load={loadReplay} myName={controller.myName} onExit={() => setWatching(false)} />
      ) : stage === "over" ? (
        <div className="flex h-full flex-col">
          {!aside && now.meeting?.main === true && (
            <BackToMeeting
              seconds={SENT_AWAY.has(state.ended?.reason ?? "") ? SENT_AWAY_BACK_AFTER_S : BACK_AFTER_S}
              holds={watched || state.doubts.own.some((q) => q.state === "care" && !q.closed)}
              onBack={goAside}
            />
          )}
          {staff && !beside && been && <MicsOff />}
          <div className="min-h-0 flex-1">
            <EndReport
              controller={controller} title={t(beside ? "meet.overBeside" : "meet.over")}
              onReplay={canWatch ? () => {
                setWatched(true);
                setWatching(true);
              } : undefined}
            />
          </div>
        </div>
      ) : stage === "waiting" ? (
        <Early controller={controller} />
      ) : stage === "refused" ? (
        <div className="flex h-full flex-col">
          {staff && !beside && <MicsOff />}
          <div className="min-h-0 flex-1">
            <Plain
              icon={refusal?.reason === "no_lesson" ? ChalkboardTeacher : Info}
              title={t(refusal?.reason === "no_lesson" ? "meet.nothing" : "meet.off")}
              body={t(refusal?.reason === "no_lesson" ? "meet.nothingBody" : refusal?.reason === "credits" ? "meet.credits" : "meet.offBody")}
            >
              <MyButton type="button" buttonType="secondary" disable={standing !== "refused"} onClick={retry} className="min-h-11">
                {t("retry")}
              </MyButton>
            </Plain>
          </div>
        </div>
      ) : failed ? (
        <ErrorState title={t("error.title")} onRetry={() => (standing === "error" ? retry() : void join())} className="h-full p-6" />
      ) : (
        settling
      )}
    </div>
  );
};
