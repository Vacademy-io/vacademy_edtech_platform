import { useEffect, useState } from 'react';

/**
 * Width of the assistant side panel. The user drags its inner edge to change it; the
 * width is kept in the browser. Below SIDE_PANEL_MIN_VIEWPORT the panel covers the
 * screen instead, and from PUSH_MIN_VIEWPORT the page narrows to sit beside it.
 */

export const PANEL_MIN_WIDTH = 360;
export const PANEL_COMPACT_WIDTH = 420;
export const PANEL_DEFAULT_WIDTH = 560;
export const PANEL_MAX_WIDTH = 1100;
/** Room always left for the page next to the panel. */
export const PAGE_MIN_WIDTH = 480;
/** Arrow keys on the resize handle move the edge by this much. */
export const PANEL_KEY_STEP = 32;
/** Narrower screens get the panel full screen. Matches Tailwind md. */
export const SIDE_PANEL_MIN_VIEWPORT = 768;
/** Wider screens move the page aside instead of covering it. Matches Tailwind lg. */
export const PUSH_MIN_VIEWPORT = 1024;

const WIDTH_KEY = 'assistantPanelWidth';
/** Older setting: '0' meant the user had shrunk the panel. */
const LEGACY_EXPANDED_KEY = 'assistantPanelExpanded';

export function maxPanelWidth(viewport: number): number {
    return Math.max(PANEL_MIN_WIDTH, Math.min(PANEL_MAX_WIDTH, viewport - PAGE_MIN_WIDTH));
}

export function clampPanelWidth(width: number, viewport: number): number {
    return Math.round(Math.min(maxPanelWidth(viewport), Math.max(PANEL_MIN_WIDTH, width)));
}

/** True when the panel is wider than its compact size (the shrink button shows). */
export function isWide(width: number): boolean {
    return width > PANEL_COMPACT_WIDTH + PANEL_KEY_STEP;
}

/** The width the expand button jumps to: half the screen, never under the default. */
export function wideWidth(viewport: number): number {
    return clampPanelWidth(Math.max(PANEL_DEFAULT_WIDTH, viewport / 2), viewport);
}

export function readPanelWidth(): number {
    try {
        const saved = Number(localStorage.getItem(WIDTH_KEY));
        if (Number.isFinite(saved) && saved > 0) return saved;
        if (localStorage.getItem(LEGACY_EXPANDED_KEY) === '0') return PANEL_COMPACT_WIDTH;
    } catch {
        // storage disabled: use the default
    }
    return PANEL_DEFAULT_WIDTH;
}

export function writePanelWidth(width: number) {
    try {
        localStorage.setItem(WIDTH_KEY, String(Math.round(width)));
    } catch {
        // storage disabled: the width just won't be remembered
    }
}

/** Current window width, updated on resize. */
export function useViewportWidth(): number {
    const [width, setWidth] = useState(() =>
        typeof window === 'undefined' ? PUSH_MIN_VIEWPORT : window.innerWidth
    );
    useEffect(() => {
        const onResize = () => setWidth(window.innerWidth);
        window.addEventListener('resize', onResize);
        onResize();
        return () => window.removeEventListener('resize', onResize);
    }, []);
    return width;
}
