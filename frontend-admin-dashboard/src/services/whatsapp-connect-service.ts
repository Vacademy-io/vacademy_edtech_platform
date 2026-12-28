import { BASE_URL } from '@/constants/urls';
import { getInstituteId } from '@/constants/helper';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/** "Connect WhatsApp": Meta's sign-up window instead of keys typed in by hand. */
const BASE = `${BASE_URL}/admin-core-service/institute/whatsapp-connect/v1`;

export interface WhatsAppConnection {
    display_number?: string;
    verified_name?: string;
    connected_at?: string;
    /** The number is also in use in the WhatsApp Business app on a phone. */
    on_phone_app?: boolean;
}

export interface WhatsAppConnectStatus {
    /** The institute may connect a number this way. */
    available: boolean;
    app_id?: string;
    config_id?: string;
    origins?: string[];
    connection?: WhatsAppConnection;
}

export interface WhatsAppConnectHealth {
    working: boolean;
    number_status?: string;
    quality_rating?: string;
    problem?: string;
}

export interface WhatsAppConnectResult {
    state: 'CONNECTED' | 'PIN_NEEDED';
    session_id?: string;
    connection?: WhatsAppConnection;
}

const params = () => ({ instituteId: getInstituteId() });

export const whatsAppConnectStatusKey = () => ['whatsapp-connect-status', getInstituteId()];

export async function getWhatsAppConnectStatus(): Promise<WhatsAppConnectStatus> {
    return (await authenticatedAxiosInstance.get(`${BASE}/status`, { params: params() })).data;
}

export async function getWhatsAppConnectHealth(): Promise<WhatsAppConnectHealth> {
    return (await authenticatedAxiosInstance.get(`${BASE}/health`, { params: params() })).data;
}

export async function completeWhatsAppConnect(body: {
    code: string;
    account_id?: string;
    phone_number_id?: string;
    /** What Meta's window said. */
    on_phone_app: boolean;
    /** What was clicked. */
    wants_phone_app: boolean;
}): Promise<WhatsAppConnectResult> {
    return (await authenticatedAxiosInstance.post(`${BASE}/complete`, body, { params: params() }))
        .data;
}

export async function completeWhatsAppConnectWithPin(body: {
    session_id: string;
    pin: string;
}): Promise<WhatsAppConnectResult> {
    return (
        await authenticatedAxiosInstance.post(`${BASE}/complete-with-pin`, body, {
            params: params(),
        })
    ).data;
}

export async function disconnectWhatsApp(): Promise<void> {
    await authenticatedAxiosInstance.post(`${BASE}/disconnect`, null, { params: params() });
}
