import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { Brain, CaretRight } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { VIVID_ROW } from "@/components/design-system/play/tones";
import { getInstituteId } from "@/constants/helper";
import { fetchDueCardCount, reviewQueueEnabled } from "@/services/review-queue";

// Play skin: the line becomes a white row you can press, its icon on a tinted
// disc. `contents` keeps the icon wrapper out of every other skin's layout.
// Play proper tints the row in its own hue and fills the disc (VIVID_*).
const PLAY_ROW = cn(
  "[.ui-play_&]:gap-3 [.ui-play_&]:rounded-play-card-sm [.ui-play_&]:border-play-line [.ui-play_&]:bg-white [.ui-play_&]:px-3 [.ui-play_&]:py-2.5 [.ui-play_&]:shadow-play-lip-sm [.ui-play_&]:transition-transform [.ui-play_&]:hover:-translate-y-0.5 [.ui-play_&]:hover:bg-white [.ui-play_&]:active:translate-y-0.5 [.ui-play_&]:active:shadow-none",
  VIVID_ROW
);
const PLAY_ICON_TILE = cn(
  "contents [.ui-play_&]:flex [.ui-play_&]:size-9 [.ui-play_&]:shrink-0 [.ui-play_&]:items-center [.ui-play_&]:justify-center [.ui-play_&]:rounded-full [.ui-play_&]:bg-play-brand-soft",
  "vivid:bg-play-tone vivid:shadow-play-2d-tone"
);

/** "Today's review: 6 questions" on the dashboard. Nothing when none is due. */
export function ReviewQueueLine() {
  const { t } = useTranslation("notebook");
  const [instituteId, setInstituteId] = useState<string | null>(null);
  useEffect(() => {
    void reviewQueueEnabled().then((on) => {
      if (on) void getInstituteId().then((id) => setInstituteId(id ?? null));
    });
  }, []);
  const due = useQuery({
    queryKey: ["review-queue-count", instituteId, ""],
    enabled: !!instituteId,
    queryFn: () => fetchDueCardCount(instituteId as string),
    staleTime: 60_000,
  });
  if (!due.data) return null;
  return (
    <Link
      to="/review-queue"
      search={{}}
      data-tone="sun"
      className={cn(
        "flex items-center gap-2 rounded-lg border border-primary-200 bg-primary-50 px-3 py-2 transition-colors hover:bg-primary-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500",
        // Corporate: a white row with the card's edge, like the cards around it.
        "corp:gap-3 dflt:gap-3 corp:rounded-xl dflt:rounded-xl corp:border-border dflt:border-border corp:bg-card dflt:bg-card corp:px-5 dflt:px-5 corp:py-3 dflt:py-3 corp:shadow-xs dflt:shadow-xs corp:hover:bg-muted/50 dflt:hover:bg-muted/50",
        PLAY_ROW
      )}
    >
      <span className={PLAY_ICON_TILE}>
        <Brain size={18} weight="duotone" className="shrink-0 text-primary-500 [.ui-play_&]:text-play-brand-ink vivid:text-play-tone-fg" aria-hidden />
      </span>
      <span className="min-w-0 flex-1 truncate text-caption font-medium text-neutral-800 corp:text-sm corp:text-foreground dflt:text-foreground [.ui-play_&]:text-body [.ui-play_&]:font-bold [.ui-play_&]:text-play-ink">
        {t("reviewQueue.ready", {
          count: due.data,
          defaultValue: due.data === 1 ? "Today's review: 1 question" : "Today's review: {{count}} questions",
        })}
      </span>
      <CaretRight size={14} className="shrink-0 text-neutral-500 rtl:rotate-180 [.ui-play_&]:text-play-ink/40 vivid:text-play-tone-ink" aria-hidden />
    </Link>
  );
}
