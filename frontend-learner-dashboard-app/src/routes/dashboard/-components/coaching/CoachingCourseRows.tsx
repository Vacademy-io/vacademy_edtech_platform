import { useTranslation } from "react-i18next";
import { CaretRight, CheckCircle, Play } from "@phosphor-icons/react";
import type { EnrolledCourse } from "@/services/enrolled-courses";
import { monogram } from "@/components/design-system/coaching/coaching-code";
import { CoachMeter, CoachMonogram, COACH_ROW, COACH_ROW_BUTTON } from "@/components/design-system/coaching/parts";

/**
 * Coaching: the learner's courses as outlined rows, initials on the left and
 * progress on the right. A tap opens the course; a course with a lesson left
 * open on this device also offers that lesson.
 */
export function CoachingCourseRows({
  title,
  courses,
  canResume,
  onOpen,
  onResume,
  onViewAll,
  viewAllLabel,
}: {
  title: string;
  courses: EnrolledCourse[];
  canResume: (course: EnrolledCourse) => boolean;
  onOpen: (course: EnrolledCourse) => void;
  onResume: (course: EnrolledCourse) => void;
  onViewAll?: () => void;
  viewAllLabel: string;
}) {
  const { t } = useTranslation("dashboard");
  return (
    <CoachingCoursesFrame title={title} onViewAll={onViewAll} viewAllLabel={viewAllLabel}>
      <ul className="flex flex-col gap-3">
        {courses.map((course) => {
          const done = course.state === "COMPLETED";
          const meta = [course.levelName, course.sessionName].filter(Boolean).join(" · ");
          return (
            <li key={course.packageSessionId || course.id} className={COACH_ROW}>
              <button
                type="button"
                onClick={() => onOpen(course)}
                aria-label={t("enrolledCourses.cardAria", {
                  course: course.name,
                  percent: course.percentComplete,
                  action: t("enrolledCourses.viewDetails"),
                })}
                className={COACH_ROW_BUTTON}
              />
              <CoachMonogram>{monogram(course.name)}</CoachMonogram>
              <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                <span className="line-clamp-2 break-words text-base font-medium leading-snug text-foreground">
                  {course.name}
                </span>
                {meta && <span className="truncate text-caption text-muted-foreground">{meta}</span>}
                {canResume(course) && (
                  <button
                    type="button"
                    onClick={() => onResume(course)}
                    aria-label={t("enrolledCourses.ctaAria", {
                      action: t("enrolledCourses.cta.continue"),
                      course: course.name,
                    })}
                    className="relative -ms-1 inline-flex min-h-8 items-center gap-1.5 self-start rounded-md px-1 text-caption font-semibold text-coach-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
                  >
                    <Play size={12} weight="fill" aria-hidden className="rtl:-scale-x-100" />
                    {t("enrolledCourses.cta.continue")}
                  </button>
                )}
              </span>
              {done ? (
                <CheckCircle size={22} weight="fill" aria-hidden className="shrink-0 text-success-600" />
              ) : (
                <CoachMeter percent={course.percentComplete} />
              )}
              <CaretRight size={18} aria-hidden className="shrink-0 text-muted-foreground rtl:-scale-x-100" />
            </li>
          );
        })}
      </ul>
    </CoachingCoursesFrame>
  );
}

/** The heading over the rows (also over their loading shapes and the empty state). */
export function CoachingCoursesFrame({
  title,
  onViewAll,
  viewAllLabel,
  children,
}: {
  title: string;
  onViewAll?: () => void;
  viewAllLabel: string;
  children: React.ReactNode;
}) {
  return (
    <section aria-label={title} className="flex flex-col gap-3">
      <header className="flex items-center justify-between gap-3">
        <h2 className="text-title font-semibold text-foreground">{title}</h2>
        {onViewAll && (
          <button
            type="button"
            onClick={onViewAll}
            className="inline-flex min-h-8 items-center gap-1 rounded-md px-1 text-caption font-semibold text-coach-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring"
          >
            {viewAllLabel}
          </button>
        )}
      </header>
      {children}
    </section>
  );
}
