import { ENGAGEMENT_TEMPLATES_BASE } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

/** Sibling of the template endpoints (…/engagement/brief). */
const ENGAGEMENT_BRIEF_BASE = ENGAGEMENT_TEMPLATES_BASE.replace(/\/template-proposals$/, '/brief');

/** One Lead Agent's description of what it sells, for the lead list it fills. */
export interface LeadAgentBrief {
    audienceId: string;
    agentName: string;
    text: string;
}

/** What each enquirer should do next; the goal the admissions brief states. */
export const ADMISSIONS_NEXT_STEPS = ['COUNSELLING_CALL', 'APPLICATION', 'CAMPUS_VISIT'] as const;
export type AdmissionsNextStep = (typeof ADMISSIONS_NEXT_STEPS)[number];

/**
 * What a college or university gives the brief writer (backend BriefDraftRequest.AdmissionsDetails).
 * Free text, copied into the brief as given. Not saved on the engine: only the brief is.
 */
export interface AdmissionsDetails {
    programmes?: string;
    fees?: string;
    eligibility?: string;
    keyDates?: string;
    scholarships?: string;
    highlights?: string;
    counsellingContact?: string;
    applicationLink?: string;
    nextStep?: AdmissionsNextStep;
}

/** True when at least one admissions box says something. */
export const hasAdmissionsDetails = (d: AdmissionsDetails): boolean =>
    Object.entries(d).some(
        ([k, v]) => k !== 'nextStep' && typeof v === 'string' && v.trim() !== ''
    );

export interface BriefDraftRequest {
    objective?: string;
    websiteUrl?: string;
    productDescription?: string;
    language?: string;
    senderName?: string;
    leadAgentBrief?: string;
    currentBrief?: string;
    /** 'ADMISSIONS' asks for the admissions brief, written from `admissions`. */
    useCase?: 'ADMISSIONS';
    admissions?: AdmissionsDetails;
}

/** The Lead Agents of the picked lead lists that describe an offer. */
export const getLeadAgentBriefs = async (
    instituteId: string,
    audienceIds: string[]
): Promise<LeadAgentBrief[]> => {
    const res = await authenticatedAxiosInstance.get(`${ENGAGEMENT_BRIEF_BASE}/lead-agents`, {
        params: { instituteId, audienceIds: audienceIds.join(',') },
    });
    return res.data;
};

/** A draft brief the AI writes from the objective, product and website. */
export const generateBrief = async (
    instituteId: string,
    body: BriefDraftRequest
): Promise<string> => {
    const res = await authenticatedAxiosInstance.post(`${ENGAGEMENT_BRIEF_BASE}/generate`, body, {
        params: { instituteId },
    });
    return res.data?.brief ?? '';
};
