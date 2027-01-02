import { ChatCircleDots, HandPalm, Ranking } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useMediaQuery } from "@/hooks/use-media-query";
import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { CameraTile } from "./CameraTile";
import { Caption } from "./Caption";
import { ClassStage } from "./ClassStage";
import { useHand } from "./HandButton";
import type { StageMoment } from "./moment";
import { TitleSlide } from "./TitleSlide";
import type { MeetForm } from "./use-meet-form";
import { useNumbers } from "./use-numbers";

/** What a learner has besides the class itself. */
export type MeetTab = "ask" | "scores";

/** Something is asked of them: her words are on the sheet, and need no line of their own. */
const ASKED = new Set<StageMoment>(["question", "my_turn"]);
/** More than writing is on the sheet: on a phone held upright it gets most of the room of her picture. */
const FULL = new Set<StageMoment>([...ASKED, "reveal", "leaderboard"]);

interface RoundButtonProps {
  icon: React.ReactNode;
  label: string;
  /** What it does, in full. */
  hint: string;
  badge?: string | null;
  active?: boolean;
  onClick(): void;
}

/** Round, with its word below it: like the meeting's own buttons, which are right under this page. */
const RoundButton: React.FC<RoundButtonProps> = ({ icon, label, hint, badge, active, onClick }) => (
  <button
    type="button"
    aria-label={`${hint}${badge ? ` (${badge})` : ""}`}
    aria-pressed={active}
    onClick={onClick}
    className="flex w-16 flex-col items-center gap-0.5 rounded-xl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-white"
  >
    <span
      className={cn(
        "relative grid size-11 place-items-center rounded-full transition duration-fast active:scale-95",
        active ? "bg-primary-500 text-primary-foreground" : "bg-white text-neutral-700",
      )}
    >
      {icon}
      {badge && (
        <span className="absolute -end-1 -top-1 grid h-5 min-w-5 place-items-center rounded-full bg-danger-600 px-1 text-3xs font-bold text-white">
          {badge}
        </span>
      )}
    </span>
    <span className="line-clamp-2 w-full text-balance break-words text-center text-2xs font-semibold text-white">{label}</span>
  </button>
);

/**
 * A hand is raised with the meeting's own button, and here is only their place in the queue. Where the meeting does not
 * tell of it, the button is here.
 */
const Hand: React.FC<{ controller: AiClassController; className?: string }> = ({ controller, className }) => {
  const { t } = useTranslation("aiClass");
  const { up, place } = useHand(controller);
  // Beside a class a person teaches hands go up in the meeting, for that person: she is only there for what she was called for.
  if (controller.details?.led === true) return null;
  if (controller.meeting?.hand === null) {
    return (
      <RoundButton
        icon={<HandPalm size={22} weight={up ? "fill" : "regular"} aria-hidden="true" />}
        label={place ?? t("hand.short")}
        hint={place ? `${t("hand.lower")}. ${place}` : t("hand.raise")}
        active={up}
        onClick={() => controller.setHand(!up)}
      />
    );
  }
  return (
    // Always there for whoever has it read aloud, and without a place in the row while it is empty.
    <p role="status" className={place ? cn("flex items-center gap-1.5 text-caption font-semibold text-white", className) : "sr-only"}>
      {place && (
        <>
          <HandPalm size={16} weight="fill" className="shrink-0" aria-hidden="true" />
          {place}
        </>
      )}
    </p>
  );
};

interface MeetStageProps {
  controller: AiClassController;
  teacherName: string;
  form: MeetForm;
  /** What has the sheet right now. */
  moment: StageMoment;
  /** Lines above the class. */
  strips: React.ReactNode;
  ask: React.ReactNode;
  scores: React.ReactNode;
  /** So many answers wait to be read. */
  waiting: number;
  /** Which of the two is open beside the sheet. */
  tab: MeetTab;
  /** They want this one: beside the sheet it is shown there, else it is opened over the class. */
  onTab(tab: MeetTab): void;
}

/**
 * The class as a learner in a meeting sees it, whoever teaches: the teacher's
 * camera, the whiteboard, and what is being said below it. No title and no way
 * out, as the meeting has both. It is there before the class too, with the
 * first slide on the board.
 */
export const MeetStage: React.FC<MeetStageProps> = ({ controller, teacherName, form, moment, strips, ask, scores, waiting, tab, onTab }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { stage, details, state } = controller;
  const [beside, flat] = [form === "beside", form === "flat"];
  const inside = stage === "in";
  const asked = inside && ASKED.has(moment);
  const full = inside && FULL.has(moment);
  const taught = inside && state.snapshotSeen && state.phase !== "lobby";
  // On a phone held sideways, with a panel of the meeting's own open beside this page.
  const narrow = useMediaQuery("(max-width: 37.5em)");
  const badge = waiting > 0 ? number(waiting) : null;
  const buttons = inside && (
    <>
      <RoundButton
        icon={<ChatCircleDots size={22} aria-hidden="true" />}
        label={t("bar.ask")}
        hint={t("doubts.title")}
        badge={badge}
        onClick={() => onTab("ask")}
      />
      {taught && (
        <RoundButton icon={<Ranking size={22} aria-hidden="true" />} label={t("bar.scores")} hint={t("scores.title")} onClick={() => onTab("scores")} />
      )}
    </>
  );
  return (
    <div className="flex h-full flex-col">
      <h1 className="sr-only">{details?.title ?? state.info?.title}</h1>
      {strips}
      {/* The sheet comes first for whoever goes through the page with the keyboard; on a phone held upright her picture is above it. */}
      <div className={cn("flex min-h-0 flex-1", beside ? "gap-3 p-3" : flat ? "gap-2 p-1" : "flex-col-reverse")}>
        <main className="flex min-h-0 min-w-0 flex-1 flex-col">
          {inside ? (
            <ClassStage controller={controller} teacherName={teacherName} camera={null} flat={flat} sheet />
          ) : (
            <div className="flex min-h-0 flex-1 flex-col overflow-y-auto bg-card p-4 text-foreground">
              <TitleSlide controller={controller} flat={flat} />
            </div>
          )}
          {inside && !asked && !flat && (
            <Caption
              controller={controller}
              teacherName={teacherName}
              // Whole lines: never the top half of one more.
              className={cn("shrink-0 px-4 text-center text-white", beside ? "mt-2 h-14 py-1 text-subtitle" : "h-20 py-2 text-body sm:py-1 sm:text-subtitle")}
            />
          )}
        </main>
        {beside ? (
          <aside className="flex w-64 shrink-0 flex-col gap-3 xl:w-80">
            <CameraTile controller={controller} teacherName={teacherName} className="max-h-screen-40 w-full" />
            {inside && (
              <>
                <Hand controller={controller} className="justify-center" />
                <Tabs
                  value={tab}
                  onValueChange={(next) => onTab(next as MeetTab)}
                  className="flex min-h-0 flex-1 flex-col overflow-hidden rounded-xl bg-card text-foreground"
                >
                  <TabsList className="m-2 mb-0 h-auto shrink-0">
                    <TabsTrigger value="ask" className="h-9 flex-1 gap-1.5">
                      {t("bar.ask")}
                      {badge && tab !== "ask" && (
                        <span className="grid h-4 min-w-4 place-items-center rounded-full bg-danger-600 px-1 text-3xs font-bold text-white">{badge}</span>
                      )}
                    </TabsTrigger>
                    <TabsTrigger value="scores" className="h-9 flex-1">
                      {t("bar.scores")}
                    </TabsTrigger>
                  </TabsList>
                  <TabsContent value="ask" className="mt-0 min-h-0 flex-1 overflow-y-auto p-3">
                    {ask}
                  </TabsContent>
                  {/* No layout on the tab itself: the one that is closed would take its room all the same. */}
                  <TabsContent value="scores" className="mt-0 min-h-0 flex-1 overflow-y-auto p-3">
                    <div className="flex flex-col gap-5">{scores}</div>
                  </TabsContent>
                </Tabs>
              </>
            )}
          </aside>
        ) : flat ? (
          // Without her words it is narrow, and the sheet wide: all of a question is to be in view.
          <aside className={cn("flex shrink-0 flex-col gap-1 overflow-y-auto", asked || narrow ? "w-32 items-center" : "w-60")}>
            <div className={cn("flex shrink-0 items-center", asked || narrow ? "w-full flex-col gap-1" : "gap-2")}>
              <CameraTile controller={controller} teacherName={teacherName} small className="h-20" />
              <div className={cn("flex min-w-0 justify-around", asked || narrow ? "w-full" : "flex-1")}>{buttons}</div>
            </div>
            {inside && <Hand controller={controller} className="px-1" />}
            {inside && !asked && !narrow && (
              <div className="min-h-0 flex-1">
                <Caption controller={controller} teacherName={teacherName} className="tutor-whole-lines px-1 text-caption text-white" />
              </div>
            )}
          </aside>
        ) : (
          <aside className="flex shrink-0 items-center gap-2 p-2">
            <div className="flex min-w-0 flex-1 justify-center">{inside && <Hand controller={controller} className="flex-col text-center" />}</div>
            <CameraTile controller={controller} teacherName={teacherName} small={full} className={full ? "h-14" : "h-screen-28"} />
            <div className={cn("flex min-w-0 flex-1 items-center justify-center", !full && "flex-col gap-2")}>{buttons}</div>
          </aside>
        )}
      </div>
    </div>
  );
};
