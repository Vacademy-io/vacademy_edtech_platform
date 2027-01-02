/**
 * Student Fees: every current learner with what they paid, owe and owe already.
 * Backend: admin_core_service `features/student_fees`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

const STUDENT_FEES_URL = `${BASE_URL}/admin-core-service/v1/student-fees`;

/** In the order a learner is judged: the first that fits. */
export const FEE_STATUSES = [
    'OVERDUE',
    'DUE_SOON',
    'PENDING',
    'UNRECORDED',
    'PAID',
    'NOTHING_DUE',
    'NO_PLAN',
] as const;
export type FeeStatus = (typeof FEE_STATUSES)[number];

export const FEE_SORTS = [
    'PRIORITY',
    'OLDEST_OVERDUE',
    'NEXT_DUE',
    'PENDING',
    'PAID',
    'NAME',
] as const;
export type FeeSort = (typeof FEE_SORTS)[number];

export interface StudentFeesFilter {
    /** Centre ids, and/or "NONE" for head office. Omit for every centre the caller may see. */
    sub_org_ids?: string[];
    package_session_ids?: string[];
    search?: string;
    statuses?: FeeStatus[];
    /** Overdue for more than / at most this many days. */
    min_days_overdue?: number;
    max_days_overdue?: number;
    sort?: FeeSort;
}

export interface Named {
    id: string;
    name: string | null;
}

export interface StudentFeesAccess {
    allowed: boolean;
    /** Centre staff: every figure on the page covers `centres` only. */
    limited_to_centres: boolean;
    centres: Named[];
}

export interface FeeLearner {
    user_id: string;
    full_name: string | null;
    email: string | null;
    mobile_number: string | null;
    parent_mobile_number: string | null;
    enrollment_number: string | null;
    batches: { package_session_id: string; name: string | null }[];
    centres: Named[];
    course_name: string | null;
    payment_type: string | null;
    plan_count: number;
    currency: string | null;
    /** paid + pending */
    total: number;
    paid: number;
    pending: number;
    overdue: number;
    due_soon: number;
    overdue_since: string | null;
    days_overdue: number;
    next_due_date: string | null;
    next_due_amount: number | null;
    pending_installments: number;
    last_payment_date: string | null;
    status: FeeStatus;
}

export interface FeeLearnersPage {
    content: FeeLearner[];
    total_elements: number;
    total_pages: number;
    number: number;
    size: number;
}

export interface FeeMoney {
    currency: string | null;
    total: number;
    paid: number;
    pending: number;
    overdue: number;
    due_soon: number;
    ageing: { up_to30: number; from31_to60: number; from61_to90: number; over90: number };
}

export interface FeeSummary {
    learners: number;
    due_soon_days: number;
    statuses: { status: FeeStatus; learners: number }[];
    /** One row per currency, largest first. */
    money: FeeMoney[];
}

export interface FeeGroup {
    /** Null: money that belongs to no batch (an invoice) or no centre (head office). */
    id: string | null;
    name: string | null;
    currency: string | null;
    learners: number;
    learners_overdue: number;
    total: number;
    paid: number;
    pending: number;
    overdue: number;
    due_soon: number;
}

const instituteId = (): string => {
    const id = getCurrentInstituteId();
    if (!id) throw new Error('Institute ID not found');
    return id;
};

const post = async <T>(path: string, filter: StudentFeesFilter, params = {}): Promise<T> =>
    (
        await authenticatedAxiosInstance.post<T>(
            `${STUDENT_FEES_URL}/${path}`,
            { ...filter, institute_id: instituteId() },
            { params }
        )
    ).data;

export const fetchStudentFeesAccess = async (): Promise<StudentFeesAccess> =>
    (
        await authenticatedAxiosInstance.get<StudentFeesAccess>(`${STUDENT_FEES_URL}/access`, {
            params: { instituteId: instituteId() },
        })
    ).data;

export const fetchFeeSummary = (filter: StudentFeesFilter) => post<FeeSummary>('summary', filter);

export const fetchFeeLearners = (filter: StudentFeesFilter, pageNo: number, pageSize: number) =>
    post<FeeLearnersPage>('learners', filter, { pageNo, pageSize });

export const fetchFeeGroups = (filter: StudentFeesFilter, by: 'BATCH' | 'CENTRE') =>
    post<FeeGroup[]>('groups', filter, { by });

const EXPORT_PAGE = 500;
export const EXPORT_LIMIT = 20_000;

/** Every learner matching the filter, up to EXPORT_LIMIT. `truncated` when there were more. */
export const fetchAllFeeLearners = async (
    filter: StudentFeesFilter
): Promise<{ rows: FeeLearner[]; truncated: boolean }> => {
    const rows: FeeLearner[] = [];
    for (let page = 0; rows.length < EXPORT_LIMIT; page++) {
        const data = await fetchFeeLearners(filter, page, EXPORT_PAGE);
        rows.push(...data.content);
        if (data.content.length < EXPORT_PAGE) return { rows, truncated: false };
    }
    return { rows: rows.slice(0, EXPORT_LIMIT), truncated: true };
};
