import axios from "axios";
import {
  USER_PLAN_PAYMENT_URL,
  CASHFREE_PAYMENT_STATUS_URL,
} from "@/constants/urls";

export interface CashfreePaymentInitiationRequest {
  amount: number;
  currency: string;
  vendor: "CASHFREE";
  email: string;
  cashfree_request: {
    return_url: string;
  };
}

export interface CashfreePaymentResponseData {
  cf_order_id?: string;
  order_id?: string;
  payment_session_id?: string;
  paymentSessionId?: string;
  status?: string;
  payment_status?: string;
  paymentStatus?: string;
  /** "sandbox" | "production" — which Cashfree env minted the session. */
  environment?: string;
}

export interface CashfreePaymentResponse {
  orderId: string;
  message?: string;
  responseData?: CashfreePaymentResponseData;
}

/**
 * Initiate Cashfree payment via user-plan-payment API.
 * Returns paymentSessionId for Cashfree Web Checkout SDK.
 */
export const initiateCashfreePayment = async (
  instituteId: string,
  userPlanId: string,
  params: {
    amount: number;
    currency?: string;
    email: string;
    returnUrl: string;
    token: string;
  }
): Promise<CashfreePaymentResponse> => {
  const { amount, currency = "INR", email, returnUrl, token } = params;

  const payload: CashfreePaymentInitiationRequest = {
    amount,
    currency,
    vendor: "CASHFREE",
    email,
    cashfree_request: {
      return_url: returnUrl,
    },
  };

  const response = await axios.post(
    `${USER_PLAN_PAYMENT_URL}?instituteId=${instituteId}&userPlanId=${userPlanId}`,
    payload,
    {
      headers: {
        accept: "*/*",
        "content-type": "application/json",
        Authorization: `Bearer ${token}`,
      },
    }
  );

  // The backend answers in snake_case (order_id, response_data); callers read
  // orderId / responseData, so accept both.
  const data = response.data ?? {};
  return {
    orderId: data.orderId ?? data.order_id,
    message: data.message,
    responseData: data.responseData ?? data.response_data,
  };
};

/**
 * Cashfree refuses to create an order without a usable customer phone. Mirrors
 * the backend's check (CashfreePaymentManager.sanitizePhone): a 10-digit number,
 * 0 + 10 digits, 91 + 10 digits, or + and 8 to 15 digits.
 * Returns "missing" / "invalid", or null when the phone will be accepted.
 */
export const cashfreePhoneProblem = (
  rawPhone: string | null | undefined
): "missing" | "invalid" | null => {
  const trimmed = (rawPhone ?? "").trim();
  if (!trimmed) return "missing";
  const hadPlus = trimmed.startsWith("+");
  let digits = trimmed.replace(/[^0-9]/g, "");
  if (!hadPlus && digits.length === 11 && digits.startsWith("0")) {
    digits = digits.substring(1);
  }
  if (digits.length === 12 && digits.startsWith("91")) return null;
  if (digits.length === 10) return hadPlus ? "invalid" : null;
  if (hadPlus && digits.length >= 8 && digits.length <= 15) return null;
  return "invalid";
};

/**
 * Build the learner payment result URL for Cashfree return_url.
 * Uses current window origin so the user returns to the same app instance
 * (staging, localhost, or production) they started from.
 */
export const getCashfreeReturnUrl = (): string => {
  if (typeof window !== "undefined") {
    return `${window.location.origin}/payment-result`;
  }
  const baseUrl =
    import.meta.env.VITE_LEARNER_DASHBOARD_URL || "https://learner.vacademy.io";
  return `${baseUrl}/payment-result`;
};

/** Payment status API response – may include auth tokens for auto-login when PAID */
export interface CashfreePaymentStatusResponse {
  payment_status?: string;
  accessToken?: string;
  refreshToken?: string;
  user?: { email?: string; password?: string };
  [key: string]: unknown;
}

/**
 * Get Cashfree payment status (no auth required).
 * Only sends instituteId when it's valid – omitting or sending "null" causes
 * extra DB lookups on the backend.
 */
export const getCashfreePaymentStatus = async (
  orderId: string,
  instituteId: string
): Promise<CashfreePaymentStatusResponse> => {
  const isValidInstitute =
    instituteId && instituteId !== "null" && instituteId.trim() !== "";
  const params = isValidInstitute ? { instituteId } : {};
  const response = await axios.get(
    `${CASHFREE_PAYMENT_STATUS_URL}/${orderId}`,
    { params }
  );
  return response.data;
};
