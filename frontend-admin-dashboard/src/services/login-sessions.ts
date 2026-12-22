import { queryOptions } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { GET_LOGIN_SESSIONS } from '@/constants/urls';

/** One login of a learner, as GET /auth-service/v1/login-sessions returns it. Times are ISO UTC. */
export interface LoginSession {
    id: string;
    device_type: 'mobile' | 'tablet' | 'desktop' | 'unknown';
    /** "iPhone", "SM-S918B", "Mac"; null when the login has no recorded device. */
    device_name: string | null;
    os: string | null;
    /** "Chrome 131", or "App" for the institute's mobile app. */
    browser: string | null;
    app: boolean;
    ip_address: string | null;
    city: string | null;
    region: string | null;
    country: string | null;
    country_code: string | null;
    /** Approximate centre of the place (from the IP, not the device). */
    latitude: number | null;
    longitude: number | null;
    /** Internet provider, e.g. "Reliance Jio", "Vodafone Idea", and its AS number. */
    network: string | null;
    asn: number | null;
    ip_version: 'IPv4' | 'IPv6' | null;
    /** The browser or app's own User-Agent text. */
    user_agent: string | null;
    login_time: string | null;
    last_activity_time: string | null;
    logout_time: string | null;
    /** Not logged out and used in the last 24 hours. */
    active: boolean;
    duration_minutes: number | null;
}

export interface LoginSessionsSummary {
    online: boolean;
    last_active_time: string | null;
    last_login_time: string | null;
    sessions_in_range: number;
    devices_in_range: number;
    locations_in_range: number;
    /** Different IP addresses the learner's own devices used in the range. */
    ips_in_range: number;
}

export interface LoginSessionsResponse {
    summary: LoginSessionsSummary;
    /** Logins used in the last 24 hours and not logged out. */
    active_sessions: LoginSession[];
    sessions: LoginSession[];
    page: number;
    size: number;
    total: number;
    /** READY, LOADING (places appear on a refresh) or UNAVAILABLE. */
    location_status: 'READY' | 'LOADING' | 'UNAVAILABLE';
}

export interface LoginSessionsParams {
    userId: string;
    instituteId: string;
    /** Epoch milliseconds. */
    from: number;
    to: number;
    page: number;
    size: number;
}

async function fetchLoginSessions(params: LoginSessionsParams): Promise<LoginSessionsResponse> {
    const response = await authenticatedAxiosInstance.get<LoginSessionsResponse>(GET_LOGIN_SESSIONS, {
        params: {
            userId: params.userId,
            instituteId: params.instituteId,
            from: params.from,
            to: params.to,
            page: params.page,
            size: params.size,
        },
    });
    return response.data;
}

export function getLoginSessionsQuery(params: LoginSessionsParams) {
    return queryOptions({
        queryKey: [
            'LOGIN_SESSIONS',
            params.userId,
            params.instituteId,
            params.from,
            params.to,
            params.page,
            params.size,
        ],
        queryFn: () => fetchLoginSessions(params),
        staleTime: 30_000,
        enabled: !!params.userId && !!params.instituteId,
    });
}
