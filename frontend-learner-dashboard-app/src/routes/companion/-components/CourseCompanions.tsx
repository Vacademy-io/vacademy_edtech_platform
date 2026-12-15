import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Sparkle } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { listCourseCompanions } from "@/services/kb-companion-api";
import { CompanionShelfCard } from "@/routes/dashboard/-components/StudyCompanionsShelf";
import { companionKeys } from "./companion-utils";

/**
 * The learner's study companions for one course, on that course's page. The server returns
 * only companions this learner may open, so a course without one, or a learner without
 * access, renders nothing.
 */
export function CourseCompanions({ courseId }: { courseId: string }) {
  const { t } = useTranslation("kbCompanion");
  const { data } = useQuery({
    queryKey: companionKeys.course(courseId),
    enabled: !!courseId,
    queryFn: () => listCourseCompanions(courseId),
    staleTime: 60_000,
    retry: false,
  });
  const companions = data ?? [];
  if (companions.length === 0) return null;

  return (
    <section aria-labelledby="course-companions-heading" className="mb-4 space-y-3">
      <div className="flex items-center gap-2">
        <Sparkle className="size-5 text-primary-500" weight="fill" aria-hidden />
        <h2 id="course-companions-heading" className="text-subtitle font-semibold text-neutral-900">
          {t("course.title")}
        </h2>
      </div>
      <div className={cn("grid grid-cols-1 gap-3", companions.length > 1 && "sm:grid-cols-2")}>
        {companions.map((companion) => (
          <CompanionShelfCard key={companion.id} companion={companion} single />
        ))}
      </div>
    </section>
  );
}
