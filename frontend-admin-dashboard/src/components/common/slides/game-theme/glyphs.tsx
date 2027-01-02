/**
 * Shared answer key glyphs (every theme): A star · B hexagon · C crescent · D plus · E drop · F bolt.
 * Original geometry on a 24×24 grid, filled with currentColor, soft round joins so the
 * silhouettes stay crisp from 16 px to 120 px. Never rely on colour alone: always render
 * the glyph with its letter.
 *
 * SYNCED FILE (see themes.ts header).
 */
import type { JSX } from 'react';

export type GlyphId = 'star' | 'hexagon' | 'crescent' | 'plus' | 'drop' | 'bolt';

/** Index order: option 0 → star, 1 → hexagon, … */
export const OPTION_GLYPHS: GlyphId[] = ['star', 'hexagon', 'crescent', 'plus', 'drop', 'bolt'];

const LETTERS = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ';

/** 0 → 'A', 1 → 'B', … (26+ → 'AA', 'AB', …). */
export function optionLetter(index: number): string {
    const i = Math.max(0, Math.floor(index));
    if (i < 26) return LETTERS.charAt(i);
    return LETTERS.charAt(Math.floor(i / 26) - 1) + LETTERS.charAt(i % 26);
}

/** Glyph for an option index (wraps after 6). */
export function optionGlyph(index: number): GlyphId {
    const i = ((Math.floor(index) % OPTION_GLYPHS.length) + OPTION_GLYPHS.length) % OPTION_GLYPHS.length;
    return OPTION_GLYPHS[i] ?? 'star';
}

/** [path, stroked?] — stroked paths get a 1.3 round-join outline for soft corners. */
const GLYPH_PATHS: Record<GlyphId, [string, boolean]> = {
    star: [
        'M12 2.4L14.7 8.98L21.8 9.52L16.37 14.12L18.05 21.03L12 17.3L5.95 21.03L7.63 14.12L2.2 9.52L9.3 8.98Z',
        true,
    ],
    hexagon: ['M12 2.6L20.4 7.3L20.4 16.7L12 21.4L3.6 16.7L3.6 7.3Z', true],
    crescent: ['M11.11 2.4A9.6 9.6 0 1 0 20.15 15.47A8 8 0 0 1 11.11 2.4Z', true],
    plus: [
        'M8.6 5.6a2 2 0 0 1 2-2h2.8a2 2 0 0 1 2 2v12.8a2 2 0 0 1-2 2h-2.8a2 2 0 0 1-2-2zM5.6 8.6h12.8a2 2 0 0 1 2 2v2.8a2 2 0 0 1-2 2H5.6a2 2 0 0 1-2-2v-2.8a2 2 0 0 1 2-2z',
        false,
    ],
    drop: ['M12 2.6C12 2.6 5.2 9.9 5.2 14.9A6.8 6.8 0 0 0 18.8 14.9C18.8 9.9 12 2.6 12 2.6Z', true],
    bolt: ['M14.9 1.9L4.4 14H11.1L9 22.1L19.6 9.7H12.8Z', true],
};

const GLYPH_NAMES: Record<GlyphId, string> = {
    star: 'Star',
    hexagon: 'Hexagon',
    crescent: 'Crescent',
    plus: 'Plus',
    drop: 'Drop',
    bolt: 'Bolt',
};

export function glyphName(glyph: GlyphId): string {
    return GLYPH_NAMES[glyph];
}

/**
 * Inline SVG glyph in currentColor. Size it with font-size / width+height on the
 * className (defaults to 1em). Decorative unless `title` is given.
 */
export function GameGlyph(props: { glyph: GlyphId; className?: string; title?: string }): JSX.Element {
    const { glyph, className, title } = props;
    const entry = GLYPH_PATHS[glyph] ?? GLYPH_PATHS.star;
    const [d, stroked] = entry;
    const cls = className ? `gt-glyph ${className}` : 'gt-glyph';
    return (
        <svg
            className={cls}
            viewBox="0 0 24 24"
            width="1em"
            height="1em"
            fill="currentColor"
            focusable="false"
            shapeRendering="geometricPrecision"
            role={title ? 'img' : undefined}
            aria-hidden={title ? undefined : true}
            aria-label={title}
            data-glyph={glyph}
        >
            {title ? <title>{title}</title> : null}
            <path
                d={d}
                stroke={stroked ? 'currentColor' : undefined}
                strokeWidth={stroked ? 1.3 : undefined}
                strokeLinejoin={stroked ? 'round' : undefined}
            />
        </svg>
    );
}
