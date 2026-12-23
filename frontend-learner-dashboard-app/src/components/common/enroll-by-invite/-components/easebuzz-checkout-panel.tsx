import { ArrowUUpLeft, LockSimple, WarningCircle } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { getCurrencySymbol } from "@/utils/currency";

interface EasebuzzCheckoutPanelProps {
  amount?: number;
  currency?: string;
  /** What is being paid for. */
  itemName?: string;
  payerName?: string;
  payerEmail?: string;
  error: string | null;
}

/**
 * Last look before the browser leaves for Easebuzz's own payment page: what is
 * being bought, for whom and for how much. The Pay button is the page's own.
 */
export const EasebuzzCheckoutPanel = ({
  amount,
  currency,
  itemName,
  payerName,
  payerEmail,
  error,
}: EasebuzzCheckoutPanelProps) => {
  const { t, i18n } = useTranslation("enrollmentA");
  const hasAmount = typeof amount === "number" && amount > 0;

  return (
    <div className="w-full overflow-hidden rounded-lg border border-neutral-200 bg-white text-start shadow-sm">
      <div className="flex flex-col gap-4 p-4 sm:flex-row sm:items-start sm:justify-between sm:p-6">
        <div className="min-w-0">
          <h2 className="text-caption text-neutral-500">
            {t("paymentInfoStep.easebuzz.payingFor")}
          </h2>
          {itemName && (
            <p className="break-words text-title font-semibold text-neutral-700">
              {itemName}
            </p>
          )}
          {(payerName || payerEmail) && (
            <p className="mt-1 break-words text-body text-neutral-500">
              {[payerName, payerEmail].filter(Boolean).join(" · ")}
            </p>
          )}
        </div>
        {hasAmount && (
          <div className="shrink-0 sm:text-end">
            <p className="text-caption text-neutral-500">
              {t("paymentInfoStep.easebuzz.amountToPay")}
            </p>
            <p className="text-h1 font-semibold tabular-nums text-neutral-700">
              {getCurrencySymbol(currency || "INR")}
              {amount.toLocaleString(i18n.language === "en" ? "en-IN" : i18n.language, {
                minimumFractionDigits: Number.isInteger(amount) ? 0 : 2,
                maximumFractionDigits: 2,
              })}
            </p>
          </div>
        )}
      </div>

      <ul className="space-y-2 border-t border-neutral-200 bg-neutral-50 px-4 py-4 text-body text-neutral-600 sm:px-6">
        <li className="flex items-start gap-2">
          <LockSimple className="mt-0.5 size-4 shrink-0 text-primary-500" />
          {t("paymentInfoStep.easebuzz.choosePayment")}
        </li>
        <li className="flex items-start gap-2">
          <ArrowUUpLeft className="mt-0.5 size-4 shrink-0 text-primary-500" />
          {t("paymentInfoStep.easebuzz.returnNote")}
        </li>
      </ul>

      {error && (
        <div
          role="alert"
          className="flex items-start gap-2 border-t border-danger-200 bg-danger-50 px-4 py-4 text-body text-danger-600 sm:px-6"
        >
          <WarningCircle className="mt-0.5 size-4 shrink-0" />
          <span className="min-w-0 break-words">{error}</span>
        </div>
      )}
    </div>
  );
};
