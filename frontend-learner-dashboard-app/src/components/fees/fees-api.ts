import axios from "axios";
import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import {
  LEARNER_FEE_MY_DUES,
  LEARNER_FEE_MY_RECEIPTS,
  LEARNER_FEE_PAY_INSTALLMENTS,
  PEYMENT_LOG_STATUS_URL,
  STUDENT_FEE_INVOICE_RECEIPTS,
  STUDENT_FEE_RECEIPT_DOWNLOAD_URL,
  USER_PLAN_WITH_PAYMENT_LOGS,
} from "@/constants/urls";
import type { FeeDueRow, InvoiceReceiptRow, LedgerRow, PlanDetailsRow } from "./fees-model";

const list = <T,>(data: unknown): T[] => (Array.isArray(data) ? (data as T[]) : []);

/** GET /learner/v1/fee/my-dues?instituteId= → StudentFeePaymentDTO[] (the caller's own, from the token). */
export async function fetchMyDues(instituteId: string): Promise<FeeDueRow[]> {
  const { data } = await authenticatedAxiosInstance.get(LEARNER_FEE_MY_DUES, { params: { instituteId } });
  return list<FeeDueRow>(data);
}

/** GET /learner/v1/fee/my-receipts?instituteId= → StudentFeeAllocationLedgerDTO[]. */
export async function fetchMyLedger(instituteId: string): Promise<LedgerRow[]> {
  const { data } = await authenticatedAxiosInstance.get(LEARNER_FEE_MY_RECEIPTS, { params: { instituteId } });
  return list<LedgerRow>(data);
}

/** GET /v1/admin/student-fee/{userId}/invoice-receipts?instituteId= → InvoiceReceiptDTO[] (a learner may read their own). */
export async function fetchMyInvoiceReceipts(userId: string, instituteId: string): Promise<InvoiceReceiptRow[]> {
  const { data } = await authenticatedAxiosInstance.get(STUDENT_FEE_INVOICE_RECEIPTS(userId), { params: { instituteId } });
  return list<InvoiceReceiptRow>(data);
}

/** GET /v1/user-plan/{id}/with-payment-logs → UserPlanDTO: the plan's gateway, currency and payments. */
export async function fetchPlanDetails(userPlanId: string): Promise<PlanDetailsRow> {
  const { data } = await authenticatedAxiosInstance.get<PlanDetailsRow>(USER_PLAN_WITH_PAYMENT_LOGS(userPlanId));
  return data;
}

/** GET /v1/admin/student-fee/receipt/{invoiceId}/download-url → { download_url, invoice_number, file_name }. */
export async function fetchReceiptDownloadUrl(invoiceId: string): Promise<{ url: string; fileName: string }> {
  const { data } = await authenticatedAxiosInstance.get<{ download_url?: string; file_name?: string }>(
    STUDENT_FEE_RECEIPT_DOWNLOAD_URL(invoiceId)
  );
  if (!data?.download_url) throw new Error("no download url");
  return { url: data.download_url, fileName: data.file_name || "receipt.pdf" };
}

export interface PayInstallmentsInput {
  instituteId: string;
  /** The learner's own installment ids, all of one plan. Each is charged its full balance. */
  installmentIds: string[];
  email: string;
  contact?: string;
}

/**
 * POST /learner/v1/fee/pay-installments (PayInstallmentsRequestDTO) → PaymentResponseDTO.
 * The server works out the amount, the currency and the gateway itself (from the
 * invite the learner joined through); nothing here can change what is charged.
 */
export async function payInstallments(input: PayInstallmentsInput): Promise<unknown> {
  const { data } = await authenticatedAxiosInstance.post(LEARNER_FEE_PAY_INSTALLMENTS, {
    institute_id: input.instituteId,
    student_fee_payment_ids: input.installmentIds,
    payment_initiation_request: {
      institute_id: input.instituteId,
      email: input.email,
      razorpay_request: { email: input.email, contact: input.contact || null },
    },
  });
  return data;
}

/** GET /open/v1/payment-log?paymentLogId= → PaymentLogDTO (the status the app's payment pages poll). */
export async function fetchPaymentLog(paymentLogId: string): Promise<unknown> {
  const { data } = await axios.get(PEYMENT_LOG_STATUS_URL, { params: { paymentLogId } });
  return data;
}
