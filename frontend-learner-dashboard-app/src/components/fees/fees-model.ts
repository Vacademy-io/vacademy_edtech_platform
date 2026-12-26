/**
 * A learner's fees, worked out from what the server sends. Pure: no React, no
 * network, no app imports — see the tests.
 *
 * Server shapes (admin_core_service, all snake_case):
 *   GET /learner/v1/fee/my-dues            → StudentFeePaymentDTO[]
 *   GET /v1/admin/student-fee/{id}/invoice-receipts → InvoiceReceiptDTO[]
 *   GET /learner/v1/fee/my-receipts        → StudentFeeAllocationLedgerDTO[]
 *   GET /v1/user-plan/{id}/with-payment-logs → UserPlanDTO (gateway + currency of a plan)
 *
 * Two server rules shape what the screen lets a learner do:
 *  - an online payment is NOT applied to the installments the learner ticked: it
 *    is spread over the plan's unpaid installments oldest due date first
 *    (FeeLedgerAllocationService.allocatePayment). So installments can only be
 *    chosen in due-date order — "everything up to here" — which is exactly what
 *    the money will settle;
 *  - only a Razorpay payment is ever applied to installments (the other
 *    gateways' confirmations do not touch them), so only a Razorpay plan gets a
 *    Pay button.
 */

/* ── Server shapes ─────────────────────────────────────────────────────── */

/** StudentFeePaymentDTO. Dates arrive as ISO strings (or epoch ms); amounts as numbers. */
export interface FeeDueRow {
  id: string;
  user_plan_id?: string | null;
  cpo_id?: string | null;
  cpo_name?: string | null;
  fee_type_name?: string | null;
  fee_type_code?: string | null;
  fee_type_description?: string | null;
  amount_expected?: number | null;
  adjustment_amount?: number | null;
  adjustment_reason?: string | null;
  /** "CONCESSION" | "PENALTY" */
  adjustment_type?: string | null;
  /** Only "APPROVED" changes what is owed. */
  adjustment_status?: string | null;
  amount_paid?: number | null;
  due_date?: string | number | null;
  /** PENDING | PARTIAL_PAID | PAID | WAIVED | OVERDUE | CANCELLED | … */
  status?: string | null;
  /** expected ± approved adjustment − paid, computed by the server. */
  amount_due?: number | null;
  is_overdue?: boolean | null;
  days_overdue?: number | null;
}

/** InvoiceReceiptDTO. */
export interface InvoiceReceiptRow {
  invoice_id: string;
  invoice_number?: string | null;
  total_amount?: number | null;
  currency?: string | null;
  status?: string | null;
  pdf_file_id?: string | null;
  type?: string | null;
  invoice_date?: unknown;
  created_at?: unknown;
  amount_paid_now?: number | null;
  line_items?: { source_id?: string | null; fee_type_name?: string | null; cpo_name?: string | null; amount?: number | null }[] | null;
}

/** StudentFeeAllocationLedgerDTO: one slice of one payment put against one installment. */
export interface LedgerRow {
  id: string;
  payment_log_id?: string | null;
  student_fee_payment_id?: string | null;
  amount_allocated?: number | null;
  allocation_type?: string | null;
  created_at?: unknown;
}

/** The parts of UserPlanDTO this screen reads. */
export interface PlanDetailsRow {
  id: string;
  enroll_invite?: { name?: string | null; vendor?: string | null; currency?: string | null } | null;
  payment_logs?: { id: string; vendor?: string | null; payment_mode?: string | null }[] | null;
}

/* ── What the screen works with ────────────────────────────────────────── */

export type InstallmentStatus = "paid" | "partly_paid" | "due" | "overdue" | "waived" | "cancelled";

export interface Installment {
  id: string;
  planId: string;
  feeType: string;
  /** 1-based position among this plan's installments of the same fee type, by due date. */
  number: number;
  /** How many installments this plan has of the same fee type. */
  of: number;
  dueDate: Date | null;
  /** The fee before any concession or late fee. */
  amount: number;
  /** Approved change to the fee: negative = concession, positive = late fee. 0 when none. */
  adjustment: number;
  adjustmentReason: string;
  /** What this installment costs after the adjustment. */
  payable: number;
  paid: number;
  /** Still to pay (never negative). */
  balance: number;
  status: InstallmentStatus;
  daysOverdue: number;
}

export interface FeePlan {
  id: string;
  name: string;
  installments: Installment[];
}

export interface FeeSummary {
  currency: string;
  total: number;
  paid: number;
  outstanding: number;
  overdue: number;
  /** The next date money falls due (not yet overdue), and how much is due that day. */
  nextDueDate: Date | null;
  nextDueAmount: number;
}

const num = (value: unknown): number => (typeof value === "number" && Number.isFinite(value) ? value : 0);
const text = (value: unknown): string => (typeof value === "string" ? value.trim() : "");
/** Money as the server holds it: two decimals, no float dust. */
export const money = (value: number): number => Math.round((value + Number.EPSILON) * 100) / 100;

/**
 * A server timestamp as a Date: ISO string (a zone-less one is read as UTC),
 * epoch milliseconds, or Jackson's [y, m, d, h, min, s] array. Null otherwise.
 */
export function parseServerDate(raw: unknown): Date | null {
  if (typeof raw === "number" && Number.isFinite(raw)) {
    const d = new Date(raw);
    return Number.isNaN(d.getTime()) ? null : d;
  }
  if (Array.isArray(raw) && raw.length >= 3 && raw.every((n) => typeof n === "number")) {
    const [y, m, d, h = 0, min = 0, s = 0] = raw as number[];
    const date = new Date(Date.UTC(y as number, (m as number) - 1, d as number, h, min, s));
    return Number.isNaN(date.getTime()) ? null : date;
  }
  if (typeof raw !== "string" || !raw.trim()) return null;
  const value = raw.trim();
  const dateOnly = /^\d{4}-\d{2}-\d{2}$/.test(value);
  const hasZone = /Z$|[+-]\d{2}:?\d{2}$/i.test(value);
  const d = new Date(dateOnly || hasZone ? value : `${value.replace(" ", "T")}Z`);
  return Number.isNaN(d.getTime()) ? null : d;
}

/**
 * A due date as a local calendar day. The server keeps due dates as plain dates
 * and sends them as UTC midnight, so the UTC day IS the due day — reading it in
 * local time would show the day before to anyone west of Greenwich.
 */
export function parseCalendarDate(raw: unknown): Date | null {
  const instant = parseServerDate(raw);
  if (!instant) return null;
  return new Date(instant.getUTCFullYear(), instant.getUTCMonth(), instant.getUTCDate());
}

/** Local calendar day as a sortable number (yyyymmdd). */
const dayKey = (date: Date): number => date.getFullYear() * 10000 + (date.getMonth() + 1) * 100 + date.getDate();
const startOfDay = (date: Date): Date => new Date(date.getFullYear(), date.getMonth(), date.getDate());
/** Whole days from `from` to `to` (calendar days, local time). */
export const daysBetween = (from: Date, to: Date): number =>
  Math.round((startOfDay(to).getTime() - startOfDay(from).getTime()) / 86_400_000);

const HIDDEN_STATUSES = new Set(["DELETED"]);

/** Where one installment stands. Server flags win; the due date is the fallback. */
export function installmentStatus(row: FeeDueRow, today: Date): InstallmentStatus {
  const status = text(row.status).toUpperCase();
  if (status === "WAIVED") return "waived";
  if (status === "CANCELLED") return "cancelled";
  const balance = num(row.amount_due);
  if (status === "PAID" || balance <= 0) return "paid";
  const due = parseCalendarDate(row.due_date);
  const overdue = row.is_overdue === true || (row.is_overdue == null && !!due && dayKey(due) < dayKey(today));
  if (overdue) return "overdue";
  return num(row.amount_paid) > 0 ? "partly_paid" : "due";
}

const byDueDate = (a: { dueDate: Date | null; id: string }, b: { dueDate: Date | null; id: string }) => {
  if (a.dueDate && b.dueDate) return a.dueDate.getTime() - b.dueDate.getTime() || a.id.localeCompare(b.id);
  if (a.dueDate) return -1;
  if (b.dueDate) return 1;
  return a.id.localeCompare(b.id);
};

/**
 * Groups the dues into fee plans, each with its installments in due-date order.
 * Rows without an id are dropped; deleted bills are never shown.
 */
export function buildFeePlans(
  rows: readonly FeeDueRow[] | null | undefined,
  today: Date,
  planNames: Readonly<Record<string, string>> = {}
): FeePlan[] {
  const plans = new Map<string, { name: string; items: Installment[] }>();
  for (const row of rows ?? []) {
    if (!row || typeof row !== "object" || !text(row.id)) continue;
    if (HIDDEN_STATUSES.has(text(row.status).toUpperCase())) continue;
    const planId = text(row.user_plan_id) || "unknown";
    const amount = money(num(row.amount_expected));
    const paid = money(num(row.amount_paid));
    const status = installmentStatus(row, today);
    // The server's amount_due already has any approved concession or late fee in it.
    const serverDue = money(num(row.amount_due));
    const settled = status === "waived" || status === "cancelled";
    const payable = settled ? paid : money(serverDue + paid);
    const balance = settled ? 0 : Math.max(0, serverDue);
    const dueDate = parseCalendarDate(row.due_date);
    const item: Installment = {
      id: row.id,
      planId,
      feeType: text(row.fee_type_name) || text(row.fee_type_code),
      number: 0,
      of: 0,
      dueDate,
      amount,
      adjustment: settled ? 0 : money(payable - amount),
      adjustmentReason: text(row.adjustment_reason),
      payable,
      paid,
      balance,
      status,
      daysOverdue: status === "overdue" ? Math.max(num(row.days_overdue), dueDate ? daysBetween(dueDate, today) : 0) : 0,
    };
    const plan = plans.get(planId) ?? { name: "", items: [] };
    if (!plan.name) plan.name = text(row.cpo_name);
    plan.items.push(item);
    plans.set(planId, plan);
  }
  const out: FeePlan[] = [];
  for (const [id, plan] of plans) {
    plan.items.sort(byDueDate);
    const perType = new Map<string, Installment[]>();
    for (const item of plan.items) {
      const list = perType.get(item.feeType) ?? [];
      list.push(item);
      perType.set(item.feeType, list);
    }
    for (const list of perType.values()) {
      list.forEach((item, index) => {
        item.number = index + 1;
        item.of = list.length;
      });
    }
    out.push({ id, name: plan.name || text(planNames[id]), installments: plan.items });
  }
  // Plans with money still owed first; otherwise by their earliest due date.
  return out.sort((a, b) => {
    const owedA = planOutstanding(a) > 0 ? 0 : 1;
    const owedB = planOutstanding(b) > 0 ? 0 : 1;
    if (owedA !== owedB) return owedA - owedB;
    const firstA = a.installments[0];
    const firstB = b.installments[0];
    return firstA && firstB ? byDueDate(firstA, firstB) : 0;
  });
}

export const planOutstanding = (plan: FeePlan): number =>
  money(plan.installments.reduce((sum, item) => sum + item.balance, 0));

/** Total, paid, outstanding, overdue and what falls due next, over some installments. */
export function summarise(installments: readonly Installment[], currency: string): FeeSummary {
  let total = 0;
  let paid = 0;
  let outstanding = 0;
  let overdue = 0;
  let nextDueDate: Date | null = null;
  let nextDueAmount = 0;
  for (const item of installments) {
    total += item.payable;
    paid += item.paid;
    outstanding += item.balance;
    if (item.status === "overdue") overdue += item.balance;
    if ((item.status === "due" || item.status === "partly_paid") && item.dueDate) {
      const key = dayKey(item.dueDate);
      const current = nextDueDate ? dayKey(nextDueDate) : Infinity;
      if (key < current) {
        nextDueDate = item.dueDate;
        nextDueAmount = item.balance;
      } else if (key === current) {
        nextDueAmount += item.balance;
      }
    }
  }
  return {
    currency,
    total: money(total),
    paid: money(paid),
    outstanding: money(outstanding),
    overdue: money(overdue),
    nextDueDate,
    nextDueAmount: money(nextDueAmount),
  };
}

/** The server's own fallback when a plan's invite names no currency. */
export const DEFAULT_CURRENCY = "INR";

export function planCurrency(details: PlanDetailsRow | null | undefined): string {
  const code = text(details?.enroll_invite?.currency).toUpperCase();
  return /^[A-Z]{3}$/.test(code) ? code : DEFAULT_CURRENCY;
}

/** One summary per currency (nearly always one), largest outstanding first. */
export function summariseByCurrency(
  plans: readonly FeePlan[],
  currencyOf: (planId: string) => string
): FeeSummary[] {
  const byCurrency = new Map<string, Installment[]>();
  for (const plan of plans) {
    const currency = currencyOf(plan.id);
    byCurrency.set(currency, [...(byCurrency.get(currency) ?? []), ...plan.installments]);
  }
  return [...byCurrency.entries()]
    .map(([currency, items]) => summarise(items, currency))
    .sort((a, b) => b.outstanding - a.outstanding);
}

/* ── Choosing what to pay ──────────────────────────────────────────────── */

/** A plan's installments that still have money owed, oldest due date first (the order payments settle them in). */
export function payableInstallments(plan: FeePlan): Installment[] {
  return plan.installments.filter((item) => item.balance > 0 && item.status !== "waived" && item.status !== "cancelled");
}

const dueKey = (item: Installment): number => (item.dueDate ? dayKey(item.dueDate) : Infinity);

/**
 * What is ticked when the plan opens: everything overdue plus the next
 * installment to fall due (with anything else due that same day).
 */
export function defaultSelection(plan: FeePlan): string[] {
  const payable = payableInstallments(plan);
  const next = payable.find((item) => item.status !== "overdue");
  const lastOverdue = [...payable].reverse().find((item) => item.status === "overdue");
  const upTo = next ?? lastOverdue;
  return upTo ? selectUpTo(plan, upTo.id) : [];
}

/** Every payable installment due on or before the given one's due date. */
export function selectUpTo(plan: FeePlan, installmentId: string): string[] {
  const payable = payableInstallments(plan);
  const target = payable.find((item) => item.id === installmentId);
  if (!target) return [];
  const limit = dueKey(target);
  return payable.filter((item) => dueKey(item) <= limit).map((item) => item.id);
}

/**
 * Ticking or unticking one installment. Because a payment settles the oldest
 * installments first, ticking one also ticks everything due on or before it,
 * and unticking one also unticks everything due on or after it.
 */
export function toggleInstallment(plan: FeePlan, selected: readonly string[], installmentId: string): string[] {
  const payable = payableInstallments(plan);
  const target = payable.find((item) => item.id === installmentId);
  if (!target) return normaliseSelection(plan, selected);
  if (!selected.includes(installmentId)) return selectUpTo(plan, installmentId);
  const limit = dueKey(target);
  return payable.filter((item) => dueKey(item) < limit).map((item) => item.id);
}

/**
 * A selection made safe to send: only this plan's payable installments, and
 * always "oldest first up to some date" (anything else would not be what the
 * payment settles). Ids from another plan are simply not part of it.
 */
export function normaliseSelection(plan: FeePlan, selected: readonly string[]): string[] {
  const payable = payableInstallments(plan);
  const chosen = payable.filter((item) => selected.includes(item.id));
  if (!chosen.length) return [];
  const limit = Math.max(...chosen.map(dueKey));
  return payable.filter((item) => dueKey(item) <= limit).map((item) => item.id);
}

/** True when every id is a payable installment of this one plan (the server refuses anything else). */
export function isOnePlanSelection(plan: FeePlan, selected: readonly string[]): boolean {
  if (!selected.length) return false;
  const payable = new Set(payableInstallments(plan).map((item) => item.id));
  return selected.every((id) => payable.has(id));
}

export function selectionTotal(plan: FeePlan, selected: readonly string[]): number {
  return money(plan.installments.filter((item) => selected.includes(item.id)).reduce((sum, item) => sum + item.balance, 0));
}

/* ── Paying online ─────────────────────────────────────────────────────── */

export type OnlinePay =
  /** The plan can be paid online here. */
  | { kind: "online"; vendor: "RAZORPAY" }
  /** The institute takes this plan's fees at the centre (no gateway, or one that cannot settle installments). */
  | { kind: "centre" }
  /** Not known yet / could not be read: no Pay button, no wrong promise. */
  | { kind: "unknown" };

/**
 * How a plan's fees can be paid. Only Razorpay: it is the one gateway whose
 * confirmation the server applies to installments. Paying through any other
 * would take the money and leave the installments unpaid.
 */
export function onlinePayFor(details: PlanDetailsRow | null | undefined, loaded: boolean): OnlinePay {
  if (!loaded) return { kind: "unknown" };
  if (!details) return { kind: "unknown" };
  const vendor = text(details.enroll_invite?.vendor).toUpperCase();
  if (vendor === "RAZORPAY") return { kind: "online", vendor: "RAZORPAY" };
  return { kind: "centre" };
}

export interface RazorpayOrder {
  keyId: string;
  orderId: string;
  /** In the currency's smallest unit (paise), as Razorpay wants it. */
  amountMinor: number;
  currency: string;
  /** Our payment log: what the confirmation is checked against. */
  paymentLogId: string;
}

/** Reads PaymentResponseDTO from pay-installments. Null when it is not a usable Razorpay order. */
export function readRazorpayOrder(response: unknown): RazorpayOrder | null {
  if (!response || typeof response !== "object") return null;
  const body = response as { order_id?: unknown; response_data?: unknown };
  const data = body.response_data && typeof body.response_data === "object" ? (body.response_data as Record<string, unknown>) : {};
  const keyId = text(data.razorpayKeyId);
  const orderId = text(data.razorpayOrderId);
  const paymentLogId = text(body.order_id);
  const amountMinor = num(data.amount);
  if (!keyId || !orderId || !paymentLogId || !(amountMinor > 0)) return null;
  return { keyId, orderId, amountMinor, currency: text(data.currency).toUpperCase() || DEFAULT_CURRENCY, paymentLogId };
}

export type PaymentOutcome = "paid" | "failed" | "pending";

/** Reads PaymentLogDTO.payment_status the way the rest of the app does. */
export function paymentOutcome(log: unknown): PaymentOutcome {
  if (!log || typeof log !== "object") return "pending";
  const d = log as Record<string, unknown>;
  const status = text(d.payment_status ?? d.status).toUpperCase();
  if (["PAID", "SUCCESS", "COMPLETED", "FLAGGED"].includes(status)) return "paid";
  if (["FAILED", "CANCELLED", "USER_DROPPED"].includes(status)) return "failed";
  return "pending";
}

/** A payment the gateway took but the server has not confirmed yet, remembered across a reload. */
export interface PendingPayment {
  planId: string;
  paymentLogId: string;
  amount: number;
  currency: string;
  at: number;
}

/** After this long an unconfirmed payment no longer blocks paying again. */
export const PENDING_PAYMENT_TTL_MS = 30 * 60 * 1000;

export function parsePendingPayments(raw: unknown, now: number): PendingPayment[] {
  if (typeof raw !== "string" || !raw) return [];
  let list: unknown;
  try {
    list = JSON.parse(raw);
  } catch {
    return [];
  }
  if (!Array.isArray(list)) return [];
  return list.filter(
    (p): p is PendingPayment =>
      !!p &&
      typeof p === "object" &&
      !!text((p as PendingPayment).planId) &&
      !!text((p as PendingPayment).paymentLogId) &&
      typeof (p as PendingPayment).at === "number" &&
      now - (p as PendingPayment).at < PENDING_PAYMENT_TTL_MS &&
      now - (p as PendingPayment).at >= 0
  );
}

/* ── Receipts ──────────────────────────────────────────────────────────── */

export type ReceiptMode = "online" | "cash" | "cheque" | "bank" | "upi" | "card" | "other" | null;

export interface Receipt {
  id: string;
  number: string;
  date: Date | null;
  amount: number;
  currency: string;
  /** What it was for, e.g. "Tuition fee, Transport". */
  description: string;
  mode: ReceiptMode;
  canDownload: boolean;
}

const MODE_WORDS: [RegExp, Exclude<ReceiptMode, null>][] = [
  [/CASH/, "cash"],
  [/CHEQUE|CHECK|DD|DRAFT/, "cheque"],
  [/UPI/, "upi"],
  [/CARD/, "card"],
  [/BANK|NEFT|RTGS|IMPS|TRANSFER/, "bank"],
  [/ONLINE/, "online"],
];

/** How a payment was made, from its payment log: a gateway means online; otherwise the recorded mode. */
export function modeOfPaymentLog(log: { vendor?: string | null; payment_mode?: string | null } | undefined): ReceiptMode {
  if (!log) return null;
  const mode = text(log.payment_mode).toUpperCase();
  if (mode) {
    for (const [pattern, name] of MODE_WORDS) if (pattern.test(mode)) return name;
    return "other";
  }
  const vendor = text(log.vendor).toUpperCase();
  if (!vendor) return null;
  if (["MANUAL", "OFFLINE", "CASH"].includes(vendor)) return "other";
  return "online";
}

/**
 * Receipts, newest first. The receipt itself does not say how it was paid, so
 * the mode is looked up through the installment it covers: the payment put
 * against that installment nearest in time to the receipt. When that cannot be
 * told, the mode is left out rather than guessed.
 */
export function buildReceipts(
  invoices: readonly InvoiceReceiptRow[] | null | undefined,
  ledger: readonly LedgerRow[] | null | undefined,
  plans: readonly (PlanDetailsRow | null | undefined)[]
): Receipt[] {
  const logs = new Map<string, { vendor?: string | null; payment_mode?: string | null }>();
  for (const plan of plans) for (const log of plan?.payment_logs ?? []) if (log?.id) logs.set(log.id, log);
  const out: Receipt[] = [];
  for (const invoice of invoices ?? []) {
    if (!invoice || !text(invoice.invoice_id)) continue;
    if (["CANCELLED", "VOID", "VOIDED", "DRAFT"].includes(text(invoice.status).toUpperCase())) continue;
    const date = parseServerDate(invoice.invoice_date) ?? parseServerDate(invoice.created_at);
    const lines = (invoice.line_items ?? []).filter(Boolean);
    const sourceIds = new Set(lines.map((line) => text(line.source_id)).filter(Boolean));
    let mode: ReceiptMode = null;
    let nearest = Infinity;
    for (const row of ledger ?? []) {
      if (!row || !sourceIds.has(text(row.student_fee_payment_id)) || !text(row.payment_log_id)) continue;
      const at = parseServerDate(row.created_at);
      const gap = date && at ? Math.abs(at.getTime() - date.getTime()) : 0;
      if (gap < nearest) {
        nearest = gap;
        mode = modeOfPaymentLog(logs.get(text(row.payment_log_id)));
      }
    }
    const names = [...new Set(lines.map((line) => text(line.fee_type_name)).filter(Boolean))];
    out.push({
      id: invoice.invoice_id,
      number: text(invoice.invoice_number),
      date,
      amount: money(invoice.amount_paid_now != null ? num(invoice.amount_paid_now) : num(invoice.total_amount)),
      currency: /^[A-Za-z]{3}$/.test(text(invoice.currency)) ? text(invoice.currency).toUpperCase() : DEFAULT_CURRENCY,
      description: names.join(", "),
      mode,
      canDownload: !!text(invoice.pdf_file_id),
    });
  }
  return out.sort((a, b) => (b.date?.getTime() ?? 0) - (a.date?.getTime() ?? 0));
}

/* ── Dashboard card ────────────────────────────────────────────────────── */

export interface DueSoon {
  currency: string;
  overdue: number;
  /** Due today or within the window, not counting what is already overdue. */
  dueSoon: number;
  /** The earliest date in the window. */
  dueSoonDate: Date | null;
}

/** What needs attention now: anything overdue, and anything due within `days` days. One entry per currency. */
export function dueSoonByCurrency(
  plans: readonly FeePlan[],
  currencyOf: (planId: string) => string,
  today: Date,
  days = 7
): DueSoon[] {
  const out = new Map<string, DueSoon>();
  for (const plan of plans) {
    const currency = currencyOf(plan.id);
    const entry = out.get(currency) ?? { currency, overdue: 0, dueSoon: 0, dueSoonDate: null };
    for (const item of plan.installments) {
      if (item.status === "overdue") entry.overdue = money(entry.overdue + item.balance);
      else if ((item.status === "due" || item.status === "partly_paid") && item.dueDate) {
        const inDays = daysBetween(today, item.dueDate);
        if (inDays >= 0 && inDays <= days) {
          entry.dueSoon = money(entry.dueSoon + item.balance);
          if (!entry.dueSoonDate || item.dueDate < entry.dueSoonDate) entry.dueSoonDate = item.dueDate;
        }
      }
    }
    out.set(currency, entry);
  }
  return [...out.values()].filter((entry) => entry.overdue > 0 || entry.dueSoon > 0);
}

/* ── Institute switch ──────────────────────────────────────────────────── */

export const FEES_TAB_ID = "fees";

/**
 * True only when the institute has switched Fees ON for students: `fees.visible`
 * saved as exactly true in Student Display settings. Anything else — never
 * saved, saved as false, settings not loaded or unreadable — is off.
 */
export function isFeesEnabledBySettings(settings: unknown): boolean {
  const fees = (settings as { fees?: unknown } | null | undefined)?.fees;
  return !!fees && typeof fees === "object" && (fees as { visible?: unknown }).visible === true;
}
