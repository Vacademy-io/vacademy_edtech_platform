import { useEffect } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { CheckCircle, Exam, SpinnerGap } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { formatDateTime } from "@/lib/formatters";
import {
  examWindow,
  getOnboardingExam,
  type OnboardingExamDTO,
  type OnboardingStepInstanceDTO,
} from "../-services/onboarding-services";
import { ONBOARDING_INSTANCES_QUERY_KEY } from "../-services/query-keys";
import { StepCard } from "./step-card";

/** What there is to say about an exam that still has to be taken. */
function upcomingText(exam: OnboardingExamDTO): string {
  if (exam.mode === "IN_PERSON") return "onboardingExam.inPerson";
  const window = examWindow(exam);
  if (window === "NOT_YET") return "onboardingExam.opensOn";
  if (window === "CLOSED") return "onboardingExam.closed";
  if (!exam.can_edit) return "onboardingExam.studentTakesIt";
  return exam.closes_at ? "onboardingExam.closesOn" : "onboardingExam.ready";
}

/** An exam on the way through. Taking it happens on the ordinary exam page. */
export const OnboardingExamStep = ({
  stepInstance,
}: {
  stepInstance: OnboardingStepInstanceDTO;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const { data: exam, isLoading, isError } = useQuery({
    queryKey: ["ONBOARDING_EXAM", stepInstance.id],
    queryFn: () => getOnboardingExam(stepInstance.id),
    // Fresh every time: they may be coming back from taking it.
    staleTime: 0,
    // Adding somebody to the exam takes a moment after the step is reached.
    refetchInterval: (query) => (query.state.data?.state === "PREPARING" ? 5000 : false),
  });

  // Looking at a passed exam finishes the step on the server, so the list has moved on.
  const passed = exam?.state === "PASSED";
  useEffect(() => {
    if (passed) queryClient.invalidateQueries({ queryKey: [ONBOARDING_INSTANCES_QUERY_KEY] });
  }, [passed, queryClient]);

  const canStart =
    exam?.state === "NOT_TAKEN" &&
    exam.mode === "ONLINE" &&
    exam.can_edit &&
    Boolean(exam.assessment_id) &&
    examWindow(exam) === "OPEN";

  return (
    <StepCard icon={Exam} title={stepInstance.step_name} subtitle={exam?.instructions}>
      {isLoading ? (
        <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
      ) : isError || !exam ? (
        <p className="text-sm text-danger-600">{t("onboardingExam.loadError")}</p>
      ) : passed ? (
        <p className="flex items-center gap-2 text-sm text-success-700">
          <CheckCircle className="size-5" weight="fill" />
          {t("onboardingExam.done")}
        </p>
      ) : (
        <div className="flex flex-col gap-4">
          <p className="text-sm text-neutral-600">
            {exam.state === "NOT_TAKEN"
              ? t(upcomingText(exam), {
                  opens: exam.opens_at ? formatDateTime(exam.opens_at) : "",
                  closes: exam.closes_at ? formatDateTime(exam.closes_at) : "",
                })
              : t(
                  exam.state === "PREPARING"
                    ? "onboardingExam.preparing"
                    : "onboardingExam.waitingForResult"
                )}
          </p>
          {canStart && (
            <MyButton
              type="button"
              buttonType="primary"
              scale="large"
              className="w-full"
              onClick={() =>
                navigate({
                  to: "/assessment/examination/$assessmentId",
                  params: { assessmentId: exam.assessment_id as string },
                })
              }
            >
              {t("onboardingExam.start")}
            </MyButton>
          )}
        </div>
      )}
    </StepCard>
  );
};
