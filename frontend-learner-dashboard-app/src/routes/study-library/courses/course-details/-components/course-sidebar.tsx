import { Suspense } from "react";
import {
  FileText,
  PresentationChart,
  Folder,
  ChalkboardTeacher,
  TrendUp,
} from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { cn } from "@/lib/utils";
import { Steps } from "@phosphor-icons/react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import {
  getTerminology,
  getTerminologyPlural,
} from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, RoleTerms, SystemTerms } from "@/types/naming-settings";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import { CourseDetailsRatingsComponent } from "./course-details-ratings-page";
import {
  formatTotalCourseDuration,
  SlideCountEntry,
  getBackendCourseDuration,
} from "@/utils/courseTime";
import { ProgressBar } from "@/components/ui/custom-progress-bar";

interface LevelOption {
  _id: string;
  value: string;
  label: string;
}

interface SlideCount {
  source_type: string;
  slide_count: number;
  display_name: string;
}

interface ModuleStats {
  totalModules: number;
  totalChapters: number;
}

interface EnrolledSession {
  id: string;
  session: {
    id: string;
    session_name: string;
    status: string;
    start_date: string;
  };
  level: {
    id: string;
    level_name: string;
    duration_in_days: number | null;
    thumbnail_id: string | null;
  };
  start_time: string | null;
  status: string;
  package_dto: {
    id: string;
    package_name: string;
    thumbnail_id?: string | null;
  };
}

interface CourseSidebarProps {
  hasRightSidebar: boolean;
  levelOptions: LevelOption[];
  selectedLevel: string;
  slideCountQuery: {
    isLoading: boolean;
    error: unknown;
    data?: Array<{
      slide_count: number;
      total_read_time_minutes: number | null;
      source_type: string;
    }>;
  };
  overviewVisible: boolean;
  /** When true, hide the "Author" row in the Course Overview card. */
  hideAuthorName?: boolean;
  /** When true, hide the Course Overview card; the Enroll button still shows. */
  hideOverviewCard?: boolean;
  /** When true, hide the Course Progress card. */
  hideProgressCard?: boolean;
  processedSlideCounts: SlideCount[];
  moduleStats: ModuleStats;
  currentSubjects: unknown[];
  courseStructure: number;
  instructorsCount: number;
  selectedTab: string;
  selectedSession: string;
  enrolledSessions: EnrolledSession[];
  courseId: string;
  primaryInstructorName?: string;
  backendReadTimeMinutes?: number;
  paymentType?: string | null;
  packageSessionIdForCurrentLevel?: string | null;
  /**
   * Whether certificates are switched on for this batch, resolved server-side
   * from Certificate Settings. When false the certificate messaging is hidden
   * entirely — promising a certificate that will never be issued is worse than
   * saying nothing.
   */
  certificatesEnabled?: boolean;
  /**
   * How the certificate is earned. Anything but PROGRESS involves test marks, so
   * "generated upon completion" would be untrue - a different note is shown.
   */
  certificateCriteriaMode?: "PROGRESS" | "SCORE" | "PROGRESS_AND_SCORE";
  percentageCompleted?: number;
  onEnrollmentClick: () => void;
  onRatingsLoadingChange: (loading: boolean) => void;
  /**
   * Fun skin: leave out an overview row that has nothing to say (no author, a
   * blank level, no course time) instead of drawing "—", and the card when no
   * row is left. Other skins keep every row as before.
   */
  hideEmptyRows?: boolean;
}

export const CourseSidebar = ({
  hasRightSidebar,
  levelOptions,
  selectedLevel,
  slideCountQuery,
  overviewVisible,
  hideAuthorName = false,
  hideOverviewCard = false,
  hideProgressCard = false,
  processedSlideCounts,
  moduleStats,
  currentSubjects,
  courseStructure,
  instructorsCount,
  selectedTab,
  selectedSession,
  enrolledSessions,
  courseId,
  primaryInstructorName,
  backendReadTimeMinutes,
  packageSessionIdForCurrentLevel,
  percentageCompleted,
  certificatesEnabled,
  certificateCriteriaMode = "PROGRESS",
  onEnrollmentClick,
  onRatingsLoadingChange,
  hideEmptyRows = false,
}: CourseSidebarProps) => {
  const { t } = useTranslation("courseDetailsA");
  const { t: tCertificate } = useTranslation("certificateRequirements");
  const teacher = getTerminology(RoleTerms.Teacher, SystemTerms.Teacher);
  const capitalizeFirst = (text: string): string => text;

  const safeEnrolledSessions = enrolledSessions || [];
  // Enrolled in THIS course at all (any batch/level) — an Enroll CTA is
  // meaningless for an already-enrolled learner, so it must never render.
  const isEnrolledInCourse = safeEnrolledSessions.some(
    (enrolledSession) => enrolledSession.package_dto.id === courseId,
  );
  const isAlreadyEnrolled = safeEnrolledSessions.some((enrolledSession) => {
    // Original trio match — works when session/level resolve to real UUIDs.
    if (
      enrolledSession.package_dto.id === courseId &&
      enrolledSession.session.id === selectedSession &&
      enrolledSession.level.id === selectedLevel
    ) {
      return true;
    }
    // Additive: match by package_session_id (unique batch key). Covers cases
    // where the enrollment record carries empty/DEFAULT session/level ids
    // (e.g. backend PROGRESS results for courses with placeholder sessions).
    return (
      !!packageSessionIdForCurrentLevel &&
      enrolledSession.id === packageSessionIdForCurrentLevel
    );
  });

  // Compute total duration
  const totalDuration = (() => {
    if (
      typeof backendReadTimeMinutes === "number" &&
      !Number.isNaN(backendReadTimeMinutes) &&
      backendReadTimeMinutes > 0
    ) {
      return getBackendCourseDuration(backendReadTimeMinutes);
    }

    const raw = (slideCountQuery as unknown as { data?: SlideCountEntry[] })
      ?.data;
    if (raw && Array.isArray(raw)) {
      const totalMinutesFromSlides = raw.reduce((sum, entry) => {
        if (typeof entry.total_read_time_minutes === "number") {
          return sum + entry.total_read_time_minutes;
        }
        return sum;
      }, 0);

      if (totalMinutesFromSlides > 0) {
        return formatTotalCourseDuration(raw);
      }
    }

    const mapped: SlideCountEntry[] = (processedSlideCounts || []).map((c) => ({
      slide_count: c.slide_count,
      total_read_time_minutes: null,
      source_type: c.source_type,
    }));
    return formatTotalCourseDuration(mapped);
  })();

  const displayAuthorName = (() => {
    if (
      primaryInstructorName &&
      String(primaryInstructorName).trim().length > 0
    ) {
      return primaryInstructorName;
    }
    if (instructorsCount > 0) {
      return t("sidebar.unknownInstructor", { teacher });
    }
    return undefined;
  })();

  // Action Button — hidden entirely for learners already enrolled in this
  // course, and in reader mode (iOS / reader-mode institutes, Apple 3.1.1).
  // Kept outside the Overview card so hiding that card never hides enrolling.
  const showEnrollCta =
    selectedTab === "ALL" &&
    !!selectedSession &&
    !!selectedLevel &&
    !isEnrolledInCourse &&
    !isAlreadyEnrolled &&
    !shouldHidePaidPurchaseUI();
  const enrollCta = (
    <div className="pt-2">
      <Button
        className={cn(
          "w-full font-semibold",
          // Vibrant — default Button already renders the tenant-primary CTA
          "[.ui-vibrant_&]:shadow-md",
          // Play Styles — solid, bold, Duolingo-style
          "[.ui-play_&]:bg-play-brand [.ui-play_&]:hover:bg-play-brand [.ui-play_&]:text-play-brand-fg [.ui-play_&]:font-black [.ui-play_&]:uppercase [.ui-play_&]:tracking-wide",
          "[.ui-play_&]:rounded-play-btn [.ui-play_&]:shadow-play-4d-brand [.ui-play_&]:hover:shadow-play-4d-brand [.ui-play_&]:active:translate-y-0.5 [.ui-play_&]:active:shadow-none",
        )}
        onClick={onEnrollmentClick}
      >
        {t("sidebar.enrollNow")}
      </Button>
    </div>
  );

  // Which overview rows have something to say (only consulted with hideEmptyRows).
  const levelLabel =
    levelOptions.find((option) => option.value === selectedLevel)?.label ?? "";
  const showAuthorRow =
    !hideAuthorName && (!hideEmptyRows || !!displayAuthorName);
  const showLevelRow =
    levelOptions.length > 0 &&
    !!selectedLevel &&
    levelLabel !== "default" &&
    (!hideEmptyRows || levelLabel.trim() !== "");
  const showTimeRow =
    !hideEmptyRows ||
    (!slideCountQuery.error &&
      (slideCountQuery.isLoading ||
        (!!totalDuration && totalDuration !== "0m")));
  const statsRows = hideEmptyRows
    ? [
        (courseStructure >= 4 || moduleStats.totalModules > 1) &&
          moduleStats.totalModules > 0,
        (courseStructure >= 3 || moduleStats.totalChapters > 1) &&
          moduleStats.totalChapters > 0,
        courseStructure === 5 && currentSubjects.length > 0,
        instructorsCount > 0,
      ].some(Boolean)
    : true;
  const overviewHasRows =
    !hideEmptyRows ||
    showAuthorRow ||
    showLevelRow ||
    showTimeRow ||
    (overviewVisible && statsRows);

  if (!hasRightSidebar) return null;

  return (
    <div className="space-y-3 pb-3">
      {/* Course Overview Card */}
      {!hideOverviewCard && (overviewHasRows || showEnrollCta) && (
        <Card
          className={cn(
            "animate-fade-in-up transition-all duration-300 hover:shadow-md border-border/60 corp:hover:shadow-xs dflt:hover:shadow-xs",
            // Play Styles — the one white card
            "[.ui-play_&]:rounded-play-card [.ui-play_&]:border [.ui-play_&]:border-play-line",
            "[.ui-play_&]:bg-white [.ui-play_&]:text-play-ink [.ui-play_&]:shadow-play-card [.ui-play_&]:hover:shadow-play-card",
          )}
        >
          <CardHeader
            className={cn(
              "p-3 pb-2 border-b bg-muted/40 corp:bg-transparent dflt:bg-transparent corp:px-4 dflt:px-4 corp:py-3 dflt:py-3",
              "[.ui-play_&]:border-play-line [.ui-play_&]:bg-transparent [.ui-play_&]:px-4 [.ui-play_&]:pt-4 [.ui-play_&]:pb-3",
            )}
          >
            <div className="flex items-center space-x-2 corp:space-x-0 dflt:space-x-0 [.ui-play_&]:space-x-2.5">
              <div className="p-1 bg-primary/10 rounded-md corp:hidden [.ui-play_&]:rounded-lg [.ui-play_&]:bg-play-brand-soft [.ui-play_&]:p-1.5">
                <Steps
                  size={14}
                  className="text-primary [.ui-play_&]:text-play-brand-ink"
                  weight="duotone"
                />
              </div>
              <CardTitle className="text-sm font-bold corp:text-base [.ui-play_&]:text-body [.ui-play_&]:font-black [.ui-play_&]:uppercase [.ui-play_&]:tracking-wide [.ui-play_&]:text-play-ink">
                {t("sidebar.overview", {
                  course: (() => {
                    const term = getTerminology(
                      ContentTerms.Course,
                      SystemTerms.Course,
                    ).toLocaleLowerCase();
                    return term.charAt(0).toUpperCase() + term.slice(1);
                  })(),
                })}
              </CardTitle>
            </div>
          </CardHeader>
          <CardContent className="p-3 pt-2.5 space-y-2.5 corp:px-4 dflt:px-4 corp:pb-4 dflt:pb-4 corp:pt-3 dflt:pt-3 [.ui-play_&]:px-4 [.ui-play_&]:pb-4 [.ui-play_&]:pt-3 [.ui-play_&]:[&_[data-orientation=horizontal]]:bg-play-line">
            {/* Author Name */}
            {showAuthorRow && (
              <>
                <div className="flex items-center justify-between text-sm">
                  <span className="text-muted-foreground font-medium">{t("sidebar.author")}</span>
                  <span className="font-semibold">{displayAuthorName || "—"}</span>
                </div>

                {(!hideEmptyRows || showLevelRow || showTimeRow) && <Separator />}
              </>
            )}

            {/* Level Badge */}
            {showLevelRow && (
                <>
                  <div className="flex items-center justify-between text-sm">
                    <span className="text-muted-foreground font-medium flex items-center gap-1.5 corp:capitalize dflt:capitalize [.ui-play_&]:capitalize">
                      <Steps size={14} className="text-muted-foreground" />
                      {capitalizeFirst(
                        getTerminology(
                          ContentTerms.Level,
                          SystemTerms.Level,
                        ).toLocaleLowerCase(),
                      )}
                    </span>
                    <span className="px-2 py-0.5 bg-primary/10 text-primary text-xs font-semibold rounded-md corp:bg-muted dflt:bg-muted corp:font-medium corp:text-foreground dflt:text-foreground [.ui-play_&]:rounded-full [.ui-play_&]:bg-play-brand-soft [.ui-play_&]:px-2.5 [.ui-play_&]:font-bold [.ui-play_&]:text-play-brand-ink">
                      {capitalizeFirst(
                        levelOptions.find(
                          (option) => option.value === selectedLevel,
                        )?.label || "",
                      )}
                    </span>
                  </div>
                  {(!hideEmptyRows || showTimeRow) && <Separator />}
                </>
              )}

            {/* Course Time */}
            {!showTimeRow ? null : slideCountQuery.isLoading ? (
              <div className="flex justify-between items-center animate-pulse">
                <div className="h-4 w-20 bg-muted rounded"></div>
                <div className="h-4 w-12 bg-muted rounded"></div>
              </div>
            ) : !slideCountQuery.error ? (
              <div className="flex items-center justify-between text-sm">
                <span className="text-muted-foreground font-medium">
                  {t("sidebar.courseTime", {
                    course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                  })}
                </span>
                <span className="font-semibold">{totalDuration}</span>
              </div>
            ) : null}

            {/* Module Stats */}
            {overviewVisible && (
              <div className="space-y-3 pt-2">
                {/* A course below the depth that shows modules/chapters still
                    has one seeded "DEFAULT" row at each hidden level holding its
                    slides, so counting those told the learner about a hierarchy
                    they can't see ("Modules 1, Chapters 1" on a flat course).
                    Only that single placeholder is suppressed — a course that
                    genuinely has several keeps its count. */}
                {(courseStructure >= 4 || moduleStats.totalModules > 1) &&
                  moduleStats.totalModules > 0 && (
                  <div className="flex items-center justify-between text-sm group/item">
                    <div className="flex items-center gap-2 text-muted-foreground group-hover/item:text-foreground transition-colors corp:capitalize dflt:capitalize [.ui-play_&]:font-medium [.ui-play_&]:capitalize">
                      <FileText
                        size={16}
                        className="text-blue-500 corp:text-muted-foreground dflt:text-muted-foreground"
                        weight="duotone"
                      />
                      <span>
                        {capitalizeFirst(
                          getTerminology(
                            ContentTerms.Modules,
                            SystemTerms.Modules,
                          ).toLocaleLowerCase(),
                        )}
                      </span>
                    </div>
                    <span className="font-semibold">
                      {moduleStats.totalModules}
                    </span>
                  </div>
                )}
                {(courseStructure >= 3 || moduleStats.totalChapters > 1) &&
                  moduleStats.totalChapters > 0 && (
                  <div className="flex items-center justify-between text-sm group/item">
                    <div className="flex items-center gap-2 text-muted-foreground group-hover/item:text-foreground transition-colors corp:capitalize dflt:capitalize [.ui-play_&]:font-medium [.ui-play_&]:capitalize">
                      <PresentationChart
                        size={16}
                        className="text-green-500 corp:text-muted-foreground dflt:text-muted-foreground"
                        weight="duotone"
                      />
                      <span>
                        {capitalizeFirst(
                          getTerminology(
                            ContentTerms.Chapters,
                            SystemTerms.Chapters,
                          ).toLocaleLowerCase(),
                        )}
                      </span>
                    </div>
                    <span className="font-semibold">
                      {moduleStats.totalChapters}
                    </span>
                  </div>
                )}
                {courseStructure === 5 && currentSubjects.length > 0 && (
                  <div className="flex items-center justify-between text-sm group/item">
                    <div className="flex items-center gap-2 text-muted-foreground group-hover/item:text-foreground transition-colors corp:capitalize dflt:capitalize [.ui-play_&]:font-medium [.ui-play_&]:capitalize">
                      <Folder
                        size={16}
                        className="text-purple-500 corp:text-muted-foreground dflt:text-muted-foreground"
                        weight="duotone"
                      />
                      <span>
                        {capitalizeFirst(
                          getTerminology(
                            ContentTerms.Subjects,
                            SystemTerms.Subjects,
                          ).toLocaleLowerCase(),
                        )}
                      </span>
                    </div>
                    <span className="font-semibold">
                      {currentSubjects.length}
                    </span>
                  </div>
                )}
                {instructorsCount > 0 && (
                  <div className="flex items-center justify-between text-sm group/item">
                    <div className="flex items-center gap-2 text-muted-foreground group-hover/item:text-foreground transition-colors corp:capitalize dflt:capitalize [.ui-play_&]:font-medium [.ui-play_&]:capitalize">
                      <ChalkboardTeacher
                        size={16}
                        className="text-orange-500 corp:text-muted-foreground dflt:text-muted-foreground"
                        weight="duotone"
                      />
                      <span>
                        {getTerminologyPlural(
                          RoleTerms.Teacher,
                          SystemTerms.Teacher,
                        )}
                      </span>
                    </div>
                    <span className="font-semibold">{instructorsCount}</span>
                  </div>
                )}
              </div>
            )}

            {showEnrollCta && enrollCta}
          </CardContent>
        </Card>
      )}
      {hideOverviewCard && showEnrollCta && enrollCta}

      {/* Course Progress Card */}
      {!hideProgressCard &&
        selectedTab === "PROGRESS" &&
        typeof percentageCompleted === "number" && (
          <Card
            className={cn(
              "animate-fade-in-up border-border/60 hover:shadow-md transition-all corp:hover:shadow-xs dflt:hover:shadow-xs",
              // Vibrant — white card with a top-rail: success once complete
              // (status), tenant primary while in progress
              "[.ui-vibrant_&]:border-t-4",
              percentageCompleted === 100
                ? "[.ui-vibrant_&]:border-t-success-400"
                : "[.ui-vibrant_&]:border-t-primary-300",
              "[.ui-vibrant_&]:shadow-md",
              // Play Styles — quiet white rail card (one rail language)
              "[.ui-play_&]:rounded-play-card [.ui-play_&]:border [.ui-play_&]:border-play-line",
              "[.ui-play_&]:bg-white [.ui-play_&]:text-play-ink [.ui-play_&]:shadow-play-card [.ui-play_&]:hover:shadow-play-card",
            )}
          >
            <CardHeader
              className={cn(
                "p-3 pb-2 border-b bg-muted/40 corp:bg-transparent dflt:bg-transparent corp:px-4 dflt:px-4 corp:py-3 dflt:py-3",
                // Play Styles
                "[.ui-play_&]:border-play-line [.ui-play_&]:bg-transparent [.ui-play_&]:px-4 [.ui-play_&]:pt-4 [.ui-play_&]:pb-3",
              )}
            >
              <div className="flex items-center space-x-2 corp:space-x-0 dflt:space-x-0 [.ui-play_&]:space-x-2.5">
                <div
                  className={cn(
                    "p-1 bg-green-100 dark:bg-green-900/30 rounded-md corp:hidden",
                    // Vibrant — semantic success chip (progress status)
                    "[.ui-vibrant_&]:bg-success-100",
                    // Play Styles — neutral chip, success icon (progress role)
                    "[.ui-play_&]:rounded-lg [.ui-play_&]:bg-play-brand-soft [.ui-play_&]:p-1.5",
                  )}
                >
                  <TrendUp
                    size={14}
                    className={cn(
                      "text-green-600 dark:text-green-400",
                      "[.ui-play_&]:text-play-brand-ink",
                    )}
                    weight="duotone"
                  />
                </div>
                <CardTitle
                  className={cn(
                    "text-base font-bold",
                    "[.ui-play_&]:text-body [.ui-play_&]:font-black [.ui-play_&]:uppercase [.ui-play_&]:tracking-wide [.ui-play_&]:text-play-ink",
                  )}
                >
                  {t("sidebar.courseProgress", {
                    course: getTerminology(ContentTerms.Course, SystemTerms.Course),
                  })}
                </CardTitle>
              </div>
            </CardHeader>
            <CardContent className="p-3 pt-2.5 space-y-2.5 corp:px-4 dflt:px-4 corp:pb-4 dflt:pb-4 corp:pt-3 dflt:pt-3 [.ui-play_&]:px-4 [.ui-play_&]:pb-4 [.ui-play_&]:pt-3">
              <div className="space-y-2">
                <div className="flex items-center justify-between text-sm">
                  <span
                    className={cn(
                      "font-medium text-muted-foreground",
                      "[.ui-play_&]:text-play-muted-deep [.ui-play_&]:font-bold",
                    )}
                  >
                    {t("sidebar.completion")}
                  </span>
                  <span
                    className={cn(
                      "font-bold text-green-600 dark:text-green-400",
                      // Play — completion % is the big number of this card
                      "[.ui-play_&]:text-display-sm [.ui-play_&]:tabular-nums [.ui-play_&]:text-play-ink",
                    )}
                  >
                    {Math.min(percentageCompleted, 100).toFixed(0)}%
                  </span>
                </div>
                <ProgressBar
                  value={Math.min(percentageCompleted, 100)}
                  className={cn(
                    "h-2.5",
                    // Play — success fill on neutral surface track
                    "[.ui-play_&]:h-3 [.ui-play_&]:rounded-full [.ui-play_&]:border-transparent [.ui-play_&]:bg-play-brand-tint",
                    "[.ui-play_&]:[&>div]:bg-play-brand",
                  )}
                />
              </div>
              {certificatesEnabled && (
                <div
                  className={cn(
                    "p-2 bg-amber-50 dark:bg-amber-900/10 rounded-md border border-amber-200 dark:border-amber-800",
                    // Play — quiet highlight chip
                    "[.ui-play_&]:bg-play-gold-soft [.ui-play_&]:border-transparent [.ui-play_&]:rounded-play-card-sm",
                  )}
                >
                  <p
                    className={cn(
                      "text-xs text-amber-700 dark:text-amber-400 font-medium text-center",
                      "[.ui-play_&]:text-play-ink [.ui-play_&]:font-bold",
                    )}
                  >
                    {certificateCriteriaMode === "PROGRESS"
                      ? t("sidebar.certificateOnCompletion")
                      : tCertificate(`sidebarNote.${certificateCriteriaMode}`)}
                  </p>
                </div>
              )}
            </CardContent>
          </Card>
        )}

      {/* Ratings & Reviews */}
      {packageSessionIdForCurrentLevel && (
        <div className="animate-fade-in-up" style={{ animationDelay: "0.2s" }}>
          <Suspense fallback={<Skeleton className="h-40 w-full rounded-lg" />}>
            <CourseDetailsRatingsComponent
              packageSessionId={packageSessionIdForCurrentLevel}
              onLoadingChange={onRatingsLoadingChange}
            />
          </Suspense>
        </div>
      )}
    </div>
  );
};
