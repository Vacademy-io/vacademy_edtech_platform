import { useMemo } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { Wallet } from "@phosphor-icons/react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { MyButton } from "@/components/design-system/button";
import { formatCurrency } from "@/lib/formatters";
import { cn } from "@/lib/utils";
import { dueSoonByCurrency } from "./fees-model";
import { fmtDay } from "./fee-plan-card";
import { useFeeDues, useFeesData, type FeeDues } from "./use-fees";

/**
 * "Fees due" on the dashboard, beside the one-off dues card: shown only when a
 * fee-plan installment is overdue or falls due within 7 days, and links to the
 * Fees screen. Renders nothing otherwise — the institute has not switched Fees
 * on, no fee plan, nothing due soon, the request failed, offline, or a build
 * that hides paid surfaces.
 */
export function FeesDueCard() {
  const dues = useFeeDues();
  // The card's contents (and its translations) only load once there is something to show.
  return dues.show ? <FeesDueCardContent dues={dues} /> : null;
}

function FeesDueCardContent({ dues }: { dues: FeeDues }) {
  const { t } = useTranslation("fees");
  const navigate = useNavigate();
  const data = useFeesData(dues, { withReceipts: false });
  const soon = useMemo(() => dueSoonByCurrency(data.plans, data.currencyOf, new Date()), [data]);
  if (!dues.show || soon.length === 0) return null;
  const anyOverdue = soon.some((entry) => entry.overdue > 0);

  return (
    <Card className={anyOverdue ? "border-danger-200" : "border-warning-200"} data-fees-due-card>
      <CardHeader className="pb-2">
        <CardTitle className="flex items-center gap-2 text-subtitle">
          <Wallet className={cn("size-5", anyOverdue ? "text-danger-600" : "text-warning-600")} aria-hidden />
          {t("card.title")}
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
        <div className="min-w-0">
          {soon.map((entry) => (
            <div key={entry.currency}>
              {entry.overdue > 0 && (
                <p className="font-semibold text-danger-600">
                  {t("card.overdue", { amount: formatCurrency(entry.overdue, entry.currency) })}
                </p>
              )}
              {entry.dueSoon > 0 && (
                <p className="text-body text-foreground">
                  {t("card.dueBy", {
                    amount: formatCurrency(entry.dueSoon, entry.currency),
                    date: fmtDay(entry.dueSoonDate),
                  })}
                </p>
              )}
            </div>
          ))}
        </div>
        <MyButton buttonType="primary" scale="medium" className="shrink-0" onClick={() => void navigate({ to: "/fees" })}>
          {t("card.view")}
        </MyButton>
      </CardContent>
    </Card>
  );
}
