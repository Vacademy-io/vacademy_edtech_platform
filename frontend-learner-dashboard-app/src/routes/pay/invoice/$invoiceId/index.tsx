import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useRef } from "react";
import { useQuery } from "@tanstack/react-query";
import axios from "axios";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import {
  Receipt,
  CalendarBlank,
  CreditCard,
  SpinnerGap,
  CheckCircle,
  Warning,
} from "@phosphor-icons/react";
import {
  GET_INVOICE_PUBLIC,
  INITIATE_INVOICE_PAYMENT,
  PUBLIC_INSTITUTE_BRANDING_URL,
} from "@/constants/urls";
import { getPublicUrlWithoutLogin } from "@/services/upload_file";
import { useTheme } from "@/providers/theme/theme-provider";
import { getCurrencySymbol } from "@/utils/currency";
import { initPublicTracking, trackPublic } from "@/lib/public-tracking";
import {
  PublicInvoiceCardFields,
  PublicInvoiceRazorpay,
  usePublicInvoiceGateway,
  type PaymentResponseDTO,
} from "@/components/common/invoice-payment/public-invoice-gateway";
import { useTranslation } from "react-i18next";

// ── Types ──────────────────────────────────────────────────────────────────────

interface InvoiceLineItem {
  id: string;
  item_type: string;
  description: string;
  quantity: number;
  unit_price: number;
  amount: number;
}

interface InvoiceDTO {
  id: string;
  invoice_number: string;
  user_id: string;
  institute_id: string;
  invoice_date: string;
  due_date: string;
  subtotal: number;
  discount_amount: number;
  tax_amount: number;
  total_amount: number;
  currency: string;
  status: string;
  pdf_file_id: string | null;
  pdf_url: string | null;
  tax_included: boolean;
  created_at: string;
  updated_at: string;
  line_items: InvoiceLineItem[];
}

interface InstituteBranding {
  institute_id: string;
  institute_name: string;
  logo_file_id: string | null;
  institute_theme_code: string | null;
}

// ── Route definition ───────────────────────────────────────────────────────────

import { z } from "zod";

// Optional in-app path to return to after payment (e.g. the live-class
// registration page) — forwarded to /payment-result which renders a
// "Continue" action on success.
const invoicePaySearchSchema = z.object({
  redirect: z.string().optional(),
});

export const Route = createFileRoute("/pay/invoice/$invoiceId/")({
  validateSearch: invoicePaySearchSchema,
  component: InvoicePaymentPage,
});

// ── Currency helpers ───────────────────────────────────────────────────────────

function formatCurrency(amount: number, currency: string): string {
  const symbol = getCurrencySymbol(currency);
  return `${symbol}${amount.toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

function formatDate(iso: string): string {
  const d = new Date(iso);
  if (isNaN(d.getTime())) return iso;
  return d.toLocaleDateString("en-IN", {
    day: "2-digit",
    month: "short",
    year: "numeric",
  });
}

function isOverdue(dueDateIso: string): boolean {
  const due = new Date(dueDateIso);
  return !isNaN(due.getTime()) && due < new Date();
}

// ── Page Component ─────────────────────────────────────────────────────────────

function InvoicePaymentPage() {
  const { t } = useTranslation("miscRoutesB");
  const { invoiceId } = Route.useParams();
  const { redirect } = Route.useSearch();
  const redirectParam = redirect
    ? `&redirect=${encodeURIComponent(redirect)}`
    : "";
  const { setPrimaryColor } = useTheme();

  // Fetch invoice publicly (no auth)
  const {
    data: invoice,
    isLoading,
    isError,
  } = useQuery<InvoiceDTO>({
    queryKey: ["invoice-public", invoiceId],
    queryFn: async () => {
      const resp = await axios.get(GET_INVOICE_PUBLIC(invoiceId));
      return resp.data as InvoiceDTO;
    },
    enabled: !!invoiceId,
    retry: 1,
    staleTime: 60_000,
  });

  const gateway = usePublicInvoiceGateway({
    instituteId: invoice?.institute_id,
    enabled: invoice?.status !== "PAID",
    redirectParam,
  });
  const { isPaying, paymentInitiated } = gateway;

  // Fetch institute branding once institute_id is known
  const { data: branding } = useQuery<InstituteBranding>({
    queryKey: ["institute-branding-public", invoice?.institute_id],
    queryFn: async () => {
      const resp = await axios.get(
        `${PUBLIC_INSTITUTE_BRANDING_URL}/${invoice!.institute_id}`
      );
      return resp.data as InstituteBranding;
    },
    enabled: !!invoice?.institute_id,
    staleTime: 60_000 * 60,
  });

  // Fetch logo URL without auth (public page)
  const { data: logoUrl } = useQuery<string>({
    queryKey: ["institute-logo-public", branding?.logo_file_id],
    queryFn: () => getPublicUrlWithoutLogin(branding!.logo_file_id),
    enabled: !!branding?.logo_file_id,
    staleTime: 60_000 * 60 * 24,
  });

  // Analytics: opened → pay clicked → paid. "Paid" is reported by the
  // payment-result page every invoice payment ends on, once the server
  // confirms it, so a declined or abandoned card is never counted as revenue.
  const invoiceViewTracked = useRef(false);
  useEffect(() => {
    if (!invoice?.institute_id || invoiceViewTracked.current) return;
    invoiceViewTracked.current = true;
    initPublicTracking({
      instituteId: invoice.institute_id,
      pageType: "invoice_payment",
      entityId: invoiceId,
      entityName: invoice.invoice_number,
    });
    trackPublic({
      name: "invoice_view",
      params: {
        value: invoice.total_amount,
        currency: invoice.currency,
        invoice_status: invoice.status,
        overdue: isOverdue(invoice.due_date) && invoice.status !== "PAID",
      },
    });
  }, [invoice, invoiceId]);

  // Apply institute theme colour
  useEffect(() => {
    if (branding?.institute_theme_code) {
      setPrimaryColor(branding.institute_theme_code);
    }
  }, [branding?.institute_theme_code]);

  // ── Pay handler ────────────────────────────────────────────────────────────
  const handlePay = () => {
    if (!invoice) return;
    void gateway.pay({
      amount: invoice.total_amount,
      currency: invoice.currency,
      initiate: async (vendorBody) => {
        const resp = await axios.post<PaymentResponseDTO>(
          INITIATE_INVOICE_PAYMENT(invoiceId),
          vendorBody,
          { params: { instituteId: invoice.institute_id } }
        );
        return resp.data;
      },
    });
  };

  // ── Shared outer wrapper ───────────────────────────────────────────────────
  const PageShell = ({ children }: { children: React.ReactNode }) => (
    <div className="fixed inset-0 overflow-y-auto bg-muted/40 flex flex-col items-center justify-center p-4">
      {children}
    </div>
  );

  // ── Loading state ──────────────────────────────────────────────────────────
  if (isLoading) {
    return (
      <PageShell>
        <div className="w-full max-w-md space-y-3">
          <div className="flex items-center gap-3 justify-center mb-2">
            <Skeleton className="h-10 w-10 rounded-full" />
            <Skeleton className="h-5 w-36" />
          </div>
          <div className="bg-card rounded-2xl border border-border shadow-sm overflow-hidden">
            <div className="bg-primary-50 border-b border-border px-6 py-5 space-y-2">
              <Skeleton className="h-5 w-40" />
              <Skeleton className="h-4 w-28" />
            </div>
            <div className="px-6 py-5 space-y-3">
              <Skeleton className="h-4 w-full" />
              <Skeleton className="h-4 w-full" />
              <Skeleton className="h-4 w-3/4" />
              <Skeleton className="h-px w-full mt-4" />
              <Skeleton className="h-5 w-32 ms-auto" />
              <Skeleton className="h-10 w-full mt-4" />
            </div>
          </div>
        </div>
      </PageShell>
    );
  }

  // ── Error / not found state ────────────────────────────────────────────────
  if (isError || !invoice) {
    return (
      <PageShell>
        <div className="w-full max-w-md bg-card rounded-2xl border border-border shadow-sm p-8 text-center space-y-4">
          <div className="w-14 h-14 rounded-full bg-danger-50 flex items-center justify-center mx-auto">
            <Receipt size={28} className="text-danger-500" weight="duotone" />
          </div>
          <h1 className="text-h3 text-foreground font-semibold">
            {t("payInvoice.notFound.title")}
          </h1>
          <p className="text-body text-muted-foreground">
            {t("payInvoice.notFound.description")}
          </p>
        </div>
      </PageShell>
    );
  }

  // ── Payment initiated state ────────────────────────────────────────────────
  if (paymentInitiated) {
    return (
      <PageShell>
        <div className="w-full max-w-md bg-card rounded-2xl border border-border shadow-sm p-8 text-center space-y-4">
          <div className="w-14 h-14 rounded-full bg-success-50 flex items-center justify-center mx-auto">
            <CheckCircle size={28} className="text-success-500" weight="duotone" />
          </div>
          <h1 className="text-h3 text-foreground font-semibold">
            {t("payInvoice.initiated.title")}
          </h1>
          <p className="text-body text-muted-foreground">
            {t("payInvoice.initiated.description")}
          </p>
        </div>
      </PageShell>
    );
  }

  const overdue = isOverdue(invoice.due_date) && invoice.status !== "PAID";
  const instituteName = branding?.institute_name;

  // ── Main page ──────────────────────────────────────────────────────────────
  return (
    <PageShell>
      <div className="w-full max-w-md space-y-4">
        {/* ── Institute branding header ────────────────────────────────── */}
        <div className="flex flex-col items-center gap-2 text-center">
          {logoUrl ? (
            <img
              src={logoUrl}
              alt={instituteName ?? t("payInvoice.defaultLogoAlt")}
              className="h-12 w-auto max-w-40 object-contain"
            />
          ) : (
            <div className="w-10 h-10 rounded-full bg-primary-100 flex items-center justify-center">
              <Receipt size={20} className="text-primary-500" weight="duotone" />
            </div>
          )}
          {instituteName && (
            <p className="text-subtitle font-semibold text-foreground">
              {instituteName}
            </p>
          )}
        </div>

        {/* ── Invoice card ──────────────────────────────────────────────── */}
        <div className="bg-card rounded-2xl border border-border shadow-sm overflow-hidden">
          {/* Card header */}
          <div className="bg-primary-50 border-b border-border px-6 py-4 flex items-center gap-3">
            <div className="min-w-0">
              <h1 className="text-subtitle font-semibold text-foreground leading-tight">
                {t("payInvoice.header.title")}
              </h1>
              <p className="text-caption text-muted-foreground mt-0.5 truncate">
                {invoice.invoice_number}
              </p>
            </div>
          </div>

          {/* Card body */}
          <div className="px-6 py-5 space-y-5">
            {/* Line items table */}
            <div className="space-y-0 border border-border rounded-xl overflow-hidden">
              {/* Table header — hidden on mobile, shown on sm+ */}
              <div className="hidden sm:grid grid-cols-12 gap-2 bg-muted px-3 py-2">
                <span className="col-span-5 text-caption font-medium text-muted-foreground">
                  {t("payInvoice.table.description")}
                </span>
                <span className="col-span-2 text-caption font-medium text-muted-foreground text-end">
                  {t("payInvoice.table.qty")}
                </span>
                <span className="col-span-2 text-caption font-medium text-muted-foreground text-end">
                  {t("payInvoice.table.unit")}
                </span>
                <span className="col-span-3 text-caption font-medium text-muted-foreground text-end">
                  {t("payInvoice.table.amount")}
                </span>
              </div>
              {/* Mobile-only table header */}
              <div className="grid grid-cols-2 bg-muted px-3 py-2 sm:hidden">
                <span className="text-caption font-medium text-muted-foreground">
                  {t("payInvoice.table.description")}
                </span>
                <span className="text-caption font-medium text-muted-foreground text-end">
                  {t("payInvoice.table.amount")}
                </span>
              </div>

              {invoice.line_items.map((item, idx) => (
                <div
                  key={item.id}
                  className={cn(
                    "border-t border-border",
                    idx === 0 && "border-t-0"
                  )}
                >
                  {/* Mobile layout: description + qty/unit on left, amount on right */}
                  <div className="flex items-start justify-between gap-3 px-3 py-2.5 sm:hidden">
                    <div className="min-w-0">
                      <p className="text-body text-foreground break-words leading-snug">
                        {item.description}
                      </p>
                      <p className="text-caption text-muted-foreground mt-0.5 tabular-nums">
                        {item.quantity} × {formatCurrency(item.unit_price, invoice.currency)}
                      </p>
                    </div>
                    <span className="text-body text-foreground tabular-nums font-medium shrink-0">
                      {formatCurrency(item.amount, invoice.currency)}
                    </span>
                  </div>
                  {/* Desktop layout: 4-column grid */}
                  <div className="hidden sm:grid grid-cols-12 gap-2 px-3 py-2.5">
                    <span className="col-span-5 text-body text-foreground break-words leading-snug">
                      {item.description}
                    </span>
                    <span className="col-span-2 text-body text-muted-foreground text-end tabular-nums">
                      {item.quantity}
                    </span>
                    <span className="col-span-2 text-body text-muted-foreground text-end tabular-nums">
                      {formatCurrency(item.unit_price, invoice.currency)}
                    </span>
                    <span className="col-span-3 text-body text-foreground text-end tabular-nums font-medium">
                      {formatCurrency(item.amount, invoice.currency)}
                    </span>
                  </div>
                </div>
              ))}

              {/* Subtotal */}
              <div className="flex justify-between px-3 py-2.5 border-t border-border bg-muted/50">
                <span className="text-body text-muted-foreground">{t("payInvoice.table.subtotal")}</span>
                <span className="text-body text-foreground tabular-nums">
                  {formatCurrency(invoice.subtotal, invoice.currency)}
                </span>
              </div>

              {/* Discount */}
              {invoice.discount_amount > 0 && (
                <div className="flex justify-between px-3 py-2.5 border-t border-border">
                  <span className="text-body text-success-500">{t("payInvoice.table.discount")}</span>
                  <span className="text-body text-success-500 tabular-nums">
                    -{formatCurrency(invoice.discount_amount, invoice.currency)}
                  </span>
                </div>
              )}

              {/* Tax */}
              {invoice.tax_amount > 0 && (
                <div className="flex justify-between px-3 py-2.5 border-t border-border">
                  <span className="text-body text-muted-foreground">{t("payInvoice.table.tax")}</span>
                  <span className="text-body text-foreground tabular-nums">
                    {formatCurrency(invoice.tax_amount, invoice.currency)}
                  </span>
                </div>
              )}

              {/* Total */}
              <div className="flex justify-between px-3 py-3 border-t border-border bg-primary-50">
                <span className="text-subtitle font-semibold text-foreground">{t("payInvoice.table.total")}</span>
                <span className="text-subtitle font-semibold text-primary-500 tabular-nums">
                  {formatCurrency(invoice.total_amount, invoice.currency)}
                </span>
              </div>
            </div>

            {/* Due date chip */}
            <div
              className={cn(
                "inline-flex items-center gap-1.5 px-3 py-1.5 rounded-full text-caption font-medium",
                overdue
                  ? "bg-warning-100 text-warning-700"
                  : "bg-muted text-muted-foreground"
              )}
            >
              {overdue ? (
                <Warning size={14} weight="fill" />
              ) : (
                <CalendarBlank size={14} weight="regular" />
              )}
              <span>{t("payInvoice.due.label", { date: formatDate(invoice.due_date) })}</span>
              {overdue && <span className="text-warning-600">{t("payInvoice.due.overdue")}</span>}
            </div>

            {/* Card entry for gateways that need it (Stripe / eWay) */}
            {invoice.status !== "PAID" && <PublicInvoiceCardFields gateway={gateway} />}

            {/* Action area */}
            <div className="space-y-2 pt-1">
              <Button
                className="w-full gap-2"
                size="lg"
                disabled={
                  isPaying ||
                  invoice.status === "PAID" ||
                  gateway.payBlockedByCardForm
                }
                onClick={handlePay}
              >
                {isPaying ? (
                  <>
                    <SpinnerGap size={18} className="animate-spin" weight="bold" />
                    {t("payInvoice.pay.processing")}
                  </>
                ) : invoice.status === "PAID" ? (
                  <>
                    <CheckCircle size={18} weight="fill" />
                    {t("payInvoice.pay.alreadyPaid")}
                  </>
                ) : (
                  <>
                    <CreditCard size={18} weight="regular" />
                    {t("payInvoice.pay.cta", {
                      amount: formatCurrency(invoice.total_amount, invoice.currency),
                    })}
                  </>
                )}
              </Button>

              <p className="text-center text-caption text-muted-foreground">
                {t("payInvoice.secured")}
              </p>
            </div>
          </div>
        </div>
      </div>

      {/* Hidden Razorpay form */}
      <PublicInvoiceRazorpay
        gateway={gateway}
        amount={invoice.total_amount}
        currency={invoice.currency}
        title={t("payInvoice.checkout.defaultTitle")}
        description={t("payInvoice.checkout.description", {
          invoiceNumber: invoice.invoice_number,
        })}
      />
    </PageShell>
  );
}
