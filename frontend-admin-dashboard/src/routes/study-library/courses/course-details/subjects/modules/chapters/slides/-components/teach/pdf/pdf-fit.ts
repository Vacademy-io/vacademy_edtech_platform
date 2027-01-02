/**
 * Pure layout maths for the PDF Teach stage: where a page sits when it is
 * shown whole inside the stage, and how many pixels to render it at.
 */

export interface Size {
    width: number;
    height: number;
}

export interface PageRect extends Size {
    left: number;
    top: number;
}

/** Above this many backing pixels a canvas gets slow (and some devices refuse it). */
export const MAX_PAGE_PIXELS = 16000000;

/**
 * Fit-to-page: the largest rect with the page's proportions that fits the
 * stage, centred. Works for any page size or orientation. Whole pixels, so
 * the page canvas is never blurred by a fractional size. Null when either
 * size is unusable.
 */
export function fitPageRect(stage: Size, page: Size): PageRect | null {
    if (!(stage.width > 0) || !(stage.height > 0)) return null;
    if (!(page.width > 0) || !(page.height > 0)) return null;
    const scale = Math.min(stage.width / page.width, stage.height / page.height);
    const width = Math.max(1, Math.floor(page.width * scale));
    const height = Math.max(1, Math.floor(page.height * scale));
    return {
        left: Math.floor((stage.width - width) / 2),
        top: Math.floor((stage.height - height) / 2),
        width,
        height,
    };
}

/**
 * Backing-store size for a page shown at `rect`: device pixels for a crisp
 * page, scaled down evenly if that would exceed `maxPixels`.
 */
export function pageBackingSize(
    rect: Size,
    devicePixelRatio: number,
    maxPixels: number = MAX_PAGE_PIXELS
): Size {
    let ratio = devicePixelRatio > 0 && isFinite(devicePixelRatio) ? devicePixelRatio : 1;
    const wanted = rect.width * ratio * rect.height * ratio;
    if (wanted > maxPixels) ratio *= Math.sqrt(maxPixels / wanted);
    return {
        width: Math.max(1, Math.floor(rect.width * ratio)),
        height: Math.max(1, Math.floor(rect.height * ratio)),
    };
}

/** Keep a 0-based page index inside the document. */
export function clampPageIndex(index: number, pageCount: number): number {
    if (!(pageCount > 0)) return 0;
    const whole = Math.floor(isFinite(index) ? index : 0);
    return Math.min(pageCount - 1, Math.max(0, whole));
}
