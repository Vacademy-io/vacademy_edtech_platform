import { createFileRoute } from "@tanstack/react-router";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { ClipboardText } from "@phosphor-icons/react";
import { isAxiosError } from "axios";
import { z } from "zod";
import { LoadingState, ErrorState, EmptyState } from "@/components/design-system/states";
import { SurveyForm } from "@/components/survey/SurveyForm";
import { fetchPublicSurvey, submitPublicSurvey } from "@/services/survey";

/**
 * A survey opened from its public link, with no sign-in: /survey-response?s=<link token>.
 * It is on the root route's public list, so the app does not send a visitor to login.
 */
const searchSchema = z.object({
  s: z.string().min(1).optional(),
});

export const Route = createFileRoute("/survey-response/")({
  validateSearch: searchSchema,
  component: PublicSurveyPage,
});

function PublicSurveyPage() {
  const { t } = useTranslation("survey");
  const { s: slug } = Route.useSearch();

  const { data, isLoading, isError, error, refetch } = useQuery({
    queryKey: ["public-survey", slug],
    queryFn: () => fetchPublicSurvey(slug as string),
    enabled: Boolean(slug),
    retry: false,
    refetchOnWindowFocus: false,
  });

  let body: React.ReactNode;
  if (!slug || (isError && isAxiosError(error) && error.response?.status === 404)) {
    body = (
      <EmptyState
        icon={ClipboardText}
        title={t("page.notFoundTitle")}
        description={t("page.notFoundBody")}
      />
    );
  } else if (isLoading) {
    body = <LoadingState variant="list" />;
  } else if (isError || !data) {
    body = <ErrorState message={t("page.loadError")} onRetry={() => refetch()} />;
  } else {
    body = (
      <SurveyForm
        survey={data}
        honeypot
        onSubmit={(answers, website) => submitPublicSurvey(slug, answers, website)}
      />
    );
  }

  return <div className="min-h-screen w-full bg-primary-50 px-3 py-4 md:px-6 md:py-8">{body}</div>;
}
