import type {
    AiClassChapter,
    AiClassDoubt,
    AiClassLearner,
    AiClassRound,
    AiClassSetup,
    AiClassSetupRequest,
} from '../-services/ai-class';
import { StreamingPlatform } from '../-constants/enums';

/** A lesson picked for a class, in the order it will be taught. */
export interface PickedLesson {
    slideId: string;
    title: string;
    minutes: number | null;
    /** It was prepared when picked, and is not any more: the class skips it. */
    unprepared?: boolean;
}

/** What the scheduling form keeps about an AI class. */
export interface AiClassPicks {
    packageSessionId: string;
    lessons: PickedLesson[];
    language?: string;
    face: boolean;
    /** Not editable here; carried so that saving again does not lose it. */
    quizSeconds?: Record<string, number>;
    /** The class is being given: its lessons can no longer be changed. */
    locked?: boolean;
}

export const isAiClassLinkType = (linkType?: string | null): boolean =>
    (linkType ?? '').trim().toLowerCase() === StreamingPlatform.AI_CLASS;

export const teachableLessons = (lessons: PickedLesson[]): PickedLesson[] =>
    lessons.filter((lesson) => !lesson.unprepared);

/** Adds the lesson at the end, or takes it out. A full class takes no more. */
export const toggleLesson = (
    lessons: PickedLesson[],
    lesson: PickedLesson,
    maxLessons: number
): PickedLesson[] => {
    if (lessons.some((l) => l.slideId === lesson.slideId)) {
        return lessons.filter((l) => l.slideId !== lesson.slideId);
    }
    return teachableLessons(lessons).length >= maxLessons ? lessons : [...lessons, lesson];
};

export const moveLesson = (
    lessons: PickedLesson[],
    index: number,
    step: -1 | 1
): PickedLesson[] => {
    const lesson = lessons[index];
    const other = lessons[index + step];
    if (!lesson || !other) return lessons;
    const next = [...lessons];
    next[index] = other;
    next[index + step] = lesson;
    return next;
};

/** Titles, lengths and "still prepared?" as the course has them now. Same array when nothing changed. */
export const refreshLessons = (
    lessons: PickedLesson[],
    chapters: AiClassChapter[]
): PickedLesson[] => {
    const slides = new Map(chapters.flatMap((c) => c.slides).map((s) => [s.slide_id, s]));
    let changed = false;
    const next = lessons.map((lesson) => {
        const slide = slides.get(lesson.slideId);
        const title = slide?.title || lesson.title;
        const minutes = slide?.minutes ?? null;
        const unprepared = !slide?.teachable;
        if (
            title === lesson.title &&
            minutes === lesson.minutes &&
            unprepared === !!lesson.unprepared
        ) {
            return lesson;
        }
        changed = true;
        return { slideId: lesson.slideId, title, minutes, unprepared };
    });
    return changed ? next : lessons;
};

/** Length and cost of the picked lessons, before the server has worked out the exact figure. */
export const estimateLessons = (lessons: PickedLesson[], creditsPerMinute: number) => {
    const counted = teachableLessons(lessons);
    const minutes = counted.reduce((sum, lesson) => sum + (lesson.minutes ?? 0), 0);
    return {
        minutes,
        credits: Math.round(minutes * creditsPerMinute * 100) / 100,
        /** Some lesson has no known length, so the total is a lower bound. */
        partial: counted.some((lesson) => lesson.minutes === null),
    };
};

/** The saved language when the teacher still offers it, else the teacher's first. */
export const pickLanguage = (languages: string[], saved?: string | null): string | undefined =>
    saved && languages.includes(saved) ? saved : languages[0];

export const picksFromSetup = (setup: AiClassSetup): AiClassPicks => {
    const titles = new Map(setup.lessons.map((l) => [l.slide_id, l.title]));
    const notReady = new Set(setup.not_ready);
    return {
        packageSessionId: setup.package_session_id ?? '',
        lessons: setup.slide_ids.map((slideId) => ({
            slideId,
            title: titles.get(slideId) ?? '',
            minutes: null,
            unprepared: notReady.has(slideId),
        })),
        language: setup.language ?? undefined,
        face: setup.face,
        quizSeconds: setup.quiz_seconds,
        ...(setup.locked ? { locked: true } : {}),
    };
};

export const setupRequest = (picks: AiClassPicks): AiClassSetupRequest => ({
    slide_ids: teachableLessons(picks.lessons).map((lesson) => lesson.slideId),
    package_session_id: picks.packageSessionId,
    language: picks.language,
    face: picks.face,
    ...(picks.quizSeconds && Object.keys(picks.quizSeconds).length > 0
        ? { quiz_seconds: picks.quizSeconds }
        : {}),
});

export const httpStatus = (error: unknown): number | undefined =>
    (error as { response?: { status?: number } } | null)?.response?.status;

/** The server's own sentence, in whichever of its two forms; undefined when it gave none. */
export const refusalSentence = (error: unknown): string | undefined => {
    const detail = (error as { response?: { data?: { detail?: unknown } } } | null)?.response?.data
        ?.detail;
    if (typeof detail === 'string') return detail.trim() || undefined;
    if (detail && typeof detail === 'object' && !Array.isArray(detail)) {
        const message = (detail as { message?: unknown }).message;
        if (typeof message === 'string') return message.trim() || undefined;
    }
    return undefined;
};

/** Why the server said no (`started`, `off`, …), when it said so in its usual form. */
export const refusalReason = (error: unknown): string | undefined => {
    const detail = (error as { response?: { data?: { detail?: unknown } } } | null)?.response?.data
        ?.detail;
    if (detail && typeof detail === 'object' && !Array.isArray(detail)) {
        const reason = (detail as { reason?: unknown }).reason;
        if (typeof reason === 'string') return reason;
    }
    return undefined;
};

const END_REASONS = [
    'completed',
    'ended_by_staff',
    'time_limit',
    'empty',
    'nobody_came',
    'room_down',
    'no_lesson',
    'error',
    'stopped',
    'cancelled',
    'rescheduled',
    'credits',
] as const;

export type EndReasonKey = (typeof END_REASONS)[number] | 'unknown';

/** Which sentence says how a class ended; a reason added later on the server reads as "over". */
export const endReasonKey = (reason?: string | null): EndReasonKey =>
    END_REASONS.find((known) => known === reason) ?? 'unknown';

export const wholeMinutes = (ms: number): number => Math.max(0, Math.round(ms / 60_000));

export const percentOf = (part: number, whole: number): number =>
    whole > 0 ? Math.round((part / whole) * 100) : 0;

export interface RoundTally {
    /** Of those who answered; null for a question that is not marked, or that nobody answered. */
    percentRight: number | null;
    answered: number;
    people: number;
    options: { text: string; count: number; percent: number; right: boolean }[];
}

export const tallyRound = (round: AiClassRound): RoundTally => {
    const answered = round.answered ?? 0;
    return {
        percentRight: round.graded && answered > 0 ? percentOf(round.correct ?? 0, answered) : null,
        answered,
        people: round.people ?? 0,
        options: (round.options ?? []).map((text, index) => {
            const count = round.counts?.[index] ?? 0;
            return {
                text,
                count,
                percent: percentOf(count, answered),
                right: round.correct_index === index,
            };
        }),
    };
};

/** Held back by the check before the class could see it: shown to staff, not as a question to answer. */
export const heldBack = (doubt: AiClassDoubt): boolean => !!doubt.held && !doubt.answered;

/** A doubt a human teacher should follow up. One nobody could check in time is among them. */
export const needsAnswer = (doubt: AiClassDoubt): boolean =>
    !doubt.answered && !doubt.removed && !heldBack(doubt);

/**
 * Unanswered doubts first, then the answered ones, then those the check held back; the most upvoted
 * first within each group. Removed ones are left out.
 */
export const sortDoubts = (doubts: AiClassDoubt[]): AiClassDoubt[] =>
    doubts
        .filter((doubt) => !doubt.removed)
        .sort(
            (a, b) =>
                Number(needsAnswer(b)) - Number(needsAnswer(a)) ||
                Number(heldBack(a)) - Number(heldBack(b)) ||
                b.votes - a.votes
        );

/** Best rank first; people who joined but have no result come last, in the order they joined. */
export const learnersByRank = (learners: AiClassLearner[]): AiClassLearner[] =>
    [...learners].sort(
        (a, b) =>
            (a.result?.rank ?? Number.MAX_SAFE_INTEGER) -
            (b.result?.rank ?? Number.MAX_SAFE_INTEGER)
    );
