/**
 * Plain helpers for the Game Show presenter: session settings (defaults, per-deck memory,
 * create payload), question normalisation, server clock, display names.
 * Surface-agnostic (no React, no app imports).
 */
import { DEFAULT_GAME_THEME, isGameThemeId } from '../game-theme';
import type {
    GamePhase,
    GameQuestionKind,
    GameShowSessionSettings,
    GameStageQuestion,
    GameStreakMode,
} from './types';

// ------------------------------------------------------------------ settings ---

export const DEFAULT_GAME_SHOW_SETTINGS: GameShowSessionSettings = {
    game_mode: 'CLASSIC',
    theme_id: DEFAULT_GAME_THEME,
    speed_scoring: true,
    streak_mode: 'SMALL',
    get_ready_seconds: 3,
    scoreboard_each_question: true,
    leaderboard_auto_seconds: 5,
    classic_scoreboard_each_question: false,
    phone_sounds: false,
    phone_buttons_only: false,
    phone_show_result: true,
    allow_custom_avatars: true,
};

export const GET_READY_CHOICES = [0, 3, 5] as const;
export const LEADERBOARD_AUTO_CHOICES = [3, 5, 10, 15] as const;
/** Game Show sessions created before the setting existed waited this long. */
export const LEGACY_LEADERBOARD_AUTO_SECONDS = 6;

/** Seconds a session's leaderboard waits, or null when the session does not say. */
export function leaderboardAutoSeconds(value: unknown): number | null {
    const n = Number(value);
    return value != null && Number.isFinite(n) && n >= 1 && n <= 30 ? Math.round(n) : null;
}
export const STREAK_CHOICES: GameStreakMode[] = ['OFF', 'SMALL', 'SPICY'];

const STORAGE_KEY = 'volt_game_show_options_v1';
const MAX_DECKS = 50;

type StoredMap = Record<string, { settings: Partial<GameShowSessionSettings>; savedAt: number }>;

function readStored(): StoredMap {
    if (typeof window === 'undefined') return {};
    try {
        const raw = window.localStorage.getItem(STORAGE_KEY);
        const parsed = raw ? (JSON.parse(raw) as unknown) : null;
        return parsed && typeof parsed === 'object' ? (parsed as StoredMap) : {};
    } catch {
        return {};
    }
}

/** Unknown / out-of-range values fall back to the defaults. */
export function normaliseGameShowSettings(raw?: Partial<GameShowSessionSettings> | null): GameShowSessionSettings {
    const d = DEFAULT_GAME_SHOW_SETTINGS;
    const r = raw ?? {};
    const bool = (v: unknown, fallback: boolean) => (typeof v === 'boolean' ? v : fallback);
    const seconds = Number(r.get_ready_seconds);
    return {
        game_mode: r.game_mode === 'GAME_SHOW' ? 'GAME_SHOW' : 'CLASSIC',
        theme_id: isGameThemeId(r.theme_id) ? r.theme_id : d.theme_id,
        speed_scoring: bool(r.speed_scoring, d.speed_scoring),
        streak_mode: STREAK_CHOICES.includes(r.streak_mode as GameStreakMode)
            ? (r.streak_mode as GameStreakMode)
            : d.streak_mode,
        get_ready_seconds:
            Number.isFinite(seconds) && seconds >= 0 && seconds <= 10 ? Math.round(seconds) : d.get_ready_seconds,
        scoreboard_each_question: bool(r.scoreboard_each_question, d.scoreboard_each_question),
        leaderboard_auto_seconds: leaderboardAutoSeconds(r.leaderboard_auto_seconds) ?? d.leaderboard_auto_seconds,
        classic_scoreboard_each_question: bool(r.classic_scoreboard_each_question, d.classic_scoreboard_each_question),
        phone_sounds: bool(r.phone_sounds, d.phone_sounds),
        phone_buttons_only: bool(r.phone_buttons_only, d.phone_buttons_only),
        phone_show_result: bool(r.phone_show_result, d.phone_show_result),
        allow_custom_avatars: bool(r.allow_custom_avatars, d.allow_custom_avatars),
    };
}

/** Last choices for this deck (presentation id); defaults when none. */
export function loadGameShowSettings(deckId: string | null | undefined): GameShowSessionSettings {
    if (!deckId) return { ...DEFAULT_GAME_SHOW_SETTINGS };
    return normaliseGameShowSettings(readStored()[deckId]?.settings);
}

export function saveGameShowSettings(deckId: string | null | undefined, settings: GameShowSessionSettings): void {
    if (!deckId || typeof window === 'undefined') return;
    const now = Date.now();
    const entries = Object.entries(readStored()).filter(([id, v]) => id !== deckId && v && typeof v.savedAt === 'number');
    entries.sort((a, b) => b[1].savedAt - a[1].savedAt);
    const next: StoredMap = { [deckId]: { settings, savedAt: now } };
    entries.slice(0, MAX_DECKS - 1).forEach(([id, v]) => {
        next[id] = v;
    });
    try {
        window.localStorage.setItem(STORAGE_KEY, JSON.stringify(next));
    } catch {
        /* storage full or blocked: the choices are just not remembered */
    }
}

/**
 * Fields to merge into the create payload. CLASSIC sends only its leaderboard choice (off by
 * default, so a classic session runs as before unless the host turns it on).
 */
export function gameShowCreateFields(settings: GameShowSessionSettings): Partial<GameShowSessionSettings> {
    if (settings.game_mode !== 'GAME_SHOW') {
        return {
            scoreboard_each_question: settings.classic_scoreboard_each_question,
            leaderboard_auto_seconds: settings.leaderboard_auto_seconds,
        };
    }
    const fields: Partial<GameShowSessionSettings> = { ...settings, game_mode: 'GAME_SHOW' };
    delete fields.classic_scoreboard_each_question;
    return fields;
}

/**
 * Seconds before Classic's overall ranking opens by itself after time's up, or null when this
 * session does not show it. Needs the host's choice (a number for leaderboard_auto_seconds,
 * so a session from before this setting stays as it was), ranks shared at the end, and a timer.
 */
export function classicRankingSeconds(session: {
    game_mode?: unknown;
    scoreboard_each_question?: unknown;
    leaderboard_auto_seconds?: unknown;
    show_results_at_last_slide?: unknown;
    default_seconds_for_question?: unknown;
} | null | undefined): number | null {
    if (!session || session.game_mode === 'GAME_SHOW') return null;
    if (session.scoreboard_each_question !== true || session.show_results_at_last_slide === false) return null;
    if (!(Number(session.default_seconds_for_question) > 0)) return null;
    return leaderboardAutoSeconds(session.leaderboard_auto_seconds);
}

/** True for a session (LiveSessionDto / learner view) in Game Show mode. */
export function isGameShowSession(session: { game_mode?: unknown } | null | undefined): boolean {
    return session?.game_mode === 'GAME_SHOW';
}

const PHASES: GamePhase[] = ['INTRO', 'OPEN', 'CLOSED', 'REVEALED', 'PODIUM'];

export function parseGamePhase(value: unknown): GamePhase | null {
    return PHASES.includes(value as GamePhase) ? (value as GamePhase) : null;
}

// ----------------------------------------------------------------- questions ---

export interface GameAddedQuestionLike {
    question_type?: string | null;
    text?: { content?: string | null } | null;
    options?:
        | ({ id?: string | null; option_order?: number | null; text?: { content?: string | null } | null } | null)[]
        | null;
}

/** A slide of the live session (LiveSessionDto.slides.added_slides[i]). */
export interface GameSessionSlideLike {
    id: string;
    slide_order?: number | null;
    added_question?: GameAddedQuestionLike | null;
}

const KINDS: GameQuestionKind[] = ['MCQS', 'MCQM', 'NUMERIC', 'ONE_WORD', 'LONG_ANSWER'];

/** Session slides in the order the server indexes them (slide_order). */
export function orderSessionSlides<T extends GameSessionSlideLike>(slides: T[] | null | undefined): T[] {
    if (!Array.isArray(slides)) return [];
    return [...slides].sort((a, b) => (a.slide_order ?? 0) - (b.slide_order ?? 0));
}

/** Ids of the slides that hold a question, in deck order (the server's question numbering). */
export function questionSlideIds(orderedSlides: GameSessionSlideLike[]): string[] {
    return orderedSlides.filter((s) => !!s?.added_question).map((s) => s.id);
}

/** A session slide's added_question → the stage model. Null when the slide has no question. */
export function toGameStageQuestion(
    slide: GameSessionSlideLike | null | undefined,
    orderedSlides: GameSessionSlideLike[],
    timeLimitSeconds: number
): GameStageQuestion | null {
    const q = slide?.added_question;
    if (!slide || !q) return null;
    const ids = questionSlideIds(orderedSlides);
    const type = String(q.question_type || '').toUpperCase() as GameQuestionKind;
    const kind: GameQuestionKind = KINDS.includes(type) ? type : 'OTHER';
    // Same order as the phones: option_order ascending, options without one last (stable).
    const options = (q.options || [])
        .filter(
            (o): o is { id: string; option_order?: number | null; text?: { content?: string | null } | null } =>
                !!o && typeof o.id === 'string'
        )
        .map((o, i) => ({ o, i }))
        .sort((a, b) => {
            const x = typeof a.o.option_order === 'number' ? a.o.option_order : Number.POSITIVE_INFINITY;
            const y = typeof b.o.option_order === 'number' ? b.o.option_order : Number.POSITIVE_INFINITY;
            return x === y ? a.i - b.i : x - y;
        })
        .map(({ o }) => ({ id: o.id, html: o.text?.content || '' }));
    return {
        slideId: slide.id,
        html: q.text?.content || '',
        kind: kind === 'OTHER' && options.length > 0 ? 'MCQS' : kind,
        options,
        questionNumber: Math.max(1, ids.indexOf(slide.id) + 1),
        totalQuestions: Math.max(1, ids.length),
        timeLimitSeconds: Number.isFinite(timeLimitSeconds) && timeLimitSeconds > 0 ? timeLimitSeconds : 0,
    };
}

export function isChoiceQuestion(q: GameStageQuestion): boolean {
    return (q.kind === 'MCQS' || q.kind === 'MCQM') && q.options.length > 0;
}

export function questionKindLabel(kind: GameQuestionKind): string {
    switch (kind) {
        // Same labels as the phones.
        case 'MCQS':
            return 'Single choice';
        case 'MCQM':
            return 'Pick all that apply';
        case 'NUMERIC':
            return 'Number';
        case 'ONE_WORD':
            return 'One word';
        case 'LONG_ANSWER':
            return 'Long answer';
        default:
            return 'Question';
    }
}

// -------------------------------------------------------------- server clock ---

/**
 * Server clock offset (serverNow = Date.now() + offset). Each sample is server_time minus
 * the local receive time, which can only undershoot the true offset by the network delay,
 * so the largest sample is the best estimate. Stale samples (read long after they arrived)
 * are therefore harmless.
 */
export class ServerClock {
    private best: number | null = null;

    sample(serverTime: unknown, receivedAt: number = Date.now()): void {
        const t = Number(serverTime);
        if (!Number.isFinite(t) || t <= 0) return;
        const offset = t - receivedAt;
        if (this.best === null || offset > this.best) this.best = offset;
    }

    get offset(): number {
        return this.best ?? 0;
    }

    now(): number {
        return Date.now() + this.offset;
    }
}

// ------------------------------------------------------------------- display ---

/**
 * Name for the projector: never a full email address (the presenter payloads carry full
 * usernames; the big screen is public). "asha.k@school.org" → "asha.k".
 */
export function stageName(name: string | null | undefined): string {
    const value = (name || '').trim();
    if (!value) return 'Player';
    const at = value.indexOf('@');
    return at > 0 ? value.slice(0, at) : value;
}

export function playerDisplayName(p: { name?: string | null; username: string }): string {
    return stageName(p.name || p.username);
}

/**
 * For themes that show the question picture mid-stage: the first picture that stands on its own
 * line (pictures inside a sentence, like equations, stay in the text), its address resolved
 * (http/https or data:image only), and the question HTML without that one picture. Otherwise the
 * HTML comes back unchanged with src null.
 */
export function splitFirstImage(html: string | null | undefined): { src: string | null; html: string } {
    const source = html ?? '';
    if (!source || typeof DOMParser === 'undefined' || !/<img\b/i.test(source)) return { src: null, html: source };
    const doc = new DOMParser().parseFromString(source, 'text/html');
    const img = Array.from(doc.body.querySelectorAll('img')).find((el) => {
        const parent = el.parentElement;
        return !parent || parent === doc.body || (parent.textContent ?? '').trim() === '';
    });
    const raw = img?.getAttribute('src')?.trim();
    if (!img || !raw) return { src: null, html: source };
    let src: string | null = null;
    if (/^data:image\//i.test(raw)) {
        src = raw;
    } else {
        try {
            const url = new URL(raw, window.location.href);
            if (url.protocol === 'http:' || url.protocol === 'https:') src = url.href;
        } catch {
            src = null;
        }
    }
    if (!src) return { src: null, html: source };
    img.remove();
    return { src, html: doc.body.innerHTML };
}

/** "1.8 s" */
export function formatSeconds(ms: number): string {
    const s = Math.max(0, ms) / 1000;
    return `${s < 10 ? s.toFixed(1) : Math.round(s)} s`;
}

export function formatScore(n: number): string {
    return Math.round(n || 0).toLocaleString('en-IN');
}

export function ordinal(n: number): string {
    const rem100 = n % 100;
    if (rem100 >= 11 && rem100 <= 13) return `${n}th`;
    switch (n % 10) {
        case 1:
            return `${n}st`;
        case 2:
            return `${n}nd`;
        case 3:
            return `${n}rd`;
        default:
            return `${n}th`;
    }
}
