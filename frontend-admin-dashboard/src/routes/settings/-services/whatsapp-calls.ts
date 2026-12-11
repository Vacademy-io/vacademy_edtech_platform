import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

const URL = `${BASE_URL}/admin-core-service/v1/telephony/whatsapp-calls`;

/** Read live from Meta. Everything but `connected` is missing when there is no direct Meta number. */
export interface WhatsAppCallReadiness {
    connected: boolean;
    hasAppSecret?: boolean;
    /** The saved App ID is the app the access token belongs to (the one that signs calls). */
    appMatches?: boolean;
    appName?: string | null;
    number?: string | null;
    onWhatsAppBusinessApp?: boolean;
    callingOn?: boolean;
    error?: string;
}

export const fetchWhatsAppCallReadiness = async (
    instituteId: string
): Promise<WhatsAppCallReadiness> =>
    (await authenticatedAxiosInstance.get(URL, { params: { instituteId } })).data;

export const setWhatsAppCalling = async (
    instituteId: string,
    on: boolean
): Promise<WhatsAppCallReadiness> =>
    (await authenticatedAxiosInstance.put(`${URL}/calling`, null, { params: { instituteId, on } }))
        .data;
