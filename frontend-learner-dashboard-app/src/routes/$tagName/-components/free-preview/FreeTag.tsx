import React from "react";
import { useTranslation } from "react-i18next";
import { Play } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import type { FreeLesson } from "./free-preview-api";

/** The small pieces the course page shows before any lesson is opened. */

export const FreeTag: React.FC<{ className?: string }> = ({ className }) => {
  const { t } = useTranslation("coursePlayerB");
  return (
    <span className={cn("inline-flex shrink-0 items-center gap-1 rounded-full bg-success-50 px-2 py-0.5 text-xs font-semibold text-success-700", className)}>
      <Play size={10} weight="fill" aria-hidden />
      {t("freePreview.tag", "Free")}
    </span>
  );
};

type T = ReturnType<typeof useTranslation>["t"];

/** "First 10 minutes free", "First 10 of 84 pages free", or "" when the whole lesson is free. */
export const freeLessonLimitText = (t: T, lesson: FreeLesson): string => {
  const limit = lesson.limit_value;
  if (!limit) return "";
  if (lesson.kind === "VIDEO") {
    if (lesson.duration_millis && limit * 60_000 >= lesson.duration_millis) return "";
    return t("freePreview.firstMinutes", { count: limit, defaultValue: "First {{count}} minutes free" });
  }
  if (lesson.kind === "PDF") {
    if (lesson.total_pages && limit >= lesson.total_pages) return "";
    return lesson.total_pages
      ? t("freePreview.firstPagesOf", { count: limit, total: lesson.total_pages, defaultValue: "First {{count}} of {{total}} pages free" })
      : t("freePreview.firstPages", { count: limit, defaultValue: "First {{count}} pages free" });
  }
  return "";
};

/** The lesson "Try a free lesson" opens: a video sells a course best, else the first one. */
export const bestFirstLesson = (lessons: FreeLesson[]): FreeLesson | undefined => lessons.find((l) => l.kind === "VIDEO") ?? lessons[0];
