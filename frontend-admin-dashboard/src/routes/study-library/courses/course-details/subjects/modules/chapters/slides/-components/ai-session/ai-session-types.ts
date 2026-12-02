import { TUTOR_LANGUAGES, isTutorLanguage, type TutorLanguage } from '@/services/tutor';

/**
 * AI session slide: a DOCUMENT slide whose `document_slide.data` (draft) and
 * `published_data` (live) hold the session config as JSON, stored like Poll / Game.
 * The AI service reads the published config, builds the session plan and clamps every
 * value again, so the limits here only keep the form sensible.
 *
 * Deliberately NOT part of ACTIVITY_DOC_TYPES: that set also drives "Count as
 * engagement" and the poll / game results API, neither of which applies here.
 */
export const AI_SESSION_DOC_TYPE = 'AI_SESSION';

export function isAiSessionDocType(type: string | null | undefined): boolean {
    return type === AI_SESSION_DOC_TYPE;
}

/** English fallback name, for the save toasts that name the slide type. */
export const AI_SESSION_TYPE_NAME = 'AI session';

export const AI_SESSION_MODES = ['teach', 'quiz', 'interview', 'roleplay', 'explain'] as const;
export type AiSessionMode = (typeof AI_SESSION_MODES)[number];

export const AI_SESSION_EXPERIENCES = ['text', 'voice', 'avatar'] as const;
export type AiSessionExperience = (typeof AI_SESSION_EXPERIENCES)[number];

export interface AiSessionConfig {
    version: 1;
    mode: AiSessionMode;
    brief: string;
    material: string;
    language: TutorLanguage;
    level: string;
    experience: AiSessionExperience;
    max_minutes: number;
    /** 0 = unlimited. */
    max_attempts: number;
    scored: boolean;
    pass_mark: number;
    camera: boolean;
    /** 0 = automatic. */
    steps: number;
    /** The session's own teacher; blank = the course's tutor teacher. */
    teacher_name: string;
    /** A registered avatar id for the animated teacher; blank = chosen automatically. */
    avatar_id: string;
}

export const AI_SESSION_LIMITS = {
    briefMax: 6000,
    briefMin: 20,
    /** Material this long can stand in for a short brief. */
    materialCarriesBrief: 200,
    materialMax: 40000,
    levelMax: 200,
    minMinutes: 3,
    maxMinutes: 60,
    maxAttempts: 20,
    maxSteps: 12,
} as const;

export const AI_SESSION_MINUTE_CHOICES = [5, 10, 15, 20, 30, 45, 60] as const;
/** 0 = unlimited. */
export const AI_SESSION_ATTEMPT_CHOICES = [0, 1, 2, 3, 5] as const;

export function createDefaultAiSessionConfig(): AiSessionConfig {
    return {
        version: 1,
        mode: 'teach',
        brief: '',
        material: '',
        language: 'en',
        level: '',
        experience: 'voice',
        max_minutes: 10,
        max_attempts: 0,
        scored: false,
        pass_mark: 60,
        camera: false,
        steps: 0,
        teacher_name: '',
        avatar_id: '',
    };
}

function clampInt(value: unknown, min: number, max: number, fallback: number): number {
    const n = Number(value);
    if (!Number.isFinite(n)) return fallback;
    return Math.min(max, Math.max(min, Math.round(n)));
}

export function parseAiSessionConfig(json: string | null | undefined): AiSessionConfig {
    const d = createDefaultAiSessionConfig();
    if (!json) return d;
    try {
        const raw = JSON.parse(json) as Record<string, unknown> | null;
        if (!raw || typeof raw !== 'object') return d;
        const L = AI_SESSION_LIMITS;
        return {
            version: 1,
            mode: (AI_SESSION_MODES as readonly unknown[]).includes(raw.mode)
                ? (raw.mode as AiSessionMode)
                : d.mode,
            brief: typeof raw.brief === 'string' ? raw.brief : '',
            material: typeof raw.material === 'string' ? raw.material : '',
            language: isTutorLanguage(raw.language) ? raw.language : d.language,
            level: typeof raw.level === 'string' ? raw.level : '',
            experience: (AI_SESSION_EXPERIENCES as readonly unknown[]).includes(raw.experience)
                ? (raw.experience as AiSessionExperience)
                : d.experience,
            max_minutes: clampInt(raw.max_minutes, L.minMinutes, L.maxMinutes, d.max_minutes),
            max_attempts: clampInt(raw.max_attempts, 0, L.maxAttempts, d.max_attempts),
            scored: raw.scored === true,
            pass_mark: clampInt(raw.pass_mark, 1, 100, d.pass_mark),
            camera: raw.camera === true,
            steps: clampInt(raw.steps, 0, L.maxSteps, d.steps),
            teacher_name: typeof raw.teacher_name === 'string' ? raw.teacher_name : '',
            avatar_id: typeof raw.avatar_id === 'string' ? raw.avatar_id : '',
        };
    } catch {
        return d;
    }
}

export function serializeAiSessionConfig(config: AiSessionConfig): string {
    const L = AI_SESSION_LIMITS;
    return JSON.stringify({
        version: 1,
        mode: config.mode,
        brief: config.brief.trim().slice(0, L.briefMax),
        material: config.material.trim().slice(0, L.materialMax),
        language: config.language,
        level: config.level.trim().slice(0, L.levelMax),
        experience: config.experience,
        max_minutes: clampInt(config.max_minutes, L.minMinutes, L.maxMinutes, 10),
        max_attempts: clampInt(config.max_attempts, 0, L.maxAttempts, 0),
        scored: config.scored,
        pass_mark: clampInt(config.pass_mark, 1, 100, 60),
        camera: config.camera,
        steps: clampInt(config.steps, 0, L.maxSteps, 0),
        teacher_name: config.teacher_name.trim().slice(0, 60),
        avatar_id: config.avatar_id.trim(),
    });
}

/** What is wrong with the config, as i18n keys (slideAiSession ns); empty = ready. */
export function aiSessionProblems(config: AiSessionConfig): string[] {
    const L = AI_SESSION_LIMITS;
    const out: string[] = [];
    if (
        config.brief.trim().length < L.briefMin &&
        config.material.trim().length < L.materialCarriesBrief
    ) {
        out.push('errors.brief');
    }
    return out;
}

export interface AiSessionFees {
    live_minute?: number;
    avatar_minute?: number;
}

/**
 * Credits per learner-minute for an experience. Text has no per-minute charge; the
 * animated teacher is charged on top of the voice minute (as on the Tutor settings card).
 */
export function aiSessionMinuteRate(
    experience: AiSessionExperience,
    fees: AiSessionFees | null | undefined
): number {
    if (experience === 'text') return 0;
    const live = fees?.live_minute ?? 0;
    return experience === 'avatar' ? live + (fees?.avatar_minute ?? 0) : live;
}

export interface AiSessionEstimate {
    /** null = no per-minute charge (text) or the rates are not loaded. */
    credits: number | null;
    /** Whether the figure covers one attempt (attempts are unlimited) or every attempt. */
    per: 'attempt' | 'learner';
}

export function aiSessionCreditEstimate(
    config: Pick<AiSessionConfig, 'experience' | 'max_minutes' | 'max_attempts'>,
    fees: AiSessionFees | null | undefined
): AiSessionEstimate {
    const per = config.max_attempts > 0 ? 'learner' : 'attempt';
    const rate = aiSessionMinuteRate(config.experience, fees);
    if (config.experience === 'text' || !fees || rate <= 0) return { credits: null, per };
    const attempts = config.max_attempts > 0 ? config.max_attempts : 1;
    return { credits: config.max_minutes * rate * attempts, per };
}

/** Credits as a short number: whole when whole, else one decimal. */
export function formatCredits(n: number): string {
    return Number.isInteger(n) ? String(n) : n.toFixed(1);
}

export { TUTOR_LANGUAGES };
