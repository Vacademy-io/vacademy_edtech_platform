import { useTranslation } from "react-i18next";
import { usePastLearningInsights } from "../-hooks/usePastLearningInsights";
import { LineChartComponent } from "./LineChartComponent";
import { StudentProgressTable } from "./StudentProgressTable";
import { useEffect, useState } from "react";
import { getStoredDetails } from "@/routes/assessment/examination/-utils.ts/useFetchAssessment";
import { UserActivityArray } from "../-types/dashboard-data-types";
import { formatTimeFromMillis } from "@/helpers/formatTimeFromMiliseconds";
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from "@/components/ui/card";
import { Clock, Target, Medal, TrendUp, ChartBarHorizontal, Table } from "@phosphor-icons/react";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { getTerminology } from "@/components/common/layout-container/sidebar/utils";
import { cn } from "@/lib/utils";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { useCleanerPlayTheme } from "@/hooks/use-cleaner-play-theme";
import type { PlayTone } from "@/components/design-system/play/tones";
import iconProgress from "@/assets/cleaner-play/icon-progress.webp";

// Enhanced Loading Skeleton
const AnalyticsLoadingSkeleton = () => (
  <div
    className={cn(
      "space-y-6",
      "cp-card [.ui-cleaner-play_&]:p-4",
      "[.ui-play_&]:rounded-play-card [.ui-play_&]:border [.ui-play_&]:border-play-line [.ui-play_&]:bg-white [.ui-play_&]:p-4 [.ui-play_&]:shadow-play-card"
    )}
  >
    {/* Header Skeleton */}
    <div className="border rounded-lg p-5 flex flex-col sm:flex-row justify-between gap-4">
      <div className="flex items-center gap-4">
        <div className="w-10 h-10 bg-muted rounded-md animate-pulse" />
        <div className="space-y-2">
          <div className="w-48 h-5 bg-muted rounded animate-pulse" />
          <div className="w-32 h-4 bg-muted rounded animate-pulse" />
        </div>
      </div>
      <div className="w-24 h-8 bg-muted rounded animate-pulse" />
    </div>

    {/* Chart Skeleton */}
    <div className="border rounded-lg p-5 space-y-4">
      <div className="w-40 h-6 bg-muted rounded animate-pulse" />
      <div className="w-full h-64 bg-muted rounded-lg animate-pulse" />
    </div>

    {/* Table Skeleton */}
    <div className="border rounded-lg space-y-4 p-5">
      <div className="w-48 h-6 bg-muted rounded animate-pulse" />
      <div className="space-y-3">
        {[1, 2, 3].map((i) => (
          <div key={i} className="flex justify-between">
            <div className="w-20 h-4 bg-muted rounded animate-pulse" />
            <div className="w-20 h-4 bg-muted rounded animate-pulse" />
            <div className="w-20 h-4 bg-muted rounded animate-pulse" />
          </div>
        ))}
      </div>
    </div>
  </div>
);

// Compact inline stat
const InlineStat = ({
  label,
  value,
  icon: Icon,
}: {
  label: string;
  value: string;
  icon: React.ComponentType<{ size?: number | string; className?: string }>;
}) => (
  <div className="flex items-center gap-2 corp:gap-1.5 dflt:gap-1.5">
    <div className="p-1.5 rounded-lg bg-primary/10 text-primary corp:bg-transparent dflt:bg-transparent corp:p-0 dflt:p-0 corp:text-muted-foreground dflt:text-muted-foreground">
      <Icon size={14} />
    </div>
    <div>
      <span className="text-sm font-bold corp:tabular-nums dflt:tabular-nums">{value}</span>
      <span className="text-xs text-muted-foreground ms-1">{label}</span>
    </div>
  </div>
);

const PlayInlineStat = ({
  label,
  value,
  icon: Icon,
  tone,
}: {
  label: string;
  value: string;
  icon: React.ComponentType<{ size?: number | string; className?: string }>;
  /** Play proper only: the hue of this figure (see play/tones.ts). */
  tone: PlayTone;
}) => (
  <div
    data-tone={tone}
    className="flex min-w-0 items-center gap-2 rounded-play-card-sm bg-play-brand-soft px-2.5 py-2 vivid:bg-play-tone-soft vivid:shadow-play-lip-tone-sm"
  >
    {/* No room for the icon in three chips across a phone's width (which is
        also what a tablet has left beside the side menu, hence the pw band,
        see usePlayContentBand): the figure and its label get the width. */}
    <div className="hidden h-7 w-7 shrink-0 items-center justify-center rounded-full bg-white text-play-brand-ink vivid:bg-play-tone vivid:text-play-tone-fg pw-md:flex">
      <Icon size={14} />
    </div>
    <div className="min-w-0 leading-tight">
      <span className="block truncate text-caption font-black tabular-nums text-play-ink">{value}</span>
      <span className="block truncate text-3xs font-bold text-play-ink/60 vivid:text-play-tone-ink">{label}</span>
    </div>
  </div>
);

const CleanerInlineStat = ({
  label,
  value,
  icon: Icon,
}: {
  label: string;
  value: string;
  icon: React.ComponentType<{ size?: number | string; className?: string }>;
}) => (
  <div className="flex items-center gap-2">
    <div className="flex h-7 w-7 items-center justify-center rounded-full bg-cp-sage-tint text-cp-sage">
      <Icon size={14} />
    </div>
    <div>
      <span className="cp-heading text-caption">{value}</span>
      <span className="cp-muted ms-1 text-3xs">{label}</span>
    </div>
  </div>
);

export const PastLearningInsights = () => {
  const { t } = useTranslation("dashboard");
  const isPlay = usePlayTheme();
  const isCleanerPlay = useCleanerPlayTheme();
  const { mutate: pastLearningInsights, isPending } = usePastLearningInsights();
  const [userActivity, setUserActivity] = useState<UserActivityArray>([]);
  const [avgTimeSpent, setAvgTimeSpent] = useState<string>("0");
  const [totalSessions, setTotalSessions] = useState<number>(0);
  const [streakDays, setStreakDays] = useState<number>(0);
  const [activeView, setActiveView] = useState<"chart" | "table">("chart");
  const [loadError, setLoadError] = useState(false);

  // Honesty gate: with zero recorded activity the header zero-stats are noise.
  const hasActivity = userActivity.some((day) => day.time_spent_by_user_millis > 0);

  const fetchUserActivity = async () => {
    setLoadError(false);
    const { student } = await getStoredDetails();
    pastLearningInsights(
      {
        user_id: student.user_id,
        start_date: new Date(
          new Date().setDate(new Date().getDate() - 6)
        ).toISOString(),
        end_date: new Date().toISOString(),
      },
      {
        onSuccess: (data) => {
          setUserActivity(data);

            if (data.length > 0) {
              // Calculate average time spent
              const totalMillis = data.reduce(
                (acc, curr) => acc + curr.time_spent_by_user_millis,
                0
              );
              const avgMillis = totalMillis / data.length;
              setAvgTimeSpent(formatTimeFromMillis(avgMillis));

              // Calculate total sessions
              const sessions = data.filter(
                (day) => day.time_spent_by_user_millis > 0
              ).length;
              setTotalSessions(sessions);

              // Calculate streak (consecutive days with activity)
              let streak = 0;
              const sortedData = [...data].sort(
                (a, b) =>
                  new Date(b.activity_date).getTime() -
                  new Date(a.activity_date).getTime()
              );
              for (const day of sortedData) {
                if (day.time_spent_by_user_millis > 0) {
                  streak++;
                } else {
                  break;
                }
              }
              setStreakDays(streak);
            }
        },
        onError: (error) => {
          console.error(error);
          setLoadError(true);
        },
      }
    );
  };

  useEffect(() => {
    fetchUserActivity();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  if (isPending) return <AnalyticsLoadingSkeleton />;

  // Shared inner content for every skin branch: a recoverable error state,
  // else the chart/table toggle (LineChartComponent handles the truly-empty
  // case itself).
  const insightsContent = loadError ? (
    <div className="flex flex-col items-center gap-stack rounded-lg border border-border bg-muted/40 p-6 text-center">
      <p className="text-sm font-medium text-muted-foreground">
        {t("learningInsights.loadError")}
      </p>
      <button
        type="button"
        onClick={fetchUserActivity}
        className="rounded-full bg-primary px-4 py-1.5 text-caption font-semibold text-primary-foreground focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary/40"
      >
        {t("learningInsights.tryAgain")}
      </button>
    </div>
  ) : activeView === "chart" || !hasActivity ? (
    <LineChartComponent userActivity={userActivity} />
  ) : (
    <StudentProgressTable userActivity={userActivity} />
  );

  if (isPlay) {
    return (
      // Play proper: the chart stays on white so its lines read; the colour
      // is on the header band, the card's edge and lip (the institute's
      // colour) and on the three figures, one hue each.
      <div
        data-tone="brand"
        className="animate-fade-in-up overflow-hidden rounded-play-card border border-play-line bg-white shadow-play-card vivid:border-play-tone-line vivid:shadow-play-lip-tone"
      >
        {/* Title and the chart / table switch share one line; the three
            figures sit under them as chips, so nothing wraps mid-header. */}
        <div className="flex items-center justify-between gap-3 border-b border-play-line p-4 vivid:border-play-tone-line vivid:bg-play-tone-soft sm:px-5">
          <div className="flex min-w-0 items-center gap-3">
            <span className="flex size-11 shrink-0 items-center justify-center rounded-play-card-sm bg-play-accent-soft vivid:bg-white vivid:shadow-play-lip-tone-sm">
              <img
                src={iconProgress}
                alt=""
                aria-hidden="true"
                className="size-8 object-contain"
              />
            </span>
            <div className="min-w-0">
              <p className="text-body font-black uppercase tracking-wide text-play-ink vivid:text-play-tone-ink">{t("learningInsights.title")}</p>
              <p className="text-caption font-bold text-play-ink/60 vivid:text-play-tone-ink">
                {t("learningInsights.subtitle", { batch: getTerminology(ContentTerms.Batch, SystemTerms.Batch).toLowerCase() })}
              </p>
            </div>
          </div>

          {/* Nothing to switch between until there is some activity. */}
          {hasActivity && (
            <div className="flex shrink-0 items-center gap-0.5 rounded-full bg-play-brand-soft p-1 vivid:bg-white">
              <button
                onClick={(e) => { e.stopPropagation(); setActiveView("chart"); }}
                className={cn(
                  "rounded-full p-1.5 transition-all",
                  activeView === "chart"
                    ? "bg-white text-play-brand-ink shadow-sm vivid:bg-play-tone vivid:text-play-tone-fg"
                    : "text-play-ink/50 vivid:text-play-tone-ink"
                )}
                title={t("learningInsights.chartViewTitle")}
              >
                <ChartBarHorizontal size={16} />
              </button>
              <button
                onClick={(e) => { e.stopPropagation(); setActiveView("table"); }}
                className={cn(
                  "rounded-full p-1.5 transition-all",
                  activeView === "table"
                    ? "bg-white text-play-brand-ink shadow-sm vivid:bg-play-tone vivid:text-play-tone-fg"
                    : "text-play-ink/50 vivid:text-play-tone-ink"
                )}
                title={t("learningInsights.tableViewTitle")}
              >
                <Table size={16} />
              </button>
            </div>
          )}
        </div>

        <div className="space-y-4 p-4 sm:p-5">
          {hasActivity && (
            <div className="grid grid-cols-3 gap-2 sm:gap-3">
              <PlayInlineStat tone="sky" label={t("learningInsights.avgLabel")} value={avgTimeSpent} icon={Clock} />
              <PlayInlineStat tone="grape" label={t("learningInsights.sessionsLabel")} value={totalSessions.toString()} icon={Target} />
              <PlayInlineStat tone="tangerine" label={t("learningInsights.streakLabel", { count: streakDays })} value={streakDays.toString()} icon={Medal} />
            </div>
          )}
          {insightsContent}
        </div>
      </div>
    );
  }

  if (isCleanerPlay) {
    return (
      <div className="cp-card animate-fade-in-up overflow-hidden">
        <div className="flex flex-col gap-stack border-b border-cp-border p-4 sm:flex-row sm:items-center sm:justify-between">
          <div className="flex items-center gap-3">
            <img
              src={iconProgress}
              alt=""
              aria-hidden="true"
              className="h-11 w-11 object-contain"
            />
            <div>
              <p className="cp-heading text-body">{t("learningInsights.title")}</p>
              <p className="cp-muted text-caption">
                {t("learningInsights.subtitle", { batch: getTerminology(ContentTerms.Batch, SystemTerms.Batch).toLowerCase() })}
              </p>
            </div>
          </div>

          <div className="flex items-center gap-3 flex-wrap">
            {hasActivity && (
              <>
                <CleanerInlineStat label={t("learningInsights.avgLabel")} value={avgTimeSpent} icon={Clock} />
                <CleanerInlineStat label={t("learningInsights.sessionsLabel")} value={totalSessions.toString()} icon={Target} />
                <CleanerInlineStat label={t("learningInsights.streakLabel", { count: streakDays })} value={streakDays.toString()} icon={Medal} />
              </>
            )}

            {/* Nothing to switch between until there is some activity. */}
            {hasActivity && (
            <div className="flex items-center gap-0.5 rounded-full bg-cp-bg-deep p-0.5">
              <button
                onClick={(e) => { e.stopPropagation(); setActiveView("chart"); }}
                className={cn(
                  "rounded-full p-1.5 transition-all",
                  activeView === "chart" ? "bg-cp-surface text-cp-ink shadow-sm" : "cp-muted"
                )}
                title={t("learningInsights.chartViewTitle")}
              >
                <ChartBarHorizontal size={14} />
              </button>
              <button
                onClick={(e) => { e.stopPropagation(); setActiveView("table"); }}
                className={cn(
                  "rounded-full p-1.5 transition-all",
                  activeView === "table" ? "bg-cp-surface text-cp-ink shadow-sm" : "cp-muted"
                )}
                title={t("learningInsights.tableViewTitle")}
              >
                <Table size={14} />
              </button>
            </div>
            )}
          </div>
        </div>

        <div className="p-4">
          {insightsContent}
        </div>
      </div>
    );
  }

  return (
    <div className="animate-fade-in-up">
      <Card className={cn(
        "shadow-none relative overflow-hidden",
        // Vibrant: white card with a tenant-primary top rail (no fixed hues)
        "[.ui-vibrant_&]:border-t-4 [.ui-vibrant_&]:border-t-primary-300",
        "[.ui-vibrant_&]:shadow-sm"
      )}>
        {/* Header: title + inline stats + view toggle */}
        <CardHeader className="px-5 py-3 border-b corp:min-h-14 dflt:min-h-14 corp:justify-center dflt:justify-center">
          <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-stack">
            <div className="flex items-center gap-3">
              <div className="p-2 rounded-lg bg-primary/10 text-primary corp:hidden">
                <TrendUp size={18} />
              </div>
              <div>
                <CardTitle className="text-sm font-semibold corp:text-base">{t("learningInsights.title")}</CardTitle>
                <CardDescription className="text-xs">{t("learningInsights.subtitle", { batch: getTerminology(ContentTerms.Batch, SystemTerms.Batch).toLowerCase() })}</CardDescription>
              </div>
            </div>

            <div className="flex items-center gap-3 flex-wrap corp:gap-x-4 dflt:gap-x-4">
              {/* Inline stats: only shown once there is real activity (no wall of zeros) */}
              {hasActivity && (
                <>
                  <InlineStat label={t("learningInsights.avgLabel")} value={avgTimeSpent} icon={Clock} />
                  <InlineStat label={t("learningInsights.sessionsLabel")} value={totalSessions.toString()} icon={Target} />
                  <InlineStat label={t("learningInsights.streakLabel", { count: streakDays })} value={streakDays.toString()} icon={Medal} />
                </>
              )}

              {/* View toggle */}
              {/* Nothing to switch between until there is some activity. */}
              {hasActivity && (
              <div className="flex items-center bg-muted/50 rounded-lg p-0.5">
                <button
                  onClick={(e) => { e.stopPropagation(); setActiveView("chart"); }}
                  className={cn(
                    "p-1.5 rounded-md transition-all",
                    activeView === "chart"
                      ? "bg-background shadow-sm text-foreground"
                      : "text-muted-foreground hover:text-foreground"
                  )}
                  title={t("learningInsights.chartViewTitle")}
                >
                  <ChartBarHorizontal size={14} />
                </button>
                <button
                  onClick={(e) => { e.stopPropagation(); setActiveView("table"); }}
                  className={cn(
                    "p-1.5 rounded-md transition-all",
                    activeView === "table"
                      ? "bg-background shadow-sm text-foreground"
                      : "text-muted-foreground hover:text-foreground"
                  )}
                  title={t("learningInsights.tableViewTitle")}
                >
                  <Table size={14} />
                </button>
              </div>
              )}
            </div>
          </div>
        </CardHeader>

        {/* Content: chart or table based on toggle */}
        <CardContent className="p-card">
          {insightsContent}
        </CardContent>
      </Card>
    </div>
  );
};

