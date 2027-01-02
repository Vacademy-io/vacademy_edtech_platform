import { isPastedZoomLink, openClassLink } from "@/lib/live-class/class-link";
import { Fragment, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from "react";
import { useTranslation } from "react-i18next";
import { openInBrowser } from "@/lib/open-in-browser";
import { createLatestRunGate } from "@/lib/latest-run-gate";
import { formatDate } from "@/lib/formatters";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { useNavHeadingStore } from "@/stores/layout-container/useNavHeadingStore";
import { fetchStaticData } from "./-lib/utils";
import { learnerHasStarted } from "./-lib/learner-has-started";
import { fetchEnrolledHasProgress } from "@/services/enrolled-courses";
import { Helmet } from "react-helmet";
import { useAnalytics } from "@/hooks/useAnalytics";
import {
  getPackageSessionId,
  loadPackageSessionIds,
} from "@/utils/study-library/get-list-from-stores/getPackageSessionId";
import { getStudyLibraryQuery } from "@/services/study-library/getStudyLibraryDetails";
import { useStudyLibraryStore } from "@/stores/study-library/use-study-library-store";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import {
  DashbaordResponse,
  DashboardSlide,
} from "./-types/dashboard-data-types";
import { useContentStore } from "@/stores/study-library/chapter-sidebar-store";
import { PastLearningInsights } from "./-components/PastLearningInsights";
import { useInstituteFeatureStore } from "@/stores/insititute-feature-store";
import { useLiveSessions } from "../study-library/live-class/-hooks/useLiveSessions";
import { HOLISTIC_INSTITUTE_ID } from "@/constants/urls";
import {
  Card,
  CardContent,
  CardHeader,
  CardTitle,
  CardDescription,
} from "@/components/ui/card";
import { Button } from "@/components/ui/button";
import { Badge } from "@/components/ui/badge";
import { Avatar, AvatarFallback } from "@/components/ui/avatar";
import { Skeleton } from "@/components/ui/skeleton";
import { ModernCard } from "@/components/design-system/modern-card";
import {
  BookOpen,
  Users,
  Trophy,
  Calendar,
  Clock,
  Play,
  Bell,
  CheckCircle,
  XCircle,
  MinusCircle,
  CalendarCheck,
  CreditCard,
  Hourglass,
  CaretRight,
  Sparkle,
  VideoCamera,
} from "@phosphor-icons/react";
import { SessionDetails } from "../study-library/live-class/-types/types";
import { isBbbSession, openBbbJoinForLearner } from "@/lib/live-class/bbb-join";
import { aiClassDoorsOpen, isAiClassSession, openAiClass } from "@/lib/live-class/ai-class";
import { useMarkAttendance } from "../study-library/live-class/-hooks/useMarkAttendance";
import { SessionStreamingServiceType } from "../register/live-class/-types/enum";
import { toast } from "sonner";
import {
  getTerminology,
  getTerminologyPlural,
  readEngagementPlanFlag,
  writeEngagementPlanFlag,
} from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import {
  customWidgetLinkAction,
  getStudentDisplaySettings,
  visibleCustomWidgets,
} from "@/services/student-display-settings";
import { useWeeklyAttendanceQuery } from "@/services/attendance/getWeeklyAttendance";
import type { StudentDashboardWidgetConfig } from "@/types/student-display-settings";
import { DEFAULT_STUDENT_DISPLAY_SETTINGS } from "@/constants/display-settings/student-defaults";
import { DashboardPinsPanel } from "@/components/announcements";
import { RaiseQueryCard } from "./-components/RaiseQueryCard";
import { useServerTime } from "@/hooks/use-server-time";
import {
  convertSessionTimeToUserTimezone,
  formatSessionTimeInUserTimezone,
} from "@/utils/timezone";
import { StatCard } from "./-components/DashboardStatCard";
import { DashboardDefaultHero } from "./-components/DashboardDefaultHero";
import type { StatCardLayout } from "./-components/DashboardStatCard";
import { ContinueLearningCard } from "./-components/DashboardContinueLearningCard";
import { RESUME_WAIT_MS, useDashboardResume } from "./-hooks/use-dashboard-resume";
import { DashboardHero } from "./-components/DashboardHero";
import { NotebookReviewLine } from "@/components/notebook/NotebookReviewLine";
import { ReviewQueueLine } from "@/components/review-queue/ReviewQueueLine";
import { PlayDashboardHero } from "./-components/play/PlayDashboardHero";
import { CleanerPlayDashboardHero } from "./-components/play/CleanerPlayDashboardHero";
import { cn } from "@/lib/utils";
import { getChatbotSettings } from "@/services/chatbot-settings";
import { MyMembershipWidget } from "./-components/MyMembershipWidget";
import { OneOffDuesCard } from "./-components/OneOffDuesCard";
import { FeeDuesPopup } from "./-components/FeeDuesPopup";
import { SurveysCard } from "./-components/SurveysCard";
import { YearReviewCard } from "@/components/year-review/YearReviewCard";
import { FeesDueCard } from "@/components/fees/fees-due-card";
import { MyBooksWidget } from "./-components/MyBooksWidget";
import { MyOrdersWidget } from "./-components/MyOrdersWidget";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import { UpcomingLiveClassesWidget } from "./-components/UpcomingLiveClassesWidget";
import { Preferences } from "@capacitor/preferences";
import { AttendanceWidget } from "./-components/AttendanceWidget";
import { MyMentorsWidget } from "./-components/MyMentorsWidget";
import { SyllabusProgressWidget } from "@/routes/syllabus-progress/-components/SyllabusProgressWidget";
import { hasSyllabus, useMySyllabus } from "@/routes/syllabus-progress/-services/syllabus-progress-service";
import { GetAppWidget } from "./-components/GetAppWidget";
import cleanerIconCourses from "@/assets/cleaner-play/icon-courses.webp";
import cleanerIconAssessments from "@/assets/cleaner-play/icon-assessments.webp";
import cleanerIconLive from "@/assets/cleaner-play/icon-live-sessions.webp";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { usePlayVividTheme } from "@/hooks/use-play-vivid-theme";
import { usePlayContentBand } from "@/components/design-system/play/use-play-content-band";
import { useCleanerPlayTheme } from "@/hooks/use-cleaner-play-theme";
import { useFunTheme } from "@/hooks/use-fun-theme";
import { useCorporateTheme } from "@/hooks/use-corporate-theme";
import { useDefaultTheme } from "@/hooks/use-default-theme";
import { useCoachingTheme } from "@/hooks/use-coaching-theme";
import { CoachingHomeHeader } from "./-components/coaching/CoachingHomeHeader";
import { CoachingQuickTiles, type QuickFigure } from "./-components/coaching/CoachingQuickTiles";
import { FunHomeTop } from "./-components/fun/FunHomeTop";
import { FunTodayCards, type FunTodayInput } from "./-components/fun/FunTodayCards";
import { CustomWidgetCard } from "./-components/CustomWidgetCard";
import { FunPinsCard } from "./-components/fun/FunPinsCard";
import { FunNotesCard } from "./-components/fun/FunNotesCard";
import { funHomeKeeps } from "./-components/fun/home-widgets";
import { usePlayGamificationStore } from "@/stores/play-gamification-store";
import {
  applyServerPoints,
  computeGamificationData,
  findNewlyUnlockedSince,
  readCelebrationBaseline,
  setCachedGamification,
  shouldCelebrateBadge,
  writeCelebrationBaseline,
} from "@/services/play-gamification";
import { getUserId } from "@/constants/getUserId";
import { celebrateMilestone } from "@/lib/play-celebration";
import { BadgeVisual } from "./-components/badge-icons";
import { syncBadgeUnlocks } from "@/services/badge-sync";
import {
  getBadgeConfig,
  configNeedsAssessmentScore,
  configNeedsLiveSession,
  getScoringConfig,
} from "@/services/badge-config";
import { fetchBestAssessmentScorePct } from "@/services/assessment-score";
import { fetchLiveAttendanceStats } from "@/services/live-attendance-stats";
import { fetchAwardedBadges } from "@/services/awarded-badges";
import { fetchLast7DaysProgress } from "./-lib/utils";
import { EnrolledCoursesWidget } from "./-components/EnrolledCoursesWidget";
import { StreakCounterWidget } from "./-components/play/StreakCounterWidget";
import { XpDisplayWidget } from "./-components/play/XpDisplayWidget";
import { AchievementBadgesWidget } from "./-components/play/AchievementBadgesWidget";
import { DashboardGamificationPanel } from "./-components/DashboardGamificationPanel";
import { EngagementTaskHostProvider } from "./-components/engagement/EngagementTaskHost";
import { TodayModule } from "./-components/engagement/TodayModule";
import { useEngagementFeed } from "./-components/engagement/use-engagement-feed";
import type { DailyTaskProgress } from "./-components/play/useDashboardHeroData";
import { useMediaQuery } from "@/hooks/use-media-query";
import { fetchPointsSummary, pointsMeKey, useCurrentInstituteId } from "@/services/points";
import { StudyCompanionsShelf } from "./-components/StudyCompanionsShelf";
import { FunCompanionsShelf } from "./-components/fun/FunCompanionsShelf";
import { FunQueryRow } from "./-components/fun/FunQueryRow";
import { FunButton } from "@/components/design-system/fun/FunButton";
import { TncModal } from "@/components/Dashboards/LearnerDashboard/TncModal";
import type { BatchForSessionType } from "@/stores/study-library/institute-schema";
import {
  ONBOARDING_INSTANCES_QUERY_KEY,
  OnboardingStepForm,
} from "../profile/onboarding/-components/onboarding-step-form";
import { OnboardingProgressList } from "../profile/onboarding/-components/onboarding-progress-list";
import {
  getCurrentStepInfo,
  getMyOnboardingInstances,
  type OnboardingInstanceDTO,
} from "../profile/onboarding/-services/onboarding-services";
import { getInstituteId } from "@/constants/helper";
import { isBuilderHome, type BuiltinWidget, type HomePlacement } from "@/types/learner-home";
import { useLearnerHome } from "@/services/learner-home";
import { LearnerHomeRenderer } from "./-components/home-builder/LearnerHomeRenderer";
import { builtinForLegacyWidget, builtinsOnScreen, prepareBlocks } from "./-components/home-builder/visibility";
import type { FollowDeps, LinkContext } from "./-components/home-builder/link-target";
import { useFeatureAvailability } from "./-components/home-builder/use-feature-availability";
import {
  VIEWPORT_LOCKED,
  VIEWPORT_ZOOMABLE,
  pagePaddingClass,
  phoneLayoutFixApplies,
} from "./-components/home-builder/phone-layout";
import { useQueryDialogStore } from "@/stores/useQueryDialogStore";
import { useLearnerHomeSummary } from "@/services/learner-home-summary";
import { ClassFirstHome } from "./-components/class-first/ClassFirstHome";
import { hasStoreSite } from "./-components/home-builder/use-feature-availability";
import { ClassIcon, ClassNow, ClassPlaceLine } from "@/components/common/live-class/ClassPlaceLine";
import { isInPersonOnly } from "@/lib/live-class/class-place";

export const Route = createFileRoute("/dashboard/")({
  component: () => {
    return (
      <LayoutContainer>
        <DashboardOnboardingGate />
      </LayoutContainer>
    );
  },
});

/**
 * Gates the dashboard on any pending onboarding step the caller can actually
 * act on: while one exists, the learner sees that step's form here instead of
 * the full dashboard. Once it's submitted (or there simply isn't one — no
 * onboarding started, already completed, or the only pending step needs an
 * admin), this frees up and mounts the real dashboard. The dashboard's own
 * (expensive) data fetches only start once this resolves, so a blocked
 * learner doesn't pay for dashboard queries they can't see yet.
 */
function DashboardOnboardingGate() {
  const { t } = useTranslation("dashboard");
  // Resolved the same way as the standalone /onboarding page (getInstituteId(), not the
  // domain-routing store): that store only gets populated once useDomainRouting's async
  // resolution completes, which can still be in flight on a fresh page load, and starts
  // `null` either way -- there is no way to tell "not yet known" from "genuinely absent"
  // from the store alone. Without an explicit resolving flag, the gate below would fall
  // through to <DashboardComponent /> during that window (its query stays disabled while
  // instituteId is null) and flash the real dashboard before the onboarding check can run.
  const [instituteId, setInstituteId] = useState<string | null>(null);
  const [isResolvingInstitute, setIsResolvingInstitute] = useState(true);

  useEffect(() => {
    let cancelled = false;
    (async () => {
      const id = await getInstituteId();
      if (!cancelled) {
        setInstituteId(id ?? null);
        setIsResolvingInstitute(false);
      }
    })();
    return () => {
      cancelled = true;
    };
  }, []);

  const { data: instances, isLoading } = useQuery({
    queryKey: [ONBOARDING_INSTANCES_QUERY_KEY, instituteId],
    queryFn: () => getMyOnboardingInstances(instituteId as string),
    enabled: Boolean(instituteId),
    staleTime: 30 * 1000,
  });

  const withCurrentStep = (instances ?? [])
    .map((instance) => ({ instance, current: getCurrentStepInfo(instance) }))
    .filter(
      (entry): entry is { instance: OnboardingInstanceDTO; current: NonNullable<ReturnType<typeof getCurrentStepInfo>> } =>
        entry.current !== null
    );
  const pending = withCurrentStep.find((entry) => entry.current.locksDashboard);
  // Fees, exams, interviews and offers have dates of their own: asked for in a banner instead.
  const nextUp = pending
    ? undefined
    : withCurrentStep.find(
        ({ current }) =>
          current.isActionable &&
          !(current.step.step_type === "PAYMENT" && shouldHidePaidPurchaseUI())
      );
  const nextUpIsFee = nextUp?.current.step.step_type === "PAYMENT";
  // Nothing the learner can act on right now, but there IS a step in progress that needs
  // their admin -- surface that instead of just silently freeing straight into the full
  // dashboard, so it's clear WHY onboarding "disappeared" rather than looking abandoned.
  const waitingOnAdmin = !pending
    ? withCurrentStep.find((entry) => !entry.current.isActionable)
    : undefined;

  if (isResolvingInstitute || (Boolean(instituteId) && isLoading)) {
    return (
      <div className="flex min-h-screen items-center justify-center">
        <Skeleton className="h-8 w-48" />
      </div>
    );
  }

  if (pending) {
    return (
      <div className="mx-auto flex w-full max-w-2xl flex-col gap-section px-1 py-6">
        <div>
          <h1 className="text-h3 font-semibold text-neutral-700">
            {pending.instance.subject_full_name
              ? t("onboardingGate.finishSetupWithName", { name: pending.instance.subject_full_name })
              : t("onboardingGate.finishSetupGeneric")}
          </h1>
          <p className="mt-1 text-sm text-neutral-500">
            {t("onboardingGate.completeStepsPrompt")}
          </p>
        </div>
        <OnboardingStepForm stepInstance={pending.current.step} onSubmitted={() => {}} />
        <ModernCard className="space-y-2" variant="outlined" padding="md" rounded="lg">
          <p className="text-xs font-semibold uppercase tracking-wide text-neutral-400">
            {t("onboardingGate.progressLabel")}
          </p>
          <OnboardingProgressList
            stepInstances={pending.instance.step_instances}
            upcoming={pending.instance.upcoming_steps}
          />
        </ModernCard>
      </div>
    );
  }

  return (
    <>
      {waitingOnAdmin && (
        <div className="flex items-center justify-center gap-2 border-b border-warning-200 bg-warning-50 px-4 py-2.5 text-center text-sm text-warning-700">
          <Hourglass size={16} weight="fill" />
          <span>
            <strong>&ldquo;{waitingOnAdmin.current.step.step_name}&rdquo;</strong>{" "}
            {t("onboardingGate.waitingOnAdminSuffix")}
          </span>
        </div>
      )}
      {nextUp && (
        <div className="flex flex-wrap items-center justify-center gap-2 border-b border-warning-200 bg-warning-50 px-4 py-2.5 text-center text-sm text-warning-700">
          {nextUpIsFee ? (
            <CreditCard size={16} weight="fill" />
          ) : (
            <CalendarCheck size={16} weight="fill" />
          )}
          <span>
            <strong>&ldquo;{nextUp.current.step.step_name}&rdquo;</strong>{" "}
            {t(nextUpIsFee ? "onboardingGate.feeDueSuffix" : "onboardingGate.nextStepSuffix")}
          </span>
          <Link to="/profile/onboarding" className="font-semibold underline">
            {t("onboardingGate.feeDueAction")}
          </Link>
        </div>
      )}
      <DashboardComponent />
    </>
  );
}

const ENROLLED_PROGRESS_MAX_WAIT_MS = 8000;

const EMPTY_BLOCKS: never[] = [];

/** Whether the in-app join flow would act now: the class is live or its waiting room is open. */
function sessionJoinOpen(session: SessionDetails, nowMs = Date.now()): boolean {
  try {
    const start = session.timezone
      ? convertSessionTimeToUserTimezone(session.meeting_date, session.start_time, session.timezone)
      : new Date(`${session.meeting_date}T${session.start_time}`);
    if (isAiClassSession(session.link_type)) return aiClassDoorsOpen(start, new Date(nowMs));
    const opensAt = start.getTime() - (session.waiting_room_time || 0) * 60_000;
    return Number.isFinite(opensAt) && nowMs >= opensAt;
  } catch {
    return false;
  }
}

// The Explore Memberships / Explore Books buttons: the classic pill, or under Fun the
// skin's own outline lip button (FunButton, styles/fun/base.css) with none of the
// classic button's classes, so the classic look is unchanged.
const CLASSIC_EXPLORE_BUTTON =
  "rounded-full bg-primary text-primary-foreground hover:bg-primary/90 transition-all shadow-sm flex items-center gap-2 py-2 px-6 h-9 text-xs font-bold corp:rounded-md dflt:rounded-md corp:border dflt:border corp:border-border dflt:border-border corp:bg-card dflt:bg-card corp:bg-none dflt:bg-none corp:px-4 dflt:px-4 corp:text-foreground dflt:text-foreground corp:shadow-xs dflt:shadow-xs corp:hover:bg-muted dflt:hover:bg-muted";

function ExploreButton({ fun, onClick, children }: { fun: boolean; onClick: () => void; children: ReactNode }) {
  if (fun) {
    return (
      <FunButton variant="outline" compact className="fun-explore__button" onClick={onClick}>
        {children}
        <CaretRight weight="bold" />
      </FunButton>
    );
  }
  return (
    <Button className={CLASSIC_EXPLORE_BUTTON} onClick={onClick}>
      {children}
      <CaretRight size={14} />
    </Button>
  );
}

function DashboardComponent() {
  const { t } = useTranslation("dashboard");
  const { t: tEngagement } = useTranslation("dashboardEngagement");
  const [username, setUsername] = useState<string | null>(null);
  const [testAssignedCount, setTestAssignedCount] = useState<number>(0);
  // Count kept in state only because fetchStaticData's signature requires the setter.
  const [, setHomeworkAssignedCount] = useState<number>(0);
  const [batchId, setBatchId] = useState<string | null>(null);
  const [allBatchIds, setAllBatchIds] = useState<string[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const { showForInstitutes } = useInstituteFeatureStore();
  const { mutateAsync: markAttendance } = useMarkAttendance();
  const { setNavHeading } = useNavHeadingStore();
  const navigate = useNavigate();
  const { setStudyLibraryData } = useStudyLibraryStore();
  const [data, setData] = useState<DashbaordResponse | null>(null);
  const { setActiveItem } = useContentStore();
  const { getUserTimezone } = useServerTime();
  const isPlayTheme = usePlayTheme();
  // Play proper (the colour layer on top of ui-play). Cleaner Play shares
  // Play's look, so what a learner is OFFERED, as opposed to how it looks,
  // is decided on this and not on isPlayTheme.
  const isPlayVivid = usePlayVividTheme();
  // Play arranges the page by the room it has, not by the window (the side menu
  // can leave a tablet a phone's width): the page wrapper carries the measure.
  const playBandRef = usePlayContentBand<HTMLDivElement>(isPlayTheme);
  const isCleanerPlayTheme = useCleanerPlayTheme();
  // The Fun skin draws its own home (FunHomeTop and the Fun branches of the widgets).
  const isFunTheme = useFunTheme();
  // Corporate arranges the classic home as a work dashboard: the figures lead
  // the page, the hero opens the main column and points join the side column.
  const isCorporateTheme = useCorporateTheme();
  // Coaching rides on Corporate (both are true): a dark header with the
  // learner's course, their menu as a grid of icons, the next classes, courses.
  const isCoaching = useCoachingTheme();
  const isDefaultLook = useDefaultTheme();
  const gamificationInRail = isCorporateTheme || isDefaultLook;
  // Where the Fun greeting row is drawn (full width above the columns).
  const [funHeaderSlot, setFunHeaderSlot] = useState<HTMLDivElement | null>(null);
  const { setData: setGamificationData } = usePlayGamificationStore();
  // Orders the overlapping runs of the gamification effect below.
  const gamificationRuns = useRef(createLatestRunGate());
  const { instituteId } = useInstituteFeatureStore();
  const queryClient = useQueryClient();
  // Today module slot (D3/D4): lg and up = the rail, chosen from the screen
  // width and a remembered "has a plan" flag, never from the async feed, so
  // the main column does not reflow when the feed lands. `use-mobile` breaks
  // at 768, which is the wrong line here.
  const isLgScreen = useMediaQuery("(min-width: 1024px)");
  const isXlScreen = useMediaQuery("(min-width: 1280px)");

  // ── Learner home builder ────────────────────────────────────────────────────
  // An institute that published a home gets mode BUILDER and the block list;
  // every other institute (and the Holistic one, which keeps its own layout)
  // gets LEGACY and the classic dashboard below, unchanged.
  const isHolisticInstitute = showForInstitutes([HOLISTIC_INSTITUTE_ID]);
  const { home: learnerHome, preview: homePreview } = useLearnerHome(!isHolisticInstitute);
  const builderHome = !isHolisticInstitute && isBuilderHome(learnerHome) ? learnerHome : null;
  // Block targeting: PHONE below 768 px (layout still switches at 1024).
  const isPhoneDevice = useMediaQuery("(max-width: 767px)");
  // The built-ins placed for this device; they also gate their data loads.
  // Fun leave-outs are NOT applied here: the Fun cards still honour the
  // widgets they stand for (gamification → streak pill, live classes → class
  // card), exactly as the classic Fun home reads the institute's switches. The
  // renderer leaves the classic widgets themselves out.
  const builderBuiltins = useMemo(
    () =>
      builtinsOnScreen(
        builderHome
          ? prepareBlocks(
              builderHome.blocks.filter((b) => b.type === "BUILTIN"),
              { readerMode: false, isPhone: isPhoneDevice, nowMs: Date.now(), funSkin: false }
            )
          : []
      ),
    [builderHome, isPhoneDevice]
  );
  const phoneLayoutFixed = phoneLayoutFixApplies(builderHome !== null);

  // ── Class-first home ────────────────────────────────────────────────────────
  // Learners whose courses are live classes and not lessons (the server decides:
  // a class in their batches within 14 days and no published content) get the
  // next class, syllabus, attendance and recordings first. Classic layout only,
  // default-family and Fun skins; everyone else keeps this page exactly as is.
  const classFirstEligible =
    !isHolisticInstitute && builderHome === null && !isPlayTheme && !isCleanerPlayTheme;
  const {
    summary: homeSummary,
    classFirst,
    isLoading: homeSummaryLoading,
  } = useLearnerHomeSummary(classFirstEligible);
  // The Explore buttons open the institute's store page; a class-first learner
  // sees them only when that page exists.
  const { data: storeSiteExists } = useQuery({
    queryKey: ["LEARNER_HOME_STORE_SITE"],
    queryFn: hasStoreSite,
    enabled: classFirst,
    staleTime: 10 * 60 * 1000,
    retry: false,
  });
  const [rememberedPlan, setRememberedPlan] = useState<boolean>(() =>
    readEngagementPlanFlag(instituteId)
  );

  // Fetch study library data with React Query (5-minute cache)
  const { data: studyLibraryData, fetchStatus: studyLibraryFetchStatus } = useQuery(
    getStudyLibraryQuery(batchId)
  );
  // Other batches are asked about only once this batch and the recent slides have
  // answered and show nothing, so a learner they already place sends no search.
  const { data: enrolledHasProgress, isPending: enrolledProgressPending } = useQuery({
    queryKey: ["ENROLLED_COURSES_HAS_PROGRESS"],
    queryFn: async () => {
      const id = await getInstituteId();
      if (!id) throw new Error("no institute");
      // Reads the setting the course widget reads, so both ask for the same page.
      const settings = await getStudentDisplaySettings(false).catch(() => null);
      return fetchEnrolledHasProgress(id, {
        all: settings?.allCourses?.showAllEnrolledOnDashboard === true,
      });
    },
    enabled:
      !isLoading &&
      studyLibraryFetchStatus !== "fetching" &&
      !learnerHasStarted({ subjects: studyLibraryData, recentSlides: data?.slides }),
    staleTime: 60 * 1000,
    retry: false,
  });

  // Add weekly attendance query
  const { data: weeklyAttendance, isLoading: isLoadingAttendance } =
    useWeeklyAttendanceQuery();
  const {
    data: liveSessions,
    isLoading: isLoadingLiveSessions,
    isError: liveSessionsError,
    refetch: refetchLiveSessions,
  } = useLiveSessions(allBatchIds, { size: 10 });

  // Initialize analytics tracking
  const { trackPageView, track, trackLessonStarted } = useAnalytics();
  const [widgetConfigs, setWidgetConfigs] = useState<
    StudentDashboardWidgetConfig[] | null
  >(null);
  const settingsPending = widgetConfigs === null;
  const [settingsWaitOver, setSettingsWaitOver] = useState(false);
  useEffect(() => {
    if (!settingsPending) return;
    const id = window.setTimeout(() => setSettingsWaitOver(true), RESUME_WAIT_MS);
    return () => window.clearTimeout(id);
  }, [settingsPending]);

  // ── Derived view-model for the hero band and header ────────────────────────

  // Hero contract: pass live + upcoming merged; the heroes classify
  // live vs imminent internally — do not pre-filter here.
  const mergedLiveSessions = useMemo(
    () => [
      ...(liveSessions?.live_sessions ?? []),
      ...(liveSessions?.upcoming_sessions ?? []),
    ],
    [liveSessions]
  );

  // Sessions whose timezone-aware start falls on today's calendar date.
  const classesTodayCount = useMemo(() => {
    const now = new Date();
    return mergedLiveSessions.filter((session) => {
      try {
        const start = session.timezone
          ? convertSessionTimeToUserTimezone(
              session.meeting_date,
              session.start_time,
              session.timezone
            )
          : new Date(`${session.meeting_date}T${session.start_time}`);
        return (
          !Number.isNaN(start.getTime()) &&
          start.getFullYear() === now.getFullYear() &&
          start.getMonth() === now.getMonth() &&
          start.getDate() === now.getDate()
        );
      } catch {
        return false;
      }
    }).length;
  }, [mergedLiveSessions]);

  // Splits first-run from returning learners, across every enrolled batch.
  const hasAnyProgress = useMemo(
    () =>
      learnerHasStarted({
        subjects: studyLibraryData,
        recentSlides: data?.slides,
        enrolledHasProgress,
      }),
    [studyLibraryData, data?.slides, enrolledHasProgress]
  );
  // That answer only matters when nothing else has shown progress yet, and a
  // slow one must not hold the hero back for long.
  const [enrolledProgressWaitOver, setEnrolledProgressWaitOver] = useState(false);
  useEffect(() => {
    const timer = setTimeout(
      () => setEnrolledProgressWaitOver(true),
      ENROLLED_PROGRESS_MAX_WAIT_MS
    );
    return () => clearTimeout(timer);
  }, []);
  // Loaded when the queries resolved OR when the page settled without a batch
  // (zero-enrollment learners must reach the first-run hero, not a forever-skeleton).
  const stillAskingOtherBatches =
    enrolledProgressPending && !hasAnyProgress && !enrolledProgressWaitOver;
  const studyLibraryLoaded =
    (Boolean(studyLibraryData) || !isLoading) &&
    (Boolean(data) || !isLoading) &&
    !stillAskingOtherBatches;

  const userInitials = useMemo(() => {
    const words = (username ?? "").trim().split(/\s+/).filter(Boolean);
    if (words.length === 0) return "U";
    const first = words[0]?.charAt(0) ?? "";
    const last =
      words.length > 1 ? (words[words.length - 1]?.charAt(0) ?? "") : "";
    return (first + last).toUpperCase() || "U";
  }, [username]);

  const greetingText = useMemo(() => {
    const firstName = (username ?? "").trim().split(/\s+/)[0] ?? "";
    if (!firstName) return t("hero.greeting.welcomeBackFallback");
    const hour = new Date().getHours();
    const period = hour < 12 ? "morning" : hour < 17 ? "afternoon" : "evening";
    const capitalizedName = `${firstName.charAt(0).toUpperCase()}${firstName.slice(1)}`;
    return t(`hero.greeting.${period}WithName`, { name: capitalizedName });
  }, [username, t]);

  // Update Zustand store when React Query data changes
  useEffect(() => {
    if (studyLibraryData) {
      setStudyLibraryData(studyLibraryData);
    }
  }, [studyLibraryData, setStudyLibraryData]);

  const handleResumeClick = async (slide: DashboardSlide) => {
    // Track lesson resumed
    trackLessonStarted(slide.slide_id, slide.slide_title, slide.subject_id);

    track("Resume Learning", {
      slideId: slide.slide_id,
      slideTitle: slide.slide_title,
      subjectId: slide.subject_id,
      moduleId: slide.module_id,
      chapterId: slide.chapter_id,
      sourceType: slide.source_type,
    });

    setActiveItem({
      id: slide.slide_id,
      source_id: "",
      source_type: slide.source_type,
      title: slide.slide_title,
      image_file_id: "",
      description: slide.slide_description,
      status: slide.status,
      slide_order: 0,
      is_loaded: false,
      new_slide: false,
      percentage_completed: 0,
      progress_marker: slide.progress_marker,
    });

    // The slides route needs both courseId (= package_id) and sessionId
    // (= package_session_id) to load the surrounding Subject/Module/Chapter
    // tree. The dashboard API returns package_id + level_id per slide; we
    // resolve the matching package_session_id from the institute's batch
    // list stored in Preferences. Without this, the slide viewer opens but
    // the sidebar tree can't hydrate.
    let sessionId = slide.package_session_id || "";
    if (!sessionId) {
      try {
        const instituteDetailsStr = await Preferences.get({ key: "InstituteDetails" });
        const institute = instituteDetailsStr.value ? JSON.parse(instituteDetailsStr.value) : null;
        const batches: BatchForSessionType[] | null = institute?.batches_for_sessions ?? null;
        const match = batches?.find(
          (b) => b.package_dto?.id === slide.package_id && b.level?.id === slide.level_id
        );
        sessionId = match?.id || "";
        if (!sessionId) {
          // Fall back to the currently selected batch — usually the right one
          // for single-batch learners.
          sessionId = (await getPackageSessionId()) || "";
        }
      } catch {
        sessionId = (await getPackageSessionId()) || "";
      }
    }

    navigate({
      to: "/study-library/courses/course-details/subjects/modules/chapters/slides",
      search: {
        courseId: slide.package_id,
        levelId: slide.level_id,
        subjectId: slide.subject_id,
        moduleId: slide.module_id,
        chapterId: slide.chapter_id,
        slideId: slide.slide_id,
        sessionId,
      },
    });
  };

  // Fun's error card: ask for the dashboard again, as the first load did.
  const retryDashboard = () => {
    setIsLoading(true);
    fetchStaticData(setUsername, setTestAssignedCount, setHomeworkAssignedCount, setData)
      .catch((error) => console.error("Error reloading dashboard:", error))
      .finally(() => setIsLoading(false));
  };

  useEffect(() => {
    // Student Display Settings: paint from cache, then correct from the server.
    //
    // The force-refresh result used to be discarded while a separate effect read
    // the 24h localStorage cache — so an admin's widget change only landed on the
    // learner's NEXT dashboard visit ("I turned the widget off but it's still
    // showing"). The forced call now owns widgetConfigs.
    //
    // The cached read stays, but only to fill the gap before the network
    // resolves: while widgetConfigs is null every widget counts as visible, so
    // going network-only would flash widgets the institute has hidden. The
    // `prev ?? ` guard means it can never clobber a forced result that already
    // landed, whichever order the two settle in.
    getStudentDisplaySettings(false)
      .then((s) =>
        setWidgetConfigs((prev) => prev ?? (s?.dashboard?.widgets || []))
      )
      .catch(() => { });
    getStudentDisplaySettings(true)
      .then((s) => setWidgetConfigs(s?.dashboard?.widgets || []))
      .catch(() => { });
    getChatbotSettings(true).catch(() => { });

    const fetchIds = async () => {
      try {
        const id = await getPackageSessionId();
        setBatchId(id);

        await loadPackageSessionIds(setAllBatchIds);
      } catch (error) {
        console.error("Error fetching IDs:", error);
      }
    };
    fetchIds();
  }, [trackPageView, setNavHeading]);

  // Syllabus progress card: on only for learners whose institute tracks a
  // syllabus and who have one (shares its query with the sidebar and page).
  const syllabusOn = hasSyllabus(useMySyllabus({ retry: false }).data);

  const OPT_IN_WIDGETS: Set<StudentDashboardWidgetConfig["id"]> = new Set(["myOrders"]);

  const isWidgetVisible = (id: StudentDashboardWidgetConfig["id"]) => {
    // Builder: a widget is on when its block is in this device's list. The
    // stat cards, Explore buttons and Getting started are options of theirs.
    if (builderHome) {
      const widget = builtinForLegacyWidget(id);
      const block = widget ? builderBuiltins.get(widget) : undefined;
      if (!block || block.type !== "BUILTIN") return false;
      const options = block.config?.options ?? {};
      switch (id) {
        case "coursesStat":
          return !options.cards || options.cards.includes("COURSES");
        case "liveClasses":
          return !options.cards || options.cards.includes("LIVE_CLASSES");
        case "evaluationStat":
          return !options.cards || options.cards.includes("EVALUATIONS");
        case "exploreMemberships":
          return options.memberships !== false;
        case "exploreBooks":
          return options.books !== false;
        case "gettingStarted":
          return options.getting_started !== false;
        default:
          return true;
      }
    }
    const cfg = widgetConfigs?.find((w) => w.id === id);
    if (!cfg) return !OPT_IN_WIDGETS.has(id);
    return cfg.visible !== false;
  };

  const getWidgetOrder = (id: StudentDashboardWidgetConfig["id"]) => {
    const cfg = widgetConfigs?.find((w) => w.id === id);
    // An id missing from a saved config takes its code default (todayTasks
    // leads its column), not "last".
    return (
      cfg?.order ??
      DEFAULT_STUDENT_DISPLAY_SETTINGS.dashboard.widgets.find((w) => w.id === id)?.order ??
      Number.MAX_SAFE_INTEGER
    );
  };

  // Hoisted to a stable boolean because the gamification EFFECT below depends
  // on it (isWidgetVisible is re-created every render and can't go in deps).
  const showGamification = isWidgetVisible("gamification");

  // Every visible institute-authored card, in order (each has its own id).
  const customWidgets = visibleCustomWidgets(widgetConfigs);
  const openCustomWidgetLink = (link: string | undefined) => {
    const action = customWidgetLinkAction(link);
    if (!action) return;
    if (action.kind === "external") void openInBrowser(action.url);
    else if (action.kind === "assign") window.location.assign(action.url);
    else if (action.kind === "href") navigate({ href: action.href });
    else navigate({ to: action.to as never });
  };

  // ── Today's daily tasks (engagement plan) ──────────────────────────────────
  const showTodayTasks =
    isWidgetVisible("todayTasks") && !showForInstitutes([HOLISTIC_INSTITUTE_ID]);
  // Same query (and key) the Today module reads, so this costs no extra call.
  const { feed: engagementFeed, status: engagementStatus } = useEngagementFeed({
    enabled: showTodayTasks,
  });
  const engagementInstituteId = useCurrentInstituteId();
  // Remember whether a plan runs (for the next visit's slot and the sidebar's
  // "Daily tasks" entry). A confirmed "no plan" also releases a rail that was
  // held only for the module.
  useEffect(() => {
    if (engagementFeed === undefined || !engagementInstituteId) return;
    writeEngagementPlanFlag(engagementInstituteId, engagementFeed !== null);
    if (engagementFeed === null) setRememberedPlan(false);
  }, [engagementFeed, engagementInstituteId]);
  // Hero daily goal = today's tasks done / scheduled while a plan runs.
  const dailyTaskProgress: DailyTaskProgress | null =
    engagementFeed && engagementFeed.scheduledToday > 0
      ? { done: engagementFeed.completedToday, scheduled: engagementFeed.scheduledToday }
      : null;
  // Rail slot when the rail exists anyway, or when a plan is remembered.
  // (These ids must match railWidgets below.)
  const railHasOtherWidgets = (
    ["upcomingLiveClasses", "thisWeekAttendance", "myMentors", "getApp"] as const
  ).some((id) => isWidgetVisible(id));
  // The module goes to the rail only where the rail stands BESIDE the main
  // column. That is lg for every skin but the default look, whose side column
  // waits for a 1280px window (max-xl:dflt:grid-cols-1 below): under that it
  // is stacked after the whole main column, and the day's tasks would be the
  // last thing on the page.
  const railBeside = isDefaultLook ? isXlScreen : isLgScreen;
  const todayInRail = showTodayTasks && railBeside && (railHasOtherWidgets || rememberedPlan);
  // Mount the module (and so its skeleton / error card) only for a learner who
  // has, or last had, a plan. Most institutes run none: without this gate every
  // dashboard load flashed a skeleton that then collapsed, which below lg
  // shifted Continue Learning up (a main-column reflow). A first-ever plan
  // appears once when the feed lands; from then on the flag holds its slot.
  const todayMounted =
    showTodayTasks && (engagementFeed != null || (engagementStatus !== "ready" && rememberedPlan));

  const continueLearningOn = isWidgetVisible("continueLearning");
  // The one resume point every hero offers. The play heroes offer it whatever
  // the widget says; otherwise the band and Keep going are the places it shows.
  const {
    target: resumeTarget,
    resolving: resumeResolving,
    unanswered: resumeUnanswered,
  } = useDashboardResume({
    serverSlides: data?.slides,
    // The search for other batches shares the one wait: the hero's first-run
    // question and its resume answer settle together.
    serverLoading: (isLoading && !data) || stillAskingOtherBatches,
    openServerSlide: handleResumeClick,
    track,
    enabled: isPlayTheme || isCleanerPlayTheme || isFunTheme || continueLearningOn || todayMounted,
  });
  // With Continue Learning off the hero has no band, so a finished day keeps
  // this smaller way back in. With it on, the band is the page's one offer.
  const keepGoing = !settingsPending && !continueLearningOn ? resumeTarget : null;
  // Settings that outlast the wait cost this visit its band: arriving now, it
  // would push the page down under a finger.
  const bandPossible = continueLearningOn && !settingsWaitOver;
  const bandTarget = bandPossible ? resumeTarget : null;
  // A slot held for a band that did not come keeps its height, with a way in, so
  // nothing moves under a finger. Institutes without the widget hold no such slot.
  const coursesBand =
    continueLearningOn && !bandTarget && (resumeUnanswered || settingsWaitOver);

  useEffect(() => {
    if (batchId) {
      const interval = setInterval(() => {
        refetchLiveSessions();
      }, 60000);
      return () => clearInterval(interval);
    }
  }, [batchId, refetchLiveSessions]);

  // Its own effect with `t`: run once on mount, the title could be set before
  // the translations loaded and stay as the raw key.
  useEffect(() => {
    setNavHeading(t("dashboardPage.pageTitle"));
  }, [setNavHeading, t]);

  useEffect(() => {
    const initializeDashboard = async () => {
      setIsLoading(true);
      try {
        await Promise.all([
          fetchStaticData(
            setUsername,
            setTestAssignedCount,
            setHomeworkAssignedCount,
            setData
          ),
        ]);

        // Track dashboard page view
        trackPageView("Dashboard");
      } catch (error) {
        console.error("Error initializing dashboard:", error);
      } finally {
        setIsLoading(false);
      }
    };
    initializeDashboard();
  }, [setNavHeading, trackPageView]);

  // Refresh gamification data (badges / XP / streak) once dashboard data is ready.
  // Runs for EVERY theme: the Play theme renders the play widgets while all other
  // themes render DashboardGamificationPanel — both read from the same store.
  // Skipped entirely when the institute has hidden the block: the work below is
  // half a dozen requests (badge config, awarded badges, assessment score, live
  // attendance stats) feeding a store nothing would render.
  useEffect(() => {
    if (!data || !instituteId || !showGamification) return;

    // This effect runs again as each input lands (attendance, the course tree),
    // and its runs finish in any order.
    const run = gamificationRuns.current.start();
    const refreshGamification = async () => {
      try {
        // Fetch 30 days of activity for streak calculation
        const now = new Date();
        const thirtyDaysAgo = new Date(now);
        thirtyDaysAgo.setDate(thirtyDaysAgo.getDate() - 30);

        const userId = ""; // fetched inside fetchLast7DaysProgress from stored details
        const activities = await fetchLast7DaysProgress({
          user_id: userId,
          start_date: thirtyDaysAgo.toISOString().slice(0, 10),
          end_date: now.toISOString().slice(0, 10),
        });

        // Admin-configured badge definitions + awarded badges + points scoring.
        const [badgeConfig, awardedBadges, scoring] = await Promise.all([
          getBadgeConfig(),
          fetchAwardedBadges(),
          getScoringConfig(),
        ]);
        // Fetch the assessment score only when a badge OR the points scoring needs it.
        const needAssessment =
          configNeedsAssessmentScore(badgeConfig) || scoring.assessmentBestScore > 0;
        const bestAssessmentScorePct = needAssessment
          ? await fetchBestAssessmentScorePct()
          : null;

        // Live-class attendance is only needed when a live-session badge is configured.
        const liveStats = configNeedsLiveSession(badgeConfig)
          ? await fetchLiveAttendanceStats()
          : { count: 0, streak: 0 };

        // Celebrations compare against the baseline of the last COMPLETE run, never the
        // display cache: this effect re-runs as each input query lands, and an early run
        // without the course tree / attendance computes completion- and XP-based badges as
        // locked, which would otherwise read as "newly unlocked" on every fresh session.
        // "Settled" = the study-library query is not fetching (success, error or disabled)
        // and attendance has loaded.
        const inputsSettled = studyLibraryFetchStatus === "idle" && !isLoadingAttendance;
        const learnerId = await getUserId();
        const baseline = inputsSettled ? readCelebrationBaseline(instituteId, learnerId) : null;

        // points_ledger is the authoritative source for points AND the streak.
        // Fetched through the shared ['points','me'] query so the widgets and
        // the pill reuse it; null (offline, older server) falls back to the
        // browser-computed figures.
        // Keyed by the id usePointsSummary resolves (getInstituteId), so this
        // run and the widgets share ONE cache entry even before the feature
        // store has its instituteId.
        const pointsInstituteId = instituteId || (await getInstituteId()) || null;
        const serverPoints = await queryClient
          .fetchQuery({
            queryKey: pointsMeKey(pointsInstituteId),
            queryFn: () => fetchPointsSummary(pointsInstituteId),
            staleTime: 60_000,
          })
          .catch(() => null);
        const serverStreak =
          typeof serverPoints?.currentStreak === "number"
            ? {
                currentStreak: serverPoints.currentStreak,
                longestStreak: serverPoints.longestStreak ?? null,
              }
            : null;

        const computed = computeGamificationData({
          dashboard: data,
          activities,
          attendance: weeklyAttendance ?? null,
          instituteId,
          badgeConfig,
          studyLibrary: studyLibraryData ?? null,
          bestAssessmentScorePct,
          awardedBadges,
          scoring,
          liveSessionCount: liveStats.count,
          liveSessionStreak: liveStats.streak,
          // One streak everywhere (D9): the server's, so the streak points line
          // and the streak badge agree with every streak display.
          serverStreak,
          serverPoints,
        });

        // The figures above are computed in THIS browser, so they can never
        // agree with a leaderboard; overlay the server's totals, level,
        // breakdown and streak when it answered (D2).
        const gamificationData = applyServerPoints(computed, serverPoints);

        // A run that started earlier worked from less (no attendance yet means
        // no points for live classes). If a later run has already been shown,
        // this one must not put its figures back over it: that made the points
        // breakdown differ from one visit to the next.
        if (!gamificationRuns.current.claim(run)) return;

        // Cache the FINAL figures (after the server overlay) for pages that read
        // the cache on a fresh load; compute no longer writes it (D2).
        setCachedGamification(instituteId, gamificationData);
        setGamificationData(gamificationData);

        // Celebration moment: confetti once + one toast per badge that unlocked
        // since the last complete run (guarded once per badge id per tab). Only a
        // settled run may celebrate or advance the baseline; no baseline = first load → quiet.
        const newlyUnlocked =
          inputsSettled && gamificationData.badgesEnabled
            ? findNewlyUnlockedSince(baseline, gamificationData).filter((b) =>
                shouldCelebrateBadge(b.id)
              )
            : [];
        if (inputsSettled) {
          writeCelebrationBaseline(instituteId, learnerId, gamificationData);
        }
        if (newlyUnlocked.length > 0) {
          celebrateMilestone();
          newlyUnlocked.forEach((badge) => {
            toast.custom(
              (toastId) => (
                <button
                  type="button"
                  onClick={() => toast.dismiss(toastId)}
                  className="flex w-full items-center gap-3 rounded-xl border border-primary-100 bg-card p-3 text-start shadow-lg [.ui-play_&]:rounded-play-card-sm [.ui-play_&]:border-transparent [.ui-play_&]:bg-play-gold-soft [.ui-cleaner-play_&]:border-transparent [.ui-cleaner-play_&]:bg-cp-gold-tint"
                >
                  <span className="flex h-11 w-11 shrink-0 items-center justify-center overflow-hidden rounded-full bg-primary-100 [.ui-play_&]:bg-play-gold [.ui-cleaner-play_&]:bg-cp-gold">
                    <BadgeVisual
                      icon={badge.icon}
                      fill
                      weight="fill"
                      size={26}
                      className="text-primary-500 [.ui-play_&]:text-white [.ui-cleaner-play_&]:text-white"
                    />
                  </span>
                  <span className="min-w-0 flex-1">
                    <span className="block text-caption font-semibold uppercase tracking-wide text-muted-foreground">
                      {badge.isAdminAwarded
                        ? t("badges.celebrateAwardedTitle")
                        : t("badges.celebrateTitle")}
                    </span>
                    <span className="block truncate text-body font-bold text-foreground">
                      {badge.name}
                    </span>
                    {badge.isAdminAwarded && badge.awardReason ? (
                      <span className="block truncate text-caption text-muted-foreground">
                        {badge.awardReason}
                      </span>
                    ) : null}
                  </span>
                </button>
              ),
              { duration: 6000 }
            );
          });
        }

        // Persist auto-unlocked badges server-side so they show on the leaderboards
        // (best-effort, throttled per institute inside the service).
        if (instituteId) {
          const toSync = gamificationData.badges
            .filter((b) => b.unlocked && !b.isAdminAwarded)
            .map((b) => ({
              badgeId: b.id,
              badgeName: b.name,
              badgeIcon: b.icon,
              badgeDescription: b.description,
            }));
          void syncBadgeUnlocks(instituteId, toSync);
        }
      } catch (error) {
        console.error("Failed to compute gamification data:", error);
      }
    };

    refreshGamification();
  }, [
    data,
    weeklyAttendance,
    isLoadingAttendance,
    instituteId,
    studyLibraryData,
    studyLibraryFetchStatus,
    setGamificationData,
    showGamification,
    queryClient,
    t,
  ]);

  const handleJoinSession = async (session: SessionDetails) => {
    if (isInPersonOnly(session)) {
      navigate({ to: "/study-library/live-class" });
      return;
    }
    // Track live session join attempt
    track("Live Session Join Attempted", {
      sessionId: session.session_id,
      sessionTitle: session.title,
      scheduleId: session.schedule_id,
      streamingType: session.session_streaming_service_type,
      meetingDate: session.meeting_date,
      startTime: session.start_time,
    });

    // AI class: its own screen handles every moment (too early, open, over)
    // and marks attendance when the learner is let in.
    if (isAiClassSession(session.link_type)) {
      openAiClass(navigate, session);
      return;
    }

    const now = new Date();
    const sessionDate = new Date(
      `${session.meeting_date}T${session.start_time}`
    );
    const waitingRoomStart = new Date(sessionDate);
    waitingRoomStart.setMinutes(
      waitingRoomStart.getMinutes() - (session.waiting_room_time || 0)
    );

    let convertedSessionDate = sessionDate;
    try {
      if (session.timezone) {
        convertedSessionDate = convertSessionTimeToUserTimezone(
          session.meeting_date,
          session.start_time,
          session.timezone
        );
      }
    } catch (error) {
      console.error("Error converting session time for comparison:", error);
    }

    const isInWaitingRoom =
      now >= waitingRoomStart && now < convertedSessionDate;
    const isInMainSession = now >= convertedSessionDate;
    // PRE_JOINING sessions join the live class directly during the
    // waiting-room window instead of entering the waiting-room screen.
    const isPreJoining =
      session.waiting_room_type === "PRE_JOINING" || isPastedZoomLink(session);

    if (isInWaitingRoom && !isPreJoining) {
      track("Live Session Waiting Room Entered", {
        sessionId: session.session_id,
        sessionTitle: session.title,
      });
      navigate({
        to: "/study-library/live-class/waiting-room",
        search: { sessionId: session.schedule_id },
      });
    } else if (isInMainSession || (isInWaitingRoom && isPreJoining)) {
      try {
        await markAttendance({
          sessionId: session.session_id,
          scheduleId: session.schedule_id,
          userSourceType: "USER",
          userSourceId: "",
          details: "Joined live class directly",
        });

        track("Live Session Joined Successfully", {
          sessionId: session.session_id,
          sessionTitle: session.title,
          streamingType: session.session_streaming_service_type,
          joinMethod:
            session.session_streaming_service_type ===
              SessionStreamingServiceType.EMBED
              ? "embed"
              : "external_link",
        });

        if (isBbbSession(session.link_type)) {
          // BBB: open the personalized join URL (real name + userId). Checked FIRST
          // so BBB never routes to the embed page (which can't resolve a BBB room →
          // "Unsupported session type") or the shared generic meeting_link.
          await openBbbJoinForLearner(session.schedule_id, "VIEWER", { navigate: navigate as any, title: session.title });
        } else if (
          session.session_streaming_service_type ===
          SessionStreamingServiceType.EMBED
        ) {
          navigate({
            to: "/study-library/live-class/embed",
            search: {
              sessionId: session.schedule_id,
              learnerButtonConfig: session.learner_button_config ?? undefined,
            },
          });
        } else {
          await openClassLink(session.meeting_link, openInBrowser);
        }
      } catch (error) {
        console.error("Failed to mark attendance:", error);
        toast.error(t("dashboardPage.toast.attendanceMarkFailed"));

        if (isBbbSession(session.link_type)) {
          // BBB: open the personalized join URL (real name + userId). Checked FIRST
          // so BBB never routes to the embed page (which can't resolve a BBB room →
          // "Unsupported session type") or the shared generic meeting_link.
          await openBbbJoinForLearner(session.schedule_id, "VIEWER", { navigate: navigate as any, title: session.title });
        } else if (
          session.session_streaming_service_type ===
          SessionStreamingServiceType.EMBED
        ) {
          navigate({
            to: "/study-library/live-class/embed",
            search: {
              sessionId: session.schedule_id,
              learnerButtonConfig: session.learner_button_config ?? undefined,
            },
          });
        } else {
          await openClassLink(session.meeting_link, openInBrowser);
        }
      }
    }
  };

  const liveClassSingular = getTerminology(
    ContentTerms.LiveSession,
    SystemTerms.LiveSession
  );
  const liveClassPlural = getTerminologyPlural(
    ContentTerms.LiveSession,
    SystemTerms.LiveSession
  );
  // This week's attended class days out of its class days (the attendance
  // "streak" is gone: the dashboard has one streak, the server's; D9).
  const weekClassDays = (weeklyAttendance?.days ?? []).filter(
    (d) => d.status !== "NO_CLASS"
  ).length;
  const weekPresentDays = (weeklyAttendance?.days ?? []).filter(
    (d) => d.status === "PRESENT"
  ).length;
  // One useful header fact: classes today, else this week's attendance, else none.
  const headerFact =
    classesTodayCount > 0
      ? t("dashboardPage.classesToday", {
          count: classesTodayCount,
          liveClass: (classesTodayCount === 1
            ? liveClassSingular
            : liveClassPlural
          ).toLowerCase(),
        })
      : weekPresentDays > 0
        ? tEngagement("attendanceWeek.summary", {
            present: weekPresentDays,
            count: weekClassDays,
            liveClass: (weekClassDays === 1
              ? liveClassSingular
              : liveClassPlural
            ).toLowerCase(),
          })
        : null;

  const heroProps = {
    userName: username,
    liveSessions: mergedLiveSessions,
    isLoadingLive: isLoadingLiveSessions,
    hasAnyProgress,
    studyLibraryLoaded,
    onJoinSession: handleJoinSession,
  };
  // Play / cleanerPlay heroes carry the streak and the daily-goal ring.
  const playHeroProps = {
    ...heroProps,
    resume: resumeTarget,
    resumeResolving,
    showGamification,
    taskProgress: dailyTaskProgress,
  };

  // ── Curated 2/3 + 1/3 layout ────────────────────────────────────────────────
  // Column assignment is fixed by the redesign; institutes' saved widget
  // orders still sort widgets within their column.

  // `render` is a factory (not a prebuilt element) because the card's internal
  // layout depends on how many cards survive the institute's flags — which is
  // only known once this array has been filtered.
  const statCards: Array<{
    id: StudentDashboardWidgetConfig["id"];
    render: (layout: StatCardLayout) => JSX.Element;
  }> = [
    {
      id: "coursesStat" as const,
      render: (layout: StatCardLayout) => (
        <StatCard
          layout={layout}
          title={getTerminologyPlural(ContentTerms.Course, SystemTerms.Course)}
          count={data?.courses}
          icon={BookOpen}
          onClick={() => {
            track("Dashboard Card Clicked", {
              cardType: "Courses",
              count: data?.courses || 0,
            });
            navigate({ to: "/study-library/courses" });
          }}
          isLoading={isLoading}
          emptyActionLabel={t("dashboardPage.statCard.coursesEmptyAction", {
            courses: getTerminologyPlural(ContentTerms.Course, SystemTerms.Course),
          })}
          className="stat-card-courses [.ui-vibrant_&]:bg-primary-50 [.ui-vibrant_&]:border-primary-100 [.ui-vibrant_&]:border-t-4 [.ui-vibrant_&]:border-t-primary-300"
          iconClassName="[.ui-vibrant_&]:bg-primary-100 [.ui-vibrant_&]:text-primary-500 [.ui-play_&]:bg-white/70 [.ui-play_&]:text-play-info-soft-ink [.ui-play_&]:ring-0"
          cleanerIllustrationSrc={cleanerIconCourses}
          tone="sky"
        />
      ),
    },
    {
      id: "liveClasses" as const,
      render: (layout: StatCardLayout) => (
        <StatCard
          layout={layout}
          title={getTerminologyPlural(
            ContentTerms.LiveSession,
            SystemTerms.LiveSession
          )}
          count={liveSessions?.live_sessions?.length}
          icon={Play}
          onClick={() => navigate({ to: "/study-library/live-class" })}
          isLoading={isLoadingLiveSessions}
          emptyActionLabel={t("dashboardPage.statCard.liveClassesEmptyAction", {
            liveClasses: getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession),
          })}
          className="stat-card-live [.ui-vibrant_&]:bg-primary-50 [.ui-vibrant_&]:border-primary-100 [.ui-vibrant_&]:border-t-4 [.ui-vibrant_&]:border-t-primary-300"
          iconClassName="[.ui-vibrant_&]:bg-primary-100 [.ui-vibrant_&]:text-primary-500 [.ui-play_&]:bg-white/70 [.ui-play_&]:text-play-navy-soft-ink [.ui-play_&]:ring-0"
          cleanerIllustrationSrc={cleanerIconLive}
          tone="coral"
        />
      ),
    },
    {
      id: "evaluationStat" as const,
      render: (layout: StatCardLayout) => (
        <StatCard
          layout={layout}
          title={t("dashboardPage.statCard.assessmentsTitle")}
          count={testAssignedCount}
          icon={Trophy}
          onClick={() => {
            track("Dashboard Card Clicked", {
              cardType: "Evaluations",
              count: testAssignedCount,
            });
            navigate({ to: "/assessment/examination" });
          }}
          isLoading={isLoading}
          emptyActionLabel={t("dashboardPage.statCard.assessmentsEmptyAction")}
          className="stat-card-assessments [.ui-vibrant_&]:bg-primary-50 [.ui-vibrant_&]:border-primary-100 [.ui-vibrant_&]:border-t-4 [.ui-vibrant_&]:border-t-primary-300"
          iconClassName="[.ui-vibrant_&]:bg-primary-100 [.ui-vibrant_&]:text-primary-500 [.ui-play_&]:bg-white/70 [.ui-play_&]:text-play-accent-soft-ink [.ui-play_&]:ring-0"
          cleanerIllustrationSrc={cleanerIconAssessments}
          tone="grape"
        />
      ),
    },
  ]
    .filter((w) => isWidgetVisible(w.id))
    .sort((a, b) => getWidgetOrder(a.id) - getWidgetOrder(b.id));

  // The stats row tracks how many cards actually survived the institute's
  // widget flags. Hard-coding sm:grid-cols-3 left an institute that shows only
  // one stat (e.g. Live Sessions) with a third-width card and two empty
  // columns; a lone card becomes a full-width row instead.
  const statGridColsClass =
    statCards.length >= 3
      ? "sm:grid-cols-3"
      : statCards.length === 2
        ? "sm:grid-cols-2"
        : "sm:grid-cols-1";
  const statCardLayout: StatCardLayout =
    statCards.length === 1 ? "row" : "stack";

  // The rail is "on screen" only when some rail widget is switched on AND one
  // of them actually rendered (most return null on a quiet day). Measured from
  // the DOM below; while it is empty the main column takes the full width.
  const railRef = useRef<HTMLDivElement>(null);
  const [railHasContent, setRailHasContent] = useState(true);

  // Fun: the widgets its home draws as its own cards (one list, in home-widgets.ts).
  const funLeavesOut = (id: string) =>
    isFunTheme && !showForInstitutes([HOLISTIC_INSTITUTE_ID]) && !funHomeKeeps(id);
  const exploreHasStore = !classFirst || storeSiteExists === true;
  const showExploreMemberships =
    exploreHasStore && isWidgetVisible("exploreMemberships") && !funLeavesOut("exploreMemberships");
  const showExploreBooks =
    exploreHasStore && isWidgetVisible("exploreBooks") && !funLeavesOut("exploreBooks");

  // The Fun skin's Today cards: which widgets they stand for, in their saved order.
  const funToday: FunTodayInput = {
    liveSessions: mergedLiveSessions,
    // Class first: the next class is the hero, not a Today card too.
    showClass: isWidgetVisible("upcomingLiveClasses") && !classFirst,
    showGoal: showTodayTasks,
    showRing: showGamification,
    taskProgress: dailyTaskProgress,
    showTests: isWidgetVisible("evaluationStat"),
    testCount: testAssignedCount,
    order: {
      goal: getWidgetOrder("todayTasks"),
      class: getWidgetOrder("upcomingLiveClasses"),
      tests: getWidgetOrder("evaluationStat"),
    },
  };

  // ── Built-in fragments ──────────────────────────────────────────────────────
  // Every existing widget, built once per render. The classic layout below and
  // the home builder (one block per widget) both read this map, so a widget is
  // written once. Skin choices that belong to the widget itself live here; where
  // a widget sits (column, order, the Fun rail) stays with each layout.
  const funHomeTopProps = {
    userName: username,
    liveSessions: mergedLiveSessions,
    hasAnyProgress,
    studyLibraryLoaded,
    onJoinSession: handleJoinSession,
    resume: resumeTarget,
    resumeResolving,
    showGamification,
    taskProgress: dailyTaskProgress,
    dashboardLoading: isLoading,
    dashboardAnswered: Boolean(data),
    onRetry: retryDashboard,
    serverSlides: data?.slides,
    today: funToday,
    classFirst,
  };
  const classFirstNode = classFirst ? (
    <ClassFirstHome
      sessions={mergedLiveSessions}
      sessionsLoading={isLoadingLiveSessions}
      sessionsError={liveSessionsError}
      summary={homeSummary}
      summaryLoading={homeSummaryLoading}
      onJoin={handleJoinSession}
      syllabusOn={syllabusOn}
    />
  ) : null;
  const todayNode = (slot: "main" | "rail") => (
    <TodayModule slot={slot} showGamification={showGamification} keepGoing={keepGoing} />
  );
  // `narrow`: placed in the side column of a builder home (one third of the
  // page from lg), where the default look's cover cards go one to a row.
  const enrolledCoursesNode = (narrow: boolean) => (
    <EnrolledCoursesWidget
      narrow={narrow}
      funServerSlides={isFunTheme ? data?.slides : undefined}
      funHero={
        isFunTheme
          ? {
              hasResume: Boolean(resumeTarget),
              resumeResolving,
              firstRunKnown: studyLibraryLoaded,
              hasAnyProgress,
              dashboardLoading: isLoading,
              dashboardAnswered: Boolean(data),
            }
          : undefined
      }
    />
  );
  // Coaching: the same three figures as the stat cards, with their switches,
  // order, counts and pages.
  const quickFigures: QuickFigure[] = statCards.flatMap(({ id }): QuickFigure[] => {
    switch (id) {
      case "coursesStat":
        return [
          {
            id,
            title: getTerminologyPlural(ContentTerms.Course, SystemTerms.Course),
            route: "/study-library/courses",
            count: data?.courses,
            onOpen: () => {
              track("Dashboard Card Clicked", { cardType: "Courses", count: data?.courses || 0 });
              navigate({ to: "/study-library/courses" });
            },
          },
        ];
      case "liveClasses":
        return [
          {
            id,
            title: getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession),
            route: "/study-library/live-class",
            count: liveSessions?.live_sessions?.length,
            onOpen: () => navigate({ to: "/study-library/live-class" }),
          },
        ];
      case "evaluationStat":
        return [
          {
            id,
            title: t("dashboardPage.statCard.assessmentsTitle"),
            route: "/assessment/examination",
            count: testAssignedCount,
            onOpen: () => {
              track("Dashboard Card Clicked", { cardType: "Evaluations", count: testAssignedCount });
              navigate({ to: "/assessment/examination" });
            },
          },
        ];
      default:
        return [];
    }
  });
  const builtinFragments: Record<BuiltinWidget, ReactNode> = {
    // The Fun hero is drawn inside the main column; its greeting row is placed
    // full width through the header slot (see the layouts).
    HERO: isFunTheme ? (
      <FunHomeTop {...funHomeTopProps} todayBelow={!isLgScreen} headerSlot={funHeaderSlot} />
    ) : isCleanerPlayTheme ? (
      <CleanerPlayDashboardHero {...playHeroProps} />
    ) : isPlayTheme ? (
      <PlayDashboardHero {...playHeroProps} />
    ) : (
      // Passed only here: the play / cleaner-play heroes have no
      // first-run checklist to suppress (they render a greeting band
      // regardless of progress), so the flag has nothing to act on there.
      <DashboardHero
        {...heroProps}
        // An institute that turned Continue Learning off gets no band,
        // and so nothing to hold a slot for. Its settings may still be on
        // their way, and a band that vanishes under a finger is worse
        // than a slot held a moment longer.
        resume={settingsPending ? null : bandTarget}
        resumeResolving={
          bandPossible && (resumeResolving || (settingsPending && Boolean(resumeTarget)))
        }
        coursesBand={coursesBand}
        showGettingStarted={isWidgetVisible("gettingStarted")}
      />
    ),
    PINS: isFunTheme ? <FunPinsCard /> : <DashboardPinsPanel maxPins={3} />,
    // The classic link; Fun draws it as a row through its wrapper (styles/fun/home.css).
    NOTEBOOK_REVIEW: isFunTheme ? (
      <>
        <ReviewQueueLine />
        <FunNotesCard />
      </>
    ) : (
      <>
        <ReviewQueueLine />
        <NotebookReviewLine />
      </>
    ),
    // Knowledge-base study companions. Renders null when the learner has none.
    COMPANIONS: isFunTheme ? <FunCompanionsShelf /> : <StudyCompanionsShelf />,
    TODAY_TASKS: todayNode("main"),
    CONTINUE_LEARNING: (
      <ContinueLearningCard
        data={data}
        onResumeClick={handleResumeClick}
        isLoading={isLoading || stillAskingOtherBatches}
        hasAnyProgress={hasAnyProgress}
        heroOffersResume={Boolean(isPlayTheme || isCleanerPlayTheme || isFunTheme ? resumeTarget : bandTarget)}
        heroSlideId={isFunTheme ? (resumeTarget?.slideId ?? null) : undefined}
      />
    ),
    ENROLLED_COURSES: enrolledCoursesNode(false),
    // Coaching: the figures are tiles of its icon grid, each with its count.
    STATS_ROW: isCoaching ? (
      <CoachingQuickTiles figures={quickFigures} />
    ) : (
      <div
        className={cn(
          "grid grid-cols-1 gap-3 sm:gap-4",
          statGridColsClass,
          // Play skins pair the cards two-up on phones; with a single card
          // there is nothing to pair, so keep it one-up.
          statCards.length > 1 &&
            "max-sm:[.ui-cleaner-play_&]:grid-cols-2 max-sm:[.ui-play_&]:grid-cols-2 max-sm:[.ui-cleaner-play_&]:[&>*:last-child:nth-child(odd)]:col-span-2 max-sm:[.ui-play_&]:[&>*:last-child:nth-child(odd)]:col-span-2 max-sm:corp:grid-cols-2 max-sm:dflt:grid-cols-2 max-sm:corp:[&>*:last-child:nth-child(odd)]:col-span-2 max-sm:dflt:[&>*:last-child:nth-child(odd)]:col-span-2 sm:max-lg:corp:grid-cols-2 sm:max-lg:dflt:grid-cols-2 sm:max-lg:corp:[&>*:last-child:nth-child(odd)]:col-span-2 sm:max-lg:dflt:[&>*:last-child:nth-child(odd)]:col-span-2"
        )}
      >
        {statCards.map((w, i) => (
          // An odd last card takes the whole row on a phone in the play skins;
          // the marker lets the Play tile lie flat there instead of standing
          // tall in a wide box.
          <div
            key={w.id}
            className={cn(
              statCards.length > 1 &&
                statCards.length % 2 === 1 &&
                i === statCards.length - 1 &&
                "play-stat-span"
            )}
          >
            {w.render(statCardLayout)}
          </div>
        ))}
      </div>
    ),
    LEARNING_ANALYTICS: <PastLearningInsights />,
    MY_MEMBERSHIP: <MyMembershipWidget />,
    MY_BOOKS: <MyBooksWidget />,
    MY_ORDERS: <MyOrdersWidget />,
    UPCOMING_LIVE_CLASSES: (
      <UpcomingLiveClassesWidget
        liveSessions={liveSessions?.live_sessions || []}
        upcomingSessions={liveSessions?.upcoming_sessions || []}
        isLoading={isLoadingLiveSessions}
        onJoinSession={handleJoinSession}
      />
    ),
    THIS_WEEK_ATTENDANCE: <AttendanceWidget />,
    MY_MENTORS: <MyMentorsWidget />,
    // Self-hides when the institute has no app link configured, so an
    // institute can leave this on without it ever showing an empty card.
    GET_APP: <GetAppWidget />,
    // Gamification (badges / XP / streak). Play keeps its vibrant play-token
    // widgets; every other skin gets the standard design-token panel.
    GAMIFICATION: isPlayTheme ? (
      // A wrapping row, not a fixed grid: the cards share the width
      // evenly whether two or three of them are on, so a switched-off
      // badge card never leaves an empty third column.
      <div className="flex flex-wrap gap-4 lg:gap-6 [&>*]:min-w-0 [&>*]:flex-1 [&>*]:basis-64">
        <StreakCounterWidget />
        <XpDisplayWidget />
        <AchievementBadgesWidget />
      </div>
    ) : (
      <DashboardGamificationPanel />
    ),
    // General query intake — renders only when the institute enabled the dashboard card.
    RAISE_QUERY: isFunTheme ? <FunQueryRow /> : <RaiseQueryCard />,
    // Explore Memberships / Explore Books — commerce CTAs, hidden for the play
    // (K-12) audience and in reader mode (iOS / reader-mode institutes, Apple
    // 3.1.1). These have their OWN widget flags (exploreMemberships /
    // exploreBooks) rather than riding myMembership / myBooks: an institute
    // that wants the membership widget but not a "go buy more" CTA had no way
    // to say so, and the row rendered its padding even when both buttons were
    // hidden.
    EXPLORE_BUTTONS: !shouldHidePaidPurchaseUI() &&
      (showExploreMemberships || showExploreBooks) && (
        <div className="flex flex-wrap items-center justify-center gap-3 mt-4 pb-12 px-4">
          {showExploreMemberships && (
            <ExploreButton
              fun={isFunTheme}
              onClick={() => {
                sessionStorage.setItem("levelFilter", "rent");
                navigate({ to: "/collections" as never });
              }}
            >
              {t("dashboardPage.exploreMembershipsButton")}
            </ExploreButton>
          )}
          {showExploreBooks && (
            <ExploreButton
              fun={isFunTheme}
              onClick={() => {
                sessionStorage.setItem("levelFilter", "buy");
                navigate({ to: "/collections" as never });
              }}
            >
              {t("dashboardPage.exploreBooksButton")}
            </ExploreButton>
          )}
        </div>
      ),
  };

  // MAIN column (lg:col-span-2): continue learning, stats row, progress
  // insights, custom widget, commerce. Commerce is hidden for the play
  // (K-12) audience.
  const mainColumnWidgets = [
    {
      // Coaching: the next classes open the main column, not the side one.
      id: "upcomingLiveClasses" as const,
      order: Number.MIN_SAFE_INTEGER,
      visible: isCoaching && isWidgetVisible("upcomingLiveClasses") && !classFirst,
      render: builtinFragments.UPCOMING_LIVE_CLASSES,
    },
    {
      // Below lg (or with no rail at all): right under the hero, collapsed.
      id: "todayTasks" as const,
      order: getWidgetOrder("todayTasks"),
      visible: todayMounted && !todayInRail,
      render: builtinFragments.TODAY_TASKS,
    },
    {
      id: "continueLearning" as const,
      order: getWidgetOrder("continueLearning"),
      visible: isWidgetVisible("continueLearning"),
      render: builtinFragments.CONTINUE_LEARNING,
    },
    {
      id: "enrolledCourses" as const,
      order: getWidgetOrder("enrolledCourses"),
      visible: isWidgetVisible("enrolledCourses"),
      render: builtinFragments.ENROLLED_COURSES,
    },
    {
      id: "statsRow" as const,
      order: statCards.length
        ? Math.min(...statCards.map((w) => getWidgetOrder(w.id)))
        : Number.MAX_SAFE_INTEGER,
      // Corporate: the figures lead the page instead (see the classic layout).
      visible: statCards.length > 0 && !isCorporateTheme,
      render: builtinFragments.STATS_ROW,
    },
    {
      id: "learningAnalytics" as const,
      order: getWidgetOrder("learningAnalytics"),
      visible: isWidgetVisible("learningAnalytics"),
      render: builtinFragments.LEARNING_ANALYTICS,
    },
    ...customWidgets.map((customWidget) => ({
      id: customWidget.id,
      order: customWidget.order ?? 0,
      visible: true,
      render: (
        <CustomWidgetCard
          fun={isFunTheme}
          title={customWidget.title || t("dashboardPage.customWidgetFallbackTitle")}
          subTitle={customWidget.subTitle}
          openLabel={t("dashboardPage.openButton")}
          onOpen={
            customWidget.link ? () => openCustomWidgetLink(customWidget.link) : undefined
          }
        />
      ),
    })),
    {
      id: "myMembership" as const,
      order: getWidgetOrder("myMembership"),
      visible: isWidgetVisible("myMembership"),
      render: builtinFragments.MY_MEMBERSHIP,
    },
    {
      id: "myBooks" as const,
      order: getWidgetOrder("myBooks"),
      visible: isWidgetVisible("myBooks"),
      render: builtinFragments.MY_BOOKS,
    },
    {
      id: "myOrders" as const,
      order: getWidgetOrder("myOrders"),
      visible: isWidgetVisible("myOrders"),
      render: builtinFragments.MY_ORDERS,
    },
  ]
    .filter((w) => w.visible && w.render && !funLeavesOut(w.id))
    .sort((a, b) => a.order - b.order);
  // Fun: the companions shelf follows the course tiles (see the main column below).
  const funShelfAfterTiles = isFunTheme && mainColumnWidgets.some((w) => w.id === "enrolledCourses");

  // RAIL column (lg:col-span-1): the configurable rail widgets (Fun adds its
  // Today cards and announcements first).
  const railWidgets = [
    {
      // Fun, lg and up: the Today cards lead the rail (under lg they follow the hero).
      id: "funToday" as const,
      order: Number.MIN_SAFE_INTEGER,
      visible: isFunTheme && isLgScreen && !showForInstitutes([HOLISTIC_INSTITUTE_ID]),
      render: <FunTodayCards {...funToday} variant="rail" />,
    },
    {
      // Fun, lg and up: the announcements follow the Today cards (the classic panel
      // at the top of the page is not drawn in this skin).
      id: "funPins" as const,
      order: Number.MIN_SAFE_INTEGER + 1,
      visible: isFunTheme && isLgScreen && !showForInstitutes([HOLISTIC_INSTITUTE_ID]),
      render: builtinFragments.PINS,
    },
    {
      // lg and up: first in the rail (default order 0.5).
      id: "todayTasks" as const,
      order: getWidgetOrder("todayTasks"),
      visible: todayMounted && todayInRail,
      render: todayNode("rail"),
    },
    {
      id: "upcomingLiveClasses" as const,
      order: getWidgetOrder("upcomingLiveClasses"),
      // Class first: the hero above already shows the next class.
      visible: isWidgetVisible("upcomingLiveClasses") && !classFirst && !isCoaching,
      render: builtinFragments.UPCOMING_LIVE_CLASSES,
    },
    {
      id: "thisWeekAttendance" as const,
      order: getWidgetOrder("thisWeekAttendance"),
      visible: isWidgetVisible("thisWeekAttendance"),
      render: builtinFragments.THIS_WEEK_ATTENDANCE,
    },
    {
      id: "myMentors" as const,
      order: getWidgetOrder("myMentors"),
      visible: isWidgetVisible("myMentors"),
      render: builtinFragments.MY_MENTORS,
    },
    {
      // Syllabus progress (institutes that track a week-by-week syllabus).
      // Not an admin-configured widget: it joins the rail only when the
      // learner actually has a syllabus, so every other institute's layout
      // is untouched.
      id: "syllabusProgress" as const,
      order: getWidgetOrder("myMentors") + 0.5,
      // Class first: the syllabus card sits beside the hero instead.
      visible: syllabusOn && !classFirst,
      render: <SyllabusProgressWidget />,
    },
    {
      // Corporate and the default look: points and streak sit in the side
      // column, above the app links, and not as a row under the whole page.
      id: "gamification" as const,
      order: getWidgetOrder("getApp") - 0.25,
      visible: gamificationInRail && showGamification,
      render: builtinFragments.GAMIFICATION,
    },
    {
      id: "getApp" as const,
      order: getWidgetOrder("getApp"),
      visible: isWidgetVisible("getApp"),
      // Self-hides when the institute has no app link configured.
      render: builtinFragments.GET_APP,
    },
  ]
    .filter((w) => w.visible && !funLeavesOut(w.id))
    .sort((a, b) => a.order - b.order);

  // With every rail widget switched off there is nothing to reserve a third of
  // the page for.
  const hasRail = railWidgets.length > 0;
  const showRail = hasRail && railHasContent;
  // Re-checked whenever a rail widget mounts, loads or empties itself.
  useLayoutEffect(() => {
    const el = railRef.current;
    if (!el) return;
    const check = () => setRailHasContent(Array.from(el.children).some((c) => c.childNodes.length > 0));
    check();
    const observer = new MutationObserver(check);
    observer.observe(el, { childList: true, subtree: true });
    return () => observer.disconnect();
  }, [hasRail]);

  // ── Builder mode: the same fragments, placed by the institute's block list ──
  // Each built-in keeps the gate it has on the classic home (a hidden widget
  // still loads nothing); Fun leave-outs are dropped before this is called.
  const renderBuiltin = (widget: BuiltinWidget, placement: HomePlacement): ReactNode => {
    switch (widget) {
      case "HERO":
        // Fun: the hero carries the Today cards in builder mode (there is no Fun
        // rail beside it), and under lg the announcements follow them.
        return isFunTheme ? (
          <>
            <FunHomeTop {...funHomeTopProps} todayBelow headerSlot={funHeaderSlot} />
            {!isLgScreen && builtinFragments.PINS}
          </>
        ) : (
          builtinFragments.HERO
        );
      case "PINS":
        // Fun under lg: already drawn under the hero.
        return isFunTheme && !isLgScreen && builderBuiltins.has("HERO") ? null : builtinFragments.PINS;
      case "TODAY_TASKS":
        return todayMounted ? todayNode(placement === "RAIL" && isLgScreen ? "rail" : "main") : null;
      case "ENROLLED_COURSES":
        return enrolledCoursesNode(placement === "RAIL" && isLgScreen);
      case "STATS_ROW":
        return statCards.length > 0 ? builtinFragments.STATS_ROW : null;
      case "MY_MEMBERSHIP":
      case "MY_BOOKS":
      case "MY_ORDERS":
        // Commerce widgets stay hidden for Play proper (its K-12 audience).
        // Cleaner Play wears Play's look but keeps them, as it always has.
        return isPlayVivid ? null : builtinFragments[widget];
      case "GAMIFICATION":
        return showGamification ? builtinFragments.GAMIFICATION : null;
      default:
        return builtinFragments[widget];
    }
  };

  const homeSkin = useMemo(
    () => ({ fun: isFunTheme, play: isPlayTheme, cleanerPlay: isCleanerPlayTheme }),
    [isFunTheme, isPlayTheme, isCleanerPlayTheme]
  );
  const homeFeatures = useFeatureAvailability({
    enabled: builderHome !== null,
    blocks: builderHome?.blocks ?? EMPTY_BLOCKS,
    primaryBatchId: batchId,
    hasPlan: rememberedPlan || engagementFeed != null,
  });
  const homeLinkContext: LinkContext = useMemo(
    () => ({
      readerMode: shouldHidePaidPurchaseUI(),
      features: homeFeatures,
      primaryBatchId: batchId,
    }),
    [homeFeatures, batchId]
  );
  const homeFollowDeps: Omit<FollowDeps, "beforeLeave"> = {
    navigate: (opts) => {
      if (opts.href) navigate({ href: opts.href });
      else navigate({ to: opts.to as never, search: opts.search as never, params: opts.params as never });
    },
    openExternal: openInBrowser,
    assign: (url) => window.location.assign(url),
    openDoubts: () => useQueryDialogStore.getState().open("raise"),
    openLiveClass: async (sessionId, inMyBatch) => {
      if (!inMyBatch) {
        navigate({ to: "/register/live-class", search: { sessionId } as never });
        return;
      }
      // The learner's batch has the session: join in the app (decision Q14)
      // once its waiting room is open, else show it in the live-class list.
      const session = mergedLiveSessions.find((sess) => sess.session_id === sessionId);
      if (session && sessionJoinOpen(session)) await handleJoinSession(session);
      else navigate({ to: "/study-library/live-class" });
    },
    removePreference: (key) => Preferences.remove({ key }),
    setSessionItem: (key, value) => sessionStorage.setItem(key, value),
  };

  // The avatar / greeting / date row (default, vibrant, corporate). The play,
  // cleaner-play and Fun heroes carry their own greeting.
  const showHeaderRow =
    !isPlayTheme && !isCleanerPlayTheme && !(isFunTheme && !showForInstitutes([HOLISTIC_INSTITUTE_ID]));
  const headerRow = isCoaching ? (
    <CoachingHomeHeader
      greeting={greetingText}
      fact={showForInstitutes([HOLISTIC_INSTITUTE_ID]) ? t("dashboardPage.yogaGreeting") : headerFact}
      dateText={formatDate(new Date(), { weekday: "long", month: "long", day: "numeric" })}
      isLoading={isLoading}
      showCourse={isWidgetVisible("enrolledCourses")}
    />
  ) : isDefaultLook ? (
    // Default look: the greeting is a hero band and the day's review rows sit
    // inside it. A builder home places those rows itself.
    <DashboardDefaultHero
      initials={userInitials}
      greeting={isLoading ? <Skeleton className="h-8 w-48" /> : <span>{greetingText}</span>}
      fact={
        showForInstitutes([HOLISTIC_INSTITUTE_ID]) ? t("dashboardPage.yogaGreeting") : headerFact
      }
      dateText={formatDate(new Date(), { weekday: "long", month: "long", day: "numeric" })}
    >
      {!builderHome && !showForInstitutes([HOLISTIC_INSTITUTE_ID])
        ? builtinFragments.NOTEBOOK_REVIEW
        : null}
    </DashboardDefaultHero>
  ) : (
    <div
      className={
        phoneLayoutFixed
          ? "flex flex-col gap-2 sm:gap-4 lg:flex-row lg:items-center lg:justify-between"
          : "flex flex-col gap-4 lg:flex-row lg:items-center lg:justify-between"
      }
    >
      <div className="flex items-center space-x-3 corp:space-x-0 rtl:space-x-reverse">
        {/* Corporate drops the letter-avatar: the account avatar already
            sits in the top bar, and a second big initial disc beside the
            greeting is a consumer-app cue. */}
        <Avatar className="h-10 w-10 sm:h-12 sm:w-12 border-2 border-background shadow-sm [.ui-corporate_&]:hidden">
          <AvatarFallback className="bg-primary-100 text-lg font-semibold text-primary-500">
            {userInitials}
          </AvatarFallback>
        </Avatar>
        <div className="min-w-0">
          <h1 className="text-h2 sm:text-h1 tracking-tight text-foreground [.ui-corporate_&]:text-h3 [.ui-corporate_&]:sm:text-h2 [.ui-corporate_&]:font-semibold">
            {isLoading ? (
              <Skeleton className="h-8 w-48" />
            ) : (
              <span>{greetingText}</span>
            )}
          </h1>
          {showForInstitutes([HOLISTIC_INSTITUTE_ID]) ? (
            <p className="mt-1 flex items-center gap-2 text-muted-foreground">
              <Sparkle size={16} className="text-primary" />
              <span>{t("dashboardPage.yogaGreeting")}</span>
            </p>
          ) : headerFact ? (
            <p className="mt-1 text-caption text-muted-foreground">
              {headerFact}
            </p>
          ) : null}
        </div>
      </div>

      <p className="text-caption text-muted-foreground">
        {formatDate(new Date(), {
          weekday: "long",
          month: "long",
          day: "numeric",
        })}
      </p>
    </div>
  );

  return (
    // One task runner for the whole page, mounted ABOVE the Today module so a
    // resize that moves the module between slots never drops an open runner.
    <EngagementTaskHostProvider showGamification={showGamification}>
    <div className={`min-h-screen bg-background relative overflow-hidden w-full dashboard-container smooth-scroll corp:overflow-visible dflt:overflow-visible corp:bg-transparent dflt:bg-transparent${isFunTheme ? " fun-home" : ""}`}>
      <Helmet>
        <title>
          {typeof document !== "undefined" && document.title
            ? document.title
            : t("dashboardPage.pageTitle")}
        </title>
        <meta
          name="description"
          content={t("dashboardPage.metaDescription")}
        />
        <meta
          name="viewport"
          // Builder homes allow pinch zoom (WCAG 1.4.4); the classic home keeps
          // its lock until the owner decides (Q2, see phone-layout.ts).
          content={phoneLayoutFixed ? VIEWPORT_ZOOMABLE : VIEWPORT_LOCKED}
        />
      </Helmet>

      {/* Render T&C Modal if ask_for_tnc is true */}
      {data?.ask_for_tnc && data?.tnc_url && (
        <TncModal
          tncUrl={data.tnc_url}
          prefillName={data.tnc_prefill_name ?? false}
          onAccepted={() => {
            setData(prev => prev ? { ...prev, ask_for_tnc: false } : prev);
          }}
        />
      )}

      {/* "Fees due" pop-up — server decides when (show_popup); waits for the
          T&C modal above (and the dashboard load that decides it) and any
          full-screen announcement overlay. */}
      <FeeDuesPopup blocked={isLoading || Boolean(data?.ask_for_tnc && data?.tnc_url)} />

      {builderHome ? (
        <div
          ref={playBandRef}
          className={`relative z-10 ${pagePaddingClass(true)} mx-auto w-full max-w-7xl corp:p-0 dflt:p-0 animate-in fade-in duration-500${isFunTheme ? " fun-home__inner" : ""}`}
        >
          <LearnerHomeRenderer
            home={builderHome}
            header={
              isFunTheme ? (
                // The Fun greeting row is drawn here by the Fun hero (a portal).
                <div ref={setFunHeaderSlot} className="fun-home__header-slot" />
              ) : showHeaderRow ? (
                headerRow
              ) : null
            }
            notice={
              homePreview ? null : (
                <>
                  <YearReviewCard />
                  <SurveysCard />
                </>
              )
            }
            renderBuiltin={renderBuiltin}
            isLg={isLgScreen}
            isPhone={isPhoneDevice}
            skin={homeSkin}
            linkContext={homeLinkContext}
            followDeps={homeFollowDeps}
            preview={homePreview}
          />
        </div>
      ) : (
      <div
        ref={playBandRef}
        className={
          phoneLayoutFixed
            ? `relative z-10 space-y-3 sm:space-y-4 ${pagePaddingClass(true)} mx-auto w-full max-w-7xl corp:flex dflt:flex corp:flex-col dflt:flex-col corp:gap-5 dflt:gap-5 corp:space-y-0 dflt:space-y-0 corp:p-0 dflt:p-0 corp:sm:space-y-0 dflt:sm:space-y-0 animate-in fade-in duration-500${isFunTheme ? " fun-home__inner" : ""}`
            : `relative z-10 space-y-4 p-3 sm:p-4 lg:p-6 mx-auto w-full max-w-7xl corp:flex dflt:flex corp:flex-col dflt:flex-col corp:gap-5 dflt:gap-5 corp:space-y-0 dflt:space-y-0 corp:p-0 dflt:p-0 animate-in fade-in duration-500${isFunTheme ? " fun-home__inner" : ""}`
        }
      >
        {/* Header — default/vibrant only; the play / cleaner-play / fun hero carries its own greeting */}
        {showHeaderRow && headerRow}

        {!showForInstitutes([HOLISTIC_INSTITUTE_ID]) && (
          <>
            {/* Pinned announcements lead the page on every width. In the rail they
                fell below the whole main column on phones. Fun draws its own. */}
            {!isFunTheme && builtinFragments.PINS}

            {/* Hero — owns the live-class banner and resume / first-run band */}
            {isFunTheme ? (
              <>
                {/* The Fun greeting row goes here, full width; its hero leads the main column. */}
                <div ref={setFunHeaderSlot} className="fun-home__header-slot" />
                {/* Class first: the class / syllabus band runs full width under it. */}
                {classFirstNode}
              </>
            ) : isCorporateTheme && !classFirstNode ? (
              // Corporate: the figures lead; the hero opens the main column below.
              (isCoaching || statCards.length > 0) && builtinFragments.STATS_ROW
            ) : (
              <>
                {isCorporateTheme && (isCoaching || statCards.length > 0) && builtinFragments.STATS_ROW}
                {classFirstNode ?? builtinFragments.HERO}
              </>
            )}

            {!isFunTheme && !isDefaultLook && !(isCorporateTheme && !classFirstNode) && builtinFragments.NOTEBOOK_REVIEW}

            {/* Main 2/3 + 1/3 layout. The rail's third is only reserved when
                the institute actually left rail widgets on — otherwise the
                main column runs full width instead of stranding an empty
                column beside it.

                Widget wrappers are `empty:hidden` because several widgets
                decide at runtime that they have nothing to show and return
                null (no sessions in the next 24h, no memberships, reader-mode
                commerce) — the `w.visible && w.render` filter can't see that,
                since `w.render` is a non-null element either way. The wrapper
                then survived as a zero-height div that still collected a
                space-y margin, leaving a phantom gap. `display: none`
                generates no box at all, so the margin stops applying. */}
            {/* Play: the side column only stands beside the main one when the
                page itself has the room (pw-lg, see usePlayContentBand). A
                1024px window with the side menu open does not, and a third of
                what is left squeezed every card in the rail.
                Default look: for the same reason the side column waits for a
                1280px window (max-xl:dflt:*); under that it follows the main
                column, its cards two across from 1024px. */}
            <div
              className={cn(
                "grid grid-cols-1 gap-4 lg:gap-6 items-start corp:gap-5 dflt:gap-5 corp:lg:gap-5 dflt:lg:gap-5",
                showRail && "lg:grid-cols-3 max-xl:dflt:grid-cols-1 pw-compact:grid-cols-1 pw-md-only:grid-cols-1 pw-lg:grid-cols-3"
              )}
            >
              <div
                className={cn(
                  "space-y-4 lg:space-y-6",
                  // Corporate: a gap, so a block that draws nothing leaves no space.
                  "corp:flex dflt:flex corp:flex-col dflt:flex-col corp:gap-5 dflt:gap-5 corp:space-y-0 dflt:space-y-0 corp:lg:space-y-0 dflt:lg:space-y-0",
                  showRail && "lg:col-span-2 max-xl:dflt:col-span-1 pw-compact:col-span-1 pw-md-only:col-span-1 pw-lg:col-span-2"
                )}
              >
                {isCorporateTheme && !classFirstNode && (
                  <>
                    <div className="empty:hidden">{builtinFragments.HERO}</div>
                    <div className="space-y-2 empty:hidden">{builtinFragments.NOTEBOOK_REVIEW}</div>
                  </>
                )}
                {isFunTheme && (
                  <>
                    {builtinFragments.HERO}
                    {/* Under lg the announcements follow the Today cards. */}
                    {!isLgScreen && builtinFragments.PINS}
                    {/* The classic link, drawn as a Fun row by its wrapper (styles/fun/home.css). */}
                    {builtinFragments.NOTEBOOK_REVIEW}
                  </>
                )}
                {/* One-off charges due (e.g. a bridge class), with Pay. Renders null
                    unless the institute switched the feature on and something is due.
                    Above it the learner's year story, null unless there is one to show; in
                    this wrapper because an empty one of its own would add a gap. */}
                <div className="empty:hidden">
                  <YearReviewCard />
                  <OneOffDuesCard />
                </div>
                {/* Surveys still to be filled. Renders null when there is none. */}
                <div className="empty:hidden">
                  <SurveysCard />
                </div>
                {/* Fee-plan installments overdue or due within 7 days, linking to Fees.
                    Renders null (not even a wrapper) unless the learner has a fee plan
                    with something due, so the page is unchanged for everyone else. */}
                <FeesDueCard />
                {/* Knowledge-base study companions. Renders null when the learner
                    has none, so the layout is unchanged for everyone else. Fun
                    draws the same shelf as its own tiles, after the course tiles
                    when they are on the page, so the courses stay on the first
                    screen of a laptop. */}
                {isFunTheme ? !funShelfAfterTiles && builtinFragments.COMPANIONS : builtinFragments.COMPANIONS}
                {mainColumnWidgets.map((w) => (
                  <Fragment key={w.id}>
                    <div className="empty:hidden">{w.render}</div>
                    {funShelfAfterTiles && w.id === "enrolledCourses" && builtinFragments.COMPANIONS}
                  </Fragment>
                ))}
              </div>

              {hasRail && (
                // Stays mounted while empty (hidden) so a widget that loads
                // something later brings the column back.
                <div
                  ref={railRef}
                  className={cn(
                    "lg:col-span-1",
                    !railHasContent
                      ? "hidden"
                      : isPlayTheme
                        ? // Play spaces the rail with a gap (the 20px its space-y
                          // rule gives every other column), so that under the main
                          // column, with room for two cards, they can pair up.
                          "flex flex-col gap-5 pw-md-only:grid pw-md-only:grid-cols-2 pw-md-only:items-start"
                        : "space-y-4 lg:space-y-6 corp:flex dflt:flex corp:flex-col dflt:flex-col corp:gap-5 dflt:gap-5 corp:space-y-0 dflt:space-y-0 corp:lg:space-y-0 dflt:lg:space-y-0 lg:max-xl:dflt:grid lg:max-xl:dflt:grid-cols-2 lg:max-xl:dflt:items-start"
                  )}
                >
                  {railWidgets.map((w) => (
                    <div key={w.id} className="empty:hidden">
                      {w.render}
                    </div>
                  ))}
                </div>
              )}
            </div>

            {/* Gamification (badges / XP / streak) — bottom of the main flow.
                Play theme keeps its vibrant play-token widgets; every other theme
                gets the standard design-token panel. Both sides sit behind the
                one "gamification" flag so hiding it is skin-independent. */}
            {showGamification && !funLeavesOut("gamification") && !gamificationInRail && builtinFragments.GAMIFICATION}

            {/* General query intake — only when the institute enabled the dashboard card */}
            {builtinFragments.RAISE_QUERY}

            {/* Developer Test Section - Only in development */}
            {process.env.NODE_ENV === "development" && (
              <Card className="border-dashed border-orange-300 bg-orange-50/50">
                <CardContent className="p-card flex items-center gap-4">
                  <div className="p-2 bg-orange-100 rounded-lg text-orange-600">
                    <Bell weight="duotone" size={20} />
                  </div>
                  <div>
                    <h3 className="font-semibold text-orange-900">
                      {t("dashboardPage.devTesting.title")}
                    </h3>
                    <p className="text-sm text-orange-700">
                      {t("dashboardPage.devTesting.description")}
                    </p>
                  </div>
                </CardContent>
              </Card>
            )}

            {/* Explore Buttons Section — commerce CTAs (see the fragment) */}
            {builtinFragments.EXPLORE_BUTTONS}
          </>
        )}

        {showForInstitutes([HOLISTIC_INSTITUTE_ID]) && (
          <div className="space-y-6">
            {/* Institute announcements */}
            <DashboardPinsPanel maxPins={3} />

            <div className="grid grid-cols-1 lg:grid-cols-12 gap-section">
              {/* Hero Section */}
              <div className="lg:col-span-8">
                <Card className="h-full overflow-hidden border-0 shadow-sm relative bg-white">
                  <CardContent className="p-0 relative h-full flex items-center justify-center min-h-72">
                    <img
                      src="/yoga-dashboard.webp"
                      alt={t("dashboardPage.holistic.yogaIllustrationAlt")}
                      className="object-contain max-h-72"
                    />
                  </CardContent>
                </Card>
              </div>

              {/* Attendance Section */}
              <div className="lg:col-span-4 space-y-6">
                <Card>
                  <CardHeader>
                    <CardTitle className="flex items-center justify-between text-base">
                      <div className="flex items-center gap-2">
                        <CheckCircle
                          weight="duotone"
                          size={18}
                          className="text-primary"
                        />
                        <span>{t("dashboardPage.holistic.thisWeekTitle")}</span>
                      </div>
                      {weeklyAttendance?.weekRange && (
                        <span className="text-xs text-muted-foreground font-normal">
                          {weeklyAttendance.weekRange}
                        </span>
                      )}
                    </CardTitle>
                  </CardHeader>
                  <CardContent>
                    <div className="grid grid-cols-7 gap-1">
                      {isLoadingAttendance
                        ? [...Array(7)].map((_, i) => (
                          <div
                            key={i}
                            className="flex flex-col items-center gap-1 p-2 border rounded-md"
                          >
                            <Skeleton className="h-4 w-4 rounded-full" />
                            <Skeleton className="h-3 w-8" />
                          </div>
                        ))
                        : (weeklyAttendance?.days || []).map((dayData) => {
                          let Icon = Hourglass;
                          let colorClass = "text-muted-foreground";

                          switch (dayData.status) {
                            case "PRESENT":
                              Icon = CheckCircle;
                              colorClass = "text-green-500";
                              break;
                            case "ABSENT":
                              Icon = XCircle;
                              colorClass = "text-red-500";
                              break;
                            case "UNMARKED":
                              Icon = MinusCircle;
                              colorClass = "text-gray-400";
                              break;
                            case "PENDING":
                              Icon = Hourglass;
                              colorClass = "text-yellow-500";
                              break;
                            case "NO_CLASS":
                              Icon = Clock;
                              colorClass = "text-muted-foreground";
                              break;
                          }

                          return (
                            <div
                              key={dayData.day}
                              className={cn(
                                "flex flex-col items-center gap-1 p-2 border rounded-md text-center transition-colors",
                                dayData.status === "PENDING" ||
                                  dayData.status === "NO_CLASS"
                                  ? "opacity-60"
                                  : "bg-muted/10"
                              )}
                            >
                              <Icon
                                size={16}
                                className={colorClass}
                                weight="duotone"
                              />
                              <span className="text-caption font-medium text-muted-foreground truncate w-full">
                                {dayData.day}
                              </span>
                            </div>
                          );
                        })}
                    </div>
                  </CardContent>
                </Card>

                <Card>
                  <CardContent className="p-card flex items-center justify-between gap-4">
                    <div className="flex items-center gap-3">
                      <div className="p-2 bg-blue-100 dark:bg-blue-900/30 rounded-lg text-blue-600 dark:text-blue-400">
                        <Users weight="duotone" size={20} />
                      </div>
                      <div>
                        <h3 className="font-semibold text-sm">
                          {t("dashboardPage.holistic.referFriendTitle")}
                        </h3>
                        <p className="text-xs text-muted-foreground">
                          {t("dashboardPage.holistic.referFriendSubtitle")}
                        </p>
                      </div>
                    </div>
                    <Button
                      size="sm"
                      variant="secondary"
                      onClick={() => navigate({ to: "/referral" })}
                    >
                      {t("dashboardPage.holistic.inviteButton")}
                    </Button>
                  </CardContent>
                </Card>
              </div>
            </div>

            {/* Live Classes Section */}
            <Card>
              <CardHeader className="flex flex-row items-center justify-between space-y-0 pb-4">
                <div className="flex items-center gap-3">
                  <div className="p-2 bg-green-100 dark:bg-green-900/30 rounded-lg text-green-600 dark:text-green-400">
                    <VideoCamera size={18} />
                  </div>
                  <div className="space-y-0.5">
                    <CardTitle className="text-base">{t("dashboardPage.holistic.myClassesTitle")}</CardTitle>
                    <CardDescription className="text-xs">
                      {getUserTimezone()}
                    </CardDescription>
                  </div>
                </div>
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() => navigate({ to: "/study-library/live-class" })}
                >
                  {t("liveClasses.viewAll")} <CaretRight size={14} className="ms-1" />
                </Button>
              </CardHeader>
              <CardContent>
                {isLoadingLiveSessions ? (
                  <div className="space-y-3">
                    {[1, 2].map((i) => (
                      <div
                        key={i}
                        className="flex items-center gap-4 p-4 border rounded-lg"
                      >
                        <Skeleton className="h-10 w-10 rounded-lg" />
                        <div className="space-y-2 flex-1">
                          <Skeleton className="h-4 w-1/3" />
                          <Skeleton className="h-3 w-1/4" />
                        </div>
                        <Skeleton className="h-9 w-20" />
                      </div>
                    ))}
                  </div>
                ) : (
                  <div className="space-y-3">
                    {liveSessions?.live_sessions?.map((session, index) => (
                      <div
                        key={`live-${session.session_id}-${index}`}
                        className="flex flex-col sm:flex-row items-start sm:items-center justify-between gap-4 p-4 border rounded-lg bg-green-50/50 dark:bg-green-900/10 border-green-200 dark:border-green-900/50"
                      >
                        <div className="flex items-center gap-3 overflow-hidden">
                          <div className="p-2 bg-green-100 rounded-lg text-green-700">
                            <ClassIcon session={session} size={16} />
                          </div>
                          <div>
                            <h4 className="font-semibold text-sm truncate">
                              {session.title}
                            </h4>
                            <p className="text-xs text-muted-foreground">
                              {formatSessionTimeInUserTimezone(
                                session.meeting_date,
                                session.start_time,
                                session.timezone
                              )}
                            </p>
                          </div>
                        </div>
                        <div className="flex items-center gap-2 w-full sm:w-auto justify-between sm:justify-end">
                          <Badge
                            variant="default"
                            className="bg-green-600 hover:bg-green-700"
                          >
                            {isInPersonOnly(session) ? <ClassNow /> : t("dashboardPage.holistic.liveBadge")}
                          </Badge>
                          {isInPersonOnly(session) ? (
                            <ClassPlaceLine session={session} className="text-caption text-muted-foreground" />
                          ) : (
                            <Button
                              size="sm"
                              onClick={() => handleJoinSession(session)}
                            >
                              {t("dashboardPage.holistic.joinNowButton")}
                            </Button>
                          )}
                        </div>
                      </div>
                    ))}

                    {liveSessions?.upcoming_sessions
                      ?.slice(0, 2)
                      .map((session, index) => (
                        <div
                          key={`upcoming-${session.session_id}-${index}`}
                          className="flex flex-col sm:flex-row items-start sm:items-center justify-between gap-4 p-4 border rounded-lg"
                        >
                          <div className="flex items-center gap-3 overflow-hidden">
                            <div className="p-2 bg-blue-100 rounded-lg text-blue-700">
                              <Calendar weight="duotone" size={16} />
                            </div>
                            <div>
                              <h4 className="font-semibold text-sm truncate">
                                {session.title}
                              </h4>
                              <p className="text-xs text-muted-foreground">
                                {t("dashboardPage.holistic.dateAtTime", {
                                  date: formatDate(
                                    new Date(
                                      `${session.meeting_date}T${session.start_time}`
                                    ),
                                    {
                                      month: "short",
                                      day: "numeric",
                                    }
                                  ),
                                  time: formatSessionTimeInUserTimezone(
                                    session.meeting_date,
                                    session.start_time,
                                    session.timezone
                                  ),
                                })}
                              </p>
                            </div>
                          </div>
                          <Badge
                            variant="secondary"
                            className="bg-blue-100 text-blue-700 border-blue-200"
                          >
                            {t("liveClasses.upcomingBadge")}
                          </Badge>
                        </div>
                      ))}

                    {!liveSessions?.live_sessions?.length &&
                      !liveSessions?.upcoming_sessions?.length && (
                        <div className="text-center py-8">
                          <div className="w-12 h-12 bg-muted rounded-full flex items-center justify-center mx-auto mb-3">
                            <VideoCamera
                              size={20}
                              className="text-muted-foreground"
                            />
                          </div>
                          <h3 className="font-semibold text-sm">
                            {t("dashboardPage.holistic.noLiveClassesScheduled", {
                              liveClasses: getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession).toLowerCase(),
                            })}
                          </h3>
                          <p className="text-xs text-muted-foreground mt-1 mb-4">
                            {t("dashboardPage.holistic.checkBackLater")}
                          </p>
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() =>
                              navigate({ to: "/study-library/live-class" })
                            }
                          >
                            {t("dashboardPage.holistic.viewAllClassesButton")}
                          </Button>
                        </div>
                      )}
                  </div>
                )}
              </CardContent>
            </Card>

            {/* General query intake — only when the institute enabled the dashboard card */}
            <RaiseQueryCard />
          </div>
        )}
      </div>
      )}
    </div>
    </EngagementTaskHostProvider>
  );
}
