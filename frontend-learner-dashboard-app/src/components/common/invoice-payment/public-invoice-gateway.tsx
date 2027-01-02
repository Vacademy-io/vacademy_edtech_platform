import { useMemo, useRef, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import axios from "axios";
import { toast } from "sonner";
import { useTranslation } from "react-i18next";
import { loadStripe } from "@stripe/stripe-js/pure";
import type { Stripe as StripeJs } from "@stripe/stripe-js";
import { Elements } from "@stripe/react-stripe-js";
import {
  RazorpayCheckoutForm,
  type RazorpayCheckoutFormRef,
} from "@/components/common/enroll-by-invite/-components/razorpay-checkout-form";
import { StripeCheckoutForm } from "@/components/common/enroll-by-invite/-components/stripe-checkout-form";
import { EwayProvider } from "@/components/common/enroll-by-invite/-contexts/eway-context";
import { EwayCardForm } from "@/components/common/enroll-by-invite/-components/eway-card-form";
import { getKeyData } from "@/components/common/enroll-by-invite/-services/enroll-invite-services";
import { GET_INSTITUTE_DEFAULT_VENDOR } from "@/constants/urls";
import { trackCheckoutStarted, trackPaymentFailed } from "@/lib/public-tracking";

/**
 * Shared, login-free payment flow for invoice-style payments: the single
 * invoice page (/pay/invoice/$invoiceId) and the "pay all my dues" page
 * (/pay/dues/$ref). The caller owns the page and the initiate request; this
 * owns gateway detection, card collection (Stripe / eWay), the Razorpay
 * popup, redirect gateways (a payment_link, or Easebuzz's hosted page) and
 * the hand-off to /payment-result?source=invoice.
 */

export interface PaymentResponseDTO {
  response_data: Record<string, unknown>;
  order_id: string;
  status: string;
  message: string;
  payment_type: string;
}

type StripeProcess = () => Promise<{
  success: boolean;
  paymentMethodId?: string;
  error?: string;
}>;

interface EwayCardData {
  encryptedNumber: string;
  encryptedCVN: string;
  cardData: { name: string; expiryMonth: string; expiryYear: string };
}

interface UsePublicInvoiceGatewayOptions {
  instituteId: string | undefined;
  /** False once there is nothing to pay — skips the vendor lookup. */
  enabled: boolean;
  /** Already-encoded `&redirect=…` suffix for /payment-result, or "". */
  redirectParam?: string;
}

export interface PayOptions {
  amount: number;
  currency: string;
  /** Sends the vendor-specific body to the page's own initiate endpoint. */
  initiate: (vendorBody: Record<string, unknown>) => Promise<PaymentResponseDTO>;
}

export function usePublicInvoiceGateway({
  instituteId,
  enabled,
  redirectParam = "",
}: UsePublicInvoiceGatewayOptions) {
  const { t } = useTranslation("miscRoutesB");

  const razorpayRef = useRef<RazorpayCheckoutFormRef>(null);
  const pendingOrderId = useRef<string>("");

  const [isPaying, setIsPaying] = useState(false);
  const [paymentInitiated, setPaymentInitiated] = useState(false);
  const [razorpayError, setRazorpayError] = useState<string | null>(null);

  // Card-collecting gateways (Stripe / eWay) — vendor data the forms produce
  const [cardError, setCardError] = useState<string | null>(null);
  const stripeProcessRef = useRef<StripeProcess | null>(null);
  const [ewayData, setEwayData] = useState<EwayCardData | null>(null);

  // Which gateway this institute's invoice payments charge through — decides
  // whether we must collect card data (Stripe/eWay) before initiating.
  const { data: vendorData } = useQuery<{ vendor?: string }>({
    queryKey: ["invoice-default-vendor", instituteId],
    queryFn: async () => {
      const resp = await axios.get(GET_INSTITUTE_DEFAULT_VENDOR, {
        params: { instituteId },
      });
      return resp.data as { vendor?: string };
    },
    enabled: !!instituteId && enabled,
    staleTime: 60_000 * 60,
  });
  const vendor = (vendorData?.vendor ?? "").toUpperCase();
  const needsCardForm = vendor === "STRIPE" || vendor === "EWAY";

  // Publishable keys for the card gateways (open endpoint)
  const { data: gatewayKeys } = useQuery<Record<string, string>>({
    queryKey: ["invoice-gateway-keys", instituteId, vendor],
    queryFn: () => getKeyData(instituteId!, vendor),
    enabled: !!instituteId && needsCardForm,
    staleTime: 60_000 * 60,
  });

  const stripePromise: Promise<StripeJs | null> | null = useMemo(
    () =>
      vendor === "STRIPE" && gatewayKeys?.publishableKey
        ? loadStripe(gatewayKeys.publishableKey)
        : null,
    [vendor, gatewayKeys?.publishableKey]
  );

  const resultUrl = (orderId: string) =>
    `/payment-result?orderId=${orderId}&instituteId=${instituteId}&source=invoice${redirectParam}`;

  // ── Pay handler ────────────────────────────────────────────────────────────
  const pay = async ({ amount, currency, initiate }: PayOptions) => {
    if (!instituteId) return;
    setCardError(null);

    // Card gateways: collect/tokenize the card BEFORE initiating — the backend
    // charge cannot run without this vendor data (Stripe payment_method, eWay
    // encrypted card). Amount/currency stay server-side.
    let vendorBody: Record<string, unknown> = {};
    if (vendor === "STRIPE") {
      const processPayment = stripeProcessRef.current;
      if (!processPayment) {
        toast.error(t("payInvoice.toast.formLoading"));
        return;
      }
      setIsPaying(true);
      const result = await processPayment();
      if (!result.success || !result.paymentMethodId) {
        setCardError(result.error ?? t("payInvoice.toast.cardVerificationFailed"));
        setIsPaying(false);
        return;
      }
      vendorBody = {
        stripe_request: {
          payment_method_id: result.paymentMethodId,
          card_last4: null,
          customer_id: null,
          return_url: `${window.location.origin}/payment-result?source=invoice&instituteId=${instituteId}${redirectParam}`,
        },
      };
    } else if (vendor === "EWAY") {
      if (!ewayData) {
        toast.error(t("payInvoice.toast.enterCardDetails"));
        return;
      }
      vendorBody = {
        eway_request: {
          customer_id: null,
          card_name: ewayData.cardData.name,
          expiry_month: ewayData.cardData.expiryMonth,
          expiry_year: ewayData.cardData.expiryYear,
          card_number: ewayData.encryptedNumber,
          cvn: ewayData.encryptedCVN,
          country_code: "au",
        },
      };
    } else if (vendor === "EASEBUZZ") {
      // Easebuzz pays on its own page and comes back through the backend, which
      // adds orderId and vendor=EASEBUZZ to this address.
      vendorBody = {
        easebuzz_request: {
          return_url: `${window.location.origin}/payment-result?source=invoice&instituteId=${instituteId}${redirectParam}`,
          contact: "",
        },
      };
    }

    setIsPaying(true);
    // True once the browser is on its way to Easebuzz: Pay stays busy meanwhile.
    let leaving = false;
    trackCheckoutStarted(amount, currency, { payment_vendor: vendor || undefined });
    try {
      const data = await initiate(vendorBody);
      const rd = data.response_data ?? {};
      const paymentStatus = String(
        (rd.paymentStatus as string) ?? (rd.payment_status as string) ?? ""
      ).toUpperCase();

      // Synchronous gateways (eWay always, Stripe without a 3DS challenge)
      // confirm in-request — go straight to the result page.
      if (paymentStatus === "PAID") {
        window.location.href = resultUrl(data.order_id);
        return;
      }
      if (paymentStatus === "FAILED") {
        trackPaymentFailed("declined", { payment_vendor: vendor || undefined });
        setCardError(t("payInvoice.toast.paymentDeclined"));
        return;
      }

      if (rd.payment_link) {
        window.location.href = rd.payment_link as string;
        return;
      }

      // Easebuzz hosted page. Only followed for Easebuzz, so no other
      // gateway's checkout changes.
      const hostedPage = rd.redirectUrl ?? rd.redirect_url;
      if (
        vendor === "EASEBUZZ" &&
        typeof hostedPage === "string" &&
        hostedPage
      ) {
        leaving = true;
        window.location.href = hostedPage;
        return;
      }
      if (vendor === "EASEBUZZ") {
        // No page to pay on: sending the payer to the result page would only
        // show a payment that can never complete.
        trackPaymentFailed("initiate_failed", { payment_vendor: vendor });
        toast.error(t("payInvoice.toast.initiateFailed"));
        return;
      }

      const razorpayKeyId = rd.razorpayKeyId as string | undefined;
      const razorpayOrderId = rd.razorpayOrderId as string | undefined;

      if (razorpayKeyId && razorpayOrderId) {
        pendingOrderId.current = data.order_id;
        razorpayRef.current?.openPayment({
          razorpayKeyId,
          razorpayOrderId,
          amount: (rd.amount as number) ?? amount,
          currency: (rd.currency as string) ?? currency,
          contact: "",
          email: "",
        });
        return;
      }

      // Fallback redirect — source=invoice skips gateway-specific polling
      window.location.href = resultUrl(data.order_id);
    } catch {
      trackPaymentFailed("initiate_failed", { payment_vendor: vendor || undefined });
      toast.error(t("payInvoice.toast.initiateFailed"));
    } finally {
      if (!leaving) setIsPaying(false);
    }
  };

  const handlePaymentReady = () => {
    // Navigate to the polling confirmation page; source=invoice skips gateway-specific status checks
    if (pendingOrderId.current && instituteId) {
      window.location.href = `/payment-result?orderId=${pendingOrderId.current}&source=invoice&instituteId=${instituteId}${redirectParam}`;
    } else {
      setPaymentInitiated(true);
    }
  };

  return {
    vendor,
    needsCardForm,
    gatewayKeys,
    stripePromise,
    isPaying,
    paymentInitiated,
    cardError,
    setCardError,
    ewayData,
    setEwayData,
    stripeProcessRef,
    razorpayRef,
    razorpayError,
    setRazorpayError,
    pay,
    handlePaymentReady,
    /** eWay needs its card form filled before Pay can be pressed. */
    payBlockedByCardForm: vendor === "EWAY" && !ewayData,
  };
}

export type PublicInvoiceGateway = ReturnType<typeof usePublicInvoiceGateway>;

/** Card entry for gateways that need it (Stripe / eWay); renders nothing otherwise. */
export function PublicInvoiceCardFields({ gateway }: { gateway: PublicInvoiceGateway }) {
  const {
    vendor,
    stripePromise,
    gatewayKeys,
    cardError,
    setCardError,
    isPaying,
    setEwayData,
    stripeProcessRef,
  } = gateway;

  if (vendor === "STRIPE" && stripePromise) {
    return (
      <Elements stripe={stripePromise}>
        <StripeCheckoutForm
          error={cardError}
          onPaymentMethodReady={(processPayment) => {
            stripeProcessRef.current = processPayment;
          }}
        />
      </Elements>
    );
  }
  if (vendor === "EWAY" && gatewayKeys) {
    return (
      <EwayProvider
        encryptionKey={gatewayKeys.encryptionKey}
        publicKey={gatewayKeys.publicKey}
      >
        <EwayCardForm
          isProcessing={isPaying}
          onPaymentReady={setEwayData}
          onError={(err) => setCardError(err)}
        />
        {cardError && <p className="text-caption text-danger-500">{cardError}</p>}
      </EwayProvider>
    );
  }
  return null;
}

/** Hidden Razorpay checkout the hook opens when the gateway is Razorpay. */
export function PublicInvoiceRazorpay({
  gateway,
  amount,
  currency,
  title,
  description,
}: {
  gateway: PublicInvoiceGateway;
  amount: number;
  currency: string;
  title: string;
  description: string;
}) {
  const { razorpayRef, razorpayError, setRazorpayError, handlePaymentReady } = gateway;
  return (
    <div className="hidden">
      <RazorpayCheckoutForm
        ref={razorpayRef}
        error={razorpayError}
        amount={amount}
        currency={currency}
        onPaymentReady={handlePaymentReady}
        onError={(err) => {
          setRazorpayError(err);
          if (!err.toLowerCase().includes("cancel")) {
            toast.error(err);
          }
        }}
        courseName={title}
        courseDescription={description}
        userName=""
      />
    </div>
  );
}
