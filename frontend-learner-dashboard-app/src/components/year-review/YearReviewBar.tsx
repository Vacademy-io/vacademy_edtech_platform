import { Link, useRouterState } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { X } from "@phosphor-icons/react";
import { useBarClosed } from "./bar-closed";
import { themeVariables } from "./theme";
import { useYearReview, type YearReview } from "./year-review";
import "./year-review.css";

/**
 * A strip under the top bar of the app's pages, in the institute's colours: the way into the
 * learner's year story. Renders nothing unless there is one to show. It names nobody, because
 * it is drawn before the session has been read again.
 */
export function YearReviewBar() {
  const onStory = useRouterState({
    select: (state) => state.location.pathname.startsWith("/year-review"),
  });
  const { review, owner } = useYearReview({ remembered: true });
  const [closed, close] = useBarClosed(owner);
  if (!review || closed || onStory) return null;
  return <Bar review={review} onClose={close} />;
}

/** On its own, so that the texts are loaded only where there is a story. */
function Bar({ review, onClose }: { review: YearReview; onClose: () => void }) {
  const { t, ready } = useTranslation("yearReview");
  if (!ready) return null;
  const year = String(review.year);

  return (
    <section
      aria-label={t("card.titleNoName", { year })}
      className="yr-invite flex items-center gap-2 px-4 py-1 text-body"
      // The institute's own colours, from its record.
      style={themeVariables(review.theme)}
    >
      <div className="flex min-w-0 flex-1 items-center justify-between gap-3 sm:justify-start">
        <span className="min-w-0 font-semibold">{t("card.titleNoName", { year })}</span>
        <Link
          to="/year-review"
          className="inline-flex min-h-11 shrink-0 items-center font-semibold text-inherit underline underline-offset-4"
        >
          {t("card.open", { year })}
        </Link>
      </div>
      <button
        type="button"
        onClick={onClose}
        aria-label={t("bar.close")}
        className="inline-flex size-11 shrink-0 items-center justify-center text-inherit"
      >
        <X size={18} aria-hidden="true" />
      </button>
    </section>
  );
}
