import type { BoardPattern, BoardTheme, BoardView } from './board-scene';

/**
 * The board's backdrop: a plain, squared, ruled or dotted sheet, light or
 * dark, drawn with CSS behind the see-through canvas so it follows pan and
 * zoom. Same rules as the teacher's app (its board-background.ts is the source
 * of truth). Pure — see the tests.
 *
 * The colours are the sheet itself (scene content), not app styling.
 */

/** What the editor's dark filter turns a white sheet into. */
export const DARK_SHEET = '#121212'; // design-lint-ignore: board sheet colour
const LIGHT_RULE = 'rgba(15, 23, 42, 0.14)'; // design-lint-ignore: board sheet colour
const DARK_RULE = 'rgba(255, 255, 255, 0.16)'; // design-lint-ignore: board sheet colour

/** Distance between rules, in scene units. */
export const PATTERN_STEP = 40;
/** Below this many screen pixels between rules the pattern is only noise: it doubles up. */
const MIN_SCREEN_STEP = 14;

export function sheetColour(background: string, theme: BoardTheme): string {
    return theme === 'dark' ? DARK_SHEET : background;
}

export interface SheetStyle {
    backgroundColor: string;
    backgroundImage?: string;
    backgroundSize?: string;
    backgroundPosition?: string;
}

/** The step on screen: the scene step at this zoom, doubled until it is readable. */
export function screenStep(zoom: number): number {
    const z = zoom > 0 && isFinite(zoom) ? zoom : 1;
    let step = PATTERN_STEP * z;
    let guard = 0;
    while (step < MIN_SCREEN_STEP && guard < 12) {
        step *= 2;
        guard += 1;
    }
    return step;
}

/** The CSS that paints the sheet for where the board is scrolled and zoomed to. */
export function sheetStyle(input: {
    background: string;
    theme: BoardTheme;
    pattern: BoardPattern;
    view: BoardView;
}): SheetStyle {
    const backgroundColor = sheetColour(input.background, input.theme);
    if (input.pattern === 'plain') return { backgroundColor };
    const rule = input.theme === 'dark' ? DARK_RULE : LIGHT_RULE;
    const zoom = input.view.zoom > 0 && isFinite(input.view.zoom) ? input.view.zoom : 1;
    const step = screenStep(zoom);
    // Scene point (0, 0) on screen: the rules stay on the same scene lines while panning.
    const x = (((input.view.scrollX * zoom) % step) + step) % step;
    const y = (((input.view.scrollY * zoom) % step) + step) % step;
    const size = `${step}px ${step}px`;
    const position = `${x}px ${y}px`;
    const horizontal = `linear-gradient(to bottom, ${rule} 1px, transparent 1px)`;
    const vertical = `linear-gradient(to right, ${rule} 1px, transparent 1px)`;
    if (input.pattern === 'lines') {
        return {
            backgroundColor,
            backgroundImage: horizontal,
            backgroundSize: size,
            backgroundPosition: position,
        };
    }
    if (input.pattern === 'dots') {
        return {
            backgroundColor,
            backgroundImage: `radial-gradient(circle at 1px 1px, ${rule} 1.5px, transparent 2px)`,
            backgroundSize: size,
            backgroundPosition: position,
        };
    }
    return {
        backgroundColor,
        backgroundImage: `${horizontal}, ${vertical}`,
        backgroundSize: `${size}, ${size}`,
        backgroundPosition: `${position}, ${position}`,
    };
}
