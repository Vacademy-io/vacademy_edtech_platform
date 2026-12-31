import { useEffect, useRef, useState } from "react";
import {
  ArrowCounterClockwise, CaretDown, CaretUp, ChalkboardTeacher, ChatCircleDots, Check, EyeSlash, GearSix, HandPalm, Info, Lightbulb, ListNumbers, Microphone, MicrophoneSlash, Pause, Play, PlayCircle, Question, Screencast,
  SkipForward, SquaresFour, Stop, UsersThree, VideoCamera, VideoCameraSlash, WarningCircle,
} from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter,
  AlertDialogHeader, AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { AiClassController } from "@/lib/ai-class/controller";
import { looksAway } from "@/lib/ai-class/devices";
import type { RosterEvent, RosterPerson } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { useActiveness } from "./activeness";
import { PrivateMessages, Questions, WrittenAnswers } from "./AssistQuestions";
import { DeviceCheck } from "./DeviceCheck";
import { goLive, startClass } from "./go-live";
import { LeadCard } from "./LeadCard";
import { lessonTopics, placeTitle } from "./lesson-topics";
import { LessonSteps } from "./LessonSteps";
import type { LookAt } from "./OwnQuestions";
import { PanelButton } from "./PanelButton";
import { QuickQuestionDialog } from "./QuickQuestionDialog";
import { useSpeakerName } from "./SpeakerTile";
import { hasSuggestions, Suggestions } from "./Suggestions";
import { openOnDesk, useDeskWork, type DeskWork } from "./use-desk-work";
import { useKeepPlace } from "./use-keep-place";
import { useNumbers } from "./use-numbers";
import type { OwnCamera } from "./use-own-camera";

/** Why the teacher did not do what was asked, in words; anything new gets the general line. */
const REFUSALS = new Set(["someone_is_speaking", "not_in_class", "no_question", "bad_options", "too_many_waiting", "bad_topic", "not_live", "guest_left",
  "guest_declined", "guest_no_answer", "guest_failed", "not_led", "busy", "no_questions", "nothing_left", "no_text", "no_reply", "more"]);

export const Line: React.FC<{ tone: "problem" | "note"; children: React.ReactNode }> = ({ tone, children }) => (
  <p
    role={tone === "problem" ? "alert" : "status"}
    className={cn(
      "flex items-start gap-2 rounded-xl px-3 py-2 text-body text-foreground",
      tone === "problem" ? "bg-warning-50" : "bg-info-50",
    )}
  >
    {tone === "problem" ? (
      <WarningCircle size={18} weight="fill" className="mt-0.5 shrink-0 text-warning-600" aria-hidden="true" />
    ) : (
      <Info size={18} weight="fill" className="mt-0.5 shrink-0 text-info-500" aria-hidden="true" />
    )}
    <span>{children}</span>
  </p>
);

/** What the teacher answered to the last thing this assistant asked of her. It goes away by itself. */
const ControlNote: React.FC<{ controller: AiClassController; work: DeskWork }> = ({ controller, work }) => {
  const { t } = useTranslation("aiClass");
  const note = controller.state.controlNote;
  // Why a reply came back is said where it was written.
  if (!note || note === work.told) return null;
  if (note.reason !== null) {
    return <Line tone="problem">{t(REFUSALS.has(note.reason) ? `assist.refused.${note.reason}` : "assist.refused.fallback")}</Line>;
  }
  // Once the question is in front of the class, the class itself says so.
  return note.action === "ask_now" && controller.state.question === null && controller.state.reveal === null ? <Line tone="note">{t("assist.ask.taken")}</Line> : null;
};

/** Give one learner a turn to speak aloud. Only somebody who is live can: the learner talks with them. */
export const LetSpeak: React.FC<{ controller: AiClassController; identity: string; name: string }> = ({ controller, identity, name }) => {
  const { t } = useTranslation("aiClass");
  const { assist, state } = controller;
  if (assist.floor !== "mine" || controller.meeting) return null;
  if (state.guest?.identity === identity) {
    // The way to end it stands where it was given.
    return (
      <PanelButton type="button" buttonType="secondary" scale="small" onClick={assist.stopSpeak} className="min-h-11 min-w-0 shrink-0 gap-2">
        <MicrophoneSlash size={16} />
        {t("assist.guest.stop")}
      </PanelButton>
    );
  }
  return (
    <PanelButton
      type="button"
      buttonType="secondary"
      scale="small"
      aria-label={t("assist.guest.letName", { name })}
      onClick={() => assist.letSpeak(identity)}
      className="min-h-11 min-w-0 shrink-0 gap-2"
    >
      <Microphone size={16} />
      {t("assist.guest.let")}
    </PanelButton>
  );
};

const LetIn: React.FC<{ controller: AiClassController; person: RosterPerson }> = ({ controller, person }) => {
  const { t } = useTranslation("aiClass");
  return (
    <PanelButton
      type="button"
      scale="small"
      aria-label={t("assist.roster.letInName", { name: person.name })}
      onClick={() => controller.assist.excuseCamera(person.identity)}
      className="min-h-11 min-w-0 shrink-0"
    >
      {t("assist.roster.letIn")}
    </PanelButton>
  );
};

/** Learners waiting outside a class that needs a camera, because theirs does not open: first thing in the panel. */
const AskingIn: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const asking = controller.state.roster?.people.filter((p) => p.here && p.asks_in) ?? [];
  if (asking.length === 0) return null;
  return (
    <ul role="status" className="flex max-h-60 flex-col gap-2 overflow-y-auto rounded-xl bg-warning-50 p-3">
      {asking.map((person) => (
        <li key={person.identity} className="flex items-center gap-2">
          <div className="min-w-0 flex-1">
            <p className="truncate text-body font-semibold text-foreground">{person.name}</p>
            <p className="text-caption text-foreground">{t("assist.roster.asksIn")}</p>
          </div>
          <LetIn controller={controller} person={person} />
        </li>
      ))}
    </ul>
  );
};

const Person: React.FC<{ controller: AiClassController; person: RosterPerson }> = ({ controller, person }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { here, hand, now, answered } = person;
  const acts = useActiveness(controller.serverNow)(person);
  return (
    <li className="flex items-center gap-2 px-3 py-2">
      <span aria-hidden="true" className={cn("size-2 shrink-0 rounded-full", here ? "bg-success-500" : "bg-border")} />
      <div className="min-w-0 flex-1">
        <p className={cn("truncate text-body", here ? "text-foreground" : "text-muted-foreground")}>{person.name}</p>
        <p className="text-caption text-muted-foreground">
          {!here && <span>{t("assist.roster.gone")} · </span>}
          {here && person.asks_in && <span className="font-semibold text-foreground">{t("assist.roster.asksIn")} · </span>}
          {answered > 0
            ? t("assist.roster.score", { correct: number(person.correct), answered: number(answered), points: number(person.points) })
            : t("assist.roster.noAnswers")}
        </p>
        {acts && !person.asks_in && (
          <p className="text-caption text-muted-foreground">
            <span className="font-semibold text-foreground">{acts.label}</span>
            {acts.why && <span> · {acts.why}</span>}
          </p>
        )}
      </div>
      {hand && <HandPalm size={18} weight="fill" role="img" aria-label={t("assist.roster.hand")} className="shrink-0 text-warning-600" />}
      {here && now === true && (
        <Check size={18} weight="bold" role="img" aria-label={t("assist.roster.answeredNow")} className="shrink-0 text-success-600" />
      )}
      {here && person.camera === false && !person.asks_in && (
        <VideoCameraSlash size={18} role="img" aria-label={t("assist.roster.noCamera")} className="shrink-0 text-muted-foreground" />
      )}
      {here && person.asks_in && (
        <LetIn controller={controller} person={person} />
      )}
      {here && !person.asks_in && <LetSpeak controller={controller} identity={person.identity} name={person.name} />}
    </li>
  );
};

/** Who came, by name: here or gone, how they are doing, and who has answered the question that is open. */
const Roster: React.FC<{ controller: AiClassController; roster: RosterEvent }> = ({ controller, roster }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { people, here, left } = roster;
  if (people.length === 0) return <p className="text-caption text-muted-foreground">{t("assist.roster.empty")}</p>;
  const present = people.filter((p) => p.here);
  const open = present.some((p) => p.now !== null);
  const more = here + left - people.length;
  return (
    <div className="flex flex-col gap-2">
      <p className="text-caption text-muted-foreground">{t("assist.roster.counts", { here: number(here), left: number(left) })}</p>
      {open && (
        <p role="status" className="text-caption font-semibold text-foreground">
          {t("assist.roster.answering", { done: number(present.filter((p) => p.now).length), here: number(present.length) })}
        </p>
      )}
      <ul
        // Focusable, so the list can be scrolled from the keyboard.
        tabIndex={0}
        aria-label={t("assist.roster.title")}
        className="max-h-72 divide-y divide-border overflow-y-auto rounded-xl border border-border"
      >
        {people.map((person) => (
          <Person key={person.identity} controller={controller} person={person} />
        ))}
      </ul>
      {more > 0 && <p className="text-caption text-muted-foreground">{t("assist.roster.more", { more: number(more) })}</p>}
    </div>
  );
};

/** A phone's browser cannot share its screen: the button is left out there. */
const CAN_SHARE_SCREEN = typeof navigator !== "undefined" && Boolean(navigator.mediaDevices?.getDisplayMedia);

/** This person's camera before anyone else sees it. */
const Preview: React.FC<{ camera: OwnCamera }> = ({ camera }) => {
  const { t } = useTranslation("aiClass");
  const video = useRef<HTMLVideoElement>(null);
  const { stream } = camera;
  useEffect(() => {
    if (video.current) video.current.srcObject = stream;
  }, [stream]);
  return (
    // Small on purpose: the button that takes the class over stays in view below it on a laptop.
    <div className="flex items-center gap-3">
      <div className="aspect-video w-32 shrink-0 overflow-hidden rounded-xl border border-border bg-card">
        <video ref={video} autoPlay muted playsInline aria-label={t("assist.speak.preview")} className={cn("size-full object-cover", !looksAway(stream?.getVideoTracks()[0]) && "-scale-x-100")} />
      </div>
      <p className="flex min-w-0 items-start gap-1 text-caption text-muted-foreground">
        <EyeSlash size={14} className="mt-0.5 shrink-0" aria-hidden="true" />
        <span>{t("assist.speak.previewNote")}</span>
      </p>
    </div>
  );
};

/** The class goes back to the AI teacher: where she stopped, or at another step picked first. */
const HandBack: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { assist } = controller;
  const [picking, setPicking] = useState(false);
  const title = placeTitle(controller);
  return (
    <>
      <PanelButton type="button" scale="large" onClick={assist.giveBack} className="min-h-12 w-full gap-2">
        <PlayCircle size={20} weight="fill" />
        {t("assist.speak.giveBack")}
      </PanelButton>
      {title && <p className="break-words text-caption text-foreground">{t("assist.speak.carriesOn", { title })}</p>}
      {lessonTopics(controller).length > 0 && (
        <PanelButton type="button" buttonType="secondary" onClick={() => setPicking(true)} className="min-h-11 w-full gap-2">
          <ListNumbers size={18} />
          {t("assist.speak.elsewhere")}
        </PanelButton>
      )}
      <Dialog open={picking} onOpenChange={setPicking}>
        <DialogContent aria-describedby={undefined} className="max-h-screen-80 max-w-vw-90 overflow-y-auto rounded-2xl p-4 sm:max-w-lg sm:p-6">
          <DialogHeader>
            <DialogTitle>{t("assist.speak.elsewhereTitle")}</DialogTitle>
          </DialogHeader>
          <LessonSteps
            controller={controller}
            lobby={false}
            onPick={(topic, step) => {
              setPicking(false);
              assist.goTo(topic, step);
              assist.giveBack();
            }}
          />
        </DialogContent>
      </Dialog>
    </>
  );
};

/**
 * Taking the class over from the AI teacher and giving it back. Before going
 * live the camera is only a preview; live, this person's picture is in the
 * teacher's place on every screen, their own included.
 */
const Speak: React.FC<{ controller: AiClassController; camera: OwnCamera }> = ({ controller, camera }) => {
  const { t } = useTranslation("aiClass");
  const { assist, state } = controller;
  const { floor, publishing, comesBack } = assist;
  const { led } = state;
  const speakerName = useSpeakerName(controller);
  const other = floor === "none" ? speakerName : null;
  // Taking over a second time is one press: the camera choice is as they left it when they handed back.
  const cameraAgain = useRef(false);
  const liveCamera = floor === "mine" ? publishing.camera : null;
  useEffect(() => {
    if (liveCamera !== null) cameraAgain.current = liveCamera;
  }, [liveCamera]);
  const over = state.phase === "ended";
  const { turnOn } = camera;
  useEffect(() => {
    // Live again in a moment by themselves: a preview now would hold the camera they need.
    if (floor !== "none" || !cameraAgain.current || comesBack) return;
    cameraAgain.current = false;
    if (!over) turnOn();
  }, [floor, over, turnOn, comesBack]);

  if (floor === "mine") {
    return (
      <div className="flex flex-col gap-3 rounded-xl border border-danger-200 bg-danger-50 p-3">
        <p role="status" className="flex items-center gap-2 text-body font-semibold text-foreground">
          <span aria-hidden="true" className="size-2.5 shrink-0 rounded-full bg-danger-500 motion-safe:animate-pulse" />
          {t(publishing.camera ? "assist.speak.liveCamera" : "assist.speak.live")}
        </p>
        {state.guest && (
          <div className="flex flex-col gap-2 rounded-xl border border-border bg-card p-3">
            <p role="status" className="text-body font-semibold text-foreground">
              {t(state.guest.on ? "assist.guest.speaking" : "assist.guest.waiting", { name: state.guest.name })}
            </p>
            <PanelButton type="button" buttonType="secondary" onClick={assist.stopSpeak} className="min-h-11 w-full gap-2">
              <MicrophoneSlash size={18} />
              {t("assist.guest.stop")}
            </PanelButton>
          </div>
        )}
        {publishing.problem === "camera" && <Line tone="problem">{t("assist.speak.noCamera")}</Line>}
        {led ? (
          <PanelButton type="button" buttonType="secondary" onClick={assist.giveBack} className="min-h-11 w-full gap-2">
            <MicrophoneSlash size={18} />
            {t("assist.lead.micOff")}
          </PanelButton>
        ) : (
          <HandBack controller={controller} />
        )}
        <PanelButton
          type="button"
          buttonType="secondary"
          onClick={() => void assist.setCamera(!publishing.camera)}
          className="min-h-11 w-full gap-2"
        >
          {publishing.camera ? <VideoCameraSlash size={18} /> : <VideoCamera size={18} />}
          {t(publishing.camera ? "assist.speak.cameraOff" : "assist.speak.cameraOn")}
        </PanelButton>
        {CAN_SHARE_SCREEN && (
          <PanelButton
            type="button"
            buttonType="secondary"
            onClick={() => void assist.setScreen(!publishing.screen)}
            className="min-h-11 w-full gap-2"
          >
            <Screencast size={18} />
            {t(publishing.screen ? "assist.speak.screenOff" : "assist.speak.screenOn")}
          </PanelButton>
        )}
        {publishing.problem === "screen" && <Line tone="problem">{t("assist.speak.noScreen")}</Line>}
      </div>
    );
  }

  const asking = floor === "asking";
  const withCamera = camera.on;
  return (
    <div className="flex flex-col gap-3 rounded-xl border border-border bg-muted p-3">
      <div className="flex flex-col gap-1">
        <h3 className="text-body font-semibold text-foreground">{t(led ? "assist.lead.speakTitle" : "assist.speak.title")}</h3>
        <p className="text-caption text-muted-foreground">{t(led ? "assist.lead.speakBody" : "assist.speak.body")}</p>
      </div>
      {withCamera && !asking && <Preview camera={camera} />}
      {camera.supported && (
        <label className="flex min-h-11 items-center justify-between gap-3 text-body text-foreground">
          <span className="flex items-center gap-2">
            <VideoCamera size={18} aria-hidden="true" />
            {t("assist.speak.camera")}
          </span>
          <Switch checked={withCamera} onCheckedChange={(on) => (on ? camera.turnOn() : camera.turnOff())} disabled={asking} />
        </label>
      )}
      {camera.failed && !withCamera && <Line tone="problem">{t("assist.speak.cameraFailed")}</Line>}
      <PanelButton
        type="button"
        scale="large"
        disable={asking || other !== null || state.phase === "ended"}
        onClick={() => {
          cameraAgain.current = withCamera;
          goLive(controller, camera);
        }}
        className="min-h-12 w-full gap-2"
      >
        <Microphone size={20} weight="fill" />
        {t(asking ? "assist.speak.asking" : withCamera ? "assist.speak.takeCamera" : "assist.speak.take")}
      </PanelButton>
      {other !== null && (
        <p role="status" className="text-caption text-muted-foreground">
          {t("speaker.speaking", { name: other })}
        </p>
      )}
      <DeviceCheck controller={controller} cameraInUse={withCamera} className="w-full" />
      {assist.problem === "mic" && <Line tone="problem">{t("assist.speak.noMic")}</Line>}
      {assist.problem === "no_answer" && <Line tone="problem">{t("assist.speak.noAnswer")}</Line>}
    </div>
  );
};

/** In a meeting: the AI teacher stops while this person speaks to everyone there, and goes on when they hand back. */
const TakeOver: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { assist, state } = controller;
  const speakerName = useSpeakerName(controller);
  const other = assist.floor === "none" ? speakerName : null;
  if (assist.floor === "mine") {
    return (
      <div className="flex flex-col gap-3 rounded-xl border border-danger-200 bg-danger-50 p-3">
        <p role="status" className="text-body font-semibold text-foreground">{t("meet.yours")}</p>
        <HandBack controller={controller} />
      </div>
    );
  }
  const asking = assist.floor === "asking";
  return (
    <div className="flex flex-col gap-3 rounded-xl border border-border bg-muted p-3">
      <div className="flex flex-col gap-1">
        <h3 className="text-body font-semibold text-foreground">{t("assist.speak.title")}</h3>
        <p className="text-caption text-muted-foreground">{t("meet.takeBody")}</p>
      </div>
      <PanelButton
        type="button" scale="large" disable={asking || other !== null || state.phase === "ended"}
        onClick={() => void assist.takeFloor(false)} className="min-h-12 w-full gap-2"
      >
        <Microphone size={20} weight="fill" />
        {t(asking ? "meet.taking" : "meet.take")}
      </PanelButton>
      {other !== null && <p role="status" className="text-caption text-muted-foreground">{t("speaker.speaking", { name: other })}</p>}
      {assist.problem === "no_answer" && <Line tone="problem">{t("assist.speak.noAnswer")}</Line>}
    </div>
  );
};

const Part: React.FC<{ icon: React.ReactNode; title: string; children: React.ReactNode }> = ({ icon, title, children }) => (
  <section className="flex flex-col gap-2 border-t border-border pt-4">
    <h3 className="flex items-center gap-2 text-body font-semibold text-foreground">
      {icon}
      {title}
    </h3>
    {children}
  </section>
);

/** A part that stays shut until it is asked for: what is seldom needed, in a panel as narrow as the one beside a meeting. */
const Folded: React.FC<{ icon: React.ReactNode; title: string; children: React.ReactNode }> = ({ icon, title, children }) => {
  const [open, setOpen] = useState(false);
  return (
    <Collapsible open={open} onOpenChange={setOpen} className="border-t border-border pt-2">
      <CollapsibleTrigger className="flex min-h-11 w-full items-center gap-2 rounded-xl text-start text-body font-semibold text-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500">
        {icon}
        <span className="min-w-0 flex-1">{title}</span>
        {open ? <CaretUp size={16} className="shrink-0" aria-hidden="true" /> : <CaretDown size={16} className="shrink-0" aria-hidden="true" />}
      </CollapsibleTrigger>
      <CollapsibleContent className="flex flex-col gap-3 pb-2 pt-1">{children}</CollapsibleContent>
    </Collapsible>
  );
};

interface AssistantPanelProps {
  controller: AiClassController;
  camera: OwnCamera;
  /** What is begun on learners' questions, for a panel that comes and goes. */
  work?: DeskWork;
  /** A private message to bring into view. */
  look?: LookAt | null;
  className?: string;
}

/**
 * Everything a member of staff does to run a class with the AI teacher: start
 * it, speak to everyone, pause, skip or repeat a part, put a quick question,
 * deal with learners' questions, and end it.
 */
export const AssistantPanel: React.FC<AssistantPanelProps> = ({ controller, camera, work, look = null, className }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const place = useKeepPlace<HTMLElement>();
  const here = useDeskWork(controller);
  const begun = work ?? here;
  const { assist, details, state, meeting } = controller;
  const { desk } = state;
  const bare = details?.bare === true;
  // Private messages stand by themselves, above.
  const questions = openOnDesk(desk, false);
  const [ending, setEnding] = useState(false);
  const lobby = state.phase === "lobby";
  const speaking = assist.floor !== "none" || state.speaker !== null;
  const { led } = state;
  const over = state.phase === "ended";
  // In a meeting she waits for learners. Whoever runs the class can have her begin, or go on, without one.
  const alone = meeting !== null && desk?.no_learner === true;
  const lesson = lessonTopics(controller).length > 0 && (
    <Part icon={<ListNumbers size={18} aria-hidden="true" />} title={t("assist.outline.title")}>
      <LessonSteps controller={controller} lobby={lobby} />
    </Part>
  );
  const canJump = desk?.step.can_jump === true && !speaking && !state.paused;
  // Beside the meeting the panel is narrow: there what they do comes first, and what is set once is folded away.
  // It is beside it for a class a person teaches, and for hers once somebody has taken it over.
  const compact = Boolean(meeting) && (led || details?.led === true || assist.floor === "mine");
  const suggesting = hasSuggestions(controller) && (!compact || assist.suggest.on || assist.suggest.problem !== null || state.suggestions.length > 0);
  const waiting = desk !== null && desk.questions_waiting > 0 && (
    <p role="status" className="text-caption text-muted-foreground">
      {t("assist.ask.waiting", { count: desk.questions_waiting, formattedCount: number(desk.questions_waiting) })}
    </p>
  );

  if (!state.snapshotSeen) {
    return (
      <section className={cn("flex flex-col gap-3 rounded-2xl border border-border bg-card p-4 shadow-sm", className)}>
        <span role="status" className="sr-only">
          {t("settling.title")}
        </span>
        <Skeleton className="h-6 w-1/2" />
        <Skeleton className="h-11 w-full rounded-xl" />
        <Skeleton className="h-11 w-full rounded-xl" />
      </section>
    );
  }

  return (
    <section
      ref={place} tabIndex={-1}
      className={cn("flex flex-col gap-4 rounded-2xl border border-border bg-card p-4 shadow-sm focus:outline-none", className)}
    >
      <header className="flex flex-col gap-1">
        <h2 className="text-subtitle font-semibold text-foreground">{t("assist.title")}</h2>
        {desk && (
          <p className="text-caption text-muted-foreground">{t("assist.people", { count: desk.people, formattedCount: number(desk.people) })}</p>
        )}
      </header>
      <PrivateMessages controller={controller} work={begun} look={look} />
      <ControlNote controller={controller} work={begun} />
      <AskingIn controller={controller} />
      {assist.wall.available && (
        <PanelButton
          type="button"
          buttonType="secondary"
          aria-pressed={assist.wall.open}
          onClick={() => assist.wall.setOpen(!assist.wall.open)}
          className={cn("min-h-11 w-full gap-2", assist.wall.open && "border-primary-500 bg-primary-100")}
        >
          <SquaresFour size={18} weight={assist.wall.open ? "fill" : "regular"} />
          {t("wall.open")}
        </PanelButton>
      )}

      {lobby && (
        <div className="flex flex-col gap-2">
          <PanelButton type="button" scale="large" onClick={() => startClass(controller, camera)} className="min-h-12 w-full gap-2">
            <Play size={18} weight="fill" />
            {t(led && !meeting ? "assist.lead.start" : "assist.start")}
          </PanelButton>
          <p className="text-caption text-muted-foreground">
            {t(
              alone ? (led ? "meet.startAloneLed" : "meet.startAlone")
              : led ? "assist.lead.startHint"
              : state.waiting ? "assist.startWaiting"
              : "assist.startHint",
            )}
          </p>
        </div>
      )}
      {alone && !lobby && !led && (
        <div className="flex flex-col gap-2 rounded-xl border border-border bg-muted p-3">
          <p role="status" className="text-body text-foreground">{t("meet.alone")}</p>
          <PanelButton type="button" buttonType="secondary" onClick={assist.start} className="min-h-11 w-full gap-2">
            <Play size={18} weight="fill" />
            {t("meet.goOn")}
          </PanelButton>
        </div>
      )}

      {/* While she is at work for whoever leads, they are live again by themselves: stopping her is the way to speak sooner. */}
      {!meeting && !(led && state.call?.on && assist.comesBack && assist.floor === "none") && <Speak controller={controller} camera={camera} />}
      {meeting && !led && !lobby && <TakeOver controller={controller} />}
      {compact && !lobby && (
        <div className="flex flex-col gap-2">
          <PanelButton type="button" buttonType="secondary" onClick={() => begun.ask(true)} className="min-h-11 w-full gap-2">
            <Question size={18} />
            {t("meet.askClass")}
          </PanelButton>
          {waiting}
        </div>
      )}

      <Part
        icon={<ChatCircleDots size={18} aria-hidden="true" />}
        title={questions > 0 ? t("assist.doubts.titleCount", { count: questions, formattedCount: number(questions) }) : t("assist.doubts.title")}
      >
        <Questions controller={controller} work={begun} look={look} teacherName={details?.teacherName ?? state.info?.teacher_name ?? t("assist.lead.title")} settings={!compact} />
      </Part>

      {suggesting && (
        <Part icon={<Lightbulb size={18} aria-hidden="true" />} title={t("assist.suggest.title")}>
          <Suggestions controller={controller} />
        </Part>
      )}

      {led && !lobby && (
        <Part icon={<ChalkboardTeacher size={18} aria-hidden="true" />} title={t("assist.lead.title")}>
          <LeadCard controller={controller} />
        </Part>
      )}

      {led && lesson}

      {/* Beside a meeting only while she explains something: that is when skipping and saying it again work. */}
      {!lobby && !(compact && led && (bare || !canJump)) && (
        <Part icon={<PlayCircle size={18} aria-hidden="true" />} title={t("assist.lesson")}>
          {state.paused && (
            <p role="status" className="text-caption font-semibold text-foreground">
              {t("assist.paused")}
            </p>
          )}
          <div className="flex flex-wrap gap-2">
            {/* Where a person leads there is nothing to pause: she stops when she is told to. */}
            {!led && (
              <PanelButton
                type="button"
                buttonType="secondary"
                onClick={state.paused ? assist.resume : assist.pause}
                className="min-h-11 min-w-0 flex-auto gap-2"
              >
                {state.paused ? <Play size={18} weight="fill" /> : <Pause size={18} weight="fill" />}
                {t(state.paused ? "assist.resume" : "assist.pause")}
              </PanelButton>
            )}
            {!compact && (
              <PanelButton type="button" buttonType="secondary" onClick={() => begun.ask(true)} className="min-h-11 min-w-0 flex-auto gap-2">
                <Question size={18} />
                {t("assist.ask.open")}
              </PanelButton>
            )}
            {!bare && (
              <>
                <PanelButton type="button" buttonType="secondary" disable={!canJump} onClick={assist.skip} className="min-h-11 min-w-0 flex-auto gap-2">
                  <SkipForward size={18} />
                  {t("assist.skip")}
                </PanelButton>
                <PanelButton type="button" buttonType="secondary" disable={!canJump} onClick={assist.repeat} className="min-h-11 min-w-0 flex-auto gap-2">
                  <ArrowCounterClockwise size={18} />
                  {t("assist.repeat")}
                </PanelButton>
              </>
            )}
          </div>
          {!canJump && !bare && <p className="text-caption text-muted-foreground">{t("assist.jumpHint")}</p>}
          {!compact && waiting}
          {/* A server that sends the steps also knows how to be led. */}
          {!led && state.outline && (
            <>
              <PanelButton type="button" buttonType="secondary" disable={over} onClick={assist.lead} className="min-h-11 w-full gap-2">
                <ChalkboardTeacher size={18} />
                {t("assist.lead.take")}
              </PanelButton>
              <p className="text-caption text-muted-foreground">{t("assist.lead.takeHint")}</p>
            </>
          )}
        </Part>
      )}

      {state.roster && !compact && (
        <Part icon={<UsersThree size={18} aria-hidden="true" />} title={t("assist.roster.title")}>
          {/* Names with marks: not for everyone who sees this person's shared screen. */}
          {meeting?.sharing ? <p className="text-caption text-foreground">{t("meet.sharingNames")}</p> : <Roster controller={controller} roster={state.roster} />}
        </Part>
      )}
      {state.roster && compact && (
        <Folded icon={<UsersThree size={18} aria-hidden="true" />} title={t("assist.roster.title")}>
          {meeting?.sharing ? <p className="text-caption text-foreground">{t("meet.sharingNames")}</p> : <Roster controller={controller} roster={state.roster} />}
        </Folded>
      )}

      {!led && lesson}

      {/* Beside a class a person teaches in a meeting, hands go up in the meeting. */}
      {!(meeting && details?.led) && <Part
        icon={<HandPalm size={18} aria-hidden="true" />}
        title={desk && desk.hands_up > 0 ? t("assist.hands.titleCount", { count: desk.hands_up, formattedCount: number(desk.hands_up) }) : t("assist.hands.title")}
      >
        {desk && desk.hands.length > 0 && meeting?.sharing ? (
          <p className="text-caption text-foreground">{t("meet.sharingNames")}</p>
        ) : desk && desk.hands.length > 0 ? (
          <>
            {assist.floor !== "mine" && !meeting && <p className="text-caption text-muted-foreground">{t("assist.guest.hint")}</p>}
            <ul className="flex flex-col gap-1">
              {desk.hands.map((hand) => (
                <li key={hand.identity} className="flex min-h-11 items-center gap-2 rounded-xl bg-muted px-3 py-1 text-body text-foreground">
                  <span className="min-w-0 flex-1 truncate">{hand.name}</span>
                  <LetSpeak controller={controller} identity={hand.identity} name={hand.name} />
                </li>
              ))}
            </ul>
          </>
        ) : (
          <p className="text-caption text-muted-foreground">{t("assist.hands.empty")}</p>
        )}
      </Part>}

      {compact && (state.answers?.able === true || (hasSuggestions(controller) && !suggesting)) && (
        <Folded icon={<GearSix size={18} aria-hidden="true" />} title={t("meet.settings")}>
          {state.answers?.able === true && <WrittenAnswers controller={controller} mode={state.answers.mode} />}
          {hasSuggestions(controller) && !suggesting && <Suggestions controller={controller} />}
        </Folded>
      )}

      <div className="border-t border-border pt-4">
        <PanelButton type="button" buttonType="secondary" onClick={() => setEnding(true)} className="min-h-11 w-full gap-2">
          <Stop size={18} weight="fill" className="text-danger-500" />
          {t(meeting ? "meet.end" : "assist.end.action")}
        </PanelButton>
      </div>

      {/* Held with what is begun on learners' questions: this panel goes with its screen, and what is typed for the class must not. */}
      <QuickQuestionDialog open={begun.asking} kept={begun.asked} onClose={() => begun.ask(false)} onAsk={assist.askNow} />
      <AlertDialog open={ending} onOpenChange={(next) => !next && setEnding(false)}>
        <AlertDialogContent className="max-w-vw-90 rounded-2xl p-4 sm:max-w-md sm:p-6">
          <AlertDialogHeader>
            <AlertDialogTitle>{t(meeting ? "meet.endTitle" : "assist.end.title")}</AlertDialogTitle>
            <AlertDialogDescription>{t(meeting ? "meet.endBody" : "assist.end.body")}</AlertDialogDescription>
          </AlertDialogHeader>
          <AlertDialogFooter className="gap-2">
            <AlertDialogCancel className="h-auto min-h-11 whitespace-normal">{t("assist.end.keep")}</AlertDialogCancel>
            <AlertDialogAction
              className="h-auto min-h-11 whitespace-normal"
              onClick={() => {
                setEnding(false);
                assist.end();
              }}
            >
              {t(meeting ? "meet.end" : "assist.end.confirm")}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      </AlertDialog>
    </section>
  );
};
