// "Attempt any N" on an existing assessment: which questions students choose from,
// and how many of them count. The server moves the section totals and every
// unreleased result with it; released results are never rewritten.

import { BASE_URL } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

const CHOICE_GROUPS_URL = `${BASE_URL}/assessment-service/assessment/evaluation-ai/choice-groups`;

export const CHOICE_GROUPS_QUERY_KEY = 'ASSESSMENT_CHOICE_GROUPS';

/** `best`: the highest-marked answers count. `first`: the first ones answered. */
export type ChoicePolicy = 'best' | 'first';

export interface ChoiceGroup {
    id?: string;
    label?: string | null;
    question_ids: string[];
    attempt: number;
    policy: ChoicePolicy;
    /**
     * Whole questions whose parts are separate questions ("attempt any FOUR of Q3-Q8",
     * each with parts): `attempt` counts these. Absent = each question alone.
     */
    units?: string[][];
}

export interface ChoiceGroupsView {
    choice_groups: ChoiceGroup[];
    paper_max: number;
    total_marks: number;
    /** False for auto-scored tests. Absent on a server that predates the flag. */
    supported?: boolean;
}

export interface ChoiceGroupsSaveResult {
    choice_groups: ChoiceGroup[];
    paper_max: number;
    results_updated: number;
    released_results_unchanged: number;
    /** Released results the new rule would score differently. */
    released_results_affected?: number;
}

export const getChoiceGroups = async (assessmentId: string): Promise<ChoiceGroupsView> => {
    const { data } = await authenticatedAxiosInstance.get<ChoiceGroupsView>(CHOICE_GROUPS_URL, {
        params: { assessmentId },
    });
    return data;
};

/** Replaces every choice of the assessment; an empty list makes all questions compulsory. */
export const saveChoiceGroups = async (
    assessmentId: string,
    groups: ChoiceGroup[]
): Promise<ChoiceGroupsSaveResult> => {
    const { data } = await authenticatedAxiosInstance.put<ChoiceGroupsSaveResult>(
        CHOICE_GROUPS_URL,
        {
            choice_groups: groups.map((g) => ({
                label: g.label ?? undefined,
                question_ids: g.question_ids,
                attempt: g.attempt,
                policy: g.policy,
                ...(g.units && g.units.length > 0 ? { units: g.units } : {}),
            })),
        },
        { params: { assessmentId } }
    );
    return data;
};

export const choiceGroupsQuery = (assessmentId: string) => ({
    queryKey: [CHOICE_GROUPS_QUERY_KEY, assessmentId],
    queryFn: () => getChoiceGroups(assessmentId),
    retry: false,
});
