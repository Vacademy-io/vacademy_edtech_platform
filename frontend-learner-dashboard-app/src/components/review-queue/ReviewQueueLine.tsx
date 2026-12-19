import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { Brain, CaretRight } from "@phosphor-icons/react";
import { getInstituteId } from "@/constants/helper";
import { fetchDueCardCount, reviewQueueEnabled } from "@/services/review-queue";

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
      className="flex items-center gap-2 rounded-lg border border-primary-200 bg-primary-50 px-3 py-2 transition-colors hover:bg-primary-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
    >
      <Brain size={18} weight="duotone" className="shrink-0 text-primary-500" aria-hidden />
      <span className="min-w-0 flex-1 truncate text-caption font-medium text-neutral-800">
        {t("reviewQueue.ready", {
          count: due.data,
          defaultValue: due.data === 1 ? "Today's review: 1 question" : "Today's review: {{count}} questions",
        })}
      </span>
      <CaretRight size={14} className="shrink-0 text-neutral-500 rtl:rotate-180" aria-hidden />
    </Link>
  );
}
