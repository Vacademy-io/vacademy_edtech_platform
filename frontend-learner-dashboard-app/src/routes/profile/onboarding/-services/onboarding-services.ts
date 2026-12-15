import authenticatedAxiosInstance from "@/lib/auth/axiosInstance";
import { BASE_URL } from "@/constants/urls";
import type { BookingSlotsResponse } from "@/routes/booking-response/-services/booking-services";

/**
 * Learner-facing Onboarding API client.
 *
 * These endpoints are learner-scoped: the backend resolves "who is asking"
 * from the JWT (`@RequestParam("user") CustomUserDetails`) server-side, so we
 * never send a subject/user id from here — only `instituteId` where required.
 * See admin_core_service `LearnerOnboardingController`.
 */
const ONBOARDING_BASE = `${BASE_URL}/admin-core-service/learner/onboarding`;

export type OnboardingInstanceStatus =
  | "IN_PROGRESS"
  | "COMPLETED"
  | "ABANDONED"
  | "CANCELLED";

export type OnboardingStepStatus =
  | "PENDING"
  | "IN_PROGRESS"
  | "COMPLETED"
  | "SKIPPED";

/** Open-ended so a type this build does not know yet still type-checks. */
export type OnboardingStepType =
  | "FORM"
  | "DOCUMENTS"
  | "PAYMENT"
  | "EXAM"
  | "INTERVIEW"
  | "SELECTION"
  | "ENROL"
  | "TASK"
  | (string & {});

export interface OnboardingStepInstanceDTO {
  id: string;
  onboarding_instance_id: string;
  step_id: string;
  step_name: string;
  step_type: OnboardingStepType;
  status: OnboardingStepStatus;
  entered_at: string | null;
  completed_at: string | null;
  completed_by_user_id: string | null;
  skip_reason: string | null;
  /** Whether the caller (resolved STUDENT/PARENT role) can actually act on this step --
   *  false for a create_student-configured step (always admin-only) or one whose step-level
   *  role_access denies this role edit permission. Used to avoid blocking the learner on a
   *  step only an admin can complete. */
  learner_can_act: boolean | null;
}

export interface OnboardingInstanceDTO {
  id: string;
  flow_id: string;
  institute_id: string;
  subject_user_id: string;
  /** Set only when the caller isn't the subject themself (a parent viewing a linked
   *  child's instance) — lets a parent with multiple children tell their cards apart. */
  subject_full_name: string | null;
  current_step_id: string | null;
  status: OnboardingInstanceStatus;
  started_by: string | null;
  started_at: string | null;
  completed_at: string | null;
  step_instances: OnboardingStepInstanceDTO[];
  /** The name the institute gave these steps, such as "Class 11 admission". */
  flow_name?: string | null;
  /** Steps still ahead, in order. Empty once this is over. */
  upcoming_steps?: { step_name: string; step_type: OnboardingStepType }[] | null;
  /** Set when these steps are an application for a place. */
  application?: { number: number; intake_name: string | null; courses: string[] } | null;
  /** They already study here, so an application must never keep them out of their account. */
  already_enrolled?: boolean | null;
}

export interface CurrentStepInfo {
  step: OnboardingStepInstanceDTO;
  /** False when there IS a current step but this caller can't act on it themself (e.g. an
   *  admin-only create_student step, or one whose role_access denies this role edit) --
   *  distinct from there being no current step at all. Lets callers show "this step is being
   *  handled by your admin" instead of just silently having nothing to show. */
  isActionable: boolean;
  /** Papers being checked, an exam being marked, a booked interview and a waiting list still show, so the
   *  family can see where each one stands. */
  showsWhileWaiting: boolean;
  /** Takes over the dashboard until it is done. Fees, exams, interviews and offers have dates of
   *  their own, so those are asked for in a banner and never lock the app. */
  locksDashboard: boolean;
}

const LOCKING_STEP_TYPES = ["FORM", "DOCUMENTS"];
const DATED_STEP_TYPES = ["PAYMENT", "EXAM", "INTERVIEW", "SELECTION"];
const SHOWN_WHILE_WAITING = ["DOCUMENTS", "EXAM", "INTERVIEW", "SELECTION"];

/**
 * The instance's current in-progress/pending step, if any — regardless of whether the caller
 * can act on it themself. Centralizes "which step is current" so /dashboard's gate and the
 * /onboarding page agree on the same notion of "current" and "actionable".
 */
export function getCurrentStepInfo(instance: OnboardingInstanceDTO): CurrentStepInfo | null {
  if (instance.status !== "IN_PROGRESS") return null;
  const step =
    instance.step_instances.find((s) => s.id === instance.current_step_id) ??
    instance.step_instances.find((s) => s.status === "IN_PROGRESS");
  if (!step) return null;
  if (step.status !== "IN_PROGRESS" && step.status !== "PENDING") return null;
  const isActionable =
    [...LOCKING_STEP_TYPES, ...DATED_STEP_TYPES].includes(step.step_type) &&
    step.learner_can_act !== false;
  return {
    step,
    isActionable,
    showsWhileWaiting: SHOWN_WHILE_WAITING.includes(step.step_type),
    locksDashboard:
      isActionable &&
      LOCKING_STEP_TYPES.includes(step.step_type) &&
      !(instance.application && instance.already_enrolled),
  };
}

/** Fetches every onboarding instance in progress (or completed) for the caller. */
export const getMyOnboardingInstances = async (
  instituteId: string
): Promise<OnboardingInstanceDTO[]> => {
  const response = await authenticatedAxiosInstance.get<OnboardingInstanceDTO[]>(
    `${ONBOARDING_BASE}/instances`,
    { params: { instituteId } }
  );
  return Array.isArray(response?.data) ? response.data : [];
};

export const getStepInstance = async (
  stepInstanceId: string
): Promise<OnboardingStepInstanceDTO> => {
  const response = await authenticatedAxiosInstance.get<OnboardingStepInstanceDTO>(
    `${ONBOARDING_BASE}/step-instances/${stepInstanceId}`
  );
  return response.data;
};

/**
 * Submits a FORM step. `payload` is keyed by institute_custom_field_id.
 * The server re-validates mandatory fields and per-field edit permission on
 * every submit — a rejected submission (e.g. missing mandatory field) throws
 * (HTTP 400), it is NOT reflected as a non-2xx `data` shape. Callers must
 * catch and surface `getOnboardingApiErrorMessage(error, ...)`.
 */
export const submitStepInstance = async (
  stepInstanceId: string,
  payload: Record<string, string>
): Promise<OnboardingStepInstanceDTO> => {
  const response = await authenticatedAxiosInstance.post<OnboardingStepInstanceDTO>(
    `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/submit`,
    { payload }
  );
  return response.data;
};

/**
 * One field of a FORM step, already resolved for the caller's own role: a field the caller
 * can't VIEW is simply absent from the response (not sent with some canView=false flag), and
 * `can_edit` says whether they may change `value` — a view-only field should render read-only,
 * pre-filled with `value`. Replaces the previous generic (role-unaware) feature-fields lookup,
 * which returned every field mapped to the step as if it were always editable.
 */
export interface OnboardingResolvedFieldDTO {
  institute_custom_field_id: string;
  field_name: string | null;
  /**
   * The field's configured type — text | dropdown | number | email | url | date | phone |
   * textarea | checkbox | radio | file | multi_select. Without it the form could only ever
   * render a plain text box, so a dropdown, date or file field degraded to free text.
   */
  field_type: string | null;
  /** custom_fields.config JSON verbatim — CustomFieldRenderer parses options / file limits out of it. */
  config: string | null;
  default_value: string | null;
  field_order: number | null;
  is_mandatory: boolean | null;
  can_edit: boolean | null;
  value: string | null;
  /** What they already told the institute when they enquired. Only while nothing is submitted yet. */
  suggested_value?: string | null;
}

/** Fields configured for one FORM step, resolved for the caller's own role — see `OnboardingResolvedFieldDTO`. */
export const getResolvedStepFields = async (
  stepInstanceId: string
): Promise<OnboardingResolvedFieldDTO[]> => {
  const response = await authenticatedAxiosInstance.get<OnboardingResolvedFieldDTO[]>(
    `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/fields`
  );
  return Array.isArray(response?.data) ? response.data : [];
};

/** One step of the onboarding, with whatever was recorded on it. */
export interface OnboardingSubmittedStepDTO {
  step_instance_id: string;
  step_id: string;
  step_name: string;
  step_order: number | null;
  status: OnboardingStepStatus;
  completed_at: string | null;
  skip_reason: string | null;
  fields: OnboardingResolvedFieldDTO[];
}

/**
 * The whole filled-in history of one onboarding instance in a single call — what backs the
 * "my onboarding details" summary the learner can open long after the flow finished.
 * Per-step `getResolvedStepFields` is still the right call for the live FORM (one step), but
 * would turn this view into one request per step.
 *
 * Already filtered server-side to the fields this caller's role may VIEW, hidden fields
 * excluded — the same rules the form itself applies.
 */
export const getSubmittedSteps = async (
  instanceId: string
): Promise<OnboardingSubmittedStepDTO[]> => {
  const response = await authenticatedAxiosInstance.get<OnboardingSubmittedStepDTO[]>(
    `${ONBOARDING_BASE}/instances/${instanceId}/submitted-steps`
  );
  return Array.isArray(response?.data) ? response.data : [];
};

/**
 * Extracts a human-readable message from a backend error. VacademyException
 * responses carry the message in `ex` ({ url, ex, responseCode, date }); we
 * also tolerate `message`/`error` shapes, falling back to the provided text.
 */
export const getOnboardingApiErrorMessage = (
  error: unknown,
  fallback: string
): string => {
  const err = error as {
    response?: { data?: { ex?: string; message?: string; error?: string } };
  };
  return (
    err?.response?.data?.ex ||
    err?.response?.data?.message ||
    err?.response?.data?.error ||
    fallback
  );
};

// ── Payment and documents steps ─────────────────────────────────────────────

export interface OnboardingPaymentDTO {
  step_instance_id: string;
  title: string;
  instructions: string | null;
  amount: number | null;
  currency: string | null;
  due_date: string | null;
  status: "PREPARING" | "DUE" | "PAID" | "WAIVED" | "CANCELLED";
  invoice_id: string | null;
}

export interface OnboardingPaperDTO {
  key: string;
  name: string;
  description: string | null;
  required: boolean;
  hand_in: {
    id: string;
    status: "IN_REVIEW" | "APPROVED" | "SENT_BACK";
    uploaded_at: string;
    review_note: string | null;
    files: { name: string; type: string; size: number }[];
  } | null;
}

export interface OnboardingDocumentsDTO {
  step_instance_id: string;
  instructions: string | null;
  review_required: boolean;
  can_upload: boolean;
  /** Everything required is in (and approved, where the institute checks papers). */
  ready: boolean;
  documents: OnboardingPaperDTO[];
}

export const getOnboardingPayment = async (
  stepInstanceId: string
): Promise<OnboardingPaymentDTO> =>
  (
    await authenticatedAxiosInstance.get<OnboardingPaymentDTO>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/payment`
    )
  ).data;

export const getOnboardingDocuments = async (
  stepInstanceId: string
): Promise<OnboardingDocumentsDTO> =>
  (
    await authenticatedAxiosInstance.get<OnboardingDocumentsDTO>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/documents`
    )
  ).data;

export const handInDocument = async (
  stepInstanceId: string,
  documentKey: string,
  files: File[]
): Promise<OnboardingDocumentsDTO> => {
  const form = new FormData();
  files.forEach((file) => form.append("files", file));
  const response = await authenticatedAxiosInstance.post<OnboardingDocumentsDTO>(
    `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/documents/${encodeURIComponent(documentKey)}`,
    form,
    { headers: { "Content-Type": "multipart/form-data" } }
  );
  return response.data;
};

/** These papers have no link that works outside a signed-in session, so the bytes come here. */
export const openDocumentFile = async (
  stepInstanceId: string,
  documentId: string,
  index: number
): Promise<Blob> =>
  (
    await authenticatedAxiosInstance.get(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/documents/${documentId}/files/${index}`,
      { responseType: "blob" }
    )
  ).data;

export const MAX_FILES_PER_DOCUMENT = 6;
export const MAX_DOCUMENT_BYTES = 10 * 1024 * 1024;

/** Caught here so nobody waits for a long upload on a phone only to be refused. */
export function uploadProblem(files: File[]): "tooMany" | "tooBig" | "wrongType" | null {
  if (files.length > MAX_FILES_PER_DOCUMENT) return "tooMany";
  if (files.some((f) => f.size > MAX_DOCUMENT_BYTES)) return "tooBig";
  if (files.some((f) => !/^(image\/(jpeg|png|webp)|application\/pdf)$/.test(f.type)))
    return "wrongType";
  return null;
}

// ── Offers ──────────────────────────────────────────────────────────────────

/** The institute tells people itself when they were not selected: here that reads PENDING. */
export interface OfferChoiceDTO {
  id: string;
  programme_name: string | null;
  level_name: string | null;
  decision:
    | "PENDING"
    | "OFFERED"
    | "WAITLISTED"
    | "ACCEPTED"
    | "DECLINED"
    | "RELEASED"
    | "ENROLLED";
  offer_expires_on: string | null;
  expired: boolean;
}

export interface OnboardingSelectionDTO {
  intake_name: string | null;
  message: string | null;
  choices: OfferChoiceDTO[];
  can_respond: boolean;
}

export const getOnboardingSelection = async (
  stepInstanceId: string
): Promise<OnboardingSelectionDTO> =>
  (
    await authenticatedAxiosInstance.get<OnboardingSelectionDTO>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/selection`
    )
  ).data;

// ── Exam and interview steps ────────────────────────────────────────────────

export interface OnboardingExamDTO {
  step_instance_id: string;
  mode: "ONLINE" | "IN_PERSON";
  /** MARKING covers every result the institute has yet to speak to the family about. */
  state: "PREPARING" | "NOT_TAKEN" | "MARKING" | "PASSED";
  instructions: string | null;
  assessment_id: string | null;
  assessment_name: string | null;
  opens_at: string | null;
  closes_at: string | null;
  /** False for a parent: the exam is on the student's own login. */
  can_edit: boolean;
}

export interface OnboardingInterviewDTO {
  step_instance_id: string;
  state: "TO_BOOK" | "SCHEDULED" | "AWAITING_DECISION" | "DECIDED";
  instructions: string | null;
  can_pick_time: boolean;
  duration_minutes: number | null;
  timezone: string | null;
  booking_horizon_days: number | null;
  starts_at: string | null;
  ends_at: string | null;
  awaiting_approval: boolean;
  place: string | null;
  link: string | null;
  host_name: string | null;
  can_edit: boolean;
}

export const getOnboardingExam = async (stepInstanceId: string): Promise<OnboardingExamDTO> =>
  (
    await authenticatedAxiosInstance.get<OnboardingExamDTO>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/exam`
    )
  ).data;

/** Where somebody stands with the exam's opening hours. */
export function examWindow(
  exam: Pick<OnboardingExamDTO, "opens_at" | "closes_at">,
  now: Date = new Date()
): "NOT_YET" | "OPEN" | "CLOSED" {
  if (exam.opens_at && new Date(exam.opens_at) > now) return "NOT_YET";
  if (exam.closes_at && new Date(exam.closes_at) <= now) return "CLOSED";
  return "OPEN";
}

export const getOnboardingInterview = async (
  stepInstanceId: string
): Promise<OnboardingInterviewDTO> =>
  (
    await authenticatedAxiosInstance.get<OnboardingInterviewDTO>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/interview`
    )
  ).data;

export const getInterviewSlots = async (
  stepInstanceId: string,
  range: { from: string; to: string; tz: string }
): Promise<BookingSlotsResponse> =>
  (
    await authenticatedAxiosInstance.get<BookingSlotsResponse>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/interview/slots`,
      { params: range }
    )
  ).data;

/** Books the time, or moves the meeting there when one is already booked. */
export const bookInterview = async (
  stepInstanceId: string,
  time: { start_time: string; timezone: string }
): Promise<OnboardingInterviewDTO> =>
  (
    await authenticatedAxiosInstance.post<OnboardingInterviewDTO>(
      `${ONBOARDING_BASE}/step-instances/${stepInstanceId}/interview/book`,
      time
    )
  ).data;
