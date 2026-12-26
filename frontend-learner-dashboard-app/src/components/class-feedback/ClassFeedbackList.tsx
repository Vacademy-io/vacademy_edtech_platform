import { useTranslation } from "react-i18next";
import { ChatCircleText } from "@phosphor-icons/react";

export interface ClassFeedbackItem {
  id: string;
  class_title: string | null;
  class_date: string | null;
  teacher_name: string | null;
  feedback: string | null;
  topics_covered: string | null;
  improvement_areas: string | null;
  homework: string | null;
  created_at: string | null;
}

function formatDate(raw: string | null | undefined, locale: string): string {
  if (!raw) return "";
  const d = new Date(raw);
  if (Number.isNaN(d.getTime())) return raw;
  return d.toLocaleDateString(locale, { day: "numeric", month: "short", year: "numeric" });
}

/** Tutor feedback after each live class — shared by the learner page and the parent portal. */
export function ClassFeedbackList({
  items,
  labels,
}: {
  items: ClassFeedbackItem[];
  labels: {
    covered: string;
    improvement: string;
    homework: string;
    by: string;
    fallbackTitle: string;
  };
}) {
  const { i18n } = useTranslation();
  return (
    <ul className="flex flex-col gap-3">
      {items.map((item) => {
        const when = formatDate(item.class_date ?? item.created_at, i18n.language);
        const rows: [string, string | null][] = [
          [labels.covered, item.topics_covered],
          [labels.improvement, item.improvement_areas],
          [labels.homework, item.homework],
        ];
        return (
          <li key={item.id} className="flex flex-col gap-2 rounded-xl bg-card px-4 py-3 shadow-sm">
            <div className="flex items-start gap-2">
              <ChatCircleText size={18} weight="duotone" className="mt-0.5 shrink-0 text-primary-500" />
              <div className="flex min-w-0 flex-1 flex-col">
                <span className="text-body font-medium text-foreground">
                  {item.class_title || labels.fallbackTitle}
                </span>
                <span className="text-caption text-muted-foreground">
                  {[when, item.teacher_name ? `${labels.by} ${item.teacher_name}` : null]
                    .filter(Boolean)
                    .join(" · ")}
                </span>
              </div>
            </div>
            {item.feedback && (
              <p className="whitespace-pre-line break-words text-body text-foreground">
                {item.feedback}
              </p>
            )}
            {rows.map(([label, value]) =>
              value ? (
                <p key={label} className="whitespace-pre-line break-words text-caption text-foreground">
                  <span className="font-medium">{label}: </span>
                  {value}
                </p>
              ) : null,
            )}
          </li>
        );
      })}
    </ul>
  );
}
