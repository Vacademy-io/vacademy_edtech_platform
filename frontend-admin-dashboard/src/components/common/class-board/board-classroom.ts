/**
 * Small classroom helpers of the board: the timer and stopwatch, the random
 * picker, "new blank space", stacking order and sticky notes. Pure — see the
 * tests. None of the timer / picker state is ever written into the scene.
 */

/* ── Timer and stopwatch ───────────────────────────────────────────────── */

/** mm:ss, or h:mm:ss from an hour up. Never negative. */
export function formatClock(totalSeconds: number): string {
    const whole = Math.max(0, Math.floor(isFinite(totalSeconds) ? totalSeconds : 0));
    const hours = Math.floor(whole / 3600);
    const minutes = Math.floor((whole % 3600) / 60);
    const seconds = whole % 60;
    const two = (n: number) => (n < 10 ? `0${n}` : String(n));
    return hours > 0
        ? `${hours}:${two(minutes)}:${two(seconds)}`
        : `${two(minutes)}:${two(seconds)}`;
}

export interface ClockState {
    /** Seconds counted while it was running before the last start. */
    banked: number;
    /** When it was last started (ms), or null while paused. */
    startedAt: number | null;
}

export const CLOCK_IDLE: ClockState = { banked: 0, startedAt: null };

/** Seconds run so far. */
export function clockElapsed(state: ClockState, now: number): number {
    const live = state.startedAt === null ? 0 : Math.max(0, (now - state.startedAt) / 1000);
    return state.banked + live;
}

export function clockStart(state: ClockState, now: number): ClockState {
    return state.startedAt === null ? { banked: state.banked, startedAt: now } : state;
}

export function clockPause(state: ClockState, now: number): ClockState {
    return state.startedAt === null ? state : { banked: clockElapsed(state, now), startedAt: null };
}

/** What a countdown of `total` seconds shows: whole seconds left, rounded up, and whether it is over. */
export function countdownLeft(
    total: number,
    state: ClockState,
    now: number
): { left: number; done: boolean } {
    const left = Math.max(0, total - clockElapsed(state, now));
    return { left: Math.max(0, Math.ceil(left - 1e-6)), done: total > 0 && left <= 0 };
}

export const TIMER_PRESETS_SECONDS: readonly number[] = [30, 60, 120, 300, 600];
export const TIMER_MAX_SECONDS = 3 * 3600;

/** The length of a countdown from typed minutes and seconds, kept in range. */
export function timerSeconds(minutes: number, seconds: number): number {
    const m = isFinite(minutes) && minutes > 0 ? Math.floor(minutes) : 0;
    const s = isFinite(seconds) && seconds > 0 ? Math.floor(seconds) : 0;
    return Math.min(TIMER_MAX_SECONDS, m * 60 + s);
}

/* ── Random picker ─────────────────────────────────────────────────────── */

/** Names as typed (one per line, or separated by commas), trimmed, without blanks or repeats. */
export function parseNames(text: string | null | undefined): string[] {
    const seen: Record<string, true> = {};
    const names: string[] = [];
    (text || '').split(/[\n,;]+/).forEach((part) => {
        const name = part.trim().replace(/\s+/g, ' ');
        const key = name.toLowerCase();
        if (!name || seen[key]) return;
        seen[key] = true;
        names.push(name);
    });
    return names;
}

export interface PickResult {
    name: string | null;
    /** Names already picked in this round (including this one). */
    picked: string[];
    /** True when this pick started a new round (everyone had been picked). */
    restarted: boolean;
}

/**
 * One random name. With `noRepeats`, nobody is picked twice until everyone has
 * been; then a new round starts (never opening with the name just picked,
 * when there is a choice). `random` returns a number in [0, 1).
 */
export function pickName(
    names: readonly string[],
    picked: readonly string[],
    noRepeats: boolean,
    random: () => number
): PickResult {
    if (names.length === 0) return { name: null, picked: [], restarted: false };
    const choose = (pool: readonly string[]) =>
        pool[Math.min(pool.length - 1, Math.floor(random() * pool.length))] as string;
    if (!noRepeats) {
        return { name: choose(names), picked: [], restarted: false };
    }
    const known = picked.filter((name) => names.indexOf(name) >= 0);
    let pool = names.filter((name) => known.indexOf(name) < 0);
    let restarted = false;
    let round = known;
    if (pool.length === 0) {
        restarted = true;
        round = [];
        const last = known[known.length - 1];
        pool = names.length > 1 ? names.filter((name) => name !== last) : names.slice();
    }
    const name = choose(pool);
    return { name, picked: round.concat(name), restarted };
}

/* ── Space and order on the board ──────────────────────────────────────── */

interface Boxed {
    id: string;
    isDeleted?: boolean;
    x?: number;
    y?: number;
    width?: number;
    height?: number;
}

function num(value: unknown): number {
    return typeof value === 'number' && isFinite(value) ? value : 0;
}

/** The box around everything on the board, or null when it is empty. */
export function contentBounds(
    elements: readonly Boxed[]
): { x: number; y: number; width: number; height: number } | null {
    let minX = Infinity;
    let minY = Infinity;
    let maxX = -Infinity;
    let maxY = -Infinity;
    elements.forEach((element) => {
        if (!element || element.isDeleted) return;
        const x = num(element.x);
        const y = num(element.y);
        const w = num(element.width);
        const h = num(element.height);
        minX = Math.min(minX, x, x + w);
        minY = Math.min(minY, y, y + h);
        maxX = Math.max(maxX, x, x + w);
        maxY = Math.max(maxY, y, y + h);
    });
    if (!isFinite(minX) || !isFinite(minY)) return null;
    return { x: minX, y: minY, width: maxX - minX, height: maxY - minY };
}

/** Room left between the content and the new blank space (screen pixels). */
export const BLANK_SPACE_GAP = 160;

/**
 * Where to scroll for a clean sheet: the first empty area to the right of
 * everything, level with the top of the content. Null when the board is empty
 * (it is all blank space already). The zoom is kept.
 */
export function blankSpaceScroll(
    elements: readonly Boxed[],
    zoom: number
): { scrollX: number; scrollY: number } | null {
    const bounds = contentBounds(elements);
    if (!bounds) return null;
    const z = zoom > 0 && isFinite(zoom) ? zoom : 1;
    const gap = BLANK_SPACE_GAP / z;
    // Scene x that should sit at the left edge of the screen: screenX = (sceneX + scrollX) * zoom.
    const left = bounds.x + bounds.width + gap;
    const top = bounds.y - gap / 2;
    return { scrollX: -left, scrollY: -top };
}

interface Stacked {
    id: string;
    type?: string;
    frameId?: string | null;
}

/** Placed content that belongs to the bottom layer (one inside a section stays with its section). */
function isLowLayer(element: Stacked): boolean {
    return !!element && element.type === 'embeddable' && !element.frameId;
}

/**
 * Placed content is shown under the ink whatever the stack says, so in the
 * stack it always sits at the bottom too: a shape "behind" a placed item could
 * no longer be picked, and would be hidden wherever the board is turned into a
 * picture. Keeps the order inside each layer. Returns the same array when
 * nothing moves.
 */
export function keepEmbedsLow<T extends Stacked>(elements: readonly T[]): readonly T[] {
    let seenOther = false;
    let ordered = true;
    for (const element of elements) {
        if (isLowLayer(element)) {
            if (seenOther) {
                ordered = false;
                break;
            }
        } else seenOther = true;
    }
    if (ordered) return elements;
    return elements.filter(isLowLayer).concat(elements.filter((element) => !isLowLayer(element)));
}

/**
 * The elements with the chosen ones moved to the top or the bottom of their
 * layer, keeping their order among themselves: "send to back" stops just above
 * the placed content, and placed content brought "to front" stays under the
 * ink (see keepEmbedsLow). Returns the same array when nothing moves.
 */
export function restack<T extends Stacked>(
    elements: readonly T[],
    ids: readonly string[],
    where: 'front' | 'back'
): readonly T[] {
    if (ids.length === 0) return elements;
    const chosen: Record<string, true> = {};
    ids.forEach((id) => (chosen[id] = true));
    const moved = elements.filter((element) => chosen[element.id]);
    if (moved.length === 0) return elements;
    const rest = elements.filter((element) => !chosen[element.id]);
    const next = keepEmbedsLow(where === 'front' ? rest.concat(moved) : moved.concat(rest));
    return next.every((element, i) => element === elements[i]) ? elements : next;
}

/* ── Sticky notes ──────────────────────────────────────────────────────── */

export type NoteColourKey = 'yellow' | 'pink' | 'blue' | 'green';

/** Paper and edge of a note. Canvas content, not app styling. */
export const NOTE_COLOURS: ReadonlyArray<{ key: NoteColourKey; fill: string; edge: string }> = [
    { key: 'yellow', fill: '#ffec99', edge: '#f08c00' }, // design-lint-ignore: canvas note colour
    { key: 'pink', fill: '#fcc2d7', edge: '#c2255c' }, // design-lint-ignore: canvas note colour
    { key: 'blue', fill: '#a5d8ff', edge: '#1971c2' }, // design-lint-ignore: canvas note colour
    { key: 'green', fill: '#b2f2bb', edge: '#2f9e44' }, // design-lint-ignore: canvas note colour
];

export const NOTE_SIZE = 220;

/** A note's square, centred on a point and sized to read well at the current zoom. */
export function noteRect(
    centre: { x: number; y: number },
    zoom: number
): { x: number; y: number; width: number; height: number } {
    const z = zoom > 0 && isFinite(zoom) ? zoom : 1;
    const size = Math.round(NOTE_SIZE / Math.min(1, Math.max(0.25, z)));
    return {
        x: Math.round(centre.x - size / 2),
        y: Math.round(centre.y - size / 2),
        width: size,
        height: size,
    };
}

/* ── Pictures ──────────────────────────────────────────────────────────── */

/** Long side of an inserted picture, in pixels: enough for a board, small enough to keep saving. */
export const PICTURE_MAX_SIDE = 1600;

/** Pixel size to store a `width` × `height` picture at (never enlarged). */
export function pictureStoreSize(
    width: number,
    height: number,
    maxSide: number = PICTURE_MAX_SIDE
): { width: number; height: number } {
    const w = width > 0 && isFinite(width) ? width : 1;
    const h = height > 0 && isFinite(height) ? height : 1;
    const scale = Math.min(1, maxSide / Math.max(w, h));
    return {
        width: Math.max(1, Math.round(w * scale)),
        height: Math.max(1, Math.round(h * scale)),
    };
}

/** Where a picture lands: centred on a point, at most a share of what is on screen. */
export function pictureRect(
    picture: { width: number; height: number },
    viewport: { width: number; height: number },
    centre: { x: number; y: number },
    zoom: number
): { x: number; y: number; width: number; height: number } {
    const z = zoom > 0 && isFinite(zoom) ? zoom : 1;
    const maxWidth = (viewport.width * 0.6) / z;
    const maxHeight = (viewport.height * 0.6) / z;
    const scale = Math.min(1, maxWidth / picture.width, maxHeight / picture.height);
    const width = Math.max(1, Math.round(picture.width * scale));
    const height = Math.max(1, Math.round(picture.height * scale));
    return {
        x: Math.round(centre.x - width / 2),
        y: Math.round(centre.y - height / 2),
        width,
        height,
    };
}

/** Ink of the words on a note. Canvas content. */
export const NOTE_TEXT_COLOUR = '#1e1e1e'; // design-lint-ignore: canvas note colour
export const NOTE_FONT_SIZE = 20;
