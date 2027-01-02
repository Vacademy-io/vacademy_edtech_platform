import { useEffect } from "react";
import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { CheckCircle, CreditCard, SpinnerGap } from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { formatCurrency, formatDate } from "@/lib/formatters";
import { useHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import {
  getOnboardingPayment,
  type OnboardingStepInstanceDTO,
} from "../-services/onboarding-services";
import { ONBOARDING_INSTANCES_QUERY_KEY } from "../-services/query-keys";
import { StepCard } from "./step-card";

/** A fee on the way through. Paying happens on the ordinary invoice page. */
export const OnboardingPaymentStep = ({
  stepInstance,
}: {
  stepInstance: OnboardingStepInstanceDTO;
}) => {
  const { t } = useTranslation("userProfileExtra");
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const hidePaidUI = useHidePaidPurchaseUI();

  const { data: payment, isLoading, isError } = useQuery({
    queryKey: ["ONBOARDING_PAYMENT", stepInstance.id],
    queryFn: () => getOnboardingPayment(stepInstance.id),
    enabled: !hidePaidUI,
    // Fresh every time: they may be coming back from paying.
    staleTime: 0,
    // The invoice is made a moment after the step is reached.
    refetchInterval: (query) =>
      query.state.data?.status === "PREPARING" ? 4000 : false,
  });

  // Looking at a paid fee finishes the step on the server, so the list has moved on.
  const settled = payment?.status === "PAID" || payment?.status === "WAIVED";
  useEffect(() => {
    if (settled)
      queryClient.invalidateQueries({ queryKey: [ONBOARDING_INSTANCES_QUERY_KEY] });
  }, [settled, queryClient]);

  if (hidePaidUI) {
    return (
      <StepCard icon={CreditCard} title={stepInstance.step_name}>
        <p className="text-sm text-neutral-600">{t("onboardingPayment.contactInstitute")}</p>
      </StepCard>
    );
  }

  return (
    <StepCard
      icon={CreditCard}
      title={stepInstance.step_name}
      subtitle={payment?.instructions}
    >
      {isLoading ? (
        <SpinnerGap className="mx-auto size-5 animate-spin text-neutral-400" />
      ) : isError || !payment ? (
        <p className="text-sm text-danger-600">{t("onboardingPayment.loadError")}</p>
      ) : (
        <div className="flex flex-col gap-4">
          <div>
            {payment.amount !== null && (
              <p className="text-2xl font-semibold text-neutral-800">
                {formatCurrency(payment.amount, payment.currency || "INR")}
              </p>
            )}
            <p className="text-sm text-neutral-500">
              {payment.title}
              {payment.status === "DUE" &&
                payment.due_date &&
                ` · ${t("onboardingPayment.dueOn", { date: formatDate(payment.due_date) })}`}
            </p>
          </div>
          {settled ? (
            <p className="flex items-center gap-2 text-sm text-success-700">
              <CheckCircle className="size-5" weight="fill" />
              {t("onboardingPayment.done")}
            </p>
          ) : payment.status === "DUE" && payment.invoice_id ? (
            <MyButton
              type="button"
              buttonType="primary"
              scale="large"
              className="w-full"
              onClick={() =>
                navigate({
                  to: "/pay/invoice/$invoiceId",
                  params: { invoiceId: payment.invoice_id as string },
                })
              }
            >
              {t("onboardingPayment.pay")}
            </MyButton>
          ) : (
            <p className="text-sm text-neutral-500">
              {t(
                payment.status === "PREPARING"
                  ? "onboardingPayment.preparing"
                  : "onboardingPayment.contactInstitute"
              )}
            </p>
          )}
        </div>
      )}
    </StepCard>
  );
};
