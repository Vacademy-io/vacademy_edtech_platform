import { useTranslation } from "react-i18next";
import { BookOpenText } from "@phosphor-icons/react";
import { EmptyState } from "@/components/design-system/states";
import { cn } from "@/lib/utils";
import type { SyllabusCoveredBatch } from "@/services/syllabus-covered";

/**
 * "Mon, 12 Jan 2026" in the active UI language. The API date is a calendar day
 * (yyyy-MM-dd), so build it as a LOCAL date — `new Date("2026-01-12")` would
 * be UTC midnight and show the previous day west of Greenwich.
 */
function formatCoveredDate(iso: string, locale: string): string {
  const [y, m, d] = iso.split("-").map((part) => Number(part));
  if (!y || !m || !d) return iso;
  try {
    return new Date(y, m - 1, d).toLocaleDateString(locale, {
      weekday: "short",
      day: "numeric",
      month: "short",
      year: "numeric",
    });
  } catch {
    return iso;
  }
}

interface CoveredListProps {
  batch: SyllabusCoveredBatch;
  /** Optional heading above the summary (e.g. the course name when a child has several). */
  heading?: string | null;
  className?: string;
}

/**
 * The syllabus portions a batch covered, newest date first. Shared by the
 * learner "Covered in class" tab and the parent portal module.
 *
 * Deliberately shows only WHAT was covered and WHEN — never a pace status
 * ("behind", "on track"); a plain "x of y portions covered so far" is the most
 * it summarises.
 */
export function CoveredList({ batch, heading, className }: CoveredListProps) {
  const { t, i18n } = useTranslation("syllabusProgress");
  const days = (batch.days ?? []).filter((day) => (day.items ?? []).length > 0);
  const hasCounts =
    batch.ready && typeof batch.total === "number" && batch.total > 0;

  return (
    <section className={cn("flex flex-col gap-stack", className)}>
      {heading || hasCounts || batch.syllabus ? (
        <div className="flex flex-col gap-1">
          {heading ? (
            <h2 className="text-title font-semibold text-foreground">{heading}</h2>
          ) : null}
          {hasCounts ? (
            <p className="text-body font-medium text-foreground">
              {t("covered.summary", {
                covered: Math.min(batch.covered ?? 0, batch.total ?? 0),
                total: batch.total,
              })}
            </p>
          ) : null}
          {batch.syllabus ? (
            <p className="text-caption text-muted-foreground">
              {t("covered.syllabusName", { name: batch.syllabus })}
            </p>
          ) : null}
        </div>
      ) : null}

      {!batch.ready || days.length === 0 ? (
        <EmptyState
          compact
          icon={BookOpenText}
          title={t("covered.emptyTitle")}
          description={t("covered.emptyBody")}
        />
      ) : (
        <ol className="flex flex-col gap-section">
          {days.map((day) => (
            <li key={day.date} className="flex flex-col gap-2">
              <h3 className="text-caption font-semibold uppercase tracking-wide text-muted-foreground">
                <time dateTime={day.date}>
                  {formatCoveredDate(day.date, i18n.language)}
                </time>
              </h3>
              <ul className="flex flex-col divide-y divide-border overflow-hidden rounded-xl border border-border bg-card">
                {day.items.map((item, idx) => (
                  <li
                    key={`${day.date}-${idx}`}
                    className="flex flex-col gap-0.5 px-4 py-3"
                  >
                    <span className="text-body text-foreground">{item.portion}</span>
                    {item.unit ? (
                      <span className="text-caption text-muted-foreground">
                        {item.unit}
                      </span>
                    ) : null}
                  </li>
                ))}
              </ul>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}
