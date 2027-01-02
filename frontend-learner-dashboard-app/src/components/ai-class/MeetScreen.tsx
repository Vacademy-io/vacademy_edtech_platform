import { useCallback, useEffect, useRef, useState } from "react";
import { ArrowUUpLeft, ChalkboardTeacher, HourglassMedium, Info, MicrophoneSlash, type Icon } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { ErrorState } from "@/components/design-system/states";
import { TeacherAvatar } from "@/components/tutor/TeacherAvatar";
import { Skeleton } from "@/components/ui/skeleton";
import { isStaff, type AiClassController } from "@/lib/ai-class/controller";
import type { MeetingNews } from "@/lib/ai-class/meeting";
import type { ClassRecording } from "@/lib/ai-class/replay/plan";
import { cn } from "@/lib/utils";

import { AssistantPanel } from "./AssistantPanel";
import { AiMark, CameraTile } from "./CameraTile";
import { Caption } from "./Caption";
import { ClassAnnouncer } from "./ClassAnnouncer";
import { ClassStage, StageAct } from "./ClassStage";
import { DoubtsPanel } from "./Doubts";
import { EndReport } from "./EndReport";
import { countdown } from "./format";
import { LiveClass } from "./LiveClass";
import { stageMoment, type StageMoment } from "./moment";
import { NoticeStrips, StageCover } from "./Notices";
import type { LookAt } from "./OwnQuestions";
import { PanelButton } from "./PanelButton";
import { ReplayScreen } from "./ReplayScreen";
import { Scores } from "./Scores";
import { Strip } from "./Strip";
import { TeacherTile } from "./TeacherTile";
import { TypedAnswersContext } from "./typed-answers";
import { useFlat } from "./use-flat";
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
/** A phone's screen goes back so many seconds after what it was given up for: long enough to see how the question went. */
const PHONE_BACK_AFTER_S = 12;
/** What staff are only told: nothing waits for them here, and they go when they like. */
const ONLY_TOLD = new Set(["class", "report", "notice"]);
/**
 * Beside a person's class: for this long her page keeps the meeting's main part while it does not know how the class
 * stands. Long enough for a class that goes to another server in good order, or is being ended; after it the whiteboard
 * is the person's again.
 */
const UNSURE_MS = 10_000;

interface PlainProps {
  icon: Icon;
  title: string;
  body?: string;
  /** There is no height for the picture. */
  flat: boolean;
  children?: React.ReactNode;
}

const Plain: React.FC<PlainProps> = ({ icon: IconCmp, title, body, flat, children }) => (
  <main className="flex h-full flex-col overflow-y-auto p-4 sm:p-6">
    <div className="m-auto flex flex-col items-center gap-3 text-center">
      {!flat && (
        <span className="grid size-14 place-items-center rounded-full bg-muted text-foreground">
          <IconCmp size={28} aria-hidden="true" />
        </span>
      )}
      <h1 className="text-balance text-h3 font-semibold text-foreground">{title}</h1>
      {body && <p className="max-w-md text-body text-muted-foreground">{body}</p>}
      {children}
    </div>
  </main>
);

/** Too early: how long still. */
const Early: React.FC<{ controller: AiClassController; flat: boolean }> = ({ controller, flat }) => {
  const { t } = useTranslation("aiClass");
  const now = useServerClock(controller.serverNow);
  const { door, details } = controller;
  const at = door?.startsAtMs ?? null;
  return (
    <Plain icon={HourglassMedium} title={details?.title ?? t("meet.title")} flat={flat}>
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
  /** Beside a class a person teaches: she is called, and to have the main part now. */
  staged: boolean;
  /** She has had it in such a class: whoever teaches gets their panel back each time she is done. */
  stood: boolean;
  /**
   * Beside a class a person teaches: for longer than a moment it has not been known how the class stands (her server is
   * away, or this page's line to it). The whiteboard is theirs again until it is.
   */
  away: boolean;
}

/**
 * What needs this person now. Whoever leads put the question themselves, and called the AI teacher themselves; in a
 * class she was to give, they need this page to give it back to her, and to read how it went.
 */
function wantedNow({ stage, state, details, connection }: AiClassController, { been, stood, staged, away }: MeetPlace, staff: boolean): string | null {
  const hers = details?.led !== true;
  if (stage === "over") return staff && hers && been ? "report" : null;
  if (stage === "refused") return "notice";
  if (stage !== "in") return null;
  // Beside a person's class she speaks to everyone only while nobody has taken the word from her.
  const speaks = atWork({ state, details }) && (hers || state.speaker === null);
  // They are cut off from her while she gives the class, or while she speaks to it: they are told, where they can try again.
  if (connection === "lost") return (hers ? !personHas(state) : speaks) ? "line" : null;
  // Their own class: the panel that was taken from the side for her comes back as soon as she has the middle no longer
  // (she is done, they took the word from her, or she is away), not before she ever had it.
  if (state.staff) return state.assistant && (personHas(state) || away) && (hers || (stood && !staged)) ? "class" : null;
  const moment = stageMoment(state);
  // Once its time is up nothing is asked of them: how it went can wait until she has the class again.
  if (moment === "question" && !state.question?.closed) return `question ${state.question?.round.round_id ?? ""}`;
  if (moment === "my_turn") return "turn";
  // (While she is away there is nothing of hers to look at: the class is the person's.)
  return speaks && !away ? "teacher" : null;
}

type Standing = Omit<MeetingNews, "done">;

/** How this page stands, for the meeting around it. */
export function newsOf(controller: AiClassController, place: MeetPlace): Standing {
  const { stage, refusal, role, state } = controller;
  const staff = isStaff(controller);
  const news = (at: MeetingNews["stage"]): Standing => ({
    stage: at, aside: place.aside, staged: place.staged, wanted: wantedNow(controller, place, staff), waiting: stage === "in" ? waitingFor(controller) : 0,
  });
  const nothing: Standing = { stage: "off", aside: place.aside, staged: false, wanted: null, waiting: 0 };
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

/**
 * In a class she gives, the meeting's own button for raising a hand is the one for her. What a learner does with it goes
 * to her queue, and once she has called them their hand goes down there. (Beside a person who teaches it is for that person.)
 */
function useMeetingHand({ stage, state, details, meeting, setHand }: AiClassController, lower?: () => void): void {
  const raised = meeting?.hand ?? null;
  const up = state.hand.asking ?? state.hand.up;
  const called = state.floor.mine !== null;
  const hers = stage === "in" && state.snapshotSeen && !state.staff && details?.led !== true;
  /** `had`: she called them for the hand that is still up there. */
  const last = useRef({ called: false, had: false });
  useEffect(() => {
    const { current: before } = last;
    if (raised !== true) before.had = false;
    const begins = called && !before.called;
    before.called = called;
    if (!hers || raised === null) return;
    if (begins && raised) {
      before.had = true;
      lower?.();
    } else if (!called && !before.had && raised !== up) setHand(raised);
  }, [hers, raised, up, called, setHand, lower]);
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
          <PanelButton type="button" buttonType="text" aria-expanded={open} onClick={() => setOpen(!open)} className="min-h-11 min-w-0 px-1">
            {t("meet.micsHow")}
          </PanelButton>
        }
      >
        {t("meet.micsOff")}
      </Strip>
      {open && <p className="border-b border-warning-200 bg-warning-50 px-4 py-2 text-body text-foreground">{t("meet.micsSteps")}</p>}
    </div>
  );
};

/** Hers, and nothing without her voice. */
const STANDS_STILL = new Set<StageMoment>(["thanks", "leaderboard", "doubts"]);

interface SidePanelProps {
  controller: AiClassController;
  hand: InHand;
  /** On a phone held sideways: wide and low, with a line of its own above it. */
  flat: boolean;
  /** The way back to what this page was put over. */
  back: React.ReactNode;
  /** This person has begun something here. */
  onBusy(): void;
}

/**
 * Beside a class a person teaches: ask the AI teacher, answer the questions
 * put to the class, and see and hear her when she is called. For whoever
 * teaches, the whole of what she can do for them.
 */
const SidePanel: React.FC<SidePanelProps> = ({ controller, hand, flat, back, onBusy }) => {
  const { t } = useTranslation("aiClass");
  const { draft, setDraft, write, work } = hand;
  const [look, setLook] = useState<LookAt | null>(null);
  const { state, details } = controller;
  const teacherName = details?.teacherName ?? state.info?.teacher_name ?? t("teacher");
  const runs = state.assistant;
  const moment = stageMoment(state);
  const called = atWork(controller);
  // She was stopped in the middle of something of hers, which stands still until she goes on: here it is out of date.
  // Not a question that is open still, and not how one went: those are this learner's own.
  const stale = !called && state.speaker !== null && (STANDS_STILL.has(moment) || (moment === "question" && state.question?.closed === true));
  const act = !stale && moment !== "board" && moment !== "lobby" && moment !== "settling";
  const lookAt = (id: string) => {
    onBusy();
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
    <div className="flex h-full flex-col bg-card">
      {flat ? (
        <h1 className="sr-only">{teacherName}</h1>
      ) : (
        <header className="flex shrink-0 items-center gap-2 border-b border-border px-3 py-2">
          <TeacherAvatar fileId={details?.teacherAvatarFileId} name={teacherName} className="size-10 shrink-0" />
          <div className="min-w-0">
            <h1 className="flex items-center gap-1.5 text-subtitle font-semibold text-foreground">
              <span className="truncate">{teacherName}</span>
              {!runs && <AiMark className="bg-muted text-muted-foreground" />}
            </h1>
            <p className="text-caption text-muted-foreground">{t(runs ? "meet.helpsYou" : "meet.helper")}</p>
          </div>
        </header>
      )}
      {back}
      <NoticeStrips controller={controller} onLook={lookAt} work={work} />
      {state.staff && details?.led !== true && <MicsOff />}
      {/* The panel is narrow: no frames within it, so that its width goes to what is in it. */}
      <main ref={top} tabIndex={-1} className="relative flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto p-3 focus:outline-none">
        {called && !(flat && act) && (
          <section aria-label={teacherName} className={cn("flex shrink-0 gap-3", flat ? "h-full flex-row-reverse" : "flex-col")}>
            <div className={cn("flex gap-3", flat ? "w-52 shrink-0 items-start" : "items-center")}>
              {runs ? (
                <TeacherTile controller={controller} teacherName={teacherName} size={flat ? "tiny" : "small"} />
              ) : (
                <CameraTile controller={controller} teacherName={teacherName} small named className={flat ? "h-14" : "h-20"} />
              )}
              <div className={cn("flex min-w-0 flex-1", flat ? "h-full" : "h-20 items-center")}>
                <Caption controller={controller} teacherName={teacherName} className="tutor-whole-lines w-full text-body" />
              </div>
            </div>
            {!act && (
              <div className={cn("flex flex-col", flat ? "min-w-0 flex-1" : "h-80", !runs && "border border-border")}>
                <ClassStage controller={controller} teacherName={teacherName} camera={null} flat={flat} sheet={!runs} />
              </div>
            )}
          </section>
        )}
        {act && (
          <section className="shrink-0 rounded-2xl bg-primary-50 p-3">
            <StageAct controller={controller} teacherName={teacherName} camera={null} flat={flat} />
          </section>
        )}
        {runs ? (
          <AssistantPanel controller={controller} camera={NO_CAMERA} work={work} look={look} className="shrink-0 rounded-none border-0 p-0 shadow-none" />
        ) : (
          <>
            <section onPointerDownCapture={onBusy} onKeyDownCapture={onBusy} className="flex shrink-0 flex-col gap-3">
              <h2 className="text-subtitle font-semibold text-foreground">{t("meet.ask", { name: teacherName })}</h2>
              <DoubtsPanel controller={controller} teacherName={teacherName} draft={draft} setDraft={setDraft} write={write} look={look} />
            </section>
            {state.leaderboard.top.length > 0 && (
              <section className="flex shrink-0 flex-col gap-2 border-t border-border pt-4">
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

interface BackToMeetingProps {
  seconds: number;
  /** It does not go by itself: they said that they stay, or there is something here for them alone. */
  holds: boolean;
  /** Over all of the meeting, on a phone held sideways, this is the page's top line, with this in it: it is always there. */
  line: React.ReactNode;
  onStay(): void;
  onBack(): void;
}

/**
 * This page lies over the whiteboard, and what it is there for is over: her class over the meeting's main part, or a
 * question that was put over a phone's whole screen. The way back comes by itself after a while, as the class goes on there.
 */
const BackToMeeting: React.FC<BackToMeetingProps> = ({ seconds, holds, line, onStay, onBack }) => {
  const { t } = useTranslation("aiClass");
  // Why the class is over may be known only a moment after it is: the time that is left follows it.
  const [gone, setGone] = useState(0);
  const left = Math.max(seconds - gone, 0);
  const go = useRef(onBack);
  useEffect(() => {
    go.current = onBack;
  });
  useEffect(() => {
    if (holds) return;
    if (left <= 0) {
      go.current();
      return;
    }
    const timer = window.setTimeout(() => setGone((s) => s + 1), 1_000);
    return () => window.clearTimeout(timer);
  }, [left, holds]);
  const time = countdown(left * 1_000);
  if (line) {
    return (
      <div className="flex min-h-11 shrink-0 items-center justify-between gap-3 border-b border-border bg-card pe-3">
        <PanelButton type="button" buttonType="text" onClick={onBack} className="min-h-11 min-w-0 gap-2 px-3">
          <ArrowUUpLeft size={18} className="shrink-0 rtl:-scale-x-100" aria-hidden="true" />
          {t("meet.back")}
        </PanelButton>
        {holds ? (
          line
        ) : (
          <span className="flex min-w-0 items-center gap-3">
            <span aria-hidden="true" className="text-caption text-muted-foreground">{t("meet.backIn", { time })}</span>
            <PanelButton type="button" buttonType="text" onClick={onStay} className="min-h-11 shrink-0 px-2">
              {t("meet.stay")}
            </PanelButton>
          </span>
        )}
      </div>
    );
  }
  return (
    <Strip
      tone="news"
      icon={<ArrowUUpLeft size={18} className="shrink-0 text-primary-500 rtl:-scale-x-100" aria-hidden="true" />}
      action={
        <span className="flex flex-wrap items-center justify-center gap-2">
          <PanelButton type="button" onClick={onBack} className="min-h-11">
            {t("meet.back")}
          </PanelButton>
          {!holds && (
            <PanelButton type="button" buttonType="secondary" onClick={onStay} className="min-h-11">
              {t("meet.stay")}
            </PanelButton>
          )}
        </span>
      }
    >
      {t("meet.goesOn")}
      {/* The seconds are for the eye: said aloud each one would drown everything else. */}
      {!holds && <span aria-hidden="true">{t("meet.backIn", { time })}</span>}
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
 *
 * Beside a class a person teaches it is at the side, and asks for the main part only while they have called her (and
 * nobody has taken the word from her): what she writes is seen by all then, as large as the teacher's own whiteboard.
 */
function useMeetPlace(controller: AiClassController): MeetPlace & { goAside(): void } {
  const { stage, state, details, connection, meeting } = controller;
  const [on, setOn] = useState({ stage: false, been: false, placed: false, stood: false });
  const [away, setAway] = useState(false);
  const beside = details?.led === true;
  const inside = stage === "in" && state.snapshotSeen;
  // Cut off for good it does not know who has the class: it is not in anybody's way then.
  const lost = stage === "in" && connection === "lost";
  // As the class ends or goes to another server nobody has it for a moment, and after a break it is not known who has it
  // now: the page stays where it is.
  const told = inside && connection === "connected" && !state.snapshotNeeded;
  const known = told && !state.oneMoment && !state.ending && state.phase !== "ended";
  const hers = beside ? atWork(controller) && state.speaker === null : !personHas(state);
  // Beside a person's class nothing of hers stays over their whiteboard once the class is not known to be going on: not
  // when it is over, and not for longer than a moment while her server is away or this page has no line to it. (Nothing
  // on the page could be pressed to get the whiteboard back: all of it goes to her server.)
  const unsure = beside && stage === "in" && !known;
  useEffect(() => {
    if (!unsure) {
      setAway(false);
      return undefined;
    }
    const timer = window.setTimeout(() => setAway(true), UNSURE_MS);
    return () => window.clearTimeout(timer);
  }, [unsure]);
  const gone = unsure && away;
  const onStage = known ? hers : on.stage && !lost && !(beside ? stage !== "in" || gone : stage === "over" && isStaff(controller));
  const been = on.been || known;
  const placed = stage !== "waiting" && (on.placed || inside || lost || stage === "over" || stage === "refused");
  // (Had, as the meeting says: one that keeps her at the side, for a shared screen or because it cannot move her, has
  // taken no panel from anybody.)
  const stood = on.stood || (beside && onStage && meeting?.main === true);
  if (onStage !== on.stage || been !== on.been || placed !== on.placed || stood !== on.stood) setOn({ stage: onStage, been, placed, stood });
  const goAside = useCallback(() => setOn((now) => ({ ...now, stage: false })), []);
  return { aside: beside ? !onStage : placed && (stage === "refused" || !onStage), been, staged: beside && onStage, stood, away: gone, goAside };
}

interface MeetScreenProps {
  controller: AiClassController;
  onNews(news: MeetingNews): void;
  /** They want the page closed, where the meeting left that to the page (`ClassMeeting.closable`). */
  onClose?(): void;
  /** The hand they raised in the meeting goes down: she has called them. Keep the same function between renders. */
  onLowerHand?(): void;
  /** Fetches the recording of the class once it is over. Keep the same function between renders. */
  loadReplay?: () => Promise<ClassRecording>;
}

/**
 * An AI class inside a meeting: no door and no way out of its own. Everyone
 * the meeting let in comes in by themselves, and what this page cannot show is
 * the meeting's to take away (`onNews`).
 */
export const MeetScreen: React.FC<MeetScreenProps> = ({ controller: now, onNews, onClose, onLowerHand, loadReplay }) => {
  const { t } = useTranslation("aiClass");
  const { stage: standing, problem, join, retry } = now;
  const controller = useSteadyRefusal(now);
  const { stage, details, state, refusal } = controller;
  const place = useMeetPlace(controller);
  const { goAside } = place;
  // Beside a person's class the meeting has the last word: a shared screen keeps her at the side, and so does a meeting
  // that does not know how to move her. Until she is over its main part, this is her panel.
  const aside = place.aside || (details?.led === true && now.meeting?.main !== true);
  const hand = useInHand(controller);
  const [watching, setWatching] = useState(false);
  const [watched, setWatched] = useState(false);
  const { stage: told, wanted, waiting } = newsOf(controller, place);
  const staff = isStaff(controller);
  useMeetingHand(now, onLowerHand);

  // What lies under this page is the meeting's again: her class over the main part is over, or what a phone's screen was
  // given up for.
  const overMain = stage === "over" && !aside && now.meeting?.main === true;
  const lent = aside && now.meeting?.lent === true;
  const [stays, setStays] = useState(false);
  const [doneWith, setDoneWith] = useState<{ wanted: string | null } | null>(null);
  if (stays && !overMain && !lent) setStays(false);
  if (doneWith && (!lent || doneWith.wanted !== wanted)) setDoneWith(null);
  const done = lent && doneWith?.wanted === wanted;
  const served = lent && !done && (wanted === null || (staff && ONLY_TOLD.has(wanted)));
  const goes = overMain || served;
  const closable = aside && now.meeting?.closable === true;
  const flat = useFlat() || closable;
  const teacherName = details?.teacherName ?? state.info?.teacher_name ?? t("meet.title");
  const back = (goes || closable) && (
    <BackToMeeting
      key={goes ? "goes" : "stays"}
      seconds={stage !== "over" ? PHONE_BACK_AFTER_S : SENT_AWAY.has(state.ended?.reason ?? "") ? SENT_AWAY_BACK_AFTER_S : BACK_AFTER_S}
      holds={!goes || stays || watched || staff || state.doubts.own.some((q) => q.state === "care" && !q.closed)}
      line={
        closable && (
          <span className="flex min-w-0 items-center gap-2">
            <TeacherAvatar fileId={details?.teacherAvatarFileId} name={teacherName} className="size-8 shrink-0" />
            <span className="truncate text-body font-semibold text-foreground">{teacherName}</span>
            {!staff && <AiMark className="bg-muted text-muted-foreground" />}
          </span>
        )
      }
      onStay={() => setStays(true)}
      onBack={() => (served ? setDoneWith({ wanted }) : closable ? onClose?.() : goAside())}
    />
  );
  const strip = !closable && back;
  const { aside: toSide, staged } = place;
  useEffect(() => onNews({ stage: told, aside: toSide, staged, wanted, waiting, done }), [onNews, told, toSide, staged, wanted, waiting, done]);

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
  // The room a learner has with her: from the time before the class on, without a change as it begins.
  const early = stage === "waiting" || ((stage === "ready" || stage === "joining") && !failed);
  const room = !staff && !aside && (stage === "in" || early);
  const backdrop = room ? now.meeting?.backdrop : null;
  const canWatch = !beside && loadReplay !== undefined && Boolean(details?.replay || details?.recorded);
  const settling = (
    <div role="status" className="flex flex-col gap-3 p-4">
      <span className="sr-only">{t("settling.title")}</span>
      <Skeleton className="h-10 w-1/2" />
      <Skeleton className="h-24 w-full rounded-2xl" />
    </div>
  );
  return (
    <div
      className={cn("fixed inset-0 z-40 flex flex-col", room ? "bg-neutral-900 text-white" : "bg-canvas text-foreground")}
      // Dynamic: the colour that the meeting has around its own pictures and whiteboard.
      style={backdrop ? { backgroundColor: backdrop } : undefined}
    >
      {closable && back}
      <div className="relative min-h-0 flex-1">
        {stage === "in" || room ? (
          // The class is another screen in the middle than at the side: half an answer goes with it from one to the other.
          <TypedAnswersContext.Provider value={hand.typed}>
            {!aside ? (
              <LiveClass controller={controller} camera={NO_CAMERA} hand={hand} />
            ) : state.snapshotSeen ? (
              <SidePanel controller={controller} hand={hand} flat={closable} back={strip} onBusy={() => lent && setStays(true)} />
            ) : (
              <>
                {settling}
                <StageCover controller={controller} />
              </>
            )}
            {stage === "in" && <ClassAnnouncer controller={controller} />}
          </TypedAnswersContext.Provider>
        ) : stage === "over" && watching && loadReplay ? (
          <ReplayScreen load={loadReplay} myName={controller.myName} onExit={() => setWatching(false)} />
        ) : stage === "over" ? (
          <div className="flex h-full flex-col">
            {strip}
            {staff && !beside && place.been && <MicsOff />}
            <div className="min-h-0 flex-1">
              <EndReport
                controller={controller}
                // A learner's class is over, like any other: only for staff there is more to say about her.
                title={beside ? t("meet.left", { name: teacherName }) : staff ? t("meet.over") : undefined}
                onReplay={canWatch ? () => {
                  setWatched(true);
                  setWatching(true);
                } : undefined}
              />
            </div>
          </div>
        ) : stage === "waiting" ? (
          <Early controller={controller} flat={flat} />
        ) : stage === "refused" ? (
          <div className="flex h-full flex-col">
            {strip}
            {staff && !beside && <MicsOff />}
            <div className="min-h-0 flex-1">
              <Plain
                icon={refusal?.reason === "no_lesson" ? ChalkboardTeacher : Info}
                title={t(refusal?.reason === "no_lesson" ? "meet.nothing" : "meet.off")}
                body={t(refusal?.reason === "no_lesson" ? "meet.nothingBody" : refusal?.reason === "credits" ? "meet.credits" : "meet.offBody")}
                flat={flat}
              >
                <PanelButton type="button" buttonType="secondary" disable={standing !== "refused"} onClick={retry} className="min-h-11">
                  {t("retry")}
                </PanelButton>
              </Plain>
            </div>
          </div>
        ) : failed ? (
          <ErrorState title={t("error.title")} onRetry={() => (standing === "error" ? retry() : void join())} className="h-full p-6" />
        ) : (
          settling
        )}
      </div>
    </div>
  );
};
