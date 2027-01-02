/**
 * Fee dues: every unpaid fee that is overdue or falls due today.
 * Backend: admin_core_service `features/fee_dues`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

const FEE_DUES_URL = `${BASE_URL}/admin-core-service/v1/fee-dues`;

export type FeeDueKind = 'INVOICE' | 'MEMBERSHIP';

export interface FeeDue {
    kind: FeeDueKind;
    invoice_id: string | null;
    /** Null for a membership due. */
    invoice_number: string | null;
    user_plan_id: string | null;
    user_id: string;
    learner_name: string | null;
    email: string | null;
    mobile: string | null;
    description: string | null;
    amount: number;
    currency: string | null;
    /** yyyy-MM-dd */
    due_date: string;
    days_overdue: number;
    /** Reminders are on hold for this fee. */
    held: boolean;
    /** yyyy-MM-dd; null while held means held until the hold is ended. */
    hold_until: string | null;
    centre_id: string | null;
}

export interface FeeDues {
    /** The institute's today, yyyy-MM-dd. */
    today: string;
    overdue: FeeDue[];
    due_today: FeeDue[];
}

export const fetchFeeDues = async (): Promise<FeeDues> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) throw new Error('Institute ID not found');
    const { data } = await authenticatedAxiosInstance.get<FeeDues>(FEE_DUES_URL, {
        params: { instituteId },
    });
    return {
        today: data?.today ?? '',
        overdue: data?.overdue ?? [],
        due_today: data?.due_today ?? [],
    };
};
