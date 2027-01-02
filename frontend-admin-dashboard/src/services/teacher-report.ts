import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { DeliveryMode, Named } from './class-timetable';

/** What teachers taught (backend: class_timetable/service/TeachingRecordService). */
const API = `${BASE_URL}/admin-core-service/class-timetable/v1/teacher-report`;

export type TeachingStatus = 'UPCOMING' | 'TAUGHT' | 'NOT_TAUGHT' | 'NO_RECORD' | 'COVERED';
export type TimeBasis = 'MEASURED' | 'SCHEDULED' | 'CORRECTED';

/** One teacher on one date of a class. Null means the platform did not measure it. */
export interface TeachingRecord {
    scheduleId: string;
    sessionId: string;
    title: string;
    subject: string | null;
    /** yyyy-MM-dd and HH:mm on the class's own clock. */
    date: string;
    startTime: string;
    endTime: string | null;
    timezone: string;
    deliveryMode: DeliveryMode;
    teacher: Named;
    substitute: boolean;
    covering: Named | null;
    status: TeachingStatus;
    scheduledMinutes: number;
    taughtMinutes: number | null;
    basis: TimeBasis | null;
    joinedAt: string | null;
    leftAt: string | null;
    lateMinutes: number | null;
    earlyMinutes: number | null;
    overMinutes: number | null;
    rollCallAt: string | null;
    reportPending: boolean;
    correctionReason: string | null;
}

export interface TeacherSummary {
    teacher: Named;
    classes: number;
    taught: number;
    noRecord: number;
    upcoming: number;
    coveredByOthers: number;
    coveredForOthers: number;
    scheduledMinutes: number;
    taughtMinutes: number;
    arrivalsMeasured: number;
    onTime: number;
}

export interface TeacherReport {
    graceMinutes: number;
    canCorrect: boolean;
    teachers: TeacherSummary[];
    records: TeachingRecord[];
}

export const TEACHER_REPORT_KEY = 'teacher-report';

export const getTeacherReport = async (params: {
    instituteId: string;
    from: string;
    to: string;
}): Promise<TeacherReport> =>
    (await authenticatedAxiosInstance.get<TeacherReport>(API, { params })).data;

/** No minutes takes an earlier correction back. */
export const correctTeachingTime = async (correction: {
    scheduleId: string;
    userId: string;
    minutes: number | null;
    reason: string;
}): Promise<TeachingRecord> =>
    (await authenticatedAxiosInstance.post<TeachingRecord>(`${API}/corrections`, correction)).data;
