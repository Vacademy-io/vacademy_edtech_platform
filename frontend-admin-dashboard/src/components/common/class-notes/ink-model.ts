/**
 * Class-notes ink — the pure half (no DOM, no React, no app imports).
 *
 * Stroke format (`strokes_json`, a JSON string, shared with the learner app):
 *   {"v":1,"strokes":[{"t":"pen"|"hl","c":"#rrggbb","w":0.004,"p":[x0,y0,x1,y1,...]}]}
 * Coordinates are fractions (0..1) of the SLIDE rect — the letterboxed image
 * box, not the stage — rounded to 4 decimals. `w` is a fraction of the slide
 * rect's WIDTH. "hl" is a highlighter, drawn at 35% opacity. Ink is keyed per
 * deck slide (0-based), not per build step.
 *
 * This folder is meant to be reused by the classroom panel bundle (Chrome 66):
 * keep it free of app imports and of runtime APIs newer than that.
 */

export type InkStrokeType = 'pen' | 'hl';
/** `pointer` = drawing off (taps and swipes go to the slide). */
export type InkTool = 'pointer' | 'pen' | 'hl' | 'eraser';

export interface InkStroke {
    t: InkStrokeType;
    /** "#rrggbb" */
    c: string;
    /** Line width as a fraction of the slide rect's width. */
    w: number;
    /** Flat [x0, y0, x1, y1, ...] in slide-rect fractions. Even length, at least 2. */
    p: number[];
}

export const INK_FORMAT_VERSION = 1;
export const INK_HIGHLIGHTER_OPACITY = 0.35;
export const INK_PEN_WIDTH = 0.004;
export const INK_HIGHLIGHTER_WIDTH = 0.022;
/** Eraser reach, as a fraction of the slide rect's width. */
export const INK_ERASER_RADIUS = 0.015;
/** Points closer than this (fraction of the slide) to the last one are skipped. */
export const INK_MIN_POINT_DISTANCE = 0.0015;
/** A stroke wider than this is treated as bad data. */
export const INK_MAX_WIDTH = 0.2;
/** The server rejects ink bodies over 512 KB; stay under it with room for the envelope. */
export const INK_MAX_JSON_LENGTH = 480 * 1024;

/** Pen colours (black, red, blue, green, yellow, white). Canvas ink data, not UI chrome. */
export const INK_COLORS: string[] = [
    '#111827', // design-lint-ignore: canvas ink data, not a UI colour
    '#dc2626', // design-lint-ignore: canvas ink data, not a UI colour
    '#2563eb', // design-lint-ignore: canvas ink data, not a UI colour
    '#16a34a', // design-lint-ignore: canvas ink data, not a UI colour
    '#facc15', // design-lint-ignore: canvas ink data, not a UI colour
    '#ffffff', // design-lint-ignore: canvas ink data, not a UI colour
];
/** Default highlighter colour (yellow reads well over most slides). */
export const INK_DEFAULT_HIGHLIGHT_COLOR = '#facc15'; // design-lint-ignore: canvas ink data, not a UI colour
const INK_FALLBACK_COLOR = '#000000'; // design-lint-ignore: canvas ink data, not a UI colour

const HEX_COLOR = /^#[0-9a-f]{6}$/i;

function isFiniteNumber(value: unknown): value is number {
    return typeof value === 'number' && isFinite(value);
}

/** Round to the 4 decimals the format stores. */
export function round4(value: number): number {
    return Math.round(value * 10000) / 10000;
}

export function clamp01(value: number): number {
    if (!(value > 0)) return 0; // also catches NaN
    return value > 1 ? 1 : value;
}

export interface InkBox {
    left: number;
    top: number;
    width: number;
    height: number;
}

/**
 * A client (viewport) position → a point in slide-rect fractions. `box` is the
 * slide rect in the same viewport coordinates (e.g. getBoundingClientRect()).
 * Positions outside the slide are clamped to its edge.
 */
export function toNormalizedPoint(clientX: number, clientY: number, box: InkBox): [number, number] {
    if (!(box.width > 0) || !(box.height > 0)) return [0, 0];
    return [
        round4(clamp01((clientX - box.left) / box.width)),
        round4(clamp01((clientY - box.top) / box.height)),
    ];
}

export function createStroke(type: InkStrokeType, color: string, width?: number): InkStroke {
    const fallbackWidth = type === 'hl' ? INK_HIGHLIGHTER_WIDTH : INK_PEN_WIDTH;
    return {
        t: type,
        c: HEX_COLOR.test(color) ? color.toLowerCase() : INK_FALLBACK_COLOR,
        w: round4(
            isFiniteNumber(width) && width > 0 ? Math.min(width, INK_MAX_WIDTH) : fallbackWidth
        ),
        p: [],
    };
}

/**
 * Appends a point to a stroke being drawn, skipping it when it sits on top of
 * the previous one (keeps strokes small). Returns true when it was added.
 */
export function appendPoint(
    stroke: InkStroke,
    x: number,
    y: number,
    minDistance: number = INK_MIN_POINT_DISTANCE
): boolean {
    const nx = round4(clamp01(x));
    const ny = round4(clamp01(y));
    const n = stroke.p.length;
    if (n >= 2) {
        const dx = nx - (stroke.p[n - 2] as number);
        const dy = ny - (stroke.p[n - 1] as number);
        if (dx * dx + dy * dy < minDistance * minDistance) return false;
    }
    stroke.p.push(nx, ny);
    return true;
}

function parseOneStroke(raw: unknown): InkStroke | null {
    if (!raw || typeof raw !== 'object') return null;
    const s = raw as { t?: unknown; c?: unknown; w?: unknown; p?: unknown };
    if (s.t !== 'pen' && s.t !== 'hl') return null;
    if (!Array.isArray(s.p)) return null;
    const p: number[] = [];
    for (let i = 0; i + 1 < s.p.length; i += 2) {
        const x: unknown = s.p[i];
        const y: unknown = s.p[i + 1];
        if (!isFiniteNumber(x) || !isFiniteNumber(y)) continue;
        p.push(x, y);
    }
    if (p.length < 2) return null;
    const w = isFiniteNumber(s.w) && s.w > 0 ? Math.min(s.w, INK_MAX_WIDTH) : INK_PEN_WIDTH;
    const c = typeof s.c === 'string' && HEX_COLOR.test(s.c) ? s.c : INK_FALLBACK_COLOR;
    return { t: s.t, c, w, p };
}

/**
 * Parses one page's `strokes_json`. Never throws: anything unreadable is
 * dropped, so bad ink can only mean "less ink", never a broken player.
 */
export function parseStrokes(raw: unknown): InkStroke[] {
    if (typeof raw !== 'string' || raw.trim() === '') return [];
    let doc: unknown;
    try {
        doc = JSON.parse(raw);
    } catch (e) {
        return [];
    }
    if (!doc || typeof doc !== 'object') return [];
    const d = doc as { v?: unknown; strokes?: unknown };
    if (d.v !== INK_FORMAT_VERSION || !Array.isArray(d.strokes)) return [];
    const out: InkStroke[] = [];
    for (let i = 0; i < d.strokes.length; i++) {
        const stroke = parseOneStroke(d.strokes[i]);
        if (stroke) out.push(stroke);
    }
    return out;
}

function normalizeStroke(stroke: InkStroke): InkStroke | null {
    const p: number[] = [];
    for (let i = 0; i + 1 < stroke.p.length; i += 2) {
        const x = stroke.p[i];
        const y = stroke.p[i + 1];
        if (!isFiniteNumber(x) || !isFiniteNumber(y)) continue;
        p.push(round4(clamp01(x)), round4(clamp01(y)));
    }
    if (p.length < 2) return null;
    return {
        t: stroke.t === 'hl' ? 'hl' : 'pen',
        c: HEX_COLOR.test(stroke.c) ? stroke.c.toLowerCase() : INK_FALLBACK_COLOR,
        w: round4(
            isFiniteNumber(stroke.w) && stroke.w > 0
                ? Math.min(stroke.w, INK_MAX_WIDTH)
                : INK_PEN_WIDTH
        ),
        p,
    };
}

/** Strokes → the `strokes_json` string (clamped to 0..1, rounded to 4 decimals). */
export function serializeStrokes(strokes: InkStroke[]): string {
    const out: InkStroke[] = [];
    for (let i = 0; i < strokes.length; i++) {
        const s = normalizeStroke(strokes[i] as InkStroke);
        if (s) out.push(s);
    }
    return JSON.stringify({ v: INK_FORMAT_VERSION, strokes: out });
}

/** Keeps every other point (always the first and last) — halves a stroke's size. */
export function thinStroke(stroke: InkStroke): InkStroke {
    const count = stroke.p.length / 2;
    if (count <= 2) return stroke;
    const p: number[] = [];
    for (let i = 0; i < count; i++) {
        if (i % 2 === 0 || i === count - 1) {
            p.push(stroke.p[i * 2] as number, stroke.p[i * 2 + 1] as number);
        }
    }
    return { t: stroke.t, c: stroke.c, w: stroke.w, p };
}

/**
 * Serializes, thinning points (never dropping strokes) until the string fits
 * `maxLength`. A very full slide loses a little smoothness instead of failing
 * to save. `fits` is false only if even four passes were not enough.
 */
export function serializeStrokesWithinLimit(
    strokes: InkStroke[],
    maxLength: number = INK_MAX_JSON_LENGTH
): { json: string; fits: boolean } {
    let current = strokes;
    let json = serializeStrokes(current);
    for (let pass = 0; pass < 4 && json.length > maxLength; pass++) {
        current = current.map(thinStroke);
        json = serializeStrokes(current);
    }
    return { json, fits: json.length <= maxLength };
}

/** Builds the slide-index → strokes map from the API's `ink` list. */
export function buildInkPages(ink: unknown): { [pageKey: number]: InkStroke[] } {
    const pages: { [pageKey: number]: InkStroke[] } = {};
    if (!Array.isArray(ink)) return pages;
    for (let i = 0; i < ink.length; i++) {
        const entry = ink[i] as { page_key?: unknown; strokes_json?: unknown } | null;
        if (!entry || typeof entry !== 'object') continue;
        const key = entry.page_key;
        if (!isFiniteNumber(key) || key < 0 || Math.floor(key) !== key) continue;
        const strokes = parseStrokes(entry.strokes_json);
        if (strokes.length) pages[key] = strokes;
    }
    return pages;
}

function distanceToSegmentSquared(
    px: number,
    py: number,
    ax: number,
    ay: number,
    bx: number,
    by: number
): number {
    const abx = bx - ax;
    const aby = by - ay;
    const lengthSquared = abx * abx + aby * aby;
    let t = lengthSquared > 0 ? ((px - ax) * abx + (py - ay) * aby) / lengthSquared : 0;
    if (t < 0) t = 0;
    else if (t > 1) t = 1;
    const dx = px - (ax + abx * t);
    const dy = py - (ay + aby * t);
    return dx * dx + dy * dy;
}

/**
 * Does the eraser at (x, y) touch this stroke? All inputs are slide-rect
 * fractions; `radius` is a fraction of the slide WIDTH. `aspect` (width /
 * height of the slide rect) is needed because a y fraction covers fewer pixels
 * than an x fraction on a wide slide. The stroke's own thickness counts.
 */
export function hitTestStroke(
    stroke: InkStroke,
    x: number,
    y: number,
    radius: number = INK_ERASER_RADIUS,
    aspect: number = 16 / 9
): boolean {
    const yScale = aspect > 0 ? 1 / aspect : 1;
    const reach = radius + stroke.w / 2;
    const reachSquared = reach * reach;
    const py = y * yScale;
    const p = stroke.p;
    if (p.length < 2) return false;
    if (p.length === 2) {
        const dx = x - (p[0] as number);
        const dy = py - (p[1] as number) * yScale;
        return dx * dx + dy * dy <= reachSquared;
    }
    for (let i = 0; i + 3 < p.length; i += 2) {
        const d = distanceToSegmentSquared(
            x,
            py,
            p[i] as number,
            (p[i + 1] as number) * yScale,
            p[i + 2] as number,
            (p[i + 3] as number) * yScale
        );
        if (d <= reachSquared) return true;
    }
    return false;
}

/**
 * Stroke eraser: removes every stroke the eraser touches. Returns the SAME
 * array when nothing was hit, so callers can skip a pointless update.
 */
export function eraseAt(
    strokes: InkStroke[],
    x: number,
    y: number,
    radius: number = INK_ERASER_RADIUS,
    aspect: number = 16 / 9
): InkStroke[] {
    let hit = false;
    const kept: InkStroke[] = [];
    for (let i = 0; i < strokes.length; i++) {
        const stroke = strokes[i] as InkStroke;
        if (hitTestStroke(stroke, x, y, radius, aspect)) hit = true;
        else kept.push(stroke);
    }
    return hit ? kept : strokes;
}

/** Minimal slice of CanvasRenderingContext2D the renderer needs (eases testing). */
export interface InkContext {
    globalAlpha: number;
    strokeStyle: string | CanvasGradient | CanvasPattern;
    fillStyle: string | CanvasGradient | CanvasPattern;
    lineWidth: number;
    lineCap: CanvasLineCap;
    lineJoin: CanvasLineJoin;
    save(): void;
    restore(): void;
    beginPath(): void;
    moveTo(x: number, y: number): void;
    lineTo(x: number, y: number): void;
    arc(x: number, y: number, r: number, start: number, end: number): void;
    stroke(): void;
    fill(): void;
    clearRect(x: number, y: number, w: number, h: number): void;
}

/** Draws one stroke into a `width` × `height` drawing area (no clearing). */
export function drawStroke(
    ctx: InkContext,
    stroke: InkStroke,
    width: number,
    height: number
): void {
    const p = stroke.p;
    if (p.length < 2 || width <= 0 || height <= 0) return;
    const lineWidth = Math.max(1, stroke.w * width);
    ctx.save();
    ctx.lineCap = 'round';
    ctx.lineJoin = 'round';
    ctx.globalAlpha = stroke.t === 'hl' ? INK_HIGHLIGHTER_OPACITY : 1;
    ctx.strokeStyle = stroke.c;
    ctx.fillStyle = stroke.c;
    ctx.lineWidth = lineWidth;
    ctx.beginPath();
    if (p.length === 2) {
        // A tap: a single point has no length, so draw a dot.
        ctx.arc((p[0] as number) * width, (p[1] as number) * height, lineWidth / 2, 0, Math.PI * 2);
        ctx.fill();
    } else {
        ctx.moveTo((p[0] as number) * width, (p[1] as number) * height);
        for (let i = 2; i + 1 < p.length; i += 2) {
            ctx.lineTo((p[i] as number) * width, (p[i + 1] as number) * height);
        }
        // One path per stroke, so a highlighter crossing itself does not darken.
        ctx.stroke();
    }
    ctx.restore();
}

/** Clears the area and draws every stroke. */
export function drawStrokes(
    ctx: InkContext,
    strokes: InkStroke[],
    width: number,
    height: number
): void {
    ctx.clearRect(0, 0, width, height);
    for (let i = 0; i < strokes.length; i++) {
        drawStroke(ctx, strokes[i] as InkStroke, width, height);
    }
}
