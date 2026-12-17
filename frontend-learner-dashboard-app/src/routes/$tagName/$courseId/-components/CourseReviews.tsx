import React from "react";
import { useTranslation } from "react-i18next";
import { Star } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { initialsOf, type CourseReviews } from "../-utils/course-reviews";

const SECTION_TITLE = "text-2xl font-bold leading-8 text-palette-text";
const BODY = "text-base leading-7 text-palette-body";

/** Five stars, filled to the nearest whole star (the average is shown as a number beside them). */
export const Stars: React.FC<{ value: number; size?: number; className?: string }> = ({ value, size = 16, className }) => {
  const filled = Math.round(value);
  return (
    <span className={cn("inline-flex items-center gap-0.5", className)} role="img" aria-label={`${value} / 5`}>
      {[1, 2, 3, 4, 5].map((n) => (
        <Star key={n} size={size} weight={n <= filled ? "fill" : "regular"} aria-hidden className={n <= filled ? "text-palette-gold" : "text-palette-border"} />
      ))}
    </span>
  );
};

const formatDate = (iso: string | null, lng: string): string => {
  if (!iso) return "";
  const d = new Date(iso);
  return Number.isNaN(d.getTime()) ? "" : d.toLocaleDateString(lng, { year: "numeric", month: "short", day: "numeric" });
};

/** The Reviews tab: the average and star bars, then each approved review. */
export const CourseReviewsPanel: React.FC<{ data: CourseReviews }> = ({ data }) => {
  const { t, i18n } = useTranslation("coursePlayerB");
  const { summary, reviews } = data;
  return (
    <div className="flex flex-col gap-8">
      <h2 className={SECTION_TITLE}>{t("courseDetails.page.reviewsTitle", "Learner reviews")}</h2>
      <div className="flex flex-col gap-6 rounded-2xl border border-palette-border bg-white p-6 sm:flex-row sm:items-center sm:gap-10">
        <div className="flex flex-col items-center gap-1.5 sm:min-w-32">
          <span className="text-5xl font-bold leading-none text-palette-text">{summary.average.toFixed(1)}</span>
          <Stars value={summary.average} size={20} />
          <span className="text-sm text-palette-muted">
            {t("courseDetails.page.reviewsCount", { count: summary.count, defaultValue: "{{count}} reviews" })}
          </span>
        </div>
        <ul className="flex min-w-0 flex-1 flex-col gap-2">
          {summary.percents.map((pct, i) => (
            <li key={i} className="flex items-center gap-3 text-sm text-palette-body">
              <span className="w-10 shrink-0">{t("courseDetails.page.reviewsStarLabel", { count: 5 - i, defaultValue: "{{count}} star" })}</span>
              <span className="h-2 min-w-0 flex-1 overflow-hidden rounded-full bg-palette-border" aria-hidden>
                <span className="block h-full rounded-full bg-palette-gold" style={{ width: `${pct}%` }} /> {/* design-lint-ignore: bar width is data */}
              </span>
              <span className="w-10 shrink-0 text-end tabular-nums">{Math.round(pct)}%</span>
            </li>
          ))}
        </ul>
      </div>
      <ul className="flex flex-col gap-4">
        {reviews.map((r) => (
          <li key={r.id} className="flex flex-col gap-2.5 rounded-2xl border border-palette-border bg-white p-5">
            <div className="flex items-center gap-3">
              <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-palette-olive text-sm font-bold text-white" aria-hidden>
                {initialsOf(r.name)}
              </span>
              <div className="min-w-0 flex-1">
                <p className="truncate text-base font-bold text-palette-text">{r.name || t("courseDetails.page.reviewsAnonymous", "Learner")}</p>
                <p className="text-xs text-palette-muted">{formatDate(r.createdAt, i18n.language)}</p>
              </div>
              <Stars value={r.rating} />
            </div>
            <p className={cn(BODY, "whitespace-pre-line")}>{r.text}</p>
          </li>
        ))}
      </ul>
    </div>
  );
};
