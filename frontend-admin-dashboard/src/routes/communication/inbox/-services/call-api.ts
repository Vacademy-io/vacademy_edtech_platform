import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { WHATSAPP_INBOX_BASE } from '@/constants/urls';

const CALLS_BASE = `${WHATSAPP_INBOX_BASE}/calls`;

export type CallDirection = 'BUSINESS_INITIATED' | 'USER_INITIATED';
export type CallStatus =
    | 'INITIATED'
    | 'RINGING'
    | 'ACCEPTED'
    | 'COMPLETED'
    | 'MISSED'
    | 'REJECTED'
    | 'FAILED';

export interface WhatsAppCall {
    id: string;
    phone: string;
    direction: CallDirection;
    status: CallStatus;
    /** Meta's answer to our offer (calls we place). */
    sdpAnswer?: string;
    /** The learner's offer (calls they place, while still ringing). */
    sdpOffer?: string;
    startedAt?: string;
    endedAt?: string;
    durationSeconds?: number;
    errorCode?: string;
    errorMessage?: string;
    createdAt?: string;
}

export interface CallingEligibility {
    available: boolean;
    unavailableReason?: string;
    callingEnabled?: boolean | null;
    settingsError?: string;
    permission: 'no_permission' | 'temporary' | 'permanent';
    permissionExpiresAt?: number;
    canStartCall: boolean;
    canRequestPermission: boolean;
    /** WhatsApp refused a permission request we just sent (e.g. 131047: outside the 24-hour window). */
    permissionRequestErrorCode?: string;
    permissionRequestErrorMessage?: string;
}

/** A refusal from WhatsApp (or from us) with the code the UI explains. */
export class CallApiError extends Error {
    code: string;
    /** HTTP status when the server answered; undefined for a network failure. */
    status?: number;
    constructor(code: string, message: string, status?: number) {
        super(message);
        this.code = code;
        this.status = status;
    }
}

function toCallError(err: unknown): CallApiError {
    const response = (
        err as { response?: { status?: number; data?: { code?: string; message?: string } } }
    )?.response;
    return new CallApiError(
        response?.data?.code ?? 'UNKNOWN',
        response?.data?.message ?? 'Request failed',
        response?.status
    );
}

async function run<T>(request: Promise<{ data: T }>): Promise<T> {
    try {
        return (await request).data;
    } catch (err) {
        throw toCallError(err);
    }
}

export const FINISHED_STATUSES: CallStatus[] = ['COMPLETED', 'MISSED', 'REJECTED', 'FAILED'];

/** `askedAfter` (epoch ms) = when a permission request went out, so a later refusal is reported. */
export function getCallingEligibility(instituteId: string, phone: string, askedAfter?: number) {
    return run<CallingEligibility>(
        authenticatedAxiosInstance.get(`${CALLS_BASE}/eligibility`, {
            params: { instituteId, phone, ...(askedAfter ? { askedAfter } : {}) },
        })
    );
}

export function enableCalling(instituteId: string) {
    return run<{ success: boolean }>(
        authenticatedAxiosInstance.post(`${CALLS_BASE}/enable`, { instituteId })
    );
}

export function requestCallPermission(instituteId: string, phone: string, text: string) {
    return run<{ success: boolean }>(
        authenticatedAxiosInstance.post(`${CALLS_BASE}/permission-request`, {
            instituteId,
            phone,
            text,
        })
    );
}

export function startCall(instituteId: string, phone: string, sdp: string) {
    return run<WhatsAppCall>(
        authenticatedAxiosInstance.post(`${CALLS_BASE}/start`, { instituteId, phone, sdp })
    );
}

export function getCall(instituteId: string, callId: string) {
    return run<WhatsAppCall>(
        authenticatedAxiosInstance.get(`${CALLS_BASE}/${encodeURIComponent(callId)}`, {
            params: { instituteId },
        })
    );
}

export function terminateCall(instituteId: string, callId: string) {
    return run<{ success: boolean }>(
        authenticatedAxiosInstance.post(`${CALLS_BASE}/${encodeURIComponent(callId)}/terminate`, {
            instituteId,
        })
    );
}

export function acceptCall(instituteId: string, callId: string, sdp: string) {
    return run<WhatsAppCall>(
        authenticatedAxiosInstance.post(`${CALLS_BASE}/${encodeURIComponent(callId)}/accept`, {
            instituteId,
            sdp,
        })
    );
}

export function rejectCall(instituteId: string, callId: string) {
    return run<{ success: boolean }>(
        authenticatedAxiosInstance.post(`${CALLS_BASE}/${encodeURIComponent(callId)}/reject`, {
            instituteId,
        })
    );
}

/** Learner calls ringing right now. */
export function getRingingCalls(instituteId: string) {
    return run<WhatsAppCall[]>(
        authenticatedAxiosInstance.get(`${CALLS_BASE}/ringing`, { params: { instituteId } })
    );
}

/** Learner calls nobody answered since the given time (epoch ms). */
export function getMissedCalls(instituteId: string, sinceMs: number) {
    return run<WhatsAppCall[]>(
        authenticatedAxiosInstance.get(`${CALLS_BASE}/missed`, {
            params: { instituteId, since: sinceMs },
        })
    );
}

export function getCallHistory(instituteId: string, phone: string, limit = 30) {
    return run<WhatsAppCall[]>(
        authenticatedAxiosInstance.get(`${CALLS_BASE}/history`, {
            params: { instituteId, phone, limit },
        })
    );
}
