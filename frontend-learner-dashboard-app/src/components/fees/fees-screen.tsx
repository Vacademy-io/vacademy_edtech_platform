import { useEffect, useMemo } from "react";
import { useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { WarningCircle } from "@phosphor-icons/react";
import { Card, CardContent } from "@/components/ui/card";
import { LoadingState } from "@/components/design-system/states";
import { formatCurrency } from "@/lib/formatters";
import { cn } from "@/lib/utils";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";
import { summariseByCurrency, type FeeSummary } from "./fees-model";
import { FeePlanCard, fmtDay } from "./fee-plan-card";
import { FeeReceipts } from "./fee-receipts";
import { useFeeDues, useFeesData, useIsOnline, type FeeDues } from "./use-fees";

/**
 * The learner's Fees screen: what the fee is, what has been paid, what is still
 * to pay and by when; each fee plan's installments (with online payment where
 * the plan allows it); and receipts.
 *
 * It only exists for a learner with fee-plan data whose institute has switched
 * Fees on. Reached any other way (an old link, Fees not switched on, a build
 * that hides paid surfaces, offline) it shows nothing and returns to the
 * dashboard.
 */
export default function FeesScreen() {
  const navigate = useNavigate();
  const online = useIsOnline();
  const dues = useFeeDues();

  const nothingToShow = shouldHidePaidPurchaseUI() || (online && !dues.loading && !dues.show);
  useEffect(() => {
    if (nothingToShow) void navigate({ to: "/dashboard", replace: true });
  }, [nothingToShow, navigate]);

  if (nothingToShow || !online) return null;
  if (dues.loading || !dues.show) {
    return (
      <div className="flex justify-center p-8">
        <LoadingState variant="inline" />
      </div>
    );
  }
  // The screen's contents (and its translations) only load once there are fees to show.
  return <FeesContent dues={dues} />;
}

function FeesContent({ dues }: { dues: FeeDues }) {
  const { t } = useTranslation("fees");
  const data = useFeesData(dues, { withReceipts: true });
  const summaries = useMemo(() => summariseByCurrency(data.plans, data.currencyOf), [data]);

  return (
    <div className="mx-auto flex w-full max-w-3xl flex-col gap-4 p-4" data-fees-screen>
      <header>
        <h1 className="text-h3 font-semibold text-foreground">{t("title")}</h1>
        <p className="text-caption text-muted-foreground">{t("subtitle")}</p>
      </header>

      {summaries.map((summary) => (
        <SummaryCard key={summary.currency} summary={summary} />
      ))}

      {data.plans.map((plan) => (
        <FeePlanCard
          key={plan.id}
          plan={plan}
          currency={data.currencyOf(plan.id)}
          pay={data.payOf(plan.id)}
          instituteId={dues.instituteId}
        />
      ))}

      <FeeReceipts receipts={data.receipts} loading={data.receiptsLoading} />
    </div>
  );
}

function SummaryCard({ summary }: { summary: FeeSummary }) {
  const { t } = useTranslation("fees");
  const money = (amount: number) => formatCurrency(amount, summary.currency);
  const cell = "flex flex-col gap-0.5";
  const label = "text-caption text-muted-foreground";
  const value = "text-subtitle font-semibold tabular-nums text-foreground";
  return (
    <Card data-fees-summary={summary.currency}>
      <CardContent className="flex flex-col gap-4 p-4">
        <dl className="grid grid-cols-2 gap-4 sm:grid-cols-3">
          <div className={cell}>
            <dt className={label}>{t("summary.total")}</dt>
            <dd className={value}>{money(summary.total)}</dd>
          </div>
          <div className={cell}>
            <dt className={label}>{t("summary.paid")}</dt>
            <dd className={value}>{money(summary.paid)}</dd>
          </div>
          <div className={cn(cell, "col-span-2 sm:col-span-1")}>
            <dt className={label}>{t("summary.outstanding")}</dt>
            <dd className={value}>{money(summary.outstanding)}</dd>
          </div>
        </dl>
        {summary.overdue > 0 && (
          <p className="flex items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-3 text-body text-danger-600" role="status">
            <WarningCircle className="mt-0.5 size-5 shrink-0" weight="fill" aria-hidden />
            <span>
              <span className="font-semibold">{t("summary.overdue", { amount: money(summary.overdue) })}</span>{" "}
              {t("summary.overdueHint")}
            </span>
          </p>
        )}
        {summary.nextDueDate ? (
          <p className="text-body text-foreground">
            {t("summary.nextDue", { amount: money(summary.nextDueAmount), date: fmtDay(summary.nextDueDate) })}
          </p>
        ) : summary.outstanding === 0 ? (
          <p className="text-body text-success-600">{t("summary.allPaid")}</p>
        ) : null}
      </CardContent>
    </Card>
  );
}
