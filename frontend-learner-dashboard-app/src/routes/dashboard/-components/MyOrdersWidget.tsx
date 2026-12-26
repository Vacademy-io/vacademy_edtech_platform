import React, { useEffect, useState } from "react";
import { useTranslation } from "react-i18next";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { getInstituteId } from "@/constants/helper";
import { getUserId } from "@/constants/getUserId";
import { PAYMENT_LOGS_URL } from "@/constants/urls";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { cn } from "@/lib/utils";
import { ShoppingBag, CaretLeft, CaretRight, Package } from "@phosphor-icons/react";
import { usePlayTheme } from "@/hooks/use-play-theme";
import { useCleanerPlayTheme } from "@/hooks/use-cleaner-play-theme";
import iconOrders from "@/assets/cleaner-play/icon-orders.webp";
import { shouldHidePaidPurchaseUI } from "@/utils/ios-iap-compliance";

interface MyOrdersWidgetProps {
    className?: string;
}

interface PaymentLogEntry {
    payment_log: {
        id: string;
        status: string;
        payment_status: string | null;
        date: string;
        payment_amount: number;
        currency: string;
        transaction_id?: string;
        tracking_id?: string | null;
        tracking_source?: string | null;
        order_status?: string | null;
        /** Gateway JSON; may carry closed_checkout_qr_payments (see QrRefundNote). */
        payment_specific_data?: string | null;
    };
    user_plan: {
        id: string;
        status: string;
        /** Copies bought on this line (a subscription is always 1). Absent on a
         *  BE build older than the quantity rollout, which reads as 1. */
        quantity?: number;
        enroll_invite: {
            id: string;
            name: string;
        } | null;
        payment_plan_dto: {
            name: string;
            validity_in_days: number;
            actual_price: number;
            currency: string;
        } | null;
        source?: string;
        sub_org_details?: {
            id: string;
            name: string;
        } | null;
        /** Snapshot persisted at enrollment time so we can show the discount even
         *  if the coupon definition later expires/changes. Optional — null when
         *  no coupon was applied. */
        applied_coupon_discount_id?: string | null;
        applied_coupon_discount_json?: string | null;
        /** Structured projection of the snapshot, populated by the BE
         *  (CouponSnapshotDTO). Prefer this over JSON.parse. Null when no
         *  coupon was applied or the BE build is older than the structured
         *  field rollout. */
        applied_coupon?: {
            coupon_code?: string | null;
            discount_type?: string | null;
            discount_point?: number | null;
            max_discount_point?: number | null;
            discount_source?: string | null;
        } | null;
    };
    current_payment_status: string;
    user: {
        id: string;
        full_name: string;
    };
}

const ORDER_STATUS_STYLES: Record<string, string> = {
    ORDERED: "bg-gray-100 text-gray-700",
    PREPARING_TO_SHIP: "bg-amber-50 text-amber-700",
    SHIPPED: "bg-blue-50 text-blue-700",
    IN_TRANSIT: "bg-orange-50 text-orange-700",
    DELIVERED: "bg-green-50 text-green-700",
};

const PAYMENT_STATUS_STYLES: Record<string, string> = {
    PAID: "bg-green-50 text-green-700",
    FAILED: "bg-red-50 text-red-700",
    PAYMENT_PENDING: "bg-yellow-50 text-yellow-700",
    NOT_INITIATED: "bg-gray-100 text-gray-600",
    PENDING: "bg-yellow-50 text-yellow-700",
    // A failed attempt paid on a later retry — the later order is the paid one.
    RETRIED: "bg-gray-100 text-gray-600",
    // Paid on the QR after the checkout had closed; the gateway refunded it (confirmed).
    GATEWAY_REFUNDED: "bg-warning-50 text-warning-700",
};

interface QrRefund {
    amount: number | null;
    currency: string | null;
    utr: string | null;
    refundId: string | null;
    refundedAt: string | null;
}

/**
 * The confirmed (processed) refund of a payment the learner made on the QR of a checkout that
 * had already closed, as the server records it under closed_checkout_qr_payments. Null when the
 * order has none, or the refund is not confirmed yet.
 */
const readQrRefund = (entry: PaymentLogEntry): QrRefund | null => {
    if (entry.current_payment_status !== "GATEWAY_REFUNDED") return null;
    const raw = entry.payment_log?.payment_specific_data;
    if (!raw || !raw.includes("closed_checkout_qr_payments")) return null;
    try {
        const list = (JSON.parse(raw) as { closed_checkout_qr_payments?: unknown })
            .closed_checkout_qr_payments;
        if (!Array.isArray(list)) return null;
        const hit = list.find(
            (e) => e && typeof e === "object" && String((e as Record<string, unknown>).refund_status).toLowerCase() === "processed"
        ) as Record<string, unknown> | undefined;
        if (!hit) return null;
        const str = (v: unknown) => (typeof v === "string" && v.trim() ? v : null);
        return {
            amount: typeof hit.refund_amount === "number" ? hit.refund_amount : typeof hit.amount === "number" ? hit.amount : null,
            currency: str(hit.currency),
            utr: str(hit.utr),
            refundId: str(hit.refund_id),
            refundedAt: str(hit.refunded_at),
        };
    } catch {
        return null;
    }
};

interface RawCouponSnapshot {
    couponCode?: { code?: string } | null;
    coupon_code?: { code?: string } | null;
    name?: string;
}

/** Returns the code to show next to the price. Prefers the BE's structured
 *  {@code applied_coupon.coupon_code} field; falls back to parsing the raw
 *  JSON blob for older BE builds. Fail-closed: returns null when the snapshot
 *  is malformed or no coupon was applied. */
const getCouponCode = (entry: PaymentLogEntry): string | null => {
    const structured = entry.user_plan?.applied_coupon?.coupon_code;
    if (structured) return structured;
    const json = entry.user_plan?.applied_coupon_discount_json;
    if (!json || !entry.user_plan?.applied_coupon_discount_id) return null;
    try {
        const raw = JSON.parse(json) as RawCouponSnapshot;
        return raw.couponCode?.code || raw.coupon_code?.code || raw.name || null;
    } catch {
        return null;
    }
};

/** Copies on this order line: a whole number of at least 1, 1 when the BE sent none. */
const getQuantity = (entry: PaymentLogEntry): number => {
    const quantity = Number(entry.user_plan?.quantity);
    return Number.isFinite(quantity) && quantity >= 1 ? Math.floor(quantity) : 1;
};

const getCurrencySymbol = (currency: string | undefined): string => {
    switch ((currency || "").toUpperCase()) {
        case "USD":
            return "$";
        case "EUR":
            return "€";
        case "GBP":
            return "£";
        case "INR":
            return "₹";
        case "JPY":
            return "¥";
        default:
            return currency || "";
    }
};

/** "× 4" beside the book name. Always shown, subscriptions included ("× 1"). */
const QuantityTag = ({ quantity }: { quantity: number }) => {
    const { t } = useTranslation("dashboard");
    return (
        <span className="shrink-0 text-caption font-semibold text-muted-foreground whitespace-nowrap">
            {t("orders.quantity", { quantity })}
        </span>
    );
};

/** Inline "Paid ₹X · saved ₹Y with CODE" line. Shown when a coupon was used
 *  AND the list price exceeded the paid amount. The widget is otherwise
 *  shipping-focused but this is the only learner-side surface that has both
 *  the list price (UserPlan.payment_plan_dto.actual_price, per copy) and the
 *  paid amount (PaymentLog.payment_amount, the line total) in the same
 *  response. The list price is multiplied by the copies so both sides are the
 *  whole line. */
const PaidWithCouponInline = ({ entry }: { entry: PaymentLogEntry }) => {
    const { t } = useTranslation("dashboard");
    const code = getCouponCode(entry);
    const listPrice = (entry.user_plan?.payment_plan_dto?.actual_price ?? 0) * getQuantity(entry);
    const paid = entry.payment_log?.payment_amount ?? 0;
    const currency = entry.user_plan?.payment_plan_dto?.currency || entry.payment_log?.currency;
    const symbol = getCurrencySymbol(currency);
    const saved = Math.max(0, listPrice - paid);
    if (paid <= 0 && !code) return null;
    return (
        <div className="text-caption text-muted-foreground mt-0.5 leading-tight">
            <span className="font-medium text-foreground">
                {t("orders.paidAmount", { amount: `${symbol}${paid.toLocaleString()}` })}
            </span>
            {code && saved > 0 && (
                <span className="ms-2 inline-flex items-center gap-1 text-green-700">
                    {t("orders.savedWith", { amount: `${symbol}${saved.toLocaleString()}` })}
                    <span className="font-mono font-semibold">{code}</span>
                </span>
            )}
        </div>
    );
};

/** Tells the learner their money came back and what to do next; only for a confirmed refund. */
const QrRefundNote = ({ entry }: { entry: PaymentLogEntry }) => {
    const { t, i18n } = useTranslation("dashboard");
    const refund = readQrRefund(entry);
    if (!refund) return null;
    const locale = i18n.language;
    const amount =
        refund.amount !== null
            ? `${getCurrencySymbol(refund.currency || entry.payment_log?.currency)}${refund.amount.toLocaleString(locale)}`
            : "";
    const when = refund.refundedAt
        ? new Date(refund.refundedAt).toLocaleDateString(locale, { day: "numeric", month: "short", year: "numeric" })
        : "";
    return (
        <div className="mt-1 rounded-md bg-warning-50 px-2 py-1 text-caption text-warning-700">
            <p>{t("orders.qrRefund.message", { amount, date: when })}</p>
            {(refund.utr || refund.refundId) && (
                <p className="font-mono text-muted-foreground">
                    {[refund.utr ? `UTR ${refund.utr}` : "", refund.refundId ? `${t("orders.qrRefund.refundId")} ${refund.refundId}` : ""]
                        .filter(Boolean)
                        .join(" · ")}
                </p>
            )}
            <p>{t("orders.qrRefund.buyAgain")}</p>
        </div>
    );
};

const StatusBadge = ({
    label,
    styles,
    kind,
}: {
    label: string;
    styles: Record<string, string>;
    /** Which status vocabulary `label` belongs to — picks the catalog subtree. */
    kind: "payment" | "order";
}) => {
    const { t } = useTranslation("dashboard");
    // Known enum values get a translated label; anything the BE adds later
    // falls back to the old underscore-stripped raw value rather than a key.
    const normalized = t(`orders.${kind}Status.${label}`, {
        defaultValue: label.replace(/_/g, " "),
    });
    return (
        <Badge
            variant="outline"
            className={cn(
                "text-caption px-1.5 py-0 h-4 font-semibold border-0 whitespace-nowrap",
                styles[label] || "bg-gray-100 text-gray-600"
            )}
        >
            {normalized}
        </Badge>
    );
};

// ─── Desktop Table Row ────────────────────────────────────────────────────────

const OrderTableRow = ({
    entry,
    formatDate,
    getBookName,
    getStoreName,
}: {
    entry: PaymentLogEntry;
    formatDate: (d: string) => string;
    getBookName: (e: PaymentLogEntry) => string;
    getStoreName: (e: PaymentLogEntry) => string;
}) => {
    const { t } = useTranslation("dashboard");
    const log = entry.payment_log;
    const orderStatus = log.order_status || "";
    const paymentStatus = entry.current_payment_status || "";
    const storeName = getStoreName(entry);

    return (
        <tr className="border-b border-border last:border-0 hover:bg-secondary/20 transition-colors">
            <td className="py-2 px-3 max-w-44">
                <div className="flex items-baseline gap-1.5 min-w-0">
                    <span className="text-xs font-medium text-foreground truncate">
                        {getBookName(entry)}
                    </span>
                    <QuantityTag quantity={getQuantity(entry)} />
                </div>
                <PaidWithCouponInline entry={entry} />
                <QrRefundNote entry={entry} />
            </td>
            <td className="py-2 px-3 text-caption text-muted-foreground whitespace-nowrap">
                {storeName || "—"}
            </td>
            <td className="py-2 px-3 text-caption text-muted-foreground whitespace-nowrap">
                {formatDate(log.date)}
            </td>
            <td className="py-2 px-3">
                {paymentStatus ? <StatusBadge label={paymentStatus} styles={PAYMENT_STATUS_STYLES} kind="payment" /> : "—"}
            </td>
            <td className="py-2 px-3">
                {orderStatus ? <StatusBadge label={orderStatus} styles={ORDER_STATUS_STYLES} kind="order" /> : "—"}
            </td>
            <td className="py-2 px-3 text-caption text-muted-foreground font-mono truncate max-w-36">
                {log.tracking_id || <span className="italic text-muted-foreground/70 font-sans">{t("orders.trackingExpected")}</span>}
            </td>
            <td className="py-2 px-3 text-caption text-muted-foreground whitespace-nowrap">
                {log.tracking_source || "—"}
            </td>
            <td className="py-2 px-3 text-caption text-muted-foreground font-mono truncate max-w-40">
                {log.transaction_id || "—"}
            </td>
        </tr>
    );
};

// ─── Mobile Card ──────────────────────────────────────────────────────────────

const OrderCard = ({
    entry,
    formatDate,
    getBookName,
    getStoreName,
}: {
    entry: PaymentLogEntry;
    formatDate: (d: string) => string;
    getBookName: (e: PaymentLogEntry) => string;
    getStoreName: (e: PaymentLogEntry) => string;
}) => {
    const { t } = useTranslation("dashboard");
    const log = entry.payment_log;
    const orderStatus = log.order_status || "";
    const paymentStatus = entry.current_payment_status || "";
    const storeName = getStoreName(entry);

    return (
        <div className="flex flex-col gap-2 p-3 rounded-lg border border-border bg-card hover:bg-secondary/20 transition-colors shadow-sm">
            {/* Header: Book name + date */}
            <div className="flex items-start justify-between gap-2">
                <div className="flex items-center gap-2 min-w-0 flex-1">
                    <div className="w-7 h-7 rounded-md bg-primary/5 flex items-center justify-center flex-shrink-0">
                        <Package className="w-3.5 h-3.5 text-primary" />
                    </div>
                    <div className="min-w-0 flex-1">
                        <div className="flex items-baseline gap-1.5 min-w-0">
                            <p className="text-xs font-bold text-foreground truncate leading-tight">
                                {getBookName(entry)}
                            </p>
                            <QuantityTag quantity={getQuantity(entry)} />
                        </div>
                        {storeName && (
                            <p className="text-caption text-muted-foreground truncate leading-none mt-0.5">
                                {storeName}
                            </p>
                        )}
                        <PaidWithCouponInline entry={entry} />
                        <QrRefundNote entry={entry} />
                    </div>
                </div>
                <span className="text-caption text-muted-foreground whitespace-nowrap">
                    {formatDate(log.date)}
                </span>
            </div>

            {/* Status badges */}
            <div className="flex items-center gap-1.5 flex-wrap ms-9">
                {paymentStatus && <StatusBadge label={paymentStatus} styles={PAYMENT_STATUS_STYLES} kind="payment" />}
                {orderStatus && <StatusBadge label={orderStatus} styles={ORDER_STATUS_STYLES} kind="order" />}
            </div>

            {/* Details grid */}
            <div className="grid grid-cols-2 gap-x-4 gap-y-1 ms-9 text-caption">
                <span className="text-muted-foreground font-medium">{t("orders.columnTrackingId")}</span>
                {log.tracking_id ? (
                    <span className="text-foreground font-mono truncate">{log.tracking_id}</span>
                ) : (
                    <span className="text-muted-foreground/70 italic">{t("orders.trackingExpected")}</span>
                )}
                {log.tracking_source && (
                    <>
                        <span className="text-muted-foreground font-medium">{t("orders.trackingSource")}</span>
                        <span className="text-foreground">{log.tracking_source}</span>
                    </>
                )}
                {log.transaction_id && (
                    <>
                        <span className="text-muted-foreground font-medium">{t("orders.columnTransactionId")}</span>
                        <span className="text-foreground font-mono truncate">{log.transaction_id}</span>
                    </>
                )}
            </div>
        </div>
    );
};

// ─── Main Widget ──────────────────────────────────────────────────────────────

export const MyOrdersWidget: React.FC<MyOrdersWidgetProps> = ({ className }) => {
    const isPlay = usePlayTheme();
    const isCleanerPlay = useCleanerPlayTheme();
    const { t } = useTranslation("dashboard");
    const [loading, setLoading] = useState(true);
    const [orders, setOrders] = useState<PaymentLogEntry[]>([]);
    const [page, setPage] = useState(0);
    const [totalPages, setTotalPages] = useState(0);
    const [totalElements, setTotalElements] = useState(0);
    const pageSize = 5;

    const fetchOrders = async (pageNo: number) => {
        try {
            setLoading(true);
            const instituteId = await getInstituteId();
            const userId = await getUserId();
            if (!instituteId || !userId) return;

            const response = await authenticatedAxiosInstance.post(
                PAYMENT_LOGS_URL,
                {
                    institute_id: instituteId,
                    user_id: userId,
                    sort_columns: { date: "DESC" },
                },
                {
                    params: { pageNo, pageSize },
                }
            );

            setOrders(response.data?.content || []);
            setTotalPages(response.data?.totalPages || 0);
            setTotalElements(response.data?.totalElements || 0);
        } catch {
            // Silently fail
        } finally {
            setLoading(false);
        }
    };

    useEffect(() => {
        fetchOrders(page);
    }, [page]);

    // Reader mode: "My Orders" shows paid amounts + payment/transaction history,
    // i.e. an in-app purchase record — hide it entirely (Apple 3.1.1).
    if (shouldHidePaidPurchaseUI()) {
        return null;
    }

    const getBookName = (entry: PaymentLogEntry): string => {
        return entry.user_plan?.enroll_invite?.name || t("orders.unknownBook");
    };

    const getStoreName = (entry: PaymentLogEntry): string => {
        return entry.user_plan?.sub_org_details?.name || "";
    };

    const formatDate = (dateStr: string): string => {
        try {
            const d = new Date(dateStr);
            return d.toLocaleDateString("en-IN", {
                day: "numeric",
                month: "short",
                year: "numeric",
            });
        } catch {
            return dateStr;
        }
    };

    if (loading && orders.length === 0) {
        return (
            <Card className={cn("border border-border shadow-sm bg-card", "cp-card", className)}>
                <CardHeader className="p-card pb-2">
                    <Skeleton className="h-5 w-32" />
                </CardHeader>
                <CardContent className="p-card">
                    <div className="space-y-2">
                        <Skeleton className="h-16 w-full rounded-lg" />
                        <Skeleton className="h-16 w-full rounded-lg" />
                        <Skeleton className="h-16 w-full rounded-lg" />
                    </div>
                </CardContent>
            </Card>
        );
    }

    // Settled and no orders: render nothing instead of an empty shell
    if (!loading && totalElements === 0) {
        return null;
    }

    return (
        <Card className={cn("border border-border shadow-sm bg-card", "cp-card", className)}>
            <CardHeader className="p-card pb-2">
                <CardTitle className="text-sm font-bold flex items-center gap-2 text-primary uppercase">
                    {isPlay || isCleanerPlay ? (
                        <img
                            src={iconOrders}
                            alt=""
                            aria-hidden="true"
                            className="h-9 w-9 object-contain"
                        />
                    ) : (
                        <ShoppingBag className="w-5 h-5" />
                    )}
                    {t("orders.title")}
                </CardTitle>
            </CardHeader>
            <CardContent className="p-card pt-0">
                {orders.length > 0 ? (
                    <>
                        {/* Desktop: Table */}
                        <div className="hidden md:block overflow-x-auto">
                            <table className="w-full text-start">
                                <thead>
                                    <tr className="border-b border-border">
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnBook")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnStore")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnDate")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnPayment")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnOrderStatus")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnTrackingId")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnSource")}</th>
                                        <th className="py-2 px-3 text-caption font-bold text-muted-foreground uppercase tracking-wider">{t("orders.columnTransactionId")}</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    {orders.map((entry, idx) => (
                                        <OrderTableRow
                                            key={entry.payment_log.id || idx}
                                            entry={entry}
                                            formatDate={formatDate}
                                            getBookName={getBookName}
                                            getStoreName={getStoreName}
                                        />
                                    ))}
                                </tbody>
                            </table>
                        </div>

                        {/* Mobile: Cards */}
                        <div className="md:hidden space-y-2">
                            {orders.map((entry, idx) => (
                                <OrderCard
                                    key={entry.payment_log.id || idx}
                                    entry={entry}
                                    formatDate={formatDate}
                                    getBookName={getBookName}
                                    getStoreName={getStoreName}
                                />
                            ))}
                        </div>
                    </>
                ) : (
                    <div className="py-4 px-3 rounded-lg border border-dashed border-border flex flex-col items-center justify-center text-center bg-secondary/10">
                        <p className="text-caption text-muted-foreground italic font-medium">
                            {t("orders.empty")}
                        </p>
                    </div>
                )}

                {/* Pagination */}
                {totalPages > 1 && (
                    <div className="flex items-center justify-between mt-3 pt-2 border-t border-border">
                        <span className="text-caption text-muted-foreground font-black uppercase tracking-tighter">
                            {t("orders.pageIndicator", { page: page + 1, total: totalPages })}
                        </span>
                        <div className="flex gap-1">
                            <Button
                                variant="ghost"
                                size="icon"
                                className="h-6 w-6 hover:bg-secondary"
                                disabled={page === 0 || loading}
                                onClick={() => setPage((prev) => Math.max(0, prev - 1))}
                            >
                                <CaretLeft className="h-3.5 w-3.5" />
                            </Button>
                            <Button
                                variant="ghost"
                                size="icon"
                                className="h-6 w-6 hover:bg-secondary"
                                disabled={page >= totalPages - 1 || loading}
                                onClick={() => setPage((prev) => Math.min(totalPages - 1, prev + 1))}
                            >
                                <CaretRight className="h-3.5 w-3.5" />
                            </Button>
                        </div>
                    </div>
                )}
            </CardContent>
        </Card>
    );
};
