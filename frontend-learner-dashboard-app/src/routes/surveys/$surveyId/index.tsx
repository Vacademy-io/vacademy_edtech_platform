import { useEffect } from "react";
import { createFileRoute, Link, useNavigate } from "@tanstack/react-router";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { CheckCircle, ClipboardText } from "@phosphor-icons/react";
import { isAxiosError } from "axios";
import { LayoutContainer } from "@/components/common/layout-container/layout-container";
import { LoadingState, ErrorState, EmptyState } from "@/components/design-system/states";
import { Button } from "@/components/ui/button";
import { SurveyForm } from "@/components/survey/SurveyForm";
import { FormCard } from "@/components/survey/survey-parts";
import {
  currentInstituteId,
  fetchSurvey,
  submitSurvey,
  type SurveyAnswerIn,
} from "@/services/survey";
import { useNavHeadingStore } from "@/stores/layout-container/useNavHeadingStore";

export const Route = createFileRoute("/surveys/$surveyId/")({
  component: SurveyFillPage,
});

function SurveyFillPage() {
  const { t } = useTranslation("survey");
  const { surveyId } = Route.useParams();
  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const { setNavHeading } = useNavHeadingStore();

  useEffect(() => {
    setNavHeading(t("list.title"));
  }, [setNavHeading, t]);

  const { data, isLoading, isError, error, refetch } = useQuery({
    queryKey: ["survey", surveyId],
    queryFn: async () => fetchSurvey(await currentInstituteId(), surveyId),
    retry: false,
    // A form being filled must not be rebuilt under the respondent.
    refetchOnWindowFocus: false,
  });

  const backToList = (
    <Button asChild variant="outline">
      <Link to="/surveys">{t("thanks.back")}</Link>
    </Button>
  );

  let body: React.ReactNode;
  if (isLoading) {
    body = <LoadingState variant="list" />;
  } else if (isError && isAxiosError(error) && error.response?.status === 404) {
    body = (
      <EmptyState
        icon={ClipboardText}
        title={t("page.notFoundTitle")}
        description={t("page.notFoundBody")}
        action={{ label: t("thanks.back"), onClick: () => void navigate({ to: "/surveys" }) }}
      />
    );
  } else if (isError || !data) {
    body = <ErrorState message={t("page.loadError")} onRetry={() => refetch()} />;
  } else if (data.submitted && !data.allow_multiple) {
    body = (
      <div className="mx-auto w-full max-w-4xl">
        <FormCard accent>
          <div className="flex flex-col items-start gap-3">
            <CheckCircle size={40} weight="fill" className="text-success-600" />
            <h1 className="text-h2 font-semibold text-neutral-900">{t("page.alreadyTitle")}</h1>
            <p className="text-body text-neutral-700">{t("page.alreadyBody")}</p>
            {backToList}
          </div>
        </FormCard>
      </div>
    );
  } else {
    body = (
      <SurveyForm
        survey={data}
        afterSubmit={backToList}
        onSubmit={async (answers: SurveyAnswerIn[]) => {
          const res = await submitSurvey(await currentInstituteId(), surveyId, answers);
          // The list's "Submitted" tick must show it.
          void queryClient.invalidateQueries({ queryKey: ["my-surveys"] });
          return res;
        }}
      />
    );
  }

  return (
    <LayoutContainer>
      {/* The default look has its own page canvas: no tinted slab there, the
          form's cards sit on the canvas like every other page's. */}
      <div className="bg-primary-50 px-3 py-4 dflt:bg-transparent dflt:p-0 md:px-6 md:py-6">
        {body}
      </div>
    </LayoutContainer>
  );
}
