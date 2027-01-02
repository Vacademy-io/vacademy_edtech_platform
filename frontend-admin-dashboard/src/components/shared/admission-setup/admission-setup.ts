/**
 * The institute's admission set-up: what kind of institute it is, and whether every new lead is asked
 * which session and course they want. Asking is never requiring; a lead who does not know yet is kept
 * as it is and shows up as "no session or course yet".
 */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL, GET_INSITITUTE_SETTINGS } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import type { TemplateId } from '@/routes/audience-manager/onboarding/-services/process-templates';

export type AdmissionKind = 'SCHOOL' | 'UNIVERSITY' | 'COACHING';
export const ADMISSION_KINDS: AdmissionKind[] = ['SCHOOL', 'UNIVERSITY', 'COACHING'];

export interface AdmissionSetup {
    kind: AdmissionKind | null;
    ask_every_lead: boolean;
    /** The checklist is folded away; the choices above still apply. */
    collapsed: boolean;
}

export const NO_ADMISSION_SETUP: AdmissionSetup = {
    kind: null,
    ask_every_lead: false,
    collapsed: false,
};

const SETTING_KEY = 'ADMISSION_SETUP';
const SAVE_URL = GET_INSITITUTE_SETTINGS.replace('/get', '/save-setting');

export const admissionSetupKey = ['admission-setup'];

export async function fetchAdmissionSetup(): Promise<AdmissionSetup> {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return NO_ADMISSION_SETUP;
    try {
        const response = await authenticatedAxiosInstance.get(GET_INSITITUTE_SETTINGS, {
            params: { instituteId, settingKey: SETTING_KEY },
        });
        return readAdmissionSetup(response.data?.data);
    } catch {
        return NO_ADMISSION_SETUP;
    }
}

export function readAdmissionSetup(raw: unknown): AdmissionSetup {
    const data = (raw ?? {}) as Partial<AdmissionSetup>;
    return {
        kind: ADMISSION_KINDS.find((kind) => kind === data.kind) ?? null,
        ask_every_lead: data.ask_every_lead === true,
        collapsed: data.collapsed === true,
    };
}

export const saveAdmissionSetup = (setup: AdmissionSetup) => {
    asked.clear();
    return authenticatedAxiosInstance.post(
        SAVE_URL,
        { setting_name: 'Admission set-up', setting_data: setup },
        { params: { instituteId: getCurrentInstituteId(), settingKey: SETTING_KEY } }
    );
};

export function useAdmissionSetup(enabled = true) {
    return useQuery({
        queryKey: admissionSetupKey,
        queryFn: fetchAdmissionSetup,
        staleTime: 5 * 60 * 1000,
        enabled,
    });
}

export const leadsToAskKey = (instituteId: string) => [
    'admission-setup',
    'leads-to-ask',
    instituteId,
];
export const fetchLeadsToAsk = async (instituteId: string): Promise<number> =>
    (
        await authenticatedAxiosInstance.get(
            `${BASE_URL}/admin-core-service/v1/intakes/leads-to-ask/count`,
            { params: { instituteId } }
        )
    ).data?.count ?? 0;

/**
 * Whether the institute asks every lead, for code that is not a component. Remembered for five minutes
 * per institute so a busy counsellor's stage changes do not each fetch the setting.
 */
const asked = new Map<string, { at: number; value: Promise<boolean> }>();
export function asksEveryLead(): Promise<boolean> {
    const instituteId = getCurrentInstituteId();
    if (!instituteId) return Promise.resolve(false);
    const known = asked.get(instituteId);
    if (known && Date.now() - known.at < 5 * 60 * 1000) return known.value;
    const value = fetchAdmissionSetup().then((setup) => setup.ask_every_lead);
    asked.set(instituteId, { at: Date.now(), value });
    return value;
}

/** Of these leads, how many have no session or course yet. */
export const countLeadsToAsk = async (
    instituteId: string,
    responseIds: string[]
): Promise<number> =>
    (
        await authenticatedAxiosInstance.post(
            `${BASE_URL}/admin-core-service/v1/intakes/leads-to-ask/check`,
            responseIds,
            { params: { instituteId } }
        )
    ).data?.count ?? 0;

/** What the institute called itself when it signed up, read as one of the three kinds. */
export function suggestedKind(instituteType: string | null | undefined): AdmissionKind | null {
    const type = (instituteType ?? '').toLowerCase();
    if (type.includes('school')) return 'SCHOOL';
    if (type.includes('universit') || type.includes('college')) return 'UNIVERSITY';
    if (type.includes('coach') || type.includes('tuition')) return 'COACHING';
    return null;
}

/** The ready-made lead stages and admission process that go with each kind. */
export const STAGE_PACK: Record<AdmissionKind, string> = {
    SCHOOL: 'SCHOOL_ADMISSION',
    UNIVERSITY: 'UNIVERSITY_ADMISSION',
    COACHING: 'COACHING_ADMISSION',
};
export const PROCESS_TEMPLATE: Record<AdmissionKind, TemplateId> = {
    SCHOOL: 'school',
    UNIVERSITY: 'college',
    COACHING: 'coaching',
};
