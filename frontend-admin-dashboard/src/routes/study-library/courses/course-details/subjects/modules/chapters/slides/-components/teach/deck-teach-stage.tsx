import DeckPlayer from '../deck-player';
import type { DeckPlayerHost } from '../deck-player';
import type { TeachStageProps } from './teach-stage';

/** The deck's slide count, read from its manifest. */
export async function fetchDeckSlideCount(baseUrl: string): Promise<number> {
    const base = baseUrl.endsWith('/') ? baseUrl : `${baseUrl}/`;
    const response = await fetch(`${base}manifest.json`);
    if (!response.ok) throw new Error('loadFailed');
    const manifest = (await response.json()) as { slides?: unknown[][] };
    const slides = Array.isArray(manifest.slides) ? manifest.slides : [];
    if (!slides.some((group) => Array.isArray(group) && group.length > 0)) {
        throw new Error('empty');
    }
    return slides.length;
}

/**
 * Deck stage: the normal DeckPlayer in host mode, so Teach shows exactly the
 * same builds, exits and transitions. The player owns navigation (and its rule
 * that a "next" during an animation just completes it).
 */
export function DeckTeachStage({
    source,
    initialIndex,
    controlsRef,
    onStep,
    renderInk,
}: TeachStageProps) {
    const host: DeckPlayerHost = {
        initialIndex,
        controlsRef,
        onStep,
        // The ink sits inside the player's stage, on the letterboxed slide
        // rect and above the animation layers, so it stays put while builds
        // and transitions play underneath.
        renderOverlay: ({ fit }) =>
            renderInk(fit ? { left: fit.l, top: fit.t, width: fit.w, height: fit.h } : null),
    };
    return <DeckPlayer baseUrl={source} host={host} />;
}
