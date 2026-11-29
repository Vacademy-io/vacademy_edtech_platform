/**
 * Where a lecture lands when the teacher taps it in the drawer: centred in
 * what is on screen right now, at a size that reads well and keeps the
 * content's own proportions. Pure — see the tests.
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
const CASCADE_STEP = 40;
const SAME_SPOT = 8;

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
    let y = Math.round(centreY - height / 2);

    // Step down-right while another item starts on (nearly) the same spot.
    const occupied = input.occupied || [];
    const step = CASCADE_STEP / zoom;
    const near = SAME_SPOT / zoom;
    let guard = 0;
    const taken = (px: number, py: number) =>
        occupied.some((rect) => Math.abs(rect.x - px) <= near && Math.abs(rect.y - py) <= near);
    while (taken(x, y) && guard < 50) {
        x = Math.round(x + step);
        y = Math.round(y + step);
        guard += 1;
    }
    return { x, y, width, height };
}
