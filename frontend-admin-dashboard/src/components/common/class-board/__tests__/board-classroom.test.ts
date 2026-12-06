import { describe, expect, it } from 'vitest';
import { DARK_SHEET, PATTERN_STEP, screenStep, sheetColour, sheetStyle } from '../board-background';
import {
    BLANK_SPACE_GAP,
    CLOCK_IDLE,
    NOTE_SIZE,
    blankSpaceScroll,
    clockElapsed,
    clockPause,
    clockStart,
    contentBounds,
    countdownLeft,
    formatClock,
    noteRect,
    parseNames,
    pickName,
    pictureRect,
    pictureStoreSize,
    keepEmbedsLow,
    restack,
    timerSeconds,
} from '../board-classroom';
import { duplicateElements } from '../board-import';
import { parseScene, readBoardPattern, readBoardTheme, serializeScene } from '../board-scene';
import {
    INK_COLOURS,
    MAIN_INK_KEYS,
    boardToolFromEditor,
    editorToolFor,
    strokeStyleFor,
} from '../board-tools';

const WHITE = '#ffffff'; // design-lint-ignore: scene data

describe('timer and stopwatch', () => {
    it('shows time as a clock', () => {
        expect(formatClock(0)).toBe('00:00');
        expect(formatClock(65.9)).toBe('01:05');
        expect(formatClock(3725)).toBe('1:02:05');
        expect(formatClock(-4)).toBe('00:00');
        expect(formatClock(NaN)).toBe('00:00');
    });

    it('counts only while running', () => {
        let clock = clockStart(CLOCK_IDLE, 1000);
        expect(clockElapsed(clock, 4000)).toBe(3);
        // Starting again while running changes nothing.
        expect(clockStart(clock, 9000)).toBe(clock);
        clock = clockPause(clock, 4000);
        expect(clockElapsed(clock, 99000)).toBe(3);
        expect(clockPause(clock, 99000)).toBe(clock);
        clock = clockStart(clock, 100000);
        expect(clockElapsed(clock, 102500)).toBe(5.5);
    });

    it('counts a timer down to zero and says when it is over', () => {
        const clock = clockStart(CLOCK_IDLE, 0);
        expect(countdownLeft(60, clock, 0)).toEqual({ left: 60, done: false });
        expect(countdownLeft(60, clock, 500)).toEqual({ left: 60, done: false });
        expect(countdownLeft(60, clock, 59500)).toEqual({ left: 1, done: false });
        expect(countdownLeft(60, clock, 60000)).toEqual({ left: 0, done: true });
        expect(countdownLeft(60, clock, 90000)).toEqual({ left: 0, done: true });
        // A timer with no length is never "over".
        expect(countdownLeft(0, clock, 5000).done).toBe(false);
    });

    it('reads a typed length and keeps it in range', () => {
        expect(timerSeconds(2, 30)).toBe(150);
        expect(timerSeconds(-1, 12.9)).toBe(12);
        expect(timerSeconds(NaN, NaN)).toBe(0);
        expect(timerSeconds(9999, 0)).toBe(3 * 3600);
    });
});

describe('random picker', () => {
    const sequence = (values: number[]) => {
        let i = 0;
        return () => values[i++ % values.length] as number;
    };

    it('reads typed names', () => {
        expect(parseNames(' Asha ,  Ben\n\nasha;Chen  Li ')).toEqual(['Asha', 'Ben', 'Chen Li']);
        expect(parseNames(null)).toEqual([]);
    });

    it('picks everyone once before anyone twice', () => {
        const names = ['A', 'B', 'C'];
        let picked: string[] = [];
        const seen: string[] = [];
        for (let i = 0; i < 3; i += 1) {
            const result = pickName(names, picked, true, sequence([0]));
            expect(result.restarted).toBe(false);
            picked = result.picked;
            seen.push(result.name as string);
        }
        expect(seen.slice().sort()).toEqual(['A', 'B', 'C']);
        // Everyone has been picked: a new round, not opening with the last name.
        const next = pickName(names, picked, true, sequence([0.99]));
        expect(next.restarted).toBe(true);
        expect(next.name).not.toBe(seen[2]);
        expect(next.picked).toEqual([next.name]);
    });

    it('may repeat when repeats are allowed, and copes with tiny classes', () => {
        expect(pickName(['A', 'B'], ['A'], false, sequence([0])).name).toBe('A');
        expect(pickName([], [], true, Math.random)).toEqual({
            name: null,
            picked: [],
            restarted: false,
        });
        const one = pickName(['A'], ['A'], true, sequence([0]));
        expect(one).toEqual({ name: 'A', picked: ['A'], restarted: true });
        // Names no longer in the class are forgotten.
        expect(pickName(['A', 'B'], ['Gone', 'A'], true, sequence([0])).name).toBe('B');
        // A generator that returns 1 must not run off the list.
        expect(pickName(['A', 'B'], [], false, () => 1).name).toBe('B');
    });
});

describe('space and order', () => {
    const elements = [
        { id: 'a', x: 0, y: 0, width: 100, height: 50 },
        { id: 'b', x: 300, y: -20, width: 200, height: 100 },
        { id: 'gone', x: 9000, y: 9000, width: 10, height: 10, isDeleted: true },
    ];

    it('measures the content and finds the blank space to its right', () => {
        expect(contentBounds(elements)).toEqual({ x: 0, y: -20, width: 500, height: 100 });
        expect(contentBounds([])).toBeNull();
        expect(blankSpaceScroll([], 1)).toBeNull();
        const at = blankSpaceScroll(elements, 1);
        expect(at).toEqual({
            scrollX: -(500 + BLANK_SPACE_GAP),
            scrollY: -(-20 - BLANK_SPACE_GAP / 2),
        });
        // Zoomed out, the gap is the same on screen (so larger in the scene).
        expect(blankSpaceScroll(elements, 0.5)?.scrollX).toBe(-(500 + BLANK_SPACE_GAP * 2));
    });

    it('moves the chosen elements to the front or the back, in order', () => {
        const list = [{ id: '1' }, { id: '2' }, { id: '3' }, { id: '4' }];
        expect(restack(list, ['2', '1'], 'front').map((e) => e.id)).toEqual(['3', '4', '1', '2']);
        expect(restack(list, ['3'], 'back').map((e) => e.id)).toEqual(['3', '1', '2', '4']);
        // Nothing to move: the very same array (no change to save).
        expect(restack(list, [], 'front')).toBe(list);
        expect(restack(list, ['4'], 'front')).toBe(list);
        expect(restack(list, ['1'], 'back')).toBe(list);
        expect(restack(list, ['x'], 'back')).toBe(list);
        expect(restack(list, ['1', '2', '3', '4'], 'back')).toBe(list);
    });

    it('keeps placed content at the bottom of the stack', () => {
        const deck = { id: 'deck', type: 'embeddable' };
        const pdf = { id: 'pdf', type: 'embeddable' };
        const box = { id: 'box', type: 'rectangle' };
        const ink = { id: 'ink', type: 'freedraw' };
        const list = [deck, pdf, box, ink];
        // "Send to back" stops just above the placed content.
        expect(restack(list, ['ink'], 'back').map((e) => e.id)).toEqual([
            'deck',
            'pdf',
            'ink',
            'box',
        ]);
        expect(restack(list, ['box'], 'back')).toBe(list);
        // Placed content brought "to front" stays under the ink, above the other placed content.
        expect(restack(list, ['deck'], 'front').map((e) => e.id)).toEqual([
            'pdf',
            'deck',
            'box',
            'ink',
        ]);
        expect(restack(list, ['pdf'], 'back').map((e) => e.id)).toEqual([
            'pdf',
            'deck',
            'box',
            'ink',
        ]);
        // A stack that was already out of order is put right, and only then.
        expect(keepEmbedsLow(list)).toBe(list);
        expect(keepEmbedsLow([box, deck, ink, pdf]).map((e) => e.id)).toEqual([
            'deck',
            'pdf',
            'box',
            'ink',
        ]);
        // Placed content inside a section stays with its section.
        const inSection = { id: 'in', type: 'embeddable', frameId: 'f' };
        const mixed = [deck, box, inSection, { id: 'f', type: 'frame' }];
        expect(keepEmbedsLow(mixed)).toBe(mixed);
    });

    it('duplicates a selection with its own ids, groups and bindings', () => {
        let n = 0;
        const copy = duplicateElements(
            [
                {
                    id: 'box',
                    type: 'rectangle',
                    x: 10,
                    y: 20,
                    index: 'a0',
                    groupIds: ['g'],
                    locked: true,
                    boundElements: [{ id: 'label', type: 'text' }],
                },
                { id: 'label', type: 'text', x: 15, y: 25, containerId: 'box', frameId: 'frame-1' },
                {
                    id: 'deck',
                    type: 'embeddable',
                    x: 0,
                    y: 0,
                    link: 'https://board.vacademy.io/c/s1',
                    customData: { vboard: { kind: 'deck', slide_id: 's1' } },
                },
            ],
            24,
            () => `n${++n}`,
            5
        );
        const [box, label, deck] = copy.elements;
        expect(copy.ids).toEqual(['n1', 'n2', 'n3']);
        expect(box).toMatchObject({ id: 'n1', x: 34, y: 44, locked: false });
        expect(box && 'index' in box).toBe(false);
        expect(box?.groupIds).not.toEqual(['g']);
        expect(box?.boundElements).toEqual([{ id: 'n2', type: 'text' }]);
        expect(label?.containerId).toBe('n1');
        // Its frame was not copied: the copy stays in the same frame.
        expect(label?.frameId).toBe('frame-1');
        // A placed lecture is copied with its reference.
        expect(deck).toMatchObject({
            type: 'embeddable',
            link: 'https://board.vacademy.io/c/s1',
            customData: { vboard: { kind: 'deck', slide_id: 's1' } },
        });
    });
});

describe('notes and pictures', () => {
    it('places a note centred, readable when zoomed out', () => {
        expect(noteRect({ x: 500, y: 300 }, 1)).toEqual({
            x: 500 - NOTE_SIZE / 2,
            y: 300 - NOTE_SIZE / 2,
            width: NOTE_SIZE,
            height: NOTE_SIZE,
        });
        expect(noteRect({ x: 0, y: 0 }, 0.5).width).toBe(NOTE_SIZE * 2);
        expect(noteRect({ x: 0, y: 0 }, 3).width).toBe(NOTE_SIZE);
    });

    it('stores a picture no bigger than needed and never enlarges it', () => {
        expect(pictureStoreSize(4000, 3000)).toEqual({ width: 1600, height: 1200 });
        expect(pictureStoreSize(800, 600)).toEqual({ width: 800, height: 600 });
        expect(pictureStoreSize(0, 0)).toEqual({ width: 1, height: 1 });
    });

    it('lands a picture inside what is on screen', () => {
        const rect = pictureRect(
            { width: 1600, height: 1200 },
            { width: 1000, height: 800 },
            { x: 0, y: 0 },
            1
        );
        expect(rect.width).toBeLessThanOrEqual(600);
        expect(rect.height).toBeLessThanOrEqual(480);
        expect(rect.width / rect.height).toBeCloseTo(4 / 3, 1);
        expect(rect.x).toBe(Math.round(-rect.width / 2));
        // A small picture keeps its own size.
        expect(
            pictureRect({ width: 100, height: 50 }, { width: 1000, height: 800 }, { x: 0, y: 0 }, 1)
        ).toMatchObject({ width: 100, height: 50 });
    });
});

describe('board background', () => {
    const view = { scrollX: 0, scrollY: 0, zoom: 1 };

    it('paints a plain sheet with the board colour, dark when asked', () => {
        expect(sheetStyle({ background: WHITE, theme: 'light', pattern: 'plain', view })).toEqual({
            backgroundColor: WHITE,
        });
        expect(sheetColour(WHITE, 'dark')).toBe(DARK_SHEET);
    });

    it('draws rules that follow pan and zoom', () => {
        const grid = sheetStyle({ background: WHITE, theme: 'light', pattern: 'grid', view });
        expect(grid.backgroundSize).toBe(
            `${PATTERN_STEP}px ${PATTERN_STEP}px, ${PATTERN_STEP}px ${PATTERN_STEP}px`
        );
        expect(grid.backgroundImage?.match(/linear-gradient/g)?.length).toBe(2);
        const lines = sheetStyle({
            background: WHITE,
            theme: 'light',
            pattern: 'lines',
            view: { scrollX: 10, scrollY: -10, zoom: 2 },
        });
        expect(lines.backgroundSize).toBe('80px 80px');
        expect(lines.backgroundPosition).toBe('20px 60px');
        expect(
            sheetStyle({ background: WHITE, theme: 'dark', pattern: 'dots', view }).backgroundImage
        ).toContain('radial-gradient');
    });

    it('never draws rules too close together to read', () => {
        expect(screenStep(1)).toBe(PATTERN_STEP);
        expect(screenStep(0.1)).toBeGreaterThanOrEqual(14);
        expect(screenStep(0)).toBe(PATTERN_STEP);
    });

    it('is saved with the scene only when it is not the default', () => {
        const input = { elements: [], files: {}, view: { scrollX: 0, scrollY: 0, zoom: 1 } };
        const plain = serializeScene(input);
        expect(serializeScene({ ...input, theme: 'light', pattern: 'plain' })).toBe(plain);
        expect(JSON.parse(plain).app_state).not.toHaveProperty('board_theme');
        const styled = serializeScene({ ...input, theme: 'dark', pattern: 'grid' });
        expect(JSON.parse(styled).app_state).toMatchObject({
            board_theme: 'dark',
            board_pattern: 'grid',
            view_background_color: WHITE,
        });
        expect(parseScene(styled)).toMatchObject({ theme: 'dark', pattern: 'grid' });
        expect(parseScene(plain)).toMatchObject({ theme: 'light', pattern: 'plain' });
        expect(readBoardTheme('neon')).toBe('light');
        expect(readBoardPattern('hex')).toBe('plain');
    });
});

describe('ink widths, colours and the laser', () => {
    it('keeps medium as the width the board always had', () => {
        expect(strokeStyleFor('pen', 'black')).toEqual(strokeStyleFor('pen', 'black', 'medium'));
        expect(strokeStyleFor('pen', 'black', 'medium').currentItemStrokeWidth).toBe(2);
        expect(strokeStyleFor('pen', 'black', 'thin').currentItemStrokeWidth).toBe(1);
        expect(strokeStyleFor('pen', 'black', 'thick').currentItemStrokeWidth).toBe(4);
        expect(strokeStyleFor('highlighter', 'red', 'thick')).toMatchObject({
            currentItemStrokeWidth: 8,
            currentItemOpacity: 40,
        });
    });

    it('has more colours than the main row shows', () => {
        expect(INK_COLOURS.length).toBe(MAIN_INK_KEYS.length + 3);
        expect(new Set(INK_COLOURS.map((colour) => colour.pen)).size).toBe(INK_COLOURS.length);
    });

    it('maps the laser and the section tool onto the editor', () => {
        expect(editorToolFor('laser')).toBe('laser');
        expect(editorToolFor('frame')).toBe('frame');
        expect(boardToolFromEditor('laser', 'pen')).toBe('laser');
        expect(boardToolFromEditor('frame', 'pen')).toBe('frame');
    });
});
