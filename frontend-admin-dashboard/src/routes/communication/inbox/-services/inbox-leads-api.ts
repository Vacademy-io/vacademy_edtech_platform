import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { INBOX_LEADS_BY_PHONES } from '@/constants/urls';

/** One enquiry of the person behind a chat: a person in two lists has two. */
export interface InboxLeadEntry {
    response_id: string;
    user_id?: string;
    lead_name?: string;
    audience_id: string;
    list_name?: string;
    /** Set by a person; absent when nobody has marked the lead. */
    lead_tier?: string;
    /** What the lead's score alone would make it. */
    best_score?: number;
    status_key?: string;
    status_label?: string;
    status_color?: string;
    counsellor_id?: string;
    counsellor_name?: string;
    opted_out: boolean;
    submitted_at?: string | number;
    /** These come only when asked for with `detail`. */
    next_follow_up_at?: string | number;
    last_note?: string;
    last_note_by?: string;
    last_note_at?: string | number;
}

export interface InboxLead {
    phone: string;
    /** ASSIGNED_ELSEWHERE: a lead, but not one of yours; only `counsellor_name` is told. */
    state: 'LEAD' | 'ASSIGNED_ELSEWHERE' | 'NONE';
    counsellor_name?: string;
    entries?: InboxLeadEntry[];
}

/** Keyed by the chat's phone exactly as the chat list has it (it may be hidden for this role). */
export type InboxLeads = Record<string, InboxLead>;

/** The server's limit for one request. */
const BATCH = 100;

export async function getInboxLeads(
    instituteId: string,
    phones: string[],
    detail = false
): Promise<InboxLeads> {
    const batches: string[][] = [];
    for (let i = 0; i < phones.length; i += BATCH) batches.push(phones.slice(i, i + BATCH));
    const answers = await Promise.all(
        batches.map((part) =>
            authenticatedAxiosInstance.post<InboxLead[]>(INBOX_LEADS_BY_PHONES, {
                institute_id: instituteId,
                phones: part,
                detail,
            })
        )
    );
    return Object.fromEntries(answers.flatMap((a) => a.data).map((lead) => [lead.phone, lead]));
}

/** This backend has no such endpoint yet, or does not open it to this person. */
export function leadsNotOffered(error: unknown): boolean {
    const status = (error as { response?: { status?: number } } | null)?.response?.status;
    return status === 403 || status === 404;
}
