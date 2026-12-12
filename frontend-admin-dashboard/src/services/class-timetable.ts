import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/** Rooms, timetable, single-date changes and roll call (backend: features/class_timetable). */
const API = `${BASE_URL}/admin-core-service/class-timetable/v1`;

export type DeliveryMode = 'ONLINE' | 'IN_PERSON' | 'BOTH';
export type RollCallStatus = 'PRESENT' | 'LATE' | 'ABSENT' | 'LEAVE';

export interface ClassVenue {
    id?: string;
    subOrgId?: string | null;
    name: string;
    building?: string | null;
    floor?: string | null;
    capacity?: number | null;
    latitude?: number | null;
    longitude?: number | null;
    radiusM?: number | null;
    classroomRoomId?: string | null;
}

export interface Named {
    id: string;
    name: string | null;
}

export interface TimetableClass {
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
    venue: ClassVenue | null;
    teachers: Named[];
    substituted: boolean;
    batches: Named[];
    rollCallTaken: boolean;
}

export interface Clash {
    kind: 'TEACHER' | 'ROOM' | 'BATCH';
    resource: Named;
    date: string;
    startTime: string;
    endTime: string | null;
    otherSessionId: string;
    otherScheduleId: string;
    otherTitle: string;
    otherStartTime: string;
    otherEndTime: string | null;
}

export interface ClashResult {
    clashes: Clash[];
    blocked: boolean;
}

export interface ChangedDate {
    scheduleId: string;
    date: string;
    startTime: string;
    teacherChanged: boolean;
    placeChanged: boolean;
}

export interface RollCallEntry {
    userId: string;
    name?: string | null;
    status: RollCallStatus | null;
    lateMinutes?: number | null;
    note?: string | null;
}

export interface RollCall {
    classDetails: TimetableClass;
    taken: boolean;
    entries: RollCallEntry[];
}

/** Leave a field out to keep it. Empty goes back to what the series says. */
export interface DateChange {
    teacherUserIds?: string[];
    deliveryMode?: DeliveryMode | '';
    venueId?: string;
    reason?: string;
    clashOverrideReason?: string;
}

export interface TimetableQuery {
    instituteId: string;
    from: string;
    to: string;
    teacherUserId?: string;
    venueId?: string;
    batchId?: string;
}

const get = async <T>(path: string, params?: object): Promise<T> =>
    (await authenticatedAxiosInstance.get<T>(`${API}${path}`, { params })).data;

export const venuesKey = (instituteId: string) => ['class-venues', instituteId];

export const getVenues = (instituteId: string) => get<ClassVenue[]>('/venues', { instituteId });

export const saveVenue = async (instituteId: string, venue: ClassVenue): Promise<ClassVenue> => {
    const config = { params: { instituteId } };
    const { data } = venue.id
        ? await authenticatedAxiosInstance.put(`${API}/venues/${venue.id}`, venue, config)
        : await authenticatedAxiosInstance.post(`${API}/venues`, venue, config);
    return data;
};

export const deleteVenue = async (instituteId: string, venueId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(`${API}/venues/${venueId}`, {
        params: { instituteId },
    });
};

export const getTimetable = (query: TimetableQuery) => get<TimetableClass[]>('/timetable', query);

export const getChangedDates = (sessionId: string) =>
    get<ChangedDate[]>(`/sessions/${sessionId}/changed-dates`);

/** Clashes the saved dates of a class would have with these teachers and batches. */
export const checkSavedClassClashes = async (request: {
    instituteId: string;
    sessionId: string;
    teacherUserIds: string[];
    batchIds: string[];
}): Promise<ClashResult> =>
    (await authenticatedAxiosInstance.post<ClashResult>(`${API}/clash-check`, request)).data;

export const changeClassDate = async (
    scheduleId: string,
    change: DateChange
): Promise<TimetableClass> =>
    (await authenticatedAxiosInstance.put<TimetableClass>(`${API}/schedules/${scheduleId}`, change))
        .data;

export const getRollCall = (scheduleId: string) =>
    get<RollCall>(`/schedules/${scheduleId}/roll-call`);

export const saveRollCall = async (
    scheduleId: string,
    entries: RollCallEntry[]
): Promise<RollCall> =>
    (
        await authenticatedAxiosInstance.put<RollCall>(
            `${API}/schedules/${scheduleId}/roll-call`,
            { entries }
        )
    ).data;

/** The backend's own words for a refused request, when it gave any. */
export const apiMessage = (error: unknown): string | undefined =>
    (error as { response?: { data?: { ex?: string } } })?.response?.data?.ex || undefined;

/** A save refused because the institute blocks clashes; an admin may repeat it with a reason. */
export const isClashRefusal = (error: unknown): boolean =>
    (error as { response?: { status?: number } })?.response?.status === 409;

/** A day without classes, from the institute's holiday calendar. */
export interface ClassHoliday {
    date: string;
    name: string;
    /** Classes still planned that day. */
    classes: number;
}

export const classHolidaysKey = (instituteId: string, from: string, to: string) => [
    'class-holidays',
    instituteId,
    from,
    to,
];

export const getClassHolidays = (params: { instituteId: string; from: string; to: string }) =>
    get<ClassHoliday[]>('/holidays', params);

/** Cancels every class of a holiday; returns how many. */
export const cancelHolidayClasses = async (request: {
    instituteId: string;
    date: string;
    notifyStudents: boolean;
}): Promise<number> =>
    (await authenticatedAxiosInstance.post<number>(`${API}/holidays/cancel-classes`, request)).data;

/** Clashes a new class's dates would have with classes already saved. */
export const checkNewClassClashes = async (request: {
    instituteId: string;
    timezone: string;
    slots: { date: string; startTime: string; endTime: string }[];
    teacherUserIds: string[];
    batchIds: string[];
    venueId?: string;
}): Promise<ClashResult> =>
    (await authenticatedAxiosInstance.post<ClashResult>(`${API}/clash-check`, request)).data;
