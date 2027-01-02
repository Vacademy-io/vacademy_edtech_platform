import axios from 'axios';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

/**
 * Public live classes / webinars an admin published to the course catalogue (the
 * "Publish to Course Catalogue" tick on a public live class). Read from the same open
 * endpoint the website's `liveSessions` section uses, so the builder preview shows what
 * visitors will see.
 */
export interface CatalogueLiveSession {
    session_id: string;
    schedule_id: string;
    title: string;
    description_text: string | null;
    starts_at: string;
    timezone: string;
    is_paid: boolean;
    price: number | null;
    currency: string | null;
    image_url?: string | null;
}

export const LIVE_SESSION_CATALOGUE_QUERY_KEY = ['live-sessions-catalogue-preview'] as const;

export const listCatalogueLiveSessions = async (limit = 24): Promise<CatalogueLiveSession[]> => {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return [];
    const res = await axios.get<{ data?: CatalogueLiveSession[] }>(
        `${BASE_URL}/admin-core-service/open/v1/live-sessions/catalogue`,
        { params: { instituteId, days: 90, limit }, withCredentials: false }
    );
    return res.data?.data ?? [];
};
