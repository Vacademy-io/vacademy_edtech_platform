import type { ComponentType, MutableRefObject, ReactNode } from 'react';
import type { InkRect } from '@/components/common/class-notes/ink-canvas';

/**
 * A Teach "stage" is whatever is being presented under the ink — an animated
 * deck or a PDF. The Teach player (toolbar, ink, saving, end-of-class panel)
 * is the same for both; a stage only has to show one unit at a time, move
 * when asked, say where it is, and tell the ink layer where the unit sits.
 *
 * What the class-notes API calls a "slide" is one unit of the stage:
 *   deck → a deck slide (a slide may have several build steps)
 *   PDF  → a page (one step per page, so step index === page index)
 */
export type TeachUnit = 'slide' | 'page';
export type TeachKind = 'deck' | 'pdf';

export interface TeachStep {
    /** Flat step index (saved as `position_index`). */
    index: number;
    /** 0-based unit index (saved as `position_slide`; also the ink `page_key`). */
    slideIndex: number;
    stepCount: number;
    slideCount: number;
}

export interface TeachStageControls {
    go: (delta: number) => void;
}

export interface TeachStageProps {
    /** Deck base URL, or the PDF's URL. */
    source: string;
    /** Step to open on (resume). The stage clamps it to what exists. */
    initialIndex: number;
    /** Filled with the stage's navigation while it is mounted. */
    controlsRef: MutableRefObject<TeachStageControls | null>;
    /** Called once the stage has loaded and after every step change. */
    onStep: (step: TeachStep) => void;
    /**
     * Draws the ink layer. `rect` is where the current unit is shown, in CSS
     * pixels relative to the stage's own positioned box; null while it is not
     * on screen yet. The stage must render the result inside that box.
     */
    renderInk: (rect: InkRect | null) => ReactNode;
}

export type TeachLoadError = 'empty' | 'loadFailed';

export interface TeachStageKind {
    unit: TeachUnit;
    /** How many units the lecture has (the server needs it to open a sitting). Rejects with a TeachLoadError message. */
    countUnits: (source: string) => Promise<number>;
    Stage: ComponentType<TeachStageProps>;
    /** Free whatever `countUnits` / the stage kept open for this source. */
    release?: (source: string) => void;
}
