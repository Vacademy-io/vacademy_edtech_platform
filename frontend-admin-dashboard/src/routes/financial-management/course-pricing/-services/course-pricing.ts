/**
 * Every course of the institute with its price.
 * Backend: admin_core_service `features/course_pricing`.
 */
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

export type CoursePricingCheck = 'DEFAULT_IS_FREE' | 'NOBODY_CAN_JOIN';

export interface CoursePricing {
    course_id: string;
    course_name: string | null;
    batch_count: number;
    learner_count: number;
    /** Links that accept people today; prices and types come from these only. */
    open_links: number;
    total_links: number;
    /** SUBSCRIPTION | ONE_TIME | FREE | DONATION | CPO */
    types: string[];
    /** One range per currency; currency is '' when the plans name none. */
    prices: { currency: string; min: number; max: number }[];
    checks: CoursePricingCheck[];
}

export const fetchCoursePricing = async (): Promise<CoursePricing[]> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) throw new Error('Institute ID not found');
    const { data } = await authenticatedAxiosInstance.get<CoursePricing[]>(
        `${BASE_URL}/admin-core-service/v1/course-pricing`,
        { params: { instituteId } }
    );
    return data;
};
