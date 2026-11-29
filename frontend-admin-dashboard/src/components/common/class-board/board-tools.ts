/**
 * The board's tools and ink, mapped onto the editor's own tools.
 *
 * The hex values are CANVAS CONTENT (the colour of what is drawn into the
 * scene), not UI styling, so they are not design tokens. Same picks as the
 * classroom panel whiteboard, so ink looks the same everywhere.
 */

export type BoardTool =
    | 'select'
    | 'hand'
    | 'pen'
    | 'highlighter'
    | 'eraser'
    | 'rectangle'
    | 'ellipse'
    | 'line'
    | 'arrow'
    | 'text';

export type EditorToolType =
    | 'selection'
    | 'hand'
    | 'freedraw'
    | 'eraser'
    | 'rectangle'
    | 'ellipse'
    | 'line'
    | 'arrow'
    | 'text';

export type InkColourKey = 'black' | 'red' | 'blue' | 'green' | 'orange' | 'violet';

export interface InkColour {
    key: InkColourKey;
    pen: string;
    highlighter: string;
}

export const INK_COLOURS: readonly InkColour[] = [
    { key: 'black', pen: '#1e1e1e', highlighter: '#fab005' }, // design-lint-ignore: canvas ink colour
    { key: 'red', pen: '#e03131', highlighter: '#f06595' }, // design-lint-ignore: canvas ink colour
    { key: 'blue', pen: '#1971c2', highlighter: '#339af0' }, // design-lint-ignore: canvas ink colour
    { key: 'green', pen: '#2f9e44', highlighter: '#40c057' }, // design-lint-ignore: canvas ink colour
    { key: 'orange', pen: '#f08c00', highlighter: '#fd7e14' }, // design-lint-ignore: canvas ink colour
    { key: 'violet', pen: '#6741d9', highlighter: '#845ef7' }, // design-lint-ignore: canvas ink colour
];

export const DEFAULT_INK: InkColourKey = 'black';

const PEN_WIDTH = 2;
const HIGHLIGHTER_WIDTH = 4;
const HIGHLIGHTER_OPACITY = 40;

export function editorToolFor(tool: BoardTool): EditorToolType {
    if (tool === 'select') return 'selection';
    if (tool === 'pen' || tool === 'highlighter') return 'freedraw';
    return tool;
}

/** The toolbar tool for what the editor is on (null = leave the toolbar as it is). */
export function boardToolFromEditor(type: string, current: BoardTool): BoardTool | null {
    switch (type) {
        case 'selection':
            return 'select';
        case 'freedraw':
            return current === 'pen' || current === 'highlighter' ? current : 'pen';
        case 'hand':
        case 'eraser':
        case 'rectangle':
        case 'ellipse':
        case 'line':
        case 'arrow':
        case 'text':
            return type;
        default:
            return null;
    }
}

export function inkHex(key: InkColourKey, tool: BoardTool): string {
    const colour = INK_COLOURS.find((item) => item.key === key) ?? INK_COLOURS[0];
    if (!colour) return '';
    return tool === 'highlighter' ? colour.highlighter : colour.pen;
}

/** The "current item" style the editor gives the next thing drawn. */
export function strokeStyleFor(tool: BoardTool, ink: InkColourKey) {
    if (tool === 'highlighter') {
        return {
            currentItemStrokeColor: inkHex(ink, tool),
            currentItemStrokeWidth: HIGHLIGHTER_WIDTH,
            currentItemOpacity: HIGHLIGHTER_OPACITY,
        };
    }
    return {
        currentItemStrokeColor: inkHex(ink, tool),
        currentItemStrokeWidth: PEN_WIDTH,
        currentItemOpacity: 100,
    };
}
