import { describe, expect, it } from 'vitest';
import { NOTE_COLOURS, NOTE_TEXT_COLOUR } from '../board-classroom';
import { INK_COLOURS } from '../board-tools';
import {
    HIGHLIGHTER_OPACITY,
    HIGHLIGHTER_PAIRS,
    NOTE_EDGE_PAIRS,
    NOTE_FILL_PAIRS,
    NOTE_TEXT_PAIRS,
    highlighterFor,
    noteFillFor,
    recolourForTheme,
    themeColourPatches,
    throughDarkFilter,
} from '../board-dark';

function rgb(hex: string): [number, number, number] {
    return [1, 3, 5].map((at) => parseInt(hex.slice(at, at + 2), 16)) as [number, number, number];
}
function distance(a: string, b: string): number {
    const p = rgb(a);
    const q = rgb(b);
    return Math.hypot(p[0] - q[0], p[1] - q[1], p[2] - q[2]);
}
/** Perceived brightness, 0–255. */
function brightness(hex: string): number {
    const [r, g, b] = rgb(hex);
    return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function pick<T>(list: readonly T[], at: number): T {
    const item = list[at];
    if (item === undefined) throw new Error('missing colour');
    return item;
}
const YELLOW = pick(NOTE_FILL_PAIRS, 0);
const PINK = pick(NOTE_FILL_PAIRS, 1);
const YELLOW_EDGE = pick(NOTE_EDGE_PAIRS, 0);
const WORDS = pick(NOTE_TEXT_PAIRS, 0);
const YELLOW_INK = pick(HIGHLIGHTER_PAIRS, 0);
const BLUE_INK = pick(HIGHLIGHTER_PAIRS, 2);

const ALL = [...NOTE_FILL_PAIRS, ...NOTE_EDGE_PAIRS, ...NOTE_TEXT_PAIRS, ...HIGHLIGHTER_PAIRS];

describe('notes and highlighter on a dark board', () => {
    it('covers exactly the colours the board makes notes and highlighter with', () => {
        expect(NOTE_FILL_PAIRS.map((pair) => pair.light)).toEqual(NOTE_COLOURS.map((c) => c.fill));
        expect(NOTE_EDGE_PAIRS.map((pair) => pair.light)).toEqual(NOTE_COLOURS.map((c) => c.edge));
        expect(NOTE_TEXT_PAIRS.map((pair) => pair.light)).toEqual([NOTE_TEXT_COLOUR]);
        expect(HIGHLIGHTER_PAIRS.map((pair) => pair.light)).toEqual(
            INK_COLOURS.map((c) => c.highlighter)
        );
    });

    it('can always tell a light colour from a dark one (the swap can be undone)', () => {
        [NOTE_FILL_PAIRS, NOTE_EDGE_PAIRS, NOTE_TEXT_PAIRS, HIGHLIGHTER_PAIRS].forEach((pairs) => {
            const seen: Record<string, true> = {};
            pairs.forEach((pair) => {
                [pair.light, pair.dark].forEach((colour) => {
                    expect(colour).toMatch(/^#[0-9a-f]{6}$/);
                    expect(seen[colour]).toBeUndefined();
                    seen[colour] = true;
                });
            });
        });
    });

    it('shows each colour through the dark filter closer to what is meant than before', () => {
        ALL.forEach((pair) => {
            const before = distance(throughDarkFilter(pair.light), pair.light);
            const after = distance(throughDarkFilter(pair.dark), pair.light);
            expect(after).toBeLessThan(before);
        });
    });

    it('keeps note paper light and the words on it dark, as on a light board', () => {
        NOTE_FILL_PAIRS.forEach((pair) => {
            // Before: a dark block (the reason for all this).
            expect(brightness(throughDarkFilter(pair.light))).toBeLessThan(80);
            expect(brightness(throughDarkFilter(pair.dark))).toBeGreaterThan(180);
        });
        NOTE_TEXT_PAIRS.forEach((pair) => {
            expect(brightness(throughDarkFilter(pair.dark))).toBeLessThan(60);
        });
        // The highlighter is never noticeably dimmer than before, and the dim ones are brighter.
        HIGHLIGHTER_PAIRS.forEach((pair) => {
            expect(brightness(throughDarkFilter(pair.dark))).toBeGreaterThanOrEqual(
                brightness(throughDarkFilter(pair.light)) * 0.9
            );
        });
        expect(brightness(throughDarkFilter(YELLOW_INK.dark))).toBeGreaterThan(
            brightness(throughDarkFilter(YELLOW_INK.light)) * 1.5
        );
    });

    const note = {
        id: 'note',
        type: 'rectangle',
        backgroundColor: YELLOW.light,
        strokeColor: YELLOW_EDGE.light,
    };
    const words = { id: 'words', type: 'text', strokeColor: WORDS.light, containerId: 'note' };
    const marker = { id: 'marker', type: 'freedraw', strokeColor: YELLOW_INK.light, opacity: 40 };
    const pen = { id: 'pen', type: 'freedraw', strokeColor: WORDS.light, opacity: 100 };
    const label = { id: 'label', type: 'text', strokeColor: WORDS.light, containerId: null };
    const box = {
        id: 'box',
        type: 'rectangle',
        backgroundColor: 'transparent',
        strokeColor: YELLOW_EDGE.light,
    };
    // The text comes before its note on purpose.
    const scene = [words, note, marker, pen, label, box];

    it('redraws only notes, their words and highlighter for a dark board', () => {
        const dark = recolourForTheme(scene, 'dark');
        const by = (id: string) => dark.find((element) => element.id === id);
        expect(by('note')).toEqual({
            ...note,
            backgroundColor: YELLOW.dark,
            strokeColor: YELLOW_EDGE.dark,
        });
        expect(by('words')).toEqual({ ...words, strokeColor: WORDS.dark });
        expect(by('marker')).toEqual({ ...marker, strokeColor: YELLOW_INK.dark, opacity: 60 });
        // Ink, loose text and plain shapes are the filter's business: untouched objects.
        expect(by('pen')).toBe(pen);
        expect(by('label')).toBe(label);
        expect(by('box')).toBe(box);
    });

    it('stores a dark board exactly as a light one', () => {
        const dark = recolourForTheme(scene, 'dark');
        expect(recolourForTheme(dark, 'light')).toEqual(scene);
        // Already in the look asked for: nothing to do, the very same array.
        expect(recolourForTheme(scene, 'light')).toBe(scene);
        expect(recolourForTheme(dark, 'dark')).toBe(dark);
        expect(themeColourPatches(scene, 'light')).toEqual({});
    });

    it('leaves a see-through stroke of another strength at that strength', () => {
        const faint = { id: 'f', type: 'freedraw', strokeColor: BLUE_INK.light, opacity: 25 };
        expect(themeColourPatches([faint], 'dark')).toEqual({ f: { strokeColor: BLUE_INK.dark } });
    });

    it('gives the colour to draw with in each look', () => {
        expect(noteFillFor(PINK.light, 'dark')).toBe(PINK.dark);
        expect(noteFillFor(PINK.dark, 'light')).toBe(PINK.light);
        expect(noteFillFor(PINK.light.toUpperCase(), 'light')).toBe(PINK.light);
        expect(highlighterFor(BLUE_INK.light, 'dark')).toBe(BLUE_INK.dark);
        // Not a palette colour: as it is.
        expect(highlighterFor('teal', 'dark')).toBe('teal');
        expect(highlighterFor(WORDS.light, 'dark')).toBe(WORDS.light);
    });
});
