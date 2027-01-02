/**
 * Shared, non-UI checkout orchestration for the in-course (study-library
 * course-details) enrollment dialogs, for the vendors that need more than a
 * simple inline charge:
 *
 *  - EWAY     — synchronous card charge. Card is eCrypt-encrypted client-side
 *               (EwayCardForm), sent in one enroll call; the response carries the
 *               final PAID/FAILED status.
 *  - PHONEPE  — Standard Checkout full-page redirect. Enroll creates the
 *               enrollment (payment pending) + returns a hosted redirectUrl; we
 *               send the learner there. `/payment-result` polls + confirms.
 *  - EASEBUZZ — hosted-page full-page redirect, like PhonePe. Enroll returns the
 *               hosted redirectUrl; Easebuzz returns the learner (through the
 *               backend) to `/payment-result?orderId=..&vendor=EASEBUZZ`.
 *  - CASHFREE — enroll creates a UserPlan (payment pending) and the Cashfree
 *               order; its paymentSessionId opens the Cashfree checkout (a popup
 *               in the mobile app), which ends on `/payment-result`.
 *
 * STRIPE and RAZORPAY stay inline in the dialogs (Elements / hosted modal).
 * The learner here is already authenticated, so — unlike the enroll-by-invite
 * flow — no account creation / auto-login credentials are involved.
 */
import {
  handlePaymentForEnrollment,
  extractUserPlanId,
  extractPhonePeRedirectUrl,
  extractOrderId,
  extractEwayPaymentStatus,
  type EnrollmentResponse,
  type PaymentOption,
  type PaymentPlan,
  type PaymentGatewayDetails,
} from "../../-services/enrollment-api";
import {
  initiateCashfreePayment,
  getCashfreeReturnUrl,
  cashfreePhoneProblem,
} from "@/services/cashfree-payment";
import { openCashfreeCheckout } from "@/routes/product-pages/$productPageCode/-utils/cashfree-checkout";
import { getPhonePeReturnUrl } from "@/services/phonepe-payment";
import { extractEasebuzzRedirectUrl } from "@/services/easebuzz-payment";

export interface VendorCheckoutUserData {
  email: string;
  username: string;
  full_name: string;
  mobile_number: string;
  date_of_birth: string;
  gender: string;
  address_line: string;
  city: string;
  region: string;
  pin_code: string;
  profile_pic_file_id: string;
  country: string;
}

export interface VendorCheckoutParams {
  instituteId: string;
  packageSessionId: string;
  enrollmentData: EnrollmentResponse;
  selectedPaymentPlan: PaymentPlan;
  selectedPaymentOption: PaymentOption;
  /** Amount after any applied coupon (major currency units). */
  amount: number;
  currency: string;
  description: string;
  paymentType: "donation" | "subscription" | "one-time" | "free";
  /** Receipt / profile email. */
  email: string;
  /** Learner mobile number. */
  contact: string;
  userData?: VendorCheckoutUserData;
  couponCode?: string | null;
  token: string;
}

// Cashfree / PhonePe enroll calls don't read gateway keys client-side, so we pass
// an empty gateway object purely to satisfy handlePaymentForEnrollment's non-null
// guard (its Stripe card block is gated on vendor === "STRIPE").
const EMPTY_GATEWAY = {} as PaymentGatewayDetails;

const commonEnrollArgs = (p: VendorCheckoutParams) => ({
  userEmail: p.email,
  receiptEmail: p.email,
  instituteId: p.instituteId,
  packageSessionId: p.packageSessionId,
  enrollmentData: p.enrollmentData,
  selectedPaymentPlan: p.selectedPaymentPlan,
  selectedPaymentOption: p.selectedPaymentOption,
  amount: p.amount,
  currency: p.currency,
  description: p.description,
  paymentType: p.paymentType,
  contact: p.contact,
  couponCode: p.couponCode ?? null,
  token: p.token,
  userData: p.userData,
});

/**
 * PhonePe: create the enrollment + get the hosted redirectUrl, then hand off to
 * PhonePe's page (full-page navigation — this function does not return on success).
 */
export const runPhonePeCheckout = async (
  p: VendorCheckoutParams
): Promise<void> => {
  const phonePeRedirectUrl = getPhonePeReturnUrl(p.instituteId);
  const result = await handlePaymentForEnrollment({
    ...commonEnrollArgs(p),
    vendor: "PHONEPE",
    phonePeRedirectUrl,
    paymentGatewayData: EMPTY_GATEWAY,
  });

  const redirectUrl = extractPhonePeRedirectUrl(result);
  if (!redirectUrl) {
    throw new Error(
      "Could not start PhonePe checkout. Please try again or contact support."
    );
  }

  // Stash the order id so `/payment-result` can resolve it even if PhonePe drops
  // the query params on the way back.
  const orderId = extractOrderId(result);
  if (orderId && typeof window !== "undefined") {
    try {
      localStorage.setItem(
        "phonepe_pending_order",
        JSON.stringify({ orderId, instituteId: p.instituteId })
      );
    } catch {
      /* ignore */
    }
  }

  window.location.href = redirectUrl;
};

/**
 * Easebuzz: create the enrollment + get the hosted redirectUrl, then hand off to
 * Easebuzz's page (full-page navigation; does not return on success).
 */
export const runEasebuzzCheckout = async (
  p: VendorCheckoutParams
): Promise<void> => {
  const result = await handlePaymentForEnrollment({
    ...commonEnrollArgs(p),
    vendor: "EASEBUZZ",
    paymentGatewayData: EMPTY_GATEWAY,
  });

  const redirectUrl = extractEasebuzzRedirectUrl(result);
  if (!redirectUrl) {
    throw new Error(
      "Could not start Easebuzz checkout. Please try again or contact support."
    );
  }
  window.location.href = redirectUrl;
};

export const CASHFREE_PHONE_MISSING_MESSAGE =
  "Your phone number is not added to your profile. Please add your phone number first, then you can make the payment.";
export const CASHFREE_PHONE_INVALID_MESSAGE =
  "The phone number in your profile is not valid. Please update it with a correct phone number, then you can make the payment.";

/**
 * Cashfree: create the enrollment (→ UserPlan + Cashfree order), then open the
 * Cashfree checkout with the order's session (ends on `/payment-result`).
 * Does not return on success.
 */
export const runCashfreeCheckout = async (
  p: VendorCheckoutParams
): Promise<void> => {
  // Cashfree refuses an order without a usable phone, and the enrollment is then
  // rolled back, so say so up front instead of failing with Cashfree's message.
  const phoneProblem = cashfreePhoneProblem(
    p.userData?.mobile_number || p.contact
  );
  if (phoneProblem === "missing") throw new Error(CASHFREE_PHONE_MISSING_MESSAGE);
  if (phoneProblem === "invalid") throw new Error(CASHFREE_PHONE_INVALID_MESSAGE);

  const result = await handlePaymentForEnrollment({
    ...commonEnrollArgs(p),
    vendor: "CASHFREE",
    paymentGatewayData: EMPTY_GATEWAY,
  });

  const userPlanId = extractUserPlanId(result);
  if (!userPlanId) {
    throw new Error(
      "Enrollment created but user plan ID not received. Please contact support."
    );
  }

  // The enroll call already made the Cashfree order; use its session. Only ask
  // for a new one (user-plan-payment) when the enroll answer carries none.
  const enrollData = result?.payment_response?.response_data;
  let paymentSessionId: string | undefined =
    enrollData?.paymentSessionId ?? enrollData?.payment_session_id;
  let environment: string | undefined = enrollData?.environment;
  let orderId: string = extractOrderId(result);
  if (!paymentSessionId) {
    const cfResponse = await initiateCashfreePayment(p.instituteId, userPlanId, {
      amount: p.amount,
      currency: p.currency || "INR",
      email: p.email,
      returnUrl: getCashfreeReturnUrl(),
      token: p.token,
    });
    paymentSessionId =
      cfResponse?.responseData?.paymentSessionId ??
      cfResponse?.responseData?.payment_session_id;
    environment = cfResponse?.responseData?.environment;
    orderId = cfResponse?.orderId || orderId;
  }
  if (!paymentSessionId) {
    throw new Error(
      "Failed to initialize payment. Please try again or contact support."
    );
  }

  // The SDK runs in the environment the session was made in (a sandbox SDK
  // rejects a production session).
  const opened = await openCashfreeCheckout(
    { paymentSessionId, environment },
    { orderId, instituteId: p.instituteId }
  );
  if (!opened.ok) {
    throw new Error(opened.message || "Failed to load Cashfree payment gateway.");
  }
};

export interface EwayCheckoutResult {
  /** PAID / FAILED / … (upper-cased) as reported synchronously by the enroll call. */
  status?: string;
  response: any;
}

export interface EwayEncryptedData {
  encryptedNumber: string;
  encryptedCVN: string;
  cardData: { name: string; expiryMonth: string; expiryYear: string };
}

/**
 * Eway: single synchronous charge with the eCrypt-encrypted card. Returns the
 * final status so the caller can route to success / polling / error.
 */
export const runEwayCheckout = async (
  p: VendorCheckoutParams & { ewayPaymentData: EwayEncryptedData }
): Promise<EwayCheckoutResult> => {
  const result = await handlePaymentForEnrollment({
    ...commonEnrollArgs(p),
    vendor: "EWAY",
    ewayPaymentData: p.ewayPaymentData,
    paymentGatewayData: EMPTY_GATEWAY,
  });
  return { status: extractEwayPaymentStatus(result), response: result };
};
