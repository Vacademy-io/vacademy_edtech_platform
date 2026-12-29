import type { ReactNode } from "react";
import { useTranslation } from "react-i18next";
import { useNavigate } from "@tanstack/react-router";
import { ArrowRight, CaretDown, Check } from "@phosphor-icons/react";
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { getTerminology, getTerminologyPlural } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { getLatestResume, useResumeScope } from "@/services/resume-thread";
import type { EnrolledCourse } from "@/services/enrolled-courses";
import { cn } from "@/lib/utils";
import { useHomeCourses, useOpenCourse } from "./use-home-courses";

/** The course the header names: the one last studied on this device, else the list's first. */
export function headerCourse(
  courses: readonly EnrolledCourse[],
  latestCourseId: string | null | undefined,
): EnrolledCourse | null {
  return courses.find((course) => course.id === latestCourseId) ?? courses[0] ?? null;
}

/** The band runs to the edges of a phone or tablet, under the bar it continues. */
const BAND =
  "coach-band -mx-4 -mt-4 px-4 pb-5 pt-2 sm:-mx-6 sm:px-6 lg:mx-0 lg:mt-0 lg:rounded-xl lg:px-7 lg:py-6";

const GHOST =
  "rounded bg-white/15 motion-safe:animate-pulse";

/**
 * Coaching home, the top of the page: the learner's course by name on a dark
 * band in the institute's colour, with their other courses one tap away.
 */
export function CoachingHomeHeader({
  greeting,
  fact,
  dateText,
  isLoading,
  showCourse,
}: {
  greeting: string;
  /** The line of facts the other looks print under the greeting. */
  fact?: ReactNode;
  dateText: string;
  isLoading: boolean;
  /** The institute shows the learner's courses on the home. */
  showCourse: boolean;
}) {
  const { t } = useTranslation("coaching");
  const navigate = useNavigate();
  const { courses, isLoading: coursesLoading } = useHomeCourses(showCourse);
  const openCourse = useOpenCourse();
  const latest = getLatestResume(useResumeScope());
  const course = headerCourse(courses, latest?.courseId);
  const courseTerm = getTerminology(ContentTerms.Course, SystemTerms.Course);
  const coursesTerm = getTerminologyPlural(ContentTerms.Course, SystemTerms.Course);

  if (showCourse && (coursesLoading || isLoading)) {
    return (
      <header className={BAND} aria-busy="true">
        <div className={cn(GHOST, "h-4 w-40")} />
        <div className={cn(GHOST, "mt-4 h-7 w-3/4 max-w-md")} />
        <div className={cn(GHOST, "mt-4 h-2 w-full max-w-sm")} />
      </header>
    );
  }

  if (!course) {
    return (
      <header className={cn(BAND, "flex flex-col gap-1")}>
        <h1 className="break-words text-h2 font-semibold leading-tight">{greeting}</h1>
        <p className="text-caption text-white/75">{fact || dateText}</p>
      </header>
    );
  }

  const several = courses.length > 1;
  const meta = [course.levelName, course.sessionName].filter(Boolean).join(" · ");
  const name = (
    <span className="line-clamp-2 min-w-0 break-words text-start text-h2 font-semibold leading-tight">
      {course.name}
    </span>
  );

  return (
    <header className={BAND}>
      <div className="flex items-baseline justify-between gap-3">
        <h1 className="min-w-0 truncate text-body font-normal text-white/85">{greeting}</h1>
        <p className="shrink-0 text-caption text-white/70 max-sm:hidden">{dateText}</p>
      </div>
      <div className="mt-3 flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
        <div className="min-w-0 flex-1">
          <p className="text-caption text-white/70">{t("home.yourCourse", { course: courseTerm })}</p>
          {several ? (
            <DropdownMenu>
              <DropdownMenuTrigger
                aria-label={t("home.chooseCourse", { course: course.name, courses: coursesTerm })}
                className="group mt-0.5 flex max-w-full items-center gap-2 rounded-md text-white focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-white"
              >
                {name}
                <CaretDown
                  size={18}
                  weight="fill"
                  className="shrink-0 transition-transform group-data-[state=open]:rotate-180"
                />
              </DropdownMenuTrigger>
              <DropdownMenuContent align="start" className="max-h-80 w-80 max-w-full overflow-y-auto">
                {courses.map((item) => (
                  <DropdownMenuItem
                    key={item.packageSessionId || item.id}
                    onSelect={() => openCourse(item)}
                    className="flex min-h-11 items-center gap-3"
                  >
                    <span className="min-w-0 flex-1">
                      <span className="line-clamp-2 break-words text-sm font-medium text-foreground">{item.name}</span>
                      {(item.levelName || item.sessionName) && (
                        <span className="block truncate text-xs text-muted-foreground">
                          {[item.levelName, item.sessionName].filter(Boolean).join(" · ")}
                        </span>
                      )}
                    </span>
                    <span className="shrink-0 text-xs tabular-nums text-muted-foreground">{item.percentComplete}%</span>
                    {item === course && <Check size={16} weight="bold" className="shrink-0 text-coach-ink" />}
                  </DropdownMenuItem>
                ))}
                <DropdownMenuSeparator />
                <DropdownMenuItem
                  onSelect={() => navigate({ to: "/study-library/courses" })}
                  className="min-h-11 font-medium text-coach-ink"
                >
                  {t("home.allCourses", { courses: coursesTerm })}
                </DropdownMenuItem>
              </DropdownMenuContent>
            </DropdownMenu>
          ) : (
            <p className="mt-0.5 text-white">{name}</p>
          )}
          <div className="mt-3 flex max-w-sm items-center gap-3">
            <span className="h-1.5 flex-1 overflow-hidden rounded-full bg-coach-header-raised">
              <span
                className="block h-full rounded-full bg-coach-header-accent"
                style={{ width: `${course.percentComplete}%` }} // design-lint-ignore: progress percentage
              />
            </span>
            <span className="text-caption tabular-nums text-white/85">
              {t("home.percentDone", { percent: course.percentComplete })}
            </span>
          </div>
          {meta && <p className="mt-1.5 truncate text-caption text-white/70">{meta}</p>}
        </div>
        <button
          type="button"
          onClick={() => openCourse(course)}
          className="inline-flex h-11 shrink-0 items-center justify-center gap-2 rounded-lg bg-white px-5 text-sm font-semibold text-neutral-900 transition-colors hover:bg-white/90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-white focus-visible:ring-offset-2 focus-visible:ring-offset-coach-header"
        >
          {t("home.openCourse", { course: courseTerm })}
          <ArrowRight size={16} weight="bold" className="rtl:-scale-x-100" />
        </button>
      </div>
    </header>
  );
}
