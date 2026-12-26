import axios from "axios";
import {
  BASE_URL_LEARNER_DASHBOARD,
  EASEBUZZ_PAYMENT_STATUS_URL,
} from "@/constants/urls";

/**
 * Easebuzz hosted checkout is a full-page redirect flow (no SDK in the browser):
 *  1. The enrol call creates the enrolment + payment log and asks Easebuzz for a
 *     hosted payment page; the response carries `response_data.redirectUrl`.
 *  2. The learner is sent to that page to pay.
 *  3. Easebuzz posts the browser to the backend, which forwards it to the URL from
 *     {@link getEasebuzzReturnUrl} with `orderId`, `instituteId` and
 *     `vendor=EASEBUZZ` added.
 *  4. The result page polls {@link getEasebuzzPaymentStatus} until the payment is
 *     confirmed (PAID) or FAILED.
 */

/** Page the learner comes back to after paying; the backend adds the order to it. */
export const getEasebuzzReturnUrl = (): string => {
  const base =
    typeof window !== "undefined"
      ? window.location.origin
      : BASE_URL_LEARNER_DASHBOARD;
  return `${base}/payment-result`;
};

/** Hosted payment page URL returned by an enrol / payment call. */
export const extractEasebuzzRedirectUrl = (
  enrollResponse: unknown
): string | undefined => {
  const r = enrollResponse as {
    payment_response?: {
      response_data?: { redirectUrl?: string; redirect_url?: string };
    };
  } | null;
  const rd = r?.payment_response?.response_data;
  return rd?.redirectUrl || rd?.redirect_url || undefined;
};

/** `status` is PAID, FAILED or PAYMENT_PENDING. */
export interface EasebuzzPaymentStatusResponse {
  status?: string;
  details?: Record<string, unknown>;
  [key: string]: unknown;
}

/**
 * Asks the backend for the order's status; while it is unpaid the backend also
 * asks Easebuzz, so a missed webhook does not leave a paid learner waiting.
 * No auth required.
 */
export const getEasebuzzPaymentStatus = async (
  orderId: string,
  instituteId: string
): Promise<EasebuzzPaymentStatusResponse> => {
  const isValidInstitute =
    !!instituteId && instituteId !== "null" && instituteId.trim() !== "";
  const params = isValidInstitute ? { instituteId } : {};
  const response = await axios.get(
    `${EASEBUZZ_PAYMENT_STATUS_URL}/${encodeURIComponent(orderId)}`,
    { params }
  );
  return response.data;
};
