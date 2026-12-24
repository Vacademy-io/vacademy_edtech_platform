import { ArrowRight, CircleNotch, Fire, Play, Sparkle, Timer, VideoCamera } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { cn } from "@/lib/utils";
import { ProgressRing } from "./ProgressRing";
import heroGreeting from "@/assets/cleaner-play/hero-greeting.webp";
import { SessionDetails } from "@/routes/study-library/live-class/-types/types";
import type { ResumeTarget } from "../../-lib/resume-target";
import { ClassNow, ClassPlaceLine } from "@/components/common/live-class/ClassPlaceLine";
import { isInPersonOnly } from "@/lib/live-class/class-place";
import {
  streakCountdown,
  streakPrompt,
  useDashboardHeroData,
  type DailyTaskProgress,
} from "./useDashboardHeroData";

export interface PlayDashboardHeroProps {
  userName: string | null;
  liveSessions: SessionDetails[] | undefined;
  isLoadingLive: boolean;
  hasAnyProgress: boolean;
  /** The checked resume point (see useDashboardResume), or null. */
  resume: ResumeTarget | null;
  /** The answer is not in yet: the button says so, and a tap on it waits for the answer. */
  resumeResolving: boolean;
  studyLibraryLoaded: boolean;
  onJoinSession: (session: SessionDetails) => void;
  /** The institute's gamification flag. Off hides the streak and the points goal. */
  showGamification?: boolean;
  /** Today's daily tasks while a plan runs; the goal ring then tracks them. */
  taskProgress?: DailyTaskProgress | null;
}


export function PlayDashboardHero(props: PlayDashboardHeroProps): JSX.Element {
  const { t } = useTranslation("dashboard");
  const { t: tE } = useTranslation("dashboardEngagement");
  const {
    userName,
    liveSessions,
    isLoadingLive,
    hasAnyProgress,
    resume: resumeTarget,
    resumeResolving,
    studyLibraryLoaded,
    onJoinSession,
    showGamification = true,
    taskProgress = null,
  } = props;

  const {
    greeting,
    streak,
    streakState,
    goalPercent,
    taskProgress: goalTasks,
    resume,
    imminent,
    liveClassTerm,
    isContinue,
    ctaCaption,
    goToCta,
  } = useDashboardHeroData({
    userName,
    liveSessions,
    hasAnyProgress,
    resume: resumeTarget,
    resumeResolving,
    firstRunKnown: studyLibraryLoaded,
    showGamification,
    taskProgress,
  });
  const prompt = showGamification && streakState.status === "atRisk"
    ? streakPrompt(streakState, tE)
    : null;
  const countdown = showGamification ? streakCountdown(streakState, tE) : null;
  // The goal ring is shown when it measures tasks (a plan runs) or, with
  // gamification on, today's points.
  const showGoal = Boolean(goalTasks) || showGamification;

  const ctaLabel = isContinue ? t("hero.ctaContinueUpper") : t("hero.ctaStartUpper");

  return (
    <div className="flex flex-col gap-stack">
      {/* Live / imminent class banner */}
      {isLoadingLive ? (
        <div className="h-11 w-full max-w-md animate-pulse self-start rounded-full bg-play-surface" />
      ) : (
        imminent && (
          <div className="flex items-center gap-3 rounded-full bg-play-danger-soft py-2 ps-4 pe-2">
            <span className="relative flex h-3 w-3 shrink-0">
              <span className="play-pulse absolute inline-flex h-full w-full rounded-full bg-play-danger/50" />
              <span className="relative inline-flex h-3 w-3 rounded-full bg-play-danger" />
            </span>
            <div className="min-w-0 flex-1">
              <p className="truncate text-caption font-black uppercase tracking-wide text-play-danger-soft-ink">
                {imminent.isLive
                  ? isInPersonOnly(imminent.session)
                    ? <ClassNow />
                    : t("hero.liveNow", { liveClass: liveClassTerm })
                  : t("hero.startsInMinutes", {
                      liveClass: liveClassTerm,
                      count: imminent.minutesToStart,
                    })}
              </p>
              <p className="truncate text-body font-bold leading-tight text-play-danger-soft-ink">
                {imminent.session.title}
              </p>
            </div>
            {isInPersonOnly(imminent.session) ? (
              <ClassPlaceLine session={imminent.session} className="text-caption font-bold text-play-danger-soft-ink pe-3" />
            ) : (
              <button
                type="button"
                onClick={() => onJoinSession(imminent.session)}
                className={cn(
                  "h-11 shrink-0 rounded-full bg-white px-5 text-body font-black text-play-danger-soft-ink",
                  "shadow-play-soft-card active:translate-y-0.5 active:shadow-none",
                  "focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-play-danger-soft"
                )}
              >
                <span className="inline-flex items-center gap-1.5">
                  <VideoCamera weight="fill" size={18} className="text-play-danger" />
                  {t("hero.join")}
                </span>
              </button>
            )}
          </div>
        )
      )}

      {/* Hero band: a wash of the institute's colour with the mascot standing
          on a disc of it, the greeting and today's chips, and the one button
          that takes the learner back into their lesson.

          Play proper (vivid:) fills the band with the institute's colour
          instead of washing it: the greeting takes the label colour, the
          shapes turn to light on the fill with a few dots of Play's own
          hues, and the button takes the one colour worked out to stand out
          on that fill (gold for most brands, see playVividColours).

          Its arrangement follows the room the page has (the pw-* bands, see
          usePlayContentBand), not the window: with the side menu open a
          tablet leaves this band a phone's width, and a row squeezed into it
          hid the chips behind the button. */}
      <section className="play-hero relative isolate overflow-hidden rounded-play-card border border-play-brand-tint bg-play-brand-soft vivid:border-play-brand vivid:bg-play-brand vivid:shadow-play-5d-brand">
        {/* Decoration only: flat shapes in the deeper wash, never a gradient. */}
        <div aria-hidden="true" className="pointer-events-none absolute inset-0 -z-10">
          <span className="absolute -start-12 -top-14 size-44 rounded-full bg-play-brand-tint vivid:bg-white/15 pw-lg:-bottom-24 pw-lg:top-auto pw-lg:size-64" />
          <span className="absolute -end-10 -top-20 hidden size-48 rounded-full border-8 border-play-brand-tint vivid:border-white/15 pw-md:block" />
          <span className="absolute bottom-6 end-1/2 hidden size-3 rounded-full bg-play-brand-tint vivid:bg-play-gold pw-lg:block" />
          <Sparkle weight="fill" className="absolute end-6 top-5 size-5 text-play-brand-tint vivid:text-white/50 pw-lg:end-1/3" />
          <Sparkle weight="fill" className="absolute start-1/2 top-4 hidden size-3 text-play-brand-tint vivid:text-white/50 pw-lg:block" />
          {/* Play proper only: a few dots of Play's own hues on the fill. */}
          <span className="absolute end-8 bottom-4 hidden size-2 rounded-full bg-white/60 vivid:block pw-lg:end-1/3" />
        </div>

        <div className="flex flex-col gap-4 p-4 pw-md:p-6 pw-lg:flex-row pw-lg:items-center pw-lg:gap-6 pw-lg:px-8">
          {/* Mascot + greeting + chips. In a phone's width the chips and the
              streak note drop under the mascot and take the full width (the
              text column dissolves into the wrapping row); with more room
              they sit in the column beside the mascot. The button joins that
              row only when there is room for both. */}
          <div className="flex min-w-0 flex-1 flex-wrap items-center gap-3 pw-md:flex-nowrap pw-md:gap-5">
            <img
              src={heroGreeting}
              alt=""
              aria-hidden="true"
              className="play-float -my-2 h-24 w-auto shrink-0 pw-md:h-32 pw-xl:h-36"
            />
            <div className="contents pw-md:block pw-md:min-w-0">
              <h1 className="min-w-0 flex-1 text-h2 font-bold text-play-ink">{greeting}!</h1>
              <div className="flex w-full flex-wrap items-center gap-2 pw-md:mt-3">
                {/* Streak flame chip: the server streak, with its kept /
                    at-risk / zero states (filled, outlined, muted flame). */}
                {showGamification && (
                  <span className="inline-flex h-10 items-center gap-1.5 rounded-full border border-play-line bg-white ps-2.5 pe-3.5 vivid:border-transparent vivid:shadow-play-badge">
                    <Fire
                      weight={streakState.status === "kept" ? "fill" : "duotone"}
                      size={20}
                      className={streak > 0 ? "text-play-warn" : "text-play-muted"}
                    />
                    {streakState.status === "zero" ? (
                      <span className="text-caption font-bold text-play-ink">
                        {tE("streakStatus.start")}
                      </span>
                    ) : (
                      <>
                        <span className="text-body font-black tabular-nums text-play-ink">
                          {streak}
                        </span>
                        <span className="text-caption font-bold text-play-ink/70">
                          {t("hero.dayStreakChip")}
                        </span>
                      </>
                    )}
                  </span>
                )}
                {/* Daily goal ring chip: today's tasks while a plan runs,
                    else today's points. */}
                {showGoal && (
                  <span className="inline-flex h-10 items-center gap-2 rounded-full border border-play-line bg-white ps-2 pe-3.5 vivid:border-transparent vivid:shadow-play-badge">
                    <ProgressRing
                      value={goalPercent}
                      size={26}
                      strokeWidth={5}
                      showLabel={false}
                      color="var(--play-brand)"
                      bgColor="var(--play-brand-tint)"
                    />
                    <span className="text-caption font-bold tabular-nums text-play-ink/70">
                      {goalTasks
                        ? tE("heroGoal.tasks", {
                            done: goalTasks.done,
                            count: goalTasks.scheduled,
                          })
                        : t("hero.dailyGoal")}
                    </span>
                  </span>
                )}
              </div>
              {prompt && (
                <p className="flex w-full items-start gap-1.5 rounded-play-btn bg-play-warn-soft px-2.5 py-1.5 text-caption font-bold text-play-warn-soft-ink pw-md:mt-3 pw-md:inline-flex pw-md:w-auto">
                  <Timer aria-hidden="true" weight="fill" className="mt-px size-4 shrink-0" />
                  <span>
                    {prompt}
                    {countdown && (
                      <span className="font-black"> · {countdown}</span>
                    )}
                  </span>
                </p>
              )}
            </div>
          </div>

          {/* The one START / CONTINUE button. Beside the greeting it is a
              size smaller until the page has room for the full one, so the
              line under the label is not cut short. */}
          <div className="w-full shrink-0 pw-lg:w-reg-350 pw-xl:w-96">
            <button
              type="button"
              onClick={goToCta}
              aria-busy={resumeResolving}
              aria-label={
                // Whole-sentence aria keys — never ctaLabel + " learning", so
                // translators aren't handed a fragment to glue.
                resumeResolving
                  ? ctaCaption
                  : resume
                  ? t("hero.continueAria", { title: resume.slideTitle })
                  : isContinue
                    ? t("hero.ctaContinueLearningAria")
                    : t("hero.ctaStartLearningAria")
              }
              className={cn(
                "group flex w-full items-center gap-3 rounded-play-card bg-play-brand p-3 pe-4 text-start text-play-brand-fg pw-md-only:gap-4 pw-md-only:p-4 pw-md-only:pe-5 pw-xl:gap-4 pw-xl:p-4 pw-xl:pe-5",
                "shadow-play-4d-brand transition-transform active:translate-y-1 active:shadow-none",
                "focus-visible:outline-none focus-visible:ring-4 focus-visible:ring-play-ink/30",
                // Play proper: the button stands on the filled band, so it
                // takes the colour that shows up there, not the band's own.
                "vivid:bg-play-pop vivid:text-play-pop-fg vivid:shadow-play-5d-pop vivid:active:shadow-none vivid:focus-visible:ring-white/70"
              )}
            >
              <span className="flex size-12 shrink-0 items-center justify-center rounded-full bg-white text-play-brand-ink vivid:bg-play-pop-chip vivid:text-play-pop-chip-fg pw-md-only:size-14 pw-xl:size-14">
                <Play aria-hidden="true" weight="fill" className="size-6 rtl:-scale-x-100" />
              </span>
              <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                <span className="text-h2 font-black uppercase leading-none tracking-wide">
                  {ctaLabel}
                </span>
                <span className="flex min-w-0 items-center gap-1.5 text-body font-semibold opacity-90">
                  {resumeResolving && (
                    <CircleNotch
                      aria-hidden="true"
                      weight="bold"
                      className="size-3.5 shrink-0 animate-spin motion-reduce:animate-none"
                    />
                  )}
                  {/* Two lines before it is cut: the caption is usually the
                      lesson to go back to, and its name is the useful part. */}
                  <span className="line-clamp-2 min-w-0 text-pretty break-words leading-snug">{ctaCaption}</span>
                </span>
              </span>
              <ArrowRight
                aria-hidden="true"
                weight="bold"
                className="size-5 shrink-0 transition-transform group-hover:translate-x-1 motion-reduce:transition-none rtl:-scale-x-100 rtl:group-hover:-translate-x-1"
              />
            </button>
          </div>
        </div>
      </section>
    </div>
  );
}
