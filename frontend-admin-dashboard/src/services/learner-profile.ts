import { LEARNER_PROFILE_BASE } from '@/constants/urls';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';

export type LearnerSignalKind =
    | 'STRENGTH'
    | 'WEAKNESS'
    | 'MISCONCEPTION'
    | 'GOAL'
    | 'PREFERENCE'
    | 'INTEREST';

/** One observation the Student AI made about a learner (learner_profile_signal). */
export interface LearnerProfileSignal {
    id: number;
    source: string;
    kind: LearnerSignalKind;
    topic: string | null;
    detail: string;
    confidence: number | null;
    stated: boolean;
    evidenceQuote: string | null;
    evidenceSessionId: string | null;
    status: string;
    /** Epoch millis. */
    observedAt: number | null;
}

/** Institute comes from the clientId header the axios instance attaches. */
export const getLearnerProfileSignals = async (userId: string): Promise<LearnerProfileSignal[]> => {
    const response = await authenticatedAxiosInstance.get<LearnerProfileSignal[]>(
        `${LEARNER_PROFILE_BASE}/users/${encodeURIComponent(userId)}/signals`
    );
    return response.data ?? [];
};

export const dismissLearnerProfileSignal = async (signalId: number): Promise<void> => {
    await authenticatedAxiosInstance.post(`${LEARNER_PROFILE_BASE}/signals/${signalId}/dismiss`);
};

export type LearnerHabitLevel = 'STRONG' | 'DEVELOPING' | 'EMERGING' | 'NOT_ENOUGH';

/** One learning habit or learning emotion, levelled from habit moments in chats. */
export interface LearnerHabit {
    dimension: string;
    /** THINKING = learning habits, EMOTION = learning emotions. */
    group: 'THINKING' | 'EMOTION';
    level: LearnerHabitLevel;
    score: number | null;
    moments: number;
    positive: number;
    negative: number;
    chats: number;
    lastObservedAt: number | null;
    /** Latest moments first; each has dimension + polarity (+1 / -1). */
    examples: (LearnerProfileSignal & { dimension: string; polarity: number })[];
}

export interface LearnerHabits {
    /** False while the institute is not in the pilot: show nothing. */
    visible: boolean;
    windowDays: number;
    minMoments: number;
    minChats: number;
    habits: LearnerHabit[];
}

export const getLearnerHabits = async (userId: string): Promise<LearnerHabits> => {
    const response = await authenticatedAxiosInstance.get<LearnerHabits>(
        `${LEARNER_PROFILE_BASE}/users/${encodeURIComponent(userId)}/habits`
    );
    return response.data;
};
