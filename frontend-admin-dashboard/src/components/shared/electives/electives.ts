/** Electives: subjects of a batch each student chooses, in groups such as "Third language: choose 1". */
import { useQuery } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';

export interface ElectiveGroup {
    id: string;
    name: string;
    /** How many of the group's subjects a student takes. */
    choose_count: number;
    subject_ids: string[];
    /** Students who chose each subject so far. */
    takers: Record<string, number>;
}

export interface BatchElectives {
    batch_id: string;
    batch_name: string;
    subjects: Array<{ id: string; name: string }>;
    groups: ElectiveGroup[];
}

/** One student in one batch; chosen holds subject ids. */
export interface LearnerElectives extends BatchElectives {
    chosen: string[];
}

const BASE = `${BASE_URL}/admin-core-service/v1/electives`;

export const batchElectivesKey = (batchId: string) => ['electives', 'batch', batchId];
export const learnerElectivesKey = (userId: string) => ['electives', 'learner', userId];

export function useBatchElectives(batchId: string | undefined) {
    return useQuery({
        queryKey: batchElectivesKey(batchId ?? ''),
        queryFn: async (): Promise<BatchElectives> =>
            (await authenticatedAxiosInstance.get(BASE, { params: { batchId } })).data,
        enabled: !!batchId,
        refetchOnWindowFocus: false,
    });
}

export function useLearnerElectives(instituteId: string | undefined, userId: string | undefined) {
    return useQuery({
        queryKey: learnerElectivesKey(userId ?? ''),
        queryFn: async (): Promise<LearnerElectives[]> =>
            (
                await authenticatedAxiosInstance.get(`${BASE}/learner`, {
                    params: { instituteId, userId },
                })
            ).data,
        enabled: !!instituteId && !!userId,
        refetchOnWindowFocus: false,
    });
}

export const saveElectiveGroup = (body: {
    id: string | null;
    batch_id: string;
    name: string;
    choose_count: number;
    subject_ids: string[];
}) => authenticatedAxiosInstance.put(`${BASE}/groups`, body);
export const deleteElectiveGroup = (groupId: string) =>
    authenticatedAxiosInstance.delete(`${BASE}/groups/${groupId}`);
export const saveLearnerElectives = (body: {
    batch_id: string;
    user_id: string;
    subject_ids: string[];
}) => authenticatedAxiosInstance.put(`${BASE}/learner`, body);

/**
 * Ticking a subject of a group. A choose-one group swaps to the new subject; a bigger group stops
 * taking more once it is full. Unticking always works.
 */
export function toggleElective(
    group: ElectiveGroup,
    chosen: string[],
    subjectId: string
): string[] {
    if (chosen.includes(subjectId)) return chosen.filter((id) => id !== subjectId);
    const inGroup = chosen.filter((id) => group.subject_ids.includes(id));
    if (group.choose_count === 1) {
        return [...chosen.filter((id) => !group.subject_ids.includes(id)), subjectId];
    }
    return inGroup.length >= group.choose_count ? chosen : [...chosen, subjectId];
}

/** The first group that is started but not finished; a group left untouched is simply undecided. */
export function unfinishedGroup(groups: ElectiveGroup[], chosen: string[]): ElectiveGroup | null {
    return (
        groups.find((group) => {
            const picked = group.subject_ids.filter((id) => chosen.includes(id)).length;
            return picked > 0 && picked !== group.choose_count;
        }) ?? null
    );
}

/** Only ids that are electives of these groups: a choice made for another batch means nothing here. */
export function electivesOf(groups: ElectiveGroup[], chosen: string[]): string[] {
    const known = new Set(groups.flatMap((group) => group.subject_ids));
    return chosen.filter((id) => known.has(id));
}
