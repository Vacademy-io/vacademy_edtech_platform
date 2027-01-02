import { useCallback, useEffect } from "react";
import { createFileRoute, useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { DashboardLoader } from "@/components/core/dashboard-loader";
import { MyButton } from "@/components/design-system/button";
import { YearStory } from "@/components/year-review/YearStory";
import { markYearReviewOpened, useYearReview } from "@/components/year-review/year-review";

export const Route = createFileRoute("/year-review/")({
  component: YearReviewPage,
});

function YearReviewPage() {
  const { t, ready } = useTranslation("yearReview");
  const navigate = useNavigate();
  const { review, isLoading, isError, refetch } = useYearReview();
  const goHome = useCallback(() => void navigate({ to: "/dashboard" }), [navigate]);
  const open = Boolean(review);

  useEffect(() => {
    // Only the institute's count of opened stories depends on it.
    if (open) markYearReviewOpened().catch(() => undefined);
  }, [open]);

  if (isLoading || !ready) return <DashboardLoader />;
  if (review) return <YearStory review={review} onClose={goHome} />;

  const message = isError ? "failed" : "unavailable";
  return (
    <main className="flex min-h-screen flex-col items-center justify-center gap-3 p-page text-center">
      <h1 className="text-h2 font-semibold">{t(`${message}.title`)}</h1>
      <p className="text-body text-muted-foreground">{t(`${message}.text`)}</p>
      <div className="mt-2 flex flex-wrap justify-center gap-3">
        {isError && (
          <MyButton buttonType="primary" scale="medium" onClick={() => void refetch()}>
            {t("failed.retry")}
          </MyButton>
        )}
        <MyButton buttonType={isError ? "secondary" : "primary"} scale="medium" onClick={goHome}>
          {t("unavailable.home")}
        </MyButton>
      </div>
    </main>
  );
}
