import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { buildMoveBody } from '../-utils/rescheduleDate';

export const RESCHEDULE_CLASS_DATE = `${BASE_URL}/admin-core-service/live-sessions/v1/reschedule-date`;

/** Moves one date of a recurring class; the rest of the series is not touched. */
export const rescheduleClassDate = async (
    body: ReturnType<typeof buildMoveBody>
): Promise<string> => {
    const response = await authenticatedAxiosInstance.post<string>(RESCHEDULE_CLASS_DATE, body, {
        headers: { Accept: '*/*', 'Content-Type': 'application/json' },
    });
    return response.data;
};

export const RESCHEDULE_CANCELLED_CLASS = `${BASE_URL}/admin-core-service/live-sessions/v1/reschedule-cancelled`;

/** Brings back a cancelled date of a recurring class at a new date and time. */
export const rescheduleCancelledClass = async (
    body: ReturnType<typeof buildMoveBody>
): Promise<string> => {
    const response = await authenticatedAxiosInstance.post<string>(
        RESCHEDULE_CANCELLED_CLASS,
        body,
        {
            headers: { Accept: '*/*', 'Content-Type': 'application/json' },
        }
    );
    return response.data;
};
