import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { useQuery } from '@tanstack/react-query';

export const LIVE_CLASS_USAGE_URL = `${BASE_URL}/admin-core-service/institute/v1/usage/live-classes`;

/** Times are local to the institute (`timezone`), formatted yyyy-MM-ddTHH:mm. */
export interface LiveClassUsageClass {
    schedule_id: string;
    session_id: string;
    title: string | null;
    start: string;
    end: string;
    minutes: number;
    deleted: boolean;
    /** scheduled | attendance | recording | deleted_after_start */
    counted_because: string;
}

export interface LiveClassUsageDay {
    date: string;
    first_class_start: string;
    last_class_end: string;
    server_start: string;
    server_end: string;
    /** When the server was on; several when a gap between classes was over two hours. */
    server_windows: { start: string; end: string; minutes: number }[];
    billed_minutes: number;
    class_minutes: number;
    classes: number;
    deleted_classes: number;
    in_progress: boolean;
    class_list: LiveClassUsageClass[];
}

export interface LiveClassUsage {
    institute_id: string;
    month: string;
    timezone: string;
    padding_minutes: number;
    total_billed_minutes: number;
    total_class_minutes: number;
    total_classes: number;
    total_deleted_classes: number;
    days_with_classes: number;
    days: LiveClassUsageDay[];
}

export function useLiveClassUsage(instituteId: string | undefined, month: string) {
    return useQuery({
        queryKey: ['live-class-usage', instituteId, month],
        enabled: !!instituteId,
        staleTime: 5 * 60 * 1000,
        queryFn: async () => {
            const { data } = await authenticatedAxiosInstance.get<LiveClassUsage>(LIVE_CLASS_USAGE_URL, {
                params: { instituteId, month },
            });
            return data;
        },
    });
}
