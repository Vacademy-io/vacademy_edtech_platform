import { describe, expect, it } from "vitest";
import {
  PENDING_PAYMENT_TTL_MS,
  buildFeePlans,
  buildReceipts,
  daysBetween,
  defaultSelection,
  dueSoonByCurrency,
  installmentStatus,
  isFeesEnabledBySettings,
  isOnePlanSelection,
  modeOfPaymentLog,
  money,
  normaliseSelection,
  onlinePayFor,
  parsePendingPayments,
  parseServerDate,
  parseCalendarDate,
  paymentOutcome,
  payableInstallments,
  planCurrency,
  readRazorpayOrder,
  selectUpTo,
  selectionTotal,
  summarise,
  summariseByCurrency,
  toggleInstallment,
  type FeeDueRow,
} from "./fees-model";

const TODAY = new Date(2026, 10, 30); // 30 Nov 2026

// Rows exactly as StudentFeePaymentDTO serialises (snake_case).
const row = (id: string, over: Partial<FeeDueRow>): FeeDueRow => ({
  id,
  user_plan_id: "plan-a",
  cpo_id: "cpo-1",
  cpo_name: "Class 11 Science 2026-27",
  fee_type_name: "Tuition fee",
  fee_type_code: "TUITION",
  amount_expected: 10000,
  adjustment_amount: null,
  adjustment_reason: null,
  adjustment_type: null,
  adjustment_status: null,
  amount_paid: 0,
  due_date: "2026-12-10T00:00:00.000+00:00",
  status: "PENDING",
  amount_due: 10000,
  is_overdue: false,
  days_overdue: null,
  ...over,
});

const planA: FeeDueRow[] = [
  row("a1", { due_date: "2026-07-10T00:00:00.000+00:00", status: "PAID", amount_paid: 10000, amount_due: 0 }),
  // Overdue, with an approved concession of 1,500: 10,000 − 1,500 = 8,500 owed.
  row("a2", {
    due_date: "2026-10-10T00:00:00.000+00:00",
    adjustment_amount: 1500,
    adjustment_type: "CONCESSION",
    adjustment_status: "APPROVED",
    adjustment_reason: "Sibling concession",
    amount_due: 8500,
    is_overdue: true,
    days_overdue: 51,
  }),
  // Overdue and partly paid.
  row("a3", { due_date: "2026-11-10T00:00:00.000+00:00", status: "PARTIAL_PAID", amount_paid: 4000, amount_due: 6000, is_overdue: true, days_overdue: 20 }),
  row("a4", { due_date: "2026-12-10T00:00:00.000+00:00" }),
  row("a5", { due_date: "2027-01-10T00:00:00.000+00:00" }),
  row("t1", { fee_type_name: "Transport", fee_type_code: "BUS", amount_expected: 2000, amount_due: 2000, due_date: "2026-12-10T00:00:00.000+00:00" }),
];
const planB: FeeDueRow[] = [
  row("b1", { user_plan_id: "plan-b", cpo_name: "Hostel 2026-27", fee_type_name: "Hostel fee", fee_type_code: "HOSTEL", amount_expected: 30000, amount_paid: 30000, amount_due: 0, status: "PAID", due_date: "2026-06-01T00:00:00.000+00:00" }),
];

const plans = () => buildFeePlans([...planB, ...planA], TODAY);
const plan = () => plans().find((p) => p.id === "plan-a")!;

describe("installmentStatus", () => {
  it("reads paid, partly paid, due and overdue", () => {
    expect(installmentStatus(planA[0]!, TODAY)).toBe("paid");
    expect(installmentStatus(planA[1]!, TODAY)).toBe("overdue");
    expect(installmentStatus(planA[2]!, TODAY)).toBe("overdue");
    expect(installmentStatus(planA[3]!, TODAY)).toBe("due");
    expect(installmentStatus(row("x", { amount_paid: 2500, amount_due: 7500, status: "PARTIAL_PAID" }), TODAY)).toBe("partly_paid");
  });

  it("treats nothing left to pay as paid whatever the status says", () => {
    expect(installmentStatus(row("x", { status: "PENDING", amount_due: 0 }), TODAY)).toBe("paid");
    expect(installmentStatus(row("x", { status: "PENDING", amount_due: -5 }), TODAY)).toBe("paid");
  });

  it("knows waived and cancelled", () => {
    expect(installmentStatus(row("x", { status: "WAIVED" }), TODAY)).toBe("waived");
    expect(installmentStatus(row("x", { status: "CANCELLED" }), TODAY)).toBe("cancelled");
  });

  it("falls back to the due date only when the server sent no overdue flag", () => {
    const past = { due_date: "2026-11-01T00:00:00.000+00:00" };
    expect(installmentStatus(row("x", { ...past, is_overdue: null }), TODAY)).toBe("overdue");
    expect(installmentStatus(row("x", { ...past, is_overdue: false }), TODAY)).toBe("due");
    expect(installmentStatus(row("x", { due_date: null, is_overdue: null }), TODAY)).toBe("due");
  });
});

describe("buildFeePlans", () => {
  it("groups by plan, keeps due-date order, and puts the plan that owes money first", () => {
    const all = plans();
    expect(all.map((p) => [p.id, p.name])).toEqual([
      ["plan-a", "Class 11 Science 2026-27"],
      ["plan-b", "Hostel 2026-27"],
    ]);
    expect(plan().installments.map((i) => i.id)).toEqual(["a1", "a2", "a3", "a4", "t1", "a5"]);
  });

  it("numbers installments within a fee type", () => {
    const byId = Object.fromEntries(plan().installments.map((i) => [i.id, `${i.number}/${i.of}`]));
    expect(byId).toEqual({ a1: "1/5", a2: "2/5", a3: "3/5", a4: "4/5", a5: "5/5", t1: "1/1" });
  });

  it("shows a concession plainly: fee, change, what it costs, paid, balance", () => {
    const a2 = plan().installments.find((i) => i.id === "a2")!;
    expect(a2).toMatchObject({ amount: 10000, adjustment: -1500, adjustmentReason: "Sibling concession", payable: 8500, paid: 0, balance: 8500, status: "overdue", daysOverdue: 51 });
    const a3 = plan().installments.find((i) => i.id === "a3")!;
    expect(a3).toMatchObject({ amount: 10000, adjustment: 0, payable: 10000, paid: 4000, balance: 6000, status: "overdue" });
  });

  it("shows a late fee as a positive change and ignores one that is not approved", () => {
    const [late] = buildFeePlans([row("x", { adjustment_amount: 200, adjustment_type: "PENALTY", adjustment_status: "APPROVED", amount_due: 10200 })], TODAY)[0]!.installments;
    expect(late).toMatchObject({ adjustment: 200, payable: 10200, balance: 10200 });
    const [asked] = buildFeePlans([row("x", { adjustment_amount: 900, adjustment_type: "CONCESSION", adjustment_status: "PENDING", amount_due: 10000 })], TODAY)[0]!.installments;
    expect(asked).toMatchObject({ adjustment: 0, payable: 10000 });
  });

  it("counts a waived or cancelled installment as nothing to pay", () => {
    const [waived] = buildFeePlans([row("x", { status: "WAIVED", amount_due: 10000 })], TODAY)[0]!.installments;
    expect(waived).toMatchObject({ status: "waived", balance: 0, payable: 0 });
  });

  it("never throws on bad input and never shows deleted bills", () => {
    expect(buildFeePlans(null, TODAY)).toEqual([]);
    expect(buildFeePlans(undefined, TODAY)).toEqual([]);
    const messy = [null, 7, {}, { id: "" }, row("gone", { status: "DELETED" }), row("ok", { amount_expected: null, amount_due: null, due_date: "nonsense" })] as unknown as FeeDueRow[];
    const out = buildFeePlans(messy, TODAY);
    expect(out).toHaveLength(1);
    expect(out[0]!.installments.map((i) => i.id)).toEqual(["ok"]);
    expect(out[0]!.installments[0]).toMatchObject({ amount: 0, balance: 0, dueDate: null, status: "paid" });
  });

  it("names a plan from the invite when the fee plan has no name", () => {
    const out = buildFeePlans([row("x", { cpo_name: null })], TODAY, { "plan-a": "Admission 2026" });
    expect(out[0]!.name).toBe("Admission 2026");
  });
});

describe("summaries", () => {
  it("adds up total, paid, outstanding, overdue and the next due date", () => {
    const s = summarise(plan().installments, "INR");
    // payable: 10000 + 8500 + 10000 + 10000 + 10000 + 2000
    expect(s.total).toBe(50500);
    expect(s.paid).toBe(14000);
    expect(s.outstanding).toBe(36500);
    expect(s.overdue).toBe(14500);
    // Tuition and transport both fall due on 10 Dec.
    expect(s.nextDueDate?.getMonth()).toBe(11);
    expect(s.nextDueAmount).toBe(12000);
    expect(s.total - s.paid).toBe(s.outstanding);
  });

  it("has no next due date when everything is paid", () => {
    const s = summarise(plans().find((p) => p.id === "plan-b")!.installments, "INR");
    expect(s).toMatchObject({ total: 30000, paid: 30000, outstanding: 0, overdue: 0, nextDueDate: null, nextDueAmount: 0 });
  });

  it("keeps currencies apart", () => {
    const out = summariseByCurrency(plans(), (id) => (id === "plan-b" ? "USD" : "INR"));
    expect(out.map((s) => [s.currency, s.total, s.outstanding])).toEqual([
      ["INR", 50500, 36500],
      ["USD", 30000, 0],
    ]);
  });

  it("keeps money to two decimals", () => {
    expect(money(0.1 + 0.2)).toBe(0.3);
    expect(money(1.005)).toBe(1.01);
    const s = summarise(buildFeePlans([row("x", { amount_expected: 0.1, amount_due: 0.1 }), row("y", { amount_expected: 0.2, amount_due: 0.2 })], TODAY)[0]!.installments, "INR");
    expect(s.outstanding).toBe(0.3);
  });

  it("uses the invite's currency, else the server's default", () => {
    expect(planCurrency({ id: "p", enroll_invite: { currency: "usd" } })).toBe("USD");
    expect(planCurrency({ id: "p", enroll_invite: { currency: null } })).toBe("INR");
    expect(planCurrency({ id: "p", enroll_invite: { currency: "rupees" } })).toBe("INR");
    expect(planCurrency(null)).toBe("INR");
  });
});

describe("choosing what to pay", () => {
  it("offers only installments with money owed, oldest first", () => {
    expect(payableInstallments(plan()).map((i) => i.id)).toEqual(["a2", "a3", "a4", "t1", "a5"]);
  });

  it("starts with everything overdue plus the next due (and what shares its date)", () => {
    expect(defaultSelection(plan())).toEqual(["a2", "a3", "a4", "t1"]);
    expect(selectionTotal(plan(), defaultSelection(plan()))).toBe(8500 + 6000 + 10000 + 2000);
  });

  it("starts with the next due when nothing is overdue, and with nothing when all is paid", () => {
    const upcoming = buildFeePlans([row("n1", {}), row("n2", { due_date: "2027-01-10T00:00:00.000+00:00" })], TODAY)[0]!;
    expect(defaultSelection(upcoming)).toEqual(["n1"]);
    expect(defaultSelection(plans().find((p) => p.id === "plan-b")!)).toEqual([]);
  });

  it("ticking one ticks everything due on or before it", () => {
    expect(toggleInstallment(plan(), [], "a5")).toEqual(["a2", "a3", "a4", "t1", "a5"]);
    expect(toggleInstallment(plan(), [], "a3")).toEqual(["a2", "a3"]);
    expect(toggleInstallment(plan(), ["a2"], "t1")).toEqual(["a2", "a3", "a4", "t1"]);
  });

  it("unticking one unticks it and everything due on or after it", () => {
    const all = ["a2", "a3", "a4", "t1", "a5"];
    expect(toggleInstallment(plan(), all, "a4")).toEqual(["a2", "a3"]);
    expect(toggleInstallment(plan(), all, "a2")).toEqual([]);
    expect(toggleInstallment(plan(), all, "a5")).toEqual(["a2", "a3", "a4", "t1"]);
  });

  it("ignores an installment that cannot be paid", () => {
    expect(toggleInstallment(plan(), ["a2"], "a1")).toEqual(["a2"]);
    expect(toggleInstallment(plan(), ["a2"], "b1")).toEqual(["a2"]);
    expect(selectUpTo(plan(), "nope")).toEqual([]);
  });

  it("only ever sends installments of one plan, oldest first with no gaps", () => {
    expect(normaliseSelection(plan(), ["a4", "b1", "a1", "zzz"])).toEqual(["a2", "a3", "a4", "t1"]);
    expect(normaliseSelection(plan(), ["b1"])).toEqual([]);
    expect(isOnePlanSelection(plan(), ["a2", "a3"])).toBe(true);
    expect(isOnePlanSelection(plan(), ["a2", "b1"])).toBe(false);
    expect(isOnePlanSelection(plan(), ["a1"])).toBe(false);
    expect(isOnePlanSelection(plan(), [])).toBe(false);
  });
});

describe("paying online", () => {
  it("offers online payment only for a Razorpay plan", () => {
    expect(onlinePayFor({ id: "p", enroll_invite: { vendor: "RAZORPAY" } }, true)).toEqual({ kind: "online", vendor: "RAZORPAY" });
    expect(onlinePayFor({ id: "p", enroll_invite: { vendor: "razorpay" } }, true)).toEqual({ kind: "online", vendor: "RAZORPAY" });
    for (const vendor of ["STRIPE", "CASHFREE", "PHONEPE", "EWAY", "PAYPAL", "", null]) {
      expect(onlinePayFor({ id: "p", enroll_invite: { vendor } }, true)).toEqual({ kind: "centre" });
    }
    expect(onlinePayFor({ id: "p", enroll_invite: null }, true)).toEqual({ kind: "centre" });
  });

  it("promises nothing while the plan is not known", () => {
    expect(onlinePayFor(undefined, false)).toEqual({ kind: "unknown" });
    expect(onlinePayFor(null, true)).toEqual({ kind: "unknown" });
  });

  it("reads the Razorpay order from PaymentResponseDTO", () => {
    const response = {
      order_id: "plog-1",
      status: null,
      message: null,
      payment_type: null,
      response_data: { razorpayOrderId: "order_X", razorpayKeyId: "rzp_test_1", amount: 2650000, amountDue: 2650000, currency: "INR", status: "created" },
    };
    expect(readRazorpayOrder(response)).toEqual({ keyId: "rzp_test_1", orderId: "order_X", amountMinor: 2650000, currency: "INR", paymentLogId: "plog-1" });
  });

  it("refuses a response it cannot open a payment from", () => {
    expect(readRazorpayOrder(null)).toBeNull();
    expect(readRazorpayOrder({})).toBeNull();
    expect(readRazorpayOrder({ order_id: "plog", response_data: { razorpayOrderId: "o" } })).toBeNull();
    expect(readRazorpayOrder({ order_id: "plog", response_data: { razorpayOrderId: "o", razorpayKeyId: "k", amount: 0 } })).toBeNull();
    expect(readRazorpayOrder({ response_data: { razorpayOrderId: "o", razorpayKeyId: "k", amount: 100 } })).toBeNull();
    // A redirect gateway's answer is not a Razorpay order.
    expect(readRazorpayOrder({ order_id: "plog", response_data: { payment_url: "https://pay" } })).toBeNull();
  });

  it("classifies the payment log's status", () => {
    expect(paymentOutcome({ payment_status: "PAID" })).toBe("paid");
    expect(paymentOutcome({ payment_status: "FAILED" })).toBe("failed");
    expect(paymentOutcome({ payment_status: "PAYMENT_PENDING" })).toBe("pending");
    expect(paymentOutcome({ payment_status: null, status: "INITIATED" })).toBe("pending");
    expect(paymentOutcome(null)).toBe("pending");
  });

  it("remembers an unconfirmed payment for a while, and survives junk", () => {
    const now = 1_000_000_000;
    const fresh = { planId: "plan-a", paymentLogId: "plog-1", amount: 100, currency: "INR", at: now - 60_000 };
    const stale = { ...fresh, paymentLogId: "old", at: now - PENDING_PAYMENT_TTL_MS - 1 };
    expect(parsePendingPayments(JSON.stringify([fresh, stale, null, { planId: "x" }]), now)).toEqual([fresh]);
    for (const junk of [null, "", "{", "42", '{"a":1}']) expect(parsePendingPayments(junk, now)).toEqual([]);
  });
});

describe("receipts", () => {
  const invoices = [
    { invoice_id: "inv-1", invoice_number: "RCPT-0007", total_amount: 10000, amount_paid_now: 10000, currency: "INR", status: "PAID", pdf_file_id: "file-1", invoice_date: "2026-07-09T08:30:00", created_at: "2026-07-09T08:30:02", line_items: [{ source_id: "a1", fee_type_name: "Tuition fee", amount: 10000 }] },
    { invoice_id: "inv-2", invoice_number: "RCPT-0031", total_amount: 10000, amount_paid_now: 4000, currency: "INR", status: "PAID", pdf_file_id: null, invoice_date: "2026-11-12T10:00:00", created_at: "2026-11-12T10:00:00", line_items: [{ source_id: "a3", fee_type_name: "Tuition fee", amount: 4000 }] },
    { invoice_id: "inv-3", invoice_number: "X", status: "CANCELLED", total_amount: 5 },
  ];
  const ledger = [
    { id: "l1", payment_log_id: "plog-online", student_fee_payment_id: "a1", amount_allocated: 10000, allocation_type: "PAYMENT", created_at: "2026-07-09T08:30:01" },
    { id: "l2", payment_log_id: "plog-cash", student_fee_payment_id: "a3", amount_allocated: 4000, allocation_type: "PAYMENT", created_at: "2026-11-12T09:59:58" },
  ];
  const details = [{ id: "plan-a", payment_logs: [{ id: "plog-online", vendor: "RAZORPAY", payment_mode: null }, { id: "plog-cash", vendor: "MANUAL", payment_mode: "CASH" }] }];

  it("lists receipts newest first with number, amount, mode and whether a PDF exists", () => {
    const out = buildReceipts(invoices, ledger, details);
    expect(out.map((r) => [r.number, r.amount, r.mode, r.canDownload, r.description])).toEqual([
      ["RCPT-0031", 4000, "cash", false, "Tuition fee"],
      ["RCPT-0007", 10000, "online", true, "Tuition fee"],
    ]);
  });

  it("leaves the mode out when it cannot be told", () => {
    expect(buildReceipts(invoices, [], details).map((r) => r.mode)).toEqual([null, null]);
    expect(buildReceipts(invoices, ledger, []).map((r) => r.mode)).toEqual([null, null]);
    expect(buildReceipts(null, null, [])).toEqual([]);
  });

  it("names the mode from the payment log", () => {
    expect(modeOfPaymentLog({ vendor: "RAZORPAY" })).toBe("online");
    expect(modeOfPaymentLog({ vendor: "MANUAL", payment_mode: "CHEQUE" })).toBe("cheque");
    expect(modeOfPaymentLog({ payment_mode: "BANK_TRANSFER" })).toBe("bank");
    expect(modeOfPaymentLog({ payment_mode: "UPI" })).toBe("upi");
    expect(modeOfPaymentLog({ payment_mode: "BARTER" })).toBe("other");
    expect(modeOfPaymentLog({ vendor: "MANUAL" })).toBe("other");
    expect(modeOfPaymentLog({})).toBeNull();
    expect(modeOfPaymentLog(undefined)).toBeNull();
  });
});

describe("dashboard: what needs attention", () => {
  const currencyOf = () => "INR";

  it("reports overdue money and money due within seven days", () => {
    const soon = buildFeePlans([...planA, row("s1", { due_date: "2026-12-05T00:00:00.000+00:00", amount_expected: 700, amount_due: 700 })], TODAY);
    const [entry] = dueSoonByCurrency(soon, currencyOf, TODAY);
    expect(entry).toMatchObject({ currency: "INR", overdue: 14500, dueSoon: 700 });
    expect(entry!.dueSoonDate?.getDate()).toBe(5);
  });

  it("counts something due today, and nothing beyond the window", () => {
    const today = buildFeePlans([row("d0", { due_date: "2026-11-30T00:00:00.000+00:00" }), row("d9", { due_date: "2026-12-09T00:00:00.000+00:00" })], TODAY);
    expect(dueSoonByCurrency(today, currencyOf, TODAY)[0]).toMatchObject({ overdue: 0, dueSoon: 10000 });
  });

  it("says nothing when nothing is overdue or due soon", () => {
    expect(dueSoonByCurrency(buildFeePlans(planB, TODAY), currencyOf, TODAY)).toEqual([]);
    expect(dueSoonByCurrency(buildFeePlans([row("far", { due_date: "2027-03-01T00:00:00.000+00:00" })], TODAY), currencyOf, TODAY)).toEqual([]);
    expect(dueSoonByCurrency([], currencyOf, TODAY)).toEqual([]);
  });
});

describe("dates and the institute switch", () => {
  it("reads the server's date shapes", () => {
    expect(parseServerDate("2026-11-28T10:00:00Z")?.toISOString()).toBe("2026-11-28T10:00:00.000Z");
    expect(parseServerDate("2026-11-28T10:00:00")?.toISOString()).toBe("2026-11-28T10:00:00.000Z");
    expect(parseServerDate("2026-11-28T00:00:00.000+00:00")?.toISOString()).toBe("2026-11-28T00:00:00.000Z");
    expect(parseServerDate(Date.UTC(2026, 10, 28))?.toISOString()).toBe("2026-11-28T00:00:00.000Z");
    expect(parseServerDate([2026, 11, 28, 10, 0, 0])?.toISOString()).toBe("2026-11-28T10:00:00.000Z");
    for (const bad of [null, undefined, "", "soon", {}, Number.NaN, [2026]]) expect(parseServerDate(bad)).toBeNull();
  });

  it("reads a due date as that calendar day in every time zone", () => {
    const due = parseCalendarDate("2026-12-10T00:00:00.000+00:00")!;
    expect([due.getFullYear(), due.getMonth(), due.getDate()]).toEqual([2026, 11, 10]);
    expect(parseCalendarDate("2026-12-10")?.getDate()).toBe(10);
    expect(parseCalendarDate(null)).toBeNull();
  });

  it("counts calendar days", () => {
    expect(daysBetween(new Date(2026, 10, 30, 23), new Date(2026, 11, 1, 1))).toBe(1);
    expect(daysBetween(TODAY, TODAY)).toBe(0);
    expect(daysBetween(new Date(2026, 11, 7), TODAY)).toBe(-7);
  });

  it("is off unless the institute saved fees.visible as exactly true", () => {
    expect(isFeesEnabledBySettings({ fees: { visible: true } })).toBe(true);
    expect(isFeesEnabledBySettings({ fees: { visible: false } })).toBe(false);
    expect(isFeesEnabledBySettings({ sidebar: { tabs: [{ id: "fees", visible: true }] } })).toBe(false);
    for (const off of [null, undefined, {}, { fees: {} }, { fees: "yes" }, { fees: null }, { fees: { visible: "true" } }, { fees: { visible: 1 } }]) {
      expect(isFeesEnabledBySettings(off)).toBe(false);
    }
  });
});
