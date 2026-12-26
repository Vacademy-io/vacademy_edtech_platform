import { useEffect } from "react";
import { createFileRoute, Link } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { CheckCircle, ClipboardText, EyeSlash } from "@phosphor-icons/react";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { LoadingState, ErrorState, EmptyState } from "@/components/design-system/states";
import { Button } from "@/components/ui/button";
import { useMySurveys } from "@/components/survey/use-my-surveys";
import { useNavHeadingStore } from "@/stores/layout-container/useNavHeadingStore";
import type { AvailableSurvey } from "@/services/survey";

export const Route = createFileRoute("/surveys/")({
  component: SurveysPage,
});

function SurveysPage() {
  const { t } = useTranslation("survey");
  const { data, isLoading, isError, refetch } = useMySurveys();
  const surveys = data ?? [];
  const { setNavHeading } = useNavHeadingStore();

  useEffect(() => {
    setNavHeading(t("list.title"));
  }, [setNavHeading, t]);

  return (
    <LayoutContainer>
      <div className="mx-auto flex w-full max-w-3xl flex-col gap-4 p-4">
        <div>
          <h1 className="text-h3 font-semibold text-foreground">{t("list.title")}</h1>
          <p className="text-body text-neutral-500">{t("list.subtitle")}</p>
        </div>
        {isLoading ? (
          <LoadingState variant="list" />
        ) : isError ? (
          <ErrorState
            title={t("list.errorTitle")}
            message={t("list.errorBody")}
            onRetry={() => refetch()}
          />
        ) : surveys.length === 0 ? (
          <EmptyState
            icon={ClipboardText}
            title={t("list.emptyTitle")}
            description={t("list.emptyBody")}
          />
        ) : (
          <ul className="flex flex-col gap-3">
            {surveys.map((s) => (
              <li key={s.id}>
                <SurveyRow survey={s} />
              </li>
            ))}
          </ul>
        )}
      </div>
    </LayoutContainer>
  );
}

function SurveyRow({ survey }: { survey: AvailableSurvey }) {
  const { t, i18n } = useTranslation("survey");
  // A one-response survey that is already filled has nothing left to do.
  const done = survey.submitted && !survey.allow_multiple;
  const closes = survey.ends_at ? new Date(survey.ends_at) : null;
  return (
    <div data-dflt-card="" className="flex flex-col gap-3 rounded-lg border border-neutral-200 bg-white p-4 md:flex-row md:items-center">
      <div className="min-w-0 flex-1">
        <h2 className="text-subtitle font-semibold text-neutral-900">{survey.title}</h2>
        {survey.description?.trim() ? (
          <p className="mt-1 line-clamp-2 text-body text-neutral-600">{survey.description}</p>
        ) : null}
        <div className="mt-2 flex flex-wrap items-center gap-x-3 gap-y-1 text-caption text-neutral-500">
          <span>{t("list.questions", { count: survey.question_count })}</span>
          <span className="inline-flex items-center gap-1">
            {survey.anonymous ? <EyeSlash size={14} /> : null}
            {survey.anonymous ? t("list.anonymous") : t("list.named")}
          </span>
          {closes && !Number.isNaN(closes.getTime()) ? (
            <span>{t("list.closesOn", { date: closes.toLocaleDateString(i18n.language) })}</span>
          ) : null}
          {survey.submitted ? (
            <span className="inline-flex items-center gap-1 font-semibold text-success-600">
              <CheckCircle size={14} weight="fill" />
              {t("list.submitted")}
            </span>
          ) : null}
        </div>
      </div>
      {done ? null : (
        <Button asChild>
          <Link to="/surveys/$surveyId" params={{ surveyId: survey.id }}>
            {survey.submitted ? t("list.fillAgain") : t("list.fill")}
          </Link>
        </Button>
      )}
    </div>
  );
}
