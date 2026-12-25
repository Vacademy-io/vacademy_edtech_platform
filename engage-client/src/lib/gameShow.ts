// src/lib/gameShow.ts
// Game Show helpers for the learner phone: pure state helpers + small storage helpers.
// CLASSIC sessions never reach these except AVATAR_RESET handling and the join-form avatar.
import type {
    AddedQuestion,
    GameEvent,
    GameLearnerState,
    GamePhase,
    GameSlideInfo,
    Option,
    SessionDetailsResponse,
    SseEventData,
    Slide,
    UserSession,
} from '@/types';

export const EMPTY_GAME_STATE: GameLearnerState = {
    slide: null,
    closed: null,
    result: null,
    final: null,
    avatarReset: null,
};

const PHASES: ReadonlyArray<GamePhase> = ['INTRO', 'OPEN', 'CLOSED', 'REVEALED', 'PODIUM'];

export const isGameShowSession = (data: Partial<SessionDetailsResponse> | null | undefined): boolean =>
    !!data && typeof data.game_mode === 'string' && data.game_mode.toUpperCase() === 'GAME_SHOW';

const numOrNull = (v: unknown): number | null => (typeof v === 'number' && Number.isFinite(v) ? v : null);

/** True when a CURRENT_SLIDE payload carries the Game Show fields (GAME_SHOW sessions only). */
export const hasGameSlideFields = (e: SseEventData): boolean =>
    'game_phase' in e || 'answer_open_at' in e || 'question_number' in e;

export const readGameSlide = (e: SseEventData, slideIndex: number): GameSlideInfo => ({
    slideIndex,
    answerOpenAt: numOrNull(e.answer_open_at),
    questionNumber: numOrNull(e.question_number),
    totalQuestions: numOrNull(e.total_questions),
    phase: typeof e.game_phase === 'string' && PHASES.includes(e.game_phase as GamePhase) ? (e.game_phase as GamePhase) : null,
});

/** One opening of the current slide (see GameLearnerState). Null when there is no current slide. */
export const visitKeyOf = (slide: Slide | null | undefined, slideStart: number | null | undefined): string | null =>
    slide ? `${slide.id}@${slideStart ?? 0}` : null;

export const currentVisitKey = (s: Pick<UserSession, 'currentSlide' | 'sessionData'>): string | null =>
    visitKeyOf(s.currentSlide, s.sessionData?.slide_start_timestamp ?? null);

/**
 * Applies one game_event to the session state. QUESTION_CLOSED / QUESTION_RESULT only count for
 * the current slide (the server broadcasts from a thread pool, so a result can land after the next
 * CURRENT_SLIDE). Applying the same event twice (reconnect re-send) gives the same state.
 */
export const applyGameEvent = (prev: UserSession, ev: GameEvent, now: number): UserSession => {
    const game = prev.game ?? EMPTY_GAME_STATE;
    const key = currentVisitKey(prev);
    switch (ev.type) {
        case 'QUESTION_CLOSED':
            if (!key || !ev.slide_id || ev.slide_id !== prev.currentSlide?.id) return prev;
            if (game.closed?.visitKey === key) return prev;
            return { ...prev, game: { ...game, closed: { slideId: ev.slide_id, visitKey: key } } };
        case 'QUESTION_RESULT':
            if (!key || !ev.slide_id || ev.slide_id !== prev.currentSlide?.id) return prev;
            return { ...prev, game: { ...game, result: { ...ev, correct_option_ids: ev.correct_option_ids ?? [], visitKey: key } } };
        case 'GAME_FINAL': {
            // Kept for the end screen either way, but shown live only on the podium's own slide
            // (a late GAME_FINAL must not cover the slide the presenter moved to)
            const onScreen = !ev.slide_id || ev.slide_id === prev.currentSlide?.id;
            return { ...prev, game: { ...game, final: { ...ev, visitKey: onScreen && key ? key : '' } } };
        }
        case 'THEME_CHANGED':
            if (!prev.sessionData || typeof ev.theme_id !== 'string' || prev.sessionData.theme_id === ev.theme_id) return prev;
            return { ...prev, sessionData: { ...prev.sessionData, theme_id: ev.theme_id } };
        case 'AVATAR_RESET':
            if (typeof ev.avatar !== 'string') return prev;
            return { ...prev, game: { ...game, avatarReset: { avatar: ev.avatar, at: now } } };
        default:
            return prev;
    }
};

// ----- Question helpers -----

export type GameQuestionKind = 'MCQS' | 'MCQM' | 'NUMERIC' | 'ONE_WORD' | 'LONG_ANSWER' | 'UNKNOWN';

export const questionKindOf = (q: AddedQuestion | null | undefined): GameQuestionKind => {
    const t = (q?.question_type ?? '').toUpperCase();
    if (t === 'MCQS' || t === 'MCQM' || t === 'ONE_WORD' || t === 'LONG_ANSWER') return t;
    if (t === 'NUMERIC' || t === 'NUMERICAL') return 'NUMERIC';
    return 'UNKNOWN';
};

export const QUESTION_KIND_LABEL: Record<GameQuestionKind, string> = {
    MCQS: 'Single choice',
    MCQM: 'Pick all that apply',
    NUMERIC: 'Number',
    ONE_WORD: 'One word',
    LONG_ANSWER: 'Long answer',
    UNKNOWN: 'Question',
};

/** Same order as the classic quiz and the presenter: option_order ascending, unordered last. */
export const sortOptions = (options: Option[] | null | undefined): Option[] =>
    [...(options ?? [])].sort((a, b) => {
        if (a.option_order == null && b.option_order == null) return 0;
        if (a.option_order == null) return 1;
        if (b.option_order == null) return -1;
        return a.option_order - b.option_order;
    });

/** 1-based number of a question slide among question slides in deck order (server rule). */
export const questionNumbers = (data: SessionDetailsResponse | null | undefined, slideId: string | undefined) => {
    const slides = data?.slides?.added_slides ?? [];
    let n = 0;
    let mine: number | null = null;
    for (const s of slides) {
        if (s && s.added_question) {
            n++;
            if (s.id === slideId) mine = n;
        }
    }
    return { number: mine, total: n };
};

let parser: DOMParser | null = null;

/** Plain text of stored HTML (inert parse: no scripts, no image loads). */
export const htmlToText = (html: string | null | undefined): string => {
    if (!html) return '';
    if (!/[<&]/.test(html)) return html.trim();
    try {
        parser = parser ?? new DOMParser();
        const doc = parser.parseFromString(html, 'text/html');
        return (doc.body.textContent ?? '').replace(/\s+/g, ' ').trim();
    } catch {
        return html.replace(/<[^>]*>/g, ' ').replace(/\s+/g, ' ').trim();
    }
};

export const ordinal = (n: number): string => {
    const v = Math.abs(Math.trunc(n));
    const mod100 = v % 100;
    if (mod100 >= 11 && mod100 <= 13) return `${n}th`;
    switch (v % 10) {
        case 1:
            return `${n}st`;
        case 2:
            return `${n}nd`;
        case 3:
            return `${n}rd`;
        default:
            return `${n}th`;
    }
};

export const formatPoints = (n: number | null | undefined): string =>
    typeof n === 'number' && Number.isFinite(n) ? Math.round(n).toLocaleString('en-IN') : '0';

/** What other learners see: an email shows as its local part (server maskEmail). */
export const displayName = (username: string): string => {
    const name = (username || '').trim();
    return /^[^@\s]+@[^@\s]+\.[^@\s]+$/.test(name) ? name.slice(0, name.indexOf('@')) : name;
};

/** Streak milestones that earn phone confetti. */
export const isStreakMilestone = (streak: number): boolean => streak === 3 || (streak >= 5 && streak % 5 === 0);

// ----- Storage -----

const LAST_BUILT_IN_KEY = 'vgame_avatar_last';
const avatarKey = (inviteCode: string, username: string) =>
    `vgame_avatar:${inviteCode.trim().toUpperCase()}:${username.trim().toLowerCase()}`;

const readLocal = (key: string): string | null => {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
};

const writeLocal = (key: string, value: string) => {
    try {
        localStorage.setItem(key, value);
    } catch {
        // storage full or blocked: only the remembered choice is lost
    }
};

/** Built-in avatar ids only ("tiger", "tiger.sky"); photo ids are server-made. */
export const isBuiltInAvatarId = (id: string | null | undefined): id is string =>
    !!id && /^[a-z0-9_]{1,24}(\.[a-z0-9_]{1,12})?$/.test(id) && !id.startsWith('img_');

export const isPhotoAvatarId = (id: string | null | undefined): boolean => !!id && /^img_[A-Za-z0-9]{6,32}$/.test(id);

export const getLastBuiltInAvatar = (): string | null => {
    const v = readLocal(LAST_BUILT_IN_KEY);
    return isBuiltInAvatarId(v) ? v : null;
};

export const rememberBuiltInAvatar = (id: string) => {
    if (isBuiltInAvatarId(id)) writeLocal(LAST_BUILT_IN_KEY, id);
};

/** This learner's avatar in one session (built-in or photo), as last confirmed by the server. */
export const getSessionAvatar = (inviteCode: string, username: string): string | null => {
    const v = readLocal(avatarKey(inviteCode, username));
    return v && (isBuiltInAvatarId(v) || isPhotoAvatarId(v)) ? v : null;
};

export const storeSessionAvatar = (inviteCode: string, username: string, avatar: string) => {
    if (isBuiltInAvatarId(avatar) || isPhotoAvatarId(avatar)) writeLocal(avatarKey(inviteCode, username), avatar);
};

const readSession = <T,>(key: string): T | null => {
    try {
        const raw = sessionStorage.getItem(key);
        return raw ? (JSON.parse(raw) as T) : null;
    } catch {
        return null;
    }
};

const writeSession = (key: string, value: unknown) => {
    try {
        sessionStorage.setItem(key, JSON.stringify(value));
    } catch {
        // ignore
    }
};

/** The learner's server-acknowledged answer for one visit (survives a refresh of the tab). */
export interface LockedAnswer {
    optionIds: string[];
    text: string;
    elapsedMs: number | null;
    attempts: number;
    quip: number;
}

const lockedKey = (sessionId: string, visitKey: string) => `vgame_locked:${sessionId}:${visitKey}`;

export const loadLockedAnswer = (sessionId: string, visitKey: string): LockedAnswer | null => {
    const v = readSession<LockedAnswer>(lockedKey(sessionId, visitKey));
    return v && Array.isArray(v.optionIds) && typeof v.attempts === 'number' ? v : null;
};

export const saveLockedAnswer = (sessionId: string, visitKey: string, value: LockedAnswer) =>
    writeSession(lockedKey(sessionId, visitKey), value);

const finalKey = (sessionId: string) => `vgame_final:${sessionId}`;

/** Last known total score on this phone (Block Party score bar), kept across refreshes of the tab. */
const totalKey = (sessionId: string, username: string) => `vgame_total:${sessionId}:${username.toLowerCase()}`;
export const loadTotal = (sessionId: string, username: string): number => {
    const v = readSession<number>(totalKey(sessionId, username));
    return typeof v === 'number' && Number.isFinite(v) ? v : 0;
};
export const saveTotal = (sessionId: string, username: string, value: number) => writeSession(totalKey(sessionId, username), value);

export const loadFinal = (sessionId: string) => readSession<NonNullable<GameLearnerState['final']>>(finalKey(sessionId));
export const saveFinal = (sessionId: string, value: NonNullable<GameLearnerState['final']>) => writeSession(finalKey(sessionId), value);

/** One-shot effects (result sting, confetti) already played for a key, across refreshes. */
const CELEBRATED_KEY = 'vgame_celebrated';
export const claimCelebration = (key: string): boolean => {
    const list = readSession<string[]>(CELEBRATED_KEY) ?? [];
    if (list.includes(key)) return false;
    writeSession(CELEBRATED_KEY, [...list.slice(-40), key]);
    return true;
};
