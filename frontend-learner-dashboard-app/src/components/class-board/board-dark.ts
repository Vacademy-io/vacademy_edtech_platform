/**
 * Sticky notes and highlighter on a dark board. Same file as the teacher's
 * app (its board-dark.ts is the source of truth); here only the "drawn on a
 * dark board" direction is used, on the way to the drawing layer.
 *
 * The dark board is the editor's own dark look: one filter over the whole
 * drawing (`invert(93%) hue-rotate(180deg)`). That is right for ink — black
 * turns white — but it turns a pastel note into a dark brown block and dims
 * the highlighter. So while a board is dark, those two are DRAWN with other
 * colours: the ones the filter turns back into (nearly) the colour meant.
 *
 * The saved board never changes for this. Stored colours are always the light
 * ones; the swap happens when a scene is put on screen (`recolourForTheme(…,
 * 'dark')`) and is undone when it is written (`recolourForTheme(…, 'light')`),
 * so a board looks right in both looks and in every other place that reads it.
 *
 * Only exact palette colours are touched (the notes and the highlighter the
 * board itself makes); anything else is left alone. Pure — see the tests.
 *
 * Not every colour survives the filter: a bright yellow has no counterpart
 * (its opposite would be a bright blue, which does not exist), so the yellow
 * note becomes a sand yellow and the yellow highlighter an amber. The others
 * come out as they are on a light board, or very close.
 *
 * The hex values are CANVAS CONTENT, not UI styling.
 */

export type BoardLook = 'light' | 'dark';

interface ColourPair {
    /** As stored, and as drawn on a light board. */
    light: string;
    /** As drawn on a dark board (what the filter turns into `light`, or the nearest to it). */
    dark: string;
}

/** Paper of a note. */
export const NOTE_FILL_PAIRS: readonly ColourPair[] = [
    { light: '#ffec99', dark: '#322a00' }, // design-lint-ignore: canvas note colour
    { light: '#fcc2d7', dark: '#55122a' }, // design-lint-ignore: canvas note colour
    { light: '#a5d8ff', dark: '#002f5c' }, // design-lint-ignore: canvas note colour
    { light: '#b2f2bb', dark: '#003500' }, // design-lint-ignore: canvas note colour
];

/** Edge of a note. */
export const NOTE_EDGE_PAIRS: readonly ColourPair[] = [
    { light: '#f08c00', dark: '#c75800' }, // design-lint-ignore: canvas note colour
    { light: '#c2255c', dark: '#ff77a1' }, // design-lint-ignore: canvas note colour
    { light: '#1971c2', dark: '#4da5ff' }, // design-lint-ignore: canvas note colour
    { light: '#2f9e44', dark: '#21a239' }, // design-lint-ignore: canvas note colour
];

/** Words on a note: dark on the paper in both looks. */
export const NOTE_TEXT_PAIRS: readonly ColourPair[] = [
    { light: '#1e1e1e', dark: '#f1f1f1' }, // design-lint-ignore: canvas note colour
];

/** Highlighter ink. */
export const HIGHLIGHTER_PAIRS: readonly ColourPair[] = [
    { light: '#fab005', dark: '#9b5000' }, // design-lint-ignore: canvas ink colour
    { light: '#f06595', dark: '#f35189' }, // design-lint-ignore: canvas ink colour
    { light: '#339af0', dark: '#0e85e9' }, // design-lint-ignore: canvas ink colour
    { light: '#40c057', dark: '#008306' }, // design-lint-ignore: canvas ink colour
    { light: '#fd7e14', dark: '#e55400' }, // design-lint-ignore: canvas ink colour
    { light: '#845ef7', dark: '#8c68ff' }, // design-lint-ignore: canvas ink colour
    { light: '#f783ac', dark: '#c23b6b' }, // design-lint-ignore: canvas ink colour
    { light: '#22b8cf', dark: '#007993' }, // design-lint-ignore: canvas ink colour
    { light: '#d2bab0', dark: '#4d3125' }, // design-lint-ignore: canvas ink colour
];

/** How see-through the highlighter is: a little stronger on a dark board, where it would be dim. */
export const HIGHLIGHTER_OPACITY: Record<BoardLook, number> = { light: 40, dark: 60 };

function key(colour: unknown): string {
    return typeof colour === 'string' ? colour.trim().toLowerCase() : '';
}

/** The colour for `look`, when `colour` is one of the pair colours (in either look); else null. */
function inLook(pairs: readonly ColourPair[], colour: unknown, look: BoardLook): string | null {
    const wanted = key(colour);
    if (!wanted) return null;
    for (const pair of pairs) {
        if (pair.light === wanted || pair.dark === wanted) return pair[look];
    }
    return null;
}

/** A palette colour as it is drawn in `look`; any other colour comes back as it is. */
export function noteFillFor(colour: string, look: BoardLook): string {
    return inLook(NOTE_FILL_PAIRS, colour, look) ?? colour;
}
export function noteEdgeFor(colour: string, look: BoardLook): string {
    return inLook(NOTE_EDGE_PAIRS, colour, look) ?? colour;
}
export function noteTextFor(colour: string, look: BoardLook): string {
    return inLook(NOTE_TEXT_PAIRS, colour, look) ?? colour;
}
export function highlighterFor(colour: string, look: BoardLook): string {
    return inLook(HIGHLIGHTER_PAIRS, colour, look) ?? colour;
}

/** The parts of a canvas element this file reads. */
export interface ThemedElement {
    id: string;
    type: string;
    strokeColor?: unknown;
    backgroundColor?: unknown;
    opacity?: unknown;
    containerId?: unknown;
}

export interface ColourPatch {
    strokeColor?: string;
    backgroundColor?: string;
    opacity?: number;
}

/**
 * What has to change for the elements to be drawn in `look` ('light' is also
 * how they are stored), by element id. Empty when they already are.
 */
export function themeColourPatches(
    elements: readonly ThemedElement[],
    look: BoardLook
): Record<string, ColourPatch> {
    const patches: Record<string, ColourPatch> = {};
    const notes: Record<string, true> = {};
    const other: BoardLook = look === 'dark' ? 'light' : 'dark';
    const put = (id: string, patch: ColourPatch) => {
        patches[id] = { ...patches[id], ...patch };
    };

    elements.forEach((element) => {
        if (!element) return;
        if (element.type === 'rectangle') {
            const fill = inLook(NOTE_FILL_PAIRS, element.backgroundColor, look);
            if (fill === null) return;
            // A rectangle on note paper is a note.
            notes[element.id] = true;
            if (fill !== key(element.backgroundColor)) put(element.id, { backgroundColor: fill });
            const edge = inLook(NOTE_EDGE_PAIRS, element.strokeColor, look);
            if (edge !== null && edge !== key(element.strokeColor)) {
                put(element.id, { strokeColor: edge });
            }
            return;
        }
        if (element.type === 'freedraw') {
            const opacity = typeof element.opacity === 'number' ? element.opacity : 100;
            // Only see-through strokes are highlighter; pen ink is the filter's business.
            if (opacity >= 100) return;
            const ink = inLook(HIGHLIGHTER_PAIRS, element.strokeColor, look);
            if (ink === null) return;
            if (ink === key(element.strokeColor)) return;
            put(element.id, { strokeColor: ink });
            if (opacity === HIGHLIGHTER_OPACITY[other]) {
                put(element.id, { opacity: HIGHLIGHTER_OPACITY[look] });
            }
        }
    });

    // The words on a note (a second pass: the note may come after its text).
    elements.forEach((element) => {
        if (!element || element.type !== 'text') return;
        if (typeof element.containerId !== 'string' || !notes[element.containerId]) return;
        const ink = inLook(NOTE_TEXT_PAIRS, element.strokeColor, look);
        if (ink !== null && ink !== key(element.strokeColor)) put(element.id, { strokeColor: ink });
    });
    return patches;
}

/**
 * The elements as they are drawn in `look` — or, with 'light', as they are
 * stored. Elements that do not change are the same objects; the same array
 * comes back when nothing changes.
 */
export function recolourForTheme<T extends ThemedElement>(
    elements: readonly T[],
    look: BoardLook
): readonly T[] {
    const patches = themeColourPatches(elements, look);
    if (Object.keys(patches).length === 0) return elements;
    return elements.map((element) => {
        const patch = element ? patches[element.id] : undefined;
        return patch ? { ...element, ...patch } : element;
    });
}

/* ── The filter itself (for the tests, and for anyone who adds a colour) ── */

function clamp(value: number): number {
    return Math.min(255, Math.max(0, value));
}

/** What the dark board's filter shows for a colour: `invert(93%) hue-rotate(180deg)`. */
export function throughDarkFilter(hex: string): string {
    const value = key(hex).replace('#', '');
    if (!/^[0-9a-f]{6}$/.test(value)) return hex;
    const [r, g, b] = [0, 2, 4].map((at) => {
        const channel = parseInt(value.slice(at, at + 2), 16);
        return clamp(255 * 0.93 - 0.86 * channel);
    }) as [number, number, number];
    const out = [
        -0.574 * r + 1.43 * g + 0.144 * b,
        0.426 * r + 0.43 * g + 0.144 * b,
        0.426 * r + 1.43 * g - 0.856 * b,
    ];
    return `#${out
        .map((channel) => Math.round(clamp(channel)).toString(16).padStart(2, '0'))
        .join('')}`;
}
