/** Which lead stage each part of a process stands for: the API, and what the ready-made stages suggest. */
import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import type { LeadStatus } from '@/hooks/use-lead-statuses';
import type { OnboardingStepDTO } from './onboarding-service';

export interface StageRule {
    moment: 'STEP' | 'OFFER' | 'CLOSED';
    step_id: string | null;
    lead_status_id: string;
}

/** One place in the process; `key` is also how the draft remembers the chosen stage. */
export interface StagePlace {
    key: string;
    moment: StageRule['moment'];
    step: OnboardingStepDTO | null;
}

/** Place → chosen lead stage id. A place that is missing leaves the lead where it is. */
export type StageDraft = Record<string, string>;

const url = (flowId: string) => `${BASE_URL}/admin-core-service/v1/admission-stages/${flowId}`;
export const stagesKey = (flowId: string) => ['admission-stages', flowId];

export const fetchStageRules = async (flowId: string): Promise<StageRule[]> =>
    (await authenticatedAxiosInstance.get(url(flowId))).data;

export const saveStageRules = async (flowId: string, rules: StageRule[]): Promise<StageRule[]> =>
    (await authenticatedAxiosInstance.put(url(flowId), rules)).data;

const keyOf = (moment: StageRule['moment'], stepId: string | null) =>
    moment === 'STEP' ? `STEP:${stepId}` : moment;

export function placesOf(steps: OnboardingStepDTO[]): StagePlace[] {
    const places: StagePlace[] = [];
    for (const step of steps) {
        // Enrolling converts the lead already.
        if (step.step_type === 'ENROL') continue;
        places.push({ key: keyOf('STEP', step.id), moment: 'STEP', step });
        if (step.step_type === 'SELECTION') {
            places.push({ key: 'OFFER', moment: 'OFFER', step: null });
        }
    }
    return [...places, { key: 'CLOSED', moment: 'CLOSED', step: null }];
}

export const draftOf = (rules: StageRule[]): StageDraft =>
    Object.fromEntries(rules.map((r) => [keyOf(r.moment, r.step_id), r.lead_status_id]));

export const rulesOf = (draft: StageDraft, places: StagePlace[]): StageRule[] =>
    places.flatMap(({ key, moment, step }) => {
        const chosen = draft[key];
        return chosen ? [{ moment, step_id: step?.id ?? null, lead_status_id: chosen }] : [];
    });

export const isChanged = (draft: StageDraft, saved: StageDraft, places: StagePlace[]) =>
    places.some(({ key }) => (draft[key] ?? '') !== (saved[key] ?? ''));

/**
 * Fills the empty places from the stages the institute has, where one of the ready-made sets names them.
 * Nothing is suggested for a closed application: whether the lead is lost is for staff to say.
 */
export function suggest(
    places: StagePlace[],
    stages: Pick<LeadStatus, 'id' | 'status_key' | 'parent_id'>[],
    draft: StageDraft
): StageDraft {
    const next = { ...draft };
    const used = new Set(Object.values(draft));
    const put = (place: StagePlace | undefined, ...keys: string[]) => {
        const stage = stages.find((s) => !s.parent_id && keys.includes(s.status_key));
        if (!place || !stage || next[place.key] || used.has(stage.id)) return;
        next[place.key] = stage.id;
        used.add(stage.id);
    };
    const inSteps = places.filter((p) => p.step);
    const after = (type: OnboardingStepDTO['step_type']) => {
        const at = inSteps.findIndex((p) => p.step?.step_type === type);
        return at < 0 ? undefined : inSteps[at + 1];
    };
    put(inSteps[0], 'APPLICATION_STARTED', 'FORM_GIVEN');
    put(after('FORM'), 'APPLICATION_SUBMITTED');
    put(
        inSteps.find((p) => p.step?.step_type === 'EXAM' || p.step?.step_type === 'INTERVIEW'),
        'TEST_OR_INTERVIEW'
    );
    put(after('EXAM'), 'SCHOLARSHIP_TEST_TAKEN');
    put(after('INTERVIEW'), 'INTERACTION_DONE');
    put(
        places.find((p) => p.moment === 'OFFER'),
        'OFFER_MADE',
        'ADMISSION_OFFERED'
    );
    return next;
}
