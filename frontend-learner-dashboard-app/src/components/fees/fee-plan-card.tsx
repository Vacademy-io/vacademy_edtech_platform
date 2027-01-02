import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { CheckCircle, Clock, Info, SpinnerGap, Storefront, XCircle } from "@phosphor-icons/react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { MyButton } from "@/components/design-system/button";
import { StatusChip, type StatusType } from "@/components/design-system/status-chips";
import {
  RazorpayCheckoutForm,
  type RazorpayCheckoutFormRef,
} from "@/components/common/enroll-by-invite/-components/razorpay-checkout-form";
import { formatCurrency, formatDate } from "@/lib/formatters";
import { cn } from "@/lib/utils";
import {
  defaultSelection,
  isOnePlanSelection,
  normaliseSelection,
  payableInstallments,
  planOutstanding,
  selectionTotal,
  summarise,
  toggleInstallment,
  type FeePlan,
  type Installment,
  type InstallmentStatus,
  type OnlinePay,
  type RazorpayOrder,
} from "./fees-model";
import { usePayInstallments, type PayPhase } from "./use-pay-installments";

const CHIP: Record<InstallmentStatus, StatusType> = {
  paid: "SUCCESS",
  partly_paid: "INFO",
  due: "INFO",
  overdue: "DANGER",
  waived: "SUCCESS",
  cancelled: "WARNING",
};

export const fmtDay = (date: Date | null): string =>
  date ? formatDate(date, { day: "numeric", month: "short", year: "numeric" }) : "";

interface FeePlanCardProps {
  plan: FeePlan;
  currency: string;
  pay: OnlinePay;
  instituteId: string | undefined;
}

/** One fee plan: its installments, and — when the plan can be paid online — choosing some and paying. */
export function FeePlanCard({ plan, currency, pay, instituteId }: FeePlanCardProps) {
  const { t } = useTranslation("fees");
  const money = (amount: number) => formatCurrency(amount, currency);
  const summary = useMemo(() => summarise(plan.installments, currency), [plan, currency]);
  const payable = useMemo(() => payableInstallments(plan), [plan]);
  const outstanding = planOutstanding(plan);
  const canPayOnline = pay.kind === "online" && outstanding > 0;

  // What is ticked. Starts on "overdue + next due"; re-fitted whenever the dues change (e.g. after a payment).
  const [selected, setSelected] = useState<string[]>(() => defaultSelection(plan));
  const payableKey = payable.map((item) => `${item.id}:${item.balance}`).join("|");
  const lastKey = useRef(payableKey);
  useEffect(() => {
    if (lastKey.current === payableKey) return;
    lastKey.current = payableKey;
    setSelected(defaultSelection(plan));
  }, [payableKey, plan]);
  const chosen = useMemo(() => normaliseSelection(plan, selected), [plan, selected]);
  const total = selectionTotal(plan, chosen);

  const razorpayRef = useRef<RazorpayCheckoutFormRef>(null);
  const openCheckout = useCallback((order: RazorpayOrder, who: { email: string; contact: string }) => {
    razorpayRef.current?.openPayment({
      razorpayKeyId: order.keyId,
      razorpayOrderId: order.orderId,
      amount: order.amountMinor,
      currency: order.currency,
      email: who.email,
      contact: who.contact,
    });
  }, []);
  const payment = usePayInstallments({ planId: plan.id, instituteId, openCheckout });
  const { onGatewayPaid, onGatewayClosed } = payment;
  const handlePaid = useCallback(() => onGatewayPaid(), [onGatewayPaid]);
  const handleClosed = useCallback(() => void onGatewayClosed(), [onGatewayClosed]);

  const planName = plan.name || t("plan.untitled");
  const payNow = () => {
    if (!isOnePlanSelection(plan, chosen) || !(total > 0)) return;
    void payment.start(chosen, total, currency);
  };

  return (
    <Card>
      <CardHeader className="pb-2">
        <CardTitle className="text-subtitle">{planName}</CardTitle>
        <p className="text-caption text-muted-foreground">
          {outstanding > 0
            ? t("plan.paidOf", { paid: money(summary.paid), total: money(summary.total) })
            : t("plan.allPaid", { total: money(summary.total) })}
        </p>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <ul className="divide-y divide-border">
          {plan.installments.map((item) => (
            <InstallmentRow
              key={item.id}
              item={item}
              money={money}
              selectable={canPayOnline && item.balance > 0 && !payment.locked}
              showCheckbox={canPayOnline && item.balance > 0}
              checked={chosen.includes(item.id)}
              onToggle={() => setSelected(toggleInstallment(plan, chosen, item.id))}
            />
          ))}
        </ul>

        <PaymentNotice state={payment.state} money={money} onCheckAgain={payment.checkAgain} onDismiss={payment.dismiss} />

        {canPayOnline && (
          <div className="flex flex-col gap-3 rounded-lg bg-muted p-3 sm:flex-row sm:items-center sm:justify-between">
            <div className="min-w-0">
              <p className="text-body font-semibold text-foreground">
                {chosen.length
                  ? t("pay.selectedTotal", { count: chosen.length, amount: money(total) })
                  : t("pay.nothingSelected")}
              </p>
              <p className="text-caption text-muted-foreground">{t("pay.oldestFirst")}</p>
            </div>
            <MyButton
              buttonType="primary"
              scale="large"
              className="w-full shrink-0 sm:w-auto"
              onClick={payNow}
              disable={payment.locked || !chosen.length || !(total > 0) || !instituteId}
              aria-busy={payment.inFlight}
            >
              {payment.inFlight && <SpinnerGap className="size-4 animate-spin" aria-hidden />}
              {payment.inFlight
                ? t("pay.working")
                : chosen.length
                  ? t("pay.payAmount", { amount: money(total) })
                  : t("pay.pay")}
            </MyButton>
          </div>
        )}

        {pay.kind === "centre" && outstanding > 0 && (
          <div className="flex items-start gap-3 rounded-lg border border-border bg-muted p-3" role="note">
            <Storefront className="mt-0.5 size-5 shrink-0 text-muted-foreground" aria-hidden />
            <div>
              <p className="text-body font-semibold text-foreground">{t("centre.title")}</p>
              <p className="text-caption text-muted-foreground">{t("centre.body")}</p>
            </div>
          </div>
        )}

        {/* The gateway's own window is all the learner sees of this form; its card stays out of the page. */}
        {canPayOnline && (
          <div className="hidden" aria-hidden>
            <RazorpayCheckoutForm
              ref={razorpayRef}
              error={null}
              amount={total}
              currency={currency}
              onPaymentReady={handlePaid}
              onError={handleClosed}
              courseName={planName}
              courseDescription={t("pay.gatewayDescription", { count: chosen.length })}
            />
          </div>
        )}
      </CardContent>
    </Card>
  );
}

interface InstallmentRowProps {
  item: Installment;
  money: (amount: number) => string;
  showCheckbox: boolean;
  selectable: boolean;
  checked: boolean;
  onToggle: () => void;
}

function InstallmentRow({ item, money, showCheckbox, selectable, checked, onToggle }: InstallmentRowProps) {
  const { t } = useTranslation("fees");
  const title = item.feeType || t("installment.fee");
  const label = item.of > 1 ? t("installment.numberOf", { number: item.number, total: item.of }) : "";
  const checkboxId = `fee-${item.id}`;
  return (
    <li className="flex items-start gap-3 py-3">
      {showCheckbox && (
        <Checkbox
          id={checkboxId}
          className="mt-1 size-5"
          checked={checked}
          disabled={!selectable}
          onCheckedChange={onToggle}
          aria-label={t("installment.select", { name: [title, label].filter(Boolean).join(", ") })}
        />
      )}
      <div className="min-w-0 flex-1">
        <div className="flex flex-wrap items-start justify-between gap-x-3 gap-y-1">
          <div className="min-w-0">
            <p className="font-semibold text-foreground">{title}</p>
            <p className="text-caption text-muted-foreground">
              {[label, item.dueDate ? t("installment.dueOn", { date: fmtDay(item.dueDate) }) : ""].filter(Boolean).join(" · ")}
            </p>
          </div>
          <StatusChip
            status={CHIP[item.status]}
            textSize="text-caption"
            showIcon={false}
            text={
              item.status === "overdue" && item.daysOverdue > 0
                ? t("status.overdueDays", { count: item.daysOverdue })
                : t(`status.${item.status}`)
            }
          />
        </div>
        <dl className="mt-2 grid grid-cols-2 gap-x-4 gap-y-1 text-caption">
          <dt className="text-muted-foreground">{t("installment.amount")}</dt>
          <dd className="text-end tabular-nums text-foreground">{money(item.amount)}</dd>
          {item.adjustment !== 0 && (
            <>
              <dt className="text-muted-foreground">
                {item.adjustment < 0 ? t("installment.concession") : t("installment.lateFee")}
                {/* Isolated: the institute's own words may run in the other direction. */}
                {item.adjustmentReason ? <bdi> ({item.adjustmentReason})</bdi> : null}
              </dt>
              <dd className={cn("text-end tabular-nums", item.adjustment < 0 ? "text-success-600" : "text-danger-600")}>
                <bdi>
                  {item.adjustment < 0 ? "−" : "+"}
                  {money(Math.abs(item.adjustment))}
                </bdi>
              </dd>
            </>
          )}
          {item.paid > 0 && (
            <>
              <dt className="text-muted-foreground">{t("installment.paid")}</dt>
              <dd className="text-end tabular-nums text-foreground">{money(item.paid)}</dd>
            </>
          )}
          {item.balance > 0 && (
            <>
              <dt className="font-semibold text-foreground">{t("installment.toPay")}</dt>
              <dd className={cn("text-end font-semibold tabular-nums", item.status === "overdue" ? "text-danger-600" : "text-foreground")}>
                {money(item.balance)}
              </dd>
            </>
          )}
        </dl>
      </div>
    </li>
  );
}

interface PaymentNoticeProps {
  state: PayPhase;
  money: (amount: number) => string;
  onCheckAgain: () => void;
  onDismiss: () => void;
}

/** What happened to the payment, in one plain sentence. */
function PaymentNotice({ state, money, onCheckAgain, onDismiss }: PaymentNoticeProps) {
  const { t } = useTranslation("fees");
  if (state.phase === "idle" || state.phase === "starting" || state.phase === "checkout") return null;
  const tone =
    state.phase === "paid"
      ? "border-success-200 bg-success-50"
      : state.phase === "failed"
        ? "border-danger-200 bg-danger-50"
        : "border-border bg-muted";
  const icon =
    state.phase === "paid" ? (
      <CheckCircle className="size-5 text-success-600" weight="fill" aria-hidden />
    ) : state.phase === "failed" ? (
      <XCircle className="size-5 text-danger-600" weight="fill" aria-hidden />
    ) : state.phase === "confirming" ? (
      <SpinnerGap className="size-5 animate-spin text-muted-foreground" aria-hidden />
    ) : state.phase === "pending" ? (
      <Clock className="size-5 text-warning-600" aria-hidden />
    ) : (
      <Info className="size-5 text-muted-foreground" aria-hidden />
    );
  const title =
    state.phase === "paid"
      ? t("result.paidTitle")
      : state.phase === "failed"
        ? t("result.failedTitle")
        : state.phase === "confirming"
          ? t("result.confirmingTitle")
          : state.phase === "pending"
            ? t("result.pendingTitle")
            : t("result.cancelledTitle");
  const body =
    state.phase === "paid"
      ? t("result.paidBody", { amount: money(state.amount) })
      : state.phase === "failed"
        ? t(`result.failedBody.${state.reason}`)
        : state.phase === "confirming"
          ? t("result.confirmingBody")
          : state.phase === "pending"
            ? t("result.pendingBody")
            : t("result.cancelledBody");
  return (
    <div
      className={cn("flex items-start gap-3 rounded-lg border p-3", tone)}
      role={state.phase === "failed" ? "alert" : "status"}
      aria-live="polite"
      data-pay-result={state.phase}
    >
      <span className="mt-0.5 shrink-0">{icon}</span>
      <div className="min-w-0 flex-1">
        <p className="text-body font-semibold text-foreground">{title}</p>
        <p className="text-caption text-muted-foreground">{body}</p>
        {state.phase === "pending" && (
          <MyButton buttonType="secondary" scale="medium" className="mt-2" onClick={onCheckAgain}>
            {t("result.checkAgain")}
          </MyButton>
        )}
      </div>
      {(state.phase === "paid" || state.phase === "failed" || state.phase === "cancelled") && (
        <MyButton buttonType="text" scale="small" className="min-w-0 shrink-0" onClick={onDismiss}>
          {t("result.dismiss")}
        </MyButton>
      )}
    </div>
  );
}
