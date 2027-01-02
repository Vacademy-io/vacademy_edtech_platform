import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { Brain, CaretRight, Target } from "@phosphor-icons/react";
import { getInstituteId } from "@/constants/helper";
import { cn } from "@/lib/utils";
import {
  fetchChapterMastery,
  fetchDueCardCount,
  reviewQueueEnabled,
  type ChapterMastery,
} from "@/services/review-queue";

const LEVEL_STYLE: Record<ChapterMastery["level"], { bar: string; chip: string }> = {
  STRONG: { bar: "bg-success-500", chip: "bg-success-50 text-success-700" },
  GROWING: { bar: "bg-warning-500", chip: "bg-warning-50 text-warning-700" },
  REVISE: { bar: "bg-danger-500", chip: "bg-danger-50 text-danger-700" },
};

/**
 * "How well you know this course": one row per chapter the learner has answered
 * questions in, from their own answers and reviews, plus a link to review what is
 * due in this course. Renders nothing until the learner has answered something.
 */
export function ChapterMasteryPanel({ courseId }: { courseId: string }) {
  const { t } = useTranslation("notebook");
  const [instituteId, setInstituteId] = useState<string | null>(null);
  const [on, setOn] = useState(false);
  useEffect(() => {
    void reviewQueueEnabled().then((enabled) => {
      setOn(enabled);
      if (enabled) void getInstituteId().then((id) => setInstituteId(id ?? null));
    });
  }, []);
  const mastery = useQuery({
    queryKey: ["review-queue-mastery", courseId],
    enabled: on && !!courseId,
    queryFn: () => fetchChapterMastery(courseId),
    staleTime: 60_000,
  });
  const due = useQuery({
    queryKey: ["review-queue-count", instituteId, courseId],
    enabled: on && !!courseId && !!instituteId,
    queryFn: () => fetchDueCardCount(instituteId as string, courseId),
    staleTime: 60_000,
  });
  const rows = (mastery.data ?? []).filter((r) => r.cards > 0);
  if (!on || rows.length === 0) return null;

  const levelLabel = (level: ChapterMastery["level"]) =>
    level === "STRONG"
      ? t("reviewQueue.levelStrong", "Strong")
      : level === "GROWING"
        ? t("reviewQueue.levelGrowing", "Getting there")
        : t("reviewQueue.levelRevise", "Revise");

  return (
    <section data-dflt-card="" className="mb-4 rounded-xl border border-neutral-200 bg-white p-4 sm:p-5">
      <div className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <Target size={20} weight="duotone" className="text-primary-500" aria-hidden />
          <h2 className="text-subtitle font-semibold text-neutral-900">
            {t("reviewQueue.masteryTitle", "How well you know this course")}
          </h2>
        </div>
        {!!due.data && (
          <Link
            to="/review-queue"
            search={{ courseId }}
            className="inline-flex items-center gap-1.5 rounded-lg bg-primary-500 px-3 py-1.5 text-caption font-semibold text-white transition-opacity hover:opacity-90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500 focus-visible:ring-offset-2"
          >
            <Brain size={16} weight="duotone" aria-hidden />
            {t("reviewQueue.reviewNow", { count: due.data, defaultValue: "Review {{count}} now" })}
            <CaretRight size={12} className="rtl:rotate-180" aria-hidden />
          </Link>
        )}
      </div>
      <ul className="space-y-3">
        {rows.map((r) => {
          const style = LEVEL_STYLE[r.level];
          return (
            <li key={r.chapter_id || "none"} className="space-y-1.5">
              <div className="flex items-center justify-between gap-3">
                <span className="min-w-0 truncate text-body font-medium text-neutral-800">
                  {r.chapter_name || t("reviewQueue.otherChapter", "Other questions")}
                </span>
                <span className={cn("shrink-0 rounded-full px-2 py-0.5 text-caption font-semibold", style.chip)}>
                  {levelLabel(r.level)}
                </span>
              </div>
              <div
                className="h-2 w-full overflow-hidden rounded-full bg-neutral-100"
                role="progressbar"
                aria-valuenow={r.mastery}
                aria-valuemin={0}
                aria-valuemax={100}
                aria-label={r.chapter_name ?? undefined}
              >
                <div
                  className={cn("h-full rounded-full", style.bar)}
                  style={{ width: `${Math.max(4, r.mastery)}%` }} // design-lint-ignore: mastery width (dynamic)
                />
              </div>
              <p className="text-caption text-neutral-500">
                {t("reviewQueue.masteryLine", {
                  defaultValue: "{{accuracy}}% right across {{cards}} questions",
                  accuracy: r.accuracy,
                  cards: r.cards,
                })}
                {r.due > 0 &&
                  ` · ${t("reviewQueue.dueLine", { defaultValue: "{{due}} due", due: r.due })}`}
              </p>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
