import { useState } from "react";
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { Medal, SpinnerGap } from "@phosphor-icons/react";
import { toast } from "sonner";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { MyButton } from "@/components/design-system/button";
import { formatDate } from "@/lib/formatters";
import { programmeName } from "@/routes/audience-response/-utils/intake-choices";
import {
  getOnboardingApiErrorMessage,
  getOnboardingSelection,
  submitStepInstance,
  type OfferChoiceDTO,
  type OnboardingStepInstanceDTO,
} from "../-services/onboarding-services";
import { ONBOARDING_INSTANCES_QUERY_KEY } from "../-services/query-keys";
import { StepCard } from "./step-card";

const nameOf = (choice: OfferChoiceDTO) =>
  programmeName({ package_name: choice.programme_name, level_name: choice.level_name });

/** Where an application stands once the exams are over, and the answer to an offer. */
export const OnboardingOfferStep = ({
  stepInstance,
}: {
  stepInstance: OnboardingStepInstanceDTO;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const queryClient = useQueryClient();
  const [asking, setAsking] = useState<{ choice: OfferChoiceDTO; accept: boolean } | null>(null);
  const queryKey = ["ONBOARDING_OFFER", stepInstance.id];

  const { data: offer, isLoading, isError } = useQuery({
    queryKey,
    queryFn: () => getOnboardingSelection(stepInstance.id),
    staleTime: 0,
  });

  const answer = useMutation({
    mutationFn: ({ choice, accept }: { choice: OfferChoiceDTO; accept: boolean }) =>
      submitStepInstance(stepInstance.id, { choice_id: choice.id, accept: String(accept) }),
    onSuccess: (_, { accept }) =>
      toast.success(t(accept ? "onboardingOffer.accepted" : "onboardingOffer.declined")),
    onError: (error) =>
      toast.error(getOnboardingApiErrorMessage(error, t("onboardingOffer.failed"))),
    onSettled: () => {
      queryClient.invalidateQueries({ queryKey });
      queryClient.invalidateQueries({ queryKey: [ONBOARDING_INSTANCES_QUERY_KEY] });
    },
  });

  const choices = offer?.choices ?? [];
  const open = choices.filter((c) => c.decision === "OFFERED" && !c.expired);
  const undecided =
    open.length === 0 &&
    (choices.length === 0 ||
      choices.some((c) => c.decision === "PENDING" || c.decision === "WAITLISTED"));

  return (
    <StepCard
      icon={Medal}
      title={stepInstance.step_name}
      subtitle={open.length > 0 ? offer?.message : offer?.intake_name}
    >
      {isLoading ? (
        <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
      ) : isError || !offer ? (
        <p className="text-sm text-danger-600">{t("onboardingOffer.loadError")}</p>
      ) : (
        <div className="flex flex-col gap-4">
          {undecided && (
            <p className="text-sm text-neutral-600">{t("onboardingOffer.waiting")}</p>
          )}
          <ul className="flex flex-col gap-3">
            {choices.map((choice) => {
              const offered = open.includes(choice);
              return (
                <li
                  key={choice.id}
                  className={
                    offered
                      ? "flex flex-col gap-3 rounded-lg border border-primary-200 bg-primary-50/40 p-4"
                      : "flex flex-col gap-1 rounded-lg border border-neutral-200 p-4"
                  }
                >
                  <div>
                    <p className="text-sm font-semibold text-neutral-800">{nameOf(choice)}</p>
                    <p className="mt-0.5 text-sm text-neutral-600">
                      {offered
                        ? choice.offer_expires_on
                          ? t("onboardingOffer.offeredUntil", {
                              date: formatDate(choice.offer_expires_on),
                            })
                          : t("onboardingOffer.offered")
                        : choice.expired
                          ? t("onboardingOffer.expired")
                          : t(`onboardingOffer.decision.${choice.decision}`)}
                    </p>
                  </div>
                  {offered && offer.can_respond && (
                    <div className="flex gap-2">
                      <MyButton
                        type="button"
                        buttonType="secondary"
                        scale="large"
                        className="!w-auto !min-w-0 flex-1"
                        disable={answer.isPending}
                        onClick={() => setAsking({ choice, accept: false })}
                      >
                        {t("onboardingOffer.decline")}
                      </MyButton>
                      <MyButton
                        type="button"
                        buttonType="primary"
                        scale="large"
                        className="!w-auto !min-w-0 flex-1"
                        disable={answer.isPending}
                        onClick={() => setAsking({ choice, accept: true })}
                      >
                        {t("onboardingOffer.accept")}
                      </MyButton>
                    </div>
                  )}
                </li>
              );
            })}
          </ul>
        </div>
      )}
      <AlertDialog open={asking !== null} onOpenChange={(next) => !next && setAsking(null)}>
        <AlertDialogContent>
          {asking && (
            <>
              <AlertDialogHeader>
                <AlertDialogTitle>
                  {t(asking.accept ? "onboardingOffer.acceptTitle" : "onboardingOffer.declineTitle", {
                    course: nameOf(asking.choice),
                  })}
                </AlertDialogTitle>
                <AlertDialogDescription>
                  {t(
                    !asking.accept
                      ? "onboardingOffer.declineText"
                      : choices.length > 1
                        ? "onboardingOffer.acceptOneText"
                        : "onboardingOffer.acceptText",
                  )}
                </AlertDialogDescription>
              </AlertDialogHeader>
              <AlertDialogFooter>
                <AlertDialogCancel>{t("onboardingOffer.back")}</AlertDialogCancel>
                <AlertDialogAction onClick={() => answer.mutate(asking)}>
                  {t(asking.accept ? "onboardingOffer.accept" : "onboardingOffer.decline")}
                </AlertDialogAction>
              </AlertDialogFooter>
            </>
          )}
        </AlertDialogContent>
      </AlertDialog>
    </StepCard>
  );
};
