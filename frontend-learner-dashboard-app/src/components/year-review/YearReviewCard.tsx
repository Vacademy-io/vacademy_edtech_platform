import { Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { useBarClosed } from "./bar-closed";
import { themeVariables } from "./theme";
import { useYearReview } from "./year-review";
import "./year-review.css";

/**
 * The way into the learner's year story, on the home page, once the bar above the page is
 * closed. Renders nothing unless the institute shows its stories now and this learner has one.
 */
export function YearReviewCard() {
  const { t, ready } = useTranslation("yearReview");
  const { review, owner } = useYearReview();
  const [barClosed] = useBarClosed(owner);
  if (!review || !ready || !barClosed) return null;
  const year = String(review.year);

  return (
    <section
      className="yr-invite flex flex-col gap-4 rounded-xl p-card-lg sm:flex-row sm:items-center sm:justify-between [&:not(:last-child)]:mb-4"
      // The institute's own colours, from its record.
      style={themeVariables(review.theme)}
    >
      <div className="min-w-0">
        <h2 className="text-h3 font-semibold text-inherit">
          {review.story.first_name
            ? t("card.title", { name: review.story.first_name, year })
            : t("card.titleNoName", { year })}
        </h2>
        <p className="mt-1 text-body text-inherit">{t("card.text", { school: review.theme.name })}</p>
      </div>
      <Link
        to="/year-review"
        className="yr-invite-button inline-flex min-h-11 shrink-0 items-center justify-center rounded-lg px-5 text-subtitle font-semibold"
      >
        {t("card.open", { year })}
      </Link>
    </section>
  );
}
