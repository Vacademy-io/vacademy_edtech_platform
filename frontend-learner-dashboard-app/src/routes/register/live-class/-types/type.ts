import type { PublicPageConfig } from "../-templates/session-template-tokens";

export interface CustomField {
  id: string;
  fieldKey: string;
  fieldName: string;
  fieldType: string;
  defaultValue: string | null;
  config: string; // This can also be typed as an object if parsed
  formOrder: number;
  filter: boolean;
  sortable: boolean;
  mandatory: boolean;
}

export interface SessionCustomFieldsResponse {
  sessionId: string;
  sessionTitle: string;
  subject: string;
  startTime: string; // ISO date string
  lastEntryTime: string; // ISO date string
  accessLevel: string;
  instituteId: string;
  coverFileId: string;
  customFields: CustomField[];
  // Paid live sessions — absent/false for free sessions
  paymentRequired?: boolean;
  price?: number;
  currency?: string;
  // OTP verification the form must run before registering (per-session admin
  // config). Phone OTP is delivered over WhatsApp.
  requireEmailVerification?: boolean | null;
  requirePhoneVerification?: boolean | null;
  // WhatsApp template for the phone OTP; null = institute default template.
  whatsappOtpTemplateName?: string | null;
  /** The institute's WhatsApp number the code goes from (channel id); null = the default. */
  whatsappOtpSender?: string | null;
  // The institute's chosen page design (Live Session settings); absent = the standard page.
  publicPage?: PublicPageConfig | null;
}

// Response of register-and-pay / payment-info (snake_case from backend)
export interface LiveSessionPaymentInfo {
  registration_id: string | null;
  payment_required: boolean;
  payment_status: "PENDING" | "PAID" | null;
  invoice_id: string | null;
  total_amount: number | null;
  price: number | null;
  currency: string | null;
  institute_id: string | null;
  /** Masked email/phone — only on a lookup by registration id (personal join link). */
  masked_identity?: string | null;
}

export interface ApiError {
  response?: {
    data?: unknown;
    status?: number;
    statusText?: string;
  };
  message: string;
}

export interface FormFieldValue {
  value: string | number | boolean;
  label?: string;
}

export interface RegistrationFormValues {
  [key: string]: FormFieldValue | string;
}

export interface DropdownOption {
  name: string;
  label: string;
}

export interface SessionDetailsResponse {
  sessionId: string;
  scheduleId: string;
  instituteId: string;
  sessionStartTime: string;
  lastEntryTime: string;
  accessLevel: string;
  meetingType: string | null;
  linkType: string;
  sessionStreamingServiceType: string;
  defaultMeetLink: string;
  waitingRoomLink: string | null;
  waitingRoomTime: number;
  registrationFormLinkForPublicSessions: string | null;
  createdByUserId: string;
  title: string;
  descriptionHtml: string | null;
  notificationEmailMessage: string | null;
  attendanceEmailMessage: string | null;
  coverFileId: string | null;
  subject: string;
  thumbnailFileId: string | null;
  backgroundScoreFileId: string | null;
  status: string;
  recurrenceType: string;
  recurrenceKey: string;
  meetingDate: string;
  scheduleStartTime: string;
  scheduleLastEntryTime: string;
  customMeetingLink: string;
  customWaitingRoomMediaId: string | null;
}
