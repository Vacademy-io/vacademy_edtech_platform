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
    /** May the AI teacher be put into this institute's Vacademy Meet classes? */
    meeting?: boolean;
    credits_per_minute?: number;
    credits_per_hour?: number;
    max_lessons?: number;
    languages?: string[];
    /** Staff only, when the feature is on. */
    max_agenda?: number;
    max_assistants?: number;
    topic?: {
        min_minutes: number;
        max_minutes: number;
        part_minutes: number;
        credits_per_part: number;
    };
    quiz?: { max_questions: number };
    /** The institute's own AI teacher, who gives a class that takes no course lesson. */
    teacher?: AiClassTeacher;
}

export type AiClassItemKind = 'topic' | 'quiz';
export type AiClassItemStatus = 'DRAFT' | 'PREPARING' | 'READY' | 'FAILED' | 'REJECTED';

export interface AiClassTopicSpec {
    brief: string;
    minutes: number;
    audience?: string;
    material?: string;
}

export interface AiClassQuizQuestion {
    stem: string;
    options?: string[];
    /** Index into options; left out for a poll, which has no right answer. */
    correct?: number;
    /** For a question with no options. */
    answer?: string;
    explanation?: string;
}

export interface AiClassQuizSpec {
    questions: AiClassQuizQuestion[];
}

export type AiClassItemRequest = { title: string; language?: AiClassLanguage } & (
    | { kind: 'topic'; spec: AiClassTopicSpec }
    | { kind: 'quiz'; spec: AiClassQuizSpec }
);

/** A topic or a quiz written on the schedule screen, and how far its preparation is. */
export interface AiClassItem {
    id: string;
    kind: AiClassItemKind;
    title: string;
    language: AiClassLanguage | null;
    spec: Partial<AiClassTopicSpec & AiClassQuizSpec>;
    status: AiClassItemStatus;
    error: string | null;
    revision: number;
    parts: {
        n: number;
        title: string;
        slide_id: string;
        ready: boolean;
        minutes: number | null;
    }[];
    parts_wanted: number;
    parts_ready: number;
    minutes: number | null;
}

export interface AiClassMaterial {
    text: string;
    chars: number;
    cut: boolean;
}

export type AiClassSetupAgendaEntry =
    | {
          kind: 'lesson';
          slide_id: string;
          title: string;
          ready: boolean;
          minutes: number | null;
      }
    | { kind: AiClassItemKind; item_id: string; item: AiClassItem };

export type AiClassAgendaEntry =
    | { kind: 'lesson'; slide_id: string }
    | { kind: AiClassItemKind; item_id: string };

export interface AiClassAssistTicket {
    ticket: string;
    expires_in: number;
    /** A page of the learner portal. */
    path: string;
}

export interface AiClassSlide {
    slide_id: string;
    title: string;
    source_type: string;
    order: number | null;
    teachable: boolean;
    minutes: number | null;
    language: string | null;
    kind?: 'lesson' | 'quiz';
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

/** The learners' own cameras: left to them, open unless they turn it off, or needed to come in. */
export const AI_CLASS_CAMERAS = ['on', 'required', 'off'] as const;
export type AiClassCamera = (typeof AI_CLASS_CAMERAS)[number];

/** Learners' questions answered in writing by the AI teacher: by herself, as drafts an assistant sends, or not at all. */
export const AI_CLASS_ANSWERS = ['auto', 'draft', 'off'] as const;
export type AiClassAnswers = (typeof AI_CLASS_ANSWERS)[number];

export interface AiClassSetup {
    live_session_id: string;
    slide_ids: string[];
    package_session_id: string | null;
    language: string | null;
    face: boolean;
    quiz_seconds: Partial<Record<AiClassQuestionKind, number>>;
    ready: boolean;
    lessons: { slide_id: string; title: string }[];
    /** What the class does, in order. */
    agenda?: AiClassSetupAgendaEntry[];
    /** User ids of the staff who run this class. */
    assistants?: string[];
    wait_for_assistant?: boolean;
    /** Absent from a server that does not record yet. */
    record?: boolean;
    camera?: AiClassCamera;
    /** Learners see the names of who is in the class. */
    show_names?: boolean;
    /** Absent from a server that does not answer in writing yet. */
    answers?: AiClassAnswers;
    /** Who leads: the AI teacher, or one of the assistants, who calls the AI teacher when needed. */
    lead?: 'ai' | 'person';
    /** Given inside a Vacademy Meet meeting. */
    host?: 'bbb' | null;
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
    agenda: AiClassAgendaEntry[];
    assistants: string[];
    wait_for_assistant: boolean;
    record: boolean;
    camera: AiClassCamera;
    show_names: boolean;
    answers: AiClassAnswers;
    lead: 'ai' | 'person';
    host?: 'bbb';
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
    /** What was answered: ai, staff = in writing, to whoever asked; aloud = as the AI teacher said it to the class. */
    answer?: string;
    answer_by?: 'ai' | 'staff' | 'aloud' | '' | null;
    /** Which member of staff. */
    answer_name?: string;
    /** Staff put the AI teacher's answer right. */
    corrected?: boolean;
    /** Not 0 = the learner said that the answer was still not clear. */
    again?: number;
}

/** What a learner who may need help wrote: for the people who run the class and the admins. */
export interface AiClassPrivateMessage {
    id: string;
    text: string;
    by_name: string;
    answer: string | null;
    answer_name: string | null;
    /** Who said they are taking care of it. */
    care_by: string | null;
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

/** A date of a live session that had its AI class, or is having it. */
export interface AiClassHeld {
    schedule_id: string;
    state: 'open' | 'live' | 'ended';
    at_ms: number | null;
    /** How many private messages learners wrote in it. Not said by an older server. */
    private?: number;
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
    /** What the AI teacher showed and said was kept: the class can be watched again. */
    recorded?: boolean;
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
    /** `items` is null for staff who may not read them. */
    private?: { n: number; items: AiClassPrivateMessage[] | null };
    /** How many short messages (greetings, thanks) asked for nothing. */
    chat?: number;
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

/** Takes the AI teacher out of a Vacademy Meet class. A class that has none is left as it is. */
export const removeAiClassSetup = async (liveSessionId: string) => {
    await authenticatedAxiosInstance.delete(`${BASE}/setup/${encodeURIComponent(liveSessionId)}`);
};

/** The dates of a live session that had their AI class, the latest first. */
export const getAiClassHeld = async (liveSessionId: string) =>
    (
        await authenticatedAxiosInstance.get<{ classes: AiClassHeld[] }>(
            `${BASE}/sessions/${encodeURIComponent(liveSessionId)}/classes`
        )
    ).data.classes;

export const getAiClassReport = async (scheduleId: string) =>
    (
        await authenticatedAxiosInstance.get<AiClassReport>(
            `${BASE}/classes/${encodeURIComponent(scheduleId)}/report`
        )
    ).data;

export const getAiClassItem = async (itemId: string) =>
    (
        await authenticatedAxiosInstance.get<AiClassItem>(
            `${BASE}/items/${encodeURIComponent(itemId)}`
        )
    ).data;

export const createAiClassItem = async (body: AiClassItemRequest) =>
    (await authenticatedAxiosInstance.post<AiClassItem>(`${BASE}/items`, body)).data;

export const updateAiClassItem = async (itemId: string, body: AiClassItemRequest) =>
    (
        await authenticatedAxiosInstance.put<AiClassItem>(
            `${BASE}/items/${encodeURIComponent(itemId)}`,
            body
        )
    ).data;

/** Try again after a preparation that failed. */
export const prepareAiClassItem = async (itemId: string) =>
    (
        await authenticatedAxiosInstance.post<AiClassItem>(
            `${BASE}/items/${encodeURIComponent(itemId)}/prepare`
        )
    ).data;

/** An AI draft of quiz questions for staff to look over. Nothing is saved. */
export const draftAiClassQuestions = async (body: {
    topic: string;
    count: number;
    language?: AiClassLanguage;
}) =>
    (
        await authenticatedAxiosInstance.post<{ questions: AiClassQuizQuestion[] }>(
            `${BASE}/item-questions`,
            body
        )
    ).data.questions;

/** The words of a PDF or of a YouTube video, as notes for a topic. */
export const readAiClassMaterial = async (source: { file: File } | { url: string }) => {
    const form = new FormData();
    if ('file' in source) form.append('file', source.file);
    else form.append('url', source.url);
    const { data } = await authenticatedAxiosInstance.post<AiClassMaterial>(
        `${BASE}/item-material`,
        form,
        { headers: { 'Content-Type': 'multipart/form-data' } }
    );
    return data;
};

/** A link for a member of staff to run the class with the AI teacher. */
export const getAiClassAssistTicket = async (scheduleId: string) =>
    (
        await authenticatedAxiosInstance.post<AiClassAssistTicket>(
            `${BASE}/classes/${encodeURIComponent(scheduleId)}/assist-ticket`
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

export const aiClassItemKey = (itemId: string) => ['ai-class', 'item', itemId];

const PREPARING_REFRESH_MS = 3000;

/** A topic or quiz; with `poll`, asked again every few seconds until it is no longer preparing. */
export const useAiClassItem = (itemId: string | undefined, { poll = false } = {}) =>
    useQuery({
        queryKey: aiClassItemKey(itemId ?? ''),
        queryFn: () => getAiClassItem(itemId ?? ''),
        enabled: !!itemId,
        retry: false,
        refetchInterval: (query) => {
            const status = query.state.data?.status;
            return poll && (!status || status === 'PREPARING') ? PREPARING_REFRESH_MS : false;
        },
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

export const useAiClassHeld = (liveSessionId: string, enabled: boolean) =>
    useQuery({
        queryKey: ['ai-class', 'held', liveSessionId],
        queryFn: () => getAiClassHeld(liveSessionId),
        enabled,
        staleTime: 30 * 1000,
        retry: false,
    });

/** After the AI teacher was taken out of a class. */
export const forgetAiClassSetup = (client: QueryClient, liveSessionId: string) =>
    client.setQueryData(setupKey(liveSessionId), null);

/** True when this browser has seen a saved set of lessons for the class. */
export const hasAiClassSetup = (client: QueryClient, liveSessionId: string): boolean =>
    !!client.getQueryData<AiClassSetup | null>(setupKey(liveSessionId));
