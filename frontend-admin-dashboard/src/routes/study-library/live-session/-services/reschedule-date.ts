import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { Clash } from '@/services/class-timetable';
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

export const RESCHEDULE_CLASHES = `${BASE_URL}/admin-core-service/live-sessions/v1/reschedule-clashes`;

/** What the new time runs into; nothing is saved. */
export interface RescheduleClashPreview {
    clashes: Clash[];
    /** The institute stops such a save unless an admin gives a reason. */
    blocked: boolean;
    /** Clashing class dates whose meeting room this date can use instead. Absent on older servers. */
    shareableScheduleIds?: string[];
}

/** Other classes of the same teacher or batches at the new time, shown before the move is saved. */
export const previewRescheduleClashes = async (
    body: ReturnType<typeof buildMoveBody>
): Promise<RescheduleClashPreview> => {
    const response = await authenticatedAxiosInstance.post<RescheduleClashPreview>(
        RESCHEDULE_CLASHES,
        body,
        {
            headers: { Accept: '*/*', 'Content-Type': 'application/json' },
        }
    );
    return response.data;
};
