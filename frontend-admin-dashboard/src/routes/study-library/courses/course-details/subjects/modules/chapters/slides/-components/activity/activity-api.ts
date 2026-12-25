import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { BASE_URL } from '@/constants/urls';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';

const ROOT = `${BASE_URL}/admin-core-service/slide-activity/admin/v1`;

export interface ActivityBatch {
    packageSessionId: string;
    name: string | null;
}

export interface PollResults {
    options: { id: string; text: string }[];
    counts: Record<string, number>;
    totalVotes: number;
    batches: ActivityBatch[];
}

export interface GameScoreRow {
    userId: string;
    name: string | null;
    bestScore: number | null;
    lastScore: number | null;
    maxScore: number | null;
    attempts: number;
    updatedAt: string | null;
}

export interface GameResults {
    rows: GameScoreRow[];
    maxScore: number | null;
    batches: ActivityBatch[];
}

export async function fetchPollResults(
    slideId: string,
    packageSessionId?: string
): Promise<PollResults> {
    const { data } = await authenticatedAxiosInstance.get<PollResults>(`${ROOT}/poll/results`, {
        params: {
            slideId,
            instituteId: getCurrentInstituteId(),
            packageSessionId: packageSessionId || undefined,
        },
    });
    return data;
}

export async function fetchGameScores(
    slideId: string,
    packageSessionId?: string
): Promise<GameResults> {
    const { data } = await authenticatedAxiosInstance.get<GameResults>(`${ROOT}/game/scores`, {
        params: {
            slideId,
            instituteId: getCurrentInstituteId(),
            packageSessionId: packageSessionId || undefined,
        },
    });
    return data;
}

// ── Simulation record ────────────────────────────────────────────────────────

/** One run of one part of a simulation by one learner (SlideSimService.AttemptRow). */
export interface SimAttemptRow {
    attemptId: string;
    userId: string;
    name: string | null;
    packageSessionId: string | null;
    version: string | null;
    part: string | null;
    partLabel: string | null;
    /** IN_PROGRESS | FINISHED */
    status: string;
    outcome: string | null;
    outcomeLabel: string | null;
    /** Everything recorded, including what the simulation itself did. */
    events: number;
    /** What the learner did. */
    steps: number;
    /** Steps the simulation marked unsafe, late or missed. */
    flagged: number;
    activeMs: number | null;
    startedAt: string | null;
    lastEventAt: string | null;
    finishedAt: string | null;
    /** PRACTICE | ASSESSMENT, as the slide was set when the attempt started. */
    mode?: string;
    /** Played by staff, or before the slide was published. Left out of the class numbers. */
    preview?: boolean;
    /** False once staff gave the attempt back. */
    counted?: boolean;
}

export interface SimPart {
    part: string;
    partLabel: string | null;
    learners: number;
    attempts: number;
    finished: number;
}

/** One step as the class did it. */
export interface SimStep {
    part: string;
    block: string;
    action: string;
    target: string;
    label: string | null;
    /** Learners who did it at least once. */
    learners: number;
    times: number;
    flagged: number;
}

export interface SimRecord {
    /** The newest attempts, newest first. */
    attempts: SimAttemptRow[];
    parts: SimPart[];
    steps: SimStep[];
    batches: ActivityBatch[];
    /** Class numbers: previews are left out of both, though `attempts` lists them. */
    learners: number;
    totalAttempts: number;
}

export interface SimEvent {
    n: number;
    /** Milliseconds since the learner could first act. */
    atMs: number | null;
    /** look | say | decide | point | amount | step | control | system | other */
    block: string;
    action: string;
    target: string | null;
    label: string | null;
    value: unknown;
    state: unknown;
    /** good | unsafe | late | missed | info */
    mark: string | null;
    at: string | null;
}

export interface SimAttemptDetail {
    attempt: SimAttemptRow;
    events: SimEvent[];
}

/** Whether an HTML page reports what the learner does, step by step. */
export function pageRecordsSteps(html: string | null | undefined): boolean {
    return !!html && html.includes('vacademy:sim');
}

export async function fetchSimRecord(
    slideId: string,
    packageSessionId?: string
): Promise<SimRecord> {
    const { data } = await authenticatedAxiosInstance.get<SimRecord>(`${ROOT}/sim/attempts`, {
        params: {
            slideId,
            instituteId: getCurrentInstituteId(),
            packageSessionId: packageSessionId || undefined,
        },
    });
    return data;
}

export async function fetchSimAttempt(attemptId: string): Promise<SimAttemptDetail> {
    const { data } = await authenticatedAxiosInstance.get<SimAttemptDetail>(`${ROOT}/sim/attempt`, {
        params: { attemptId, instituteId: getCurrentInstituteId() },
    });
    return data;
}

/** Give an attempt back to the learner, or count it again. */
export async function setSimAttemptCounted(attemptId: string, counted: boolean): Promise<void> {
    await authenticatedAxiosInstance.post(`${ROOT}/sim/attempt/counted`, {
        attemptId,
        instituteId: getCurrentInstituteId(),
        counted,
    });
}

// ── "Count as engagement" ────────────────────────────────────────────────────

/** A course slide's engagement setting (SlideEngagementService.AdminView). */
export interface SlideEngagementSetting {
    slideId: string;
    /** The slide's type can be an engagement at all. */
    eligible: boolean;
    enabled: boolean;
    points: number;
    /** Learners in this institute who have earned these points. */
    earnedCount: number;
    /** Badges & Rewards is on; off means nobody earns points anywhere. */
    gamificationOn: boolean;
}

export async function fetchSlideEngagement(slideId: string): Promise<SlideEngagementSetting> {
    const { data } = await authenticatedAxiosInstance.get<SlideEngagementSetting>(
        `${ROOT}/engagement`,
        {
            params: { slideId, instituteId: getCurrentInstituteId() },
        }
    );
    return data;
}

export async function saveSlideEngagement(
    slideId: string,
    change: { enabled?: boolean; points?: number }
): Promise<SlideEngagementSetting> {
    const { data } = await authenticatedAxiosInstance.put<SlideEngagementSetting>(
        `${ROOT}/engagement`,
        { slideId, ...change },
        { params: { instituteId: getCurrentInstituteId() } }
    );
    return data;
}
