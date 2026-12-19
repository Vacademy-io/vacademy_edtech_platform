import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

/** Settings → AI calling → Zoho CRM. Mirrors ZohoCrmController. */
const URL_BASE = `${BASE_URL}/admin-core-service/v1/zoho-crm`;

export const ZOHO_CRM_QUERY_KEY = 'ZOHO_CRM';
export const ZOHO_FIELDS_QUERY_KEY = 'ZOHO_CRM_FIELDS';
export const ZOHO_AGENTS_QUERY_KEY = 'ZOHO_CRM_AGENTS';
export const ZOHO_FLOWS_QUERY_KEY = 'ZOHO_CRM_FLOWS';

/** Not call results, but mapped alongside them. Mirror ZohoCrmChatService. */
export const NOT_CONNECTED = 'not_connected';
export const WHATSAPP_REPLIED = 'whatsapp_replied';

export type ZohoModule = 'Leads' | 'Contacts';

export interface ZohoSettings {
    module: ZohoModule;
    agent_id: string | null;
    country_code: string;
    auto_call: boolean;
    test_mode: boolean;
    daily_limit: number;
    create_tasks: boolean;
    /** Agent variable → Zoho field API name. */
    variable_map: Record<string, string>;
    /** Call result → Zoho Lead Status. */
    status_map: Record<string, string>;
    /** WhatsApp flow started for each new record; null for none. */
    wa_new_lead_flow: string | null;
    /** Call result (or NOT_CONNECTED) → WhatsApp flow. */
    wa_result_flows: Record<string, string>;
    /** Question key → Zoho field API name. */
    wa_answer_map: Record<string, string>;
}

/** A chatbot flow that can open a WhatsApp chat. */
export interface ZohoFlow {
    id: string;
    name: string;
    questions: { key: string; label: string }[];
}

export type ZohoCallState = 'NEW' | 'CALLING' | 'CHATTING' | 'WRITTEN' | 'SKIPPED' | 'FAILED';

export interface ZohoRecentCall {
    id: string;
    kind?: 'CALL' | 'WHATSAPP';
    name: string | null;
    state: ZohoCallState;
    reason: string | null;
    created_at: string;
}

export interface ZohoView extends Partial<ZohoSettings> {
    available: boolean;
    status?: 'NONE' | 'CONNECTED' | 'RECONNECT';
    org_name?: string | null;
    last_polled_at?: string | null;
    last_error?: string | null;
    recent?: ZohoRecentCall[];
}

export interface ZohoField {
    api_name: string;
    label: string;
    options: string[];
}

export interface ZohoAgent {
    id: string;
    name: string;
    enabled: boolean;
    dispositions: string[];
    variables: string[];
}

export const fetchZoho = async (instituteId: string): Promise<ZohoView> =>
    (await authenticatedAxiosInstance.get<ZohoView>(URL_BASE, { params: { instituteId } })).data;

export const startZohoConnect = async (instituteId: string): Promise<string> =>
    (
        await authenticatedAxiosInstance.post<{ url: string }>(`${URL_BASE}/connect`, null, {
            params: { instituteId, origin: window.location.origin },
        })
    ).data.url;

export const completeZohoConnect = async (
    instituteId: string,
    session: string,
    proof: string
): Promise<ZohoView> =>
    (
        await authenticatedAxiosInstance.post<ZohoView>(
            `${URL_BASE}/complete`,
            { session, proof },
            { params: { instituteId } }
        )
    ).data;

export const saveZohoSettings = async (
    instituteId: string,
    settings: ZohoSettings
): Promise<ZohoView> =>
    (
        await authenticatedAxiosInstance.put<ZohoView>(`${URL_BASE}/settings`, settings, {
            params: { instituteId },
        })
    ).data;

export const fetchZohoFields = async (
    instituteId: string,
    module: ZohoModule
): Promise<ZohoField[]> =>
    (
        await authenticatedAxiosInstance.get<ZohoField[]>(`${URL_BASE}/fields`, {
            params: { instituteId, module },
        })
    ).data;

export const fetchZohoFlows = async (instituteId: string): Promise<ZohoFlow[]> => {
    const { data } = await authenticatedAxiosInstance.get<ZohoFlow[]>(
        `${URL_BASE}/whatsapp-flows`,
        { params: { instituteId } }
    );
    return Array.isArray(data) ? data : [];
};

export const disconnectZoho = async (instituteId: string): Promise<void> => {
    await authenticatedAxiosInstance.delete(URL_BASE, { params: { instituteId } });
};

/** The results an agent gives when it has no list of its own. */
const DEFAULT_DISPOSITIONS = [
    'Interested',
    'Likely_Interested',
    'Callback',
    'Requirement_Not_Clear',
    'Incomplete',
    'Not_Interested',
];

/** Filled in by the platform, so not mapped from Zoho. Mirrors AiCallingApiService.BUILT_IN_PLACEHOLDERS. */
const BUILT_IN_PLACEHOLDERS = new Set([
    'day',
    'today',
    'date',
    'time',
    'datetime',
    'now',
    'tomorrow',
    'year',
    'month',
    'name',
    'lead_name',
    'lead_source_line',
]);

/** The {{variables}} an agent's text needs from the caller. Mirrors AiCallingApiService.placeholders. */
export const agentVariables = (...texts: unknown[]): string[] => {
    const found = new Set<string>();
    texts.forEach((text) => {
        if (typeof text !== 'string') return;
        for (const m of text.matchAll(/\{\{\s*([a-zA-Z0-9_ ]+?)\s*\}\}/g)) {
            const name = (m[1] ?? '').trim().toLowerCase();
            if (name && !BUILT_IN_PLACEHOLDERS.has(name)) found.add(name);
        }
    });
    return [...found];
};

/** Agents that can call out, with the results and variables there are to map. */
export const fetchZohoAgents = async (instituteId: string): Promise<ZohoAgent[]> => {
    const { data } = await authenticatedAxiosInstance.get<unknown>(
        `${BASE_URL}/admin-core-service/v1/telephony/ai-agents`,
        { params: { instituteId } }
    );
    return (Array.isArray(data) ? (data as Record<string, unknown>[]) : [])
        .filter((a) => typeof a?.id === 'string' && a.direction !== 'INBOUND')
        .map((a) => {
            const own = Array.isArray(a.dispositions)
                ? a.dispositions.filter((d): d is string => typeof d === 'string' && !!d.trim())
                : [];
            return {
                id: a.id as string,
                name: typeof a.name === 'string' ? a.name : (a.id as string),
                enabled: a.enabled !== false,
                dispositions: own.length ? own : DEFAULT_DISPOSITIONS,
                variables: agentVariables(a.openingLine, a.systemPrompt),
            };
        });
};

export type ZohoReturn =
    | { kind: 'approved'; session: string; proof: string }
    | { kind: 'error'; reason: string };

/** What Zoho's sign-in left in the URL fragment, or null when this is an ordinary visit. */
export const parseZohoReturn = (hash: string): ZohoReturn | null => {
    const p = new URLSearchParams(hash.replace(/^#/, ''));
    const reason = p.get('zoho_error');
    if (reason) return { kind: 'error', reason };
    const session = p.get('zoho_session');
    const proof = p.get('zoho_proof');
    return session && proof ? { kind: 'approved', session, proof } : null;
};

/** The saved settings as an editable form. */
export const toZohoForm = (v: ZohoView): ZohoSettings => ({
    module: v.module ?? 'Leads',
    agent_id: v.agent_id ?? null,
    country_code: v.country_code ?? '91',
    auto_call: v.auto_call ?? false,
    test_mode: v.test_mode ?? true,
    daily_limit: v.daily_limit ?? 50,
    create_tasks: v.create_tasks ?? true,
    variable_map: v.variable_map ?? {},
    status_map: v.status_map ?? {},
    wa_new_lead_flow: v.wa_new_lead_flow ?? null,
    wa_result_flows: v.wa_result_flows ?? {},
    wa_answer_map: v.wa_answer_map ?? {},
});

/** The questions asked by the flows the form uses, each once. */
export const usedQuestions = (form: ZohoSettings, flows: ZohoFlow[]): ZohoFlow['questions'] => {
    const used = new Set([form.wa_new_lead_flow, ...Object.values(form.wa_result_flows)]);
    const found = new Map<string, string>();
    flows
        .filter((f) => used.has(f.id))
        .forEach((f) => f.questions.forEach((q) => found.set(q.key, q.label)));
    return [...found].map(([key, label]) => ({ key, label }));
};

export const usesWhatsApp = (form: ZohoSettings): boolean =>
    Boolean(form.wa_new_lead_flow) || Object.values(form.wa_result_flows).some(Boolean);

/**
 * The form as sent: only mappings the chosen agent and module still use. Without this, a
 * variable of a previous agent would stay mapped with no row on screen to remove it.
 */
export const toZohoPayload = (form: ZohoSettings, agent: ZohoAgent | undefined): ZohoSettings => {
    const keep = (map: Record<string, string>, keys: string[]) =>
        Object.fromEntries(Object.entries(map).filter(([k, v]) => v && keys.includes(k)));
    if (!agent) return form;
    return {
        ...form,
        variable_map: keep(form.variable_map, agent.variables),
        status_map:
            form.module === 'Leads'
                ? keep(form.status_map, [...agent.dispositions, WHATSAPP_REPLIED])
                : {},
        wa_result_flows: keep(form.wa_result_flows, [...agent.dispositions, NOT_CONNECTED]),
    };
};
