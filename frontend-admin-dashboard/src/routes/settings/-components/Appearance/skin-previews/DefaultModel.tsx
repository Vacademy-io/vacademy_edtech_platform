import { ClassicHome, ClassicLesson, ClassicResult, type ClassicLook } from './classic';
import { DEFAULT_LOOK, bg, edge, merge } from './palette';
import type { SkinModelProps } from './types';

/**
 * Default: clean product UI in the institute's colour. White cards sit
 * straight on a soft grey page, each with a quiet edge and a light contact
 * shadow; the "continue" card alone carries a soft wash of the brand; one
 * solid brand button; a letter avatar beside the greeting; no tab bar on a
 * phone.
 */
export function DefaultModel({ screen, brand, copy }: SkinModelProps) {
    const look: ClassicLook = {
        canvas: DEFAULT_LOOK.canvas,
        hero: {
            className: 'rounded-xl border shadow-sm',
            style: merge(edge(brand.tint100), {
                backgroundImage: `linear-gradient(to bottom right, ${brand.tint50}, white 60%)`,
            }),
        },
        card: {
            className: 'rounded-xl border bg-white shadow-sm',
            style: edge(DEFAULT_LOOK.line),
        },
        button: bg(brand.solid),
        avatar: true,
    };
    if (screen === 'lesson') return <ClassicLesson brand={brand} copy={copy} look={look} />;
    if (screen === 'result') return <ClassicResult brand={brand} copy={copy} look={look} />;
    return <ClassicHome brand={brand} copy={copy} look={look} />;
}
