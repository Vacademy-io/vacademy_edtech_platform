/**
 * Where a lecture lands when the teacher taps it in the drawer: centred in
 * what is on screen right now, at a size that reads well and keeps the
 * content's own proportions — or just to the right of the lectures already
 * there, so two lectures never cover each other. Pure — see the tests.
 */

export interface SceneRect {
    x: number;
    y: number;
    width: number;
    height: number;
}

export interface PlacementInput {
    /** Canvas size in CSS pixels. */
    viewport: { width: number; height: number };
    scrollX: number;
    scrollY: number;
    zoom: number;
    /** Width ÷ height of the content. */
    aspect: number;
    /** Embeds already on the board (so a second one does not hide the first). */
    occupied?: readonly SceneRect[];
}

export const DEFAULT_ASPECT = 16 / 9;
const WIDTH_SHARE = 0.55;
const HEIGHT_SHARE = 0.7;
/** Limits in screen pixels, so a placed item is neither a stamp nor a wall. */
const MIN_SCREEN_WIDTH = 240;
const MAX_SCREEN_WIDTH = 1280;
/** Space left between two lectures placed side by side (screen pixels). */
export const PLACEMENT_GAP = 48;

export function safeAspect(aspect: number | null | undefined): number {
    return typeof aspect === 'number' && isFinite(aspect) && aspect > 0.05 && aspect < 20
        ? aspect
        : DEFAULT_ASPECT;
}

export function placeEmbed(input: PlacementInput): SceneRect {
    const zoom = input.zoom > 0 && isFinite(input.zoom) ? input.zoom : 1;
    const aspect = safeAspect(input.aspect);
    const viewWidth = Math.max(1, input.viewport.width);
    const viewHeight = Math.max(1, input.viewport.height);

    // Size on screen first, then into scene units.
    let screenWidth = Math.min(
        MAX_SCREEN_WIDTH,
        Math.max(MIN_SCREEN_WIDTH, viewWidth * WIDTH_SHARE)
    );
    let screenHeight = screenWidth / aspect;
    const maxHeight = viewHeight * HEIGHT_SHARE;
    if (screenHeight > maxHeight) {
        screenHeight = maxHeight;
        screenWidth = screenHeight * aspect;
    }
    const width = Math.max(1, Math.round(screenWidth / zoom));
    const height = Math.max(1, Math.round(width / aspect));

    // Scene point at the centre of the viewport.
    const centreX = viewWidth / 2 / zoom - input.scrollX;
    const centreY = viewHeight / 2 / zoom - input.scrollY;
    let x = Math.round(centreX - width / 2);
    const y = Math.round(centreY - height / 2);

    // Never on top of another lecture: move to the right of whatever is in
    // the way, with room between them (their control strips sit side by side).
    const occupied = input.occupied || [];
    const gap = PLACEMENT_GAP / zoom;
    const blocking = (px: number) =>
        occupied.find(
            (rect) =>
                px < rect.x + rect.width + gap &&
                px + width + gap > rect.x &&
                y < rect.y + rect.height &&
                y + height > rect.y
        );
    let guard = 0;
    let hit = blocking(x);
    while (hit && guard < 100) {
        // Rounded UP: at a zoom where the gap is not a whole number, rounding
        // down would leave `x` just inside the same lecture's gap, and the
        // search would stop there — on top of whatever is further right.
        x = Math.ceil(hit.x + hit.width + gap);
        hit = blocking(x);
        guard += 1;
    }
    return { x, y, width, height };
}
