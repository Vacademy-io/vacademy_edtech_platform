import { Sparkle } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Whiteboard } from "@/components/tutor/Whiteboard";
import { Skeleton } from "@/components/ui/skeleton";
import { whiteboardProps } from "@/lib/ai-class/class-state";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { ClassWall } from "./ClassWall";
import { DoubtsOnStage } from "./Doubts";
import { LobbyCard } from "./LobbyCard";
import { stageMoment } from "./moment";
import { MyTurnPanel } from "./MyTurnPanel";
import { StageCover } from "./Notices";
import { QuestionCard } from "./QuestionCard";
import { FloatingReactions } from "./Reactions";
import { RevealCard } from "./RevealCard";
import { ScoresOnStage } from "./Scores";
import { screenShared, ScreenStage } from "./ScreenStage";
import { TitleSlide } from "./TitleSlide";
import type { OwnCamera } from "./use-own-camera";

/** The class state as it stands has not arrived yet. */
const Settling: React.FC = () => {
  const { t } = useTranslation("aiClass");
  return (
    <div role="status" className="mx-auto flex w-full max-w-xl flex-col items-center gap-4 text-center">
      <h2 className="text-h3 font-semibold text-foreground">{t("settling.title")}</h2>
      <p className="text-body text-muted-foreground">{t("settling.body")}</p>
      <Skeleton className="h-40 w-full rounded-2xl" />
    </div>
  );
};

const Thanks: React.FC = () => {
  const { t } = useTranslation("aiClass");
  return (
    <div className="mx-auto flex max-w-xl flex-col items-center gap-3 text-center motion-safe:animate-in motion-safe:fade-in-0 motion-safe:zoom-in-95">
      <Sparkle size={48} weight="duotone" className="text-primary-500" aria-hidden="true" />
      <h2 className="text-h2 text-foreground">{t("thanks")}</h2>
    </div>
  );
};

/** What sits over the board; nothing while the board itself has the stage. */
export const StageAct: React.FC<Pick<ClassStageProps, "controller" | "teacherName" | "camera" | "runCamera" | "flat" | "sheet">> = ({
  controller, teacherName, camera, runCamera, flat, sheet,
}) => {
  const { state } = controller;
  switch (stageMoment(state)) {
    case "settling":
      return <Settling />;
    case "lobby":
      return sheet ? <TitleSlide controller={controller} flat={flat} /> : <LobbyCard controller={controller} camera={camera} runCamera={runCamera} />;
    case "my_turn":
      return state.floor.mine && <MyTurnPanel controller={controller} turn={state.floor.mine} teacherName={teacherName} flat={flat} />;
    case "question":
      return (
        state.question && (
          // A question taken back is asked again under the same id: its opening time tells the two apart.
          <QuestionCard
            key={`${state.question.round.round_id}-${state.question.round.opens_at_ms}`}
            controller={controller}
            question={state.question}
            flat={flat}
          />
        )
      );
    case "thanks":
      return <Thanks />;
    case "reveal":
      return state.reveal && <RevealCard key={state.reveal.body.round_id} reveal={state.reveal} flat={flat} />;
    case "leaderboard":
      return <ScoresOnStage state={state} myName={controller.myName} flat={flat} />;
    case "doubts":
      return <DoubtsOnStage controller={controller} teacherName={teacherName} flat={flat} />;
    case "board":
      return null;
  }
};

interface ClassStageProps {
  controller: AiClassController;
  teacherName: string;
  /** Offered in the lobby where there is no side column for it. */
  camera: OwnCamera | null;
  /** The camera of whoever runs the class: starting a class they lead makes them live at once. */
  runCamera?: OwnCamera | null;
  /** The stage fills the window from edge to edge (a phone): no corners, and the board keeps its own margin. */
  edgeToEdge?: boolean;
  /** There is little height (a phone held sideways, in a meeting). */
  flat?: boolean;
  /** For learners in a meeting: a plain white sheet like the meeting's own whiteboard, and whatever is shown is on it. */
  sheet?: boolean;
}

/**
 * The big part of the screen. The whiteboard is always there (what is written
 * on it is never drawn twice) and steps back while something else needs the room:
 * a question, the scores, or the screen that whoever is speaking shares; and, for
 * whoever runs the class, the learners' photos for as long as they want them there.
 */
export const ClassStage: React.FC<ClassStageProps> = ({ controller, teacherName, camera, runCamera, edgeToEdge, flat, sheet }) => {
  const { t } = useTranslation("aiClass");
  const { state } = controller;
  const moment = stageMoment(state);
  const wall = controller.assist.wall.open;
  const onBoard = moment === "board" && !wall;
  // A shared screen takes the board's place, except while a question or a learner's turn needs every bit of the stage.
  const shared = moment === "question" || moment === "my_turn" || moment === "settling" ? null : screenShared(controller);
  const act = <StageAct controller={controller} teacherName={teacherName} camera={camera} runCamera={runCamera} flat={flat} sheet={sheet} />;
  const blank = !sheet && state.board.ops.length === 0;
  const rounded = !edgeToEdge && !sheet;
  return (
    <div className={cn("relative min-h-0 flex-1", sheet && "overflow-hidden bg-card text-foreground")}>
      <div
        aria-hidden={!onBoard}
        className={cn(
          "h-full transition duration-base ease-out-soft",
          // The board has a least height of its own, which is more than there is here: its last line would be out of sight.
          sheet ? "tutor-board-plain" : edgeToEdge && (flat ? "p-2 [&_.tutor-board]:!min-h-0" : "p-3 sm:p-5"),
          onBoard ? "opacity-100" : "invisible scale-95 opacity-0",
        )}
      >
        <Whiteboard {...whiteboardProps(state)} teacherName={teacherName} />
        {blank && (
          <p className="pointer-events-none absolute inset-0 grid place-items-center p-6 text-center text-subtitle text-muted-foreground">
            {t("boardEmpty", { name: teacherName })}
          </p>
        )}
      </div>
      {!onBoard && !wall && (
        <div className={cn("absolute inset-0 overflow-y-auto", sheet ? "bg-card" : "bg-primary-50", rounded && "rounded-2xl")}>
          <div className={cn("flex min-h-full flex-col justify-center", flat ? "px-3 py-1" : "p-4 sm:p-6 lg:px-10")}>{act}</div>
        </div>
      )}
      {shared && !wall && <ScreenStage controller={controller} shared={shared} rounded={rounded} />}
      {wall && <ClassWall controller={controller} rounded={rounded} />}
      <FloatingReactions bursts={state.reactions} />
      <StageCover controller={controller} />
    </div>
  );
};
