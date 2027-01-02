import { createFileRoute } from "@tanstack/react-router";
import { useEffect, useRef, type ReactNode } from "react";
import { useQuery } from "@tanstack/react-query";
import axios, { isAxiosError } from "axios";
import { z } from "zod";
import { useTranslation } from "react-i18next";
import {
  CalendarBlank,
  CheckCircle,
  ClockCountdown,
  CreditCard,
  LinkBreak,
  Receipt,
  SpinnerGap,
  Warning,
} from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import {
  GET_FEE_DUES_PUBLIC,
  INITIATE_FEE_DUES_PAYMENT,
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

// ── Types ──────────────────────────────────────────────────────────────────────

interface FeeDueItem {
  kind: string;
  invoice_id: string;
  invoice_number: string | null;
  description: string | null;
  amount: number;
  currency: string | null;
  /** yyyy-MM-dd */
  due_date: string | null;
  days_overdue: number | null;
  pay_link: string | null;
}

interface FeeDuesPublicDTO {
  institute_id: string;
  learner_name: string | null;
  items: FeeDueItem[];
  total_amount: number;
  currency: string | null;
}

interface InstituteBranding {
  institute_id: string;
  institute_name: string;
  logo_file_id: string | null;
  institute_theme_code: string | null;
}

// ── Route definition ───────────────────────────────────────────────────────────

const duesPaySearchSchema = z.object({
  instituteId: z.string().optional(),
});

export const Route = createFileRoute("/pay/dues/$ref/")({
  validateSearch: duesPaySearchSchema,
  component: FeeDuesPaymentPage,
});

// ── Helpers ────────────────────────────────────────────────────────────────────

function formatCurrency(amount: number, currency: string): string {
  const symbol = getCurrencySymbol(currency);
  return `${symbol}${amount.toLocaleString("en-IN", { minimumFractionDigits: 2, maximumFractionDigits: 2 })}`;
}

/** "yyyy-MM-dd" read as a local calendar day (no timezone shift). */
function formatDay(iso: string): string {
  const [y, m, d] = iso.split("-").map(Number);
  if (!y || !m || !d) return iso;
  return new Date(y, m - 1, d).toLocaleDateString("en-IN", {
    day: "2-digit",
    month: "short",
    year: "numeric",
  });
}

type LoadFailure = "not_found" | "expired" | "other";

function failureKind(error: unknown): LoadFailure {
  if (isAxiosError(error)) {
    if (error.response?.status === 410) return "expired";
    if (error.response?.status === 404 || error.response?.status === 400) return "not_found";
  }
  return "other";
}

function PageShell({ children }: { children: ReactNode }) {
  return (
    <div className="fixed inset-0 overflow-y-auto bg-muted/40 flex flex-col items-center justify-start sm:justify-center p-4 py-8">
      {children}
    </div>
  );
}

function StateCard({
  icon,
  tone,
  title,
  description,
  action,
}: {
  icon: ReactNode;
  tone: "danger" | "warning" | "success";
  title: string;
  description: string;
  action?: ReactNode;
}) {
  return (
    <div className="w-full max-w-md bg-card rounded-2xl border border-border shadow-sm p-8 text-center space-y-4">
      <div
        className={cn(
          "w-14 h-14 rounded-full flex items-center justify-center mx-auto",
          tone === "danger" && "bg-danger-50 text-danger-500",
          tone === "warning" && "bg-warning-50 text-warning-600",
          tone === "success" && "bg-success-50 text-success-500"
        )}
      >
        {icon}
      </div>
      <h1 className="text-h3 text-foreground font-semibold">{title}</h1>
      <p className="text-body text-muted-foreground">{description}</p>
      {action}
    </div>
  );
}

// ── Page Component ─────────────────────────────────────────────────────────────

function FeeDuesPaymentPage() {
  const { t } = useTranslation("miscRoutesB");
  const { ref } = Route.useParams();
  const { instituteId: instituteIdParam } = Route.useSearch();
  const { setPrimaryColor } = useTheme();

  // Fetch the dues publicly (no auth) — the ref in the link is the credential.
  const {
    data: dues,
    isLoading,
    isError,
    error,
    refetch,
    isRefetching,
  } = useQuery<FeeDuesPublicDTO>({
    queryKey: ["fee-dues-public", ref, instituteIdParam],
    queryFn: async () => {
      const resp = await axios.get(GET_FEE_DUES_PUBLIC(ref), {
        params: instituteIdParam ? { instituteId: instituteIdParam } : undefined,
      });
      return resp.data as FeeDuesPublicDTO;
    },
    enabled: !!ref,
    // A dead or expired link will not come back by retrying.
    retry: (count, err) => failureKind(err) === "other" && count < 1,
    staleTime: 60_000,
  });

  const instituteId = dues?.institute_id ?? instituteIdParam;
  const items = dues?.items ?? [];
  const currency = dues?.currency || items[0]?.currency || "INR";
  const total = Number(dues?.total_amount ?? 0);
  const hasDues = items.length > 0 && total > 0;

  const gateway = usePublicInvoiceGateway({
    instituteId,
    enabled: !!dues && hasDues,
  });
  const { isPaying, paymentInitiated } = gateway;

  // Institute branding (logo, name, theme colour)
  const { data: branding } = useQuery<InstituteBranding>({
    queryKey: ["institute-branding-public", instituteId],
    queryFn: async () => {
      const resp = await axios.get(`${PUBLIC_INSTITUTE_BRANDING_URL}/${instituteId}`);
      return resp.data as InstituteBranding;
    },
    enabled: !!instituteId,
    staleTime: 60_000 * 60,
  });

  const { data: logoUrl } = useQuery<string>({
    queryKey: ["institute-logo-public", branding?.logo_file_id],
    queryFn: () => getPublicUrlWithoutLogin(branding!.logo_file_id),
    enabled: !!branding?.logo_file_id,
    staleTime: 60_000 * 60 * 24,
  });

  useEffect(() => {
    if (branding?.institute_theme_code) {
      setPrimaryColor(branding.institute_theme_code);
    }
    // Same as the invoice page: apply once per theme code, not on every
    // setter identity change.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [branding?.institute_theme_code]);

  // Analytics: opened → pay clicked → paid (paid is reported by /payment-result).
  // The ref is a credential, so it is never sent to analytics.
  const viewTracked = useRef(false);
  useEffect(() => {
    if (!dues?.institute_id || viewTracked.current) return;
    viewTracked.current = true;
    initPublicTracking({
      instituteId: dues.institute_id,
      pageType: "invoice_payment",
      entityName: "fee_dues",
    });
    const viewed = dues.items ?? [];
    trackPublic({
      name: "fee_dues_view",
      params: {
        value: Number(dues.total_amount ?? 0),
        currency: dues.currency || viewed[0]?.currency || "INR",
        invoice_count: viewed.length,
        overdue: viewed.some((i) => (i.days_overdue ?? 0) > 0),
      },
    });
  }, [dues]);

  const handlePay = () => {
    if (!dues || !hasDues) return;
    void gateway.pay({
      amount: total,
      currency,
      // No invoice_ids: pay everything that is due.
      initiate: async (vendorBody) => {
        const resp = await axios.post<PaymentResponseDTO>(
          INITIATE_FEE_DUES_PAYMENT(ref),
          vendorBody,
          { params: { instituteId: dues.institute_id } }
        );
        return resp.data;
      },
    });
  };

  // ── Loading ────────────────────────────────────────────────────────────────
  if (isLoading) {
    return (
      <PageShell>
        <div className="w-full max-w-md space-y-3" aria-busy="true" aria-label={t("payDues.loadingLabel")}>
          <div className="flex items-center gap-3 justify-center mb-2">
            <Skeleton className="h-10 w-10 rounded-full" />
            <Skeleton className="h-5 w-36" />
          </div>
          <div className="bg-card rounded-2xl border border-border shadow-sm overflow-hidden">
            <div className="bg-primary-50 border-b border-border px-5 py-5 space-y-2">
              <Skeleton className="h-5 w-40" />
              <Skeleton className="h-4 w-56" />
            </div>
            <div className="px-5 py-5 space-y-4">
              {[0, 1, 2].map((i) => (
                <div key={i} className="flex justify-between gap-4">
                  <div className="space-y-2 flex-1">
                    <Skeleton className="h-4 w-3/4" />
                    <Skeleton className="h-3 w-1/2" />
                  </div>
                  <Skeleton className="h-4 w-16" />
                </div>
              ))}
              <Skeleton className="h-12 w-full mt-4" />
            </div>
          </div>
        </div>
      </PageShell>
    );
  }

  // ── Invalid / expired / failed link ────────────────────────────────────────
  if (isError || !dues) {
    const kind = isError ? failureKind(error) : "not_found";
    return (
      <PageShell>
        {kind === "expired" ? (
          <StateCard
            tone="warning"
            icon={<ClockCountdown size={28} weight="duotone" />}
            title={t("payDues.expired.title")}
            description={t("payDues.expired.description")}
          />
        ) : kind === "not_found" ? (
          <StateCard
            tone="danger"
            icon={<LinkBreak size={28} weight="duotone" />}
            title={t("payDues.notFound.title")}
            description={t("payDues.notFound.description")}
          />
        ) : (
          <StateCard
            tone="danger"
            icon={<Warning size={28} weight="duotone" />}
            title={t("payDues.loadError.title")}
            description={t("payDues.loadError.description")}
            action={
              <Button variant="outline" disabled={isRefetching} onClick={() => void refetch()}>
                {t("payDues.loadError.retry")}
              </Button>
            }
          />
        )}
      </PageShell>
    );
  }

  // ── Payment initiated (Razorpay popup closed without an order id) ─────────
  if (paymentInitiated) {
    return (
      <PageShell>
        <StateCard
          tone="success"
          icon={<CheckCircle size={28} weight="duotone" />}
          title={t("payDues.initiated.title")}
          description={t("payDues.initiated.description")}
        />
      </PageShell>
    );
  }

  const instituteName = branding?.institute_name;

  // ── Main page ──────────────────────────────────────────────────────────────
  return (
    <PageShell>
      <div className="w-full max-w-md space-y-4">
        {/* Institute branding */}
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
            <p className="text-subtitle font-semibold text-foreground">{instituteName}</p>
          )}
        </div>

        {!hasDues ? (
          <StateCard
            tone="success"
            icon={<CheckCircle size={28} weight="duotone" />}
            title={t("payDues.empty.title")}
            description={t("payDues.empty.description")}
          />
        ) : (
          <div className="bg-card rounded-2xl border border-border shadow-sm overflow-hidden">
            {/* Greeting */}
            <div className="bg-primary-50 border-b border-border px-5 py-4">
              <h1 className="text-subtitle font-semibold text-foreground leading-tight">
                {dues.learner_name
                  ? t("payDues.greeting", { name: dues.learner_name })
                  : t("payDues.greetingNoName")}
              </h1>
              <p className="text-caption text-muted-foreground mt-1">{t("payDues.intro")}</p>
            </div>

            <div className="px-5 py-5 space-y-5">
              {/* Unpaid invoices */}
              <div className="border border-border rounded-xl overflow-hidden">
                <div className="flex items-center justify-between bg-muted px-3 py-2">
                  <span className="text-caption font-medium text-muted-foreground">
                    {t("payDues.header.title")}
                  </span>
                  <span className="text-caption text-muted-foreground">
                    {t("payDues.header.count", { count: items.length })}
                  </span>
                </div>

                <ul className="divide-y divide-border">
                  {items.map((item) => {
                    const overdueDays = item.days_overdue ?? 0;
                    return (
                      <li
                        key={item.invoice_id}
                        className="flex items-start justify-between gap-3 px-3 py-3"
                      >
                        <div className="min-w-0 space-y-1">
                          <p className="text-body text-foreground break-words leading-snug">
                            {item.description || item.invoice_number}
                          </p>
                          {item.description && item.invoice_number && (
                            <p className="text-caption text-muted-foreground truncate">
                              {item.invoice_number}
                            </p>
                          )}
                          <div className="flex flex-wrap items-center gap-1.5">
                            {item.due_date && (
                              <span className="inline-flex items-center gap-1 text-caption text-muted-foreground">
                                <CalendarBlank size={12} weight="regular" />
                                {t("payDues.dueOn", { date: formatDay(item.due_date) })}
                              </span>
                            )}
                            {overdueDays > 0 && (
                              <span className="inline-flex items-center gap-1 px-2 py-0.5 rounded-full bg-warning-100 text-warning-700 text-caption font-medium">
                                <Warning size={12} weight="fill" />
                                {t("payDues.daysOverdue", { count: overdueDays })}
                              </span>
                            )}
                          </div>
                        </div>
                        <span className="text-body text-foreground tabular-nums font-medium shrink-0">
                          {formatCurrency(Number(item.amount), item.currency || currency)}
                        </span>
                      </li>
                    );
                  })}
                </ul>

                {/* Total */}
                <div className="flex justify-between px-3 py-3 border-t border-border bg-primary-50">
                  <span className="text-subtitle font-semibold text-foreground">
                    {t("payDues.total")}
                  </span>
                  <span className="text-subtitle font-semibold text-primary-500 tabular-nums">
                    {formatCurrency(total, currency)}
                  </span>
                </div>
              </div>

              {/* Card entry for gateways that need it (Stripe / eWay) */}
              <PublicInvoiceCardFields gateway={gateway} />

              {/* Pay everything */}
              <div className="space-y-2 pt-1">
                <Button
                  className="w-full gap-2"
                  size="lg"
                  disabled={isPaying || gateway.payBlockedByCardForm}
                  onClick={handlePay}
                >
                  {isPaying ? (
                    <>
                      <SpinnerGap size={18} className="animate-spin" weight="bold" />
                      {t("payDues.pay.processing")}
                    </>
                  ) : (
                    <>
                      <CreditCard size={18} weight="regular" />
                      {t("payDues.pay.cta", { amount: formatCurrency(total, currency) })}
                    </>
                  )}
                </Button>
                <p className="text-center text-caption text-muted-foreground">
                  {t("payInvoice.secured")}
                </p>
              </div>
            </div>
          </div>
        )}
      </div>

      {hasDues && (
        <PublicInvoiceRazorpay
          gateway={gateway}
          amount={total}
          currency={currency}
          title={instituteName || t("payDues.checkout.title")}
          description={t("payDues.checkout.description", { count: items.length })}
        />
      )}
    </PageShell>
  );
}
