import type {
    AiClassAgendaEntry,
    AiClassAnswers,
    AiClassCamera,
    AiClassChapter,
    AiClassDoubt,
    AiClassItem,
    AiClassItemKind,
    AiClassItemStatus,
    AiClassLearner,
    AiClassRound,
    AiClassSetup,
    AiClassSetupRequest,
} from '../-services/ai-class';
import { StreamingPlatform } from '../-constants/enums';

/**
 * One thing the AI teacher does in a class, in order: a course lesson, or a topic or quiz written
 * on the schedule screen.
 */
export interface PickedLesson {
    /** The course slide; `item:<id>` for a topic or quiz. */
    slideId: string;
    title: string;
    minutes: number | null;
    /** It cannot be taught as it stands: a lesson no longer prepared, or an item not ready. */
    unprepared?: boolean;
    /** Missing means a course lesson. */
    kind?: 'lesson' | AiClassItemKind;
    itemId?: string;
    status?: AiClassItemStatus;
    error?: string | null;
    /** How far the preparation of a topic is. */
    parts?: { ready: number; wanted: number };
}

/** What the scheduling form keeps about an AI class. */
export interface AiClassPicks {
    /** The course lessons are being picked from; '' when none. Not who attends. */
    packageSessionId: string;
    /** Everything the class does, in order. */
    lessons: PickedLesson[];
    language?: string;
    face: boolean;
    /** User ids of the staff who run the class. */
    assistants: string[];
    waitForAssistant: boolean;
    record: boolean;
    camera: AiClassCamera;
    showNames: boolean;
    answers: AiClassAnswers;
    /** Who leads the class. A person can only when there are assistants. */
    lead: 'ai' | 'person';
    /** Not editable here; carried so that saving again does not lose it. */
    quizSeconds?: Record<string, number>;
    /** The class is being given: its lessons can no longer be changed. */
    locked?: boolean;
}

/** The AI teacher in a Vacademy Meet class: none, beside the teacher, or giving the class herself. */
export const MEETING_AI = ['OFF', 'TEACHER', 'AI'] as const;
export type MeetingAi = (typeof MEETING_AI)[number];

/** As the class was saved; anything unknown means none. */
export const meetingAiOf = (saved?: string | null): MeetingAi =>
    MEETING_AI.find((choice) => choice === saved) ?? 'OFF';

/** Who teaches in this class's meeting, when the AI teacher is in it at all. */
export const meetingAiIn = (form: {
    sessionPlatform?: string;
    deliveryMode?: string;
    bbbAiClass?: MeetingAi;
}): 'TEACHER' | 'AI' | null =>
    form.sessionPlatform === StreamingPlatform.BBB &&
    form.deliveryMode !== 'IN_PERSON' &&
    (form.bbbAiClass === 'TEACHER' || form.bbbAiClass === 'AI')
        ? form.bbbAiClass
        : null;

/** What a new class starts from. */
export const NOTHING_PICKED: AiClassPicks = {
    packageSessionId: '',
    lessons: [],
    face: true,
    assistants: [],
    waitForAssistant: false,
    record: true,
    camera: 'on',
    showNames: false,
    answers: 'auto',
    lead: 'ai',
};

export const isAiClassLinkType = (linkType?: string | null): boolean =>
    (linkType ?? '').trim().toLowerCase() === StreamingPlatform.AI_CLASS;

export const teachableLessons = (lessons: PickedLesson[]): PickedLesson[] =>
    lessons.filter((lesson) => !lesson.unprepared);

/** How many course lessons the class takes: topics and quizzes have no such limit. */
export const courseLessonCount = (lessons: PickedLesson[]): number =>
    teachableLessons(lessons).filter((lesson) => !lesson.itemId).length;

/** How many things are in the class. A lesson the class will skip does not count. */
export const agendaCount = (lessons: PickedLesson[]): number =>
    lessons.filter((lesson) => lesson.itemId || !lesson.unprepared).length;

export const isPreparing = (lesson: PickedLesson): boolean => lesson.status === 'PREPARING';

/** A topic or quiz that will not become ready by waiting. */
export const isStuckItem = (lesson: PickedLesson): boolean =>
    !!lesson.itemId && !!lesson.unprepared && !isPreparing(lesson);

export const itemEntry = (item: AiClassItem): PickedLesson => ({
    slideId: `item:${item.id}`,
    itemId: item.id,
    kind: item.kind,
    title: item.title,
    minutes: item.minutes,
    unprepared: item.status !== 'READY',
    status: item.status,
    error: item.error,
    parts: { ready: item.parts_ready, wanted: item.parts_wanted },
});

/** Puts the item as it is now into the list: in its old place, or at the end when new. */
export const upsertItem = (lessons: PickedLesson[], item: AiClassItem): PickedLesson[] => {
    const entry = itemEntry(item);
    const index = lessons.findIndex((lesson) => lesson.slideId === entry.slideId);
    if (index < 0) return [...lessons, entry];
    if (JSON.stringify(lessons[index]) === JSON.stringify(entry)) return lessons;
    return lessons.map((lesson, i) => (i === index ? entry : lesson));
};

/** How many parts a topic of this length is prepared as, which is what preparing is charged by. */
export const partsWanted = (minutes: number, partMinutes: number): number =>
    Math.max(1, Math.round(minutes / partMinutes));

/** Adds the lesson at the end, or takes it out. A full class takes no more. */
export const toggleLesson = (
    lessons: PickedLesson[],
    lesson: PickedLesson,
    maxLessons: number,
    maxAgenda = Number.POSITIVE_INFINITY
): PickedLesson[] => {
    if (lessons.some((l) => l.slideId === lesson.slideId)) {
        return lessons.filter((l) => l.slideId !== lesson.slideId);
    }
    return courseLessonCount(lessons) >= maxLessons || agendaCount(lessons) >= maxAgenda
        ? lessons
        : [...lessons, lesson];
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
        // A topic, a quiz, or a lesson of another course: this list says nothing about it.
        if (lesson.itemId || !slide) return lesson;
        const title = slide.title || lesson.title;
        const minutes = slide.minutes ?? null;
        const unprepared = !slide.teachable;
        if (
            title === lesson.title &&
            minutes === lesson.minutes &&
            unprepared === !!lesson.unprepared
        ) {
            return lesson;
        }
        changed = true;
        return { ...lesson, title, minutes, unprepared };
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

/** In a Vacademy Meet class a person teaches: the AI teacher helps. */
export const isBesideTeacher = (setup: AiClassSetup): boolean =>
    setup.host === 'bbb' && setup.lead === 'person';

/** The same, with nothing prepared for her: she takes questions and quizzes only. */
export const isBareMeetingClass = (setup: AiClassSetup): boolean =>
    isBesideTeacher(setup) && agendaFromSetup(setup).length === 0;

const agendaFromSetup = (setup: AiClassSetup): PickedLesson[] => {
    if (setup.agenda) {
        return setup.agenda.map((entry) =>
            entry.kind === 'lesson'
                ? {
                      slideId: entry.slide_id,
                      title: entry.title,
                      minutes: entry.minutes,
                      unprepared: !entry.ready,
                  }
                : itemEntry(entry.item)
        );
    }
    const titles = new Map(setup.lessons.map((l) => [l.slide_id, l.title]));
    const notReady = new Set(setup.not_ready);
    return setup.slide_ids.map((slideId) => ({
        slideId,
        title: titles.get(slideId) ?? '',
        minutes: null,
        unprepared: notReady.has(slideId),
    }));
};

export const picksFromSetup = (setup: AiClassSetup): AiClassPicks => ({
    packageSessionId: setup.package_session_id ?? '',
    lessons: agendaFromSetup(setup),
    language: setup.language ?? undefined,
    face: setup.face,
    assistants: setup.assistants ?? [],
    waitForAssistant: !!setup.wait_for_assistant,
    record: setup.record !== false,
    // A class saved before there was a choice keeps what it had.
    camera: setup.camera ?? 'off',
    showNames: setup.show_names === true,
    answers: setup.answers ?? 'off',
    lead: setup.lead === 'person' ? 'person' : 'ai',
    quizSeconds: setup.quiz_seconds,
    ...(setup.locked ? { locked: true } : {}),
});

const agendaEntry = (lesson: PickedLesson): AiClassAgendaEntry =>
    lesson.itemId
        ? { kind: lesson.kind === 'quiz' ? 'quiz' : 'topic', item_id: lesson.itemId }
        : { kind: 'lesson', slide_id: lesson.slideId };

export const setupRequest = (picks: AiClassPicks): AiClassSetupRequest => ({
    agenda: teachableLessons(picks.lessons).map(agendaEntry),
    assistants: picks.assistants,
    wait_for_assistant: picks.assistants.length > 0 && picks.waitForAssistant,
    record: picks.record,
    camera: picks.camera,
    show_names: picks.showNames,
    answers: picks.answers,
    lead: picks.assistants.length > 0 ? picks.lead : 'ai',
    ...(picks.packageSessionId ? { package_session_id: picks.packageSessionId } : {}),
    language: picks.language,
    face: picks.face,
    ...(picks.quizSeconds && Object.keys(picks.quizSeconds).length > 0
        ? { quiz_seconds: picks.quizSeconds }
        : {}),
});

/** The same for a class in a meeting: whoever hosts it runs it, and cameras and names are the meeting's. */
export const meetingSetupRequest = (
    picks: AiClassPicks,
    meeting: 'TEACHER' | 'AI'
): AiClassSetupRequest => ({
    ...setupRequest(picks),
    host: 'bbb',
    lead: meeting === 'TEACHER' ? 'person' : 'ai',
    assistants: [],
    wait_for_assistant: false,
    camera: 'off',
    show_names: false,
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
    'ended_by_leader',
    'leader_left',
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

/**
 * Held back by the check before the class could see it: shown to staff, not as a question to answer.
 * (Not one whose answer in writing was still not clear: that is between the learner and a person.)
 */
export const heldBack = (doubt: AiClassDoubt): boolean =>
    !!doubt.held && !doubt.answered && !doubt.again;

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
