import type { TFunction } from "i18next";
import { useTranslation } from "react-i18next";
import { useNavigate } from "@tanstack/react-router";
import { CaretRight } from "@phosphor-icons/react";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import type { SessionDetails } from "@/routes/study-library/live-class/-types/types";
import { formatSessionTimeInUserTimezone } from "@/utils/timezone";
import { ClassIcon, ClassNow, ClassPlaceLine } from "@/components/common/live-class/ClassPlaceLine";
import { isInPersonOnly } from "@/lib/live-class/class-place";
import { getTerminology, getTerminologyPlural } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";

/** As many rows as the other looks list; the button below opens the rest. */
const MAX_UPCOMING = 4;

/** Coaching: the next day's classes as rows on the page, with the schedule one button away. */
export function CoachingUpcomingClasses({
  live,
  upcoming,
  isLoading,
  onJoin,
  relativeTime,
}: {
  live: SessionDetails[];
  upcoming: SessionDetails[];
  isLoading: boolean;
  onJoin: (session: SessionDetails) => void;
  relativeTime: (session: SessionDetails, t: TFunction<"dashboard">) => string;
}) {
  const { t } = useTranslation("coaching");
  const { t: tDashboard } = useTranslation("dashboard");
  const navigate = useNavigate();
  const goToSchedule = () => navigate({ to: "/study-library/live-class" });
  const classTerm = getTerminology(ContentTerms.LiveSession, SystemTerms.LiveSession);
  const title = tDashboard("liveClasses.title", {
    liveClasses: getTerminologyPlural(ContentTerms.LiveSession, SystemTerms.LiveSession),
  });

  if (isLoading) {
    return (
      <section aria-busy="true" className="flex flex-col gap-3">
        <Skeleton className="h-6 w-48" />
        <div className="flex items-center gap-3 rounded-xl border border-border p-3">
          <Skeleton className="size-14 rounded-xl" />
          <div className="flex-1 space-y-2">
            <Skeleton className="h-4 w-1/3" />
            <Skeleton className="h-4 w-2/3" />
          </div>
        </div>
      </section>
    );
  }
  if (live.length + upcoming.length === 0) return null;

  const row = (session: SessionDetails, isLive: boolean, index: number) => {
    const joinable = isLive && !isInPersonOnly(session);
    const subject = (session.subject ?? "").trim();
    const when = isLive ? null : relativeTime(session, tDashboard);
    return (
      <li
        key={`${isLive ? "live" : "next"}-${session.session_id}-${index}`}
        data-coach-tone={isLive ? "coral" : "blue"}
        className="relative flex items-center gap-3 rounded-xl border border-border bg-card p-3 transition-colors hover:border-coach-ink"
      >
        {/* The whole row opens the class list; Join sits above it. */}
        <button
          type="button"
          onClick={goToSchedule}
          aria-label={session.title || classTerm}
          className="absolute inset-0 rounded-xl focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
        />
        <span className="flex size-14 shrink-0 items-center justify-center rounded-xl bg-coach-tone-soft text-coach-tone">
          <ClassIcon session={session} size={26} />
        </span>
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
          <span className="flex flex-wrap items-baseline gap-x-2 text-sm font-semibold text-foreground">
            {isLive ? (
              <span className="inline-flex items-center gap-1.5 text-danger-600">
                <span aria-hidden className="size-2 rounded-full bg-danger-500 motion-safe:animate-pulse" />
                {isInPersonOnly(session) ? <ClassNow /> : tDashboard("liveClasses.liveNowBadge")}
              </span>
            ) : (
              <span className="tabular-nums">
                {formatSessionTimeInUserTimezone(session.meeting_date, session.start_time, session.timezone)}
              </span>
            )}
            {when && <span className="text-caption font-normal text-muted-foreground">{when}</span>}
          </span>
          <span className="truncate text-caption text-muted-foreground">
            {classTerm}
            {subject && (
              <>
                {" · "}
                <bdi>{subject}</bdi>
              </>
            )}
          </span>
          <span className="line-clamp-2 break-words text-sm text-foreground">{session.title}</span>
          <ClassPlaceLine session={session} iconSize={12} className="relative text-xs text-muted-foreground" />
        </span>
        {joinable ? (
          <Button size="sm" onClick={() => onJoin(session)} className="relative shrink-0">
            {tDashboard("liveClasses.join")}
          </Button>
        ) : (
          <CaretRight size={18} aria-hidden className="shrink-0 text-muted-foreground rtl:-scale-x-100" />
        )}
      </li>
    );
  };

  return (
    <section aria-label={title} className="flex flex-col gap-3">
      <h2 className="text-title font-semibold text-foreground">
        {title}{" "}
        <span className="font-normal tabular-nums text-muted-foreground">({live.length + upcoming.length})</span>
      </h2>
      <ul className="flex flex-col gap-3">
        {live.map((session, i) => row(session, true, i))}
        {upcoming.slice(0, MAX_UPCOMING).map((session, i) => row(session, false, i))}
      </ul>
      <button
        type="button"
        onClick={goToSchedule}
        className="flex h-11 w-full items-center justify-center rounded-lg border border-coach-ink bg-card px-4 text-sm font-semibold text-coach-ink transition-colors hover:bg-coach-soft focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
      >
        {t("home.viewSchedule")}
      </button>
    </section>
  );
}
