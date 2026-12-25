import {
    newFlashcardsDeck,
    parseFlashcardsPayload,
    serializeFlashcardsPayload,
    type FlashcardsDeck,
} from '@/routes/engagement/-components/flashcards/flashcards-schema';

/**
 * Flashcards, Poll, Game and Simulation slides: DOCUMENT slides whose `document_slide.data` (draft)
 * and `published_data` (live) hold JSON, like Discussion and Spreadsheet. Drafts,
 * publish, copy, move and drip need nothing new.
 *
 * - FLASHCARDS: the same `flashcards/v1` payload a daily-engagement Flashcards task uses,
 *   so a deck moves between a course and a daily task unchanged.
 * - POLL: `{question, options: [{id, text}], settings: {results, allowChange}}`. The
 *   server (SlideActivityService) records votes and enforces the settings.
 * - GAME: `{html, maxScore, instructions}`. The page reports
 *   `vacademy:complete {score, maxScore}`; the server clamps to maxScore and keeps the best.
 * - SIMULATION: a manifest that points at an uploaded page, with how it is used and who
 *   signed it off. The server checks it and stores its own copy on every save.
 */
export const FLASHCARDS_DOC_TYPE = 'FLASHCARDS';
export const POLL_DOC_TYPE = 'POLL';
export const GAME_DOC_TYPE = 'GAME';
export const SIMULATION_DOC_TYPE = 'SIMULATION';

export const ACTIVITY_DOC_TYPES: ReadonlySet<string> = new Set([
    FLASHCARDS_DOC_TYPE,
    POLL_DOC_TYPE,
    GAME_DOC_TYPE,
    SIMULATION_DOC_TYPE,
]);

export function isActivityDocType(type: string | null | undefined): boolean {
    return !!type && ACTIVITY_DOC_TYPES.has(type);
}

/** English fallback name, for the save toasts that name the slide type. */
export function activityTypeName(type: string): string {
    if (type === FLASHCARDS_DOC_TYPE) return 'Flashcards';
    if (type === POLL_DOC_TYPE) return 'Poll';
    if (type === SIMULATION_DOC_TYPE) return 'Simulation';
    return 'Game';
}

// ── flashcards ───────────────────────────────────────────────────────────────

export function parseFlashcardsSlideData(json: string | null | undefined): FlashcardsDeck {
    return parseFlashcardsPayload(json) ?? newFlashcardsDeck();
}

export function serializeFlashcardsSlideData(deck: FlashcardsDeck): string {
    return serializeFlashcardsPayload(deck);
}

export function createDefaultFlashcardsDataJson(): string {
    return serializeFlashcardsSlideData(newFlashcardsDeck());
}

// ── poll ─────────────────────────────────────────────────────────────────────

export type PollResultsVisibility = 'AFTER_VOTE' | 'ALWAYS' | 'TEACHER_ONLY';

export interface PollOption {
    id: string;
    text: string;
}

export interface PollSlideData {
    question: string;
    options: PollOption[];
    settings: { results: PollResultsVisibility; allowChange: boolean };
}

export const POLL_LIMITS = {
    minOptions: 2,
    maxOptions: 8,
    questionMax: 500,
    optionMax: 200,
} as const;

const RESULTS: PollResultsVisibility[] = ['AFTER_VOTE', 'ALWAYS', 'TEACHER_ONLY'];

export function newPollOptionId(taken: Iterable<string>): string {
    const used = new Set(taken);
    for (let i = 0; i < 26; i++) {
        const id = String.fromCharCode(97 + i);
        if (!used.has(id)) return id;
    }
    let n = 1;
    while (used.has(`o${n}`)) n++;
    return `o${n}`;
}

export function createDefaultPollData(): PollSlideData {
    return {
        question: '',
        options: [
            { id: 'a', text: '' },
            { id: 'b', text: '' },
        ],
        settings: { results: 'AFTER_VOTE', allowChange: false },
    };
}

export function parsePollData(json: string | null | undefined): PollSlideData {
    const d = createDefaultPollData();
    if (!json) return d;
    try {
        const raw = JSON.parse(json) as Partial<PollSlideData> | null;
        if (!raw || typeof raw !== 'object') return d;
        const options: PollOption[] = [];
        const seen = new Set<string>();
        for (const o of Array.isArray(raw.options) ? raw.options : []) {
            if (!o || typeof o.id !== 'string' || !o.id || seen.has(o.id)) continue;
            seen.add(o.id);
            options.push({ id: o.id, text: typeof o.text === 'string' ? o.text : '' });
        }
        const results = RESULTS.includes(raw.settings?.results as PollResultsVisibility)
            ? (raw.settings!.results as PollResultsVisibility)
            : d.settings.results;
        return {
            question: typeof raw.question === 'string' ? raw.question : '',
            options: options.length > 0 ? options : d.options,
            settings: { results, allowChange: raw.settings?.allowChange === true },
        };
    } catch {
        return d;
    }
}

export function serializePollData(data: PollSlideData): string {
    return JSON.stringify({
        question: data.question.trim().slice(0, POLL_LIMITS.questionMax),
        options: data.options.map((o) => ({
            id: o.id,
            text: o.text.slice(0, POLL_LIMITS.optionMax),
        })),
        settings: data.settings,
    });
}

/** What is wrong with the poll, as i18n keys (slideActivity ns); empty = ready to publish. */
export function pollProblems(data: PollSlideData): string[] {
    const out: string[] = [];
    if (!data.question.trim()) out.push('poll.errors.question');
    const filled = data.options.filter((o) => o.text.trim());
    if (filled.length < POLL_LIMITS.minOptions) out.push('poll.errors.options');
    const texts = filled.map((o) => o.text.trim().toLowerCase());
    if (new Set(texts).size !== texts.length) out.push('poll.errors.duplicate');
    return out;
}

// ── game ─────────────────────────────────────────────────────────────────────

export interface GameSlideData {
    html: string;
    /** The top score the page can report; the server caps scores at it. Null = none named. */
    maxScore: number | null;
    instructions: string;
}

export const GAME_LIMITS = {
    maxBytes: 2 * 1024 * 1024,
    maxScore: 1000,
    instructionsMax: 500,
} as const;

export function createDefaultGameData(): GameSlideData {
    return { html: '', maxScore: null, instructions: '' };
}

export function parseGameData(json: string | null | undefined): GameSlideData {
    const d = createDefaultGameData();
    if (!json) return d;
    try {
        const raw = JSON.parse(json) as Partial<GameSlideData> | null;
        if (!raw || typeof raw !== 'object') return d;
        const max = Number(raw.maxScore);
        return {
            html: typeof raw.html === 'string' ? raw.html : '',
            maxScore:
                Number.isFinite(max) && max > 0
                    ? Math.min(GAME_LIMITS.maxScore, Math.round(max))
                    : null,
            instructions: typeof raw.instructions === 'string' ? raw.instructions : '',
        };
    } catch {
        return d;
    }
}

export function serializeGameData(data: GameSlideData): string {
    return JSON.stringify({
        html: data.html,
        maxScore: data.maxScore,
        instructions: data.instructions.trim().slice(0, GAME_LIMITS.instructionsMax),
    });
}

/** Whether the page reports a result (the platform can only score pages that do). */
export function gameReportsScore(html: string): boolean {
    return html.includes('vacademy:complete');
}

// ── simulation ───────────────────────────────────────────────────────────────

export type SimulationMode = 'PRACTICE' | 'ASSESSMENT';

/** The uploaded page. It has no address here: `getPublicUrl(file_id)` gives one when needed. */
export interface SimulationPackage {
    file_id: string;
    file_name: string;
    bytes: number;
    version: string;
    reports_steps: boolean;
    uploaded_at: string;
}

/** One story, case or level inside the page. */
export interface SimulationPart {
    id: string;
    label: string;
}

export interface SimulationReview {
    name: string;
    role: string;
    /** YYYY-MM-DD, or empty. */
    reviewed_on: string;
    show_to_learners: boolean;
    // Written by the server when a sign-off is recorded; what the app sends for these is ignored.
    file_id: string;
    version: string;
    recorded_by: string;
    recorded_by_name: string;
    recorded_at: string;
}

export interface SimulationManifest {
    package: SimulationPackage | null;
    name: string;
    summary: string;
    minutes: number | null;
    parts: SimulationPart[];
    blocks: string[];
    mode: SimulationMode;
    /** 0 = no limit. Applies in assessment mode only. */
    max_attempts: number;
    review: SimulationReview;
}

export const SIMULATION_LIMITS = {
    maxBytes: 20 * 1024 * 1024,
    /** Above this a phone needs a while to open the page. */
    slowBytes: 5 * 1024 * 1024,
    maxAttempts: 20,
    parts: 50,
    partIdMax: 80,
    partLabelMax: 200,
    nameMax: 120,
    summaryMax: 600,
    minutesMax: 600,
    fileNameMax: 200,
    versionMax: 40,
    reviewNameMax: 120,
    reviewRoleMax: 160,
} as const;

const SIMULATION_BLOCKS = ['look', 'say', 'decide', 'point', 'amount', 'step', 'control'];

/**
 * A media-service file id. Checked before it is resolved: getPublicUrl hands back anything
 * that starts with "http" unchanged, so an address typed in place of an id would be opened.
 */
const SIMULATION_FILE_ID = /^[A-Za-z0-9-]{8,80}$/;
const DAY = /^\d{4}-\d{2}-\d{2}$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHARS = /[\u0000-\u001f\u007f]/;

export function isSimulationFileId(value: unknown): value is string {
    return typeof value === 'string' && SIMULATION_FILE_ID.test(value);
}

type Raw = Record<string, unknown>;

const asObject = (v: unknown): Raw =>
    v && typeof v === 'object' && !Array.isArray(v) ? (v as Raw) : {};

const asText = (v: unknown, max: number): string => (typeof v === 'string' ? v.slice(0, max) : '');

/**
 * One line of text the server will store: line breaks, control characters and runs of spaces
 * become one space, and a cut never leaves half of a two-unit character (an emoji) behind.
 * The server refuses such text outright, and a page's own description may carry it.
 */
const asLine = (v: unknown, max: number): string =>
    typeof v === 'string'
        ? v
              // eslint-disable-next-line no-control-regex
              .replace(/[\u0000-\u001f\u007f-\u009f]/g, ' ')
              .replace(/[\ud800-\udbff][\udc00-\udfff]|[\ud800-\udfff]/g, (m) =>
                  m.length === 2 ? m : ''
              )
              .replace(/\s+/g, ' ')
              .trim()
              .slice(0, max)
              .replace(/[\ud800-\udbff]$/, '')
              .trim()
        : '';

const asMinutes = (v: unknown): number | null => {
    const n = typeof v === 'number' ? Math.round(v) : NaN;
    return n >= 1 && n <= SIMULATION_LIMITS.minutesMax ? n : null;
};

const asVersion = (v: unknown): string => {
    const raw = typeof v === 'number' ? String(v) : typeof v === 'string' ? v.trim() : '';
    return raw.replace(/[^A-Za-z0-9._-]+/g, '-').slice(0, SIMULATION_LIMITS.versionMax) || '1';
};

function asParts(v: unknown): SimulationPart[] {
    const out: SimulationPart[] = [];
    const seen = new Set<string>();
    for (const item of Array.isArray(v) ? v : []) {
        const raw = asObject(item);
        const id = typeof raw.id === 'string' ? raw.id.trim() : '';
        // An id is matched against what the page reports, so it is taken whole or not at all.
        if (!id || id.length > SIMULATION_LIMITS.partIdMax || CONTROL_CHARS.test(id)) continue;
        if (seen.has(id)) continue;
        seen.add(id);
        out.push({ id, label: asLine(raw.label, SIMULATION_LIMITS.partLabelMax) });
        if (out.length === SIMULATION_LIMITS.parts) break;
    }
    return out;
}

const asBlocks = (v: unknown): string[] =>
    Array.isArray(v) ? SIMULATION_BLOCKS.filter((b) => v.includes(b)) : [];

const NO_RECORD = {
    file_id: '',
    version: '',
    recorded_by: '',
    recorded_by_name: '',
    recorded_at: '',
} as const;

export function createDefaultSimulation(): SimulationManifest {
    return {
        package: null,
        name: '',
        summary: '',
        minutes: null,
        parts: [],
        blocks: [],
        mode: 'PRACTICE',
        max_attempts: 0,
        review: { name: '', role: '', reviewed_on: '', show_to_learners: false, ...NO_RECORD },
    };
}

/** Never throws: text that is not a manifest (an old page put back from history) reads as empty. */
export function parseSimulation(json: string | null | undefined): SimulationManifest {
    let parsed: unknown = null;
    try {
        parsed = json ? JSON.parse(json) : null;
    } catch {
        parsed = null;
    }
    const raw = asObject(parsed);
    const pkg = asObject(raw.package);
    const review = asObject(raw.review);
    const bytes = Number(pkg.bytes);
    const attempts = Number(raw.max_attempts);
    const day = asText(review.reviewed_on, 10);
    return {
        package: isSimulationFileId(pkg.file_id)
            ? {
                  file_id: pkg.file_id,
                  file_name: asLine(pkg.file_name, SIMULATION_LIMITS.fileNameMax),
                  bytes: Number.isFinite(bytes) && bytes > 0 ? Math.round(bytes) : 0,
                  version: asVersion(pkg.version),
                  reports_steps: pkg.reports_steps === true,
                  uploaded_at: asText(pkg.uploaded_at, 40),
              }
            : null,
        name: asLine(raw.name, SIMULATION_LIMITS.nameMax),
        summary: asLine(raw.summary, SIMULATION_LIMITS.summaryMax),
        minutes: asMinutes(raw.minutes),
        parts: asParts(raw.parts),
        blocks: asBlocks(raw.blocks),
        mode: raw.mode === 'ASSESSMENT' ? 'ASSESSMENT' : 'PRACTICE',
        max_attempts: Number.isFinite(attempts)
            ? Math.min(SIMULATION_LIMITS.maxAttempts, Math.max(0, Math.round(attempts)))
            : 0,
        review: {
            // Not trimmed: this is also what the open form holds while someone types.
            name: asText(review.name, SIMULATION_LIMITS.reviewNameMax),
            role: asText(review.role, SIMULATION_LIMITS.reviewRoleMax),
            reviewed_on: DAY.test(day) ? day : '',
            show_to_learners: review.show_to_learners === true,
            file_id: asText(review.file_id, 80),
            version: asText(review.version, SIMULATION_LIMITS.versionMax),
            recorded_by: asText(review.recorded_by, 255),
            recorded_by_name: asText(review.recorded_by_name, 255),
            recorded_at: asText(review.recorded_at, 40),
        },
    };
}

/**
 * @param confirm record the sign-off with this save. The server stamps who, when and which
 *                file, and does not keep the flag.
 */
export function serializeSimulation(
    m: SimulationManifest,
    { confirm = false }: { confirm?: boolean } = {}
): string {
    return JSON.stringify({
        format: 1,
        ...(m.package ? { package: m.package } : {}),
        name: m.name,
        summary: m.summary,
        ...(m.minutes ? { minutes: m.minutes } : {}),
        parts: m.parts,
        blocks: m.blocks,
        mode: m.mode,
        max_attempts: m.max_attempts,
        review: {
            ...m.review,
            name: asLine(m.review.name, SIMULATION_LIMITS.reviewNameMax),
            role: asLine(m.review.role, SIMULATION_LIMITS.reviewRoleMax),
            ...(confirm ? { confirm: true } : {}),
        },
    });
}

/**
 * The part of a stored manifest a person edits, as one comparable text. The server stores
 * its own copy of what was sent, so the two are the same edit although the text differs.
 */
export function simulationEditKey(json: string): string {
    const m = parseSimulation(json);
    return serializeSimulation({ ...m, review: { ...m.review, ...NO_RECORD } });
}

/**
 * The edited manifest with the sign-off record the server holds. The record goes with the
 * name, role and date it was made for: change one of them and it no longer applies.
 */
export function withStoredRecord(
    edited: SimulationManifest,
    stored: SimulationManifest
): SimulationManifest {
    const a = edited.review;
    const b = stored.review;
    const same =
        asLine(a.name, SIMULATION_LIMITS.reviewNameMax) ===
            asLine(b.name, SIMULATION_LIMITS.reviewNameMax) &&
        asLine(a.role, SIMULATION_LIMITS.reviewRoleMax) ===
            asLine(b.role, SIMULATION_LIMITS.reviewRoleMax) &&
        a.reviewed_on === b.reviewed_on;
    const record = same
        ? {
              file_id: b.file_id,
              version: b.version,
              recorded_by: b.recorded_by,
              recorded_by_name: b.recorded_by_name,
              recorded_at: b.recorded_at,
          }
        : NO_RECORD;
    return { ...edited, review: { ...a, ...record } };
}

/** A sign-off holds only for the exact file it was recorded against. */
export function reviewIsValid(m: SimulationManifest): boolean {
    return m.review.name.trim() !== '' && !!m.package && m.review.file_id === m.package.file_id;
}

/** What the sign-off line says: recorded, recorded for an earlier package, or not recorded. */
export function simulationReviewState(m: SimulationManifest): 'RECORDED' | 'STALE' | 'NONE' {
    if (reviewIsValid(m)) return 'RECORDED';
    return m.review.name.trim() && m.review.file_id ? 'STALE' : 'NONE';
}

/** What to look at before publishing, as i18n keys (slideActivity ns). */
export function simulationProblems(m: SimulationManifest): string[] {
    if (!m.package) return ['simulation.problems.package'];
    return m.package.reports_steps ? [] : ['simulation.problems.noSteps'];
}

export interface PackageDescriptor {
    /** `none`: the page has no description block. `bad`: it has one that cannot be read. */
    found: 'ok' | 'none' | 'bad';
    name: string;
    version: string;
    summary: string;
    minutes: number | null;
    parts: SimulationPart[];
    /** Listed parts that could not be used (no id, a repeated id, or too many). */
    skippedParts: number;
    blocks: string[];
}

/** The description a page carries about itself (`<script id="vacademy-simulation">`). */
export function readPackageDescriptor(htmlText: string): PackageDescriptor {
    const block =
        /<script\b[^>]*\bid\s*=\s*["']?vacademy-simulation["']?(?=[\s>])[^>]*>([\s\S]*?)<\/script\s*>/i.exec(
            htmlText
        );
    let raw: Raw = {};
    if (block) {
        try {
            raw = asObject(JSON.parse(block[1] ?? ''));
        } catch {
            raw = {};
        }
    }
    const ok = raw.format === 1;
    if (!ok) raw = {};
    const parts = asParts(raw.parts);
    return {
        found: ok ? 'ok' : block ? 'bad' : 'none',
        name: asLine(raw.name, SIMULATION_LIMITS.nameMax),
        version: asVersion(raw.version),
        summary: asLine(raw.summary, SIMULATION_LIMITS.summaryMax),
        minutes: asMinutes(raw.minutes),
        parts,
        skippedParts: Array.isArray(raw.parts) ? raw.parts.length - parts.length : 0,
        blocks: asBlocks(raw.blocks),
    };
}

/**
 * Whether the page reports what the learner does. `vacademy:sim:hello` alone does not count:
 * a page may ask for its settings and never report a step.
 */
export function pageReportsSteps(htmlText: string): boolean {
    return /vacademy:sim(?![\w:-])/.test(htmlText);
}

/** Whether the page names its text encoding where browsers look for it (the first 1,024 bytes). */
export function hasCharset(htmlText: string): boolean {
    return /<meta\b[^>]*\bcharset\s*=/i.test(htmlText.slice(0, 1024));
}

/** The manifest with a newly uploaded page in it. How it is used and the sign-off form stay. */
export function withPackage(
    m: SimulationManifest,
    descriptor: PackageDescriptor,
    file: { file_id: string; file_name: string; bytes: number; reports_steps: boolean },
    uploadedAt: string
): SimulationManifest {
    return {
        ...m,
        package: {
            ...file,
            file_name: asLine(file.file_name, SIMULATION_LIMITS.fileNameMax),
            version: descriptor.version,
            uploaded_at: uploadedAt,
        },
        name:
            descriptor.name ||
            asLine(file.file_name.replace(/\.html?$/i, ''), SIMULATION_LIMITS.nameMax),
        summary: descriptor.summary,
        minutes: descriptor.minutes,
        parts: descriptor.parts,
        blocks: descriptor.blocks,
    };
}

export const SIMULATION_FRAME_NAME = 'vacademy-simulation';

/** What a staff preview tells the page: the chosen mode, no limits, nothing counted. */
export function simulationPreviewConfig(m: SimulationManifest) {
    return {
        type: 'vacademy:sim:config',
        format: 1,
        preview: true,
        mode: m.mode,
        parts: m.parts.length
            ? Object.fromEntries(m.parts.map((p) => [p.id, { left: null }]))
            : null,
        left: null,
    };
}

/** The steps in one page message that the recorder would keep, each as attempt + number. */
export function reportedStepKeys(message: unknown): string[] {
    const raw = asObject(message);
    if (raw.type !== 'vacademy:sim' || !Array.isArray(raw.events)) return [];
    const attempt = raw.attempt;
    if (typeof attempt !== 'string' || !/^[A-Za-z0-9_-]{8,64}$/.test(attempt)) return [];
    const out: string[] = [];
    for (const item of raw.events) {
        const e = asObject(item);
        const n = typeof e.n === 'number' ? Math.round(e.n) : NaN;
        if (n >= 1 && n <= 100_000 && typeof e.action === 'string' && e.action.trim())
            out.push(`${attempt}:${n}`);
    }
    return out;
}

/** The server's own words when it refuses a save (400); null for any other failure. */
export function refusalMessage(error: unknown): string | null {
    const response = asObject(asObject(error).response);
    if (response.status !== 400) return null;
    const body = asObject(response.data);
    const text = body.ex || body.message;
    return typeof text === 'string' && text ? text : null;
}

/**
 * Slides a teacher may mark "Count as engagement": learners earn points once for
 * finishing them. Mirrors SlideEngagementService.isEligible on the server.
 */
export function isEngagementEligibleSlide(
    sourceType: string | null | undefined,
    documentType: string | null | undefined
): boolean {
    if (sourceType === 'QUESTION' || sourceType === 'QUIZ') return true;
    return (
        sourceType === 'DOCUMENT' &&
        (documentType === 'HTML' || (!!documentType && ACTIVITY_DOC_TYPES.has(documentType)))
    );
}
