import { useEffect, useMemo, useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { ArrowRight, Brain, CheckCircle, XCircle } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { EmptyState, LoadErrorState, LoadingState } from "@/components/design-system/states";
import { getInstituteId } from "@/constants/helper";
import { cn, sanitizeHtml } from "@/lib/utils";
import { fetchDueCards, recordCardReview, reviewQueueEnabled, type ReviewCard } from "@/services/review-queue";

/**
 * Today's review: questions the learner answered before and flashcards they are
 * still learning, due today. A question is answered again (retrieval, not
 * rereading); a flashcard is recalled, then checked. Each card returns later
 * the better it is remembered.
 */
export function ReviewQueuePage({ courseId }: { courseId?: string }) {
  const { t } = useTranslation("notebook");
  const [instituteId, setInstituteId] = useState<string | null>(null);
  const [enabled, setEnabled] = useState<boolean | null>(null);

  useEffect(() => {
    void getInstituteId().then((id) => setInstituteId(id ?? null));
    void reviewQueueEnabled().then(setEnabled);
  }, []);

  return (
    <div className="mx-auto w-full max-w-2xl space-y-5 p-4 sm:p-6">
      <header className="flex items-center gap-3">
        <span className="flex size-10 items-center justify-center rounded-xl bg-primary-50 text-primary-500">
          <Brain size={22} weight="duotone" aria-hidden />
        </span>
        <div>
          <h1 className="text-h3 font-semibold text-neutral-900">
            {t("reviewQueue.title", "Today's review")}
          </h1>
          <p className="text-caption text-neutral-600">
            {t("reviewQueue.subtitle", "A few minutes of recall a day keeps what you studied.")}
          </p>
        </div>
      </header>
      {enabled === false ? (
        <EmptyState icon={Brain} title={t("reviewQueue.off", "Review is not available here")} />
      ) : instituteId && enabled ? (
        <ReviewSession instituteId={instituteId} courseId={courseId} />
      ) : (
        <LoadingState variant="list" count={1} />
      )}
    </div>
  );
}

function ReviewSession({ instituteId, courseId }: { instituteId: string; courseId?: string }) {
  const { t } = useTranslation("notebook");
  const queryClient = useQueryClient();
  const [index, setIndex] = useState(0);
  const [stats, setStats] = useState({ done: 0, remembered: 0 });

  const due = useQuery({
    queryKey: ["review-queue-due", instituteId, courseId ?? ""],
    queryFn: () => fetchDueCards(instituteId, courseId, 20),
    // One fixed list for this sitting, and a new one next time.
    staleTime: Infinity,
    gcTime: 0,
  });
  const answer = useMutation({
    mutationFn: ({ id, remembered }: { id: string; remembered: boolean }) => recordCardReview(id, remembered),
    onSettled: () => {
      void queryClient.invalidateQueries({ queryKey: ["review-queue-count"] });
      void queryClient.invalidateQueries({ queryKey: ["review-queue-mastery"] });
    },
  });

  if (due.isLoading) return <LoadingState variant="list" count={1} />;
  if (due.isError) return <LoadErrorState onRetry={() => due.refetch()} />;

  const cards = due.data ?? [];
  const card = cards[index];
  if (!card) {
    return (
      <EmptyState
        icon={CheckCircle}
        title={
          stats.done
            ? t("reviewQueue.doneTitle", "All done for today")
            : t("reviewQueue.emptyTitle", "Nothing to review right now")
        }
        description={
          stats.done
            ? t("reviewQueue.doneBody", {
                defaultValue: "You reviewed {{done}} and remembered {{remembered}}. The rest come back sooner.",
                done: stats.done,
                remembered: stats.remembered,
              })
            : t(
                "reviewQueue.emptyBody",
                "Questions you answer in your courses come back here on the day you are about to forget them.",
              )
        }
      />
    );
  }

  const finish = (remembered: boolean) => {
    answer.mutate({ id: card.id, remembered });
    setStats((s) => ({ done: s.done + 1, remembered: s.remembered + (remembered ? 1 : 0) }));
    setIndex((i) => i + 1);
  };

  return (
    <div className="space-y-3">
      <div className="flex items-center justify-between text-caption text-neutral-600">
        <span className="min-w-0 truncate">
          {[card.course_name, card.chapter_name].filter(Boolean).join(" · ")}
        </span>
        <span className="shrink-0">
          {t("reviewQueue.position", { defaultValue: "{{n}} of {{total}}", n: index + 1, total: cards.length })}
        </span>
      </div>
      <div className="h-1.5 w-full overflow-hidden rounded-full bg-neutral-100">
        <div
          className="h-full rounded-full bg-primary-500 transition-all"
          style={{ width: `${Math.round((index / cards.length) * 100)}%` }} // design-lint-ignore: progress width (dynamic)
        />
      </div>
      {card.kind === "MCQ" ? (
        <McqCard key={card.id} card={card} onDone={finish} />
      ) : (
        <FlashCard key={card.id} card={card} onDone={finish} />
      )}
    </div>
  );
}

const Html = ({ html, className }: { html: string; className?: string }) => {
  const safe = useMemo(() => sanitizeHtml(html), [html]);
  return <div className={cn("richtext-content", className)} dangerouslySetInnerHTML={{ __html: safe }} />;
};

function McqCard({ card, onDone }: { card: ReviewCard; onDone: (remembered: boolean) => void }) {
  const { t } = useTranslation("notebook");
  const [picked, setPicked] = useState<number | null>(null);
  const options = card.options ?? [];
  const right = picked !== null && picked === card.correct_index;
  return (
    <div data-dflt-card="" className="space-y-4 rounded-2xl border border-neutral-200 bg-white p-5 shadow-sm sm:p-6">
      <Html html={card.front} className="text-subtitle font-semibold text-neutral-900" />
      <ul className="space-y-2">
        {options.map((o, i) => {
          const isRight = picked !== null && i === card.correct_index;
          const isWrongPick = picked === i && !right;
          return (
            <li key={i}>
              <button
                type="button"
                disabled={picked !== null}
                onClick={() => setPicked(i)}
                className={cn(
                  "flex w-full items-center gap-3 rounded-lg border px-4 py-3 text-start text-body transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500",
                  picked === null && "border-neutral-200 hover:border-primary-300 hover:bg-primary-50",
                  isRight && "border-success-500 bg-success-50",
                  isWrongPick && "border-danger-500 bg-danger-50",
                  picked !== null && !isRight && !isWrongPick && "border-neutral-200 opacity-70",
                )}
              >
                <span className="flex size-6 shrink-0 items-center justify-center rounded-full border border-neutral-300 text-caption font-semibold text-neutral-700">
                  {String.fromCharCode(65 + i)}
                </span>
                <Html html={o} className="min-w-0 flex-1" />
                {isRight && <CheckCircle size={20} weight="fill" className="shrink-0 text-success-600" aria-hidden />}
                {isWrongPick && <XCircle size={20} weight="fill" className="shrink-0 text-danger-600" aria-hidden />}
              </button>
            </li>
          );
        })}
      </ul>
      {picked !== null && (
        <div className="space-y-3">
          <p className={cn("text-body font-semibold", right ? "text-success-700" : "text-danger-700")}>
            {right
              ? t("reviewQueue.right", "Right. It comes back later.")
              : t("reviewQueue.wrong", "Not this time. It comes back tomorrow.")}
          </p>
          {card.back?.trim() && <Html html={card.back} className="text-body text-neutral-700" />}
          {card.slide_title && (
            <p className="text-caption text-neutral-500">
              {t("reviewQueue.from", { defaultValue: "From: {{title}}", title: card.slide_title })}
            </p>
          )}
          <div className="flex justify-end">
            <MyButton buttonType="primary" scale="medium" onClick={() => onDone(right)}>
              {t("reviewQueue.next", "Next")}
              <ArrowRight size={16} aria-hidden />
            </MyButton>
          </div>
        </div>
      )}
    </div>
  );
}

function FlashCard({ card, onDone }: { card: ReviewCard; onDone: (remembered: boolean) => void }) {
  const { t } = useTranslation("notebook");
  const [shown, setShown] = useState(false);
  return (
    <div data-dflt-card="" className="space-y-4 rounded-2xl border border-neutral-200 bg-white p-5 shadow-sm sm:p-6">
      <Html html={card.front} className="text-center text-h3 font-semibold text-neutral-900" />
      {shown ? (
        <>
          <Html html={card.back ?? ""} className="border-t border-neutral-100 pt-4 text-body text-neutral-700" />
          <div className="flex flex-wrap justify-end gap-3">
            <MyButton buttonType="secondary" scale="medium" onClick={() => onDone(false)}>
              {t("reviewQueue.again", "Again tomorrow")}
            </MyButton>
            <MyButton buttonType="primary" scale="medium" onClick={() => onDone(true)}>
              {t("reviewQueue.knewIt", "I knew it")}
            </MyButton>
          </div>
        </>
      ) : (
        <div className="flex flex-col items-center gap-3">
          <p className="text-caption text-neutral-500">
            {t("reviewQueue.recall", "Say the answer to yourself, then check.")}
          </p>
          <MyButton buttonType="primary" scale="medium" onClick={() => setShown(true)}>
            {t("reviewQueue.show", "Show answer")}
          </MyButton>
        </div>
      )}
    </div>
  );
}
