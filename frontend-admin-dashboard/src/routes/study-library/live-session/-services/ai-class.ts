/**
 * AI class: one AI teacher teaches prepared lessons to a whole batch at a scheduled time.
 * Typed calls to ai_service `/tutor-class/v1` (staff side: what a class teaches, and how it went).
 */
import { useQuery, type QueryClient } from '@tanstack/react-query';
import authenticatedAxiosInstance from '@/lib/auth/axiosInstance';
import { getCurrentInstituteId } from '@/lib/auth/instituteUtils';
import { AI_SERVICE_BASE_URL } from '@/constants/urls';
import { httpStatus } from '../-utils/ai-class';

const BASE = `${AI_SERVICE_BASE_URL}/tutor-class/v1`;

export type AiClassLanguage = 'en' | 'hi' | 'bn' | 'kn';
export type AiClassQuestionKind = 'mcq' | 'numeric' | 'open' | 'poll';

export interface AiClassAvailability {
    enabled: boolean;
    link_type: string;
    credits_per_minute?: number;
    credits_per_hour?: number;
    max_lessons?: number;
    languages?: string[];
}

export interface AiClassSlide {
    slide_id: string;
    title: string;
    source_type: string;
    order: number | null;
    teachable: boolean;
    minutes: number | null;
    language: string | null;
}

export interface AiClassChapter {
    chapter_id: string;
    chapter_name: string;
    module_id: string | null;
    module_name: string | null;
    subject_id: string | null;
    subject_name: string | null;
    slides: AiClassSlide[];
}

export interface AiClassTeacher {
    name: string;
    avatar_file_id: string | null;
    languages: string[];
    face_available: boolean;
}

export interface AiClassLessons {
    package_session_id: string;
    course_name: string;
    chapters: AiClassChapter[];
    teacher: AiClassTeacher;
    credits_per_minute: number;
    max_lessons: number;
}

export interface AiClassEstimate {
    minutes: number;
    credits: number;
    credits_per_minute: number;
    balance: number | null;
    enough: boolean;
}

export interface AiClassSetup {
    live_session_id: string;
    slide_ids: string[];
    package_session_id: string | null;
    language: string | null;
    face: boolean;
    quiz_seconds: Partial<Record<AiClassQuestionKind, number>>;
    ready: boolean;
    lessons: { slide_id: string; title: string }[];
    /** Slide ids that were picked but have no prepared lesson any more: the class skips them. */
    not_ready: string[];
    estimate: AiClassEstimate | null;
    teacher: (AiClassTeacher & { face: boolean }) | null;
    /** Only when read back: is the feature still on for this institute? */
    enabled?: boolean;
    /** The class is being given: what it teaches can no longer be changed. */
    locked?: boolean;
}

export interface AiClassSetupRequest {
    slide_ids: string[];
    package_session_id?: string;
    language?: string;
    face?: boolean;
    quiz_seconds?: Record<string, number>;
}

export interface AiClassResult {
    points: number;
    rank: number;
    of: number;
    correct: number;
    answered: number;
    /** Marked questions the class asked. Quick guesses and polls are not counted. */
    questions: number;
    best_streak: number;
    weak: { concept_id: string; title: string }[];
    present_ms: number;
    joined_ms: number;
}

export interface AiClassLearner {
    user_id: string;
    name: string;
    joined_at: string | null;
    result: AiClassResult | null;
}

export interface AiClassDoubt {
    id: string;
    text: string;
    by_name: string;
    votes: number;
    spoken: boolean;
    answered: boolean;
    passed: boolean;
    removed: boolean;
    topic_index: number;
    /** The check held it back: the class never saw it. */
    held?: boolean;
    /** Nobody could check it in time, so the class never saw it. */
    waiting?: boolean;
}

export interface AiClassRound {
    round_id: string;
    /** 1, 2, 3… for the lesson's questions; 0 for a quick guess. */
    number: number;
    kind: AiClassQuestionKind;
    concept_id: string | null;
    prompt: string;
    options: string[] | null;
    correct_index: number | null;
    correct_text: string | null;
    graded: boolean;
    people: number | null;
    answered: number | null;
    correct: number | null;
    counts: number[] | null;
}

export interface AiClassNotGiven {
    state: 'not_given';
    title: string;
    starts_at_ms: number | null;
}

export interface AiClassGivenReport {
    state: 'open' | 'live' | 'ended';
    class: {
        id: string;
        title: string;
        teacher_name: string | null;
        teacher_avatar_file_id: string | null;
        language: string | null;
        starts_at_ms: number | null;
        minutes: number | null;
    };
    started_at_ms: number | null;
    ended_at_ms: number | null;
    end_reason: string | null;
    minutes_charged: number;
    completed: boolean | null;
    progress: {
        done: number;
        total: number;
        percent: number;
        topic_index: number;
        topic_count: number;
        topic_title: string;
    } | null;
    questions: number | null;
    podium: { rank: number; name: string; points: number }[];
    doubts: AiClassDoubt[];
    learners: AiClassLearner[];
    staff: { user_id: string; name: string }[];
    rounds: AiClassRound[];
}

export type AiClassReport = AiClassNotGiven | AiClassGivenReport;

export const getAiClassAvailability = async () =>
    (await authenticatedAxiosInstance.get<AiClassAvailability>(`${BASE}/availability`)).data;

export const getAiClassLessons = async (packageSessionId: string) =>
    (
        await authenticatedAxiosInstance.get<AiClassLessons>(`${BASE}/lessons`, {
            params: { package_session_id: packageSessionId },
        })
    ).data;

/** What this live session teaches, or null when nothing has been set up for it yet. */
export const getAiClassSetup = async (liveSessionId: string): Promise<AiClassSetup | null> => {
    try {
        const { data } = await authenticatedAxiosInstance.get<AiClassSetup>(
            `${BASE}/setup/${encodeURIComponent(liveSessionId)}`
        );
        return data;
    } catch (error) {
        if (httpStatus(error) === 404) return null;
        throw error;
    }
};

export const saveAiClassSetup = async (liveSessionId: string, body: AiClassSetupRequest) =>
    (
        await authenticatedAxiosInstance.put<AiClassSetup>(
            `${BASE}/setup/${encodeURIComponent(liveSessionId)}`,
            body
        )
    ).data;

export const getAiClassReport = async (scheduleId: string) =>
    (
        await authenticatedAxiosInstance.get<AiClassReport>(
            `${BASE}/classes/${encodeURIComponent(scheduleId)}/report`
        )
    ).data;

const setupKey = (liveSessionId: string) => ['ai-class', 'setup', liveSessionId];

/** Keeps what the server answered to a save, so the next screen shows it without asking again. */
export const rememberAiClassSetup = (client: QueryClient, setup: AiClassSetup) =>
    client.setQueryData(setupKey(setup.live_session_id), { ...setup, enabled: true });

/** Can this institute schedule AI classes? Until the answer is a clear yes, treat it as no. */
export const useAiClassAvailability = () =>
    useQuery({
        queryKey: ['ai-class', 'availability', getCurrentInstituteId()],
        queryFn: getAiClassAvailability,
        staleTime: 5 * 60 * 1000,
        retry: false,
    });

export const useAiClassLessons = (packageSessionId: string | undefined) =>
    useQuery({
        queryKey: ['ai-class', 'lessons', packageSessionId],
        queryFn: () => getAiClassLessons(packageSessionId ?? ''),
        enabled: !!packageSessionId,
        staleTime: 30 * 1000,
        retry: false,
    });

export const useAiClassSetup = (liveSessionId: string | undefined) =>
    useQuery({
        queryKey: setupKey(liveSessionId ?? ''),
        queryFn: () => getAiClassSetup(liveSessionId ?? ''),
        enabled: !!liveSessionId,
        staleTime: 30 * 1000,
        retry: false,
    });

const RUNNING_REFRESH_MS = 30 * 1000;

export const useAiClassReport = (scheduleId: string) =>
    useQuery({
        queryKey: ['ai-class', 'report', scheduleId],
        queryFn: () => getAiClassReport(scheduleId),
        enabled: !!scheduleId,
        retry: false,
        refetchInterval: (query) => {
            const state = query.state.data?.state;
            return state === 'open' || state === 'live' ? RUNNING_REFRESH_MS : false;
        },
    });

/** True when this browser has seen a saved set of lessons for the class. */
export const hasAiClassSetup = (client: QueryClient, liveSessionId: string): boolean =>
    !!client.getQueryData<AiClassSetup | null>(setupKey(liveSessionId));
