/**
 * What a payment or documents step asks for, and the calls staff use to work one. Kept apart
 * from onboarding-service, which stays about flows, steps and form fields.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { ONBOARDING_STEP_INSTANCES_BASE } from '@/constants/urls';
import type { OnboardingRoleAccess, OnboardingStepType } from './onboarding-service';

export const ONBOARDING_STEP_TYPES: OnboardingStepType[] = [
    'FORM',
    'DOCUMENTS',
    'PAYMENT',
    'EXAM',
    'INTERVIEW',
    'SELECTION',
    'ENROL',
    'TASK',
];

// ── Step settings (onboarding_step.step_type_config) ────────────────────────

export interface PaymentStepConfig {
    amount: string;
    /** What the payer sees on the invoice; empty = the step's name. */
    title: string;
    due_in_days: string;
    instructions: string;
}

export type CompareWith = 'NAME' | 'DATE_OF_BIRTH' | 'PHONE' | 'EMAIL';
export const COMPARE_WITH: CompareWith[] = ['NAME', 'DATE_OF_BIRTH', 'PHONE', 'EMAIL'];

export interface DocumentDetailConfig {
    key: string;
    label: string;
    compare_with?: CompareWith | null;
    last_four_only?: boolean;
}

export interface DocumentConfig {
    key: string;
    name: string;
    description: string;
    required: boolean;
    details: DocumentDetailConfig[];
}

export interface DocumentsStepConfig {
    instructions: string;
    review_required: boolean;
    documents: DocumentConfig[];
}

export const newKey = () => crypto.randomUUID();

export const emptyPaymentConfig = (): PaymentStepConfig => ({
    amount: '',
    title: '',
    due_in_days: '7',
    instructions: '',
});

export const emptyDocumentsConfig = (): DocumentsStepConfig => ({
    instructions: '',
    review_required: true,
    documents: [],
});

const text = (value: unknown) => (value === null || value === undefined ? '' : String(value));

export function readPaymentConfig(raw?: Record<string, unknown> | null): PaymentStepConfig {
    return {
        amount: text(raw?.amount),
        title: text(raw?.title),
        due_in_days: raw?.due_in_days === undefined ? '7' : text(raw.due_in_days),
        instructions: text(raw?.instructions),
    };
}

export function readDocumentsConfig(raw?: Record<string, unknown> | null): DocumentsStepConfig {
    const documents = Array.isArray(raw?.documents)
        ? (raw.documents as Partial<DocumentConfig>[])
        : [];
    return {
        instructions: text(raw?.instructions),
        review_required: raw?.review_required !== false,
        documents: documents.map((d) => ({
            key: d.key || newKey(),
            name: text(d.name),
            description: text(d.description),
            required: d.required !== false,
            details: d.details ?? [],
        })),
    };
}

/** Translation key of what is wrong with the settings, or null when they can be saved. */
export function paymentConfigProblem(config: PaymentStepConfig): string | null {
    const amount = config.amount.trim();
    if (!/^\d+(\.\d{1,2})?$/.test(amount) || Number(amount) <= 0) return 'payment.problems.amount';
    const days = config.due_in_days.trim();
    if (!/^\d+$/.test(days) || Number(days) > 365) return 'payment.problems.days';
    return null;
}

export function documentsConfigProblem(config: DocumentsStepConfig): string | null {
    if (config.documents.length === 0) return 'documents.problems.none';
    if (config.documents.some((d) => !d.name.trim())) return 'documents.problems.documentName';
    if (config.documents.some((d) => d.details.some((x) => !x.label.trim())))
        return 'documents.problems.detailName';
    return null;
}

export const paymentConfigPayload = (config: PaymentStepConfig): Record<string, unknown> => ({
    amount: config.amount.trim(),
    title: config.title.trim(),
    due_in_days: Number(config.due_in_days),
    instructions: config.instructions.trim(),
});

export const documentsConfigPayload = (config: DocumentsStepConfig): Record<string, unknown> => ({
    instructions: config.instructions.trim(),
    review_required: config.review_required,
    documents: config.documents.map((d) => ({
        ...d,
        name: d.name.trim(),
        description: d.description.trim(),
        details: d.details.map((x) => ({ ...x, label: x.label.trim() })),
    })),
});

/** The family pays and uploads, so unlike a form these start out open to them. */
export const familyRoleAccess = (): OnboardingRoleAccess[] =>
    ['ADMIN', 'STUDENT', 'PARENT'].map((role_key) => ({
        role_key,
        can_view: true,
        can_edit: true,
    }));

/**
 * Common papers offered as one-click starting points. Only a convenience: what is added is an
 * ordinary document the institute can rename, change or remove.
 */
export const DOCUMENT_SUGGESTIONS: {
    id: string;
    details: { id: string; compare_with?: CompareWith; last_four_only?: boolean }[];
}[] = [
    {
        id: 'photoId',
        details: [
            { id: 'fullName', compare_with: 'NAME' },
            { id: 'dateOfBirth', compare_with: 'DATE_OF_BIRTH' },
            { id: 'idNumber', last_four_only: true },
        ],
    },
    {
        id: 'birthCertificate',
        details: [
            { id: 'fullName', compare_with: 'NAME' },
            { id: 'dateOfBirth', compare_with: 'DATE_OF_BIRTH' },
        ],
    },
    {
        id: 'marksheet',
        details: [
            { id: 'fullName', compare_with: 'NAME' },
            { id: 'board' },
            { id: 'passingYear' },
            { id: 'result' },
        ],
    },
    {
        id: 'transferCertificate',
        details: [
            { id: 'fullName', compare_with: 'NAME' },
            { id: 'lastInstitution' },
            { id: 'lastClass' },
        ],
    },
    { id: 'addressProof', details: [{ id: 'fullName' }, { id: 'address' }] },
    { id: 'photo', details: [] },
];

// ── Working a step for one person ───────────────────────────────────────────

export interface OnboardingPayment {
    step_instance_id: string;
    title: string;
    instructions: string | null;
    amount: number | null;
    currency: string | null;
    due_date: string | null;
    status: 'PREPARING' | 'DUE' | 'PAID' | 'WAIVED' | 'CANCELLED';
    invoice_id: string | null;
    invoice_number: string | null;
    payment_link: string | null;
    waived_reason: string | null;
    can_manage: boolean;
}

export interface DocumentReadingValue {
    key: string;
    label: string;
    value: string | null;
    match: 'SAME' | 'DIFFERENT' | null;
    on_profile: string | null;
}

export interface OnboardingHandIn {
    id: string;
    status: 'IN_REVIEW' | 'APPROVED' | 'SENT_BACK';
    uploaded_at: string;
    review_note: string | null;
    files: { name: string; type: string; size: number }[];
    read_status: 'OFF' | 'READING' | 'READ' | 'FAILED' | null;
    read_error: 'NO_CREDITS' | 'UNREADABLE' | 'UNAVAILABLE' | null;
    reading: {
        looks_right: boolean | null;
        seen_as: string | null;
        clear: boolean | null;
        values: DocumentReadingValue[];
    } | null;
}

export interface OnboardingDocuments {
    step_instance_id: string;
    instructions: string | null;
    review_required: boolean;
    can_upload: boolean;
    can_review: boolean;
    ready: boolean;
    documents: {
        key: string;
        name: string;
        description: string | null;
        required: boolean;
        is_read: boolean;
        hand_in: OnboardingHandIn | null;
    }[];
}

export const onboardingPaymentKey = (id: string) => ['onboarding-step-payment', id] as const;
export const onboardingDocumentsKey = (id: string) => ['onboarding-step-documents', id] as const;

const base = (stepInstanceId: string) => `${ONBOARDING_STEP_INSTANCES_BASE}/${stepInstanceId}`;

export const fetchOnboardingPayment = async (id: string): Promise<OnboardingPayment> =>
    (await authenticatedAxiosInstance.get(`${base(id)}/payment`)).data;

export const changeOnboardingPayment = async (
    id: string,
    body: { amount: string; due_date: string | null }
): Promise<OnboardingPayment> =>
    (await authenticatedAxiosInstance.post(`${base(id)}/payment/change`, body)).data;

export const fetchOnboardingDocuments = async (id: string): Promise<OnboardingDocuments> =>
    (await authenticatedAxiosInstance.get(`${base(id)}/documents`)).data;

export const handInDocument = async (
    id: string,
    documentKey: string,
    files: File[]
): Promise<OnboardingDocuments> => {
    const form = new FormData();
    files.forEach((file) => form.append('files', file));
    const { data } = await authenticatedAxiosInstance.post(
        `${base(id)}/documents/${encodeURIComponent(documentKey)}`,
        form,
        { headers: { 'Content-Type': 'multipart/form-data' } }
    );
    return data;
};

export const reviewDocument = async (
    id: string,
    documentId: string,
    body: { approve: boolean; note?: string }
): Promise<OnboardingDocuments> =>
    (await authenticatedAxiosInstance.post(`${base(id)}/documents/${documentId}/review`, body))
        .data;

export const readDocumentAgain = async (
    id: string,
    documentId: string
): Promise<OnboardingDocuments> =>
    (await authenticatedAxiosInstance.post(`${base(id)}/documents/${documentId}/read-again`)).data;

/** The file itself: these papers have no link that works outside a signed-in session. */
export const openDocumentFile = async (
    id: string,
    documentId: string,
    index: number
): Promise<Blob> =>
    (
        await authenticatedAxiosInstance.get(`${base(id)}/documents/${documentId}/files/${index}`, {
            responseType: 'blob',
        })
    ).data;

/** The server's own words when it refuses something, e.g. "This fee is already paid". */
export function serverMessage(error: unknown, fallback: string): string {
    const data = (error as { response?: { data?: { ex?: string; message?: string } } })?.response
        ?.data;
    return data?.ex || data?.message || fallback;
}
