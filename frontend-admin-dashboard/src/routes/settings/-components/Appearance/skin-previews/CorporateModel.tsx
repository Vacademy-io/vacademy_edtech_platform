import { ClassicHome, ClassicLesson, ClassicResult, type ClassicLook } from './classic';
import { CORPORATE, edge } from './palette';
import type { SkinModelProps } from './types';

/**
 * Corporate: calm and layered. White cards sit straight on a cool grey page,
 * each with a quiet edge and a light contact shadow, 12px corners, a solid
 * brand button with a light top, and a plain greeting with no avatar.
 */
export function CorporateModel({ screen, brand, copy }: SkinModelProps) {
    const raised = {
        className: 'rounded-xl border bg-white shadow-sm',
        style: edge(CORPORATE.line),
    };
    const look: ClassicLook = {
        canvas: CORPORATE.canvas,
        hero: raised,
        card: raised,
        button: {
            backgroundImage: `linear-gradient(to bottom, ${brand.tint400}, ${brand.solid} 60%)`,
        },
        avatar: false,
    };
    if (screen === 'lesson') return <ClassicLesson brand={brand} copy={copy} look={look} />;
    if (screen === 'result') return <ClassicResult brand={brand} copy={copy} look={look} />;
    return <ClassicHome brand={brand} copy={copy} look={look} />;
}
